package jp.boibokun.tts;

import android.graphics.Rect;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * LINEで、URLのある発言の下に出るリンクのカード（画像・題名・説明文）を見つける。
 *
 * 実機（2027-01-02）では、題名と説明文が別々の文字として届き、画面で「…」と
 * 省かれた続きまで入っていた。発言は吹き出し全体が1つの部品で、左端は画面幅の
 * 0.11。題名と説明文は吹き出しの内側の0.14から始まり、上下のすき間がほとんど無い。
 *
 * 機種や版で違うかもしれないので、左端だけでは決めない。次のどれかで決める。
 * ・すき間なく縦に並ぶ2つの文（別々の発言なら、吹き出しの分だけ離れる）
 * ・URLのある発言のすぐ下にあり、吹き出しの内側から始まる文
 * ・前にカードとして見た文
 * すぐ上に名前や、URLの無い発言が見えていれば、カードではない。
 */
final class LineCard {
    /** カードの1つ分。診断に残す材料も持つ。 */
    static final class Found {
        final List<LineReply.Piece> texts;
        final String why;
        boolean fresh; // 初めて見たカードか

        private Found(List<LineReply.Piece> texts, String why) {
            this.texts = texts;
            this.why = why;
        }
    }

    private static final String URL = "(?:https?://|www\\.)[\\x21-\\x7e]+";
    private static final String LINK_NAME = "外部リンク"; // LINEがURLに付ける説明
    // 説明文にURLの文字が無く、代わりに LINK_NAME だけがあるときに、その場所に置くURL
    private static final String NAMELESS = "https://link.invalid";
    // URLの文字も一緒に届いている「外部リンク」
    private static final Pattern WITH_URL = Pattern.compile(
            "(?i)" + LINK_NAME + "[\\s:：]*" + URL + "|" + URL + "\\s*" + LINK_NAME);
    private static final Pattern ALONE = Pattern.compile("(?<!\\S)" + LINK_NAME + "(?!\\S)");
    private static final Pattern NAMED_URL = Pattern.compile(
            "(?i)" + LINK_NAME + "[\\s:：]*(?=" + URL + ")|(?<=[\\x21-\\x7e])\\s*" + LINK_NAME + "(?=\\s|$)");
    private static final Pattern ANY_URL = Pattern.compile("(?i)" + URL
            + "|\\b[a-z0-9-]+\\.(?:com|jp|net|org|io|gg|dev|app|tv|be|me|co)\\b");
    private static final int KEEP = 200;

    private final LinkedHashSet<String> known = new LinkedHashSet<>(); // カードとして見た文
    // 「見て外部リンク」のように言葉とつながっていて、下にカードがあった発言
    private final LinkedHashSet<String> joined = new LinkedHashSet<>();
    private int bubbleLeft = -1;  // 相手の発言の部品の左端（まだわからなければ負）
    private boolean whole;        // 発言が、中の文字をまとめた説明文で届くか

    final List<Found> cards = new ArrayList<>();
    final Set<LineReply.Piece> pieces = new LinkedHashSet<>();  // カードの文と画像
    final Set<LineReply.Piece> waiting = new LinkedHashSet<>(); // 下がまだ見えない画像
    final Set<LineReply.Piece> below = new LinkedHashSet<>();   // URLのすぐ下の、カードではない文
    final Set<LineReply.Piece> repeated = new LinkedHashSet<>(); // 吹き出しの中に、もう一度届いた本文

    private int w;
    private int h;
    private List<LineReply.Piece> all;
    private Set<String> names;

    /** LINEがURLに付けた「外部リンク」を外す。人が書いた言葉は、URLの隣でなければ残る。 */
    static String dropLinkName(String text) {
        return text.contains(LINK_NAME) && hasUrl(text)
                ? NAMED_URL.matcher(text).replaceAll(" ") : text;
    }

    /**
     * 説明文の「外部リンク」がURLの代わりに置かれたものなら、URLに戻す。実機の診断
     * には、URLを除いた後の「外部リンク」しか残っていないので、説明文が
     * 「外部リンク https://…」なのか「外部リンク」だけなのかは、まだわからない。
     * 前か後ろに言葉がつながっているもの（「外部リンクは開かないでね」）は、人が
     * 書いた言葉として残す。
     */
    static String restoreUrl(String description) {
        return description.contains(LINK_NAME) && !WITH_URL.matcher(description).find()
                ? ALONE.matcher(description).replaceAll(NAMELESS) : description;
    }

    /** restoreUrl で戻す前の、届いたままの文。 */
    static String asArrived(String text) {
        return text.replace(NAMELESS, LINK_NAME);
    }

    /** URLか、その代わりの「外部リンク」がある文か。 */
    static boolean mayHaveUrl(String text) {
        return text.contains(LINK_NAME) || hasUrl(text);
    }

