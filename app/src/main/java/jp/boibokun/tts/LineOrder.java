package jp.boibokun.tts;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * LINEの発言が、会話の中のどこにあるかを覚える。
 *
 * 画面の上端からの位置は、下へ送ったり新着が来たりすると変わる。読む順番を
 * 画面の位置で決めると、読んでいる間に画面が動いただけで順番が入れ替わる。
 * そこで、前の画面にもあった発言を手がかりに、動いても変わらない位置を付ける。
 *
 * 「ここから未読メッセージ」の区切りの位置も同じように覚え、区切りが画面の
 * 外へ出た後や、一瞬だけ取れなかったときも、区切りより下かどうかを答える。
 */
final class LineOrder {
    /** つながりがわからない画面どうしの間に空ける幅。画面の高さより十分大きい。 */
    private static final int GAP = 1_000_000;
    private static final int APART = 50_000; // これ以上空いていれば、つながりがわからない
    private static final int KEEP = 400; // 覚えておく発言の数
    private static final int NEAR = 24;  // 1つの発言につき、調べる同じ文の数

    static final class Item {
        final String text;
        int key;          // 会話の中の位置。大きいほど下（新しい）
        boolean done;     // 読んだ、または読まないと決めた
        String ownHash;   // この発言だけの既読の番号（同じ短文が前にもあったとき）
        private int height;    // 文字の高さ（隠れずに見えたときのもの）
        private boolean cut;   // 画面の一番上で初めて見た（上が隠れていたかもしれない）
        private long scan; // 最後に見えた走査
        private long born; // 初めて見えた走査

        private Item(String text) {
            this.text = text;
        }
    }

    private final List<Item> known = new ArrayList<>(); // key の小さい順
    private long scan = 0;
    private boolean divided = false;
    private int dividerKey;
    private Item[] shown = new Item[0]; // 今の画面
    private int[] shownTops = new int[0];
    private int shownBase;
    private boolean linked; // 今の画面に、前に見た発言があったか
    private boolean[] cards = new boolean[0]; // 今の画面の、リンクのカードの文か
    private int lastKey = Integer.MAX_VALUE; // 今の画面より前に見た中で、一番下の位置

    /** 別のトークを開いた。 */
    void clear() {
        known.clear();
        divided = false;
    }

    /** しばらく見ていなかったので、区切りが今もそこにあるとは限らない。 */
    void forgetDivider() {
        divided = false;
    }

    boolean hasDivider() {
        return divided;
    }

    /**
     * 次に調べる画面のうち、どれがリンクのカードの文か。カードは発言より後から出て、
     * その分だけ下の発言を押し下げる。
     */
    void setCards(boolean[] cards) {
        this.cards = cards;
    }

    /** 今の画面に、前に見た発言が1つも無いか（離れた所へ飛んだか）。 */
    boolean isApart(List<String> texts, int[] tops, int[] bottoms) {
        if (known.isEmpty() || texts.isEmpty()) return false;
        scan++;
        boolean apart = true;
        for (Item item : match(texts, tops, bottoms)) apart &= item == null;
        scan--;
        return apart;
    }

    /** 今の画面で初めて見た発言か。 */
    boolean isFresh(Item item) {
        return item.born == scan;
    }

    /**
     * 今の画面で初めて見た、これまでに見たどの発言よりも下の発言か。前の画面と
     * つながらない所へ飛んだときは、確かめられないので false。
     */
    boolean isNewest(Item item) {
        return linked && isFresh(item) && item.key > lastKey;
    }

    /** 区切りより下（未読の側）か。区切りを見ていなければ false。 */
    boolean isUnread(Item item) {
        return divided && item != null && item.key > dividerKey;
    }

