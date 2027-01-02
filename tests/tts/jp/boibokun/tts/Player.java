package jp.boibokun.tts;

import android.speech.tts.SynthesisCallback;
import android.speech.tts.TextToSpeech;

import java.io.ByteArrayOutputStream;
import java.util.*;

/**
 * Android がエンジンから音を受け取って鳴らす部分の代わり。
 * 受け取るのは未再生が0.5秒を超えるまで、鳴り始めるのは8192バイト
 * （約0.17秒）たまってから、途切れたら同じだけたまり直すまで無音、という
 * 動きを AOSP の SynthesisPlaybackQueueItem / BlockingAudioTrack に合わせた。
 */
public class Player implements SynthesisCallback {
    private static final int TRACK = 8192;
    private static final double BYTES_PER_MS = 48;
    private final long t0 = System.nanoTime();
    private final ArrayDeque<byte[]> list = new ArrayDeque<>();
    final ByteArrayOutputStream received = new ByteArrayOutputStream();
    private int unconsumed;
    private boolean done, stopped;
    boolean error, doneCalled;
    /** 鳴り始め（ms）と、途中で無音になった長さ（ms）。 */
    double firstSoundMs = -1, firstDataMs = -1, endMs = -1;
    final List<Double> gaps = new ArrayList<>();
    private final Thread thread = new Thread(this::play);

    double now() { return (System.nanoTime() - t0) / 1e6; }

    private void play() {
        byte[] head = null;
        int off = 0;
        double track = 0, last = now(), silentFrom = -1;
        boolean playing = false;
        while (true) {
            double t = now();
            if (playing) {
                track -= (t - last) * BYTES_PER_MS;
                if (track <= 0) {
                    track = 0;
                    playing = false;
                    silentFrom = t;
                }
            }
            last = t;
            synchronized (this) {
                if (stopped) break;
                while (track < TRACK) {
                    if (head == null) {
                        head = list.poll();
                        if (head == null) break;
                        unconsumed -= head.length;
                        off = 0;
                        notifyAll();
                    }
                    int n = (int) Math.min(head.length - off, Math.ceil(TRACK - track));
                    track += n;
                    off += n;
                    if (off == head.length) head = null;
                }
                boolean end = done && head == null && list.isEmpty();
                if (!playing && track > 0 && (track >= TRACK - 2 || end)) {
                    playing = true;
                    if (firstSoundMs < 0) firstSoundMs = t;
                    else if (silentFrom >= 0) gaps.add(t - silentFrom);
                }
                if (end && track <= 0) break;
            }
            try { Thread.sleep(2); } catch (InterruptedException e) { break; }
        }
        endMs = now();
    }

    @Override public int getMaxBufferSize() { return TRACK; }

    @Override public int start(int rate, int format, int channels) {
        thread.start();
        return stopped ? TextToSpeech.STOPPED : TextToSpeech.SUCCESS;
    }

    @Override public synchronized int audioAvailable(byte[] b, int off, int len) {
        if (len > TRACK || len <= 0) throw new IllegalArgumentException("len=" + len);
        while (unconsumed / BYTES_PER_MS > 500 && !stopped) {
            try { wait(); } catch (InterruptedException e) { return TextToSpeech.ERROR; }
        }
        if (stopped) return TextToSpeech.STOPPED;
        if (firstDataMs < 0) firstDataMs = now();
        received.write(b, off, len);
        list.add(Arrays.copyOfRange(b, off, off + len));
        unconsumed += len;
        return TextToSpeech.SUCCESS;
    }

    @Override public synchronized int done() {
        doneCalled = true;
        done = true;
        return stopped ? TextToSpeech.STOPPED : TextToSpeech.SUCCESS;
    }

    @Override public synchronized void error() { error = true; done = true; }

    synchronized void stop() {
        stopped = true;
        notifyAll();
    }

    void await() throws InterruptedException { thread.join(); }
}
