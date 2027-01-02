package jp.boibokun.tts;

import java.util.Arrays;

/**
 * 1人分の声に「もう1人との音色の差」を掛けて、2人を混ぜた声にする。
 *
 * 高さ・抑揚・かすれは元の声のまま、音色（どの周波数がどれだけ強いか）だけを
 * 変える。混ぜ方は VOICEVOX のモーフィングと同じで、強さを割合で足す。
 * 声を分解して作り直すのではなく、元の音に差だけを掛けるので、差が無い所は
 * 元の音がそのまま出る。
 *
 * 音は少しずつ渡せる。どこで区切って渡しても、つなげた結果は同じになる。
 */
final class MixFilter {
    /** VOICEVOX の1フレームの標本数。音色の差は1フレームごとに変わる。 */
    static final int HOP = 256;
    /** 音色の差を表す点の数。0Hz から 12kHz までを等間隔に分ける。 */
    static final int BANDS = 129;
    /** 途中では、渡した長さよりこのフレーム数だけ少なく返る（約0.02秒）。 */
    static final int DELAY = 2;

    private static final int SIZE = HOP * 4;
    /** 強さを測る点の数。 */
    static final int BINS = SIZE / 2 + 1;
    private static final int STEP = SIZE / 2 / (BANDS - 1);
    /** 1回に足し込む長さ。窓（2フレーム）の前後に半フレームずつ広がる。 */
    private static final int SPREAD = HOP * 3;
    /** 先頭の空き。最初のフレームの中心に、1つ目の窓の次の窓が来る。 */
    private static final int LEAD = HOP + HOP / 2;

    /** フレームごとの音色の差。 */
    interface Difference {
        /**
         * frame 番目の差（相手の強さ÷元の強さ、デシベル）を out に書く。
         *
         * @param power 元の声の、そのフレームの強さ（BINS 個）
         * @return 差が無ければ false（out は使わない）
         */
        boolean at(int frame, float[] power, float[] out);
    }

    private static final Fft FFT = new Fft(SIZE);
    private static final float[] WINDOW = new float[HOP * 2];

    static {
        // 1フレームずつずらして足すと、ちょうど1になる
        for (int i = 0; i < WINDOW.length; i++) {
            WINDOW[i] = (float) (0.5 - 0.5 * Math.cos(Math.PI * (i + 0.5) / HOP));
        }
    }

    private final Difference difference;
    private final float rate;
    private final int frames;

    /** まだ使う入力。先頭は window 番目の窓の左端。 */
    private float[] input = new float[LEAD];
    /** 足し込みの途中の出力。先頭は window 番目の窓の左端の半フレーム前。 */
    private float[] pending = new float[SPREAD];
    /** 次に掛ける窓の番号。窓 i の中心は、フレーム i-1 の中心。 */
    private int window;
    /** これから捨てる、先頭の空きの標本数。 */
    private int skip = LEAD + HOP / 2;
    /** 返し終えた標本数。 */
    private long returned;

    private final float[] re = new float[SIZE];
    private final float[] im = new float[SIZE];
    private final float[] power = new float[BINS];
    private final float[] decibel = new float[BANDS];
    private final float[] gain = new float[BANDS];

    /**
     * @param rate   混ぜる割合。0で元の声、1で相手の音色
     * @param frames 文の長さ（フレーム）
     */
    MixFilter(Difference difference, double rate, int frames) {
        this.difference = difference;
        this.rate = (float) Math.max(0, Math.min(1, rate));
        this.frames = frames;
    }

