package jp.boibokun.tts;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 声を作る前に、読み間違えやすい書き方を、正しく読まれる書き方へ直す。
 * 画面の文字や、読み上げる・読まないの判断には関わらない。
 *
 * <ul>
 * <li>英単語: 表（english.tsv）→ 大文字の切れ目で分けて表 → VOICEVOX公式の
 *     kanalizer による推測、の順でカタカナにする。略語は1文字ずつのまま
 * <li>日本語の言い回し: 表（fixes.tsv）にあるものだけ直す
 * <li>数字まわり: 3件、10:30、2027/1/5、5GB など
 * </ul>
 *
 * 利用者が登録した言葉は、いつも先に見つけて、そのまま残す
 * （読みは VOICEVOX CORE のユーザー辞書が決める）。
 * Android の機能は使わない。
 */
final class Yomi {
    /** 表に無い英単語の読みを推測する。分からなければ null。 */
    interface Guess {
        String kana(String lowercaseWord);
    }

    private static final class Fix {
        final String from;
        final String to;
        final String notAfter;
        final String notBefore;

        Fix(String from, String to, String notAfter, String notBefore) {
            this.from = from;
            this.to = to;
            this.notAfter = notAfter;
            this.notBefore = notBefore;
        }
    }

    private static final String SPELL = "-";
    /** 推測に回す長さの上限。これより長い英字の並びは単語ではない。 */
    private static final int LONGEST_GUESS = 20;

    private final Map<String, String> english = new HashMap<>();
    private final Map<Character, List<Fix>> fixes = new HashMap<>();

    Yomi(Reader englishTable, Reader fixTable) throws IOException {
        for (String[] row : rows(englishTable)) {
            if (row.length >= 2) english.put(row[0], row[1]);
        }
        for (String[] row : rows(fixTable)) {
            if (row.length < 2 || row[0].isEmpty()) continue;
            Fix fix = new Fix(row[0], row[1], row.length > 2 ? row[2] : "",
                    row.length > 3 ? row[3] : "");
            char head = fix.from.charAt(0);
            List<Fix> same = fixes.get(head);
            if (same == null) {
                same = new ArrayList<>();
                fixes.put(head, same);
            }
            same.add(fix);
        }
    }

    private static List<String[]> rows(Reader reader) throws IOException {
        List<String[]> out = new ArrayList<>();
        BufferedReader in = new BufferedReader(reader);
        String line;
        while ((line = in.readLine()) != null) {
            if (!line.isEmpty() && line.charAt(0) != '#') out.add(line.split("\t"));
        }
        return out;
    }

    /**
     * @param words   利用者が登録した言葉
     * @param letters 英単語をカタカナで読むか
     * @param guess   表に無い英単語の推測（null なら推測しない）
     */
    String prepare(String text, WordFinder words, boolean letters, Guess guess) {
        int n = text.length();
        StringBuilder out = new StringBuilder(n + 16);
        int i = 0;
        while (i < n) {
            String own = words.at(text, i);
            if (own != null) {
                out.append(words.spoken(own));
                i += own.length();
                if (tight(own) && i + 1 < n && isSpace(text.charAt(i))
                        && (isWord(text.charAt(i + 1)) || words.at(text, i + 1) != null)) {
                    i++; // 「C++ を」も「C++を」と続けて読む
                }
                continue;
            }
            char c = text.charAt(i);
            if (words.unmark(c) != null) {
                out.append('　'); // もとの文にある字を、登録語と取り違えない
                i++;
                continue;
            }
            if (isLetter(c)) {
                int end = tokenEnd(text, i);
                int whole = letters ? pairEnd(text, i, end) : i;
                if (whole > i) {
                    out.append(english.get(
                            half(text.substring(i, whole)).toLowerCase(Locale.ROOT)));
                    i = whole;
                    continue;
                }
                out.append(letters ? englishAt(text, i, end, guess) : text.substring(i, end));
                i = end;
            } else if (isDigit(c)) {
                int used = number(text, i, words, out);
                i += used;
            } else if (isSpace(c) && ((letters && joins(text, i)) || beforeOwn(text, i, words))) {
                i++;
            } else if (letters && (half(c) == '-' || c == '_') && insideWord(text, i, out)) {
                i++; // review-fixes は「レビュー、フィクシーズ」でなく続けて読む
            } else if ((c == '$' || c == '＄') && dollars(text, i) > 0) {
                int end = dollars(text, i);
                out.append(text, i + 1, end).append("ドル");
                i = end;
            } else {
                Fix fix = fixAt(text, i, words);
                if (fix != null) {
                    out.append(fix.to);
                    i += fix.from.length();
                } else {
                    out.append(c);
                    i++;
                }
            }
        }
        return out.toString();
    }

    // ---- 日本語の言い回し ----

