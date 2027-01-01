package jp.boibokun.tts;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.util.Log;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * テキストを選択中の声・設定速度（VoicePrefs、既定100%）で読み上げる
 * 共通再生器。文分割し、再生中に次文を先読み合成する。
 * ReadTextActivity（PROCESS_TEXT/共有）とユーザー補助サービス
 * （常駐選択読み上げ・Muse自動読み上げ）の両方から使う。
 * TTSエンジン経由の再生はここを通らず、呼び出し側の速度指定が優先される。
 */
class TextPlayer {
    private static final String TAG = "BoiboKun";
    static final int PITCH = 100;

    interface Listener {
        /** 再生進捗（任意スレッドから呼ばれる）。 */
        default void onProgress(int index, int total) { }
        /** 再生終了（完了・停止・失敗いずれも。任意スレッドから呼ばれる）。 */
        void onDone(Exception error);
    }

    private final Context context;
    private final Listener listener;
    private volatile boolean stopRequested = false;
    private volatile boolean playing = false;
    private AudioTrack track;
    private final ExecutorService synthExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "boibokun-player-synth");
        t.setDaemon(true);
        return t;
    });

    TextPlayer(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    boolean isPlaying() {
        return playing;
    }

    /** 別スレッドで再生を開始する。文が空なら即 onDone。 */
    void start(String text) {
        start(text, null);
    }

    /**
     * 声を指定して再生を開始する（試聴用。選択状態は変えない）。
     * entry が null なら選択中の声。速度は設定値（VoicePrefs）を適用する。
     */
    void start(String text, VoiceCatalog.Entry entry) {
        List<String> sentences = BoiboTtsService.splitSentences(text);
        if (sentences.isEmpty()) {
            listener.onDone(null);
            return;
        }
        stopRequested = false;
        playing = true;
        // 再生開始時点の設定速度を固定する（再生中の変更は次回から）
        int speechRate = VoicePrefs.speedPercent(context);
        new Thread(() -> playAll(sentences, speechRate, entry), "boibokun-player").start();
    }

    void stop() {
        stopRequested = true;
        releaseTrack();
    }

    /**
     * 再生中フラグが張り付いたときの強制解除（ウォッチドッグ用）。
     * 合成待ち等で playAll が戻らなくても、次の再生を開始できるようにする。
     */
    void forceReset() {
        stopRequested = true;
        playing = false;
        releaseTrack();
    }

    void shutdown() {
        stop();
        synthExecutor.shutdownNow();
    }

    private void playAll(List<String> sentences, int speechRate, VoiceCatalog.Entry entry) {
        Exception error = null;
        try {
            VoicevoxEngine engine = VoicevoxEngine.get(context);
            // 最初の文の合成を先に投げ、AudioTrack生成と並行させる
            Future<byte[]> next = submitSynth(engine, sentences.get(0), speechRate, entry);
            int minBuf = AudioTrack.getMinBufferSize(
                    VoicevoxEngine.SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(VoicevoxEngine.SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build())
                    .setBufferSizeInBytes(Math.max(minBuf, VoicevoxEngine.SAMPLE_RATE * 2))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            track.play();

            long writtenFrames = 0;
            // 先読み: 次文の合成を別スレッドで進めながら現在文を再生する
            for (int i = 0; i < sentences.size() && !stopRequested; i++) {
                listener.onProgress(i, sentences.size());
                // 合成が固まっても再生スレッドごと張り付かないよう上限を付ける
                byte[] pcm = next.get(30, java.util.concurrent.TimeUnit.SECONDS);
                if (i + 1 < sentences.size() && !stopRequested) {
                    next = submitSynth(engine, sentences.get(i + 1), speechRate, entry);
                }
                int offset = 0;
                while (offset < pcm.length && !stopRequested && track != null) {
                    int written = track.write(pcm, offset, pcm.length - offset);
                    if (written < 0) {
                        stopRequested = true;
                        break;
                    }
                    offset += written;
                    writtenFrames += written / 2;
                }
            }
            if (!stopRequested && track != null) {
                // 書き込んだ音声が鳴り終わるまで待つ（想定時間+10秒で打ち切り、
                // 再生ヘッドが進まない異常でも張り付かない）
                long waitDeadline = System.currentTimeMillis()
                        + writtenFrames * 1000L / VoicevoxEngine.SAMPLE_RATE + 10000;
                while (!stopRequested && track != null
                        && track.getPlaybackHeadPosition() < writtenFrames
                        && System.currentTimeMillis() < waitDeadline) {
                    Thread.sleep(50);
                }
            }
        } catch (Exception e) {
            if (!stopRequested) {
                Log.e(TAG, "text player failed", e);
                error = e;
            }
        } finally {
            playing = false;
            releaseTrack();
            listener.onDone(error);
        }
    }

    private Future<byte[]> submitSynth(VoicevoxEngine engine, String sentence, int speechRate,
                                       VoiceCatalog.Entry entry) {
        return synthExecutor.submit(() -> entry == null
                ? engine.synthesizePcm(sentence, speechRate, PITCH)
                : engine.synthesizePcmForEntry(sentence, speechRate, PITCH, entry));
    }

    private synchronized void releaseTrack() {
        if (track != null) {
            try {
                track.pause();
                track.flush();
                track.release();
            } catch (Exception ignored) {
            }
            track = null;
        }
    }
}
