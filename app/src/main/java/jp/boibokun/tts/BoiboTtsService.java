package jp.boibokun.tts;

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
import java.util.concurrent.Future;

/**
 * Android システムTTSエンジン「読み上げボイボ君」。
 * 文分割して、送出中に次文を先読み合成する。
 */
public class BoiboTtsService extends TextToSpeechService {
    private static final String TAG = "BoiboKun";
    static final String VOICE_NAME = "ja-jp-x-boibokun";

    private volatile boolean stopRequested = false;
    private final ExecutorService synthExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "boibokun-synth");
        t.setDaemon(true);
        return t;
    });

    @Override
    protected String[] onGetLanguage() {
        return new String[]{"ja", "JP", ""};
    }

    @Override
    protected int onIsLanguageAvailable(String lang, String country, String variant) {
        if ("ja".equals(lang)) {
            return TextToSpeech.LANG_COUNTRY_AVAILABLE;
        }
        return TextToSpeech.LANG_NOT_SUPPORTED;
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
    protected void onStop() {
        stopRequested = true;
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
        try {
            VoicevoxEngine engine = VoicevoxEngine.get(this);
            callback.start(VoicevoxEngine.SAMPLE_RATE, AudioFormat.ENCODING_PCM_16BIT, 1);
            int maxBuffer = Math.max(1024, callback.getMaxBufferSize());

            // 先読み: 次文の合成を別スレッドで進めながら現在文を送出する
            Future<byte[]> next = submitSynth(engine, sentences.get(0), speechRate, pitch);
            for (int i = 0; i < sentences.size(); i++) {
                if (stopRequested) {
                    next.cancel(false);
                    break;
                }
                byte[] pcm = next.get();
                if (i + 1 < sentences.size() && !stopRequested) {
                    next = submitSynth(engine, sentences.get(i + 1), speechRate, pitch);
                }
                int offset = 0;
                while (offset < pcm.length && !stopRequested) {
                    int len = Math.min(maxBuffer, pcm.length - offset);
                    int result = callback.audioAvailable(pcm, offset, len);
                    if (result != TextToSpeech.SUCCESS) {
                        stopRequested = true;
                        break;
                    }
                    offset += len;
                }
            }
            callback.done();
        } catch (Exception e) {
            Log.e(TAG, "synthesis failed", e);
            callback.error();
        } finally {
            lastRequestDoneAtMs = System.currentTimeMillis();
        }
    }

    private Future<byte[]> submitSynth(VoicevoxEngine engine, String sentence,
                                       int speechRate, int pitch) {
        return synthExecutor.submit(() -> engine.synthesizePcm(sentence, speechRate, pitch));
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
