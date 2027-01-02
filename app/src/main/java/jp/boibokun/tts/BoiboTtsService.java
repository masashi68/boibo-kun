package jp.boibokun.tts;

import android.content.SharedPreferences;
import android.media.AudioFormat;
import android.speech.tts.SynthesisCallback;
import android.speech.tts.SynthesisRequest;
import android.speech.tts.TextToSpeech;
import android.speech.tts.TextToSpeechService;
import android.speech.tts.Voice;
import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Android システムTTSエンジン「読み上げボイボ君」。
 * 文を作り終えるのを待たず、できた分から鳴らす（SpeechStream）。鳴らしている
 * 間に続きと次の文を作る。
 */
public class BoiboTtsService extends TextToSpeechService {
    private static final String TAG = "BoiboKun";
    static final String VOICE_NAME = "ja-jp-x-boibokun";

    /** 診断に残す、直近の依頼の数。 */
    private static final int LOG_LINES = 5;
    static final String TTS_LOG_KEY = "ttsLog";

    private volatile boolean stopRequested = false;
    private volatile SpeechStream current;
    /** 端末が音を作る速さ。アプリが起き直しても前回の値から始める。 */
    private SpeechPace pace;
    /** 前の依頼の音が鳴り終わる見込みの時刻（ナノ秒）。0なら鳴っていない。 */
    private long playEndNs;
    private final ExecutorService synthExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "boibokun-synth");
        t.setDaemon(true);
        return t;
    });

    @Override
    public void onCreate() {
        super.onCreate();
        // バインド直後から裏で自動初期化を始める。更新直後の初回リクエストで
        // 辞書・モデル展開を待たされて読めなくなるのを防ぐ。
        if (!VoicevoxEngine.isInitialized()) {
            new Thread(() -> {
                try {
                    VoicevoxEngine.get(this);
                    Log.i(TAG, "engine auto-initialized on bind");
                } catch (Exception e) {
                    Log.e(TAG, "engine auto-init on bind failed", e);
                }
            }, "boibokun-auto-init").start();
        }
    }

    @Override
    protected String[] onGetLanguage() {
        // TextToSpeechService の仕様どおり ISO 639-2/T（3文字）と
        // ISO 3166（3文字）で返す。"ja"/"JP" だと他アプリから
        // 日本語非対応と判定されることがある。
        return new String[]{"jpn", "JPN", ""};
    }

    /** 言語コードが日本語か（2文字 ja と3文字 jpn の両方を受ける）。 */
    private static boolean isJapanese(String lang) {
        return lang != null && ("ja".equalsIgnoreCase(lang)
                || "jpn".equalsIgnoreCase(lang));
    }

    @Override
    protected int onIsLanguageAvailable(String lang, String country, String variant) {
        if (!isJapanese(lang)) {
            return TextToSpeech.LANG_NOT_SUPPORTED;
        }
        if (country == null || country.isEmpty()
                || "JP".equalsIgnoreCase(country)
                || "JPN".equalsIgnoreCase(country)) {
            return TextToSpeech.LANG_COUNTRY_AVAILABLE;
        }
        return TextToSpeech.LANG_AVAILABLE;
    }

    @Override
    protected int onLoadLanguage(String lang, String country, String variant) {
        return onIsLanguageAvailable(lang, country, variant);
    }

    @Override
    public List<Voice> onGetVoices() {
        Voice voice = new Voice(VOICE_NAME, Locale.JAPAN,
                Voice.QUALITY_NORMAL, Voice.LATENCY_NORMAL, false, Collections.emptySet());
        return new ArrayList<>(Collections.singletonList(voice));
    }

    @Override
    public int onLoadVoice(String voiceName) {
        return VOICE_NAME.equals(voiceName) ? TextToSpeech.SUCCESS : TextToSpeech.ERROR;
    }

    @Override
    public int onIsValidVoiceName(String voiceName) {
        return VOICE_NAME.equals(voiceName) ? TextToSpeech.SUCCESS : TextToSpeech.ERROR;
    }

    @Override
    public String onGetDefaultVoiceNameFor(String lang, String country, String variant) {
        return isJapanese(lang) ? VOICE_NAME : null;
    }

    @Override
    protected void onStop() {
        stopRequested = true;
        SpeechStream stream = current;
        if (stream != null) stream.cancel();
    }

    private static volatile long lastRequestDoneAtMs = -1;

    @Override
    protected void onSynthesizeText(SynthesisRequest request, SynthesisCallback callback) {
        long requestStartMs = System.currentTimeMillis();
        stopRequested = false;
        String text = request.getCharSequenceText() != null
                ? request.getCharSequenceText().toString() : "";
        int speechRate = request.getSpeechRate();
        int pitch = request.getPitch();
        List<String> sentences = splitSentences(text);
        // 診断: 前リクエスト完了から今回開始までの間隔。
        // クライアントが1文ずつ逐次リクエストすると、ここに再生時間＋合成待ちが入る。
        long gapMs = lastRequestDoneAtMs < 0 ? -1 : requestStartMs - lastRequestDoneAtMs;
        Log.i(TAG, "request chars=" + text.length() + " sentences=" + sentences.size()
                + " rate=" + speechRate + " gapSinceLastDoneMs=" + gapMs);
        getSharedPreferences("diag", MODE_PRIVATE).edit()
                .putLong("lastGapMs", gapMs)
                .putInt("lastRequestChars", text.length())
                .putInt("lastRequestSentences", sentences.size())
                .apply();
        if (sentences.isEmpty()) {
            callback.start(VoicevoxEngine.SAMPLE_RATE, AudioFormat.ENCODING_PCM_16BIT, 1);
            callback.done();
            return;
        }
        // 先に start してから初期化を待つ。初期化（展開含む）に時間が
        // かかっても、クライアント側で無応答タイムアウトにならないように。
        callback.start(VoicevoxEngine.SAMPLE_RATE, AudioFormat.ENCODING_PCM_16BIT, 1);
        SpeechStream stream = null;
        long engineMs = -1;
        long firstAudioMs = -1;
        try {
            VoicevoxEngine engine = VoicevoxEngine.get(this);
            engineMs = System.currentTimeMillis() - requestStartMs;
            SharedPreferences diag = getSharedPreferences("diag", MODE_PRIVATE);
            if (pace == null) pace = new SpeechPace(diag.getFloat("msPerFrame", 0));
            stream = new SpeechStream(sentences, pace, carriedMs());
            current = stream;
            // current に入れる前に止められていたら、ここで気づく
            if (stopRequested) stream.cancel();
            SpeechStream job = stream;
            int lead = gapMs >= 0 && gapMs <= VoiceTuning.LEAD_AFTER_MS ? 0
                    : VoicePrefs.tuning(this).leadBytes(speechRate);
            synthExecutor.execute(
                    () -> job.produce(maker(engine, speechRate, pitch), lead));

            int maxBuffer = Math.max(1024, callback.getMaxBufferSize());
            byte[] pcm;
            while ((pcm = stream.take()) != null) {
                for (int offset = 0; offset < pcm.length; offset += maxBuffer) {
                    int len = Math.min(maxBuffer, pcm.length - offset);
                    if (callback.audioAvailable(pcm, offset, len)
                            != TextToSpeech.SUCCESS) {
                        stream.cancel();
                        break;
                    }
                    // 「読み始めの間」の無音は、読み始めに数えない
                    if (firstAudioMs < 0 && stream.firstRenderMs >= 0) {
                        firstAudioMs = System.currentTimeMillis() - requestStartMs;
                        // 長い依頼は終わるまで時間がかかるので、鳴った時点で残す
                        recordStart(requestStartMs, text.length(), sentences.size(),
                                gapMs, firstAudioMs, engineMs, stream, false);
                    }
                }
            }
            callback.done();
            diag.edit().putFloat("msPerFrame", (float) pace.cost()).apply();
        } catch (Exception e) {
            Log.e(TAG, "synthesis failed", e);
            if (stream != null) stream.cancel();
            callback.error();
        } finally {
            current = null;
            playEndNs = stream == null ? 0
                    : System.nanoTime() + (long) (stream.leftMs() * 1e6);
            lastRequestDoneAtMs = System.currentTimeMillis();
            recordStart(requestStartMs, text.length(), sentences.size(),
                    gapMs, firstAudioMs, engineMs, stream, firstAudioMs >= 0);
        }
    }

    /**
     * 前の依頼の音がまだ鳴っている見込みの時間（ミリ秒）。アプリが次の文を
     * 先に頼んでくる場合、その間に長めに作れる。Androidが先に受け取る音は
     * 1秒に満たないので、それ以上は見込まない。
     */
    private double carriedMs() {
        return Math.max(0, Math.min(800, (playEndNs - System.nanoTime()) / 1e6));
    }

    /**
     * 抑揚・音量・間などは読書アプリからは指定できないので、いつもこのアプリの
     * 調整を使う。速さは相手の指定だけ、高さは両方を足す（AudioQueryTuner）。
     * 声の選択と同じく、読んでいる途中で変えたら次の文から効く。
     */
    private SpeechStream.Maker<VoicevoxEngine.Speech> maker(
            VoicevoxEngine engine, int speechRate, int pitch) {
        return new SpeechStream.Maker<>() {
            private int silence;

            @Override
            public VoicevoxEngine.Speech prepare(String sentence) throws Exception {
                VoiceTuning tuning = VoicePrefs.tuning(BoiboTtsService.this);
                silence = tuning.gapBytes(sentence, speechRate);
                return engine.prepare(sentence, speechRate, pitch, tuning);
            }

            @Override
            public int silenceAfter(VoicevoxEngine.Speech speech) {
                return silence;
            }

            @Override
            public int frames(VoicevoxEngine.Speech speech) {
                return speech.frames;
            }

            @Override
            public byte[] render(VoicevoxEngine.Speech speech, int from, int to)
                    throws Exception {
                return engine.render(speech, from, to, pace);
            }
        };
    }

    /**
     * 診断: 読み始めまでの時間と内訳。本文は残さない。
     *
     * @param update 同じ依頼の行を、終わったときの内容に書き換える
     */
    private void recordStart(long startMs, int chars, int sentences, long gapMs,
                             long firstAudioMs, long engineMs, SpeechStream stream,
                             boolean update) {
        String line = String.format(Locale.US, "%tT %d字・%d文 %s（準備%d・抑揚%d・最初の音%d）"
                        + " 途切れ%d 前の依頼から%dms",
                startMs, chars, sentences,
                firstAudioMs < 0 ? "音が出る前に終了" : "読み始めまで" + firstAudioMs + "ms",
                engineMs, stream == null ? -1 : stream.prepareMs,
                stream == null ? -1 : stream.firstRenderMs,
                stream == null ? 0 : stream.gaps, gapMs);
        Log.i(TAG, "tts " + line);
        SharedPreferences diag = getSharedPreferences("diag", MODE_PRIVATE);
        StringBuilder log = new StringBuilder(line);
        String[] old = diag.getString(TTS_LOG_KEY, "").split("\n");
        int skip = update ? 1 : 0;
        for (int i = skip; i < old.length && i - skip < LOG_LINES - 1; i++) {
            if (!old[i].isEmpty()) log.append('\n').append(old[i]);
        }
        diag.edit().putString(TTS_LOG_KEY, log.toString()).apply();
    }

    /**
     * 句点・感嘆符・疑問符・改行で分割し、長すぎる文は読点でさらに割る。
     * 区切り文字は文末に残す（抑揚のため）。
     */
    static List<String> splitSentences(String text) {
        List<String> result = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r') {
                flush(result, cur);
                continue;
            }
            cur.append(c);
            if (c == '。' || c == '！' || c == '？' || c == '!' || c == '?') {
                // 閉じ括弧が続く場合は取り込む
                while (i + 1 < text.length() && "」』）)】".indexOf(text.charAt(i + 1)) >= 0) {
                    cur.append(text.charAt(++i));
                }
                flush(result, cur);
            } else if (cur.length() >= 40 && (c == '、' || c == '，' || c == ',')) {
                // 長文は読点で割る。初回チャンク到達と文間の待ちを短くするため
                // （句点文そのものは維持し、抑揚を壊しすぎない）
                flush(result, cur);
            } else if (cur.length() >= 80) {
                flush(result, cur);
            }
        }
        flush(result, cur);
        return result;
    }

    private static void flush(List<String> result, StringBuilder cur) {
        String s = cur.toString().trim();
        cur.setLength(0);
        // 記号だけの断片は読み飛ばす
        if (s.isEmpty()) return;
        boolean hasWord = false;
        for (int i = 0; i < s.length(); i++) {
            if (Character.isLetterOrDigit(s.charAt(i))) { hasWord = true; break; }
        }
        if (hasWord) result.add(s);
    }

    @Override
    public void onDestroy() {
        synthExecutor.shutdownNow();
        super.onDestroy();
    }
}
