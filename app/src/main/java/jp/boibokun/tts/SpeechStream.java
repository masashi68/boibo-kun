package jp.boibokun.tts;

import java.util.ArrayDeque;
import java.util.List;

/**
 * TTSエンジンとして受けた1回の依頼を、少しずつ音にして渡す。
 *
 * produce() を合成用のスレッドで動かし、take() で順に受け取る。抑揚は文全体で
 * 決めてから音だけを区切って作るので、丸ごと作ったときと同じ音になる。
 * 止める印は依頼ごとに持つ。前の依頼の作りかけが、次の依頼に混ざらない。
 */
final class SpeechStream {
    /** 声を作る側。 */
    interface Maker<T> {
        /** 文全体の抑揚を決め、音にする前の形まで作る。 */
        T prepare(String sentence) throws Exception;
        /** 長さ（フレーム）。 */
        int frames(T speech);
        /** from から to の手前までを音（16bit・モノラル）にし、かかった時間を
         * SpeechPace に覚えさせる。 */
        byte[] render(T speech, int from, int to) throws Exception;
        /** この文のあとに足す無音（バイト数）。 */
        int silenceAfter(T speech);
    }

    /** 渡していない音がこれより多い間は、先を作るのを休む（約6秒）。 */
    private static final int AHEAD_BYTES = VoicevoxEngine.SAMPLE_RATE * 2 * 6;

    private final List<String> sentences;
    private final SpeechPace pace;
    // 以下は this で保護
    private final ArrayDeque<byte[]> queue = new ArrayDeque<>();
    private int queuedBytes;
    private boolean finished;
    private boolean cancelled;
    private Exception error;
    /** 作った音が鳴り終わる見込みの時刻（ナノ秒）。 */
    private long playEndNs;

    // 診断用。音が出るまでの内訳と、途中で足りなくなった回数
    volatile long prepareMs = -1;
    volatile long firstRenderMs = -1;
    volatile int gaps;

    /** @param leftMs 前の依頼の音がまだ鳴っている見込みの時間 */
    SpeechStream(List<String> sentences, SpeechPace pace, double leftMs) {
        this.sentences = sentences;
        this.pace = pace;
        playEndNs = System.nanoTime() + (long) (leftMs * 1e6);
    }

    /**
     * 全部の文を順に作る。合成用のスレッドで呼ぶ。
     *
     * @param lead 最初に鳴らす無音（バイト数）。その間に最初の音を作る
     */
    <T> void produce(Maker<T> maker, int lead) {
        try {
            put(new byte[lead], false);
            for (String sentence : sentences) {
                if (!awaitRoom()) return;
                long t0 = System.nanoTime();
                T speech = maker.prepare(sentence);
                if (prepareMs < 0) prepareMs = (System.nanoTime() - t0) / 1_000_000;
                int length = maker.frames(speech);
                int from = 0;
                while (from < length) {
                    if (!awaitRoom()) return;
                    long t1 = System.nanoTime();
                    int n = pace.next(length - from, leftMs(), from == 0);
                    byte[] pcm = maker.render(speech, from, from + n);
                    long ns = System.nanoTime() - t1;
                    if (firstRenderMs < 0) firstRenderMs = ns / 1_000_000;
                    put(pcm, from > 0);
                    from += n;
                }
                put(new byte[maker.silenceAfter(speech)], false);
            }
        } catch (Throwable t) {
            synchronized (this) {
                error = t instanceof Exception ? (Exception) t : new RuntimeException(t);
            }
        } finally {
            synchronized (this) {
                finished = true;
                notifyAll();
            }
        }
    }

    /** 次の音。全部渡し終えたか、止められたら null。 */
    synchronized byte[] take() throws Exception {
        while (queue.isEmpty() && !finished && !cancelled) wait();
        if (cancelled) return null;
        byte[] pcm = queue.poll();
        if (pcm != null) {
            queuedBytes -= pcm.length;
            notifyAll();
            return pcm;
        }
        if (error != null) throw error;
        return null;
    }

    /** 止める。作っている途中の1区切りを終えたら、続きは作らない。 */
    synchronized void cancel() {
        cancelled = true;
        queue.clear();
        notifyAll();
    }

    /** 作った音がまだ鳴っている見込みの時間（ミリ秒）。止めたあとは0。 */
    synchronized double leftMs() {
        return cancelled ? 0 : Math.max(0, (playEndNs - System.nanoTime()) / 1e6);
    }

    private synchronized void put(byte[] pcm, boolean midSentence) {
        if (cancelled || pcm.length == 0) return;
        long now = System.nanoTime();
        if (playEndNs < now) {
            if (midSentence) {
                gaps++;
                pace.gap((now - playEndNs) / 1e6);
            }
            playEndNs = now;
        }
        playEndNs += pcm.length / 2 * 1_000_000_000L / VoicevoxEngine.SAMPLE_RATE;
        queue.add(pcm);
        queuedBytes += pcm.length;
        notifyAll();
    }

    /** 渡していない音が減るまで待つ。止められたら false。 */
    private synchronized boolean awaitRoom() throws InterruptedException {
        while (queuedBytes > AHEAD_BYTES && !cancelled) wait();
        return !cancelled;
    }
}
