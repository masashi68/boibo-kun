package jp.hiroshiba.voicevoxcore.blocking;

import java.util.*;
import jp.hiroshiba.voicevoxcore.*;

/**
 * 合成の代わり。声の高さの倍音を並べ、音素ごと・声ごとに違う強さを付けた
 * 「声もどき」を作る。長さの数え方は CORE の公開の説明のとおり。
 */
public class Synthesizer {
    private static final String[] VOWELS = {"a", "i", "u", "e", "o", "N", "U", "cl"};
    private static final String[] CONSONANTS = {null, "k", "s", "t", "n", "h", "m",
            "y", "r", "w", "g", "z", "d", "b", "p", "ky", "sh", "ch", "ts", "j"};

    public static class Builder {
        public Builder accelerationMode(AccelerationMode m) { return this; }
        public Builder cpuNumThreads(int n) { return this; }
        public Synthesizer build() { return new Synthesizer(); }
    }
    public static Builder builder(Onnxruntime o, OpenJtalk j) { return new Builder(); }
    public static class Load {
        public Load onExisting(OnExistingVoiceModelId i) { return this; }
        public void perform() { }
    }
    public Load loadVoiceModel(VoiceModelFile f) { return new Load(); }
    public void unloadVoiceModel(UUID id) { }

    public AudioQuery createAudioQuery(String text, int style) {
        AudioQuery q = new AudioQuery();
        AccentPhrase p = new AccentPhrase();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '。') continue;
            if (c == '？') { p.isInterrogative = true; continue; }
            if (c == '、') {
                p.pauseMora = new Mora();
                p.pauseMora.vowel = "pau";
                p.pauseMora.vowelLength = 0.2;
                q.accentPhrases.add(p);
                p = new AccentPhrase();
                continue;
            }
            Mora m = new Mora();
            m.vowel = VOWELS[c % VOWELS.length];
            m.consonant = CONSONANTS[c / 8 % CONSONANTS.length];
            if (m.consonant != null) m.consonantLength = 0.04 + c % 5 * 0.01;
            m.vowelLength = 0.07 + c % 7 * 0.011;
            boolean voiced = !m.vowel.equals("U") && !m.vowel.equals("cl");
            m.pitch = voiced ? 5.5 + c % 11 * 0.03 : 0;
            p.moras.add(m);
        }
        q.accentPhrases.add(p);
        return q;
    }

    /** 声と音素で決まる、周波数ごとの強さ（デシベル）。山が2つある。 */
    public static double level(int style, String phoneme, double hz) {
        int h = Arrays.asList(VOWELS).indexOf(phoneme);
        if (h < 0) h = 10 + Arrays.asList(CONSONANTS).indexOf(phoneme);
        double shift = 1 + 0.06 * (style % 5);
        double f1 = (350 + h * 97 % 500) * shift;
        double f2 = (1200 + h * 331 % 1500) * shift;
        double tilt = -hz / 1000 * (1.5 + style % 3 * 0.6);
        return -32 + tilt + 14 * Math.exp(-Math.pow((hz - f1) / 220, 2))
                + 16 * Math.exp(-Math.pow((hz - f2) / 380, 2));
    }

    private byte[] make(AudioQuery q, int style, boolean upspeak) {
        List<String> names = new ArrayList<>();
        List<Double> pitch = new ArrayList<>();
        frames(names, pitch, "pau", q.prePhonemeLength, 0, q.speedScale);
        for (AccentPhrase p : q.accentPhrases) {
            for (Mora m : p.moras) {
                if (m.consonant != null) frames(names, pitch, m.consonant,
                        m.consonantLength, m.pitch, q.speedScale);
                frames(names, pitch, m.vowel, m.vowelLength, m.pitch, q.speedScale);
            }
            if (upspeak && p.isInterrogative) {
                Mora m = p.moras.get(p.moras.size() - 1);
                if (m.pitch != 0) frames(names, pitch, m.vowel, 0.15,
                        m.pitch + 0.3, q.speedScale);
            }
            if (p.pauseMora != null) frames(names, pitch, "pau",
                    p.pauseMora.vowelLength, 0, q.speedScale);
        }
        frames(names, pitch, "pau", q.postPhonemeLength, 0, q.speedScale);

        int n = names.size();
        int harmonics = 45;
        float[][] amp = new float[n][harmonics + 1];
        for (int f = 0; f < n; f++) {
            if (names.get(f).equals("pau")) continue;
            for (int k = 1; k <= harmonics; k++) {
                double hz = k * pitch.get(f);
                if (hz < 11800) amp[f][k] = (float) (32768
                        * Math.pow(10, level(style, names.get(f), hz) / 20));
            }
        }
        byte[] out = new byte[n * 512];
        double phase = 0;
        for (int i = 0; i < n * 256; i++) {
            // 強さはフレームの中心どうしの間をつなぐ
            double x = (i - 128) / 256.0;
            int a = (int) Math.max(0, Math.min(n - 1, Math.floor(x)));
            int b = Math.min(n - 1, a + 1);
            float t = (float) Math.max(0, x - a);
            phase += 2 * Math.PI * pitch.get(i / 256) / 24000;
            double s = Math.sin(phase);
            double c = 2 * Math.cos(phase);
            double before = 0;
            double v = 0;
            for (int k = 1; k <= harmonics; k++) {
                v += s * (amp[a][k] + (amp[b][k] - amp[a][k]) * t);
                double next = c * s - before;
                before = s;
                s = next;
            }
            int r = (int) Math.max(-32768, Math.min(32767, Math.rint(v)));
            out[2 * i] = (byte) r;
            out[2 * i + 1] = (byte) (r >> 8);
        }
        return out;
    }

    private static void frames(List<String> names, List<Double> pitch, String name,
            double sec, double logPitch, double speed) {
        int count = (int) Math.rint((float) Math.rint((float) sec * 93.75f) / (float) speed);
        for (int i = 0; i < count; i++) {
            names.add(name);
            pitch.add(logPitch > 0 ? Math.exp(logPitch) : 250);
        }
    }

    public class Job {
        private final AudioQuery query;
        private final int style;
        private boolean upspeak;
        Job(AudioQuery query, int style) { this.query = query; this.style = style; }
        public Job interrogativeUpspeak(boolean on) { upspeak = on; return this; }
        /** 44バイトの見出しの付いた WAV。 */
        public byte[] perform() {
            byte[] pcm = make(query, style, upspeak);
            byte[] wav = new byte[44 + pcm.length];
            wav[36] = 'd'; wav[37] = 'a'; wav[38] = 't'; wav[39] = 'a';
            for (int i = 0; i < 4; i++) wav[40 + i] = (byte) (pcm.length >> 8 * i);
            System.arraycopy(pcm, 0, wav, 44, pcm.length);
            return wav;
        }
    }
    public class FeatureJob {
        private final AudioQuery query;
        private final int style;
        private boolean upspeak;
        FeatureJob(AudioQuery query, int style) { this.query = query; this.style = style; }
        public FeatureJob interrogativeUpspeak(boolean on) { upspeak = on; return this; }
        public AudioFeature perform() { return new AudioFeature(make(query, style, upspeak)); }
    }
    public Job synthesis(AudioQuery q, int style) { return new Job(q, style); }
    public FeatureJob createAudioFeature(AudioQuery q, int style) {
        return new FeatureJob(q, style);
    }
    public byte[] render(AudioFeature.Slice s) { return s.sound; }
}