    /** 説明文にURLの文字が無かったか。 */
    static boolean isNameless(String text) {
        return text.contains(NAMELESS);
    }

    /**
     * 言葉とつながった「外部リンク」が、下にカードがあるのでURLだとわかった発言なら、
     * URLに戻した文。違えば null。
     */
    String joinedUrl(String text) {
        if (!joined.contains(text)) return null;
        String end = text.replaceAll(LINK_NAME + "(?!\\S)", NAMELESS);
        return end.equals(text) ? text.replaceFirst(LINK_NAME, NAMELESS) : end;
    }

    private static String withoutUrl(String text) {
        return dropLinkName(text).replaceAll("(?i)" + URL, " ").replaceAll("\\s+", " ").trim();
    }

    static boolean hasUrl(String text) {
        return ANY_URL.matcher(text).find();
    }

    /**
     * 画面のカードを全部見つける。bottom は一覧の下端（入力欄の上）、bodies は
     * リプライの本文、names はこれまでに見えた人の名前。
     */
    void find(List<LineReply.Piece> shown, int width, int height, int bottom,
              Set<LineReply.Piece> bodies, Set<String> senders) {
        clear();
        if (width <= 0 || height <= 0) return;
        w = width;
        h = height;
        names = senders;
        all = new ArrayList<>();
        Rect bar = null; // 一覧の下に重なる、新着の帯
        for (LineReply.Piece p : shown) {
            if (!p.text.isEmpty() && !p.icon && p.at.left < w * 0.09f
                    && p.at.bottom >= bottom - h * 0.08f) bar = p.at;
        }
        for (LineReply.Piece p : shown) {
            // 見出し（戻る、トーク名）と、吹き出しより左は、発言の場所ではない
            if (p.at.top <= h * 0.09f && p.at.bottom <= h * 0.14f || p.at.left < w * 0.09f) continue;
            if (bar != null && Math.abs(p.at.top - bar.top) <= h * 0.006f
                    && Math.abs(p.at.bottom - bar.bottom) <= h * 0.006f) continue;
            if (p.picture || isWords(p) && !isMark(p)) all.add(p);
        }
        for (LineReply.Piece p : all) {
            if (p.plain && isInBubble(p)) repeated.add(p);
        }
        all.removeAll(repeated);
        all.sort(Comparator.comparingInt((LineReply.Piece p) -> p.at.top)
                .thenComparingInt(p -> p.at.left));
        learnBubble();
        findWhole();
        Set<LineReply.Piece> done = new LinkedHashSet<>(bodies);
        for (LineReply.Piece p : new ArrayList<>(all)) {
            if (p.picture || done.contains(p) || pieces.contains(p) || !isInner(p)) continue;
            List<LineReply.Piece> group = stack(p, done);
            done.addAll(group);
            LineReply.Piece above = above(group.get(0));
            String why = why(group, above);
            if (why == null) {
                if (above != null && isLink(above)) below.addAll(group);
                continue;
            }
            add(group, why);
        }
        for (LineReply.Piece p : all) {
            if (!p.picture && !pieces.contains(p) && !isInner(p)) {
                LineReply.Piece above = above(p);
                if (above != null && isLink(above)) below.add(p);
            }
            if (p.picture && !pieces.contains(p) && p.at.bottom >= bottom - h * 0.013f) {
                // カードの上の画像だけが見えているのか、写真を送ったのか、下が
                // 見えるまでわからない
                LineReply.Piece above = above(p);
                if (above != null && isLink(above) && hasUrl(above.text)
                        && p.at.top - above.at.bottom <= h * 0.02f) waiting.add(p);
            }
        }
    }

    /** 今の画面の分を空にする（前にカードとして見た文は覚えておく）。 */
    void clear() {
        cards.clear();
        pieces.clear();
        waiting.clear();
        below.clear();
        repeated.clear();
    }

    private void add(List<LineReply.Piece> group, String why) {
        Found card = new Found(group, why);
        for (LineReply.Piece p : group) {
            card.fresh |= !known.remove(p.text);
            known.add(p.text);
            pieces.add(p);
        }
        while (known.size() > KEEP) known.remove(known.iterator().next());
        LineReply.Piece link = above(group.get(0));
        if (link != null && isJoined(link)) {
            joined.remove(link.text);
            joined.add(link.text);
            if (joined.size() > KEEP) joined.remove(joined.iterator().next());
        }
        cards.add(card);
        Rect first = group.get(0).at;
        Rect last = group.get(group.size() - 1).at;
        for (LineReply.Piece p : all) {
            if (pieces.contains(p)) continue;
            if (p.picture) {
                // 題名のすぐ上に付く大きい画像か、文の横に並ぶ小さい画像
                boolean over = Math.abs(first.top - p.at.bottom) <= h * 0.03f
                        && p.at.left <= first.left && p.at.right >= last.right - w * 0.05f;
                boolean beside = p.at.top >= first.top - h * 0.03f
                        && p.at.bottom <= last.bottom + h * 0.03f
                        && (p.at.right <= first.left + w * 0.01f
                                && first.left - p.at.right <= w * 0.06f
                                || p.at.left >= first.left && p.at.right <= w * 0.75f);
                if (over || beside) pieces.add(p);
            } else if (holds(p, first) && holds(p, last) && p.text.contains(group.get(0).text)
                    && !holdsMessage(p)) {
                pieces.add(p); // 中の文をまとめた説明文のある、カード全体の部品
            }
        }
    }

