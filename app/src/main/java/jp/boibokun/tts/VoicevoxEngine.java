package jp.boibokun.tts;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jp.hiroshiba.voicevoxcore.AccelerationMode;
import jp.hiroshiba.voicevoxcore.AudioFeature;
import jp.hiroshiba.voicevoxcore.AudioQuery;
import jp.hiroshiba.voicevoxcore.OnExistingVoiceModelId;
import jp.hiroshiba.voicevoxcore.blocking.Onnxruntime;
import jp.hiroshiba.voicevoxcore.blocking.OpenJtalk;
import jp.hiroshiba.voicevoxcore.blocking.Synthesizer;
import jp.hiroshiba.voicevoxcore.blocking.VoiceModelFile;

/**
 * VOICEVOX CORE の初期化と1文合成を担うシングルトン。
 * 初回に assets の辞書と音声モデルを内部ストレージへ展開する。
 */
final class VoicevoxEngine {
    private static final String TAG = "BoiboKun";
    static final int STYLE_ID = 3; // ずんだもん ノーマル
    static final int SAMPLE_RATE = 24000;

    private static VoicevoxEngine instance;
    private final Synthesizer synthesizer;
    private final Context appContext;
    /** 読み込み済みモデル: ファイル名 -> VoiceModelFile.id */
    private final Map<String, UUID> loadedModels = new HashMap<>();
    private String currentFile;

    // 診断用: 直近の合成実績（MainActivityとLogcatで確認する）
    static volatile long lastSynthMs = -1;
    static volatile double lastAudioSec = -1;
    static volatile double lastRtf = -1;
    static volatile int lastChars = -1;
    static volatile int cpuThreads = -1;

    // 自動初期化の状態（メイン画面表示・診断用）。状態は diag prefs にも残す。
    static volatile String initState = "未初期化"; // 未初期化/初期化中/初期化済み/初期化失敗
    static volatile String initError = "";

    static boolean isInitialized() {
        return instance != null;
    }

    private static void recordInit(Context context, String state, String error,
                                   long ms, boolean reextracted) {
        initState = state;
        initError = error != null ? error : "";
        context.getSharedPreferences("diag", Context.MODE_PRIVATE).edit()
                .putString("autoInitState", state)
                .putString("autoInitError", initError)
                .putLong("autoInitMs", ms)
                .putBoolean("autoInitReextracted", reextracted)
                .putLong("autoInitAt", System.currentTimeMillis())
                .apply();
        Log.i(TAG, "auto-init " + state + " ms=" + ms
                + " reextracted=" + reextracted
                + (initError.isEmpty() ? "" : " error=" + initError));
    }

    private VoicevoxEngine(Synthesizer synthesizer, Context appContext) {
        this.synthesizer = synthesizer;
        this.appContext = appContext;
    }

    /**
     * エンジンを取得する。未初期化なら自動で初期化する（辞書・モデルの
     * 展開状態を検証し、壊れていれば再展開する）。TTSサービス経由でも
     * 手動初期化なしで読めるようにするための入口。
     */
    static synchronized VoicevoxEngine get(Context context) throws Exception {
        if (instance == null) {
            Context app = context.getApplicationContext();
            long t0 = System.currentTimeMillis();
            recordInit(app, "初期化中", "", 0, false);
            try {
                instance = create(app, false);
                recordInit(app, "初期化済み", "",
                        System.currentTimeMillis() - t0, lastReextracted);
            } catch (Exception e) {
                // 展開状態の破損を疑い、強制再展開して1回だけ再試行する
                Log.e(TAG, "engine init failed, retry with re-extract", e);
                try {
                    instance = create(app, true);
                    recordInit(app, "初期化済み", "",
                            System.currentTimeMillis() - t0, true);
                } catch (Exception e2) {
                    recordInit(app, "初期化失敗", String.valueOf(e2),
                            System.currentTimeMillis() - t0, true);
                    throw e2;
                }
            }
        }
        return instance;
    }

    private static volatile boolean lastReextracted = false;

