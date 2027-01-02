package jp.boibokun.tts;

/**
 * 高速フーリエ変換（長さは2のべき乗、その場で書き換える）。
 * 声を混ぜるときの音色の分析と、音色の差を掛けるのに使う。
 */
final class Fft {
    final int size;
    private final float[] cos;
    private final float[] sin;
    private final int[] reversed;

    Fft(int size) {
        if (size < 2 || Integer.bitCount(size) != 1) {
            throw new IllegalArgumentException("size: " + size);
        }
        this.size = size;
        cos = new float[size / 2];
        sin = new float[size / 2];
        for (int i = 0; i < size / 2; i++) {
            cos[i] = (float) Math.cos(2 * Math.PI * i / size);
            sin[i] = (float) -Math.sin(2 * Math.PI * i / size);
        }
        reversed = new int[size];
        int bits = Integer.numberOfTrailingZeros(size);
        for (int i = 0; i < size; i++) reversed[i] = Integer.reverse(i) >>> (32 - bits);
    }

    /** 実部 re と虚部 im を変換する。 */
    void forward(float[] re, float[] im) {
        for (int i = 0; i < size; i++) {
            int j = reversed[i];
            if (j > i) {
                float t = re[i];
                re[i] = re[j];
                re[j] = t;
                t = im[i];
                im[i] = im[j];
                im[j] = t;
            }
        }
        for (int half = 1; half < size; half *= 2) {
            int stride = size / (half * 2);
            for (int k = 0; k < half; k++) {
                float c = cos[k * stride];
                float s = sin[k * stride];
                for (int a = k; a < size; a += half * 2) {
                    int b = a + half;
                    float x = re[b] * c - im[b] * s;
                    float y = re[b] * s + im[b] * c;
                    re[b] = re[a] - x;
                    im[b] = im[a] - y;
                    re[a] += x;
                    im[a] += y;
                }
            }
        }
    }

    /** 逆変換。forward の後に呼ぶと元に戻る。 */
    void inverse(float[] re, float[] im) {
        // 実部と虚部を入れ替えた順変換は、逆変換の size 倍になる
        forward(im, re);
        for (int i = 0; i < size; i++) {
            re[i] /= size;
            im[i] /= size;
        }
    }
}
