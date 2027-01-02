package jp.boibokun.tts;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 英単語のカタカナ読みを推測する。VOICEVOX公式の kanalizer
 * （https://github.com/VOICEVOX/kanalizer 、MIT License、
 * Copyright (c) 2025 VOICEVOX）の推論部分を、Androidでそのまま動くよう
 * Javaに書き直したもの。モデルは公式の c2k.safetensors（v5）をそのまま使う。
 * 元は Patchethium氏の e2k（https://github.com/Patchethium/e2k ）。
 *
 * 1単語ずつ、文字列を読み（双方向GRU）、カナを1文字ずつ書き出す
 * （GRU＋注意＋GRU）。Android の機能は使わない。
 */
final class Kanalizer {
    private static final String KANAS =
            "ァアィイゥウェエォオカガキギクグケゲコゴサザシジスズセゼソゾタダチヂッツヅテデトド"
                    + "ナニヌネノハバパヒビピフブプヘベペホボポマミムメモャヤュユョヨラリルレロ"
                    + "ヮワヲンヴー";
    private static final int SOS = 0;
    private static final int EOS = 1;
    private static final int N = 256;
    private static final int HEADS = 4;

    private final Embedding charEmb;
    private final Embedding kanaEmb;
    private final Gru encoder;
    private final Gru encoderBack;
    private final Norm encoderNorm;
    private final Linear encoderFc;
    private final Gru before;
    private final Norm beforeNorm;
    private final Linear query;
    private final Linear key;
    private final Linear value;
    private final Linear attnOut;
    private final Norm attnNorm;
    private final Gru after;
    private final Norm afterNorm;
    private final Linear last;

    /** @param file 公式のモデルファイル（safetensors、float16） */
    Kanalizer(byte[] file) throws IOException {
        Weights w = new Weights(file);
        charEmb = new Embedding(w.get("e_emb.weight", 28 * N));
        kanaEmb = new Embedding(w.get("k_emb.weight", (KANAS.length() + 2) * N));
        encoder = new Gru(w, "encoder", "", N);
        encoderBack = new Gru(w, "encoder", "_reverse", N);
        encoderNorm = new Norm(w, "encoder_norm", 2 * N);
        encoderFc = new Linear(w.get("encoder_fc.0.weight", N * 2 * N),
                w.get("encoder_fc.0.bias", N), 0, N, 2 * N);
        before = new Gru(w, "pre_decoder", "", N);
        beforeNorm = new Norm(w, "pre_dec_norm", N);
        float[] in = w.get("attn.in_proj_weight", 3 * N * N);
        float[] inBias = w.get("attn.in_proj_bias", 3 * N);
        query = new Linear(in, inBias, 0, N, N);
        key = new Linear(in, inBias, N, N, N);
        value = new Linear(in, inBias, 2 * N, N, N);
        attnOut = new Linear(w.get("attn.out_proj.weight", N * N),
                w.get("attn.out_proj.bias", N), 0, N, N);
        attnNorm = new Norm(w, "attn_norm", N);
        after = new Gru(w, "post_decoder", "", 2 * N);
        afterNorm = new Norm(w, "post_dec_norm", N);
        last = new Linear(w.get("fc.weight", (KANAS.length() + 2) * N),
                w.get("fc.bias", KANAS.length() + 2), 0, KANAS.length() + 2, N);
    }

    /**
     * @param word 半角の英小文字だけの単語
     * @return カタカナ。推測しきれなかった（長さの上限に達した）ときは null
     */
    String convert(String word) {
        int len = word.length() + 2;
        int[] ids = new int[len];
        ids[0] = SOS;
        for (int i = 0; i < word.length(); i++) {
            char c = word.charAt(i);
            if (c < 'a' || c > 'z') return null;
            ids[i + 1] = c - 'a' + 2;
        }
        ids[len - 1] = EOS;

        float[][] both = new float[len][2 * N];
        float[] h = new float[N];
        for (int i = 0; i < len; i++) {
            h = encoder.step(charEmb.table, ids[i] * N, h);
            System.arraycopy(h, 0, both[i], 0, N);
        }
        h = new float[N];
        for (int i = len - 1; i >= 0; i--) {
            h = encoderBack.step(charEmb.table, ids[i] * N, h);
            System.arraycopy(h, 0, both[i], N, N);
        }
        float[][] k = new float[len][];
        float[][] v = new float[len][];
        for (int i = 0; i < len; i++) {
            encoderNorm.apply(both[i]);
            float[] e = encoderFc.apply(both[i], 0);
            for (int j = 0; j < N; j++) e[j] = (float) Math.tanh(e[j]);
            k[i] = key.apply(e, 0);
            v[i] = value.apply(e, 0);
        }

        StringBuilder out = new StringBuilder();
        float[] h1 = new float[N];
        float[] h2 = new float[N];
        float[] joined = new float[2 * N];
        int prev = SOS;
        for (int step = 0; step < word.length() + 2; step++) {
            h1 = before.step(kanaEmb.table, prev * N, h1);
            float[] d = h1.clone();
            beforeNorm.apply(d);
            float[] a = attend(query.apply(d, 0), k, v);
            attnNorm.apply(a);
            System.arraycopy(d, 0, joined, 0, N);
            System.arraycopy(a, 0, joined, N, N);
            h2 = after.step(joined, 0, h2);
            float[] x = h2.clone();
            afterNorm.apply(x);
            float[] score = last.apply(x, 0);
            if (step == 0) score[EOS] = -Float.MAX_VALUE;
            int best = 0;
            for (int i = 1; i < score.length; i++) {
                if (score[i] > score[best]) best = i;
            }
            if (best == EOS) return out.toString();
            if (best == SOS) return null;
            out.append(KANAS.charAt(best - 2));
            prev = best;
        }
        return null;
    }

