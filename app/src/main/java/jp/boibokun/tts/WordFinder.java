package jp.boibokun.tts;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 文の中から、利用者が登録した言葉を探す。大文字・小文字と全角・半角の
 * 違いは無視する。英字・数字で始まる（終わる）言葉は、その前（後ろ）に
 * 英字・数字が続いていないときだけ当てはめる（「AI」が「MAIL」に
 * 当たらないように）。
 *
 * 英字・数字・記号を含む言葉は、辞書に登録しても文の区切られ方しだいで
 * 効かない（「C++」「U-NEXT」など）。そこで、文章にまず出てこない漢字1文字を
 * 代わりの字にして登録し、文の中の言葉もその字に置き換えて渡す。
 */
final class WordFinder {
    static final WordFinder NONE = new WordFinder(Collections.<String>emptyList());

    private final Map<Character, List<String[]>> byHead = new HashMap<>();
    /** 言葉→代わりの字と、その逆。 */
    private final Map<String, Character> marks;
    private final Map<Character, String> marked = new HashMap<>();

    WordFinder(Collection<String> surfaces) {
        this(surfaces, Collections.<String, Character>emptyMap());
    }

    /** @param marks 辞書に渡し終えた、代わりの字 */
    WordFinder(Collection<String> surfaces, Map<String, Character> marks) {
        this.marks = marks;
        for (Map.Entry<String, Character> e : marks.entrySet()) {
            marked.put(e.getValue(), e.getKey());
        }
        for (String surface : surfaces) {
            if (surface.isEmpty()) continue;
            String key = fold(surface);
            List<String[]> same = byHead.get(key.charAt(0));
            if (same == null) {
                same = new ArrayList<>();
                byHead.put(key.charAt(0), same);
            }
            same.add(new String[]{key, surface});
        }
        for (List<String[]> same : byHead.values()) {
            Collections.sort(same, (a, b) -> b[0].length() - a[0].length());
        }
    }

    /** text の i から始まる登録語（登録したときの書き方）。無ければ null。 */
    String at(String text, int i) {
        if (byHead.isEmpty()) return null;
        List<String[]> same = byHead.get(fold(text.charAt(i)));
        if (same == null) return null;
        for (String[] word : same) {
            String key = word[0];
            int end = i + key.length();
            if (end > text.length()) continue;
            int k = 1;
            while (k < key.length() && fold(text.charAt(i + k)) == key.charAt(k)) k++;
            if (k < key.length()) continue;
            if (i > 0 && sameKind(text.charAt(i - 1), key.charAt(0))) continue;
            if (end < text.length()
                    && sameKind(text.charAt(end), key.charAt(key.length() - 1))) continue;
            return word[1];
        }
        return null;
    }

    /** 代わりの字で登録する言葉か。かなと漢字だけの言葉は、辞書に区切りを任せる。 */
    static boolean needsMark(String surface) {
        for (int i = 0; i < surface.length(); i++) {
            if (!Yomi.isJapanese(surface.charAt(i))) return true;
        }
        return false;
    }

    /** 登録語を声にするときに渡す書き方。 */
    String spoken(String surface) {
        Character mark = marks.get(surface);
        return mark == null ? surface : mark.toString();
    }

    /** 代わりの字なら、もとの言葉。違えば null。 */
    String unmark(char c) {
        return marked.get(c);
    }

    private static boolean sameKind(char a, char b) {
        return (Yomi.isLetter(a) && Yomi.isLetter(b)) || (Yomi.isDigit(a) && Yomi.isDigit(b));
    }

    private static char fold(char c) {
        c = Yomi.half(c);
        if (c == '　') c = ' ';
        return c >= 'A' && c <= 'Z' ? (char) (c + 32) : c;
    }

    /** 見分けない違い（大文字・小文字、全角・半角）をそろえた形。 */
    static String fold(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) sb.append(fold(s.charAt(i)));
        return sb.toString();
    }
}
