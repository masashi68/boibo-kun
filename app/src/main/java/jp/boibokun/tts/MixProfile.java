package jp.boibokun.tts;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 2つの声の音色の差を、音（音素）ごとに覚えたもの。
 *
 * 同じ文を2つの声で1回ずつ読ませて作る（Learner）。読み上げのときは、元の声を
 * 1人分だけ作り、音の並びに合わせてここから差を取り出して掛ける。2人分を
 * 毎回作らないので、混ぜても読み始めはほとんど遅くならない。
 *
 * 差は2段で表す。1段目は、音ごとの差の平均。2段目は、元の声がその音の平均から
 * どれだけずれているかを見て、差を直す量（こもった「あ」なら、差もそれに合わせる）。
 */
final class MixProfile {
    /** 計算のしかたや文を変えたら上げる。古い記録は作り直しになる。 */
    static final int VERSION = 2;
    private static final int MAGIC = 0x424d4958; // "BMIX"
    private static final int PHONEMES = PhonemeFrames.NAMES.length;
    /** 例の少ない音は、似た音の平均に寄せる。その強さ（フレーム数）。 */
    private static final float PRIOR = 4;
    /** 直す量を控えめにする強さ。小さいと、例文に無い高さや話し方で外れやすい。 */
    private static final double RIDGE = 5e4;
    /** 1か所の差の上限と下限（デシベル）。外れた値に引きずられない。 */
    private static final float MAX_DB = 24;
    private static final float MIN_DB = -40;
    private static final MixBands BANDS = new MixBands(MixFilter.BINS);

    /** 例文に出てこなかったときに、代わりに使う似た音。 */
    private static final Map<String, String> SIMILAR = new HashMap<>();

    static {
        String[] pairs = {
                "A", "a", "E", "e", "I", "i", "O", "o", "U", "u",
                "by", "b", "dy", "d", "gw", "g", "gy", "g", "hy", "h", "kw", "k",
                "ky", "k", "my", "m", "ny", "n", "py", "p", "ry", "r", "ty", "t",
                "v", "b", "ts", "t", "ch", "sh", "j", "z", "p", "t", "f", "h",
                "N", "n", "m", "n", "w", "u", "y", "i"};
        for (int i = 0; i < pairs.length; i += 2) SIMILAR.put(pairs[i], pairs[i + 1]);
    }

    /** [音素 × 位置][点] の差（相手÷元、デシベル）。無音は差なし。 */
    private final float[][] decibel;
    /** [音素 × 位置][帯] の、元の声の平均。 */
    private final float[][] usual;
    /** [帯][点]。元の声がその帯で平均より1デシベル強いとき、差に足す量。 */
    private final float[][] adjust;

    private MixProfile(float[][] decibel, float[][] usual, float[][] adjust) {
        this.decibel = decibel;
        this.usual = usual;
        this.adjust = adjust;
    }

    private static int cell(int phoneme, int part) {
        return phoneme * PhonemeFrames.PARTS + part;
    }

    /** この文の並びに合わせた差。音から音へ移る所は、前後をならしてつなぐ。 */
    MixFilter.Difference along(PhonemeFrames frames) {
        float[] level = new float[MixBands.COUNT];
        return (frame, power, out) -> {
            boolean any = false;
            Arrays.fill(out, 0);
            for (int d = -1; d <= 1; d++) {
                int i = Math.max(0, Math.min(frames.length - 1, frame + d));
                if (frames.phoneme[i] == PhonemeFrames.SILENCE) continue;
                any = true;
                float w = d == 0 ? 0.5f : 0.25f;
                float[] v = decibel[cell(frames.phoneme[i], frames.part[i])];
                for (int b = 0; b < out.length; b++) out[b] += v[b] * w;
            }
            if (frames.phoneme[frame] != PhonemeFrames.SILENCE) {
                float[] mean = usual[cell(frames.phoneme[frame], frames.part[frame])];
                BANDS.levels(power, level);
                for (int c = 0; c < level.length; c++) {
                    float d = level[c] - mean[c];
                    float[] v = adjust[c];
                    for (int b = 0; b < out.length; b++) out[b] += v[b] * d;
                }
                for (int b = 0; b < out.length; b++) out[b] = clamp(out[b]);
            }
            return any;
        };
    }

