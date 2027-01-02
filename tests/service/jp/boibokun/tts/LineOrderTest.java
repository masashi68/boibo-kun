package jp.boibokun.tts;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 発言が会話のどこにあるかを、画面が動いても取り違えないか（LineOrder）。 */
public class LineOrderTest {
    static void check(boolean ok, String name) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) System.exit(1);
    }

    static final int H = 100; // 1つの発言の高さ

    static List<LineOrder.Item> place(LineOrder o, int top, int divider, boolean up,
            boolean inside, String... texts) {
        int[] tops = new int[texts.length];
        int[] bottoms = new int[texts.length];
        for (int i = 0; i < texts.length; i++) {
            tops[i] = top + i * H;
            bottoms[i] = tops[i] + H - 20;
        }
        return o.place(Arrays.asList(texts), tops, bottoms, divider, up, inside);
    }

    static boolean rising(List<LineOrder.Item> items) {
        for (int i = 1; i < items.size(); i++) {
            if (items.get(i).key <= items.get(i - 1).key) return false;
        }
        return true;
    }

    /** from から to の前までの発言。6字以上で、どれも違う。 */
    static String[] talk(int from, int to) {
        List<String> out = new ArrayList<>();
        for (int i = from; i < to; i++) out.add("ながめの発言" + i);
        return out.toArray(new String[0]);
    }

    static void scrolling() {
        LineOrder o = new LineOrder();
        List<LineOrder.Item> a = place(o, 300, -1, false, false, talk(0, 6));
        List<LineOrder.Item> b = place(o, 300, -1, false, false, talk(3, 9));
        check(a.get(3) == b.get(0) && a.get(5) == b.get(2), "order: 送っても同じ発言は同じもの");
        check(rising(b) && b.get(3).key > a.get(5).key, "order: 下に出た発言は後ろ");
        check(o.isNewest(b.get(3)) && !o.isNewest(b.get(0)), "order: 初めて見た下の発言が新しい");
        List<LineOrder.Item> c = place(o, 300, -1, true, false,
                "ながめの発言-2", "ながめの発言-1", "ながめの発言0", "ながめの発言1");
        check(rising(c) && c.get(2) == a.get(0) && c.get(1).key < a.get(0).key
                && !o.isNewest(c.get(1)), "order: 上に出た発言は前で、新しくはない");
    }

    static void divider() {
        LineOrder o = new LineOrder();
        List<LineOrder.Item> a = place(o, 300, 480, false, false, talk(0, 6));
        check(!o.isUnread(a.get(1)) && o.isUnread(a.get(2)), "order: 区切りの上と下");
        a = place(o, 300, -1, false, false, talk(0, 6));
        check(!o.isUnread(a.get(1)) && o.isUnread(a.get(2)), "order: 区切りが一瞬取れなくても同じ");
        List<LineOrder.Item> b = place(o, 300, -1, false, false, talk(4, 10));
        check(o.isUnread(b.get(0)) && o.isUnread(b.get(5)), "order: 区切りが画面の外へ出ても未読");
        b = place(o, 300, -1, true, false, "ながめの発言-1", "ながめの発言0", "ながめの発言1");
        check(!o.isUnread(b.get(0)) && !o.isUnread(b.get(2)), "order: 戻って見た上の発言は未読でない");
        o.forgetDivider();
        check(!o.isUnread(b.get(2)) && !o.hasDivider(), "order: 区切りを忘れる");
    }

    static void sameWords() {
        LineOrder o = new LineOrder();
        List<LineOrder.Item> a = place(o, 300, -1, false, false,
                "はい", "はい", "それな", "はい", "おはよう");
        check(a.get(0) != a.get(1) && a.get(1) != a.get(3), "order: 同じ短い文は別のもの");
        List<LineOrder.Item> b = place(o, 300, -1, false, false,
                "はい", "それな", "はい", "おはよう", "はい");
        check(b.get(0) == a.get(1) && b.get(2) == a.get(3) && b.get(3) == a.get(4),
                "order: 1つ分送っても取り違えない");
        check(o.isNewest(b.get(4)), "order: 4つ目の「はい」は新しい");
        // 離れた所に同じ短い文が1つあるだけでは、つながったとみなさない
        LineOrder p = new LineOrder();
        place(p, 300, -1, false, false, "ながめの発言1", "はい", "ながめの発言2", "ながめの発言3");
        List<LineOrder.Item> c = place(p, 300, -1, true, false,
                "昔の長い発言1", "昔の長い発言2", "はい", "昔の長い発言3");
        check(rising(c) && !p.isFresh(place(p, 300, -1, false, false, "昔の長い発言1",
                "昔の長い発言2", "はい", "昔の長い発言3").get(2)), "order: 飛んだ先でも並びを保つ");
        check(c.get(2).key < -100_000, "order: 飛んだ先の短い文を、前の発言と取り違えない");
    }

    static void jumps() {
        LineOrder o = new LineOrder();
        List<LineOrder.Item> bottom = place(o, 300, -1, false, false, talk(40, 46));
        check(o.isApart(Arrays.asList(talk(10, 16)), new int[6], new int[6])
                && !o.isApart(Arrays.asList(talk(44, 50)), new int[6], new int[6]),
                "order: 離れた所へ飛んだか");
        List<LineOrder.Item> old = place(o, 300, -1, true, false, talk(10, 16));
        check(old.get(5).key < bottom.get(0).key, "order: 上へ飛ぶと前");
        List<LineOrder.Item> mid = place(o, 300, -1, false, true, talk(20, 26));
        check(mid.get(0).key > old.get(5).key && mid.get(5).key < bottom.get(0).key
                && !o.isNewest(mid.get(5)), "order: 途中へ下りただけなら、一番下より前");
        List<LineOrder.Item> last = place(o, 300, -1, false, false, talk(60, 66));
        check(last.get(0).key > bottom.get(5).key, "order: 一番下へ飛ぶと後ろ");
        // 離れていた2つの範囲がつながっても、同じ発言は1つ
        place(o, 300, -1, true, false, talk(56, 62));
        place(o, 300, -1, true, false, talk(50, 58));
        List<LineOrder.Item> join = place(o, 300, -1, true, false, talk(44, 52));
        check(rising(join) && join.get(0) == bottom.get(4), "order: 離れた範囲がつながる");
        o.clear();
        check(!o.hasDivider() && !o.isApart(Arrays.asList(talk(0, 3)), new int[3], new int[3]),
                "order: 別のトークで最初から");
    }

    static void hidden() {
        // 一番上の発言は、見出しの下に隠れた分だけ上端が下がって届く
        LineOrder o = new LineOrder();
        List<LineOrder.Item> a = o.place(Arrays.asList("ながめの発言1", "ながめの発言2", "ながめの発言3"),
                new int[]{300, 600, 900}, new int[]{580, 880, 1180}, -1, false, false);
        List<LineOrder.Item> b = o.place(Arrays.asList("ながめの発言1", "ながめの発言2", "新しいの"),
                new int[]{300, 350, 950}, new int[]{330, 630, 1000}, -1, false, false);
        check(b.get(0) == a.get(0) && b.get(1) == a.get(1) && rising(b), "order: 上が隠れた発言");
        check(LineOrder.holeBelow(100, 1000, new int[][]{{700, 900}, {100, 300}}, 200) == 300
                && LineOrder.holeBelow(100, 1000, new int[][]{{100, 300}, {350, 950}}, 200) == -1,
                "order: 区切りの下の空き");
    }

    static void pushed() {
        // 「外部リンク」と短い発言の間に、後からカードが出る
        for (int card = 0; card < 2; card++) {
            LineOrder o = new LineOrder();
            List<LineOrder.Item> a = o.place(Arrays.asList("外部リンク", "うん"),
                    new int[]{1800, 1920}, new int[]{1900, 2020}, -1, false, false);
            o.setCards(new boolean[]{false, card == 1, card == 1, false});
            List<LineOrder.Item> b = o.place(Arrays.asList("外部リンク", "題名です", "説明です", "うん"),
                    new int[]{1060, 1620, 1740, 1920}, new int[]{1160, 1730, 1830, 2020}, -1, false, false);
            check((b.get(3) == a.get(1)) == (card == 1) && rising(b),
                    "order: 間に出たものが" + (card == 1 ? "カードなら同じ発言" : "発言なら別の発言"));
        }
        // 続いていなかったものは、間がカードでも同じ発言とみなさない
        LineOrder o = new LineOrder();
        List<LineOrder.Item> a = place(o, 300, -1, false, false, "外部リンク", "うん", "ながめの発言1", "ながめの発言2");
        place(o, 300, -1, false, false, talk(1, 9));
        place(o, 300, -1, false, false, talk(8, 16));
        o.setCards(new boolean[]{false, false, true, false});
        List<LineOrder.Item> b = o.place(Arrays.asList("ながめの発言15", "外部リンク", "題名です", "うん"),
                new int[]{300, 400, 900, 1100}, new int[]{380, 480, 1090, 1180}, -1, false, false);
        check(b.get(1) != a.get(0) && b.get(3) != a.get(1) && o.isNewest(b.get(3)),
                "order: 前に見た「外部リンク」とは別のもの");
    }

    public static void main(String[] args) {
        scrolling();
        divider();
        sameWords();
        jumps();
        hidden();
        pushed();
        System.out.println("ALL PASS (LineOrder)");
    }
}