    private static VoicevoxEngine create(Context context,
                                         boolean forceExtract) throws Exception {
        File base = new File(context.getFilesDir(), "voicevox");
        File dictDir = new File(base, "dict/" + DICT_NAME);
        File modelFile = new File(base, "model/0.vvm");
        lastReextracted = false;
        // 展開状態を検証する。辞書assetは圧縮されているため openFd では
        // 実サイズが取れず、存在＋非空だけでは途中終了・破損を見分けられない。
        // そのため全ファイル展開後に完了マーカー（相対パスとサイズの一覧）を
        // 付け、判定はマーカー＋サイズ照合で行う。展開開始時にマーカーを
        // 消すので、途中終了した展開は次回必ずやり直しになる。
        File dictRoot = new File(base, "dict");
        if (forceExtract || !dictIntact(context, dictRoot)) {
            Log.i(TAG, "extracting dictionary... force=" + forceExtract);
            new File(dictRoot, DICT_MARKER).delete();
            deleteOtherDicts(dictRoot);
            copyAssetTree(context, "dict", dictRoot);
            writeDictMarker(context, dictRoot);
            lastReextracted = true;
        }
        if (forceExtract || !assetFileIntact(context, "model/0.vvm", modelFile)) {
            Log.i(TAG, "extracting voice model... force=" + forceExtract);
            modelFile.getParentFile().mkdirs();
            copyAsset(context, "model/0.vvm", modelFile);
            lastReextracted = true;
        }

        String nativeDir = context.getApplicationInfo().nativeLibraryDir;
        String ortPath = nativeDir + "/libvoicevox_onnxruntime.so";
        Log.i(TAG, "onnxruntime: " + ortPath + " exists=" + new File(ortPath).exists());
        Onnxruntime ort = Onnxruntime.loadOnce().filename(ortPath).perform();
        OpenJtalk openJtalk = new OpenJtalk(dictDir.getAbsolutePath());
        YomiDict.get(context).attach(openJtalk);
        // 全コア（0指定）はbig.LITTLEで遅いコアに引きずられ競合しやすいため4に制限。
        // GPUはAndroid向けビルドで使えないのでCPUを明示し、AUTOの判定を省く。
        cpuThreads = Math.min(4, Runtime.getRuntime().availableProcessors());
        Synthesizer synth = Synthesizer.builder(ort, openJtalk)
                .accelerationMode(AccelerationMode.CPU)
                .cpuNumThreads(cpuThreads)
                .build();
        VoicevoxEngine engine = new VoicevoxEngine(synth, context);
        // 選択中の声だけを読み込む。同梱の声は、使うときに読み込めば足りる
        // （両方読むと、アプリが起きた直後の読み始めがその分遅れる）
        VoiceCatalog.Entry selected = VoicePrefs.selectedEntry(context);
        if (VoicePrefs.isDownloaded(context, selected)) {
            try {
                engine.ensureEntryLoaded(selected);
            } catch (Exception e) {
                if (VoiceCatalog.BUNDLED_FILE.equals(selected.file)) throw e;
                Log.e(TAG, "selected voice load failed, fallback to bundled", e);
            }
        }
        if (engine.loadedModels.isEmpty()) {
            engine.loadModelFile(VoiceCatalog.BUNDLED_FILE);
        }
        Log.i(TAG, "synthesizer ready cpuThreads=" + cpuThreads);
        return engine;
    }

    private void loadModelFile(String fileName) throws Exception {
        File f = VoicePrefs.modelFile(appContext, fileName);
        try (VoiceModelFile model = new VoiceModelFile(f.getAbsolutePath())) {
            synthesizer.loadVoiceModel(model)
                    .onExisting(OnExistingVoiceModelId.SKIP)
                    .perform();
            loadedModels.put(fileName, model.id);
        }
        currentFile = fileName;
        Log.i(TAG, "voice model loaded: " + fileName);
    }