    private Fix fixAt(String text, int i, WordFinder words) {
        List<Fix> same = fixes.get(text.charAt(i));
        if (same == null) return null;
        Fix best = null;
        for (Fix fix : same) {
            int end = i + fix.from.length();
            if (!text.startsWith(fix.from, i)) continue;
            if (i > 0 && listed(fix.notAfter, text.charAt(i - 1))) continue;
            if (end < text.length() && listed(fix.notBefore, text.charAt(end))) continue;
            if (best == null || fix.from.length() > best.from.length()) best = fix;
        }
        if (best == null) return null;
        for (int k = i + 1; k < i + best.from.length(); k++) {
            if (words.at(text, k) != null) return null;
        }
        return best;
    }

    /** 表の「直さない文字」に当たるか。「漢」は漢字すべてを表す。 */
    private static boolean listed(String chars, char c) {
        return chars.indexOf(c) >= 0
                || (chars.indexOf('漢') >= 0 && ((c >= '一' && c <= '鿿') || c == '々'));
    }

    // ---- 数字まわり ----

    /** i から始まる数字を読みやすく書き出し、使った文字数を返す。 */
    private int number(String text, int i, WordFinder words, StringBuilder out) {
        int n = text.length();
        int end = i;
        while (end < n && isDigit(text.charAt(end))) end++;
        // 数字と後ろの文字をまとめて登録した言葉（「3件」など）は上で見つかっている
        boolean fresh = i == 0 || "0123456789.:：/／-－,".indexOf(half(text.charAt(i - 1))) < 0;
        if (fresh) {
            int used = dateAt(text, i, end, out);
            if (used == 0) used = clockAt(text, i, end, out);
            if (used > 0) return used;
        }
        out.append(text, i, end);
        if (end >= n || words.at(text, end) != null) return end - i;
        if (text.charAt(end) == '件' && half(text.charAt(end - 1)) == '3') {
            out.append("ケン"); // 「3件」は「さんげん」と読まれてしまう
            return end + 1 - i;
        }
        String unit = bytesUnit(text, end);
        if (unit != null) {
            out.append(unit);
            return end + 2 - i;
        }
        return end - i;
    }

    private static String bytesUnit(String text, int at) {
        if (at + 2 > text.length() || half(text.charAt(at + 1)) != 'B') return null;
        if (at + 2 < text.length() && isLetter(text.charAt(at + 2))) return null;
        switch (half(text.charAt(at))) {
            case 'K':
            case 'k':
                return "キロバイト";
            case 'M':
                return "メガバイト";
            case 'G':
                return "ギガバイト";
            case 'T':
                return "テラバイト";
            default:
                return null;
        }
    }

    /** 2027/1/5、2027-01-05 を年月日にする。使った文字数。違えば 0。 */
    private static int dateAt(String text, int i, int end, StringBuilder out) {
        if (end - i != 4 || end >= text.length()) return 0;
        char mark = half(text.charAt(end));
        if (mark != '/' && mark != '-') return 0;
        int monthEnd = digitsEnd(text, end + 1);
        if (monthEnd == end + 1 || monthEnd >= text.length()
                || half(text.charAt(monthEnd)) != mark) return 0;
        int dayEnd = digitsEnd(text, monthEnd + 1);
        if (dayEnd == monthEnd + 1 || continues(text, dayEnd, mark)) return 0;
        int year = value(text, i, end);
        int month = value(text, end + 1, monthEnd);
        int day = value(text, monthEnd + 1, dayEnd);
        if (year < 1000 || month < 1 || month > 12 || day < 1 || day > 31) return 0;
        out.append(year).append('年').append(month).append('月').append(day).append('日');
        return dayEnd - i;
    }

    /** 10:30 を10時30分にする。使った文字数。違えば 0。 */
    private static int clockAt(String text, int i, int end, StringBuilder out) {
        if (end - i > 2 || end >= text.length() || half(text.charAt(end)) != ':') return 0;
        int minuteEnd = digitsEnd(text, end + 1);
        if (minuteEnd != end + 3 || continues(text, minuteEnd, ':')) return 0;
        int hour = value(text, i, end);
        int minute = value(text, end + 1, minuteEnd);
        // 16:10 は画面の縦横比のことが多いので、そのままにする
        if (hour > 24 || minute > 59 || (hour == 16 && minute == 10)) return 0;
        out.append(hour).append('時');
        if (minute > 0) out.append(minute).append('分');
        return minuteEnd - i;
    }

    private static boolean continues(String text, int at, char mark) {
        if (at >= text.length()) return false;
        char c = half(text.charAt(at));
        return isDigit(c) || (c == mark && at + 1 < text.length()
                && isDigit(text.charAt(at + 1)));
    }

