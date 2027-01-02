package jp.boibokun.tts;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ユーザー辞書の「言葉」と「読み」の確認と、高さ（アクセント）の計算。
 * 読みの決まりは VOICEVOX CORE 0.17.3 の UserDictWord に合わせる
 * （合わない読みを渡すと例外になるため、登録の前に分かる言葉で知らせる）。
 * Android の機能は使わない。
 */
final class YomiKana {
    private YomiKana() {}

    static final int LONGEST = 50;
    private static final String SMALL = "ァィゥェォャュョヮ";
    /** 拍の数え方。CORE の count_ojt_moras と同じ。 */
    private static final Pattern MORA = Pattern.compile("イェ|ヴ[ャュョ]|[トド]ゥ"
            + "|[テデ][ィャュョ]|デェ|[クグ]ヮ|[キシチニヒミリギジビピ][ェャュョ]"
            + "|[ツフヴ]ァ|[ウスツフヴズ]ィ|[ウツフヴ][ェォ]|[ァ-ヴー]");

    /** 言葉の前後の空白を除き、改行などを空白にする。 */
    static String cleanSurface(String s) {
        return s.replaceAll("[\\p{Cntrl}]+", " ").replaceAll("^[\\s　]+|[\\s　]+$", "");
    }

    /** 登録できない言葉なら、その理由。できるなら null。 */
    static String surfaceError(String surface) {
        if (surface.isEmpty()) return "言葉を入れてください。";
        if (surface.length() > LONGEST) return "言葉は" + LONGEST + "文字までです。";
        boolean readable = false;
        for (int i = 0; i < surface.length(); i++) {
            char c = surface.charAt(i);
            if (Character.isSurrogate(c)) return "絵文字や特殊な文字は登録できません。";
            readable |= "、。，．,.！？!?「」『』（）()…・ー〜~-－ 　\"'".indexOf(c) < 0;
        }
        return readable ? null : "句読点やかっこだけの言葉は登録できません。";
    }

