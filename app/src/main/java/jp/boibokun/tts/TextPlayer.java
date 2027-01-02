package jp.boibokun.tts;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * テキストを選択中の声・設定速度・声の調整（VoicePrefs）で読み上げる
 * 共通再生器。文分割し、再生中に次文を先読み合成する。
 * ReadTextActivity（PROCESS_TEXT/共有）とユーザー補助サービス
 * （常駐選択読み上げ・Muse自動読み上げ）の両方から使う。
 * TTSエンジン経由の再生はここを通らず、呼び出し側の速度指定が優先される。
 *
 * 再生ごとに Session（停止フラグ・AudioTrack・音声フォーカス・リスナー）を
 * 分ける。再生中に次の start が来たら旧セッションを止めて置き換え、
 * 旧スレッドの後始末は自分のセッション分だけを行い、新しい再生の
 * track や再生中状態には触らない。置き換えられた旧セッションの
 * onDone は呼ばない（新しい再生の onDone が代わりに届く）。
 *
 * 再生前に音声フォーカス（GAIN_TRANSIENT_MAY_DUCK）を取得し、終了時に
 * 解放する。音楽はダッキングされ、通話中など取得できない場合は
 * 重ねて鳴らさず失敗として onDone する。再生中にフォーカスを失ったら
 * （通話着信など）その再生を止め、ダッキング要求なら音量を下げる。
 */
class TextPlayer {
    private static final String TAG = "BoiboKun";
    static final int PITCH = 100;
    private static final float DUCK_VOLUME = 0.2f;
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    /** 音声フォーカスを取れない／再生中に失った（通話中・着信など）。
     * 呼び出し側は項目を消さず、時間を空けて再試行できる。 */
    static final class FocusUnavailableException extends RuntimeException {
        FocusUnavailableException(String message) { super(message); }
    }

    interface Listener {
        /** 再生進捗（任意スレッドから呼ばれる）。 */
        default void onProgress(int index, int total) { }
        /** 最初の音が鳴り始めた（任意スレッド）。synthMs は開始から
         * 最初の文の音声が用意できるまでの時間。診断の内訳用。 */
        default void onPlaybackStarted(long synthMs) { }
        /** 再生終了（完了・停止・失敗いずれも。任意スレッドから呼ばれる）。 */
        void onDone(Exception error);
    }

    /** 1回の再生分の状態。再生スレッドと停止要求側で共有する。 */
    private static final class Session {
        final long id;
        final Listener listener;
        volatile boolean stopRequested = false;
        volatile boolean focusLost = false;
        volatile boolean userStopped = false;
        volatile AudioTrack track;
        volatile boolean ducked = false;
        boolean allSubmitted = false; // lock で保護
        // focusRequest / focusAbandoned は this で同期して読み書きする
        AudioFocusRequest focusRequest;
        boolean focusAbandoned = false;

        Session(long id, Listener listener) {
            this.id = id;
            this.listener = listener;
        }
    }

