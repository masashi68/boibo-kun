package jp.boibokun.tts;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * LINEのリプライの説明文から、引用された人の名前と、返信の本文を取り出す。
 *
 * 実機（2027-01-02）のリプライの吹き出しは、中の文字が別々には届かず、全体が
 * 1つの説明文になっていた。
 *
 *   ○○のメッセージへのリプライ。○○の元のメッセージ：(元の文)(つなぎ)(返信の本文)
 *
 * 「つなぎ」は決まった7文字の言葉だが、診断には先頭しか残らないので、何なのかは
 * まだわからない。そこで言葉を決め打ちにせず、届いたリプライを比べて覚える。
 *   ・元の文を前に見ていれば、その続きは、どのリプライでも同じ言葉で始まる
 *   ・返信への返信なら、上の返信の終わりと、下の返信の始まりに同じ文があり、その
 *     前と後ろに同じ言葉がある
 */
final class LineReplyText {
    /** 読み取った結果。 */
    static final class Parts {
        final String to;      // 引用された人
        final String body;    // 返信の本文（始まりがわからなければ null）
        final boolean sure;   // 覚えたつなぎで分けたか

        private Parts(String to, String body, boolean sure) {
            this.to = to;
            this.body = body;
            this.sure = sure;
        }
    }

    private static final String MARK = "のメッセージへのリプライ";
    private static final Pattern HEAD = Pattern.compile(
            "^(.{1,80}?)" + MARK + "[。．.]\\s*\\1の元のメッセージ\\s*[：:]\\s*(.*)$", Pattern.DOTALL);
    /** つなぎをまだ覚えていないときに探す、本文の前の見出しらしい言葉。 */
    private static final Pattern LABEL = Pattern.compile(
            "(?:リプライ|返信|返事|メッセージ|本文|内容|コメント|回答)[^。、：:\\s]{0,6}[：:]\\s*");
    private static final int LONGEST = 20;  // つなぎの長さの上限
    private static final int TEXTS = 400;   // 覚えておく発言の数
    private static final int REPLIES = 12;  // 覚えておくリプライの数

    private final LinkedHashSet<String> texts = new LinkedHashSet<>();
    // 説明文→元の文の続き（つなぎ＋本文）。元の文を前に見たものだけ
    private final LinkedHashMap<String, String> tails = new LinkedHashMap<>();
    private final LinkedHashMap<String, String> rests = new LinkedHashMap<>(); // 説明文→名前の後の全部
    private String joint = "";

    static boolean isReply(String description) {
        return description.contains(MARK) && HEAD.matcher(description).matches();
    }

    /** 覚えたつなぎ。まだなら空。LINEの決まり文句だけで、名前と本文は入らない。 */
    String joint() {
        return joint;
    }

    /** 前に覚えたつなぎを戻す。 */
    void restore(String saved) {
        joint = saved;
    }

    /** 画面に出た発言。後でリプライの元の文として出てくることがある。 */
    void see(String text) {
        if (text.isEmpty()) return;
        texts.remove(text);
        texts.add(text);
        if (texts.size() > TEXTS) texts.remove(texts.iterator().next());
    }

    /** リプライの説明文なら分ける。違えば null。 */
    Parts parse(String description) {
        if (!description.contains(MARK)) return null;
        Matcher m = HEAD.matcher(description);
        if (!m.matches()) return null;
        String to = m.group(1);
        String rest = m.group(2);
        if (!rests.containsKey(description)) {
            if (joint.isEmpty() || !rest.contains(joint)) learnFromChain(rest);
            keep(rests, description, rest);
        }
        String tail = tailOf(rest);
        if (tail != null && !tail.equals(tails.get(description))) {
            keep(tails, description, tail);
            learn();
        }
        if (!joint.isEmpty()) {
            // 元の文や本文に同じ言葉があるときは、元の文の長さで決める。それも
            // わからなければ前のほうで分け、本文が欠けないようにする
            int at = tail != null && tail.startsWith(joint)
                    ? rest.length() - tail.length() : rest.indexOf(joint);
            if (at >= 0) return new Parts(to, rest.substring(at + joint.length()).trim(), true);
        }
        Matcher label = LABEL.matcher(tail != null ? tail : rest);
        if (label.find() && (tail == null || label.start() <= LONGEST)) {
            return new Parts(to, (tail != null ? tail : rest).substring(label.end()).trim(), false);
        }
        if (tail == null) return new Parts(to, null, false);
        int colon = colon(tail);
        return new Parts(to, tail.substring(colon + 1).trim(), false);
    }