    private static float clamp(float v) {
        return Math.max(MIN_DB, Math.min(MAX_DB, v));
    }

    void write(DataOutputStream out) throws IOException {
        out.writeInt(MAGIC);
        out.writeInt(VERSION);
        out.writeInt(decibel.length);
        out.writeInt(MixFilter.BANDS);
        out.writeInt(MixBands.COUNT);
        // 0.01デシベル単位の整数にして、大きさを半分にする（全部で約60KB）
        for (float[][] table : new float[][][] {decibel, usual}) {
            for (float[] row : table) {
                for (float v : row) out.writeShort(Math.round(v * 100));
            }
        }
        for (float[] row : adjust) {
            for (float v : row) out.writeFloat(v);
        }
    }

    static MixProfile read(DataInputStream in) throws IOException {
        if (in.readInt() != MAGIC || in.readInt() != VERSION
                || in.readInt() != PHONEMES * PhonemeFrames.PARTS
                || in.readInt() != MixFilter.BANDS
                || in.readInt() != MixBands.COUNT) {
            throw new IOException("別の版の記録です");
        }
        float[][] decibel = table(in, MixFilter.BANDS);
        float[][] usual = table(in, MixBands.COUNT);
        float[][] adjust = new float[MixBands.COUNT][MixFilter.BANDS];
        for (float[] row : adjust) {
            for (int b = 0; b < row.length; b++) row[b] = in.readFloat();
        }
        return new MixProfile(decibel, usual, adjust);
    }

    private static float[][] table(DataInputStream in, int width) throws IOException {
        float[][] v = new float[PHONEMES * PhonemeFrames.PARTS][width];
        for (float[] row : v) {
            for (int b = 0; b < width; b++) row[b] = in.readShort() / 100f;
        }
        return v;
    }

    /** 同じ文を読んだ2つの声から、差を集める。 */
    static final class Learner {
        /** これより小さい音（デシベル）は、比べても差が分からないので使わない。 */
        private static final double QUIET = -60;

        /** 比べた1フレーム。 */
        private static final class Example {
            int cell;
            final float[] level = new float[MixBands.COUNT];
            final float[] difference = new float[MixFilter.BANDS];
        }

        private final List<Example> examples = new ArrayList<>();
        private final MixEnvelope envelope = new MixEnvelope();
        private final float[] a = new float[MixFilter.BANDS];
        private final float[] b = new float[MixFilter.BANDS];

        /**
         * @param base    元の声で読んだ音（16bit・モノラル）
         * @param partner 相手の声で、同じ高さ・同じ長さで読んだ音
         */
        void add(PhonemeFrames frames, byte[] base, byte[] partner) {
            short[] x = samples(base);
            short[] y = samples(partner);
            MixFilter.spectra(x, frames.length, (i, power) -> {
                if (frames.phoneme[i] == PhonemeFrames.SILENCE) return;
                int center = i * MixFilter.HOP + MixFilter.HOP / 2;
                double loudA = envelope.measure(x, center, frames.pitch[i], a);
                double loudB = envelope.measure(y, center, frames.pitch[i], b);
                if (loudA < QUIET || loudB < QUIET) return;
                Example e = new Example();
                e.cell = cell(frames.phoneme[i], frames.part[i]);
                BANDS.levels(power, e.level);
                for (int k = 0; k < MixFilter.BANDS; k++) {
                    e.difference[k] = clamp(b[k] - a[k]);
                }
                examples.add(e);
            });
        }

        MixProfile finish() {
            float[][] decibel = means(MixFilter.BANDS, e -> e.difference);
            float[][] usual = means(MixBands.COUNT, e -> e.level);
            return new MixProfile(decibel, usual, adjust(decibel, usual));
        }