    /** 同じ本文の説明文が、ふちの分だけ大きく周りを囲んでいるか。 */
    private boolean isInBubble(LineReply.Piece p) {
        for (LineReply.Piece q : all) {
            if (q != p && !q.plain && !q.picture && holds(q, p.at) && q.at.left < p.at.left
                    && (q.reply || q.at.height() - p.at.height() <= h * 0.03f)
                    && withoutUrl(q.text).equals(withoutUrl(p.text))) return true;
        }
        return false;
    }

    private static boolean holds(LineReply.Piece p, Rect r) {
        return p.at.top <= r.top && p.at.bottom >= r.bottom && p.at.left <= r.left && p.at.right >= r.right;
    }

    /** URLのある発言まで含む、1行全体の部品か。 */
    private boolean holdsMessage(LineReply.Piece p) {
        for (LineReply.Piece q : all) {
            if (q != p && !q.picture && isLink(q) && holds(p, q.at)) return true;
        }
        return false;
    }

    /** group がカードなら、そう決めた理由。違えば null。 */
    private String why(List<LineReply.Piece> group, LineReply.Piece above) {
        LineReply.Piece first = group.get(0);
        boolean link = above != null && isLink(above);
        boolean card = above != null && pieces.contains(above);
        if (above != null && !link && !card) return null;
        if (link && isOwn(above) != isOwnInner(first)) return null;
        if (group.size() >= 2) return "縦に続く文";
        // 文が1つだけ。題名だけのカードか、半分だけ見えているカード
        if (!isSingle(first)) return null;
        if (link && isInside(first, above)) return "URLの下の内側の文";
        if (known.contains(first.text)) return "前に見たカード";
        if (isOwnInner(first)) return null;
        if (card) return isInsideKnown(first) ? "カードに続く文" : null;
        if (link) return isUnderPicture(first, above) ? "画像の下の文" : null;
        // 上が画面の外で見えない。発言が1つの部品で届く機種なら、吹き出しの内側の
        // 文は発言ではない。そうでなければ、リプライの本文かもしれないので読む
        return whole && isInsideKnown(first) ? "画面の端の内側の文" : null;
    }

    /** 題名と説明文を、カード全体の1つの説明文にまとめて届ける形。 */
    private void findWhole() {
        // 発言も説明文で届く機種では、発言と見分けられない
        if (bubbleLeft < 0 || whole) return;
        for (LineReply.Piece p : all) {
            if (p.plain || p.picture || pieces.contains(p) || p.text.length() < 8
                    || p.at.width() < w * 0.5f || p.at.width() > w * 0.66f) continue;
            LineReply.Piece above = above(p);
            if (above == null || isLink(above) && above.plain || pieces.contains(above)) {
                List<LineReply.Piece> one = new ArrayList<>();
                one.add(p);
                add(one, "1つにまとまったカード");
            }
        }
    }

    // ---- 位置 ----

    private boolean isWords(LineReply.Piece p) {
        String t = p.text.trim();
        if (t.isEmpty() || p.icon) return false;
        if (t.matches("(既読\\s*\\d*\\s*)?((午前|午後)?\\s*\\d{1,2}:\\d{2})?")) return false;
        for (int i = 0; i < t.length(); i++) {
            if (Character.isLetter(t.charAt(i))) return true;
        }
        // 「100」のような発言。リアクションの数は、吹き出しより低い所から始まらない
        return (isBubble(p) || isOwn(p)) && p.at.height() >= h * 0.02f;
    }

    /** 吹き出しの横に付く、共有ボタンや時刻の説明文か。 */
    private boolean isMark(LineReply.Piece p) {
        return !p.plain && p.at.width() <= w * 0.1f && !isBubble(p) && !isOwn(p);
    }

    private boolean isOwn(LineReply.Piece p) {
        return p.at.left >= w * 0.18f && p.at.right >= w * 0.90f;
    }

    /** 相手の発言の部品が来る左端か。 */
    private boolean isBubble(LineReply.Piece p) {
        return p.at.left >= w * 0.09f && p.at.left <= w * 0.165f;
    }

