package jp.boibokun.tts;

import android.content.Context;
import android.content.SharedPreferences;
import android.system.Os;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jp.hiroshiba.voicevoxcore.AccentPhrase;
import jp.hiroshiba.voicevoxcore.AudioQuery;
import jp.hiroshiba.voicevoxcore.Mora;
import jp.hiroshiba.voicevoxcore.UserDictWord;
import jp.hiroshiba.voicevoxcore.blocking.OpenJtalk;
import jp.hiroshiba.voicevoxcore.blocking.Synthesizer;
import jp.hiroshiba.voicevoxcore.blocking.UserDict;

/**
 * 読み方の辞書。利用者が登録した言葉（UserWords）を VOICEVOX CORE の
 * ユーザー辞書に渡し、文は声を作る直前に Yomi で直す。
 * 声を作る入口（VoicevoxEngine.createQuery）が query を呼ぶだけで、
 * 読み上げのどの経路にも、次の1文から効く。
 */
final class YomiDict {
    private static final String TAG = "BoiboKun";
    private static final String PREFS = "yomi";
    private static final String ENGLISH_KEY = "english";
    /** この文字で始まる文は、読み方の記法（YomiKana.sample）としてそのまま声にする。 */
    private static final char KANA_MARK = '\uE000';
    /** かなと漢字の言葉は、2文字以上なら8で、ほぼ必ず登録した読みになる（PCで確認）。 */
    private static final int PRIORITY = 8;
    private static final int PRIORITY_ONE_CHAR = 7;
    /** 代わりの字（WordFinder）で登録する言葉は、ほかの言葉と取り合いにならない。 */
    private static final int PRIORITY_MARK = 10;
    /** 代わりの字に使う範囲。辞書の言葉に使われている字は除く。 */
    private static final char MARK_FIRST = '\u3e00';
    private static final char MARK_LAST = '\u4db5';
    private static final String MARK_USED = "\u4453\u44be\u47fd\u4c17";

    private static YomiDict instance;

    private final Context context;
    private final UserWords words;
    private final File guard;
    /** 一覧や設定が変わるたびに増える。先読みした古い声を使わないための目印。 */
    private static volatile int revision;

    private volatile WordFinder finder;
    /** これまでに割り当てた代わりの字。アプリが動いている間は変えない。 */
    private final Map<String, Character> marks = new HashMap<>();
    private char nextMark = MARK_FIRST;
    /** そのうち、今の辞書に渡してあるもの。 */
    private volatile Map<String, Character> liveMarks = new HashMap<>();
    private volatile boolean english;
    private OpenJtalk openJtalk;
    private int appliedRevision = -1;
    private boolean applied;
    private volatile boolean paused;

