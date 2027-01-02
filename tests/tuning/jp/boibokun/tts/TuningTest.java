package jp.boibokun.tts;

import android.content.Context;
import java.util.HashSet;
import java.util.Set;
import jp.boibokun.tts.VoiceTuning.Item;
import jp.hiroshiba.voicevoxcore.AccentPhrase;
import jp.hiroshiba.voicevoxcore.AudioQuery;
import jp.hiroshiba.voicevoxcore.Mora;

/** 声の調整が、合成の値・間・保存に正しく反映されるかのテスト。 */
public class TuningTest {
    static void check(boolean ok, String name) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) System.exit(1);
    }

    static boolean near(double a, double b) { return Math.abs(a - b) < 1e-9; }

    /** 「、」が1つある文の AudioQuery。 */
    static AudioQuery query() {
        AudioQuery q = new AudioQuery();
        for (int i = 0; i < 2; i++) {
            AccentPhrase p = new AccentPhrase();
            Mora m = new Mora();
            m.vowelLength = 0.1;
            m.pitch = 5.5;
            p.moras.add(m);
            if (i == 0) {
                p.pauseMora = new Mora();
                p.pauseMora.vowelLength = 0.32;
            }
            q.accentPhrases.add(p);
        }
        return q;
    }

    static AudioQuery tuned(int rate, int pitch, VoiceTuning t) {
        AudioQuery q = query();
        AudioQueryTuner.apply(q, rate, pitch, t);
        return q;
    }

    public static void main(String[] args) {
        VoiceTuning std = VoiceTuning.STANDARD;

        // ---- 何も変えていない人の音は、調整機能が付く前（v0.6.25まで）と同じ。
        // 疑問文の語尾上げだけは、VOICEVOX本来の既定に合わせてオンにした ----
        boolean same = true;
        for (int rate = 10; rate <= 600; rate += 7) {
            for (int pitch = 0; pitch <= 400; pitch += 13) {
                AudioQuery q = tuned(rate, pitch, std);
                double speed = rate / 100.0;
                if (speed < 0.5) speed = 0.5;
                if (speed > 3.0) speed = 3.0;
                double p = (pitch / 100.0 - 1.0) * 0.2;
                if (p < -0.15) p = -0.15;
                if (p > 0.15) p = 0.15;
                same &= q.speedScale == speed && q.pitchScale == p
                        && q.intonationScale == 1.0 && q.volumeScale == 1.0
                        && q.prePhonemeLength == 0.01 && q.postPhonemeLength == 0.03
                        && q.accentPhrases.get(0).pauseMora.vowelLength == 0.32;
            }
        }
        check(same && std.upspeak, "standard query is the same as before");
        boolean comma = true;
        for (int rate = 50; rate <= 300; rate++) {
            comma &= std.commaBytes(rate) == 24000 * 2 * 15 / Math.max(50, rate) / 2 * 2
                    && std.gapBytes("次の文なのだ。", rate) == 0
                    && std.leadBytes(rate) == 0;
        }
        check(comma, "standard silence is the same as before");
        check(std.extraMs("長い文。次の文、続き。", 100) == 0, "standard adds no time");

        // ---- 項目ごとの効き方 ----
        AudioQuery q = tuned(100, 100, std.with(Item.INTONATION, 150));
        check(near(q.intonationScale, 1.5) && q.volumeScale == 1.0 && q.pitchScale == 0,
                "intonation only");
        check(tuned(100, 100, std.with(Item.INTONATION, 0)).intonationScale == 0,
                "intonation zero is flat");
        check(near(tuned(100, 100, std.with(Item.VOLUME, 130)).volumeScale, 1.3), "volume");
        check(near(tuned(100, 100, std.with(Item.PITCH, 7)).pitchScale, 0.07)
                && near(tuned(100, 100, std.with(Item.PITCH, -15)).pitchScale, -0.15),
                "pitch");
        // 読書アプリの高さとは足し合わせ、VOICEVOXの範囲で止める
        check(near(tuned(100, 120, std.with(Item.PITCH, 5)).pitchScale, 0.09)
                && near(tuned(100, 120, std.with(Item.PITCH, -4)).pitchScale, 0)
                && near(tuned(100, 400, std.with(Item.PITCH, 15)).pitchScale, 0.15)
                && near(tuned(100, 400, std.with(Item.PITCH, -5)).pitchScale, 0.10),
                "pitch adds to the caller's pitch");
        check(near(tuned(180, 100, std.with(Item.PITCH, 3)).speedScale, 1.8),
                "tuning keeps the caller's speed");
        check(near(tuned(100, 100, std.with(Item.PAUSE, 200))
                .accentPhrases.get(0).pauseMora.vowelLength, 0.64)
                && tuned(100, 100, std.with(Item.PAUSE, 0))
                .accentPhrases.get(0).pauseMora.vowelLength == 0, "pause inside a sentence");
        check(tuned(100, 100, std.with(Item.PAUSE, 200))
                .accentPhrases.get(0).moras.get(0).vowelLength == 0.1,
                "pause keeps the length of sounds");

        // 長い間は合成に含めず、後から無音を足す（読み始めを遅くしない）
        VoiceTuning gap = std.with(Item.GAP, 53).with(Item.LEAD, 31);
        q = tuned(100, 100, gap);
        check(q.prePhonemeLength == 0.01 && q.postPhonemeLength == 0.03,
                "long silence is not synthesized");
        check(Math.abs(gap.gapBytes("次の文なのだ。", 100) - 24000) <= 2
                && Math.abs(gap.gapBytes("次の文なのだ。", 200) - 12000) <= 2
                && Math.abs(gap.leadBytes(100) - 14400) <= 2, "silence length");
        check(gap.gapBytes("改行で終わる行", 100) > 0 && gap.gapBytes("本当？", 100) > 0,
                "gap after any sentence end");
        check(gap.gapBytes("まだ続く文の、", 100) == 0
                && gap.gapBytes("あ".repeat(80), 100) == 0, "no gap inside a sentence");
        check(std.with(Item.PAUSE, 200).gapBytes("まだ続く文の、", 100) == 7200
                && std.with(Item.PAUSE, 0).gapBytes("まだ続く文の、", 100) == 0,
                "longer pause where a sentence is cut at a comma");
        q = tuned(100, 100, std.with(Item.GAP, 0).with(Item.LEAD, 0));
        check(q.prePhonemeLength == 0 && q.postPhonemeLength == 0, "silence can be zero");
        boolean even = true;
        for (Item i : new Item[]{Item.GAP, Item.LEAD, Item.PAUSE}) {
            for (int v = i.min; v <= i.max; v++) {
                for (int rate = 50; rate <= 300; rate += 9) {
                    VoiceTuning t = std.with(i, v);
                    even &= (t.gapBytes("文。", rate) | t.leadBytes(rate)
                            | t.commaBytes(rate)) % 2 == 0
                            && t.gapBytes("文。", rate) >= 0 && t.commaBytes(rate) >= 0;
                }
            }
        }
        check(even, "silence is whole samples");
        // 見張りの猶予は、実際に足す無音より長い
        String list = "注文。配送。返品。はい。".repeat(20);
        long added = 80L * gap.gapBytes("注文。", 100) * 1000 / 48000;
        check(gap.extraMs(list, 100) >= added && gap.extraMs(list, 50) >= 2 * added,
                "watchdog allowance covers the added silence");

        // ---- 先読みの取り違え防止・表示 ----
        Set<String> keys = new HashSet<>();
        keys.add(std.key());
        int n = 1;
        for (Item i : Item.values()) {
            keys.add(std.with(i, i.standard + i.step).key());
            n++;
        }
        keys.add(std.withUpspeak(false).key());
        check(keys.size() == n + 1, "every item changes the key");
        check(std.with(Item.VOLUME, 150).with(Item.VOLUME, 100).isStandard()
                && !std.withUpspeak(false).isStandard(), "back to standard");
        check(std.summary().isEmpty() && std.with(Item.INTONATION, 130).with(Item.PITCH, 3)
                .with(Item.GAP, 50).withUpspeak(false).summary()
                .equals("抑揚 130%・高さ +3・文と文の間 0.50秒・語尾上げ オフ"), "summary");
        check(Item.GAP.text(3).equals("0.03秒") && Item.LEAD.text(150).equals("1.50秒")
                && Item.PITCH.text(-3).equals("-3") && Item.PITCH.text(0).equals("0"),
                "value text");

        // ---- 保存 ----
        Context c = new Context();
        check(VoicePrefs.tuning(c).isStandard(), "first use is standard");
        VoiceTuning mine = std.withUpspeak(false);
        for (Item i : Item.values()) mine = mine.with(i, i.max - 1);
        VoicePrefs.setSpeedPercent(c, 150);
        VoicePrefs.setTuning(c, mine);
        check(VoicePrefs.tuning(c).key().equals(mine.key())
                && VoicePrefs.speedPercent(c) == 150, "saved and read back");
        VoicePrefs.setTuning(c, std);
        check(VoicePrefs.tuning(c).isStandard() && VoicePrefs.speedPercent(c) == 150,
                "reset keeps speed");
        for (Item i : Item.values()) c.getSharedPreferences("", 0).map.put(i.key, 99999);
        boolean max = true;
        for (Item i : Item.values()) max &= VoicePrefs.tuning(c).get(i) == i.max;
        check(max, "out of range values are limited");
        System.out.println("ALL PASS (tuning)");
    }
}