        /**
         * 元の声の平均からのずれで、差の平均からのずれを言い当てる式を求める
         * （最小二乗法。RIDGE の分だけ控えめにする）。
         */
        private float[][] adjust(float[][] decibel, float[][] usual) {
            int n = MixBands.COUNT;
            double[][] left = new double[n][n];
            double[][] right = new double[n][MixFilter.BANDS];
            float[] x = new float[n];
            float[] y = new float[MixFilter.BANDS];
            for (Example e : examples) {
                for (int i = 0; i < n; i++) x[i] = e.level[i] - usual[e.cell][i];
                for (int k = 0; k < y.length; k++) {
                    y[k] = e.difference[k] - decibel[e.cell][k];
                }
                for (int i = 0; i < n; i++) {
                    for (int j = 0; j <= i; j++) left[i][j] += x[i] * x[j];
                    for (int k = 0; k < y.length; k++) right[i][k] += x[i] * y[k];
                }
            }
            for (int i = 0; i < n; i++) left[i][i] += RIDGE;
            solve(left, right);
            float[][] out = new float[n][MixFilter.BANDS];
            for (int i = 0; i < n; i++) {
                for (int k = 0; k < out[i].length; k++) out[i][k] = (float) right[i][k];
            }
            return out;
        }

        /** 連立方程式 left × 答え ＝ right を解き、答えを right に書く（コレスキー分解）。 */
        private static void solve(double[][] left, double[][] right) {
            int n = left.length;
            for (int i = 0; i < n; i++) {
                for (int j = 0; j <= i; j++) {
                    double v = left[i][j];
                    for (int k = 0; k < j; k++) v -= left[i][k] * left[j][k];
                    left[i][j] = i == j ? Math.sqrt(v) : v / left[j][j];
                }
            }
            for (int c = 0; c < right[0].length; c++) {
                for (int i = 0; i < n; i++) {
                    double v = right[i][c];
                    for (int k = 0; k < i; k++) v -= left[i][k] * right[k][c];
                    right[i][c] = v / left[i][i];
                }
                for (int i = n - 1; i >= 0; i--) {
                    double v = right[i][c];
                    for (int k = i + 1; k < n; k++) v -= left[k][i] * right[k][c];
                    right[i][c] = v / left[i][i];
                }
            }
        }

        private interface Value {
            float[] of(Example e);
        }

        /** 音素と位置ごとの平均。例の少ない所は、似た音に寄せる。 */
        private float[][] means(int width, Value value) {
            double[][] sum = new double[PHONEMES * PhonemeFrames.PARTS][width];
            int[] count = new int[sum.length];
            float[] all = new float[width];
            for (Example e : examples) {
                float[] v = value.of(e);
                count[e.cell]++;
                for (int k = 0; k < width; k++) sum[e.cell][k] += v[k];
            }
            for (double[] row : sum) {
                for (int k = 0; k < width; k++) {
                    all[k] += (float) (row[k] / Math.max(1, examples.size()));
                }
            }
            float[][] out = new float[sum.length][];
            for (int p = 0; p < PHONEMES; p++) {
                float[] whole = p == PhonemeFrames.SILENCE ? null
                        : phoneme(p, sum, count, all);
                for (int q = 0; q < PhonemeFrames.PARTS; q++) {
                    int c = cell(p, q);
                    out[c] = whole == null ? new float[width]
                            : toward(whole, sum[c], count[c]);
                }
            }
            return out;
        }

        /** 音素1つの平均。例が少なければ、似た音、全体の順に寄せる。 */
        private static float[] phoneme(int p, double[][] sum, int[] count, float[] all) {
            String similar = SIMILAR.get(PhonemeFrames.NAMES[p]);
            float[] prior = similar == null ? all : phoneme(
                    Arrays.asList(PhonemeFrames.NAMES).indexOf(similar), sum, count, all);
            double[] s = new double[all.length];
            int n = 0;
            for (int q = 0; q < PhonemeFrames.PARTS; q++) {
                int c = cell(p, q);
                n += count[c];
                for (int k = 0; k < s.length; k++) s[k] += sum[c][k];
            }
            return toward(prior, s, n);
        }

        private static float[] toward(float[] prior, double[] sum, int n) {
            float[] v = new float[prior.length];
            for (int k = 0; k < v.length; k++) {
                v[k] = (float) ((prior[k] * PRIOR + sum[k]) / (PRIOR + n));
            }
            return v;
        }

        private static short[] samples(byte[] pcm) {
            short[] s = new short[pcm.length / 2];
            for (int i = 0; i < s.length; i++) {
                s[i] = (short) ((pcm[2 * i] & 0xff) | (pcm[2 * i + 1] << 8));
            }
            return s;
        }
    }
}
