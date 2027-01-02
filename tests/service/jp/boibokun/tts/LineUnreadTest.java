package jp.boibokun.tts;

import android.accessibilityservice.AccessibilityService;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.media.AudioTrack;
import android.os.Handler;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * LINEの未読を、上から順に1回ずつ読むか。トークを開いたときの部品の出方と
 * 知らせの順番、下へ送る・上へ戻る動きを変えて確かめる。
 *
 * 画面の位置は実機の画面に合わせた。一覧は RecyclerView と同じ知らせ方をする
 * （位置はいつも0。代わりに動いた量と、見えている番号が届く。開いたときにも、
 * 量が0の知らせが来る）。名前と文は作り物。
 */
public class LineUnreadTest {
    static final String LINE = ServiceTest.LINE;
    static final int TOP = 265;     // 見出しの下
    static final int BOTTOM = 2198; // 入力欄の上
    static final int PAGE = BOTTOM - TOP;
    static final String[] NAMES = {"ねこ", "いぬ", "うさぎ", "たぬき"};

    /** 1つの発言。y は一覧の中の上端、h は高さ。 */
    static final class Talk {
        final String name;
        final String text;
        int y;
        int h;
        Talk(String name, String text) {
            this.name = name;
            this.text = text;
        }
    }

    // ---- 電話の画面 ----
    static List<Talk> talks = new ArrayList<>();
    static int divider = -1;   // 区切りの下の最初の発言の番号（無ければ負）
    static int scroll;         // 一覧の一番上から下へ送った量
    static int before;         // この一覧より前にある発言の数
    static String title;
    static String bar;         // 入力欄の上の、新着の帯
    static boolean showDivider;
    static boolean showInput;
    static Set<Integer> hidden = new HashSet<>(); // まだ出ていない発言
    static List<AccessibilityNodeInfo> extra = new ArrayList<>();

    static void boot() throws Exception {
        ServiceTest.freshService();
        talks = new ArrayList<>();
        divider = -1;
        scroll = 0;
        before = 140;
        title = "別の集まり";
        bar = null;
        showDivider = true;
        showInput = true;
        hidden.clear();
        extra.clear();
        // 別のトークを見てから、Museを見る。Museの位置は大きな数で届く。
        talks.add(new Talk("きつね", "別のトークの発言です"));
        post();
        ServiceTest.settle(5000);
        muse(67007);
        ServiceTest.settle(3000);
        talks = new ArrayList<>();
        title = "集まり";
        AudioTrack.SPOKEN.clear();
    }

    /** 読み終えた発言が old 件、未読が unread 件のトーク。文に「第n話」が入る。 */
    static void fill(int old, int unread) {
        for (int i = 1; i <= old + unread; i++) talks.add(talk(i));
        divider = old;
        scroll = dividerPlace();
    }

    static Talk talk(int i) {
        String[] forms = {"話の発言です。", "話の短い文", "話の、少し長めの文をここに書いておきます"};
        return new Talk(NAMES[i * 7 / 3 % NAMES.length], "第" + i + forms[i % forms.length]);
    }

    /** 区切りが画面の上のほうに来る位置（LINEが未読のあるトークを開く位置）。 */
    static int dividerPlace() {
        layout();
        return Math.max(0, Math.min(end(), talks.get(divider).y - 400));
    }

    static int end() {
        Talk last = talks.get(talks.size() - 1);
        layout();
        return Math.max(0, last.y + last.h - PAGE);
    }

    static boolean named(int i) {
        return i == 0 || i == divider || !talks.get(i).name.equals(talks.get(i - 1).name);
    }

    static int lines(String text) {
        return (text.length() - 1) / 13 + 1;
    }

    static void layout() {
        int y = 0;
        for (int i = 0; i < talks.size(); i++) {
            Talk t = talks.get(i);
            if (i == divider) y += 100;
            t.y = y;
            t.h = (named(i) ? 50 : 0) + lines(t.text) * 56 + 68;
            y += t.h;
        }
    }