    /** ひらがな・半角カナをカタカナにし、同じ音の別の書き方をそろえる。 */
    static String clean(String input) {
        String s = Normalizer.normalize(input, Normalizer.Form.NFKC);
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c) || c == '・' || c == '\'') continue;
            c = katakana(c);
            switch (c) {
                case 'ヂ': c = 'ジ'; break;
                case 'ヅ': c = 'ズ'; break;
                case 'ヲ': c = 'オ'; break;
                case 'ヰ': c = 'イ'; break;
                case 'ヱ': c = 'エ'; break;
                case 'ヵ': c = 'カ'; break;
                case 'ヶ': c = 'ケ'; break;
                case '-': case '~': case '〜': case '―': case '‐': case '−': case '─':
                    c = 'ー';
                    break;
                default:
                    break;
            }
            out.append(c);
        }
        return out.toString();
    }

    static char katakana(char c) {
        return c >= 'ぁ' && c <= 'ゖ' ? (char) (c + 'ァ' - 'ぁ') : c;
    }

    /** 登録できない読みなら、その理由。できるなら null。kana は clean 済み。 */
    static String error(String kana) {
        if (kana.isEmpty()) return "読みを入れてください。";
        if (kana.length() > LONGEST) return "読みは" + LONGEST + "文字までです。";
        for (int i = 0; i < kana.length(); i++) {
            char c = kana.charAt(i);
            if ((c < 'ァ' || c > 'ヴ') && c != 'ー') {
                int end = i + (Character.isHighSurrogate(c) && i + 1 < kana.length() ? 2 : 1);
                String bad = "「" + kana.substring(i, end) + "」は読みに使えません。";
                if (Yomi.isLetter(c) || Yomi.isDigit(c)) {
                    return bad + "「えー」「に」のように、ひらがなかカタカナで書いてください。";
                }
                return bad + "ひらがなかカタカナだけで書いてください。";
            }
        }
        if (SMALL.indexOf(kana.charAt(0)) >= 0 || kana.charAt(0) == 'ー'
                || kana.charAt(0) == 'ッ') {
            return "「" + kana.charAt(0) + "」から始まる読みは作れません。";
        }
        for (int i = 0; i + 1 < kana.length(); i++) {
            char c = kana.charAt(i);
            char next = kana.charAt(i + 1);
            if ((SMALL.indexOf(c) >= 0 && SMALL.indexOf(next) >= 0)
                    || (c == 'ッ' && (next == 'ッ' || SMALL.indexOf(next) >= 0))) {
                return "「" + c + next + "」のように、小さい文字は続けられません。";
            }
            if (next == 'ヮ' && c != 'ク' && c != 'グ') {
                return "「ゎ」は「くゎ」「ぐゎ」のときだけ使えます。";
            }
        }
        return null;
    }

    /** 読みを拍に分ける（シャ→1つ、ッ・ン・ー→それぞれ1つ）。 */
    static List<String> moras(String kana) {
        List<String> out = new ArrayList<>();
        Matcher m = MORA.matcher(kana);
        while (m.find()) out.add(m.group());
        return out;
    }

    /** 拍を、CORE が返す書き方（「ー」は母音、「ヲ」は「オ」）にする。 */
    static List<String> spoken(List<String> moras) {
        List<String> out = new ArrayList<>();
        char vowel = 0;
        for (String m : moras) {
            if (!m.equals("ー") || vowel == 0) {
                out.add(m.equals("ヲ") ? "オ" : m);
                vowel = vowel(m.charAt(m.length() - 1));
            } else {
                out.add(String.valueOf(vowel));
            }
        }
        return out;
    }

    /**
     * 「トウキョウ」を「トーキョー」にしたもの。変わらなければ null。
     * 「イノウエ」のように、のばさない言葉もあるので、すすめるだけにする。
     */
    static String stretched(String kana) {
        StringBuilder out = new StringBuilder(kana);
        for (int i = 1; i < out.length(); i++) {
            char vowel = vowel(out.charAt(i - 1));
            char c = out.charAt(i);
            boolean small = i + 1 < out.length() && SMALL.indexOf(out.charAt(i + 1)) >= 0;
            if (!small && ((c == 'ウ' && (vowel == 'オ' || vowel == 'ウ'))
                    || (c == 'イ' && vowel == 'エ'))) {
                out.setCharAt(i, 'ー');
            }
        }
        String s = out.toString();
        return s.equals(kana) ? null : s;
    }

    /**
     * 「ズンダモンです」と試しに読むための、CORE の読み方の記法。
     *
     * @param accent 何拍目の後で下がるか。0 は下がらない
     */
    static String sample(String kana, int accent) {
        // この記法には「ー」が無いので、前の音の母音にする
        List<String> moras = spoken(moras(kana));
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < moras.size(); i++) {
            if (!moras.get(i).equals("ー")) out.append(moras.get(i));
            if (i + 1 == accent) out.append('\'');
        }
        return out.append(accent == 0 ? "デ'_ス" : "デ_ス").toString();
    }

    /** kana の moraIndex 番目（0から）の拍を高く読むか（東京の言葉の決まり）。 */
    static boolean high(int moraIndex, int accent) {
        if (accent == 1) return moraIndex == 0;
        return moraIndex > 0 && (accent == 0 || moraIndex < accent);
    }

    static char vowel(char c) {
        if (c == 'ン') return 'ン';
        if ("アカサタナハマヤラワガザダバパァャヮ".indexOf(c) >= 0) return 'ア';
        if ("イキシチニヒミリギジビピィ".indexOf(c) >= 0) return 'イ';
        if ("ウクスツヌフムユルグズブプヴゥュ".indexOf(c) >= 0) return 'ウ';
        if ("エケセテネヘメレゲゼデベペェ".indexOf(c) >= 0) return 'エ';
        if ("オコソトノホモヨロゴゾドボポォョヲ".indexOf(c) >= 0) return 'オ';
        return 0;
    }
}