    /**
     * 選択中の声のモデルが読み込まれていなければ切り替える。
     * 合成と同じロック（synchronized）の中で呼ぶこと。
     * メモリ節約のため、同梱以外の旧モデルはアンロードする。
     */
    synchronized void ensureEntryLoaded(VoiceCatalog.Entry entry) throws Exception {
        if (entry.file.equals(currentFile) && loadedModels.containsKey(entry.file)) {
            return;
        }
        String previous = currentFile;
        if (!loadedModels.containsKey(entry.file)) {
            loadModelFile(entry.file);
        } else {
            currentFile = entry.file;
        }
        if (previous != null && !previous.equals(entry.file)
                && !VoiceCatalog.BUNDLED_FILE.equals(previous)) {
            UUID id = loadedModels.remove(previous);
            if (id != null) {
                try {
                    synthesizer.unloadVoiceModel(id);
                    Log.i(TAG, "voice model unloaded: " + previous);
                } catch (Exception e) {
                    Log.w(TAG, "unload failed: " + previous, e);
                }
            }
        }
    }

    /**
     * 1文を合成して PCM 16bit mono 24kHz のバイト列を返す。
     *
     * @param speechRate Android TTS の速度 (100 = 等速, 166 = 1.66倍)
     * @param pitch      Android TTS のピッチ (100 = 標準)
     * @param tuning     声の調整
     */
    synchronized byte[] synthesizePcm(String text, int speechRate, int pitch,
                                      VoiceTuning tuning) throws Exception {
        return synthesize(text, speechRate, pitch, tuning, usableEntry(), true);
    }

    /**
     * 選択中の声。毎回確認し、変更されていたら次の文から切り替える。
     * 未ダウンロードなら同梱ずんだもんにフォールバックする。
     */
    private VoiceCatalog.Entry usableEntry() {
        VoiceCatalog.Entry entry = VoicePrefs.selectedEntry(appContext);
        if (!VoicePrefs.isDownloaded(appContext, entry)) {
            Log.w(TAG, "selected voice not downloaded: " + entry.file + ", fallback");
            entry = VoiceCatalog.findByStyleId(STYLE_ID);
        }
        return entry;
    }

    /** 抑揚まで決めた1文。render で好きな長さずつ音にできる。 */
    static final class Speech {
        final int frames;
        private final AudioFeature feature;
        private final VoiceCatalog.Entry entry;
        private final int chars;
        private final int rate;
        /** もう1つの声を混ぜる処理。混ぜないなら null。 */
        private MixFilter mixer;
        private long workNs;

        private Speech(AudioFeature feature, VoiceCatalog.Entry entry, int chars, int rate) {
            this.feature = feature;
            this.entry = entry;
            this.chars = chars;
            this.rate = rate;
            frames = feature.length();
        }
    }

    /** 1文の抑揚を決め、音にする直前まで作る（丸ごと合成するよりずっと軽い）。 */
    synchronized Speech prepare(String text, int speechRate, int pitch,
                                VoiceTuning tuning) throws Exception {
        long t0 = System.nanoTime();
        VoiceCatalog.Entry entry = usableEntry();
        ensureEntryLoaded(entry);
        AudioQuery query = createQuery(text, speechRate, pitch, tuning, entry);
        AudioFeature feature = synthesizer.createAudioFeature(query, entry.styleId)
                .interrogativeUpspeak(tuning.upspeak).perform();
        Speech speech = new Speech(feature, entry, text.length(), speechRate);
        speech.mixer = mixer(query, tuning, entry, speech.frames);
        speech.workNs = System.nanoTime() - t0;
        return speech;
    }

    /**
     * from から to の手前までのフレームを PCM 16bit mono 24kHz にする。
     * つなげると、synthesizePcm で丸ごと作ったものと同じ音になる。
     * 声を混ぜるときは、文の途中では MixFilter.DELAY だけ短く返り、最後にそろう。
     * かかった時間（ほかの読み上げの合成待ちは含まない）を pace に覚えさせる。
     */
    synchronized byte[] render(Speech speech, int from, int to, SpeechPace pace)
            throws Exception {
        // 文の途中で声の選択や試聴が割り込んでも、その文は元の声で読み終える
        ensureEntryLoaded(speech.entry);
        long t0 = System.nanoTime();
        byte[] pcm = synthesizer.render(speech.feature.slice(from, to));
        if (speech.mixer != null) pcm = speech.mixer.process(pcm, to == speech.frames);
        long ns = System.nanoTime() - t0;
        lastReadNs = System.nanoTime();
        pace.record(to - from, ns / 1e6);
        speech.workNs += ns;
        if (to == speech.frames) {
            recordSynth(speech.chars, speech.workNs / 1_000_000,
                    speech.frames * SpeechPace.FRAME_MS / 1000, speech.rate);
        }
        return pcm;
    }