    static void put(AccessibilityNodeInfo root, String text, String desc, String type,
            int left, int y, int width, int height) {
        int top = y - scroll + TOP;
        if (top + height <= TOP || top >= BOTTOM) return;
        root.children.add(part(text, desc, type, left, Math.max(top, TOP),
                left + width, Math.min(top + height, BOTTOM)));
    }

    static AccessibilityNodeInfo part(String text, String desc, String type,
            int left, int top, int right, int bottom) {
        AccessibilityNodeInfo n = ServiceTest.node(LINE, text, left, top, right, bottom);
        n.desc = desc;
        n.className = "android.widget." + type;
        return n;
    }

    /** いまの画面を出し、中身が変わったことを知らせる。 */
    static void post() {
        layout();
        AccessibilityNodeInfo root = part("", "", "FrameLayout", 0, 0, 1080, 2400);
        root.children.add(part("", "戻る", "ImageButton", 20, 160, 120, 250));
        if (title != null) root.children.add(part(title, "", "TextView", 190, 176, 590, 230));
        for (int i = 0; i < talks.size(); i++) {
            Talk t = talks.get(i);
            if (i == divider && showDivider) {
                put(root, "ここから未読メッセージ (" + (talks.size() - divider) + ")", "",
                        "TextView", 370, t.y - 78, 390, 44);
            }
            if (hidden.contains(i)) continue;
            int y = t.y;
            if (named(i)) {
                put(root, "", t.name + "のプロフィール画像", "ImageView", 22, y, 83, 83);
                put(root, t.name, "", "TextView", 122, y + 6, t.name.length() * 32, 34);
                y += 50;
            }
            int width = Math.min(13, t.text.length()) * 48;
            int height = lines(t.text) * 56;
            put(root, t.text, "", "TextView", 154, y + 20, width, height);
            put(root, "18:22", "", "TextView", 204 + width, y + height - 20, 65, 36);
        }
        if (bar != null) root.children.add(part(bar, "", "TextView", 35, 2120, 900, 2166));
        if (showInput) {
            AccessibilityNodeInfo input = part("メッセージを入力", "", "EditText", 380, 2236, 850, 2310);
            input.editable = true;
            input.showingHint = true;
            root.children.add(input);
            root.children.add(part("", "スタンプと絵文字を選択", "ImageView", 863, 2240, 925, 2302));
        }
        root.children.addAll(extra);
        AccessibilityService.root = root;
        ServiceTest.event(LINE);
    }

    static void window(String pkg) {
        AccessibilityEvent e = new AccessibilityEvent();
        e.type = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
        e.pkg = pkg;
        ServiceTest.service.onAccessibilityEvent(e);
    }

    /** 一覧が by だけ動いた知らせ。開いたときや飛んだときは0で届く。 */
    static void told(int by) {
        layout();
        int first = -1;
        int last = -1;
        for (int i = 0; i < talks.size(); i++) {
            Talk t = talks.get(i);
            if (t.y + t.h <= scroll || t.y >= scroll + PAGE) continue;
            if (first < 0) first = i;
            last = i;
        }
        AccessibilityEvent e = new AccessibilityEvent();
        e.type = AccessibilityEvent.TYPE_VIEW_SCROLLED;
        e.pkg = LINE;
        e.scrollY = 0;
        e.maxScrollY = 0;
        e.scrollDeltaY = by;
        e.fromIndex = before + first;
        e.toIndex = before + last;
        e.itemCount = before + talks.size();
        ServiceTest.service.onAccessibilityEvent(e);
    }

    /** 指で by だけ送る（負なら上へ戻る）。 */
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

    static void muse(int y) {
        AccessibilityService.root = ServiceTest.node(ServiceTest.MUSE, "", 0, 0, 1080, 2400);
        window(ServiceTest.MUSE);
        AccessibilityEvent e = new AccessibilityEvent();
        e.type = AccessibilityEvent.TYPE_VIEW_SCROLLED;
        e.pkg = ServiceTest.MUSE;
        e.scrollY = y;
        e.maxScrollY = y + 500;
        ServiceTest.service.onAccessibilityEvent(e);
    }

