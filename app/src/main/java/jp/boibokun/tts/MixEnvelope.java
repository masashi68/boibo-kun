package jp.boibokun.tts;

import java.util.Arrays;

/**
 * 声の音色（スペクトル包絡）を測る。声帯の震えで出る細かい縞を、声の高さに
 * 合わせた幅でならし、口の形で決まる大まかな形だけを残す。
 */
final class MixEnvelope {
    private static final int SIZE = 1024;
    private static final int BINS = SIZE / 2 + 1;
    private static final int STEP = (BINS - 1) / (MixFilter.BANDS - 1);
    /** 高さの分からない所（息の音など）で使う、ならす幅（Hz）。 */
    private static final double DEFAULT_PITCH = 250;
    /** 窓（高さ3周期分）が SIZE に収まる、一番低い高さ。 */
    private static final double MIN_PITCH = 72;

    private final Fft fft = new Fft(SIZE);
    private final float[] re = new float[SIZE];
    private final float[] im = new float[SIZE];
    private final double[] power = new double[BINS];
    private final double[] sum = new double[BINS * 3 + 1];

    /**
     * 標本 center のまわりの音色を、デシベルで out（MixFilter.BANDS 個）に書く。
     *
     * @param pitch その場所の声の高さ（Hz）。分からなければ0
     * @return その場所の音の大きさ（デシベル、16bitの最大が0）
     */
    double measure(short[] wave, int center, double pitch, float[] out) {
        double f0 = pitch <= 0 ? DEFAULT_PITCH : Math.max(MIN_PITCH, pitch);
        int half = (int) Math.round(1.5 * VoicevoxEngine.SAMPLE_RATE / f0);
        Arrays.fill(re, 0);
        Arrays.fill(im, 0);
        double weight = 0;
        double mean = 0;
        for (int i = -half; i <= half; i++) {
            double w = 0.5 + 0.5 * Math.cos(Math.PI * i / (half + 1));
            mean += sample(wave, center + i) * w;
            weight += w;
        }
        mean /= weight;
        double energy = 0;
        double norm = 0;
        for (int i = -half; i <= half; i++) {
            double w = 0.5 + 0.5 * Math.cos(Math.PI * i / (half + 1));
            double v = (sample(wave, center + i) - mean) * w;
            re[i + half] = (float) v;
            energy += v * v;
            norm += w * w;
        }
        fft.forward(re, im);
        for (int k = 0; k < BINS; k++) {
            power[k] = ((double) re[k] * re[k] + (double) im[k] * im[k]) / norm;
        }
        double width = f0 * SIZE / VoicevoxEngine.SAMPLE_RATE;
        smooth(power, width * 2 / 3);
        for (int k = 0; k < BINS; k++) {
            power[k] = 10 * Math.log10(power[k] + 1e-12);
        }
        smooth(power, width);
        for (int b = 0; b < MixFilter.BANDS; b++) out[b] = (float) power[b * STEP];
        return 10 * Math.log10(energy / norm + 1e-12);
    }

    private static double sample(short[] wave, int i) {
        return i < 0 || i >= wave.length ? 0 : wave[i] / 32768.0;
    }

    /** 幅 width（点の数）の平均でならす。両端は折り返して続いているとみなす。 */
    private void smooth(double[] v, double width) {
        int n = BINS - 1;
        // sum[i] は、折り返した列の先頭から i 個の合計。先頭は -n 番目の点
        sum[0] = 0;
        for (int i = 0; i < 3 * n; i++) {
            int k = Math.abs(i - n);
            if (k > n) k = 2 * n - k;
            sum[i + 1] = sum[i] + v[k];
        }
        double h = Math.min(width, n) / 2;
        for (int k = 0; k <= n; k++) {
            v[k] = (area(k + h) - area(k - h)) / (2 * h);
        }
    }

    /** 点の間も同じ値が続くとみた、左端から x までの面積。 */
    private double area(double x) {
        double p = x + 0.5 + (BINS - 1);
        int i = (int) Math.floor(p);
        i = Math.max(0, Math.min(3 * (BINS - 1) - 1, i));
        return sum[i] + (sum[i + 1] - sum[i]) * (p - i);
    }
}