    private float[] attend(float[] q, float[][] k, float[][] v) {
        int size = N / HEADS;
        float[] mixed = new float[N];
        float[] p = new float[k.length];
        for (int head = 0; head < HEADS; head++) {
            int from = head * size;
            float max = Float.NEGATIVE_INFINITY;
            for (int i = 0; i < k.length; i++) {
                float s = 0;
                for (int j = from; j < from + size; j++) s += q[j] * k[i][j];
                p[i] = s / (float) Math.sqrt(size);
                max = Math.max(max, p[i]);
            }
            float sum = 0;
            for (int i = 0; i < p.length; i++) {
                p[i] = (float) Math.exp(p[i] - max);
                sum += p[i];
            }
            for (int i = 0; i < p.length; i++) {
                float r = p[i] / sum;
                for (int j = from; j < from + size; j++) mixed[j] += r * v[i][j];
            }
        }
        return attnOut.apply(mixed, 0);
    }

    // ---- 部品 ----

    private static final class Embedding {
        final float[] table;

        Embedding(float[] table) { this.table = table; }
    }

    private static final class Linear {
        private final float[] w;
        private final float[] b;
        private final int firstRow;
        private final int rows;
        private final int cols;

        Linear(float[] w, float[] b, int firstRow, int rows, int cols) {
            this.w = w;
            this.b = b;
            this.firstRow = firstRow;
            this.rows = rows;
            this.cols = cols;
        }

        float[] apply(float[] x, int from) {
            float[] y = new float[rows];
            for (int r = 0; r < rows; r++) {
                int p = (firstRow + r) * cols;
                // 4つに分けて足すと、端末でもまとめて計算されやすい
                float s0 = 0, s1 = 0, s2 = 0, s3 = 0;
                for (int c = 0; c < cols; c += 4) {
                    s0 += w[p + c] * x[from + c];
                    s1 += w[p + c + 1] * x[from + c + 1];
                    s2 += w[p + c + 2] * x[from + c + 2];
                    s3 += w[p + c + 3] * x[from + c + 3];
                }
                y[r] = s0 + s1 + s2 + s3 + b[firstRow + r];
            }
            return y;
        }
    }

    private static final class Gru {
        private final Linear in;
        private final Linear rec;

        Gru(Weights w, String name, String suffix, int inputs) throws IOException {
            in = new Linear(w.get(name + ".weight_ih_l0" + suffix, 3 * N * inputs),
                    w.get(name + ".bias_ih_l0" + suffix, 3 * N), 0, 3 * N, inputs);
            rec = new Linear(w.get(name + ".weight_hh_l0" + suffix, 3 * N * N),
                    w.get(name + ".bias_hh_l0" + suffix, 3 * N), 0, 3 * N, N);
        }

        float[] step(float[] x, int from, float[] h) {
            float[] a = in.apply(x, from);
            float[] b = rec.apply(h, 0);
            float[] next = new float[N];
            for (int i = 0; i < N; i++) {
                float r = sigmoid(a[i] + b[i]);
                float z = sigmoid(a[N + i] + b[N + i]);
                float n = (float) Math.tanh(a[2 * N + i] + r * b[2 * N + i]);
                next[i] = (1 - z) * n + z * h[i];
            }
            return next;
        }

        private static float sigmoid(float v) {
            return (float) (1 / (1 + Math.exp(-v)));
        }
    }

    private static final class Norm {
        private final float[] w;
        private final float[] b;

        Norm(Weights all, String name, int size) throws IOException {
            w = all.get(name + ".weight", size);
            b = all.get(name + ".bias", size);
        }

        void apply(float[] x) {
            float mean = 0;
            for (float v : x) mean += v;
            mean /= x.length;
            float var = 0;
            for (float v : x) var += (v - mean) * (v - mean);
            float std = (float) Math.sqrt(var / x.length + 1e-5f);
            for (int i = 0; i < x.length; i++) {
                x[i] = (x[i] - mean) / std * w[i] + b[i];
            }
        }
    }

    /** safetensors: 8バイトの長さ、JSONの目次、float16の並び。 */
    private static final class Weights {
        private final ByteBuffer data;
        private final String header;
        private final int base;

        Weights(byte[] file) throws IOException {
            data = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
            long size = file.length < 8 ? -1 : data.getLong(0);
            if (size <= 0 || size > file.length - 8) {
                throw new IOException("kanalizer model is broken");
            }
            header = new String(file, 8, (int) size, StandardCharsets.UTF_8);
            base = 8 + (int) size;
        }

        float[] get(String name, int count) throws IOException {
            Matcher m = Pattern.compile("\"" + Pattern.quote(name)
                    + "\":\\{\"dtype\":\"F16\",\"shape\":\\[[0-9,]*\\],"
                    + "\"data_offsets\":\\[(\\d+),(\\d+)\\]\\}").matcher(header);
            if (!m.find()) throw new IOException("kanalizer model lacks " + name);
            int from = base + Integer.parseInt(m.group(1));
            int to = base + Integer.parseInt(m.group(2));
            if (to - from != count * 2 || to > data.capacity()) {
                throw new IOException("kanalizer model has wrong size: " + name);
            }
            float[] out = new float[count];
            for (int i = 0; i < count; i++) out[i] = half(data.getShort(from + i * 2));
            return out;
        }

        private static float half(short s) {
            int sign = (s & 0x8000) << 16;
            int exp = (s >> 10) & 0x1f;
            int frac = s & 0x3ff;
            if (exp == 0) {
                float v = frac * (1f / (1 << 24));
                return sign == 0 ? v : -v;
            }
            return Float.intBitsToFloat(sign | (exp - 15 + 127) << 23 | frac << 13);
        }
    }
}