    // ---- 読んだもの ----

    static String said() {
        return String.join("|", ServiceTest.spoken());
    }

    /** 読んだ「第n話」の n を、読んだ順に。 */
    static List<Integer> numbers() {
        List<Integer> out = new ArrayList<>();
        Matcher m = Pattern.compile("第(\\d+)話").matcher(said());
        while (m.find()) out.add(Integer.parseInt(m.group(1)));
        return out;
    }

    static List<Integer> range(int from, int to) {
        List<Integer> out = new ArrayList<>();
        for (int i = from; i <= to; i++) out.add(i);
        return out;
    }

    /** 全部が見えている最後の発言の番号（1から）。 */
    static int lastShown() {
        layout();
        int last = 0;
        for (int i = 0; i < talks.size(); i++) {
            if (talks.get(i).y + talks.get(i).h - 30 <= scroll + PAGE) last = i + 1;
        }
        return last;
    }

    static void expect(List<Integer> want, String name) {
        check(numbers().equals(want), name, "読んだ順=" + numbers() + " 正しい順=" + want);
    }

    static void check(boolean ok, String name, String detail) {
        System.out.println((ok ? "PASS " : "FAIL ") + name + (ok ? "" : " " + detail));
        if (ok) return;
        System.out.println(ServiceTest.diagLog());
        if (!Boolean.getBoolean("keepGoing")) System.exit(1);
    }

    static SharedPreferences diag() {
        return SharedPreferences.get("auto_diag");
    }

    // ---- 開いたとき ----

    /** 見えている未読を、上から順に全部読む。部品の出方と知らせの順番を変える。 */
    static void opening() throws Exception {
        String[] ways = {"中身のあとに知らせ", "知らせが先", "区切りが2回目の確認で消える",
                "区切りが遅れて出る", "一番下が映ってから区切りへ動く", "下の発言から出てくる",
                "上の発言から出てくる", "入力欄が遅れて出る", "トーク名が遅れて出る"};
        for (int way = 0; way < ways.length; way++) {
            boot();
            fill(6, 28);
            window(LINE);
            switch (way) {
                case 0: post(); ServiceTest.settle(100); told(0); break;
                case 1: told(0); post(); break;
                case 2:
                    post();
                    ServiceTest.settle(60);
                    showDivider = false;
                    post();
                    ServiceTest.settle(400);
                    showDivider = true;
                    post();
                    break;
                case 3:
                    showDivider = false;
                    post();
                    ServiceTest.settle(400);
                    showDivider = true;
                    post();
                    told(0);
                    break;
                case 4:
                    scroll = end();
                    post();
                    ServiceTest.settle(300);
                    scroll = dividerPlace();
                    post();
                    told(0);
                    break;
                case 5:
                case 6:
                    for (int i = 0; i < talks.size(); i++) {
                        if (way == 5 ? i < 10 : i >= 9) hidden.add(i);
                    }
                    post();
                    ServiceTest.settle(300);
                    hidden.clear();
                    post();
                    told(0);
                    break;
                case 7:
                    showInput = false;
                    post();
                    ServiceTest.settle(200);
                    showInput = true;
                    post();
                    told(0);
                    break;
                default:
                    String name = title;
                    title = null;
                    post();
                    ServiceTest.settle(200);
                    title = name;
                    post();
                    told(0);
            }
            ServiceTest.settle(8000);
            expect(range(7, lastShown()), "LINE未読 開き方: " + ways[way]);
        }
    }

