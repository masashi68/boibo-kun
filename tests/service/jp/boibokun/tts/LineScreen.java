package jp.boibokun.tts;

import android.accessibilityservice.AccessibilityService;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.media.AudioTrack;
import android.os.Handler;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * LINEのトーク画面の模擬。位置と届き方は、実機の診断とスクショ（2027-01-02）に
 * 合わせた。発言の吹き出しは1つの部品で、本文は説明文として届く。リンクの
 * カードは、題名と説明文が別々の文字として、全文で届く。
 *
 * 届き方は機種や版で違うかもしれないので、ほかの形にもできる。名前と文は作り物。
 */
final class LineScreen {
    static final String LINE = ServiceTest.LINE;
    static final int W = 1080;
    static final int TOP = 284;     // 一覧の上端
    static final int BOTTOM = 2198; // 一覧の下端（入力欄の上）
    static final int PAGE = BOTTOM - TOP;

    /**
     * 発言の届き方: 吹き出しの説明文（実機）、吹き出しの大きさの文字、文字だけの大きさ、
     * 吹き出しの説明文と中の文字の両方。
     */
    static final int BUBBLE = 0, BUBBLE_TEXT = 1, TEXT_ONLY = 2, WITH_TEXT = 3;
    /** カードの届き方: 題名と説明文が別々（実機）、全体で1つの説明文、その両方。 */
    static final int SPLIT = 0, MERGED = 1, BOTH = 2;
    /** カードの画像の届き方: 届かない（実機）、説明の無い画像、「画像」という説明。 */
    static final int NO_IMAGE = 0, BARE_IMAGE = 1, NAMED_IMAGE = 2;

    static int message;
    static int card;
    static int image;
    static boolean nested; // 一覧・行・カードの枠も部品として届くか
    /**
     * 説明文の中のURL。診断には、URLを除いた後の「外部リンク」だけが残っていたので、
     * 「外部リンク https://…」なのか、URLが「外部リンク」に置きかわっているのかは、
     * まだわからない。どちらでも同じに読むはず。
     */
    static boolean replaced;

    // ---- 診断では確かめられていない前提。1つずつ変えて試す（shape で元に戻る）
    static float font;        // 文字の大きさ
    static int gap;           // 題名と説明文のすき間
    static int inset;         // 発言の部品が、吹き出しよりどれだけ内側か
    static boolean cardSpoken; // 題名と説明文も、説明文として届くか
    static boolean timeSpoken; // 時刻が「午後7:06に送信」のような説明文で届くか
    static String listType;   // 一覧の部品の種類
    static String shareType;  // 共有ボタンの部品の種類
    static boolean unnamed;   // 名前と顔の画像が届かないか

    /** カード1枚。画像の高さが0なら画像なし、負なら文の左の小さい画像。 */
    static final class Card {
        final String title;
        final String text;
        final int picture;
        Card(String title, String text, int picture) {
            this.title = title;
            this.text = text;
            this.picture = picture;
        }
    }

    /** トークの1行。 */
    static final class Row {
        String name = "";  // 空なら自分
        String text = "";  // 画面に見える本文
        String spoken;     // 説明文（本文と違うとき）
        String to;         // リプライなら、引用された人と元の文
        String original;
        String notice;     // 中央のお知らせ
        String poll;       // 名前の下の、URLと関係のない箱（題名と説明）
        int photo;         // 写真の高さ
        final List<Card> cards = new ArrayList<>();
        boolean reacted;
        boolean cardsHidden;
        int y;
        int h;

        Row card(String title, String text, int picture) {
            cards.add(new Card(title, text, picture));
            return this;
        }

        Row reacted() {
            reacted = true;
            return this;
        }
    }

    static List<Row> rows = new ArrayList<>();
    static int scroll;
    static int divider = -1;
    static String title;
    static String notice; // 一覧の上に重なるアナウンスの帯

    static Row say(String name, String text) {
        Row r = new Row();
        r.name = name;
        r.text = text;
        rows.add(r);
        return r;
    }

    static Row link(String name, String text) {
        Row r = say(name, text);
        r.spoken = spoken(text);
        return r;
    }

    /** URLのある文の、説明文での形。 */
    static String spoken(String text) {
        return replaced ? text.replaceAll("https?://[\\x21-\\x7e]+", "外部リンク")
                : text.replaceAll("(?=https?://)", "外部リンク ");
    }

