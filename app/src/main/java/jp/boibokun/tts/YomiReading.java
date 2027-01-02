package jp.boibokun.tts;

import java.util.ArrayList;
import java.util.List;

/**
 * VOICEVOX CORE が返す読みを、画面に出すふつうの書き方にする。
 * CORE は「東京」を「トオキョオ」、「を」を「オ」と返すので、のばす音は
 * 「ー」にし、文にかなで書いてある所（「を」「欲しい」「クォ」）と、利用者が
 * 登録した読みは、その書き方に戻す。「クオ」「フユ」のように、元の字から
 * 確かめられない所は、そのまま出す。表示だけに使い、声や登録には使わない。
 * Android の機能は使わない。
 */
final class YomiReading {
    interface Analyzer {
        YomiReading analyze(String text) throws Exception;
    }

    /** 文の i 番目から始まる、読みの書き方が分かっている言葉。無ければ null。 */
    interface Spellings {
        Spelling at(int i);
    }

    static final class Spelling {
        final String kana;
        /** 文の中での長さ。 */
        final int length;

        Spelling(String kana, int length) {
            this.kana = kana;
            this.length = length;
        }
    }

    private static final String PAUSE = "、";
    private static final String VOWELS = "アイウエオ";
    private static final String SMALL = "ァィゥェォャュョヮ";
    private static final String LARGE = "アイウエオヤユヨワ";
    /** 1つの文で、書き方を確かめに行く数の上限。 */
    private static final int MOST = 60;

    /** CORE が返した拍。間は「、」。 */
    private final List<String> moras = new ArrayList<>();
    /** ふつうの書き方にした拍。 */
    private final List<String> shown = new ArrayList<>();

    /** 1つの句を足す。 */
    void add(List<String> phrase, boolean pause) {
        for (int i = 0; i < phrase.size(); i++) {
            String m = phrase.get(i);
            String before = shown.isEmpty() ? "" : shown.get(shown.size() - 1);
            // 「ケエエエ」は「ケーエー」。句の頭の母音は、前の音とつなげない
            boolean longer = i > 0 && VOWELS.contains(m) && !before.equals("ー")
                    && YomiKana.vowel(before.charAt(before.length() - 1)) == m.charAt(0);
            moras.add(m);
            shown.add(longer ? "ー" : m);
        }
        if (pause) {
            moras.add(PAUSE);
            shown.add(PAUSE);
        }
    }

    static String show(String text, Analyzer analyzer, Spellings own) throws Exception {
        YomiReading all = analyzer.analyze(text);
        int asked = 0;
        for (int i = 0; i < text.length() && asked < MOST; ) {
            Spelling s = own.at(i);
            if (s == null) s = written(text, i);
            if (s == null) {
                i++;
                continue;
            }
            i += s.length;
            List<String> want = units(s.kana);
            if (!all.mayHold(want)) continue;
            asked++;
            // そこまでの文の読みが全体の始まりと同じなら、終わりの位置が分かる
            YomiReading head = analyzer.analyze(text.substring(0, i));
            int to = head.moras.size();
            if (to > 0 && head.moras.get(to - 1).equals(PAUSE)) to--;
            int from = to - want.size();
            if (from >= 0 && to <= all.moras.size()
                    && head.moras.subList(0, to).equals(all.moras.subList(0, to))
                    && sound(want).equals(all.moras.subList(from, to))) {
                for (int k = 0; k < want.size(); k++) all.shown.set(from + k, want.get(k));
                all.stretchAfter(to);
            }
        }
        StringBuilder out = new StringBuilder();
        for (String m : all.shown) out.append(m);
        return out.toString();
    }

    /** 「わぁー」を「ワァア」にしない。at の1つ前が小さい字のときだけ、母音を「ー」にする。 */
    private void stretchAfter(int at) {
        if (at >= shown.size() || SMALL.indexOf(shown.get(at - 1)) < 0) return;
        String m = shown.get(at);
        if (VOWELS.contains(m) && m.charAt(0) == YomiKana.vowel(shown.get(at - 1).charAt(0))) {
            shown.set(at, "ー");
        }
    }

    /** CORE が返す単位に分けた読み。拍と違い、「デェ」は2つに分かれる。 */
    static List<String> units(String kana) {
        List<String> out = new ArrayList<>();
        for (String m : YomiKana.moras(kana)) {
            if (m.equals("デェ")) {
                out.add("デ");
                out.add("ェ");
            } else {
                out.add(m);
            }
        }
        return out;
    }

    /** units を、CORE が返す書き方にする。「クォ」「フュ」は「クオ」「フユ」になる。 */
    static List<String> sound(List<String> moras) {
        List<String> out = YomiKana.spoken(moras);
        for (int i = 0; i < out.size(); i++) {
            int small = out.get(i).length() == 1 ? SMALL.indexOf(out.get(i)) : -1;
            if (small >= 0) out.set(i, String.valueOf(LARGE.charAt(small)));
        }
        return out;
    }

    /** 文にかなで書いてある母音・「を」と、「クォ」のような2文字。 */
    private static Spelling written(String text, int i) {
        char c = YomiKana.katakana(text.charAt(i));
        char next = i + 1 < text.length() ? YomiKana.katakana(text.charAt(i + 1)) : 0;
        if (c >= 'ァ' && c <= 'ヴ' && SMALL.indexOf(next) >= 0) {
            return new Spelling("" + c + next, 2);
        }
        return c == 'ヲ' || VOWELS.indexOf(c) >= 0 ? new Spelling(String.valueOf(c), 1) : null;
    }

    /** 今の表示と違う書き方になりうる所が、どこかにあるか。 */
    private boolean mayHold(List<String> want) {
        List<String> sound = sound(want);
        for (int i = 0; i + want.size() <= moras.size(); i++) {
            if (moras.subList(i, i + want.size()).equals(sound)
                    && !shown.subList(i, i + want.size()).equals(want)) return true;
        }
        return false;
    }
}
