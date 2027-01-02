package jp.boibokun.tts;

import android.content.Context;
import java.io.*;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.*;
import jp.hiroshiba.voicevoxcore.*;
import jp.hiroshiba.voicevoxcore.blocking.Synthesizer;

/**
 * 声を混ぜる（モーフィング）テスト。混ぜてよい相手の決まり、音の並びの
 * 数え方、差を掛ける計算を調べ、本物の VoicevoxEngine・MixMaker を
 * 「声もどき」の合成とつないで、準備から読み上げまでを通す。
 */
public class MixTest {
    static void check(boolean ok, String name) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) System.exit(1);
    }

    static VoiceCatalog.Entry voice(int id) {
        return VoiceCatalog.findByStyleId(id);
    }

    public static void main(String[] args) throws Exception {
        rules();
        phonemes();
        filter();
        learning();
        endToEnd();
        System.out.println("ALL PASS (mix)");
    }

    // ---- 混ぜてよい相手 ----

    static void rules() {
        Set<String> self = new TreeSet<>();
        Set<String> none = new TreeSet<>();
        Set<String> all = new TreeSet<>();
        for (VoiceCatalog.Entry e : VoiceCatalog.ENTRIES) {
            switch (MixRules.permitOf(e.character)) {
                case ALL: all.add(e.character); break;
                case SELF_ONLY: self.add(e.character); break;
                default: none.add(e.character);
            }
        }
        // 声を増やして決まりを書き忘れると、禁止の側に入ってここで分かる
        check(none.equals(Collections.singleton("Voidoll")), "only Voidoll is forbidden: " + none);
        check(self.size() == 11 && all.size() == 41, "self " + self.size() + " all " + all.size());
        check(MixRules.permitOf("知らないキャラ") == MixRules.Permit.NOTHING, "unknown is forbidden");
        check(MixRules.allowed(voice(3), voice(1)) && MixRules.allowed(voice(3), voice(22)),
                "zundamon with own styles, also in another file");
        check(!MixRules.allowed(voice(3), voice(2)), "zundamon not with metan");
        check(!MixRules.allowed(voice(8), voice(3)), "free character not with self-only one");
        check(MixRules.allowed(voice(8), voice(10)), "tsumugi with hau");
        check(!MixRules.allowed(voice(3), voice(3)), "not with itself");
        check(!MixRules.allowed(voice(3), null), "not with unknown style");
        check(!MixRules.hasPartner(voice(89)) && MixRules.hasPartner(voice(61)),
                "voidoll has no partner");
        boolean ok = true;
        for (VoiceCatalog.Entry a : VoiceCatalog.ENTRIES) {
            for (VoiceCatalog.Entry b : VoiceCatalog.ENTRIES) {
                boolean allowed = MixRules.allowed(a, b);
                boolean expected = a != b && !none.contains(a.character)
                        && !none.contains(b.character)
                        && (a.character.equals(b.character)
                        || all.contains(a.character) && all.contains(b.character));
                ok &= allowed == expected && allowed == MixRules.allowed(b, a);
            }
        }
        check(ok, "every pair follows the rule both ways");
    }

    // ---- 音の並び ----

    static Mora mora(String consonant, double c, String vowel, double v, double pitch) {
        Mora m = new Mora();
        m.consonant = consonant;
        if (consonant != null) m.consonantLength = c;
        m.vowel = vowel;
        m.vowelLength = v;
        m.pitch = pitch;
        return m;
    }

    static void phonemes() {
        AudioQuery q = new AudioQuery();
        q.prePhonemeLength = 0.01;  // 0.94 -> 1
        q.postPhonemeLength = 0.03; // 2.81 -> 3
        AccentPhrase p = new AccentPhrase();
        p.moras.add(mora("k", 0.0265, "a", 0.0695, 5.5)); // 2.48 -> 2, 6.52 -> 7
        p.moras.add(mora(null, 0, "U", 0.048, 0));        // 4.5 -> 4（偶数へ）
        p.moras.add(mora("ny", 0.056, "o", 0.1, 5.7));    // 5.25 -> 5, 9.38 -> 9
        p.isInterrogative = true;
        p.pauseMora = mora(null, 0, "pau", 0.3, 0);       // 28.1 -> 28
        q.accentPhrases.add(p);
        PhonemeFrames f = PhonemeFrames.of(q, false);
        check(f.length == 1 + 2 + 7 + 4 + 5 + 9 + 28 + 3, "frames: " + f.length);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 20; i++) {
            b.append(PhonemeFrames.NAMES[f.phoneme[i]]).append(f.part[i]).append(' ');
        }
        check(b.toString().startsWith("pau1 k0 k2 a0 a0 a1 a1 a1 a2 a2 U0 U1 U1 U2 ny0 "),
                "order and parts: " + b);
        check(f.pitch[1] == (float) Math.exp(5.5) && f.pitch[10] == 0, "pitch of each sound");
        // 疑問文の語尾で足される 0.15秒 = 14フレーム（14.06）
        check(PhonemeFrames.of(q, true).length == f.length + 14, "upspeak adds vowel");
        p.moras.get(2).pitch = 0;
        check(PhonemeFrames.of(q, true).length == f.length, "no upspeak on voiceless end");
        q.speedScale = 2;
        // 0.5 と 2.5 は偶数へ: 1/2->0, 2/2, 7/2=3.5->4, 4/2, 5/2=2.5->2, 9/2=4.5->4, 28/2, 3/2=1.5->2
        check(PhonemeFrames.of(q, false).length == 0 + 1 + 4 + 2 + 2 + 4 + 14 + 2, "double speed");
        check(PhonemeFrames.of(new AudioQuery(), true).length == 18, "empty query");
    }

    // ---- 差を掛ける計算 ----

    static byte[] bytes(short[] s) {
        byte[] b = new byte[s.length * 2];
        for (int i = 0; i < s.length; i++) {
            b[2 * i] = (byte) s[i];
            b[2 * i + 1] = (byte) (s[i] >> 8);
        }
        return b;
    }

    static short[] shorts(byte[] b) {
        short[] s = new short[b.length / 2];
        for (int i = 0; i < s.length; i++) {
            s[i] = (short) ((b[2 * i] & 0xff) | (b[2 * i + 1] << 8));
        }
        return s;
    }

    static byte[] chunks(MixFilter f, byte[] pcm, Random r, int max) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int frames = pcm.length / 512;
        for (int at = 0; at < frames; ) {
            int n = Math.min(frames - at, 1 + r.nextInt(max));
            byte[] b = f.process(Arrays.copyOfRange(pcm, at * 512, (at + n) * 512),
                    at + n == frames);
            at += n;
            out.write(b, 0, b.length);
            int expected = at == frames ? frames : Math.max(0, at - MixFilter.DELAY);
            if (out.size() != expected * 512) return new byte[0];
        }
        return out.toByteArray();
    }

    static void filter() {
        Random r = new Random(7);
        int frames = 61;
        short[] s = new short[frames * 256];
        for (int i = 0; i < s.length; i++) s[i] = (short) (r.nextGaussian() * 4000);
        byte[] in = bytes(s);
        check(Arrays.equals(new MixFilter((f, p, d) -> false, 0.5, frames).process(in, true), in),
                "no difference keeps the sound exactly");
        MixFilter.Difference wavy = (f, p, d) -> {
            for (int b = 0; b < d.length; b++) d[b] = (float) (12 * Math.sin(b * 0.07 + f * 0.3));
            return f % 11 != 0;
        };
        check(Arrays.equals(new MixFilter(wavy, 0, frames).process(in, true), in),
                "0% keeps the sound exactly");
        byte[] whole = new MixFilter(wavy, 0.5, frames).process(in, true);
        check(whole.length == in.length && !Arrays.equals(whole, in), "50% changes the sound");
        boolean same = true;
        for (int i = 0; i < 60; i++) {
            same &= Arrays.equals(whole,
                    chunks(new MixFilter(wavy, 0.5, frames), in, r, i < 20 ? 2 : 30));
        }
        check(same, "pieces join into the same sound");
        for (int n = 1; n <= 4; n++) {
            byte[] part = Arrays.copyOf(in, n * 512);
            check(new MixFilter(wavy, 0.5, n).process(part, true).length == n * 512,
                    "very short: " + n);
        }
        // 一様に6デシベル強い相手: 100%で6、50%では強さの平均（3.96デシベル）
        for (double[] c : new double[][]{{1, 6}, {0.5, 10 * Math.log10((1 + Math.pow(10, 0.6)) / 2)}}) {
            short[] o = shorts(new MixFilter((f, p, d) -> {
                Arrays.fill(d, 6);
                return true;
            }, c[0], frames).process(in, true));
            double a = 0, b = 0;
            for (int i = 0; i < o.length; i++) {
                a += s[i] * (double) s[i];
                b += o[i] * (double) o[i];
            }
            double db = 10 * Math.log10(b / a);
            check(Math.abs(db - c[1]) < 0.01, "level at " + c[0] + ": " + db);
        }
        // 大きすぎる音は、裏返らずに上限で止まる
        short[] loud = new short[frames * 256];
        for (int i = 0; i < loud.length; i++) loud[i] = (short) (i / 40 % 2 == 0 ? 30000 : -30000);
        short[] o = shorts(new MixFilter((f, p, d) -> {
            Arrays.fill(d, 12);
            return true;
        }, 1, frames).process(bytes(loud), true));
        check(o[5000] == 32767 || o[5000] == -32768, "clips without wrapping: " + o[5000]);
    }

    // ---- 元の声の出方に合わせて、差を直す ----

    /** 雑音から作った、2通りの「あ」。20フレームごとに、明るい音とこもった音が替わる。 */
    static byte[][] twoWays(int seed, PhonemeFrames f, boolean startBright) {
        Random r = new Random(seed);
        short[] s = new short[f.length * 256];
        for (int i = 0; i < s.length; i++) s[i] = (short) (r.nextGaussian() * 1500);
        byte[] base = new MixFilter((n, p, d) -> {
            boolean bright = n / 20 % 2 == 0 == startBright;
            for (int b = 0; b < d.length; b++) d[b] = b < 20 ? 0 : bright ? 6 : -12;
            return true;
        }, 1, f.length).process(bytes(s), true);
        // 相手は、明るい音ではより弱く、こもった音ではより強い
        byte[] partner = new MixFilter((n, p, d) -> {
            boolean bright = n / 20 % 2 == 0 == startBright;
            for (int b = 0; b < d.length; b++) d[b] = b < 20 ? 0 : bright ? -4 : 8;
            return true;
        }, 1, f.length).process(base, true);
        return new byte[][]{base, partner};
    }

    static void learning() {
        AudioQuery q = new AudioQuery();
        q.prePhonemeLength = q.postPhonemeLength = 0;
        AccentPhrase p = new AccentPhrase();
        p.moras.add(mora(null, 0, "a", 1200 / 93.75, 5.5));
        q.accentPhrases.add(p);
        PhonemeFrames f = PhonemeFrames.of(q, false);
        MixProfile.Learner l = new MixProfile.Learner();
        for (int i = 0; i < 4; i++) {
            byte[][] x = twoWays(i, f, i % 2 == 0);
            l.add(f, x[0], x[1]);
        }
        MixProfile profile = l.finish();
        byte[][] x = twoWays(9, f, false);
        byte[] out = new MixFilter(profile.along(f), 1, f.length).process(x[0], true);
        double before = distance(f, x[0], x[1]);
        double after = distance(f, out, x[1]);
        check(after < before * 0.4, String.format(
                "follows how the base voice sounds: %.2f -> %.2f dB", before, after));

        // 音量を5分の1にしても、同じ混ざり方をする
        short[] s = shorts(x[0]);
        short[] low = new short[s.length];
        for (int i = 0; i < s.length; i++) low[i] = (short) Math.round(s[i] / 5f);
        byte[] quiet = new MixFilter(profile.along(f), 1, f.length).process(bytes(low), true);
        short[] a = shorts(out);
        short[] b = shorts(quiet);
        double power = 0;
        double error = 0;
        for (int i = 0; i < a.length; i++) {
            power += (double) a[i] * a[i];
            error += Math.pow(a[i] - 5.0 * b[i], 2);
        }
        check(error < power * 1e-3, "same mix at a lower volume: "
                + 10 * Math.log10(error / power) + " dB");
    }

    // ---- 準備から読み上げまで ----

    /** 2つの音の、音色の差の平均（デシベル）。声の出ている所だけを比べる。 */
    static double distance(PhonemeFrames f, byte[] x, byte[] y) {
        MixEnvelope e = new MixEnvelope();
        float[] a = new float[MixFilter.BANDS];
        float[] b = new float[MixFilter.BANDS];
        double sum = 0;
        int n = 0;
        for (int i = 0; i < f.length; i++) {
            if (f.phoneme[i] == PhonemeFrames.SILENCE) continue;
            int center = i * 256 + 128;
            e.measure(shorts(x), center, f.pitch[i], a);
            e.measure(shorts(y), center, f.pitch[i], b);
            // 4kHzまで。声もどきは高い所がとても弱い
            for (int k = 1; k < 43; k++) {
                sum += (a[k] - b[k]) * (a[k] - b[k]);
                n++;
            }
        }
        return Math.sqrt(sum / n);
    }

    static void await(String name) throws Exception {
        long t0 = System.nanoTime();
        while (MixMaker.state() != null && MixMaker.state().error == null) {
            if (System.nanoTime() - t0 > 60e9) break;
            Thread.sleep(20);
        }
        check(MixMaker.state() == null, name + (MixMaker.state() == null ? ""
                : ": " + MixMaker.state().progress + " " + MixMaker.state().error));
    }

    static byte[] stream(VoicevoxEngine engine, String text, VoiceTuning tuning, int size)
            throws Exception {
        VoicevoxEngine.Speech s = engine.prepare(text, 130, 100, tuning);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int at = 0; at < s.frames; at += size) {
            out.write(engine.render(s, at, Math.min(s.frames, at + size), new SpeechPace(1)));
        }
        return out.toByteArray();
    }

    static void endToEnd() throws Exception {
        Context c = new Context();
        Constructor<VoicevoxEngine> made =
                VoicevoxEngine.class.getDeclaredConstructor(Synthesizer.class, Context.class);
        made.setAccessible(true);
        Field instance = VoicevoxEngine.class.getDeclaredField("instance");
        instance.setAccessible(true);
        VoicevoxEngine engine = made.newInstance(new Synthesizer(), c);
        instance.set(null, engine);

        // 普段はオフ
        check(!MixPrefs.isOn(c) && VoicePrefs.tuning(c).mix == null, "off by default");
        String plain = VoicePrefs.tuning(c).key();
        MixPrefs.setPartner(c, voice(5));
        MixMaker.ensure(c);
        check(MixMaker.state() == null, "off: nothing is prepared");
        MixPrefs.setOn(c, true);
        check(VoicePrefs.tuning(c).mix == null, "not ready: reads in the usual voice");

        List<Integer> seen = Collections.synchronizedList(new ArrayList<>());
        MixMaker.listen(() -> {
            MixMaker.State s = MixMaker.state();
            if (s != null) seen.add(s.progress);
        });
        MixMaker.ensure(c);
        await("prepared");
        check(seen.size() > 10 && seen.get(seen.size() - 1) == 100, "progress: " + seen);
        VoiceMix mix = VoicePrefs.tuning(c).mix;
        check(mix != null && mix.baseStyleId == 3 && mix.partnerStyleId == 5
                && mix.percent == 50, "ready: mixes half");
        check(!VoicePrefs.tuning(c).key().equals(plain), "prefetched sound is told apart");
        check(VoicePrefs.tuning(c).isStandard(), "mixing is not a change of tuning");
        String half = VoicePrefs.tuning(c).key();
        MixPrefs.setPercent(c, 55);
        check(!VoicePrefs.tuning(c).key().equals(half), "other rate is told apart");

        // 例文に無い文で、混ざりぐあいを調べる
        String text = "知らない文章を、ここで読んでみるのだ？";
        VoiceTuning off = VoicePrefs.tuning(c).withMix(null);
        byte[] base = engine.synthesizePcm(text, 130, 100, off);
        AudioQuery q = new Synthesizer().createAudioQuery(text, 3);
        AudioQueryTuner.apply(q, 130, 100, off);
        PhonemeFrames frames = PhonemeFrames.of(q, true);
        check(frames.length * 512 == base.length, "frames match the sound");
        byte[] partner = VoicevoxEngine.extractPcm(new Synthesizer().synthesis(q, 5)
                .interrogativeUpspeak(true).perform());
        double apart = distance(frames, base, partner);
        double before = apart;
        for (int percent : new int[]{0, 50, 100}) {
            VoiceTuning t = off.withMix(new VoiceMix(3, 5, percent));
            byte[] mixed = engine.synthesizePcm(text, 130, 100, t);
            check(mixed.length == base.length, "same length at " + percent + "%");
            double d = distance(frames, mixed, partner);
            System.out.printf("  %d%%: %.2f dB from the partner%n", percent, d);
            if (percent == 0) check(Arrays.equals(mixed, base), "0% is the usual voice");
            else check(d < before - 0.5, "closer to the partner at " + percent + "%");
            before = d;
            for (int size : new int[]{1, 20, 37, 1000}) {
                check(Arrays.equals(mixed, stream(engine, text, t, size)),
                        "streamed sound is the same: " + percent + "% by " + size);
            }
        }
        check(before < apart * 0.45, String.format("100%% is near the partner: %.2f of %.2f dB",
                before, apart));

        // 試聴は混ぜずに、その声のまま鳴る
        VoiceTuning on = off.withMix(new VoiceMix(3, 5, 100));
        check(Arrays.equals(engine.synthesizePcmForEntry(text, 130, 100, on, voice(3)), base),
                "preview is not mixed");
        // 元の声が替わったら、前の組の差は使わない
        VoicePrefs.select(c, voice(8));
        check(Arrays.equals(engine.synthesizePcm(text, 130, 100, on),
                engine.synthesizePcm(text, 130, 100, off)), "other base voice is not mixed");
        check(MixPrefs.partner(c) == null && VoicePrefs.tuning(c).mix == null,
                "not allowed after changing the voice");
        MixMaker.ensure(c);
        check(MixMaker.state() == null, "not allowed: nothing is prepared");

        // 準備の途中で組を変えたら、新しい組だけが出来上がる
        MixPrefs.setPartner(c, voice(10));
        MixMaker.ensure(c);
        check(MixMaker.state() != null && MixMaker.state().isFor(voice(8), voice(10)),
                "prepares the new pair");
        VoicePrefs.select(c, voice(3));
        MixPrefs.setPartner(c, voice(1));
        MixMaker.ensure(c);
        check(MixMaker.state().isFor(voice(3), voice(1)), "switches to the newer pair");
        await("newer pair prepared");
        check(MixPrefs.isReady(c, voice(3), voice(1)) && !MixPrefs.isReady(c, voice(8), voice(10)),
                "only the newer pair is saved");
        // 途中でオフにしたらやめる
        MixPrefs.setPartner(c, voice(7));
        MixMaker.ensure(c);
        MixPrefs.setOn(c, false);
        MixMaker.ensure(c);
        check(MixMaker.state() == null, "turning off stops preparing");
        Thread.sleep(300);
        check(!MixPrefs.isReady(c, voice(3), voice(7)), "stopped pair is not saved");

        // 壊れた記録は消して、いつもの声で読む（次に作り直せる）
        MixPrefs.setOn(c, true);
        MixPrefs.setPartner(c, voice(1));
        File file = new File(c.getFilesDir(), "voicevox/mix/v" + MixProfile.VERSION + "-3-1.bin");
        check(file.length() > 55000 && file.length() < 65000, "file size " + file.length());
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(new byte[100]);
        }
        VoiceTuning broken = VoicePrefs.tuning(c);
        check(broken.mix != null, "broken file looks ready");
        check(Arrays.equals(engine.synthesizePcm(text, 130, 100, broken), base),
                "broken file: reads in the usual voice");
        check(!file.exists() && VoicePrefs.tuning(c).mix == null, "broken file is removed");
    }
}