    /**
     * 今の画面の発言に位置を付ける。texts は上から順で、tops と bottoms は
     * 上端と下端。dividerTop は区切りの上端（見えなければ負）。前の画面と
     * 共通の発言が無いときは、upward なら前に見たどれよりも上、そうでなければ
     * 下とみなす。inside なら、下へ動いたがまだ一番下ではないので、前の画面の
     * すぐ下とみなす。
     */
    List<Item> place(List<String> texts, int[] screenTops, int[] bottoms,
                     int dividerTop, boolean upward, boolean inside) {
        scan++;
        int n = texts.size();
        int[] tops = screenTops.clone();
        Item[] at = match(texts, tops, bottoms);
        if (n > 0 && at[0] != null) tops[0] = trueTop(at[0], tops[0], bottoms[0]);
        linked = known.isEmpty();
        for (Item item : at) linked |= item != null;
        int base = 0;
        lastKey = known.isEmpty() ? Integer.MAX_VALUE : known.get(known.size() - 1).key;
        if (!linked) {
            int room = upward || !inside ? 0 : roomBelowShown();
            base = upward ? known.get(0).key - GAP
                    : room >= 4 * APART ? shown[shown.length - 1].key + room / 2
                    : known.get(known.size() - 1).key + GAP;
        }
        List<Item> placed = new ArrayList<>();
        int[] keys = new int[n];
        for (int i = 0; i < n; i++) keys[i] = keyAt(at, tops, tops[i], i, base);
        if (dividerTop >= 0) {
            dividerKey = keyAt(at, tops, dividerTop, -1, base);
            divided = true;
        }
        for (int i = 0; i < n; i++) {
            Item item = at[i];
            if (item == null) {
                item = new Item(texts.get(i));
                item.key = keys[i];
                item.cut = i == 0;
                item.born = scan;
                insert(item);
            } else if (i > 0) {
                item.cut = false;
            }
            item.height = Math.max(item.height, bottoms[i] - screenTops[i]);
            item.scan = scan;
            placed.add(item);
        }
        dropDoubles(at);
        while (known.size() > KEEP) known.remove(upward ? known.size() - 1 : 0);
        shown = placed.toArray(new Item[0]);
        shownTops = tops;
        shownBase = base;
        return placed;
    }

    /**
     * 離れていた2つの範囲がつながったら、下の範囲の上の端に残る発言は、
     * 上の範囲から続けて見てきたものと同じなので、片方だけにする。
     */
    private void dropDoubles(Item[] at) {
        Item upper = null;
        for (Item lower : at) {
            if (lower == null) continue;
            if (upper != null && (long) lower.key - upper.key >= APART) {
                Item a = upper;
                known.removeIf(k -> k.scan != scan && k.key > a.key && k.key < lower.key);
            }
            upper = lower;
        }
    }

    /** 前の画面の一番下の発言から、その下で見覚えのある発言までの間。 */
    private int roomBelowShown() {
        if (shown.length == 0) return 0;
        int from = shown[shown.length - 1].key;
        for (Item item : known) {
            if (item.key > from) return item.key - from;
        }
        return 0;
    }

    /** 今の画面の、上から y の所の位置。 */
    int keyOfScreen(int y) {
        return keyAt(shown, shownTops, y, -1, shownBase);
    }

    /** 一番上の発言は、見出しの下に隠れた分だけ上端が下がって届く。 */
    private static int trueTop(Item item, int top, int bottom) {
        return Math.min(top, bottom - item.height);
    }

    /** 画面上の y の位置。見覚えのある発言にはさまれていれば、その間に入れる。 */
    private static int keyAt(Item[] at, int[] tops, int y, int self, int base) {
        if (self >= 0 && at[self] != null) return at[self].key;
        int above = -1;
        int below = -1;
        for (int i = 0; i < at.length; i++) {
            if (at[i] == null) continue;
            if (tops[i] <= y) above = i;
            else if (below < 0) below = i;
        }
        if (above < 0 && below < 0) return base + y;
        if (above < 0) return at[below].key - (tops[below] - y);
        int down = at[above].key + Math.max(1, y - tops[above]);
        if (below < 0) return down;
        long room = (long) at[below].key - at[above].key;
        if (room >= APART) return down; // 離れていた2つの範囲がつながった所
        return at[above].key + (int) Math.max(1,
                room * (y - tops[above]) / Math.max(1, tops[below] - tops[above]));
    }