    /** リプライの吹き出しの説明文。 */
    static Row reply(String name, String to, String original, String joint, String text) {
        Row r = say(name, text);
        r.to = to;
        r.original = original;
        r.spoken = to + "のメッセージへのリプライ。" + to + "の元のメッセージ：" + spoken(original) + joint + spoken(text);
        return r;
    }

    static Row photo(String name, int height) {
        Row r = say(name, "");
        r.photo = height;
        return r;
    }

    static Row notice(String text) {
        Row r = new Row();
        r.notice = text;
        rows.add(r);
        return r;
    }

    static Row poll(String name, String title, String text) {
        Row r = say(name, "");
        r.poll = title;
        r.text = text;
        return r;
    }

    static void boot() throws Exception {
        ServiceTest.freshService();
        rows = new ArrayList<>();
        scroll = 0;
        divider = -1;
        title = "別の集まり";
        notice = null;
        // 別のトークを見てから、次のトークを開く
        say("きつね", "別のトークの発言です");
        post();
        ServiceTest.settle(6000);
        rows = new ArrayList<>();
        title = "集まり";
        AudioTrack.SPOKEN.clear();
    }

    static void shape(int messages, int cards, int images) {
        message = messages;
        card = cards;
        image = images;
        nested = (messages + cards + images) % 2 == 0;
        replaced = false;
        font = 1;
        gap = 3;
        inset = 0;
        cardSpoken = false;
        timeSpoken = false;
        listType = "RecyclerView";
        shareType = "ImageView";
        unnamed = false;
    }

    /** ここまでを読み終えた発言として、次から届く発言を未読とみなす。 */
    static void open() throws Exception {
        scroll = end();
        window(LINE);
        post();
        told(0);
        ServiceTest.settle(6000);
        AudioTrack.SPOKEN.clear();
    }

    /** 区切りの下から読み始める形で開く。 */
    static void openUnread(int first) throws Exception {
        divider = first;
        layout();
        scroll = Math.max(0, Math.min(end(), rows.get(first).y - 300));
        window(LINE);
        post();
        told(0);
    }

    /** 新しい発言が届いて、一番下まで動く。 */
    static void arrive() {
        int to = end();
        int by = to - scroll;
        scroll = to;
        post();
        if (by != 0) told(by);
    }

    static String said() {
        return String.join("|", ServiceTest.spoken());
    }

    // ---- 並べ方 ----

    static boolean named(int i) {
        Row r = rows.get(i);
        if (r.notice != null || r.name.isEmpty()) return false;
        if (i == 0 || i == divider) return true;
        Row up = rows.get(i - 1);
        return up.notice != null || !up.name.equals(r.name);
    }

    static int lines(String text, int chars) {
        int n = 0;
        for (String part : text.split("\n", -1)) n += Math.max(0, part.length() - 1) / chars + 1;
        return n;
    }

    static int bubble(Row r) {
        int quote = r.to != null ? 130 : 0;
        return 39 + Math.round(font * (quote + 56 * lines(r.text, 16)));
    }

    static int cardHeight(Card c) {
        int texts = titleHeight(c) + (c.text.isEmpty() ? 0 : gap + textHeight(c));
        if (c.picture < 0) return Math.max(-c.picture, texts) + 58;
        return c.picture + 29 + texts + 33;
    }

    static int titleLines(Card c) {
        return Math.min(2, lines(c.title, c.picture < 0 ? 10 : 17));
    }

    static int textLines(Card c) {
        return Math.min(2, lines(c.text, c.picture < 0 ? 11 : 18));
    }

    static int titleHeight(Card c) {
        return Math.round(font * 48 * titleLines(c));
    }

    static int textHeight(Card c) {
        return Math.round(font * 45 * textLines(c));
    }