    private Yomi yomi;
    private Kanalizer kanalizer;
    private boolean kanalizerTried;
    private volatile boolean kanalizerFailed;
    /** 推測した英単語の読み。古いものから捨てる。 */
    private final Map<String, String> guessed =
            new LinkedHashMap<String, String>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > 500;
                }
            };

    private YomiDict(Context context) {
        this.context = context;
        File dir = new File(context.getFilesDir(), "yomi");
        words = new UserWords(new File(dir, "words.tsv"));
        guard = new File(dir, "applying");
        english = prefs().getBoolean(ENGLISH_KEY, true);
        updateFinder();
    }

    static synchronized YomiDict get(Context context) {
        if (instance == null) instance = new YomiDict(context.getApplicationContext());
        return instance;
    }

    static int revision() {
        return revision;
    }

    private SharedPreferences prefs() {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---- 一覧と設定（画面から） ----

    List<UserWords.Word> list() {
        return words.list();
    }

    UserWords.Word find(String surface) {
        return words.find(surface);
    }

    void put(String before, UserWords.Word word) throws IOException {
        words.put(before, word);
        changed();
    }

    void remove(String surface) throws IOException {
        words.remove(surface);
        changed();
    }

    boolean english() {
        return english;
    }

    void setEnglish(boolean on) {
        english = on;
        prefs().edit().putBoolean(ENGLISH_KEY, on).apply();
        revision++;
    }

    /** 登録した言葉を渡す途中でアプリが続けて落ち、使うのを止めているか。 */
    boolean paused() {
        return paused;
    }

    /** 診断に出す、ふつうと違うところ（登録した言葉そのものは出さない）。 */
    String summary() {
        List<String> parts = new ArrayList<>();
        int count = words.list().size();
        if (count > 0) parts.add("登録" + count + "語" + (paused ? "（停止中）" : ""));
        if (!english) parts.add("英単語オフ");
        if (kanalizerFailed) parts.add("英単語の推測なし");
        return String.join("・", parts);
    }

    /** もう一度、登録した言葉を使ってみる。 */
    void retry() {
        changed();
    }

    private void changed() {
        guard.delete();
        updateFinder();
        revision++;
    }

    private void updateFinder() {
        List<String> surfaces = new ArrayList<>();
        for (UserWords.Word w : words.list()) surfaces.add(w.surface);
        finder = new WordFinder(surfaces, liveMarks);
    }

    // ---- 声を作る側から ----

    /** 起動時に一度だけ呼ぶ。表の読み込みは、声の準備と並べて進める。 */
    synchronized void attach(OpenJtalk openJtalk) {
        this.openJtalk = openJtalk;
        appliedRevision = -1;
        applied = false;
        liveMarks = new HashMap<>();
        updateFinder();
        Thread t = new Thread(() -> {
            table();
            try {
                // 英単語の推測は、最初の読み上げの邪魔をしないよう後から読み込む
                Thread.sleep(3000);
            } catch (InterruptedException e) {
                return;
            }
            if (english) loadKanalizer();
        }, "boibokun-yomi");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
        apply();
    }

    /** 文を、読み方を直してから声の設計図にする。 */
    AudioQuery query(Synthesizer synthesizer, String text, int styleId) throws Exception {
        if (!text.isEmpty() && text.charAt(0) == KANA_MARK) {
            String kana = text.substring(1);
            try {
                return synthesizer.createAudioQueryFromKana(kana, styleId);
            } catch (Exception e) {
                Log.w(TAG, "kana preview failed: " + kana, e);
                return synthesizer.createAudioQuery(kana.replaceAll("['_]", ""), styleId);
            }
        }
        return synthesizer.createAudioQuery(ready(text), styleId);
    }

    /** 登録した言葉を反映し、text の書き方を直す。 */
    private String ready(String text) {
        apply();
        try {
            return table().prepare(text, finder(), english, this::guess);
        } catch (RuntimeException e) {
            Log.e(TAG, "yomi prepare failed", e);
            return text; // 直せなくても、読み上げは止めない
        }
    }

    private WordFinder finder() {
        return paused ? WordFinder.NONE : finder;
    }

    /** 試しに読む文（YomiKana.sample の記法）を、読み上げに渡せる形にする。 */
    static String preview(String kana, int accent) {
        return KANA_MARK + YomiKana.sample(kana, accent);
    }

    /**
     * 今の辞書での読みを、ふつうの書き方（のばす音は「ー」）で返す。
     * 声の準備ができていなければ、できるまで待つ。
     */
    String reading(String text) throws Exception {
        OpenJtalk jtalk = jtalk();
        String ready = ready(text);
        WordFinder own = finder();
        return YomiReading.show(ready, part -> {
            YomiReading r = new YomiReading();
            for (AccentPhrase p : jtalk.analyze(part)) {
                List<String> moras = new ArrayList<>();
                for (Mora m : p.moras) moras.add(m.text);
                r.add(moras, p.pauseMora != null);
            }
            return r;
        }, i -> {
            String surface = own.unmark(ready.charAt(i));
            int length = 1;
            if (surface == null) {
                surface = own.at(ready, i);
                if (surface == null) return null;
                length = surface.length();
            }
            UserWords.Word w = words.find(surface);
            return w == null ? null : new YomiReading.Spelling(w.kana, length);
        });
    }

    /** カナの言葉に合いそうな高さ。分からなければ 0（下がらない）。 */
    int suggestAccent(String kana) throws Exception {
        List<AccentPhrase> phrases = phrases(kana);
        int moras = YomiKana.moras(kana).size();
        if (phrases.size() != 1 || phrases.get(0).moras.size() != moras) return 0;
        int accent = phrases.get(0).accent;
        return accent >= moras ? 0 : accent;
    }

    private List<AccentPhrase> phrases(String text) throws Exception {
        return jtalk().analyze(ready(text));
    }

    private OpenJtalk jtalk() throws Exception {
        VoicevoxEngine.get(context); // 辞書の準備（済んでいればすぐ戻る）
        synchronized (this) {
            return openJtalk;
        }
    }

    // ---- CORE のユーザー辞書 ----

    private synchronized void apply() {
        if (openJtalk == null || appliedRevision == revision) return;
        int target = revision;
        List<UserWords.Word> all = words.list();
        if (all.isEmpty() && !applied) {
            paused = false;
            appliedRevision = target;
            return; // 登録が無ければ何もしない（起動を遅くしない）
        }
        // 言葉の組み合わせによっては、CORE の中の辞書作りでアプリごと落ちる
        // ことがある。始める前に印を置き、2回続けて戻ってこなければ使わない
        int failures = readGuard();
        if (failures >= 2) {
            Log.e(TAG, "user words paused after " + failures + " crashes");
            paused = true;
            appliedRevision = target;
            return;
        }
        long t0 = System.nanoTime();
        try {
            writeGuard(failures + 1);
            File tmp = new File(context.getCacheDir(), "yomi");
            tmp.mkdirs();
            Os.setenv("TMPDIR", tmp.getAbsolutePath(), true);
            UserDict dict = new UserDict();
            Map<String, Character> given = new HashMap<>();
            for (UserWords.Word w : all) {
                Character mark = WordFinder.needsMark(w.surface) ? mark(w.surface) : null;
                try {
                    dict.addWord(new UserDictWord(
                            mark == null ? w.surface : mark.toString(), w.kana, w.accent)
                            .wordType(UserDictWord.Type.COMMON_NOUN)
                            .priority(mark == null ? priority(w) : PRIORITY_MARK));
                    if (mark != null) given.put(w.surface, mark);
                } catch (Exception e) {
                    Log.w(TAG, "user word skipped: " + w.surface, e);
                }
            }
            openJtalk.useUserDict(dict);
            liveMarks = given;
            updateFinder();
            applied = true;
            paused = false;
            Log.i(TAG, "user words applied: " + all.size() + " in "
                    + (System.nanoTime() - t0) / 1_000_000 + "ms");
        } catch (Exception e) {
            Log.e(TAG, "user words failed", e);
        }
        guard.delete();
        appliedRevision = target;
    }

    /** その言葉の代わりの字。使い切っていれば null（そのままの書き方で登録する）。 */
    private Character mark(String surface) {
        Character mark = marks.get(surface);
        if (mark != null) return mark;
        while (MARK_USED.indexOf(nextMark) >= 0) nextMark++;
        if (nextMark > MARK_LAST) return null;
        marks.put(surface, nextMark);
        return nextMark++;
    }

    private static int priority(UserWords.Word w) {
        return (w.surface.length() == 1 ? PRIORITY_ONE_CHAR : PRIORITY) + (w.strong ? 1 : 0);
    }

    private int readGuard() {
        try (InputStream in = new FileInputStream(guard)) {
            return Math.max(1, in.read() - '0');
        } catch (IOException e) {
            return 0;
        }
    }

    private void writeGuard(int count) throws IOException {
        guard.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(guard)) {
            out.write('0' + count);
        }
    }

    // ---- 表と、英単語の推測 ----

    private final Object tableLock = new Object();

    private Yomi table() {
        synchronized (tableLock) {
            if (yomi != null) return yomi;
            long t0 = System.nanoTime();
            try (Reader english = asset("yomi/english.tsv");
                 Reader fixes = asset("yomi/fixes.tsv")) {
                yomi = new Yomi(english, fixes);
                Log.i(TAG, "yomi tables ms=" + (System.nanoTime() - t0) / 1_000_000);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            return yomi;
        }
    }

    private Reader asset(String path) throws IOException {
        return new InputStreamReader(context.getAssets().open(path), StandardCharsets.UTF_8);
    }

    private String guess(String word) {
        synchronized (guessed) {
            if (guessed.containsKey(word)) return guessed.get(word);
            Kanalizer k = loadKanalizer();
            String kana = k == null ? null : k.convert(word);
            guessed.put(word, kana);
            return kana;
        }
    }

    private Kanalizer loadKanalizer() {
        synchronized (guessed) {
            if (kanalizerTried) return kanalizer;
            kanalizerTried = true;
            long t0 = System.nanoTime();
            try (InputStream in = context.getAssets().open("yomi/c2k.safetensors")) {
                ByteArrayOutputStream all = new ByteArrayOutputStream(4_500_000);
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) all.write(buf, 0, n);
                kanalizer = new Kanalizer(all.toByteArray());
                Log.i(TAG, "kanalizer ready ms=" + (System.nanoTime() - t0) / 1_000_000);
            } catch (IOException | RuntimeException e) {
                // 無くても、表にある英単語は読める
                Log.e(TAG, "kanalizer not available", e);
                kanalizerFailed = true;
            }
            return kanalizer;
        }
    }
}