    private static void keep(Map<String, String> map, String key, String value) {
        map.put(key, value);
        if (map.size() > REPLIES) map.remove(map.keySet().iterator().next());
    }

    /** rest が、前に届いた返信への返信（またはその逆）なら、つなぎがわかる。 */
    private void learnFromChain(String rest) {
        for (String other : rests.values()) {
            String found = between(other, rest);
            if (found.isEmpty()) found = between(rest, other);
            if (!found.isEmpty()) {
                joint = found;
                return;
            }
        }
    }

    /** upper = 元の文＋つなぎ＋X、lower = X＋つなぎ＋本文 のときの、つなぎ。違えば空。 */
    private static String between(String upper, String lower) {
        for (int x = Math.min(upper.length(), lower.length()) - 1; x >= 4; x--) {
            if (!upper.endsWith(lower.substring(0, x))) continue;
            String before = upper.substring(0, upper.length() - x);
            String after = lower.substring(x);
            for (int n = Math.min(LONGEST, Math.min(before.length(), after.length())); n >= 3; n--) {
                if (before.endsWith(after.substring(0, n))) return after.substring(0, n);
            }
        }
        return "";
    }

    /** 元の文の続き。元の文を前に見ていなければ null。 */
    private String tailOf(String rest) {
        String best = null;
        int longest = 0;
        for (String text : texts) {
            int end = 0;
            if (rest.startsWith(text)) {
                end = text.length();
            } else if (text.length() > 12) { // 長い元の文が「…」で切れている形
                int same = 0;
                int most = Math.min(text.length(), rest.length());
                while (same < most && rest.charAt(same) == text.charAt(same)) same++;
                if (same >= 12 && rest.startsWith("…", same)) end = same + 1;
                else if (same >= 12 && rest.startsWith("...", same)) end = same + 3;
            }
            if (end == 0 || end >= rest.length()) continue;
            // 「はい」を前に見ていても、元の文は「はいはい」かもしれない。つなぎが
            // 続くものを先に、次に長いものを選ぶ
            boolean joined = !joint.isEmpty() && rest.startsWith(joint, end);
            int score = end + (joined ? 1_000_000 : 0);
            if (score > longest && (joined || end >= 4)) {
                longest = score;
                best = rest.substring(end);
            }
        }
        return best;
    }

    /**
     * 続きどうしを比べて、同じ始まり方をつなぎとして覚える。本文の書き出しも
     * 同じことがあるので、「：」まで、または3つ以上のリプライで同じ所までにする。
     */
    private void learn() {
        List<String> all = new ArrayList<>(new LinkedHashSet<>(tails.values()));
        String best = "";
        int most = 0;
        for (int i = 0; i < all.size(); i++) {
            for (int j = 0; j < i; j++) {
                String same = sameStart(all.get(i), all.get(j));
                int colon = colon(same);
                if (colon >= 0) {
                    boolean spaced = colon + 1 < same.length() && same.charAt(colon + 1) == ' ';
                    same = same.substring(0, colon + (spaced ? 2 : 1));
                }
                if (same.length() < 3) continue;
                int count = count(all, same);
                if (colon < 0 && count < 3) continue;
                if (count > most || count == most && same.length() > best.length()) {
                    most = count;
                    best = same;
                }
            }
        }
        // 覚えたものより合うリプライが多いときだけ変える（LINEの言葉が変わったときや、
        // 書き出しまで同じだった本文を、つなぎに含めてしまったとき）
        if (!best.isEmpty() && (joint.isEmpty() || count(all, best) > count(all, joint))) {
            joint = best;
        }
    }

    private static int count(List<String> all, String start) {
        int n = 0;
        for (String s : all) if (s.startsWith(start)) n++;
        return n;
    }

    private static String sameStart(String a, String b) {
        int most = Math.min(LONGEST, Math.min(a.length(), b.length()));
        int i = 0;
        while (i < most && a.charAt(i) == b.charAt(i)) i++;
        return a.substring(0, i);
    }

    /** つなぎの長さの範囲にある、最初の「：」の位置。無ければ -1。 */
    private static int colon(String s) {
        for (int i = 0; i < Math.min(LONGEST, s.length()); i++) {
            if (s.charAt(i) == '：' || s.charAt(i) == ':') return i;
        }
        return -1;
    }
}
