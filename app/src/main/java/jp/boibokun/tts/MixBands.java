package jp.boibokun.tts;

/**
 * 1か所の音の強さを、32個の帯に分けて表す。
 *
 * 音色の差は、同じ「あ」でも、明るく出したときと、こもったときで変わる。
 * 元の声がいまどう出ているかをこの32個で見て、差を細かく直すのに使う。
 */
final class MixBands {
    static final int COUNT = 32;
    /** 帯の一番狭い幅（Hz）。狭いと、声の高さが変わっただけで値が動く。 */
    private static final double NARROW = 300;

    private final int[] start = new int[COUNT];
    private final float[][] weight = new float[COUNT][];

    /** @param bins 強さの点の数。0Hz から 12kHz までを等間隔に分けたもの */
    MixBands(int bins) {
        double step = VoicevoxEngine.SAMPLE_RATE / 2.0 / (bins - 1);
        // 帯の幅に比例した間隔で、中心を並べる
        int fine = 2400;
        double[] place = new double[fine + 1];
        for (int i = 1; i <= fine; i++) {
            place[i] = place[i - 1] + 1 / width(hertz(i, fine));
        }
        int i = 0;
        for (int c = 0; c < COUNT; c++) {
            double goal = place[fine] * c / (COUNT - 1);
            while (i < fine && place[i] < goal) i++;
            double center = hertz(i, fine);
            double w = width(center);
            int from = Math.max(0, (int) Math.ceil((center - w) / step));
            int to = Math.min(bins - 1, (int) Math.floor((center + w) / step));
            float[] v = new float[to - from + 1];
            float sum = 0;
            for (int k = 0; k < v.length; k++) {
                v[k] = (float) Math.max(0, 1 - Math.abs((from + k) * step - center) / w);
                sum += v[k];
            }
            for (int k = 0; k < v.length; k++) v[k] /= sum;
            start[c] = from;
            weight[c] = v;
        }
    }

    private static double hertz(int i, int fine) {
        return VoicevoxEngine.SAMPLE_RATE / 2.0 * i / fine;
    }

    /** 中心が hz の帯の、片側の幅（Hz）。高い音ほど広い。 */
    private static double width(double hz) {
        return Math.max(NARROW, hz * 0.18 + 50);
    }

    /**
     * 強さ power を帯ごとにまとめ、デシベルで out（COUNT 個）に書く。
     * 平均を0にするので、音量の設定を変えても同じ値になる。
     */
    void levels(float[] power, float[] out) {
        float mean = 0;
        for (int c = 0; c < COUNT; c++) {
            float[] w = weight[c];
            float sum = 0;
            for (int k = 0; k < w.length; k++) sum += power[start[c] + k] * w[k];
            // 足す1は、16bitの音では聞こえない小ささ
            out[c] = (float) (10 * Math.log10(sum + 1));
            mean += out[c];
        }
        mean /= COUNT;
        for (int c = 0; c < COUNT; c++) out[c] -= mean;
    }
}