    /** 画面に入りきらない28件も、送った先で続きから順に読む。 */
    static void scrollingDown() throws Exception {
        boot();
        fill(6, 28);
        window(LINE);
        post();
        told(0);
        ServiceTest.settle(300);
        while (scroll < end()) {
            swipe(440);
            ServiceTest.settle(300);
        }
        ServiceTest.settle(20000);
        expect(range(7, 34), "LINE未読 読んでいる間に下まで送る");

        boot();
        fill(6, 28);
        window(LINE);
        post();
        told(0);
        for (int i = 0; scroll < end(); i++) {
            ServiceTest.settle(1500);
            swipe(i % 3 == 1 ? -240 : 600);
        }
        ServiceTest.settle(20000);
        expect(range(7, 34), "LINE未読 ときどき少し戻りながら送る");
        // 読み終えた後に上へ戻って、また下りてきても読み直さない
        for (int i = 0; i < 6; i++) swipe(-800);
        ServiceTest.settle(3000);
        for (int i = 0; i < 6; i++) swipe(800);
        ServiceTest.settle(5000);
        expect(range(7, 34), "LINE未読 さかのぼって戻っても読み直さない");
        talks.add(talk(35));
        scroll = end();
        post();
        told(150);
        ServiceTest.settle(5000);
        expect(range(7, 35), "LINE未読 読み終えた後の新着");
    }

    /** 返信の引用を押して元の発言へ飛び、「↓」で戻る。昔の発言は読まない。 */
    static void jumping() throws Exception {
        boot();
        fill(60, 3);
        window(LINE);
        post();
        told(0);
        ServiceTest.settle(9000);
        expect(range(61, 63), "LINE未読 区切りの上は読まない");
        scroll = 900;
        post();
        ServiceTest.settle(120);
        told(0);
        ServiceTest.settle(4000);
        swipe(1600);
        ServiceTest.settle(4000);
        expect(range(61, 63), "LINE未読 元の発言へ飛んで下へ送る");
        talks.add(talk(64));
        talks.add(talk(65));
        bar = talks.get(64).name + ":" + talks.get(64).text;
        post();
        ServiceTest.settle(3000);
        expect(range(61, 63), "LINE未読 さかのぼっている間の新着の帯は読まない");
        bar = null;
        scroll = end();
        post();
        ServiceTest.settle(120);
        told(0);
        ServiceTest.settle(8000);
        expect(range(61, 65), "LINE未読 「↓」で戻ると新着を順に読む");
    }

    /** 同じ短い文が何度出ても、1つずつ読む。 */
    static void repeated() throws Exception {
        boot();
        String[] texts = {"おはよう", "はい", "はい", "それな", "おはよう", "はい"};
        talks.add(new Talk("ねこ", "前に読んだ発言です。"));
        talks.add(new Talk("いぬ", "はい"));
        divider = 2;
        for (String t : texts) talks.add(new Talk("うさぎ", t));
        scroll = dividerPlace();
        window(LINE);
        post();
        told(0);
        ServiceTest.settle(9000);
        check(said().equals("うさぎ、おはよう|はい|はい|それな|おはよう|はい"),
                "LINE未読 同じ短い文の繰り返し", said());
    }

    // ---- 発言ではないもの ----

    /** ボタンの名前、別の画面の見出し、新着の帯、区切りの字を読まない。 */
    static void labels() throws Exception {
        boot();
        fill(6, 4);
        window(LINE);
        post();
        told(0);
        ServiceTest.settle(6000);
        AudioTrack.SPOKEN.clear();
        // 別の画面から戻る途中と、キーボードが出る途中で、1回だけ見える。その後
        // すぐ別のアプリへ移り、10秒たっても読まない
        showInput = false;
        extra.add(part("お気に入りのスレッド", "", "TextView", 160, 1808, 620, 1870));
        post();
        ServiceTest.settle(60);
        extra.clear();
        extra.add(part("", "スタンプと絵文字を選択", "ImageView", 863, 1551, 925, 1613));
        post();
        ServiceTest.settle(60);
        ServiceTest.otherApp();
        ServiceTest.settle(40000);
        check(said().isEmpty(), "LINE ボタンの名前と見出しを読まない", said());
        String skip = diag().getString("line_skip_log", "");
        check(!skip.isEmpty() && !skip.contains("スタンプ") && !skip.contains("お気に入り"),
                "LINE 読まなかった理由に言葉を残さない", skip);

        // 同じトークへ戻ったとき、画像とボタンの説明、区切りの字を読まない
        boot();
        fill(6, 4);
        window(LINE);
        post();
        told(0);
        ServiceTest.settle(6000);
        muse(67200);
        ServiceTest.settle(4000);
        AudioTrack.SPOKEN.clear();
        showInput = false;
        extra.add(part("", "シェア", "ImageView", 805, 700, 890, 785));
        bar = "ねこ:帯の中の文です";
        window(LINE);
        post();
        ServiceTest.settle(300);
        showInput = true;
        post();
        ServiceTest.settle(8000);
        check(said().isEmpty(), "LINE 戻ったときに部品の名前と帯を読まない", said());
    }