    /**
     * 指定した声で1文を合成する（試聴用。選択状態は変えない）。
     * entry はダウンロード済み（同梱含む）であること。
     * 試聴で別モデルに切り替わっても、次回の通常合成で選択中の声に戻る。
     */
    synchronized byte[] synthesizePcmForEntry(String text, int speechRate, int pitch,
                                              VoiceTuning tuning,
                                              VoiceCatalog.Entry entry) throws Exception {
        return synthesize(text, speechRate, pitch, tuning, entry, false);
    }

    private byte[] synthesize(String text, int speechRate, int pitch, VoiceTuning tuning,
                              VoiceCatalog.Entry entry, boolean mix) throws Exception {
        long t0 = System.nanoTime();
        int styleId = entry.styleId;
        ensureEntryLoaded(entry);
        AudioQuery query = createQuery(text, speechRate, pitch, tuning, entry);
        byte[] wav = synthesizer.synthesis(query, styleId)
                .interrogativeUpspeak(tuning.upspeak).perform();
        byte[] pcm = extractPcm(wav);
        MixFilter mixer = !mix ? null : mixer(query, tuning, entry,
                pcm.length / 2 / MixFilter.HOP);
        if (mixer != null) pcm = mixer.process(pcm, true);
        recordSynth(text.length(), (System.nanoTime() - t0) / 1_000_000,
                pcm.length / 2.0 / SAMPLE_RATE, speechRate);
        return pcm;
    }

    private AudioQuery createQuery(String text, int speechRate, int pitch,
                                   VoiceTuning tuning,
                                   VoiceCatalog.Entry entry) throws Exception {
        // 登録した言葉と英単語の読みは、ここでまとめて効かせる
        AudioQuery query = YomiDict.get(appContext).query(synthesizer, text, entry.styleId);
        AudioQueryTuner.apply(query, speechRate, pitch, tuning);
        query.outputSamplingRate = SAMPLE_RATE;
        query.outputStereo = false;
        return query;
    }

    // ---- 声を混ぜる（モーフィング） ----

    /** この文に使う、もう1つの声を混ぜる処理。混ぜないなら null。 */
    private MixFilter mixer(AudioQuery query, VoiceTuning tuning,
                            VoiceCatalog.Entry entry, int frames) {
        VoiceMix mix = tuning.mix;
        if (mix == null || mix.percent == 0 || mix.baseStyleId != entry.styleId) {
            return null;
        }
        MixProfile profile = MixPrefs.profile(appContext, mix);
        if (profile == null) return null;
        PhonemeFrames phonemes = PhonemeFrames.of(query, tuning.upspeak);
        if (phonemes.length != frames) {
            // 音の並びが合わないまま差を掛けると音が崩れる。元の声で読む
            Log.w(TAG, "mix skipped: frames " + phonemes.length + " != " + frames);
            return null;
        }
        return new MixFilter(profile.along(phonemes), mix.percent / 100.0, frames);
    }

    /** 混ぜる準備の例文。高さと長さは元の声のものを、両方の声で使う。 */
    synchronized AudioQuery mixSampleQuery(String text, VoiceCatalog.Entry base)
            throws Exception {
        ensureEntryLoaded(base);
        AudioQuery query = synthesizer.createAudioQuery(text, base.styleId);
        query.outputSamplingRate = SAMPLE_RATE;
        query.outputStereo = false;
        return query;
    }