    /**
     * 今の画面のどれが、前に見た発言か。「はい」のような短い文は何度も出るので、
     * 文が同じだけでは決めず、並びの順と間隔が合う組み合わせを選ぶ。
     */
    private Item[] match(List<String> texts, int[] tops, int[] bottoms) {
        int n = texts.size();
        Item[] at = new Item[n];
        List<int[]> pairs = new ArrayList<>();
        boolean[] only = new boolean[n]; // 画面にも、覚えた中にも1つだけの長めの文か
        int middle = shown.length == 0 ? 0 : shown[shown.length / 2].key;
        for (int i = 0; i < n; i++) {
            List<Integer> same = new ArrayList<>();
            for (int k = 0; k < known.size(); k++) {
                if (known.get(k).text.equals(texts.get(i))) same.add(k);
            }
            only[i] = same.size() == 1 && texts.get(i).length() >= 6
                    && count(texts, texts.get(i)) == 1;
            // スタンプのように同じ字が何十とあると重くなるので、前の画面に近いものだけ
            int from = 0;
            while (from + NEAR < same.size()
                    && known.get(same.get(from + NEAR / 2)).key < middle) from++;
            for (int k : same.subList(from, Math.min(from + NEAR, same.size()))) {
                pairs.add(new int[]{i, k});
            }
        }
        int[] score = new int[pairs.size()];
        int[] from = new int[pairs.size()];
        boolean[] sure = new boolean[pairs.size()];
        int best = -1;
        for (int p = 0; p < pairs.size(); p++) {
            int i = pairs.get(p)[0];
            Item item = known.get(pairs.get(p)[1]);
            sure[p] = only[i];
            int chained = 0;
            from[p] = -1;
            for (int q = 0; q < p; q++) {
                int j = pairs.get(q)[0];
                if (j >= i || pairs.get(q)[1] >= pairs.get(p)[1]) continue;
                Item upper = known.get(pairs.get(q)[1]);
                int top = j == 0 ? trueTop(upper, tops[0], bottoms[0]) : tops[j];
                long off = Math.abs((long) item.key - upper.key - (tops[i] - top));
                boolean cut = (upper.cut || item.cut) && off <= 300;
                // 間の画像が後から開くと間隔は変わる。離れていた範囲どうしは、
                // 1つしか無い長めの文でだけつなぐ。
                int sum = score[q] + (off <= 40 ? 8 : cut ? 7 : off >= APART ? -4
                        : off <= 700 && (sure[p] || sure[q])
                        || isPushed(upper, item, j, i, tops, bottoms) ? 2 : -6);
                if (sum > chained) {
                    chained = sum;
                    from[p] = q;
                }
            }
            score[p] = chained + (sure[p] ? 6 : item.scan == scan - 1 ? 5 : 2);
            if (best < 0 || score[p] > score[best]) best = p;
        }
        if (best < 0 || !isPlausible(best, pairs, from, sure, tops)) return at;
        for (int p = best; p >= 0; p = from[p]) {
            at[pairs.get(p)[0]] = known.get(pairs.get(p)[1]);
        }
        return at;
    }

    /**
     * 選んだ組み合わせを信じてよいか。短い文だけのときは、その通りに動いたなら
     * まだ画面にあるはずの発言が、実際に残っているかで確かめる。
     */
    private boolean isPlausible(int best, List<int[]> pairs, int[] from,
                                boolean[] sure, int[] tops) {
        int matched = 0;
        int moved = 0;
        for (int p = best; p >= 0; p = from[p]) {
            if (sure[p]) return true;
            matched++;
            moved = known.get(pairs.get(p)[1]).key - tops[pairs.get(p)[0]];
        }
        int missing = -matched;
        for (Item item : known) {
            long y = (long) item.key - moved;
            if (item.scan == scan - 1 && y >= tops[0] && y <= tops[tops.length - 1]) missing++;
        }
        // 画面いっぱいの発言のうち、短い文が1つ同じなだけでは、飛んだ先に
        // たまたまあった文と区別できない
        return missing < matched && (matched > 1 || (tops.length <= 2
                && known.get(pairs.get(best)[1]).scan == scan - 1));
    }

    /** さっきまで続いていた2つの発言の間に、カードが出て、下が押し下げられたか。 */
    private boolean isPushed(Item upper, Item item, int above, int at, int[] tops, int[] bottoms) {
        if (upper.scan != scan - 1 || item.scan != scan - 1 || at - above < 2) return false;
        for (int i = above + 1; i < at; i++) {
            if (i >= cards.length || !cards[i]) return false;
        }
        long grown = (long) tops[at] - tops[above] - (item.key - upper.key);
        return grown > 0 && grown <= tops[at] - bottoms[above];
    }

    private static int count(List<String> texts, String text) {
        int c = 0;
        for (String t : texts) if (t.equals(text)) c++;
        return c;
    }

    private void insert(Item item) {
        int i = known.size();
        while (i > 0 && known.get(i - 1).key > item.key) i--;
        known.add(i, item);
    }

    /** 画面の上から順に並べた tops の中で、縦に threshold 以上空いている最初の場所。 */
    static int holeBelow(int y, int end, int[][] ranges, int threshold) {
        Arrays.sort(ranges, (a, b) -> Integer.compare(a[0], b[0]));
        int at = y;
        for (int[] r : ranges) {
            if (r[1] <= at) continue;
            if (Math.min(r[0], end) - at >= threshold) return at;
            if (r[0] >= end) break;
            at = Math.max(at, r[1]);
        }
        return -1;
    }
}