    // ---- 診断 ----

    /** LINEの記録は、本文を残す設定がオンでも、名前と文を残さない。 */
    static void logs() throws Exception {
        boot();
        SharedPreferences.get("auto_read").edit().putBoolean("diag_line_body", true).apply();
        fill(6, 28);
        window(LINE);
        post();
        told(0);
        while (scroll < end()) {
            ServiceTest.settle(1200);
            swipe(500);
        }
        ServiceTest.settle(9000);
        String play = diag().getString("line_play_log", "");
        String skip = diag().getString("line_skip_log", "");
        String[] rows = play.split("\n");
        check(rows.length == 10, "LINE再生開始の記録は10行", play);
        int last = Integer.MAX_VALUE; // 新しい行が上なので、下へ行くほど小さい
        boolean sorted = true;
        for (String row : rows) {
            Matcher m = Pattern.compile("初出から\\d+ms .* \\d+字 .*上端\\d+ 区切りの下.* 並び(-?\\d+) 残り\\d+件")
                    .matcher(row);
            sorted &= m.find() && Integer.parseInt(m.group(1)) < last;
            if (sorted) last = Integer.parseInt(m.group(1));
        }
        check(sorted, "LINE再生開始の記録で、上から読んだことがわかる", play);
        for (String word : new String[]{"第", "話", "文", "ねこ", "いぬ", "うさぎ", "たぬき", "集まり"}) {
            check(!play.contains(word) && !skip.contains(word.equals("文") ? "の文" : word),
                    "LINEの記録に「" + word + "」が無い", play + "\n" + skip);
        }
        check(skip.split("\n").length <= 8, "LINEで読まなかった記録は8行まで", skip);
        check(diag().getString("play_log", "").isEmpty(), "Museの記録には混ざらない",
                diag().getString("play_log", ""));
    }

    // ---- 読み始めの速さ ----

    /** 新着1件を読み始めるまでの時間（仮想時計）。0.6.32も400msと500ms。 */
    static void startTime() throws Exception {
        String[] texts = {"最後が丸で終わる文です。", "最後に丸が無い文です"};
        int[] limits = {450, 550};
        for (int i = 0; i < texts.length; i++) {
            boot();
            fill(12, 1);
            divider = -1;
            scroll = end();
            window(LINE);
            post();
            told(0);
            ServiceTest.settle(9000);
            AudioTrack.SPOKEN.clear();
            talks.add(new Talk("きつね", texts[i]));
            scroll = end();
            long at = Handler.nowMs;
            post();
            told(150);
            while (ServiceTest.spoken().isEmpty() && Handler.nowMs - at < 3000) {
                Handler.advance(10);
                Thread.sleep(20);
            }
            long ms = Handler.nowMs - at;
            check(ms <= limits[i], "LINE新着1件の読み始め " + (i == 0 ? "丸あり " : "丸なし ") + ms + "ms",
                    ms + "ms");
        }
    }

    public static void main(String[] args) throws Exception {
        opening();
        scrollingDown();
        jumping();
        repeated();
        labels();
        logs();
        startTime();
        System.out.println("ALL PASS (LINE未読)");
    }
}