    /** $50、$1,200 の終わり。違えば 0。 */
    private static int dollars(String text, int i) {
        int end = i + 1;
        while (end < text.length() && (isDigit(text.charAt(end))
                || ((half(text.charAt(end)) == ',' || half(text.charAt(end)) == '.')
                && end > i + 1 && end + 1 < text.length() && isDigit(text.charAt(end + 1))))) {
            end++;
        }
        if (end == i + 1) return 0;
        if (end < text.length() && isLetter(text.charAt(end))) return 0;
        if (end + 1 < text.length() && isSpace(text.charAt(end))
                && isLetter(text.charAt(end + 1))) return 0;
        return end;
    }

    private static int digitsEnd(String text, int from) {
        int end = from;
        while (end < text.length() && end - from < 3 && isDigit(text.charAt(end))) end++;
        return end - from > 2 ? from : end;
    }

    private static int value(String text, int from, int to) {
        int v = 0;
        for (int i = from; i < to; i++) v = v * 10 + half(text.charAt(i)) - '0';
        return v;
    }

    // ---- 英単語 ----

    /** 英字の並びの終わり。don't のような途中の「'」は含める。 */
    private static int tokenEnd(String text, int i) {
        int end = i;
        while (end < text.length()) {
            if (isLetter(text.charAt(end))) {
                end++;
            } else if (half(text.charAt(end)) == '\'' && end > i
                    && end + 1 < text.length() && isLetter(text.charAt(end + 1))) {
                end += 2;
            } else {
                break;
            }
        }
        return end;
    }

    private String englishAt(String text, int i, int end, Guess guess) {
        String raw = text.substring(i, end);
        String word = half(raw);
        String laugh = laugh(text, i, end, word);
        if (laugh != null) return laugh;
        if (word.equals("No") && end < text.length() && half(text.charAt(end)) == '.'
                && end + 1 < text.length()) {
            return raw; // No.1 は辞書が「ナンバー」と読む
        }
        if (word.equals("a")) return articleA(text, i, end) ? "ア" : raw;
        if (word.equals("the") && end + 1 < text.length() && isSpace(text.charAt(end))
                && "aeio".indexOf(half(text.charAt(end + 1))) >= 0) {
            return "ジ";
        }
        String kana = word(word, guess);
        return kana == null ? raw : kana;
    }

    /** Wi-Fi、Thank you のように、2語まとめて表にある言葉の終わり。無ければ i。 */
    private int pairEnd(String text, int i, int end) {
        if (end >= text.length()
                || (half(text.charAt(end)) != '-' && text.charAt(end) != ' ')) return i;
        int last = tokenEnd(text, end + 1);
        return last > end + 1 && english.containsKey(
                half(text.substring(i, last)).toLowerCase(Locale.ROOT)) ? last : i;
    }

    /** 文末などの「w」「www」。日本語のすぐ後ろだけ「、わら」と読む。 */
    private static String laugh(String text, int i, int end, String word) {
        for (int k = 0; k < word.length(); k++) {
            if (word.charAt(k) != 'w') return null;
        }
        if (i == 0 || !(isJapanese(text.charAt(i - 1))
                || "。！？!?）)」".indexOf(text.charAt(i - 1)) >= 0)) return null;
        if (end < text.length() && isDigit(text.charAt(end))) return null;
        boolean more = end < text.length() && isJapanese(text.charAt(end));
        return more ? "、わら、" : "、わら";
    }

    /** 「a pen」の a か。「プランa」などの記号は1文字の名前で読む。 */
    private static boolean articleA(String text, int i, int end) {
        if (i > 0 && !isSpace(text.charAt(i - 1))) return false;
        return end + 2 < text.length() && isSpace(text.charAt(end))
                && isLetter(text.charAt(end + 1)) && isLetter(text.charAt(end + 2));
    }

    /** 英単語1つの読み。1文字ずつ読むもの・分からないものは null。 */
    private String word(String word, Guess guess) {
        String lower = word.toLowerCase(Locale.ROOT);
        int quote = word.indexOf('\'');
        if (quote >= 0) {
            String known = english.get(lower);
            if (known != null) return known;
            String stem = word(word.substring(0, quote), guess);
            if (stem == null) return null;
            if (!lower.endsWith("'s")) {
                String rest = word(word.substring(quote + 1), guess);
                return rest == null ? null : stem + rest;
            }
            return stem + ("pkft".indexOf(lower.charAt(quote - 1)) >= 0 ? "ス" : "ズ");
        }
        if (word.length() < 2) return null;
        if (isUpper(word)) {
            // 3文字までの大文字は略語とみなし、単語だと決めたもの（表の大文字）だけ直す
            String known = english.get(word);
            if (known == null && word.length() >= 4) known = english.get(lower);
            if (known != null) return known.equals(SPELL) ? null : known;
            return word.length() >= 5 && pronounceable(lower) ? guess(lower, guess) : null;
        }
        String known = english.get(lower);
        if (known != null) return known.equals(SPELL) ? null : known;
        List<String> parts = split(word);
        if (parts.size() > 1) {
            StringBuilder joined = new StringBuilder();
            boolean changed = false;
            for (String part : parts) {
                String kana = word(part, guess);
                joined.append(kana == null ? part : kana);
                changed |= kana != null;
            }
            return changed ? joined.toString() : null;
        }
        return word.length() >= 3 && hasVowel(lower) ? guess(lower, guess) : null;
    }