    private boolean isName(LineReply.Piece p) {
        return p.at.left >= w * 0.09f && p.at.left < w * 0.128f && p.at.height() <= h * 0.025f
                || names.contains(p.text.trim());
    }

    private boolean isLink(LineReply.Piece p) {
        return !pieces.contains(p) && (isBubble(p) || isOwn(p)) && (hasUrl(p.text) || isJoined(p));
    }

    /** 「見て外部リンク」のように、言葉かURLか、下を見ないとわからない説明文か。 */
    private static boolean isJoined(LineReply.Piece p) {
        return !p.plain && !p.picture && p.text.contains(LINK_NAME) && !isNameless(p.text)
                && !WITH_URL.matcher(p.text).find();
    }

    /** カードの文が来る場所か（題名と説明文は長くても2行。文字を2倍にしても収まる高さ）。 */
    private boolean isInner(LineReply.Piece p) {
        return p.at.left >= w * 0.128f && p.at.left <= w * 0.46f && p.at.right <= w * 0.955f
                && p.at.height() <= h * 0.085f && !names.contains(p.text.trim());
    }

    private boolean isOwnInner(LineReply.Piece p) {
        return p.at.left >= w * 0.34f;
    }

    private boolean isSingle(LineReply.Piece p) {
        return p.at.left <= w * 0.165f || isOwnInner(p) && p.at.right >= w * 0.85f;
    }

    /** すき間なく下へ続く文をまとめる。 */
    private List<LineReply.Piece> stack(LineReply.Piece first, Set<LineReply.Piece> done) {
        List<LineReply.Piece> group = new ArrayList<>();
        group.add(first);
        LineReply.Piece last = first;
        for (LineReply.Piece p : all) {
            int gap = p.at.top - last.at.bottom;
            if (p == last || p.picture || done.contains(p) || !isInner(p)
                    || Math.abs(p.at.left - first.at.left) > w * 0.012f
                    || gap < -h * 0.006f || gap > h * 0.006f) continue;
            group.add(p);
            last = p;
        }
        return group;
    }

    /**
     * すぐ上にある文。無ければ（画面の外なら）null。一覧の上に重なる
     * アナウンスの帯は、吹き出しではなく1行の高さなので数えない。
     */
    private LineReply.Piece above(LineReply.Piece p) {
        LineReply.Piece best = null;
        for (LineReply.Piece q : all) {
            if (q == p || q.picture || q.at.bottom > p.at.top + h * 0.006f) continue;
            if (q.at.bottom <= h * 0.185f && q.at.height() <= h * 0.03f
                    && !pieces.contains(q) && !names.contains(q.text.trim())) continue;
            if (best == null || q.at.bottom > best.at.bottom) best = q;
        }
        return best;
    }

    /** URLのある吹き出しより内側から始まるか（自分の側は、内側で終わるか）。 */
    private boolean isInside(LineReply.Piece p, LineReply.Piece link) {
        return isOwn(link) ? p.at.right <= link.at.right - w * 0.02f
                : p.at.left >= link.at.left + w * 0.02f;
    }

    private boolean isInsideKnown(LineReply.Piece p) {
        return bubbleLeft >= 0 && p.at.left >= bubbleLeft + w * 0.02f;
    }

    /** 発言も同じ左端から始まる形で、URLと文の間に、カードの画像の分の場所があるか。 */
    private boolean isUnderPicture(LineReply.Piece p, LineReply.Piece link) {
        for (LineReply.Piece q : all) {
            if (!q.picture || q.at.top < link.at.top || q.at.bottom > p.at.top + h * 0.006f) continue;
            // 写真の次の発言なら、吹き出しの分だけもっと離れる
            return p.at.top - q.at.bottom <= h * 0.0145f;
        }
        return p.at.top - link.at.bottom >= h * 0.06f;
    }

    /**
     * 名前のすぐ下の文と、左端が吹き出しの位置にあるURLは必ず発言なので、その
     * 届き方を覚える。
     */
    private void learnBubble() {
        LineReply.Piece outside = null;
        LineReply.Piece inside = null;
        for (LineReply.Piece p : all) {
            if (p.picture || !isBubble(p) || isName(p)) continue;
            boolean out = p.at.left < w * 0.128f;
            LineReply.Piece above = above(p);
            boolean named = above != null && isName(above) && p.at.top - above.at.bottom <= h * 0.02f;
            // カードの説明文にもURLがあるので、カードの幅の説明文は手がかりにしない
            boolean url = hasUrl(p.text) && (p.plain || p.at.width() > w * 0.66f);
            if (out && (named || url)) outside = p;
            else if (named) inside = p;
        }
        LineReply.Piece p = outside != null ? outside : inside;
        if (p == null) return;
        bubbleLeft = p.at.left;
        whole = !p.plain;
    }
}