    /** 混ぜる準備の例文を音にする。ほかの読み上げが割り込めるよう、短く区切る。 */
    byte[] mixSample(AudioQuery query, VoiceCatalog.Entry entry, Pause pause)
            throws Exception {
        AudioFeature feature;
        pause.await();
        synchronized (this) {
            ensureEntryLoaded(entry);
            feature = synthesizer.createAudioFeature(query, entry.styleId)
                    .interrogativeUpspeak(true).perform();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int length = feature.length();
        for (int from = 0; from < length; from += MIX_SAMPLE_FRAMES) {
            pause.await();
            synchronized (this) {
                ensureEntryLoaded(entry);
                out.write(synthesizer.render(feature.slice(
                        from, Math.min(length, from + MIX_SAMPLE_FRAMES))));
            }
        }
        return out.toByteArray();
    }

    /** 読み上げの邪魔をしない時まで待つ。やめるときは例外を投げる。 */
    interface Pause {
        void await() throws Exception;
    }

    private static final int MIX_SAMPLE_FRAMES = 64;

    /** 最後に読み上げ用の声を作ってからの時間（ミリ秒）。 */
    static long idleMs() {
        return (System.nanoTime() - lastReadNs) / 1_000_000;
    }

    private static volatile long lastReadNs = System.nanoTime() - 60_000_000_000L;

    /** 診断用に、1文の合成の実績を残す。 */
    private void recordSynth(int chars, long synthMs, double audioSec, int speechRate) {
        lastReadNs = System.nanoTime();
        double rtf = audioSec > 0 ? (synthMs / 1000.0) / audioSec : -1;
        lastSynthMs = synthMs;
        lastAudioSec = audioSec;
        lastRtf = rtf;
        lastChars = chars;
        Log.i(TAG, String.format(java.util.Locale.US,
                "synth chars=%d synthMs=%d audioSec=%.2f RTF=%.2f rate=%d",
                chars, synthMs, audioSec, rtf, speechRate));
        SharedPreferences prefs = appContext.getSharedPreferences("diag", Context.MODE_PRIVATE);
        prefs.edit()
                .putLong("lastSynthMs", synthMs)
                .putFloat("lastAudioSec", (float) audioSec)
                .putFloat("lastRtf", (float) rtf)
                .putInt("lastChars", chars)
                .putInt("cpuThreads", cpuThreads)
                .apply();
    }

    /** WAV の data チャンクを取り出す。 */
    static byte[] extractPcm(byte[] wav) {
        if (wav.length < 44) return new byte[0];
        int pos = 12;
        while (pos + 8 <= wav.length) {
            String id = new String(wav, pos, 4);
            long size = (wav[pos + 4] & 0xffL) | ((wav[pos + 5] & 0xffL) << 8)
                    | ((wav[pos + 6] & 0xffL) << 16) | ((wav[pos + 7] & 0xffL) << 24);
            if ("data".equals(id)) {
                int start = pos + 8;
                int len = (int) Math.min(size, wav.length - start);
                byte[] pcm = new byte[len];
                System.arraycopy(wav, start, pcm, 0, len);
                return pcm;
            }
            pos += 8 + size + (size % 2);
        }
        // フォールバック: 標準44バイトヘッダとして扱う
        byte[] pcm = new byte[wav.length - 44];
        System.arraycopy(wav, 44, pcm, 0, pcm.length);
        return pcm;
    }

    /** asset の実サイズ。圧縮assetで取得できない場合は -1。 */
    private static long assetLength(Context context, String assetPath) {
        try (android.content.res.AssetFileDescriptor fd =
                     context.getAssets().openFd(assetPath)) {
            return fd.getLength();
        } catch (Exception e) {
            return -1;
        }
    }

    /** 展開済みファイルが asset と同じサイズか（サイズ不明時は存在＋非空）。 */
    private static boolean assetFileIntact(Context context, String assetPath, File dest) {
        if (!dest.exists() || dest.length() == 0) return false;
        long expected = assetLength(context, assetPath);
        return expected < 0 || dest.length() == expected;
    }

    /** 使う辞書の名前（assets/dict の下）。中身を替えたら名前も変える。 */
    private static final String DICT_NAME = "pyopenjtalk-plus-0.4.1.post11";

    /** 前の版が展開した辞書を消し、新しい辞書の分の空きを作る。 */
    private static void deleteOtherDicts(File dictRoot) {
        File[] dirs = dictRoot.listFiles();
        if (dirs == null) return;
        for (File dir : dirs) {
            if (!dir.isDirectory() || dir.getName().equals(DICT_NAME)) continue;
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) f.delete();
            }
            if (!dir.delete()) Log.w(TAG, "old dictionary not deleted: " + dir);
        }
    }

    /** 辞書展開の完了マーカー（dict直下。OpenJtalkの辞書dirの外に置く）。 */
    private static final String DICT_MARKER = ".extract-complete";

    /** assetツリー内の全ファイルの相対パスを集める。 */
    private static void collectAssetFiles(Context context, String assetPath,
                                          String relPrefix, List<String> out)
            throws IOException {
        String[] children = context.getAssets().list(assetPath);
        if (children == null || children.length == 0) {
            if (!relPrefix.isEmpty()) out.add(relPrefix);
            return;
        }
        for (String child : children) {
            collectAssetFiles(context, assetPath + "/" + child,
                    relPrefix.isEmpty() ? child : relPrefix + "/" + child, out);
        }
    }

    /**
     * 辞書が完全に展開済みか。完了マーカーに記録された全ファイルが
     * 記録どおりのサイズで揃っている場合だけ true。
     * マーカーが無い（途中終了・旧バージョンからの更新）場合は false。
     */
    private static boolean dictIntact(Context context, File dictRoot) {
        File marker = new File(dictRoot, DICT_MARKER);
        if (!marker.exists()) return false;
        try {
            Map<String, Long> recorded = new HashMap<>();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    new FileInputStream(marker), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    int tab = line.lastIndexOf('\t');
                    if (tab <= 0) return false;
                    recorded.put(line.substring(0, tab),
                            Long.parseLong(line.substring(tab + 1)));
                }
            }
            List<String> files = new ArrayList<>();
            collectAssetFiles(context, "dict", "", files);
            if (recorded.size() != files.size()) return false;
            for (String rel : files) {
                Long size = recorded.get(rel);
                File dest = new File(dictRoot, rel);
                if (size == null || size <= 0 || !dest.exists()
                        || dest.length() != size) {
                    return false;
                }
                // asset実サイズが取れる場合（無圧縮asset）はそれとも照合する
                long expected = assetLength(context, "dict/" + rel);
                if (expected >= 0 && dest.length() != expected) return false;
            }
            return true;
        } catch (Exception e) {
            Log.w(TAG, "dictionary marker check failed", e);
            return false;
        }
    }

    /** 全ファイル展開後に完了マーカー（相対パスとサイズの一覧）を書く。 */
    private static void writeDictMarker(Context context, File dictRoot) throws IOException {
        List<String> files = new ArrayList<>();
        collectAssetFiles(context, "dict", "", files);
        StringBuilder sb = new StringBuilder();
        for (String rel : files) {
            File dest = new File(dictRoot, rel);
            if (!dest.exists() || dest.length() == 0) {
                throw new IOException("dictionary file missing after extract: " + rel);
            }
            sb.append(rel).append('\t').append(dest.length()).append('\n');
        }
        dictRoot.mkdirs();
        File tmp = new File(dictRoot, DICT_MARKER + ".tmp");
        try (OutputStream out = new FileOutputStream(tmp)) {
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        }
        File marker = new File(dictRoot, DICT_MARKER);
        marker.delete();
        if (!tmp.renameTo(marker)) {
            throw new IOException("rename failed: " + marker);
        }
    }

    private static void copyAssetTree(Context context, String assetPath, File destDir) throws IOException {
        String[] children = context.getAssets().list(assetPath);
        if (children == null || children.length == 0) {
            destDir.getParentFile().mkdirs();
            copyAsset(context, assetPath, destDir);
            return;
        }
        destDir.mkdirs();
        for (String child : children) {
            copyAssetTree(context, assetPath + "/" + child, new File(destDir, child));
        }
    }

    private static void copyAsset(Context context, String assetPath, File dest) throws IOException {
        File tmp = new File(dest.getParentFile(), dest.getName() + ".tmp");
        try (InputStream in = context.getAssets().open(assetPath);
             OutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        }
        if (!tmp.renameTo(dest)) {
            throw new IOException("rename failed: " + dest);
        }
    }
}