    private static String guess(String lower, Guess guess) {
        return guess == null || lower.length() > LONGEST_GUESS ? null : guess.kana(lower);
    }

    /** 大文字の切れ目で分ける（readText → read, Text ／ JSONFile → JSON, File）。 */
    static List<String> split(String word) {
        List<String> parts = new ArrayList<>();
        int begin = 0;
        for (int i = 1; i < word.length(); i++) {
            boolean up = word.charAt(i) <= 'Z';
            boolean prevUp = word.charAt(i - 1) <= 'Z';
            boolean nextLow = i + 1 < word.length() && word.charAt(i + 1) > 'Z';
            if (up && (!prevUp || nextLow)) {
                parts.add(word.substring(begin, i));
                begin = i;
            }
        }
        parts.add(word.substring(begin));
        return parts;
    }

    private static boolean isUpper(String word) {
        for (int i = 0; i < word.length(); i++) {
            if (word.charAt(i) > 'Z') return false;
        }
        return true;
    }

    private static boolean hasVowel(String lower) {
        for (int i = 0; i < lower.length(); i++) {
            if ("aeiouy".indexOf(lower.charAt(i)) >= 0) return true;
        }
        return false;
    }

    /** 大文字だけの並びを単語として読めそうか（子音が4つ以上続かない）。 */
    private static boolean pronounceable(String lower) {
        int run = 0;
        int vowels = 0;
        for (int i = 0; i < lower.length(); i++) {
            if ("aeiouy".indexOf(lower.charAt(i)) >= 0) {
                run = 0;
                vowels++;
            } else if (++run >= 4) {
                return false;
            }
        }
        return vowels * 4 >= lower.length();
    }

    /**
     * 英単語どうし、英単語と日本語・数字の間の空白か。残すと、そこで
     * 間が空いて「今日は、クロード、を使う」のように途切れる。
     */
    private static boolean joins(String text, int i) {
        if (i == 0 || i + 1 >= text.length()) return false;
        char a = text.charAt(i - 1);
        char b = text.charAt(i + 1);
        return (isLetter(a) && (isLetter(b) || isDigit(b) || isJapanese(b)))
                || (isLetter(b) && (isDigit(a) || isJapanese(a)));
    }

    /** 「今日は .NET」のように、英数字を含む登録語の前の空白か。 */
    private static boolean beforeOwn(String text, int i, WordFinder words) {
        if (i == 0 || i + 1 >= text.length() || !isWord(text.charAt(i - 1))) return false;
        String own = words.at(text, i + 1);
        return own != null && tight(own);
    }

    /** 前後の空白で間を空けない登録語か。「♪」などの後の空白は、間として残す。 */
    private static boolean tight(String own) {
        for (int i = 0; i < own.length(); i++) {
            if (isLetter(own.charAt(i)) || isDigit(own.charAt(i))) return true;
        }
        return false;
    }

    private static boolean isWord(char c) {
        return isLetter(c) || isDigit(c) || isJapanese(c);
    }

    /** 英単語をつなぐ「-」「_」で、前の単語をカタカナにしたところか。 */
    private static boolean insideWord(String text, int i, StringBuilder out) {
        return i > 0 && i + 1 < text.length() && isLetter(text.charAt(i - 1))
                && isLetter(text.charAt(i + 1)) && isJapanese(out.charAt(out.length() - 1));
    }

    // ---- 文字の種類 ----

    static boolean isLetter(char c) {
        c = half(c);
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    static boolean isDigit(char c) {
        c = half(c);
        return c >= '0' && c <= '9';
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '　' || c == '\u00a0';
    }

    static boolean isJapanese(char c) {
        return (c >= 'ぁ' && c <= 'ゟ') || (c >= 'ァ' && c <= 'ヺ') || c == 'ー'
                || (c >= '一' && c <= '鿿') || c == '々';
    }

    /** 全角の英数字・記号を半角にする。 */
    static char half(char c) {
        if (c >= '！' && c <= '～') return (char) (c - 0xFEE0);
        return c == '’' ? '\'' : c;
    }

    static String half(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) sb.append(half(s.charAt(i)));
        return sb.toString();
    }
}