    /**
     * 続きの音（16bit・モノラル）を渡し、混ぜ終えた分を受け取る。
     *
     * @param last 文の最後か。最後なら残りも全部返す
     */
    byte[] process(byte[] pcm, boolean last) {
        int samples = pcm.length / 2;
        int have = input.length;
        input = Arrays.copyOf(input, have + samples + (last ? HOP * 3 : 0));
        for (int i = 0; i < samples; i++) {
            input[have + i] = (short) ((pcm[2 * i] & 0xff) | (pcm[2 * i + 1] << 8));
        }
        int windows = Math.max(0, Math.min(frames + 2 - window,
                input.length / HOP - 1));
        float[] sum = Arrays.copyOf(pending, windows * HOP + SPREAD);
        for (int i = 0; i < windows; i++) {
            add(window++, input, i * HOP, sum, i * HOP);
        }
        input = Arrays.copyOfRange(input, windows * HOP, input.length);
        int ready = last ? sum.length : windows * HOP;
        pending = Arrays.copyOfRange(sum, ready, ready + SPREAD);

        int from = Math.min(skip, ready);
        skip -= from;
        int count = ready - from;
        if (last) count = (int) Math.min(count, (long) frames * HOP - returned);
        returned += count;
        byte[] out = new byte[count * 2];
        for (int i = 0; i < count; i++) {
            int v = Math.max(-32768, Math.min(32767, Math.round(sum[from + i])));
            out[2 * i] = (byte) v;
            out[2 * i + 1] = (byte) (v >> 8);
        }
        return out;
    }

    /** 窓1つ分に差を掛けて sum に足す。sum の at は、窓の左端の半フレーム前。 */
    private void add(int index, float[] in, int from, float[] sum, int at) {
        int frame = Math.max(0, Math.min(frames - 1, index - 1));
        if (rate > 0) spectrum(in, from, re, im, power);
        if (rate == 0 || !difference.at(frame, power, decibel)) {
            for (int i = 0; i < WINDOW.length; i++) {
                sum[at + HOP / 2 + i] += in[from + i] * WINDOW[i];
            }
            return;
        }
        for (int b = 0; b < BANDS; b++) {
            gain[b] = (float) Math.sqrt(
                    1 - rate + rate * Math.pow(10, decibel[b] / 10));
        }
        for (int k = 0; k <= SIZE / 2; k++) {
            int b = Math.min(k / STEP, BANDS - 2);
            float t = (float) (k - b * STEP) / STEP;
            float g = gain[b] + (gain[b + 1] - gain[b]) * t;
            re[k] *= g;
            im[k] *= g;
            if (k > 0 && k < SIZE / 2) {
                re[SIZE - k] *= g;
                im[SIZE - k] *= g;
            }
        }
        FFT.inverse(re, im);
        for (int i = 0; i < SPREAD; i++) sum[at + i] += re[i];
    }

    /** from から窓1つ分の音を周波数に分け、re と im に入れて、強さを power に書く。 */
    private static void spectrum(float[] in, int from, float[] re, float[] im,
            float[] power) {
        Arrays.fill(re, 0);
        Arrays.fill(im, 0);
        for (int i = 0; i < WINDOW.length; i++) {
            re[HOP / 2 + i] = in[from + i] * WINDOW[i];
        }
        FFT.forward(re, im);
        for (int k = 0; k < BINS; k++) power[k] = re[k] * re[k] + im[k] * im[k];
    }

    /** 混ぜるときに Difference へ渡すのと同じ強さを、音の全部について順に渡す。 */
    static void spectra(short[] wave, int frames, Consumer consumer) {
        float[] in = new float[HOP * 2];
        float[] re = new float[SIZE];
        float[] im = new float[SIZE];
        float[] power = new float[BINS];
        for (int f = 0; f < frames; f++) {
            for (int i = 0; i < in.length; i++) {
                int at = f * HOP - HOP / 2 + i;
                in[i] = at < 0 || at >= wave.length ? 0 : wave[at];
            }
            spectrum(in, 0, re, im, power);
            consumer.accept(f, power);
        }
    }

    /** フレームの番号と強さを受け取る。power は次のフレームで書き換わる。 */
    interface Consumer {
        void accept(int frame, float[] power);
    }
}