    private final Context context;
    private final Listener listener;
    private final Object lock = new Object();
    /** 現在の再生セッション（lock で保護）。null なら再生していない。 */
    private Session current;
    /** 最後に開始したセッションの id（lock で保護）。旧 onDone の抑制判定用。 */
    private long latestSessionId = 0;
    /** 最後に再生を終えた時刻。続けて読んでいる間は「読み始めの間」を入れない。 */
    private volatile long lastEndedAtMs = 0;
    private final ExecutorService synthExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "boibokun-player-synth");
        t.setDaemon(true);
        return t;
    });

    TextPlayer(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    // 次の項目の最初の文の先読み（lock で保護）。再生中に次項目の
    // 最初の文を合成しておき、項目の切り替わりで無音にならないように
    // する。今の再生の文を常に優先し、全文を合成に出し終えてから
    // 先読みを合成に出す（flushPrefetch）。
    private String prefetchSentence;
    private int prefetchRate;
    private VoiceTuning prefetchTuning;
    private String prefetchKey;
    private Future<byte[]> prefetchFuture;

    /**
     * 次に読む項目の最初の文を先読み合成する。同じ文・声・速度・調整の
     * 先読みが既にあれば何もしない。別の先読みがあれば捨てる。
     * 実際に合成に出すのは、今の再生の全文を出し終えてから。
     */
    void prefetch(String text) {
        if (text == null) return;
        List<String> sentences = playUnits(text);
        if (sentences.isEmpty()) return;
        int rate = VoicePrefs.speedPercent(context);
        VoiceTuning tuning = VoicePrefs.tuning(context);
        String key = voiceKey(sentences.get(0), rate, tuning);
        synchronized (lock) {
            if (key.equals(prefetchKey)) return;
            if (prefetchFuture != null) prefetchFuture.cancel(false);
            prefetchFuture = null;
            prefetchKey = key;
            prefetchSentence = sentences.get(0);
            prefetchRate = rate;
            prefetchTuning = tuning;
        }
        flushPrefetch();
    }

    /**
     * 合成の単位に分ける。文ごとに分けた後、20字を超える文は読点でも
     * 分ける。長い文を丸ごと合成すると、読み始めまで数秒かかるため。
     */
    static List<String> playUnits(String text) {
        List<String> units = new ArrayList<>();
        for (String s : BoiboTtsService.splitSentences(text)) {
            int begin = 0;
            if (s.length() > 20) {
                for (int i = 0; i < s.length(); i++) {
                    if (s.charAt(i) == '、' && i + 1 - begin >= 8
                            && s.length() - i - 1 >= 5) {
                        units.add(s.substring(begin, i + 1));
                        begin = i + 1;
                    }
                }
            }
            units.add(s.substring(begin));
        }
        return units;
    }

    private String voiceKey(String sentence, int speechRate, VoiceTuning tuning) {
        return speechRate + "|" + VoicePrefs.selectedEntry(context).styleId
                + "|" + tuning.key() + "|" + YomiDict.revision() + "|" + sentence;
    }

    /** 今の再生の全文を合成に出し終えていたら、先読みを合成に出す。 */
    private void flushPrefetch() {
        synchronized (lock) {
            if (prefetchKey == null || prefetchFuture != null) return;
            if (current != null && !current.allSubmitted) return;
            final String sentence = prefetchSentence;
            final int rate = prefetchRate;
            final VoiceTuning tuning = prefetchTuning;
            try {
                prefetchFuture = synthExecutor.submit(() ->
                        VoicevoxEngine.get(context)
                                .synthesizePcm(sentence, rate, PITCH, tuning));
            } catch (java.util.concurrent.RejectedExecutionException ignored) {
                // shutdown 後。先読みは捨て、通常合成に任せる
                prefetchKey = null;
                prefetchSentence = null;
            }
        }
    }

    /**
     * 先読み済み（または合成中）なら取り出す。違えば捨てる。
     * start() の時点で同期的に取り出すこと。再生スレッド側で取り出すと、
     * start 直後に次項目用に仕掛けた先読みを今の再生が誤って
     * 捨ててしまう競合がある。声指定（試聴）の再生では先読みに触らない。
     */
    private Future<byte[]> takePrefetch(String sentence, int speechRate,
                                        VoiceTuning tuning, VoiceCatalog.Entry entry) {
        if (entry != null) return null;
        synchronized (lock) {
            Future<byte[]> f = prefetchFuture;
            boolean hit = f != null
                    && voiceKey(sentence, speechRate, tuning).equals(prefetchKey);
            if (f != null && !hit) f.cancel(false);
            prefetchFuture = null;
            prefetchKey = null;
            prefetchSentence = null;
            return hit ? f : null;
        }
    }

    boolean isPlaying() {
        synchronized (lock) {
            return current != null;
        }
    }

    /** 別スレッドで再生を開始する。文が空なら即 onDone。 */
    void start(String text) {
        start(text, null, null);
    }

    /**
     * 声を指定して再生を開始する（試聴用。選択状態は変えない）。
     * entry が null なら選択中の声。速度は設定値（VoicePrefs）を適用する。
     */
    void start(String text, VoiceCatalog.Entry entry) {
        start(text, entry, null);
    }

    /**
     * リスナーを指定して再生を開始する。sessionListener が null なら
     * コンストラクタのリスナーを使う。再生ごとにリスナーを渡せば、
     * コールバックがその再生の世代・対象を捕捉できる。
     * 再生中に呼ばれたら旧再生を止めて置き換える。
     */
    void start(String text, VoiceCatalog.Entry entry, Listener sessionListener) {
        Listener effective = sessionListener != null ? sessionListener : listener;
        List<String> sentences = playUnits(text);
        if (sentences.isEmpty()) {
            effective.onDone(null);
            return;
        }
        // 再生開始時点の設定速度と調整を固定する（再生中の変更は次回から）
        int speechRate = VoicePrefs.speedPercent(context);
        VoiceTuning tuning = VoicePrefs.tuning(context);
        // 先読みはここで同期的に取り出す（次項目用の先読みを
        // 再生スレッドが誤って捨てる競合を防ぐ）
        Future<byte[]> ready = takePrefetch(
                sentences.get(0), speechRate, tuning, entry);
        Session session;
        synchronized (lock) {
            session = new Session(++latestSessionId, effective);
            Session old = current;
            current = session;
            if (old != null) {
                old.userStopped = true;
                // 旧再生を止める。旧スレッドの後始末は旧セッション分だけに
                // 閉じているので、新しい再生には影響しない。
                // フォーカス取得中の旧スレッドと直列化するため lock 内で行う
                stopSession(old);
            }
        }
        new Thread(() -> playAll(session, sentences, speechRate, tuning, entry, ready),
                "boibokun-player").start();
    }

    void stop() {
        Session session;
        synchronized (lock) {
            session = current;
        }
        if (session != null) {
            session.userStopped = true;
            stopSession(session);
        }
    }

    /**
     * 再生中フラグが張り付いたときの強制解除（ウォッチドッグ用）。
     * 合成待ち等で playAll が戻らなくても、次の再生を開始できるようにする。
     * 旧スレッドが後から戻っても、新しい再生の状態には触らない。
     */
    void forceReset() {
        Session session;
        synchronized (lock) {
            session = current;
            current = null;
        }
        if (session != null) {
            session.userStopped = true;
            stopSession(session);
        }
    }

    void shutdown() {
        stop();
        synthExecutor.shutdownNow();
    }

    /** セッションに停止を要求し、その track と音声フォーカスを解放する。 */
    private void stopSession(Session session) {
        session.stopRequested = true;
        releaseTrack(session);
        abandonFocus(session);
    }

    private void playAll(Session session, List<String> sentences, int speechRate,
                         VoiceTuning tuning, VoiceCatalog.Entry entry,
                         Future<byte[]> ready) {
        Exception error = null;
        long playStartedAtMs = System.currentTimeMillis();
        try {
            VoicevoxEngine engine = VoicevoxEngine.get(context);
            // 最初の文は先読み済みならそれを使い、無ければ合成を先に
            // 投げてAudioTrack生成と並行させる
            Future<byte[]> next = ready != null ? ready
                    : submitSynth(engine, sentences.get(0), speechRate, tuning, entry);
            int minBuf = AudioTrack.getMinBufferSize(
                    VoicevoxEngine.SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            AudioTrack track = new AudioTrack.Builder()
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
            session.track = track;
            // ストリーム再生は、既定では書いた量がバッファ容量（約1秒）に
            // 達するまで鳴り始めない。「はい」等の短い音声が鳴らず、最初の
            // 短い文も次の文を待ってしまうので、0.1秒分で鳴らし始める。
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                try {
                    track.setStartThresholdInFrames(
                            VoicevoxEngine.SAMPLE_RATE / 10);
                } catch (Exception e) {
                    Log.e(TAG, "setStartThresholdInFrames failed", e);
                }
            }
            if (session.stopRequested) {
                // track 生成前に停止要求が来ていた（stop 側は track を
                // 見られていない）ので、自分で片付けて終わる
                releaseTrack(session);
                return;
            }

            long writtenFrames = 0;
            boolean started = false;
            // 先読み: 次文の合成を別スレッドで進めながら現在文を再生する
            for (int i = 0; i < sentences.size() && !session.stopRequested; i++) {
                session.listener.onProgress(i, sentences.size());
                // 合成が固まっても再生スレッドごと張り付かないよう上限を付ける
                byte[] pcm;
                try {
                    pcm = next.get(30, java.util.concurrent.TimeUnit.SECONDS);
                } catch (java.util.concurrent.ExecutionException e) {
                    if (i != 0 || ready == null) throw e;
                    // 先読みが失敗していたら、その文だけ作り直す
                    pcm = submitSynth(engine, sentences.get(0), speechRate, tuning, entry)
                            .get(30, java.util.concurrent.TimeUnit.SECONDS);
                }
                if (i + 1 < sentences.size() && !session.stopRequested) {
                    next = submitSynth(engine, sentences.get(i + 1),
                            speechRate, tuning, entry);
                }
                if (i + 2 >= sentences.size()) {
                    // 今の再生の全文を合成に出し終えた。次項目の先読みを
                    // 合成に出してよい（今の文が常に優先される）。
                    synchronized (lock) { session.allSubmitted = true; }
                    flushPrefetch();
                }
                if (!started) {
                    if (session.stopRequested) break;
                    // 最初の音声が用意できてからフォーカスを取り、鳴らし始める
                    // （合成待ちの間、音楽をダッキングし続けないため）
                    requestFocus(session);
                    if (session.stopRequested) break;
                    track.play();
                    if (session.ducked) track.setVolume(DUCK_VOLUME);
                    started = true;
                    session.listener.onPlaybackStarted(Math.max(0,
                            System.currentTimeMillis() - playStartedAtMs));
                    if (playStartedAtMs - lastEndedAtMs > VoiceTuning.LEAD_AFTER_MS) {
                        writtenFrames += writeSilence(session, track,
                                tuning.leadBytes(speechRate));
                    }
                }
                int offset = 0;
                while (offset < pcm.length && !session.stopRequested) {
                    int written = track.write(pcm, offset, pcm.length - offset);
                    if (written < 0) {
                        session.stopRequested = true;
                        break;
                    }
                    offset += written;
                    writtenFrames += written / 2;
                }
                // 読点で分けた所には、丸ごと合成したときに近い間を入れる。
                // 文の終わりには、調整で長くした分だけ足す（標準なら0）
                writtenFrames += writeSilence(session, track,
                        i + 1 < sentences.size() && sentences.get(i).endsWith("、")
                                ? tuning.commaBytes(speechRate)
                                : tuning.gapBytes(sentences.get(i), speechRate));
            }
            if (started && !session.stopRequested) {
                // 書き込んだ音声が鳴り終わるまで待つ（想定時間+10秒で打ち切り、
                // 再生ヘッドが進まない異常でも張り付かない）
                long waitDeadline = System.currentTimeMillis()
                        + writtenFrames * 1000L / VoicevoxEngine.SAMPLE_RATE + 10000;
                // バッファ容量に満たない音声も必ず鳴るよう、後ろに無音を足して
                // 容量まで満たす（Android 11以前、途切れた後の再開でも効く）。
                // 待つのは本文の分だけで、足した無音の終わりは待たない。
                byte[] tail = new byte[Math.max(0, track.getBufferSizeInFrames()) * 2];
                int tailOffset = 0;
                while (!session.stopRequested) {
                    if (tailOffset < tail.length) {
                        int w = track.write(tail, tailOffset,
                                tail.length - tailOffset,
                                AudioTrack.WRITE_NON_BLOCKING);
                        if (w > 0) tailOffset += w;
                    }
                    if (track.getPlaybackHeadPosition() >= writtenFrames) break;
                    if (System.currentTimeMillis() >= waitDeadline) {
                        Log.e(TAG, "playback did not finish in time: frames="
                                + writtenFrames);
                        break;
                    }
                    Thread.sleep(20);
                }
            }
        } catch (Exception e) {
            if (e instanceof FocusUnavailableException) {
                error = e;
            } else if (!session.stopRequested) {
                Log.e(TAG, "text player failed", e);
                error = e;
            }
        } finally {
            if (error == null && session.focusLost && !session.userStopped) {
                // 着信等で止まった分は失敗として伝え、呼び出し側で
                // 項目を保持して再試行できるようにする。
                error = new FocusUnavailableException(
                        "再生中に音声フォーカスを失いました（着信など）");
            }
            releaseTrack(session);
            abandonFocus(session);
            lastEndedAtMs = System.currentTimeMillis();
            boolean notify;
            synchronized (lock) {
                if (current == session) {
                    current = null;
                }
                // 新しい再生に置き換えられていたら onDone は呼ばない
                // （呼び出し側のUIを旧再生の終了で消さないため）
                notify = session.id == latestSessionId;
            }
            if (notify) {
                session.listener.onDone(error);
            }
        }
    }

    /**
     * 音声フォーカスを取得する。取得できない場合（通話中など）は
     * 例外を投げ、重ねて鳴らさない。
     */
    private void requestFocus(Session session) {
        AudioManager audioManager =
                (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audioManager == null) return;
        AudioFocusRequest request = new AudioFocusRequest.Builder(
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(change -> onFocusChange(session, change),
                        MAIN_HANDLER)
                .build();
        // 置き換え（start 内の旧セッション停止）と直列化する。旧セッションが
        // 新しい再生の後からフォーカスを取り直して、新しい再生へ
        // フォーカスロスを飛ばす競合を防ぐ
        synchronized (lock) {
            if (session.stopRequested) return;
            synchronized (session) {
                session.focusRequest = request;
                session.focusAbandoned = false;
            }
            int result = audioManager.requestAudioFocus(request);
            if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                abandonFocus(session);
                throw new FocusUnavailableException(
                        "音声フォーカスを取得できませんでした（通話中など）");
            }
            if (session.stopRequested) {
                // 取得中に停止要求が来ていたら、取った分をすぐ返す
                abandonFocus(session);
            }
        }
    }

    private void onFocusChange(Session session, int change) {
        switch (change) {
            case AudioManager.AUDIOFOCUS_LOSS:
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                // 通話着信など。重ねて鳴らさず、この再生を止める
                session.focusLost = true;
                stopSession(session);
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                session.ducked = true;
                AudioTrack duckTrack = session.track;
                if (duckTrack != null) {
                    try {
                        duckTrack.setVolume(DUCK_VOLUME);
                    } catch (Exception ignored) {
                    }
                }
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                session.ducked = false;
                AudioTrack gainTrack = session.track;
                if (gainTrack != null && !session.stopRequested) {
                    try {
                        gainTrack.setVolume(1.0f);
                    } catch (Exception ignored) {
                    }
                }
                break;
            default:
                break;
        }
    }

    /** セッションの音声フォーカスを一度だけ解放する。 */
    private void abandonFocus(Session session) {
        AudioFocusRequest request;
        synchronized (session) {
            if (session.focusRequest == null || session.focusAbandoned) return;
            session.focusAbandoned = true;
            request = session.focusRequest;
        }
        AudioManager audioManager =
                (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audioManager != null) {
            try {
                audioManager.abandonAudioFocusRequest(request);
            } catch (Exception ignored) {
            }
        }
    }

    private Future<byte[]> submitSynth(VoicevoxEngine engine, String sentence, int speechRate,
                                       VoiceTuning tuning, VoiceCatalog.Entry entry) {
        return synthExecutor.submit(() -> entry == null
                ? engine.synthesizePcm(sentence, speechRate, PITCH, tuning)
                : engine.synthesizePcmForEntry(sentence, speechRate, PITCH, tuning, entry));
    }

    /** 無音を書き込む。停止されたら途中でやめる。戻り値は書けたフレーム数。 */
    private static long writeSilence(Session session, AudioTrack track, int bytes) {
        byte[] silence = new byte[bytes];
        int done = 0;
        while (done < bytes && !session.stopRequested) {
            int w = track.write(silence, done, bytes - done);
            if (w <= 0) break;
            done += w;
        }
        return done / 2;
    }

    /** セッション自分の track だけを解放する。 */
    private void releaseTrack(Session session) {
        AudioTrack track;
        synchronized (session) {
            track = session.track;
            session.track = null;
        }
        if (track != null) {
            try {
                track.pause();
                track.flush();
                track.release();
            } catch (Exception ignored) {
            }
        }
    }
}