    static void layout() {
        int y = 20;
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (i == divider) y += 90;
            r.y = y;
            int h = 0;
            if (r.notice != null) {
                h = 120;
            } else {
                if (named(i)) h += 62;
                if (r.poll != null) h += 190;
                else if (r.photo > 0) h += r.photo;
                else h += bubble(r);
                if (!r.cardsHidden) for (Card c : r.cards) h += 22 + cardHeight(c);
                if (r.reacted) h += 78;
            }
            r.h = h;
            y += h + 22;
        }
        total = y;
    }

    static int total;

    static int end() {
        layout();
        return Math.max(0, total - PAGE);
    }

    // ---- 部品 ----

    static AccessibilityNodeInfo part(String type, String text, String desc,
            int left, int top, int right, int bottom) {
        AccessibilityNodeInfo n = ServiceTest.node(LINE, text, left, top, right, bottom);
        n.desc = desc;
        n.className = (type.startsWith("Recycler") ? "androidx.recyclerview.widget."
                : type.equals("ViewGroup") ? "android.view." : "android.widget.") + type;
        return n;
    }

    /** 一覧の中の部品。画面からはみ出た分は切れ、全部出れば届かない。 */
    static AccessibilityNodeInfo put(AccessibilityNodeInfo to, String type, String text, String desc,
            int left, int y, int width, int height) {
        int top = y - scroll + TOP;
        if (top + height <= TOP || top >= BOTTOM) return null;
        AccessibilityNodeInfo n = part(type, text, desc, left, Math.max(top, TOP),
                left + width, Math.min(top + height, BOTTOM));
        to.children.add(n);
        return n;
    }

    static void post() {
        layout();
        AccessibilityNodeInfo root = part("FrameLayout", "", "", 0, 0, W, 2400);
        root.children.add(part("ImageButton", "", "戻る", 20, 160, 120, 250));
        if (title != null) root.children.add(part("TextView", title, "", 190, 176, 590, 230));
        AccessibilityNodeInfo list = root;
        if (nested) {
            list = part(listType, "", "", 0, TOP, W, BOTTOM);
            root.children.add(list);
        }
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (i == divider) {
                put(list, "TextView", "ここから未読メッセージ (" + (rows.size() - divider) + ")", "",
                        370, r.y - 78, 390, 44);
            }
            AccessibilityNodeInfo row = list;
            if (nested) {
                row = put(list, "ViewGroup", "", "", 0, r.y, W, r.h);
                if (row == null) continue;
            }
            draw(row, r, named(i));
        }
        if (notice != null) {
            root.children.add(part("TextView", notice, "", 134, 332, 750, 380));
        }
        AccessibilityNodeInfo input = part("EditText", "メッセージを入力", "", 380, 2236, 850, 2310);
        input.editable = true;
        input.showingHint = true;
        root.children.add(input);
        root.children.add(part("ImageView", "", "スタンプと絵文字を選択", 863, 2240, 925, 2302));
        AccessibilityService.root = root;
        ServiceTest.event(LINE);
    }

    static void draw(AccessibilityNodeInfo to, Row r, boolean named) {
        int y = r.y;
        boolean own = r.name.isEmpty() && r.notice == null;
        if (r.notice != null) {
            put(to, "TextView", "19:59", "", 500, y + 20, 80, 34);
            put(to, "TextView", r.notice, "", 330, y + 58, 420, 40);
            return;
        }
        if (named && unnamed) y += 62;
        else if (named) {
            put(to, "ImageView", "", r.name + "のプロフィール画像", 22, y, 83, 83);
            put(to, "TextView", r.name, "", 122, y + 4, r.name.length() * 28, 38);
            y += 62;
        }
        if (r.poll != null) {
            put(to, "TextView", r.poll, "", 155, y + 30, 500, 48);
            put(to, "TextView", r.text, "", 155, y + 81, 500, 45);
            return;
        }
        if (r.photo > 0) {
            put(to, "ImageView", "", "添付写真", own ? 382 : 118, y, 660, r.photo);
            put(to, "ImageView", "", "シェア", own ? 290 : 800, y + r.photo / 2, 74, 74);
            put(to, "TextView", "19:06", "", own ? 300 : 790, y + r.photo - 50, 70, 36);
            return;
        }
        int wide = 0;
        for (String part : r.text.split("\n", -1)) wide = Math.max(wide, Math.min(16, part.length()));
        if (r.text.matches("(?s).*https?://.*")) wide = 16;
        if (r.to != null) wide = Math.max(wide, Math.min(16, r.original.length()));
        int width = 78 + wide * 40;
        int height = bubble(r);
        int left = own ? 1044 - width : 118;
        String spoken = r.spoken != null ? r.spoken : r.text;
        if (message == BUBBLE || message == WITH_TEXT) {
            put(to, "LinearLayout", "", spoken, left + inset, y + inset / 2, width - 2 * inset, height - inset);
        }
        if (message == BUBBLE_TEXT) put(to, "TextView", r.text, "", left, y, width, height);
        if (message == TEXT_ONLY || message == WITH_TEXT) {
            int quote = r.to != null ? Math.round(font * 130) : 0;
            if (quote > 0) {
                put(to, "TextView", r.to, "", left + 118, y + 20, 200, 40);
                put(to, "TextView", r.original, "", left + 118, y + 64, width - 155, 40);
            }
            put(to, "TextView", r.text, "", left + 37, y + 20 + quote, width - 74, height - 39 - quote);
        }
        y += height;
        if (!r.cardsHidden) {
            for (Card c : r.cards) {
                y += 22;
                drawCard(to, c, own ? 405 : 118, y);
                y += cardHeight(c);
            }
        }
        if (timeSpoken) put(to, "TextView", "", "午後7:06に送信", own ? left - 90 : 854, y - 50, 70, 36);
        else put(to, "TextView", "19:06", "", own ? left - 90 : 854, y - 50, 70, 36);
        if (r.reacted) {
            put(to, "ImageView", "", "リアクションのオプションを表示", 118, y + 16, 57, 57);
            put(to, "TextView", "1", "", 277, y + 26, 14, 36);
        }
    }

    static void drawCard(AccessibilityNodeInfo to, Card c, int left, int y) {
        int height = cardHeight(c);
        AccessibilityNodeInfo in = to;
        if (card != SPLIT) {
            in = put(to, "LinearLayout", "", (c.title + " " + c.text).trim(), left, y, 639, height);
        } else if (nested) {
            in = put(to, "LinearLayout", "", "", left, y, 639, height);
        }
        put(to, shareType, "", "シェア", left == 118 ? 870 : 290, y + height / 2, 74, 74);
        if (in == null || card == MERGED) return;
        int small = c.picture < 0 ? 170 : 0;
        int textY = c.picture < 0 ? y + 29 : y + c.picture + 29;
        if (c.picture > 0 && image != NO_IMAGE) {
            put(in, "ImageView", "", image == NAMED_IMAGE ? "画像" : "", left, y, 639, c.picture);
        } else if (small > 0 && image != NO_IMAGE) {
            put(in, "ImageView", "", image == NAMED_IMAGE ? "画像" : "", left + 37, y + 29, 150, -c.picture);
        }
        int width = 565 - small;
        words(in, c.title, left + 37 + small, textY, width, titleHeight(c));
        if (c.text.isEmpty()) return;
        words(in, c.text, left + 37 + small, textY + titleHeight(c) + gap, width, textHeight(c));
    }

    static void words(AccessibilityNodeInfo to, String text, int left, int y, int width, int height) {
        put(to, "TextView", cardSpoken ? "" : text, cardSpoken ? text : "", left, y, width, height);
    }

    // ---- 知らせ ----

    static void window(String pkg) {
        AccessibilityEvent e = new AccessibilityEvent();
        e.type = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
        e.pkg = pkg;
        ServiceTest.service.onAccessibilityEvent(e);
    }

    static void told(int by) {
        layout();
        int first = -1;
        int last = -1;
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (r.y + r.h <= scroll || r.y >= scroll + PAGE) continue;
            if (first < 0) first = i;
            last = i;
        }
        AccessibilityEvent e = new AccessibilityEvent();
        e.type = AccessibilityEvent.TYPE_VIEW_SCROLLED;
        e.pkg = LINE;
        e.scrollDeltaY = by;
        e.fromIndex = 140 + first;
        e.toIndex = 140 + last;
        e.itemCount = 140 + rows.size();
        ServiceTest.service.onAccessibilityEvent(e);
    }

    /** 送る合間の短い待ち。 */
    static void pause(long virtualMs) throws Exception {
        Handler.advance(virtualMs);
        Thread.sleep(6);
    }

    static void swipe(int by) throws Exception {
        for (int i = 0; i < 4; i++) {
            int to = Math.max(0, Math.min(end(), scroll + by / 4));
            int moved = to - scroll;
            scroll = to;
            post();
            if (moved != 0) told(moved);
            Handler.advance(50);
            Thread.sleep(3);
        }
    }

    static SharedPreferences diag() {
        return SharedPreferences.get("auto_diag");
    }

    private LineScreen() {
    }
}
