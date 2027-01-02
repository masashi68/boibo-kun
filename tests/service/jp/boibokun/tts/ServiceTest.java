package jp.boibokun.tts;

import android.accessibilityservice.AccessibilityService;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Handler;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * SelectionReadService 本体を Android スタブ＋仮想時計で実際に動かす
 * テスト。再々レビュー項目8のシナリオ:
 * 通話15/40/120秒後のキュー保持、「了解です」2回目3通り、
 * 「届きましたか」→「届きました」、同じトーク復帰、8件同時新着、
 * トーク名先行表示、約8,800字返信の成長時の順番。
 * さらに: 別アプリ20秒→同じトーク復帰で既読短文を読み直さない、
 * 上スクロール20秒→下へ戻っても読み直さない、一覧→最初のトークで
 * 過去分を読まない、再生終了通知前にスキャンが走っても待機返信が
 * 消えない（currentAutoBlock ガード）。
 * さらに: 「戻る」ボタン（contentDescriptionのみ）がトーク名より上に
 * あるヘッダーで一覧→トーク→一覧→別トークの過去分を読まない、
 * 「LINE本文を診断に残す」オフ時に別アプリ画面でLINE発言を再生しても
 * 本文が診断に残らない、「スキャン実行」「既読のみ」の診断間引き。
 */
public class ServiceTest {
    static final String LINE = "jp.naver.line.android";
    static final String MUSE = "com.facebook.aura";
    static SelectionReadService service;

    static void check(boolean ok, String name) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) {
            System.out.println("  spoken=" + AudioTrack.SPOKEN);
            System.out.println("  diag=\n" + SharedPreferences.get("auto_diag").getString("log", ""));
            System.exit(1);
        }
    }

    /** 仮想時計を進めつつ、再生スレッドの完了も待つ。 */
    static void settle(long virtualMs) throws Exception {
        long remaining = virtualMs;
        while (remaining > 0) {
            long step = Math.min(100, remaining);
            Handler.advance(step);
            remaining -= step;
            Thread.sleep(3);
        }
        // 再生スレッド→onDone→Handler の往復を落ち着かせる
        for (int i = 0; i < 30; i++) {
            Handler.advance(0);
            Thread.sleep(3);
        }
        Handler.advance(0);
    }

    static SelectionReadService freshService() throws Exception {
        SharedPreferences.clearAll();
        Handler.clearAll();
        Handler.nowMs = 1_000_000L;
        AudioTrack.SPOKEN.clear();
        AudioManager.requestResult = AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        AccessibilityService.root = null;
        SelectionReadService.timeSource = () -> Handler.nowMs;
        SharedPreferences p = SharedPreferences.get("auto_read");
        p.edit().putBoolean("muse_auto_read", true)
                .putBoolean("line_auto_read", true).apply();
        service = new SelectionReadService();
        service.onServiceConnected();
        settle(0);
        return service;
    }

    static AccessibilityNodeInfo node(String pkg, String text,
                                      int l, int t, int r, int b) {
        AccessibilityNodeInfo n = new AccessibilityNodeInfo();
        n.pkg = pkg;
        n.text = text;
        n.bounds = new Rect(l, t, r, b);
        return n;
    }

    /** contentDescription のみ（getText() は空）のノード。 */
    static AccessibilityNodeInfo descNode(String pkg, String desc,
                                          int l, int t, int r, int b) {
        AccessibilityNodeInfo n = node(pkg, "", l, t, r, b);
        n.desc = desc;
        return n;
    }

    static String diagLog() {
        return SharedPreferences.get("auto_diag").getString("log", "")
                + "\n" + talkDiagLog() + "\n" + playDiagLog();
    }

    static String playDiagLog() {
        return SharedPreferences.get("auto_diag").getString("play_log", "");
    }

    static String talkDiagLog() {
        return SharedPreferences.get("auto_diag").getString("talk_log", "");
    }

    static String normalDiagLog() {
        return SharedPreferences.get("auto_diag").getString("log", "");
    }

    static int countOccurrences(String haystack, String needle) {
        int count = 0;
        for (int i = haystack.indexOf(needle); i >= 0;
             i = haystack.indexOf(needle, i + needle.length())) {
            count++;
        }
        return count;
    }

    /** LINEトーク画面。msgs は {本文, own?1:0} の並び。 */
    static void lineScreen(String title, String[][] msgs) {
        AccessibilityNodeInfo root = node(LINE, "", 0, 0, 1080, 2400);
        if (title != null) {
            root.children.add(node(LINE, title, 150, 70, 700, 150));
        }
        // 新着が画面下部に来る実画面に合わせ、下端に寄せて並べる
        int top = Math.max(320, 2100 - msgs.length * 170);
        for (String[] m : msgs) {
            boolean own = "1".equals(m[1]);
            root.children.add(own
                    ? node(LINE, m[0], 450, top, 1040, top + 110)
                    : node(LINE, m[0], 160, top, 820, top + 110));
            top += 170;
        }
        AccessibilityService.root = root;
        event(LINE);
    }

    /**
     * 実機のLINEトーク画面再現: トーク名より上・同高以上の「戻る」ボタン
     * （contentDescriptionのみ）、検索・その他の説明文ボタン、数字だけの
     * 未読バッジがヘッダーにある。
     */
    static void lineScreenWithBack(String title, String[][] msgs) {
        AccessibilityNodeInfo root = node(LINE, "", 0, 0, 1080, 2400);
        root.children.add(descNode(LINE, "戻る", 20, 60, 140, 160));
        AccessibilityNodeInfo titleNode = node(LINE, title, 150, 70, 700, 150);
        // 説明文の方が長いトーク名ノードでも getText() をトーク名に使う
        titleNode.desc = title + " プロフィールを表示";
        root.children.add(titleNode);
        root.children.add(node(LINE, "12", 720, 70, 780, 150));
        root.children.add(descNode(LINE, "検索", 850, 60, 950, 160));
        root.children.add(descNode(LINE, "その他", 960, 60, 1060, 160));
        int top = Math.max(320, 2100 - msgs.length * 170);
        for (String[] m : msgs) {
            boolean own = "1".equals(m[1]);
            root.children.add(own
                    ? node(LINE, m[0], 450, top, 1040, top + 110)
                    : node(LINE, m[0], 160, top, 820, top + 110));
            top += 170;
        }
        AccessibilityService.root = root;
        event(LINE);
    }

    /** 位置固定のLINEトーク画面。rows は {本文, 上端Y, own?1:0}。 */
    static void lineScreenFixed(String title, String[][] rows) {
        AccessibilityNodeInfo root = node(LINE, "", 0, 0, 1080, 2400);
        if (title != null) {
            root.children.add(node(LINE, title, 150, 70, 700, 150));
        }
        for (String[] row : rows) {
            int top = Integer.parseInt(row[1]);
            boolean own = row.length > 2 && "1".equals(row[2]);
            if ("__IMAGE__".equals(row[0])) {
                AccessibilityNodeInfo image =
                        descNode(LINE, "画像", 160, top, 620, top + 300);
                image.className = "android.widget.ImageView";
                root.children.add(image);
            } else {
                root.children.add(own
                        ? node(LINE, row[0], 450, top, 1040, top + 110)
                        : node(LINE, row[0], 160, top, 820, top + 110));
            }
        }
        AccessibilityService.root = root;
        event(LINE);
    }


    /** グループ画面: 各発言に送信者アイコン説明文＋名前表示＋本文。 */
    static void lineGroupScreen(String title, String[][] msgs) {
        // msgs: {送信者名, 本文}
        AccessibilityNodeInfo root = node(LINE, "", 0, 0, 1080, 2400);
        root.children.add(node(LINE, title, 150, 70, 700, 150));
        int top = Math.max(320, 1900 - msgs.length * 260);
        for (String[] m : msgs) {
            AccessibilityNodeInfo icon = descNode(LINE,
                    m[0] + "のプロフィール画像", 40, top, 140, top + 100);
            icon.className = "android.widget.ImageView";
            root.children.add(icon);
            root.children.add(node(LINE, m[0], 160, top, 600, top + 60));
            root.children.add(node(LINE, m[1], 160, top + 70, 820, top + 180));
            top += 260;
        }
        AccessibilityService.root = root;
        event(LINE);
    }

    /** 履歴画面: 40件中 from..to（1始まり）を上から並べる。 */
    static void lineHistoryScreen(int from, int to, boolean withNames) {
        AccessibilityNodeInfo root = node(LINE, "", 0, 0, 1080, 2400);
        root.children.add(node(LINE, "ぼよーん", 150, 70, 700, 150));
        int count = to - from + 1;
        int step = count <= 4 ? 260 : 170;
        int top = 320;
        for (int i = from; i <= to; i++) {
            String body = "履歴の発言その" + i + "です";
            if (withNames) {
                String name = "送信者" + (i % 3 + 1);
                AccessibilityNodeInfo icon = descNode(LINE,
                        name + "のプロフィール", 40, top, 120, top + 80);
                icon.className = "android.widget.ImageView";
                root.children.add(icon);
                root.children.add(node(LINE, name, 160, top, 500, top + 50));
                root.children.add(node(LINE, body, 160, top + 60, 820,
                        top + step - 40));
            } else {
                root.children.add(node(LINE, body, 160, top, 820,
                        top + step - 40));
            }
            top += step;
        }
        AccessibilityService.root = root;
        event(LINE);
    }

    /** 入力欄＋下部ボタン（クラスは android.view.View）付きトーク画面。 */
    static void lineKeyboardScreen(boolean keyboardOpen, boolean withNew) {
        AccessibilityNodeInfo root = node(LINE, "", 0, 0, 1080, 2400);
        root.children.add(node(LINE, "ぼよーん", 150, 70, 700, 150));
        int msgTop = keyboardOpen ? 500 : 1500;
        root.children.add(node(LINE, "過去の発言です", 160, msgTop, 820,
                msgTop + 110));
        if (withNew) {
            root.children.add(node(LINE, "キーボードを閉じた後の新着です",
                    160, msgTop + 170, 820, msgTop + 280));
        }
        int inputTop = keyboardOpen ? 1000 : 2050;
        AccessibilityNodeInfo input =
                node(LINE, "メッセージを入力", 200, inputTop, 850,
                        inputTop + 100);
        input.editable = true;
        root.children.add(input);
        String[] buttons = {"添付メニュー", "カメラを起動", "添付写真",
                "音声メッセージを録音", "送信"};
        int left = 30;
        for (String label : buttons) {
            AccessibilityNodeInfo b = descNode(LINE, label, left,
                    inputTop + 120, left + 180, inputTop + 220);
            b.className = "android.view.View";
            root.children.add(b);
            left += 200;
        }
        AccessibilityService.root = root;
        event(LINE);
    }

    static void museScreen(String... msgs) {
        AccessibilityNodeInfo root = node(MUSE, "", 0, 0, 1080, 2400);
        int top = 300;
        for (String m : msgs) {
            root.children.add(node(MUSE, m, 40, top, 1000, top + 140));
            top += 200;
        }
        AccessibilityService.root = root;
        event(MUSE);
    }

    /** Museチャット画面。msgs は {本文, own?1:0} の並び。 */
    static void museChatScreen(String[][] msgs) {
        AccessibilityNodeInfo root = node(MUSE, "", 0, 0, 1080, 2400);
        int top = 300;
        for (String[] m : msgs) {
            boolean own = "1".equals(m[1]);
            root.children.add(own
                    ? node(MUSE, m[0], 450, top, 1040, top + 140)
                    : node(MUSE, m[0], 40, top, 1000, top + 140));
            top += 200;
        }
        AccessibilityService.root = root;
        event(MUSE);
    }

    static void event(String pkg) {
        AccessibilityEvent e = new AccessibilityEvent();
        e.type = AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED;
        e.pkg = pkg;
        service.onAccessibilityEvent(e);
    }


    static void otherApp() {
        AccessibilityNodeInfo other = node("com.example.other", "", 0, 0, 1080, 2400);
        AccessibilityService.root = other;
        AccessibilityEvent e = new AccessibilityEvent();
        e.type = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
        e.pkg = "com.example.other";
        service.onAccessibilityEvent(e);
    }

    static void scrollEvent(int scrollY) {
        AccessibilityEvent e = new AccessibilityEvent();
        e.type = AccessibilityEvent.TYPE_VIEW_SCROLLED;
        e.pkg = LINE;
        e.scrollY = scrollY;
        e.maxScrollY = 2000;
        service.onAccessibilityEvent(e);
    }

    /** LINEトーク一覧画面（見出し「トーク」＋プレビュー行）。 */
    static void lineListScreen() {
        AccessibilityNodeInfo root = node(LINE, "", 0, 0, 1080, 2400);
        root.children.add(node(LINE, "トーク", 60, 70, 300, 150));
        root.children.add(node(LINE, "山田さん", 200, 350, 600, 430));
        root.children.add(node(LINE, "過去のプレビューです", 200, 440, 900, 520));
        root.children.add(node(LINE, "ぼよーん", 200, 650, 600, 730));
        root.children.add(node(LINE, "了解です", 200, 740, 900, 820));
        AccessibilityService.root = root;
        event(LINE);
    }

    static List<String> spoken() {
        synchronized (AudioTrack.SPOKEN) {
            return new ArrayList<>(AudioTrack.SPOKEN);
        }
    }

    static long countSpoken(String text) {
        return spoken().stream().filter(text::equals).count();
    }

    // 項目1/8: 通話が長くても待機中の5件が順番どおり読まれる
    static void callTest(long callMs) throws Exception {
        freshService();
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。");
        settle(2000);
        check(spoken().isEmpty(), "call" + callMs + " baseline not spoken");
        AudioManager.requestResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED;
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。",
                "返信いちなのだ、これは十分に長い返信の文章なのだ。", "返信にいなのだ、これは十分に長い返信の文章なのだ。", "返信さんなのだ、これは十分に長い返信の文章なのだ。",
                "返信よんなのだ、これは十分に長い返信の文章なのだ。", "返信ごなのだ、これは十分に長い返信の文章なのだ。");
        settle(callMs);
        check(spoken().isEmpty(), "call" + callMs + " nothing during call");
        AudioManager.requestResult = AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        settle(60000);
        check(spoken().equals(Arrays.asList(
                        "返信いちなのだ、これは十分に長い返信の文章なのだ。", "返信にいなのだ、これは十分に長い返信の文章なのだ。", "返信さんなのだ、これは十分に長い返信の文章なのだ。",
                        "返信よんなのだ、これは十分に長い返信の文章なのだ。", "返信ごなのだ、これは十分に長い返信の文章なのだ。")),
                "call" + callMs + " all 5 in order after call");
    }

    // 項目2a/8: 前の「了解です」が画面外、文脈も違う2回目
    static void repeatOffScreen() throws Exception {
        freshService();
        lineScreen("ぼよーん", new String[][]{
                {"明日の集合は駅前でお願いします", "0"},
                {"了解です", "0"}});
        settle(2000);
        check(spoken().isEmpty(), "repeat-a baseline");
        lineScreen("ぼよーん", new String[][]{
                {"明日の集合は駅前でお願いします", "0"}});
        settle(12000);
        lineScreen("ぼよーん", new String[][]{
                {"明日の集合は駅前でお願いします", "0"},
                {"資料を送りました", "0"},
                {"了解です", "0"}});
        settle(3000);
        check(countSpoken("了解です") == 1, "repeat-a second read");
    }

    // 項目2b/8: 直前の発言まで同じ2回目
    static void repeatSameContext() throws Exception {
        freshService();
        lineScreen("ぼよーん", new String[][]{
                {"明日よろしくお願いします", "0"},
                {"了解です", "0"}});
        settle(2000);
        lineScreen("ぼよーん", new String[][]{
                {"明日よろしくお願いします", "0"}});
        settle(12000);
        lineScreen("ぼよーん", new String[][]{
                {"明日よろしくお願いします", "0"},
                {"了解です", "0"}});
        settle(3000);
        check(countSpoken("了解です") == 1, "repeat-b same context second read");
    }

    // 項目2c/8: 前の「了解です」が画面に残ったまま新しい方が来る
    static void repeatOnScreen() throws Exception {
        freshService();
        lineScreen("ぼよーん", new String[][]{
                {"明日の集合は駅前でお願いします", "0"},
                {"了解です", "0"}});
        settle(2000);
        lineScreen("ぼよーん", new String[][]{
                {"明日の集合は駅前でお願いします", "0"},
                {"了解です", "0"},
                {"資料を送りました", "0"},
                {"了解です", "0"}});
        settle(3000);
        check(countSpoken("了解です") == 1, "repeat-c on-screen second read");
        check(countSpoken("資料を送りました") == 1, "repeat-c middle read");
    }

    // 項目3/8: 短い返事が別発言に含まれても読まれる
    static void containedReply() throws Exception {
        freshService();
        lineScreen("ぼよーん", new String[][]{
                {"ところで資料は届きましたか", "1"}});
        settle(2000);
        lineScreen("ぼよーん", new String[][]{
                {"ところで資料は届きましたか", "1"},
                {"届きました", "0"}});
        settle(3000);
        check(countSpoken("届きました") == 1, "contained reply read");
    }

    // 項目4a/8: 同じトークに戻ったら離れている間の新着を読む
    static void sameTalkReturn() throws Exception {
        freshService();
        lineScreen("ぼよーん", new String[][]{
                {"過去の発言です", "0"}});
        settle(2000);
        check(spoken().isEmpty(), "return baseline");
        // 別アプリへ移動
        AccessibilityNodeInfo other = node("com.example.other", "", 0, 0, 1080, 2400);
        AccessibilityService.root = other;
        AccessibilityEvent e = new AccessibilityEvent();
        e.type = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
        e.pkg = "com.example.other";
        service.onAccessibilityEvent(e);
        settle(3000);
        // 同じトークへ戻る（離れている間に新着）
        AccessibilityEvent back = new AccessibilityEvent();
        back.type = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
        back.pkg = LINE;
        service.onAccessibilityEvent(back);
        lineScreen("ぼよーん", new String[][]{
                {"過去の発言です", "0"},
                {"離れている間の新着です", "0"}});
        settle(3000);
        check(countSpoken("離れている間の新着です") == 1,
                "return new message read");
        check(countSpoken("過去の発言です") == 0, "return past not read");
    }

    // 項目4b/8: 8件同時の新着を読む（トーク切替と誤判定しない）
    static void eightAtOnce() throws Exception {
        freshService();
        lineScreen("ぼよーん", new String[][]{
                {"過去の発言です", "0"}, {"もう一つの過去です", "0"}});
        settle(2000);
        String[][] msgs = new String[10][];
        msgs[0] = new String[]{"過去の発言です", "0"};
        msgs[1] = new String[]{"もう一つの過去です", "0"};
        for (int i = 0; i < 8; i++) {
            msgs[2 + i] = new String[]{"新着その" + (i + 1) + "です", "0"};
        }
        lineScreen("ぼよーん", msgs);
        settle(5000);
        for (int i = 0; i < 8; i++) {
            check(countSpoken("新着その" + (i + 1) + "です") == 1,
                    "eight new " + (i + 1) + " read");
        }
    }

    // 項目4c/8: トーク名だけ先に出ても過去分を読まない（1件トーク含む）
    static void titleFirst() throws Exception {
        freshService();
        lineScreen("新しいトーク", new String[][]{});
        settle(2000);
        check(spoken().isEmpty(), "title-first nothing yet");
        lineScreen("新しいトーク", new String[][]{
                {"過去の発言が一件だけです", "0"}});
        settle(3000);
        check(spoken().isEmpty(), "title-first past single not read");
        lineScreen("新しいトーク", new String[][]{
                {"過去の発言が一件だけです", "0"},
                {"その後の新着です", "0"}});
        settle(3000);
        check(countSpoken("その後の新着です") == 1,
                "title-first later new read");
    }

    // 項目7/8: 約8,800字の返信が伸びても順番どおり読む
    static void longGrowing() throws Exception {
        freshService();
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。");
        settle(2000);
        StringBuilder first = new StringBuilder();
        for (int i = 1; i <= 500; i++) {
            first.append(String.format("文%04dなのだ。", i));
        }
        StringBuilder full = new StringBuilder(first);
        for (int i = 501; i <= 1000; i++) {
            full.append(String.format("文%04dなのだ。", i));
        }
        // 再生を止めてキューに積んだ状態で続きが来る形にする
        AudioManager.requestResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED;
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。",
                first.toString());
        settle(3000);
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。",
                full.toString());
        settle(3000);
        AudioManager.requestResult = AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        settle(120000);
        List<String> sp = spoken();
        check(sp.size() == 1000, "long all sentences read: " + sp.size());
        boolean ordered = true;
        for (int i = 0; i < sp.size(); i++) {
            if (!sp.get(i).equals(String.format("文%04dなのだ。", i + 1))) {
                ordered = false;
                System.out.println("  order break at " + i + ": " + sp.get(i));
                break;
            }
        }
        check(ordered, "long growing reply in order");
    }


    // 項目2: 別アプリに20秒いて同じトークへ戻っても既読短文を読み直さない
    static void returnAfter20sNoNew() throws Exception {
        freshService();
        String[][] msgs = {
                {"明日の集合は駅前でお願いします", "0"},
                {"了解です", "0"},
                {"15時でお願いします", "0"}};
        lineScreen("ぼよーん", msgs);
        settle(2000);
        check(spoken().isEmpty(), "return20 baseline");
        otherApp();
        settle(20000);
        lineScreen("ぼよーん", msgs);
        settle(3000);
        check(spoken().isEmpty(), "return20 no re-read of seen short texts");
    }

    // 項目2: 上へスクロールして20秒読み、下へ戻っても既読短文を読み直さない
    static void scrollUpReturnNoReread() throws Exception {
        freshService();
        String[][] msgs = {
                {"明日の集合は駅前でお願いします", "0"},
                {"了解です", "0"},
                {"15時でお願いします", "0"}};
        lineScreen("ぼよーん", msgs);
        settle(2000);
        check(spoken().isEmpty(), "scroll-return baseline");
        scrollEvent(1000);
        scrollEvent(500); // 上方向（過去へ）
        lineScreen("ぼよーん", new String[][]{
                {"ずっと前の発言その一です", "0"},
                {"ずっと前の発言その二です", "0"}});
        settle(20000);
        check(spoken().isEmpty(), "scroll-return past not read");
        scrollEvent(1000); // 下方向（最下部へ戻る）
        lineScreen("ぼよーん", msgs);
        settle(3000);
        check(spoken().isEmpty(), "scroll-return no re-read of seen short texts");
    }

    // 項目3＋一覧プレビュー: 一覧→最初に開いたトークで過去分を読まない
    static void listThenFirstTalk() throws Exception {
        freshService();
        lineListScreen();
        settle(2000);
        check(spoken().isEmpty(), "list preview not read");
        lineScreen("山田さん", new String[][]{
                {"過去の発言その一です", "0"},
                {"過去の発言その二です", "0"},
                {"過去の発言その三です", "0"}});
        settle(3000);
        check(spoken().isEmpty(), "list-first-talk past and title not read");
        lineScreen("山田さん", new String[][]{
                {"過去の発言その一です", "0"},
                {"過去の発言その二です", "0"},
                {"過去の発言その三です", "0"},
                {"その後の新着です", "0"}});
        settle(3000);
        check(countSpoken("その後の新着です") == 1,
                "list-first-talk later new read");
    }

    // 項目3単体: 既読登録を消費した後にトーク名が初めて取れても過去分を読まない
    static void titleAppearsLater() throws Exception {
        freshService();
        lineScreen(null, new String[][]{
                {"過去の発言です", "0"}});
        settle(2000);
        check(spoken().isEmpty(), "title-later baseline without title");
        lineScreen("山田さん", new String[][]{
                {"過去の発言です", "0"},
                {"別の過去の発言です", "0"}});
        settle(3000);
        check(spoken().isEmpty(), "title-later past and title not read");
        lineScreen("山田さん", new String[][]{
                {"過去の発言です", "0"},
                {"別の過去の発言です", "0"},
                {"その後の新着です", "0"}});
        settle(3000);
        check(countSpoken("その後の新着です") == 1, "title-later new read");
    }

    // 項目1: 再生終了通知が届く前にスキャン／ウォッチドッグが走っても
    // 待機中の返信を取り出して消さない（currentAutoBlock ガード）
    static void scanBeforeOnDoneKeepsQueue() throws Exception {
        freshService();
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。");
        settle(2000);
        AudioManager.requestResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED;
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。",
                "返信いちなのだ、これは十分に長い返信の文章なのだ。",
                "返信にいなのだ、これは十分に長い返信の文章なのだ。");
        settle(3000);
        java.lang.reflect.Field queueField =
                SelectionReadService.class.getDeclaredField("pendingAutoQueue");
        queueField.setAccessible(true);
        List<?> queue = (List<?>) queueField.get(service);
        check(queue.size() == 2, "onDone-race queue has 2 waiting: " + queue.size());
        // 先頭が再生中（終了通知がまだ届いていない）状態を再現する:
        // currentAutoBlock に再生中項目が残り、player は再生中でない。
        Class<?> qbClass = Class.forName(
                "jp.boibokun.tts.SelectionReadService$QueuedBlock");
        java.lang.reflect.Constructor<?> ctor = qbClass.getDeclaredConstructor();
        ctor.setAccessible(true);
        Object playing = ctor.newInstance();
        java.lang.reflect.Field textField = qbClass.getDeclaredField("text");
        textField.setAccessible(true);
        textField.set(playing, "再生中の返信なのだ。");
        java.lang.reflect.Field currentField =
                SelectionReadService.class.getDeclaredField("currentAutoBlock");
        currentField.setAccessible(true);
        currentField.set(service, playing);
        java.lang.reflect.Field retryField =
                SelectionReadService.class.getDeclaredField("focusRetryUntilMs");
        retryField.setAccessible(true);
        retryField.setLong(service, 0);
        // キュー先頭を十分古くしてウォッチドッグ強制開始の対象にする
        Object head = queue.get(0);
        java.lang.reflect.Field enqueuedField =
                qbClass.getDeclaredField("enqueuedMs");
        enqueuedField.setAccessible(true);
        enqueuedField.setLong(head, Handler.nowMs - 60000);
        java.lang.reflect.Method tryStart =
                SelectionReadService.class.getDeclaredMethod("tryStartQueuedAutoRead");
        tryStart.setAccessible(true);
        tryStart.invoke(service);
        check(queue.size() == 2 && queue.get(0) == head,
                "onDone-race tryStart does not take next item");
        java.lang.reflect.Method watchdog =
                SelectionReadService.class.getDeclaredMethod("runWatchdog");
        watchdog.setAccessible(true);
        watchdog.invoke(service);
        check(queue.size() == 2 && queue.get(0) == head,
                "onDone-race watchdog does not force-start next item");
        check(currentField.get(service) == playing,
                "onDone-race current block not overwritten");
        // 終了通知が届いた（currentAutoBlock が消えた）後は通常どおり進む
        currentField.set(service, null);
        AudioManager.requestResult = AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        tryStart.invoke(service);
        settle(10000);
        check(spoken().equals(Arrays.asList(
                        "返信いちなのだ、これは十分に長い返信の文章なのだ。",
                        "返信にいなのだ、これは十分に長い返信の文章なのだ。")),
                "onDone-race both replies read after notification");
    }

    // 一覧に15秒いて同じトークへ戻っても既読短文を読み直さない
    // （一覧画面のスキャンでLINE連続性判定が続いてしまう退行の防止）
    static void listReturnNoNew() throws Exception {
        freshService();
        String[][] msgs = {
                {"明日の集合は駅前でお願いします", "0"},
                {"了解です", "0"},
                {"15時でお願いします", "0"}};
        lineScreen("ぼよーん", msgs);
        settle(2000);
        check(spoken().isEmpty(), "list-return baseline");
        lineListScreen();
        settle(15000);
        check(spoken().isEmpty(), "list-return preview not read");
        lineScreen("ぼよーん", msgs);
        settle(3000);
        check(spoken().isEmpty(), "list-return no re-read of seen short texts");
    }

    // 一覧に15秒いて同じトークへ戻り、新着1件だけ読む
    static void listReturnOneNew() throws Exception {
        freshService();
        String[][] msgs = {
                {"明日の集合は駅前でお願いします", "0"},
                {"了解です", "0"},
                {"15時でお願いします", "0"}};
        lineScreen("ぼよーん", msgs);
        settle(2000);
        check(spoken().isEmpty(), "list-return-new baseline");
        lineListScreen();
        settle(15000);
        lineScreen("ぼよーん", new String[][]{
                {"明日の集合は駅前でお願いします", "0"},
                {"了解です", "0"},
                {"15時でお願いします", "0"},
                {"新しい発言が届きました", "0"}});
        settle(3000);
        check(spoken().equals(Arrays.asList("新しい発言が届きました")),
                "list-return-new only new read");
    }

    // 「戻る」ボタンをトーク名と取り違えない: 一覧→1つ目→一覧→2つ目で
    // 過去分を読まず、その後の新着は読む
    static void backButtonTitleSwitch() throws Exception {
        freshService();
        lineListScreen();
        settle(2000);
        check(spoken().isEmpty(), "back-button list preview not read");
        lineScreenWithBack("山田さん", new String[][]{
                {"山田さんの過去の発言その一です", "0"},
                {"山田さんの過去の発言その二です", "0"},
                {"山田さんの過去の発言その三です", "0"}});
        settle(3000);
        check(spoken().isEmpty(), "back-button first talk past not read");
        lineListScreen();
        settle(2000);
        check(spoken().isEmpty(), "back-button back to list not read");
        lineScreenWithBack("佐藤さん", new String[][]{
                {"佐藤さんの過去の発言その一です", "0"},
                {"佐藤さんの過去の発言その二です", "0"},
                {"佐藤さんの過去の発言その三です", "0"}});
        settle(3000);
        check(spoken().isEmpty(),
                "back-button second talk past not read (title not 戻る)");
        String diag = diagLog();
        check(diag.contains("トーク名判定変化")
                        && diag.contains("取れた=あり")
                        && diag.contains("文字数=4")
                        && diag.contains("位置Y=70")
                        && diag.contains("前回=別")
                        && diag.contains("既読登録のみ=3件")
                        && diag.contains("未読区切り=なし"),
                "back-button talk title diag line: " + diag);
        check(!diag.contains("佐藤さん") && !diag.contains("山田さん"),
                "back-button diag has no talk title itself");
        check(talkDiagLog().contains("トーク名判定変化")
                        && !normalDiagLog().contains("トーク名判定変化"),
                "back-button talk diag is in separate frame");
        lineScreenWithBack("佐藤さん", new String[][]{
                {"佐藤さんの過去の発言その一です", "0"},
                {"佐藤さんの過去の発言その二です", "0"},
                {"佐藤さんの過去の発言その三です", "0"},
                {"佐藤さんからのその後の新着です", "0"}});
        settle(3000);
        check(spoken().equals(Arrays.asList("佐藤さんからのその後の新着です")),
                "back-button later new message read");
    }

    // 「LINE本文を診断に残す」オフ時、別アプリ画面でLINE発言を
    // 再生（音声フォーカス待ち→再生開始）しても本文が診断に残らない
    static void lineBodyDiagMaskedInOtherApp() throws Exception {
        freshService();
        SharedPreferences.get("auto_read").edit()
                .putBoolean("diag_line_body", false).apply();
        lineScreen("ぼよーん", new String[][]{
                {"過去の発言です", "0"}});
        settle(2000);
        check(spoken().isEmpty(), "diag-mask baseline");
        String secret = "秘密の新着メッセージですこれは診断に残ってはいけません";
        AudioManager.requestResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED;
        lineScreen("ぼよーん", new String[][]{
                {"過去の発言です", "0"},
                {secret, "0"}});
        settle(3000);
        check(spoken().isEmpty(), "diag-mask waiting for audio focus");
        otherApp();
        settle(6000);
        check(spoken().isEmpty(), "diag-mask still waiting in other app");
        AudioManager.requestResult = AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        settle(15000);
        check(countSpoken(secret) == 1, "diag-mask played in other app");
        String diag = diagLog();
        check(diag.contains("再生開始")
                        && diag.contains("音声フォーカス不可"),
                "diag-mask playback diag lines present: " + diag);
        check(diag.contains("[" + secret.length() + "字]"),
                "diag-mask candidate shown as char count only");
        check(!diag.contains(secret)
                        && !diag.contains(secret.substring(0, 20)),
                "diag-mask LINE body not in diag in other app");
    }

    // 「スキャン実行」「既読のみ」は同内容なら診断に繰り返し残さない
    static void diagDedupeScanAndSeenOnly() throws Exception {
        freshService();
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。");
        settle(2000);
        for (int i = 0; i < 3; i++) {
            museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。");
            settle(1000);
        }
        check(spoken().isEmpty(), "diag-dedupe nothing spoken");
        String diag = diagLog();
        check(countOccurrences(diag, " scan スキャン実行") == 1,
                "diag-dedupe scan-executed once: " + diag);
        check(countOccurrences(diag, " scan 既読のみ") == 1,
                "diag-dedupe seen-only once: " + diag);
    }

    // 未読区切りがヘッダー領域内（画面上部）にあっても、区切り以下は読む
    static void unreadDividerNearTop() throws Exception {
        freshService();
        lineScreenWithBack("山田さん", new String[][]{
                {"山田さんの過去の発言です", "0"}});
        settle(2000);
        check(spoken().isEmpty(), "divider-top first talk baseline");
        lineListScreen();
        settle(2000);
        AccessibilityNodeInfo root = node(LINE, "", 0, 0, 1080, 2400);
        root.children.add(descNode(LINE, "戻る", 20, 60, 140, 160));
        root.children.add(node(LINE, "佐藤さん", 150, 70, 700, 150));
        root.children.add(node(LINE, "ここから未読メッセージ", 300, 190, 800, 250));
        root.children.add(node(LINE, "未読の発言その一です", 160, 320, 820, 430));
        root.children.add(node(LINE, "未読の発言その二です", 160, 490, 820, 600));
        AccessibilityService.root = root;
        event(LINE);
        settle(3000);
        check(spoken().equals(Arrays.asList(
                        "未読の発言その一です", "未読の発言その二です")),
                "divider-top unread below divider read");
        String diag = diagLog();
        check(diag.contains("トーク名判定変化")
                        && diag.contains("未読区切り=あり"),
                "divider-top diag shows divider: " + diag);
    }

    // v0.6.11: 文末記号で終わる返信は安定確認を待たず即読み始める
    static void fastStartCompleteSentence() throws Exception {
        freshService();
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。");
        settle(2000);
        check(spoken().isEmpty(), "fast-complete baseline");
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。",
                "新しい返信なのだ。これは十分に長い文章なのだ。");
        settle(200);
        check(spoken().equals(Arrays.asList(
                        "新しい返信なのだ。", "これは十分に長い文章なのだ。")),
                "fast-complete spoken within 200ms: " + spoken());
        check(playDiagLog().contains("再生開始 初出から")
                        && playDiagLog().contains("内訳 前項目待ち")
                        && playDiagLog().contains("合成")
                        && playDiagLog().contains("順序待ち")
                        && playDiagLog().contains("字"),
                "fast-complete play diag keeps elapsed and breakdown: "
                        + playDiagLog());
        check(!playDiagLog().contains("新しい返信"),
                "fast-complete play diag has no body text");
        check(!normalDiagLog().contains("再生開始"),
                "fast-complete playback start not in normal diag");
    }

    // v0.6.11: 途中で読み始めても続きは差分だけを順番に読み、二重読みしない
    static void fastStartStreamingDiff() throws Exception {
        freshService();
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。");
        settle(2000);
        String partial = "これは途中の返信なのだ。まず一つ目を説明するのだ。";
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。",
                partial);
        settle(500);
        check(spoken().equals(Arrays.asList(
                        "これは途中の返信なのだ。", "まず一つ目を説明するのだ。")),
                "fast-stream partial read first: " + spoken());
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。",
                partial + "次に二つ目を説明するのだ。");
        settle(1000);
        check(spoken().equals(Arrays.asList(
                        "これは途中の返信なのだ。", "まず一つ目を説明するのだ。",
                        "次に二つ目を説明するのだ。")),
                "fast-stream continuation diff only, in order: " + spoken());
    }

    // v0.6.15: 文末記号のないブロックも、アイドル時は0.3秒静止で読む
    static void fastStartNonCompleteWaitsBriefly() throws Exception {
        freshService();
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。");
        settle(2000);
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。",
                "これは文末記号のない長い返信の文章なのだ");
        settle(100);
        check(spoken().isEmpty(),
                "fast-noncomplete not spoken immediately: " + spoken());
        settle(500);
        check(countSpoken("これは文末記号のない長い返信の文章なのだ") == 1,
                "fast-noncomplete spoken after 0.3s quiet (idle): " + spoken());
    }

    // v0.6.15: 長い返事が少しずつ伸びても、最初の「、」で読み始め、
    // 全文が欠けも重複もなく順番どおり読まれる
    static void museIdleCommaStreaming() throws Exception {
        freshService();
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。");
        settle(2000);
        check(spoken().isEmpty(), "idle-comma baseline");
        String full = "これは長い返信の最初の部分を説明しているところで、"
                + "次の部分を詳しく説明しているところで、"
                + "最後まで説明したのだ。";
        for (int len = 3; len <= full.length(); len += 3) {
            museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。",
                    full.substring(0, len));
            settle(80);
        }
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。",
                full);
        settle(3000);
        List<String> sp = spoken();
        check(!sp.isEmpty() && sp.get(0).endsWith("、"),
                "idle-comma starts at first comma: " + sp);
        check(String.join("", sp).equals(full),
                "idle-comma full text in order, no dup: " + sp);
    }

    // v0.6.15: 対象外アプリ2つが交互に来ても間引きが効き、
    // Museの再生開始診断（別枠）が残る
    static void diagSkipAlternatingApps() throws Exception {
        freshService();
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。");
        settle(2000);
        for (int i = 0; i < 6; i++) {
            for (String pkg : new String[]{"com.example.a", "com.example.b"}) {
                AccessibilityEvent e = new AccessibilityEvent();
                e.type = AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED;
                e.pkg = pkg;
                service.onAccessibilityEvent(e);
            }
            settle(100);
        }
        check(countOccurrences(normalDiagLog(), "対象外パッケージ") == 2,
                "diag-skip once per app within 60s: " + normalDiagLog());
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。",
                "対象外イベントの後に届いた新しい返信なのだ。");
        settle(2000);
        check(countSpoken("対象外イベントの後に届いた新しい返信なのだ。") == 1,
                "diag-skip later reply read");
        check(playDiagLog().contains("再生開始 初出から"),
                "diag-skip muse play diag remains: " + playDiagLog());
    }

    // v0.6.15: スクロール位置が取れない上方向スクロールでは
    // 「過去を閲覧中」にしない（解除できず黙るのを防ぐ）
    static void lineBrowsingNeedsScrollPosition() throws Exception {
        freshService();
        lineScreen("ぼよーん", new String[][]{
                {"過去の発言です", "0"}});
        settle(3000);
        check(spoken().isEmpty(), "browsing-pos baseline");
        // fromIndex の移動だけで方向は分かるが、toIndex/itemCount/
        // scrollY が無く位置は取れない
        for (int from : new int[]{10, 5}) {
            AccessibilityEvent e = new AccessibilityEvent();
            e.type = AccessibilityEvent.TYPE_VIEW_SCROLLED;
            e.pkg = LINE;
            e.fromIndex = from;
            service.onAccessibilityEvent(e);
        }
        settle(3000); // 過去ログ判定の時間窓（2秒）を過ぎてから新着
        lineScreen("ぼよーん", new String[][]{
                {"過去の発言です", "0"},
                {"位置なしスクロール後の新着です", "0"}});
        settle(3000);
        check(countSpoken("位置なしスクロール後の新着です") == 1,
                "browsing-pos new read without scroll position: " + spoken());
    }

    // v0.6.11: LINE新着も収集待ち短縮で早く読み始める
    static void fastStartLine() throws Exception {
        freshService();
        lineScreen("ぼよーん", new String[][]{
                {"過去の発言です", "0"}});
        settle(2000);
        check(spoken().isEmpty(), "fast-line baseline");
        lineScreen("ぼよーん", new String[][]{
                {"過去の発言です", "0"},
                {"新しい発言です", "0"}});
        settle(700);
        check(spoken().equals(Arrays.asList("新しい発言です")),
                "fast-line spoken within 700ms: " + spoken());
    }


    // 段階表示（上から順）: 後から出た過去分を読まず、その後の新着は読む
    static void stagedTopDown() throws Exception {
        freshService();
        lineListScreen();
        settle(2000);
        lineScreenFixed("山田さん", new String[][]{
                {"過去の発言その一です", "320", "0"},
                {"過去の発言その二です", "490", "0"}});
        settle(600);
        lineScreenFixed("山田さん", new String[][]{
                {"過去の発言その一です", "320", "0"},
                {"過去の発言その二です", "490", "0"},
                {"過去の発言その三です", "660", "0"},
                {"過去の発言その四です", "830", "0"},
                {"過去の発言その五です", "1000", "0"}});
        settle(3000);
        check(spoken().isEmpty(), "staged-top-down past not read: " + spoken());
        lineScreenFixed("山田さん", new String[][]{
                {"過去の発言その一です", "320", "0"},
                {"過去の発言その二です", "490", "0"},
                {"過去の発言その三です", "660", "0"},
                {"過去の発言その四です", "830", "0"},
                {"過去の発言その五です", "1000", "0"},
                {"段階表示の後の新着です", "1170", "0"}});
        settle(3000);
        check(spoken().equals(Arrays.asList("段階表示の後の新着です")),
                "staged-top-down later new read");
    }

    // 段階表示（下から順）: 上の過去分が遅れて出ても読まない
    static void stagedBottomUp() throws Exception {
        freshService();
        lineListScreen();
        settle(2000);
        lineScreenFixed("山田さん", new String[][]{
                {"過去の発言その四です", "830", "0"},
                {"過去の発言その五です", "1000", "0"}});
        settle(600);
        lineScreenFixed("山田さん", new String[][]{
                {"過去の発言その一です", "320", "0"},
                {"過去の発言その二です", "490", "0"},
                {"過去の発言その三です", "660", "0"},
                {"過去の発言その四です", "830", "0"},
                {"過去の発言その五です", "1000", "0"}});
        settle(3000);
        check(spoken().isEmpty(), "staged-bottom-up past not read: " + spoken());
        lineScreenFixed("山田さん", new String[][]{
                {"過去の発言その一です", "320", "0"},
                {"過去の発言その二です", "490", "0"},
                {"過去の発言その三です", "660", "0"},
                {"過去の発言その四です", "830", "0"},
                {"過去の発言その五です", "1000", "0"},
                {"段階表示の後の新着です", "1170", "0"}});
        settle(3000);
        check(spoken().equals(Arrays.asList("段階表示の後の新着です")),
                "staged-bottom-up later new read");
    }

    // 画像だけ遅れて表示されても過去分として読まない
    static void stagedImageLate() throws Exception {
        freshService();
        lineListScreen();
        settle(2000);
        lineScreenFixed("山田さん", new String[][]{
                {"過去の発言その一です", "320", "0"},
                {"過去の発言その二です", "830", "0"}});
        settle(2500);
        lineScreenFixed("山田さん", new String[][]{
                {"過去の発言その一です", "320", "0"},
                {"__IMAGE__", "490", "0"},
                {"過去の発言その二です", "830", "0"}});
        settle(3000);
        check(spoken().isEmpty(), "staged-image-late past image not read: " + spoken());
        lineScreenFixed("山田さん", new String[][]{
                {"過去の発言その一です", "320", "0"},
                {"__IMAGE__", "490", "0"},
                {"過去の発言その二です", "830", "0"},
                {"画像の後の新着です", "1000", "0"}});
        settle(3000);
        check(spoken().equals(Arrays.asList("画像の後の新着です")),
                "staged-image-late later new read");
    }

    // 新着が安定確認待ちの間に自分が返信しても、新着を読む
    static void newThenOwnReply() throws Exception {
        freshService();
        lineScreenFixed("ぼよーん", new String[][]{
                {"過去の発言です", "1500", "0"}});
        settle(3000);
        check(spoken().isEmpty(), "new-own-reply baseline");
        lineScreenFixed("ぼよーん", new String[][]{
                {"過去の発言です", "1500", "0"},
                {"新しい発言が届いているところ", "1670", "0"}});
        settle(100);
        lineScreenFixed("ぼよーん", new String[][]{
                {"過去の発言です", "1500", "0"},
                {"新しい発言が届いているところ", "1670", "0"},
                {"了解、ありがとう", "1840", "1"}});
        settle(3000);
        check(spoken().equals(Arrays.asList("新しい発言が届いているところ")),
                "new-own-reply new read, own not read: " + spoken());
    }

    // 同じトークへ戻り段階表示でも既読短文を読まず、離れている間の新着だけ読む
    static void returnStagedSeenShort() throws Exception {
        freshService();
        lineScreenFixed("ぼよーん", new String[][]{
                {"明日の集合は駅前でお願いします", "1500", "0"},
                {"了解です", "1670", "0"},
                {"15時でお願いします", "1840", "0"}});
        settle(3000);
        check(spoken().isEmpty(), "return-staged baseline");
        lineListScreen();
        settle(15000);
        lineScreenFixed("ぼよーん", new String[][]{
                {"明日の集合は駅前でお願いします", "1500", "0"},
                {"15時でお願いします", "1840", "0"}});
        settle(600);
        lineScreenFixed("ぼよーん", new String[][]{
                {"明日の集合は駅前でお願いします", "1500", "0"},
                {"了解です", "1670", "0"},
                {"15時でお願いします", "1840", "0"},
                {"離れている間の新着です", "2010", "0"}});
        settle(3000);
        check(spoken().equals(Arrays.asList("離れている間の新着です")),
                "return-staged only new while away read: " + spoken());
    }

    // トーク名が取れない場合、一覧→2つ目のトークで過去分を読まない
    static void titleUnavailableSecondTalk() throws Exception {
        freshService();
        lineScreenFixed("山田さん", new String[][]{
                {"山田さんの過去の発言です", "320", "0"}});
        settle(3000);
        check(spoken().isEmpty(), "title-unavailable first talk baseline");
        lineListScreen();
        settle(2000);
        lineScreenFixed(null, new String[][]{
                {"名前なしトークの過去その一です", "320", "0"},
                {"名前なしトークの過去その二です", "490", "0"},
                {"名前なしトークの過去その三です", "660", "0"}});
        settle(3000);
        check(spoken().isEmpty(),
                "title-unavailable second talk past not read: " + spoken());
        lineScreenFixed(null, new String[][]{
                {"名前なしトークの過去その一です", "320", "0"},
                {"名前なしトークの過去その二です", "490", "0"},
                {"名前なしトークの過去その三です", "660", "0"},
                {"名前なしトークの新着です", "830", "0"}});
        settle(3000);
        check(spoken().equals(Arrays.asList("名前なしトークの新着です")),
                "title-unavailable later new read");
    }


    // 離れている間に前にも来た短文が再び届いたら読む（一覧／別アプリ）
    static void repeatWhileAway(boolean viaList) throws Exception {
        freshService();
        lineScreen("ぼよーん", new String[][]{
                {"明日の集合は駅前でお願いします", "0"},
                {"了解です", "0"}});
        settle(3000);
        check(spoken().isEmpty(), "away-repeat baseline viaList=" + viaList);
        if (viaList) {
            lineListScreen();
        } else {
            otherApp();
        }
        settle(20000);
        // 前の「了解です」は画面外。離れている間に新しい「了解です」が
        // 別の直前発言の後に届いた形で同じトークを開く。
        lineScreen("ぼよーん", new String[][]{
                {"明日の集合は駅前でお願いします", "0"},
                {"資料を送りました", "0"},
                {"了解です", "0"}});
        settle(1000);
        check(countSpoken("了解です") == 0,
                "away-repeat held within 2s viaList=" + viaList
                        + ": " + spoken());
        settle(3000);
        check(countSpoken("了解です") == 1,
                "away-repeat read after 2s judge viaList=" + viaList
                        + ": " + spoken());
        check(countSpoken("資料を送りました") == 1,
                "away-repeat prev message read viaList=" + viaList);
    }

    // 未読区切りと下部ボタンがある画面では未読だけ読む
    static void unreadDividerWithButtons() throws Exception {
        freshService();
        lineScreenWithBack("山田さん", new String[][]{
                {"山田さんの過去の発言です", "0"}});
        settle(3000);
        check(spoken().isEmpty(), "divider-buttons first talk baseline");
        lineListScreen();
        settle(2000);
        AccessibilityNodeInfo root = node(LINE, "", 0, 0, 1080, 2400);
        root.children.add(descNode(LINE, "戻る", 20, 60, 140, 160));
        root.children.add(node(LINE, "佐藤さん", 150, 70, 700, 150));
        root.children.add(node(LINE, "ここから未読メッセージ", 300, 320, 800, 390));
        root.children.add(node(LINE, "未読の発言その一です", 160, 490, 820, 600));
        root.children.add(node(LINE, "未読の発言その二です", 160, 660, 820, 770));
        AccessibilityNodeInfo camera =
                descNode(LINE, "カメラ", 40, 2150, 180, 2250);
        camera.className = "android.widget.ImageButton";
        root.children.add(camera);
        AccessibilityNodeInfo voice =
                descNode(LINE, "音声メッセージ", 200, 2150, 340, 2250);
        voice.className = "android.widget.ImageButton";
        root.children.add(voice);
        AccessibilityNodeInfo send =
                descNode(LINE, "送信", 900, 2150, 1040, 2250);
        send.className = "android.widget.Button";
        root.children.add(send);
        AccessibilityService.root = root;
        event(LINE);
        settle(4000);
        check(spoken().equals(Arrays.asList(
                        "未読の発言その一です", "未読の発言その二です")),
                "divider-buttons only unread read: " + spoken());
        String diag = diagLog();
        check(diag.contains("ボタン説明文として除外 カメラ "
                        + "(android.widget.ImageButton)")
                        && diag.contains("ボタン説明文として除外 音声メッセージ "
                                + "(android.widget.ImageButton)"),
                "divider-buttons diag shows excluded buttons: " + diag);
    }

    // Muse返信が少しずつ伸びても文の途中で切れず、全文を順番どおり読む
    static void museStreamingSentenceBoundary() throws Exception {
        freshService();
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。");
        settle(2000);
        check(spoken().isEmpty(), "muse-stream baseline");
        String full = "設定ファイルの読み込み方法を説明するのだ。"
                + "まず場所を確認するのだ。"
                + "次に中身を開いて設定を変えるのだ。";
        for (int len = 2; len <= full.length(); len += 2) {
            museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。",
                    full.substring(0, len));
            settle(80);
        }
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。",
                full);
        settle(2000);
        check(spoken().equals(Arrays.asList(
                        "設定ファイルの読み込み方法を説明するのだ。",
                        "まず場所を確認するのだ。",
                        "次に中身を開いて設定を変えるのだ。")),
                "muse-stream sentences only, in order, no dup: " + spoken());
    }


    // グループ送信者名は読まず、新着の本文だけ読む
    static void groupSenderNameNotRead() throws Exception {
        freshService();
        lineGroupScreen("ぼよーん", new String[][]{
                {"佐藤花子", "グループの過去の発言です"},
                {"鈴木次郎", "もう一つの過去の発言です"}});
        settle(3000);
        check(spoken().isEmpty(), "group-sender baseline: " + spoken());
        lineGroupScreen("ぼよーん", new String[][]{
                {"佐藤花子", "グループの過去の発言です"},
                {"鈴木次郎", "もう一つの過去の発言です"},
                {"佐藤花子", "グループの新しい発言です"}});
        settle(3000);
        // v0.6.23: 名前だけを発言として読まず、本文の前に付けて読む
        check(String.join("", spoken()).equals("佐藤花子、グループの新しい発言です"),
                "group-sender name before body: " + spoken());
        String diag = diagLog();
        // 送信者2人分、各名前につき1回だけ（再スキャンで増えない）
        check(countOccurrences(diag, "送信者名として除外（4字）") == 2,
                "group-sender diag once per name, char count only: " + diag);
        check(!diag.contains("佐藤花子") && !diag.contains("鈴木次郎"),
                "group-sender diag has no sender name itself");
    }

    // 40件履歴を上へスクロールして下へ戻っても何も読まない
    static void historyScrollUpDown(int window, boolean withNames)
            throws Exception {
        freshService();
        int bottomFrom = 40 - window + 1;
        lineHistoryScreen(bottomFrom, 40, withNames);
        settle(3000);
        String tag = "history-" + window + (withNames ? "-names" : "");
        check(spoken().isEmpty(), tag + " baseline: " + spoken());
        int scrollY = 2000;
        scrollEvent(scrollY);
        // 上へ: ウィンドウを window 件ずつずらして最上部まで
        for (int from = bottomFrom - window; ; from -= window) {
            int f = Math.max(1, from);
            scrollY -= 200;
            scrollEvent(scrollY);
            lineHistoryScreen(f, f + window - 1, withNames);
            settle(600);
            check(spoken().isEmpty(),
                    tag + " nothing while scrolling up from=" + f
                            + ": " + spoken());
            if (f == 1) break;
        }
        settle(3000); // 上でしばらく読む
        check(spoken().isEmpty(), tag + " nothing while viewing past");
        // 下へ戻る
        for (int from = 1 + window; ; from += window) {
            int f = Math.min(bottomFrom, from);
            scrollY += 200;
            scrollEvent(scrollY);
            lineHistoryScreen(f, f + window - 1, withNames);
            settle(600);
            check(spoken().isEmpty(),
                    tag + " nothing while scrolling down from=" + f
                            + ": " + spoken());
            if (f == bottomFrom) break;
        }
        settle(3000);
        check(spoken().isEmpty(), tag + " nothing after return to bottom");
    }

    // 上を見ている間に新着2件、戻ったら2件だけ順番どおり読む
    static void newWhileBrowsingPast() throws Exception {
        freshService();
        lineScreenFixed("ぼよーん", new String[][]{
                {"過去の発言その一です", "1500", "0"},
                {"過去の発言その二です", "1670", "0"}});
        settle(3000);
        check(spoken().isEmpty(), "browsing-new baseline");
        scrollEvent(1000);
        scrollEvent(500); // 上方向
        lineScreenFixed("ぼよーん", new String[][]{
                {"ずっと前の発言その一です", "320", "0"},
                {"ずっと前の発言その二です", "490", "0"},
                {"ずっと前の発言その三です", "660", "0"}});
        settle(3000);
        check(spoken().isEmpty(),
                "browsing-new past not read: " + spoken());
        // 下へ戻る。末尾（過去その二）が見え、その下に新着2件。
        scrollEvent(1000);
        lineScreenFixed("ぼよーん", new String[][]{
                {"過去の発言その一です", "1170", "0"},
                {"過去の発言その二です", "1340", "0"},
                {"上を見ている間の新着その一です", "1510", "0"},
                {"上を見ている間の新着その二です", "1680", "0"}});
        settle(4000);
        check(spoken().equals(Arrays.asList(
                        "上を見ている間の新着その一です",
                        "上を見ている間の新着その二です")),
                "browsing-new only two new in order: " + spoken());
    }

    // ボタンクラスが View でもキーボード開閉でボタン名を読まない
    static void keyboardOpenCloseButtons() throws Exception {
        freshService();
        lineKeyboardScreen(false, false);
        settle(3000);
        check(spoken().isEmpty(), "keyboard baseline: " + spoken());
        lineKeyboardScreen(true, false);
        settle(3000);
        check(spoken().isEmpty(),
                "keyboard open buttons not read: " + spoken());
        lineKeyboardScreen(false, false);
        settle(3000);
        check(spoken().isEmpty(),
                "keyboard close buttons not read: " + spoken());
        lineKeyboardScreen(false, true);
        settle(3000);
        check(spoken().equals(
                        Arrays.asList("キーボードを閉じた後の新着です")),
                "keyboard later new read: " + spoken());
    }

    // v0.6.16: 短い返事（20字未満）を一度に表示された場合に1回だけ読む。
    // 語尾で判定しないので口調を選ばない。
    static void museShortReplyOnce() throws Exception {
        String[] replies = {"了解", "うん", "いいと思う", "ええで",
                "終わったぞ", "承知しましたわ", "わかったにゃ",
                "承知したでござる", "Sure, done", "できたよ〜"};
        for (String reply : replies) {
            freshService();
            museChatScreen(new String[][]{
                    {"過去の自分の発言です", "1"},
                    {"過去の返信なのだ。これは既読登録だけされるはずなのだ。", "0"}});
            settle(2000);
            check(spoken().isEmpty(), "short-once baseline: " + reply);
            museChatScreen(new String[][]{
                    {"過去の自分の発言です", "1"},
                    {"過去の返信なのだ。これは既読登録だけされるはずなのだ。", "0"},
                    {"お願いします", "1"},
                    {reply, "0"}});
            settle(300);
            check(spoken().isEmpty(),
                    "short-once waits 0.8s quiet: " + reply + " " + spoken());
            settle(2000);
            check(countSpoken(reply) == 1 && spoken().size() == 1,
                    "short-once read once: " + reply + " " + spoken());
            settle(2000);
            check(countSpoken(reply) == 1,
                    "short-once not re-read: " + reply + " " + spoken());
        }
    }

    // v0.6.16: 短い返事が少しずつ表示される（伸びる）場合も1回だけ読む
    static void museShortReplyGradual() throws Exception {
        String[][] cases = {
                {"了解", "了解です"}, {"うん", "うん、いいよ"},
                {"いいと", "いいと思う"}, {"ええ", "ええで"},
                {"終わっ", "終わったぞ"}, {"承知し", "承知しましたわ"},
                {"わかった", "わかったにゃ"}, {"承知した", "承知したでござる"},
                {"Sure", "Sure, done"}, {"できた", "できたよ〜"}};
        for (String[] c : cases) {
            freshService();
            museChatScreen(new String[][]{
                    {"過去の自分の発言です", "1"},
                    {"過去の返信なのだ。これは既読登録だけされるはずなのだ。", "0"}});
            settle(2000);
            museChatScreen(new String[][]{
                    {"過去の自分の発言です", "1"},
                    {"過去の返信なのだ。これは既読登録だけされるはずなのだ。", "0"},
                    {"お願いします", "1"},
                    {c[0], "0"}});
            settle(300);
            museChatScreen(new String[][]{
                    {"過去の自分の発言です", "1"},
                    {"過去の返信なのだ。これは既読登録だけされるはずなのだ。", "0"},
                    {"お願いします", "1"},
                    {c[1], "0"}});
            settle(300);
            check(spoken().isEmpty(),
                    "short-gradual waits quiet after growth: " + c[1]
                            + " " + spoken());
            settle(2000);
            check(countSpoken(c[1]) == 1 && spoken().size() == 1,
                    "short-gradual read once: " + c[1] + " " + spoken());
        }
    }

    // v0.6.16: 自分の発言の下の作業中表示・ボタン名は読まない
    static void museShortUiNotRead() throws Exception {
        String[] labels = {"考え中", "検索しています", "検索中…",
                "Thinking", "コピー", "再試行"};
        for (String label : labels) {
            freshService();
            museChatScreen(new String[][]{
                    {"過去の自分の発言です", "1"},
                    {"過去の返信なのだ。これは既読登録だけされるはずなのだ。", "0"}});
            settle(2000);
            museChatScreen(new String[][]{
                    {"過去の自分の発言です", "1"},
                    {"過去の返信なのだ。これは既読登録だけされるはずなのだ。", "0"},
                    {"お願いします", "1"},
                    {label, "0"}});
            settle(3000);
            check(spoken().isEmpty(),
                    "short-ui not read: " + label + " " + spoken());
        }
    }

    // v0.6.16: 英語の長い返事は最初の「. 」で読み始め、全文が
    // 欠けも重複もなく順番どおり読まれる
    static void museEnglishLongReply() throws Exception {
        freshService();
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。");
        settle(2000);
        String full = "This is the first sentence of the reply. "
                + "This is the second sentence that follows it. "
                + "And this is the final part of the answer";
        for (int len = 4; len <= full.length(); len += 4) {
            museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。",
                    full.substring(0, len));
            settle(80);
        }
        museScreen("過去の返信なのだ。これは既読登録だけされるはずなのだ。", full);
        settle(4000);
        List<String> sp = spoken();
        check(!sp.isEmpty()
                        && sp.get(0).equals("This is the first sentence of the reply."),
                "english starts at first period: " + sp);
        check(String.join(" ", sp).equals(full),
                "english full text in order, no dup: " + sp);
    }

    /** 入力欄の案内と送信ボタンがあるMuse画面。o=自分、a=返事。 */
    static void museTalk(String... rows) {
        AccessibilityNodeInfo root = node(MUSE, "", 0, 0, 1080, 2400);
        root.children.add(node(MUSE, "Muse", 400, 80, 680, 140));
        int top = 300;
        for (String row : rows) {
            boolean own = row.charAt(0) == 'o';
            root.children.add(node(MUSE, row.substring(1), own ? 450 : 40, top,
                    own ? 1040 : 900, top + 140));
            top += 200;
        }
        root.children.add(node(MUSE, "メッセージを入力", 100, 2250, 800, 2330));
        AccessibilityNodeInfo send = node(MUSE, "送信", 900, 2250, 1000, 2330);
        send.className = "android.widget.Button";
        root.children.add(send);
        AccessibilityService.root = root;
        event(MUSE);
    }

    /** rows の最後に返事を少しずつ伸ばして表示し、読んだ文を返す。 */
    static List<String> museTalkGrow(String full, String... rows) throws Exception {
        String[] r = Arrays.copyOf(rows, rows.length + 1);
        for (int len = 3; ; len += 3) {
            int end = Math.min(full.length(), len);
            r[rows.length] = "a" + full.substring(0, end);
            museTalk(r);
            settle(100);
            if (end == full.length()) break;
        }
        settle(3000);
        List<String> sp = spoken();
        AudioTrack.SPOKEN.clear();
        return sp;
    }

    static String flat(String s) {
        return s.replaceAll("\\s", "");
    }

    // v0.6.17: 短い返事を含む会話。細切れ・読み直し・取りこぼしを見る
    static void museShortConversation() throws Exception {
        String past = "a過去の返信なのだ。これは既読登録だけされるはずなのだ。";
        String ok = "了解なのだ。";
        String next = "了解なのだ。まず設定を開いて、次に読み上げを選ぶのだ。";
        freshService();
        museTalk(past);
        settle(3000);
        museTalk(past, "o進めて");
        settle(2000);
        check(spoken().isEmpty(), "talk own and input hint not read: " + spoken());
        List<String> sp = museTalkGrow(ok, past, "o進めて");
        check(sp.equals(Arrays.asList(ok)), "talk short reply: " + sp);
        sp = museTalkGrow(ok, past, "o進めて", "a" + ok, "o次もお願い");
        check(sp.equals(Arrays.asList(ok)), "talk same reply again: " + sp);
        sp = museTalkGrow(next, past, "o進めて", "a" + ok, "o次もお願い",
                "a" + ok, "o詳しく");
        check(String.join("", sp).equals(next), "talk same opening full: " + sp);
        for (String s : sp) {
            check(s.length() >= 6, "talk not chopped: " + sp);
        }
        museTalk("o次もお願い", "a" + ok, "o詳しく", "a" + next);
        settle(3000);
        museTalk("a" + ok, "o詳しく", "a" + next);
        settle(3000);
        check(spoken().isEmpty(), "talk scrolled off not re-read: " + spoken());
        museTalk("aむかしの話なのだ。", "oうん", "aそうなのだ。", "oへえ",
                "aわかったのだ。", "oはい");
        settle(3000);
        check(spoken().isEmpty(), "talk other conversation not read: " + spoken());

        String list = "直したのは三つなのだ。\n- 先読み合成を入れた\n"
                + "- 読点で読み始める\n- 診断の枠を分けた\n全部通ったのだ。";
        freshService();
        museTalk(past);
        settle(3000);
        sp = museTalkGrow(list, past, "o何を直した？");
        check(flat(String.join("", sp)).equals(flat(list)), "talk list full: " + sp);
        check(sp.size() >= 4, "talk list split by line: " + sp);

        String casual = "了解。設定を変えるなら、まず画面を開いて右上を押してね。次に保存してね。";
        freshService();
        museTalk(past);
        settle(3000);
        sp = museTalkGrow(casual, past, "o変えたい");
        check(String.join("", sp).equals(casual), "talk casual full: " + sp);
        check(sp.size() <= 5, "talk casual not chopped: " + sp);
    }

    /** 送信直後の画面。自分の発言が上に寄り、入力欄に案内文が戻る。 */
    static void museSent(boolean hint, boolean editable, String... rows) {
        museTalk(rows);
        AccessibilityNodeInfo root = AccessibilityService.root;
        root.children.remove(root.children.size() - 2);
        AccessibilityNodeInfo input = node(MUSE, "", 100, 2230, 900, 2330);
        input.editable = editable;
        if (hint) {
            input.children.add(node(MUSE, editable ? "Museに聞く" : "メッセージ",
                    140, 2250, 420, 2310));
        }
        root.children.add(input);
        event(MUSE);
    }

    static void museScroll(int from) {
        AccessibilityEvent e = new AccessibilityEvent();
        e.type = AccessibilityEvent.TYPE_VIEW_SCROLLED;
        e.pkg = MUSE;
        if (from >= 0) {
            e.fromIndex = from;
            e.toIndex = from + 3;
            e.itemCount = 20;
        }
        service.onAccessibilityEvent(e);
    }

    // v0.6.19: 入力欄の案内文を返事と取り違えて読まない。送信のスクロール
    // 直後に画面上部へまとめて出た返事を、過去分として捨てない
    static void museReplyRightAfterSend() throws Exception {
        String past = "a過去の返信なのだ。これは既読登録だけされるはずなのだ。";
        String own = "o長めの文章を送って";
        String reply = "これは長めの返事のテストなのだ。最後まで読めたら成功なのだ。";
        for (boolean editable : new boolean[]{false, true}) {
            for (int direction = 0; direction < 2; direction++) {
                for (String body : new String[]{reply, "はい"}) {
                    String name = editable + "/" + direction + "/" + body.length();
                    freshService();
                    museSent(true, editable, past);
                    settle(2000);
                    museSent(false, editable, past);
                    museScroll(direction == 0 ? -1 : 5);
                    settle(1000);
                    museSent(true, editable, own);
                    museScroll(direction == 0 ? -1 : 4);
                    settle(1200);
                    check(spoken().isEmpty(),
                            "input hint not read " + name + ": " + spoken());
                    museSent(true, editable, own, "a" + body);
                    settle(4000);
                    check(String.join("", spoken()).equals(body),
                            "reply right after send is read " + name + ": " + spoken());
                }
            }
        }
        // 過去へさかのぼって見えた昔の返事は読まず、理由を診断に残す
        AudioTrack.SPOKEN.clear();
        museScroll(5);
        museScroll(3);
        museSent(true, true, "o昔の自分の発言です", "a昔の長い返事なのだ。これは読んではいけないのだ。",
                own, "aはい");
        settle(4000);
        check(spoken().isEmpty(), "old reply not read: " + spoken());
        String skip = SharedPreferences.get("auto_diag").getString("muse_skip_log", "");
        check(skip.contains("過去分(スクロール") && !skip.contains("昔の長い"),
                "skip reason logged without body: " + skip);
    }

    /** 実機どおり、入力中は案内文が消え、送信で戻る画面。下端に合わせて並べる。 */
    static void museLive(boolean typing, String... rows) {
        int shown = Math.min(rows.length, 7);
        museSent(!typing, false, Arrays.copyOfRange(rows, rows.length - shown, rows.length));
    }

    /** 画面だけ進める短い待ち（再生の往復は待たない）。 */
    static void quick(long ms) throws Exception {
        Handler.advance(ms);
        Thread.sleep(3);
    }

    // v0.6.20: 新しく送った発言への返事なら、前に読んだ文と同じ文でも読む
    static void museSameReplyAgain() throws Exception {
        String a = "これは長めの返事のテストなのだ。最後まで読めたら成功なのだ。";
        String b = "もう一度、長めの文章を送るのだ。これで最後の文なのだ。";
        String[][] turns = {{"長い文", a}, {"長い文", b}, {"短い文", "はい"},
                {"長い文", a}, {"短い文", "はい"}, {"長い文", b}, {"長い文", b},
                {"次の文を返して。" + a, a}, {"短い文", "はい"}, {"短い文", "はい"}};
        for (boolean gradual : new boolean[]{false, true}) {
            freshService();
            List<String> rows = new ArrayList<>();
            rows.add("a過去の返信なのだ。これは既読登録だけされるはずなのだ。");
            museLive(false, rows.toArray(new String[0]));
            settle(2000);
            for (int n = 0; n < turns.length; n++) {
                museLive(true, rows.toArray(new String[0]));
                quick(1000);
                rows.add("o" + turns[n][0]);
                museLive(false, rows.toArray(new String[0]));
                quick(1000);
                String full = turns[n][1];
                for (int len = gradual ? 3 : full.length(); ; len += 3) {
                    int end = Math.min(full.length(), len);
                    rows.add("a" + full.substring(0, end));
                    museLive(false, rows.toArray(new String[0]));
                    quick(100);
                    if (end == full.length()) break;
                    rows.remove(rows.size() - 1);
                }
                settle(4000);
                check(String.join("", spoken()).equals(full),
                        "same reply again " + gradual + "/" + n + ": " + spoken());
                AudioTrack.SPOKEN.clear();
            }
            // さかのぼって戻っても、同じ文を読み直さない
            String[] all = rows.toArray(new String[0]);
            for (int end = all.length - 1; end > 7; end -= 2) {
                museScroll(end);
                museLive(false, Arrays.copyOf(all, end));
                quick(400);
            }
            for (int end = 8; end <= all.length; end++) {
                museScroll(end);
                museLive(false, Arrays.copyOf(all, end));
                quick(400);
            }
            settle(4000);
            check(spoken().isEmpty(), "scroll back no reread " + gradual + ": " + spoken());
        }
    }

    // v0.6.20: 返事の枠の中の見出しや短い箇条書きも、上から順に読む
    static void museHeadingsInReply() throws Exception {
        String[] parts = {"おはようなのだ。過去24時間のGmailサマリーなのだ。", "配送",
                "文具店から2件出荷、どちらも宅配便なのだ。", "注文",
                "お店から説明のメールが2通、届いているのだ。", "レシートが1件",
                "セキュリティ通知", "該当なしなのだ。"};
        for (boolean frame : new boolean[]{true, false}) {
            for (int shown = 1; shown <= parts.length; shown += parts.length - 1) {
                freshService();
                AccessibilityNodeInfo empty = node(MUSE, "", 0, 0, 1080, 2400);
                AccessibilityService.root = empty;
                event(MUSE);
                settle(2000);
                for (int count = shown; count <= parts.length; count++) {
                    AccessibilityNodeInfo root = node(MUSE, "", 0, 0, 1080, 2400);
                    AccessibilityNodeInfo box = frame
                            ? node(MUSE, "", 43, 450, 961, 2100) : root;
                    for (int i = 0; i < count; i++) {
                        box.children.add(node(MUSE, parts[i], i % 2 == 1 ? 88 : 128,
                                480 + i * 180, 900, 600 + i * 180));
                    }
                    if (frame) root.children.add(box);
                    root.children.add(node(MUSE, "メッセージ", 185, 2250, 420, 2310));
                    AccessibilityService.root = root;
                    event(MUSE);
                    quick(300);
                }
                for (int i = 0; i < 4; i++) settle(2000);
                check(String.join("", spoken()).equals(String.join("", parts)),
                        "headings in order " + frame + "/" + shown + ": " + spoken());
                AudioTrack.SPOKEN.clear();
            }
        }
    }

    static final int VIEW_TOP = 150;
    static int viewY; // 今のスクロール位置

    /**
     * 画面より長い会話の一部を表示する。rows は「o発言」か「a段落|段落」。
     * hidden なら、見えている枠の中の画面外の段落もノードとして残す
     * （位置は表示範囲で切り取られ、上下が逆転する）。
     */
    static int museView(boolean hidden, boolean typing, int y, String... rows) {
        int end = typing ? 1350 : 2200;
        AccessibilityNodeInfo root = node(MUSE, "", 0, 0, 1080, 2400);
        // v0.6.22: 画面上部の名前は会話に重なって表示され、動かない
        root.children.add(node(MUSE, "ずん", 505, 400, 577, 455));
        int at = 0;
        for (String row : rows) {
            boolean own = row.charAt(0) == 'o';
            String[] parts = row.substring(1).split("\\|");
            int height = 15;
            for (String part : parts) height += 60 * ((part.length() - 1) / 20 + 1) + 45;
            int a = at - y + VIEW_TOP, b = a + height;
            if (b > VIEW_TOP && a < end) {
                AccessibilityNodeInfo box = node(MUSE, "", own ? 400 : 43,
                        Math.max(a, VIEW_TOP), own ? 1036 : 961, Math.min(b, end));
                int top = a + 30;
                for (String part : parts) {
                    int bottom = top + 60 * ((part.length() - 1) / 20 + 1);
                    AccessibilityNodeInfo n = node(MUSE, part, own ? 440 : 88,
                            Math.max(top, VIEW_TOP), own ? 1000 : 940, Math.min(bottom, end));
                    n.visible = bottom > VIEW_TOP && top < end;
                    if (n.visible || hidden) box.children.add(n);
                    top = bottom + 45;
                }
                root.children.add(box);
            }
            at += height + 40;
        }
        if (!typing) root.children.add(node(MUSE, "メッセージ", 185, 2260, 420, 2320));
        if (y != viewY) {
            AccessibilityEvent e = new AccessibilityEvent();
            e.type = AccessibilityEvent.TYPE_VIEW_SCROLLED;
            e.pkg = MUSE;
            e.scrollY = y;
            e.maxScrollY = Math.max(1, at);
            service.onAccessibilityEvent(e);
            viewY = y;
        }
        AccessibilityService.root = root;
        event(MUSE);
        return Math.max(0, at - (end - VIEW_TOP));
    }

    /** to までスクロールする。 */
    static void museSlide(boolean hidden, int to, int step, String... rows) throws Exception {
        while (viewY != to) {
            int next = viewY < to ? Math.min(to, viewY + step) : Math.max(to, viewY - step);
            museView(hidden, false, next, rows);
            quick(200);
        }
    }

    // v0.6.21: 画面に入りきらない長い返事を最後まで、順番どおりに読む
    static void museLongReply() throws Exception {
        String mail = "おはようなのだ。過去24時間のサマリーなのだ。|配送|文具店から2件出荷、どちらも宅配便なのだ。"
                + "|「見本A 限定ノートとペンのセット」伝票番号 0001：https://example.com/a?b=1&c=ja"
                + "|「見本B 十二色の色えんぴつ」伝票番号 0002：https://example.com/a?b=2&c=ja|注文"
                + "|本屋の注文が一部変更になったのだ。在庫の数え間違いで、二冊のうち一冊は来週の発送になるとのこと。"
                + "店から説明のメールが2通、別に発送予定のお知らせも届いているのだ。届け先と支払いの変更は店の側で"
                + "手続きされ、キミの手続きは不要とのことなのだ。詳しくはメールの本文を見てほしいのだ。急ぎの用件は無いのだ。"
                + "|見本の領収書が1件届いているのだ。きのうの分なのだ。|セキュリティ通知|該当なしなのだ。"
                + "|結果メールは、どちらもまだ届いていないのだ。届いたらすぐに知らせるのだ。";
        String want = mail.replaceAll("https?://[!-~]+", "").replace("|", "").replace(" ", "");
        String old = "aさらに前の長い返事なのだ。この文は一度も画面に出していないのだ。|二つ目の段落も、同じように昔の文なのだ。"
                + "|三つ目の段落なのだ。これも読まれてはいけない、昔の文なのだ。|四つ目の段落なのだ。ここまでが昔の返事なのだ。";
        for (boolean hidden : new boolean[]{true, false}) {
            freshService();
            viewY = -1;
            String[] rows = {old, "o前の発言なのだ", old.replace("さらに", "もっと"), "o最初の発言", "a" + mail};
            int end = museView(hidden, false, 0, rows);
            museView(hidden, false, end, rows);
            settle(3000);
            AudioTrack.SPOKEN.clear();
            for (int turn = 0; turn < 2; turn++) {
                String name = (hidden ? "画面外あり" : "画面外なし") + "/" + turn;
                museView(hidden, true, viewY, rows);
                quick(1000);
                rows = Arrays.copyOf(rows, rows.length + 1);
                rows[rows.length - 1] = "oサマリーをもう一回";
                end = museView(hidden, false, viewY, rows);
                museView(hidden, false, end, rows);
                quick(1000);
                int own = end + 2000; // 送った発言が画面の上の方に来る位置
                rows = Arrays.copyOf(rows, rows.length + 1);
                rows[rows.length - 1] = "a" + mail;
                end = museView(hidden, false, Math.min(own, end + 1800), rows);
                quick(1500);
                museSlide(hidden, end, 400, rows);
                for (int i = 0; i < 8; i++) settle(2000);
                check(String.join("", spoken()).replace(" ", "").equals(want),
                        "long reply read to the end " + name + ": " + spoken());
                AudioTrack.SPOKEN.clear();
                museSlide(hidden, 0, 700, rows);
                museSlide(hidden, end, 900, rows);
                settle(3000);
                check(spoken().isEmpty(), "scroll back reads nothing " + name + ": " + spoken());
                AudioTrack.SPOKEN.clear();
            }
        }
    }

    // v0.6.22: 画面上部に固定された名前は読まず、返事の中の短い文字は読む
    static void museFixedName() throws Exception {
        for (boolean frame : new boolean[]{true, false}) {
            freshService();
            for (int step = 0; step < 6; step++) {
                // 会話が上へ動いて、枠の上に名前が重なる
                int y = 900 - step * 120;
                AccessibilityNodeInfo root = node(MUSE, "", 0, 0, 1080, 2400);
                root.children.add(node(MUSE, "前の返事なのだ。これは起動した時から出ている文なのだ。",
                        88, y - 400, 940, y - 280));
                root.children.add(node(MUSE, "数を教えて", 700, y - 200, 1000, y - 140));
                if (step > 1) {
                    AccessibilityNodeInfo box = node(MUSE, "", 43, y, 961, y + 700);
                    AccessibilityNodeInfo in = frame ? box : root;
                    in.children.add(node(MUSE, "在庫の数は次のとおりなのだ。確かめてほしいのだ。",
                            88, y + 30, 940, y + 150));
                    in.children.add(node(MUSE, "えんぴつ", 88, y + 400, 260, y + 460));
                    in.children.add(node(MUSE, "十二本", 450, y + 400, 580, y + 460));
                    in.children.add(node(MUSE, "足りないものがあれば、すぐに教えてほしいのだ。",
                            88, y + 500, 940, y + 620));
                    if (frame) root.children.add(box);
                }
                root.children.add(node(MUSE, "ずん", 505, 400, 577, 455));
                root.children.add(node(MUSE, "メッセージ", 185, 2260, 420, 2320));
                AccessibilityService.root = root;
                event(MUSE);
                settle(2500);
            }
            String said = String.join("", spoken());
            check(!said.contains("ずん"), "fixed name is not read " + frame + ": " + spoken());
            check(said.contains("足りない") && (!frame || said.contains("えんぴつ") && said.contains("十二本")),
                    "short cells in a reply are read " + frame + ": " + spoken());
        }
    }

    // v0.6.22: 向きのわからない速いスクロールでさかのぼっても、昔の返事は読まない
    static void museJumpBack() throws Exception {
        String[] own = {"テスト", "続けて", "はい、だけで答えて"};
        for (int step : new int[]{3, 5, 7}) {
            freshService();
            List<String> rows = new ArrayList<>();
            for (int i = 0; i < 30; i++) {
                rows.add("o" + own[(i * i + i / 3) % 3]);
                rows.add("a昔の返事" + i + "番なのだ。" + (i % 2 == 0 ? "" : "前に届いていた返事で、読まれてはいけないのだ。"));
            }
            int from = rows.size() - 5;
            museRows(rows, from);
            settle(4000);
            rows.add("oテスト");
            museRows(rows, ++from);
            settle(1000);
            rows.add("a新しい返事なのだ。この文だけを読むのだ。");
            museRows(rows, ++from);
            settle(8000);
            String said = String.join("", spoken());
            check(said.equals("新しい返事なのだ。この文だけを読むのだ。"), "new reply before jump " + step + ": " + spoken());
            AudioTrack.SPOKEN.clear();
            while (from > 0) {
                museRows(rows, from = Math.max(0, from - step));
                quick(300);
            }
            settle(3000);
            while (from < rows.size() - 5) {
                museRows(rows, from = Math.min(rows.size() - 5, from + step));
                quick(300);
            }
            settle(8000);
            check(spoken().isEmpty(), "jump back reads nothing " + step + ": " + spoken());
        }
    }

    /** 会話の一部（5行）を、向きのわからないスクロールのあとに表示する。 */
    static void museRows(List<String> rows, int from) {
        if (!museSilent) {
            AccessibilityEvent e = new AccessibilityEvent();
            e.type = AccessibilityEvent.TYPE_VIEW_SCROLLED;
            e.pkg = MUSE;
            service.onAccessibilityEvent(e);
        }
        AccessibilityNodeInfo root = node(MUSE, "", 0, 0, 1080, 2400);
        int y = 200;
        for (String row : rows.subList(from, from + 5)) {
            boolean mine = row.charAt(0) == 'o';
            String text = row.substring(1);
            int bottom = y + 60 * ((text.length() - 1) / 20 + 1);
            AccessibilityNodeInfo box = node(MUSE, "", mine ? 620 : 43, y - 25, mine ? 1036 : 961, bottom + 25);
            box.children.add(node(MUSE, text, mine ? 660 : 88, y, mine ? 1000 : 940, bottom));
            root.children.add(box);
            y = bottom + 60;
        }
        root.children.add(node(MUSE, museInput != null ? museInput : "メッセージ", 185, 2260, 420, 2320));
        AccessibilityService.root = root;
        event(MUSE);
    }

    /**
     * 実機の位置に合わせたLINEグループ画面。rows は {名前, 本文, 引用元の名前}。
     * 名前が空なら同じ人の続き、"自分" なら自分の発言。bar は入力欄の上の
     * 新着表示（無ければ null）。
     */
    static void lineRealGroup(String bar, String react, String[]... rows) {
        AccessibilityNodeInfo root = node(LINE, "", 0, 0, 1080, 2400);
        root.children.add(node(LINE, "集まり(492)", 190, 180, 710, 230));
        int y = 2040;
        for (String[] r : rows) y -= r.length > 2 ? 250 : 160;
        for (String[] r : rows) {
            boolean mine = r[0].equals("自分");
            if (!mine && !r[0].isEmpty()) {
                AccessibilityNodeInfo icon = descNode(LINE, r[0] + "のプロフィール画像", 22, y, 105, y + 83);
                icon.className = "android.widget.ImageView";
                root.children.add(icon);
                root.children.add(node(LINE, r[0], 122, y + 4, 122 + r[0].length() * 30, y + 34));
            }
            int top = y + 50;
            AccessibilityNodeInfo box = descNode(LINE, react, mine ? 560 : 118, top, mine ? 1040 : 840,
                    top + (r.length > 2 ? 190 : 96));
            if (r.length > 2) {
                box.children.add(node(LINE, r[2], 234, top + 25, 430, top + 60));
                box.children.add(node(LINE, "引用された発言なのだ", 234, top + 65, 500, top + 95));
                top += 100;
            }
            AccessibilityNodeInfo body = node(LINE, r[1], mine ? 600 : 154, top + 22, mine ? 1010 : 800, top + 74);
            body.desc = react;
            box.children.add(body);
            root.children.add(box);
            y += r.length > 2 ? 250 : 160;
        }
        if (bar != null) root.children.add(node(LINE, bar, 33, 2115, 430, 2171));
        AccessibilityNodeInfo input = node(LINE, "メッセージを入力", 380, 2236, 850, 2310);
        input.editable = true;
        root.children.add(input);
        AccessibilityService.root = root;
        event(LINE);
    }

    // v0.6.23: グループでは発言者が変わったときだけ、名前を先に読む
    static void lineSpeakerNames() throws Exception {
        freshService();
        String[] old = {"佐藤", "前からある発言です"};
        lineRealGroup(null, "", old);
        settle(4000);
        check(spoken().isEmpty(), "speaker baseline: " + spoken());
        String[][] add = {{"鈴木🌸", "一つ目の発言です"}, {"", "二つ目の発言です"},
                {"佐藤", "返信の発言です", "鈴木🌸"}, {"", "続きの発言です"},
                {"自分", "自分の発言なのだ"}, {"佐藤", "最後の発言です"}};
        List<String[]> rows = new ArrayList<>();
        rows.add(old);
        String[] want = {"鈴木、一つ目の発言です", "二つ目の発言です",
                "佐藤から鈴木へのリプライ。返信の発言です",
                "続きの発言です", "", "最後の発言です"};
        for (int i = 0; i < add.length; i++) {
            AudioTrack.SPOKEN.clear();
            rows.add(add[i]);
            lineRealGroup(null, "", rows.toArray(new String[0][]));
            settle(5000);
            check(String.join("", spoken()).equals(want[i]), "speaker " + i + ": " + spoken());
        }
        check(!diagLog().contains("鈴木") && !diagLog().contains("佐藤"), "speaker names not in diag");
        // 一度に届いても同じ順で、続きには名前を付けない
        freshService();
        lineRealGroup(null, "", old);
        settle(4000);
        lineRealGroup(null, "", old, add[0], add[1], add[2], add[3]);
        settle(20000);
        check(String.join("", spoken()).equals(want[0] + want[1] + want[2] + want[3]), "speaker batch: " + spoken());
    }

    // v0.6.23: 名前が表示されない1対1のトークでは、名前を読まない
    static void lineNoNameInPrivateTalk() throws Exception {
        freshService();
        lineScreen("山田さん", new String[][]{{"前からある発言です", "0"}});
        settle(4000);
        lineScreen("山田さん", new String[][]{{"前からある発言です", "0"}, {"新しい発言です", "0"}});
        settle(5000);
        check(String.join("", spoken()).equals("新しい発言です"), "private talk without name: " + spoken());
    }

    // v0.6.23: 入力欄の上の「名前:本文」は読まず、吹き出しを順番に読む
    static void linePreviewBar() throws Exception {
        freshService();
        String[] old = {"佐藤", "前からある発言です"}, a = {"佐藤", "目まわた"},
                b = {"鈴木", "親はなくても子は育つって言うゆ"};
        lineRealGroup(null, "", old);
        settle(4000);
        for (String bar : new String[]{"鈴木:スタンプ", "鈴木: 親はなくても子は育つって言うゆ", "鈴木が写真を送信しました"}) {
            lineRealGroup(bar, "", old);
            settle(4000);
            check(spoken().isEmpty(), "preview bar not read: " + bar + " " + spoken());
        }
        lineRealGroup("鈴木: 親はなくても子は育つって言うゆ", "", old, a);
        settle(4000);
        lineRealGroup(null, "", old, a, b);
        settle(6000);
        check(String.join("", spoken()).equals("佐藤、目まわた鈴木、親はなくても子は育つって言うゆ"),
                "messages in order under the bar: " + spoken());
    }

    // v0.6.23: リアクション操作の説明文は読まず、短い発言の本文を読む
    static void lineReactionLabel() throws Exception {
        freshService();
        String react = "リアクションのオプションを表示";
        String[] old = {"佐藤", "前からある発言です"};
        lineRealGroup(null, react, old);
        settle(4000);
        check(spoken().isEmpty(), "reaction baseline: " + spoken());
        lineRealGroup(null, react, old, new String[]{"", "目まわた"}, new String[]{"", "リアクションありがとう"});
        settle(8000);
        String said = String.join("", spoken());
        check(said.equals("佐藤、目まわたリアクションありがとう"), "reaction label not read: " + spoken());
    }

    // v0.6.23: 返事を読んでいる途中で一気にさかのぼっても、昔の同じような返事を
    // 今の返事の続きとみなさない（向きが取れる、取れない、逆に届くの3通り）
    static void museFlingBack() throws Exception {
        String test = "これは長めの返事のテストなのだ。途中で細切れにならないかを見るのだ。";
        String[] mail = {"おはようなのだ。過去24時間のサマリーなのだ。", "配送", "「ポーチセット」が一件、出荷されたのだ。届くのは明日の予定なのだ。",
                "注文", "まねきやの注文が取り消しになったのだ。手続きは要らないのだ。", "セキュリティ通知", "該当なしなのだ。"};
        for (int sign : new int[]{1, 0, -1}) {
            freshService();
            List<String> rows = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                rows.add("o長い文");
                rows.add("a" + test);
                rows.add("oテスト");
                rows.add("aはい");
                rows.add("oサマリー送って");
                for (String m : mail) rows.add("a" + m);
                rows.add("a昔の" + i + "回目のお知らせで、読まれてはいけない文なのだ。");
            }
            int n = rows.size();
            museRows(rows, n - 5);
            settle(4000);
            AudioTrack.SPOKEN.clear();
            museInput = "サマリー送って";
            museRows(rows, n - 5);
            settle(500);
            museInput = null;
            rows.add("oサマリー送って");
            museRows(rows, n - 4);
            settle(700);
            String want = "";
            for (String m : mail) {
                rows.add("a" + m);
                want += m;
            }
            rows.add("a今回だけのお知らせなのだ。");
            want += "今回だけのお知らせなのだ。";
            n = rows.size();
            for (int from = n - 9; from <= n - 5; from++) {
                museMove(rows, from, sign);
                quick(400);
            }
            // 読んでいる途中で、重なりが残らないほど速くさかのぼり、戻る
            for (int from = n - 6; from > 0; from -= 7) {
                museMove(rows, from, -sign);
                quick(250);
            }
            settle(3000);
            for (int from = 3; from < n - 5; from += 7) {
                museMove(rows, from, sign);
                quick(250);
            }
            museMove(rows, n - 5, sign);
            settle(60000);
            String said = String.join("", spoken());
            // いつも逆に届くアプリでは、向きがわかるまで読み漏らすことがある
            check(sign < 0 ? !said.contains("昔の") && !said.contains("細切れ") : said.equals(want),
                    "fling back reads only the new reply " + sign + ": " + spoken());
        }
    }

    static String museInput;
    static int museAt = 100_000;

    static void museMove(List<String> rows, int from, int direction) {
        if (direction != 0) {
            AccessibilityEvent e = new AccessibilityEvent();
            e.type = AccessibilityEvent.TYPE_VIEW_SCROLLED;
            e.pkg = MUSE;
            e.scrollY = museAt += direction * 100;
            service.onAccessibilityEvent(e);
            museSilent = true;
        }
        museRows(rows, from);
        museSilent = false;
    }

    static boolean museSilent;

    // ---- v0.6.29: LINEのリプライ・顔文字・絵文字 ----

    /** 吹き出しの枠が部品として渡ってくるか（実機でどちらかは未確認）。 */
    static boolean talkBoxes = false;

    /**
     * 実機の画面（2027-01-02）の位置に合わせたトーク画面。文字の部品は文字の
     * 長さの幅しか無い。rows は {名前, 本文, 引用の名前, 引用の文}。名前が空
     * なら同じ人の続き、"自分" なら自分の発言（右寄せ）。引用の名前が null なら
     * 名前の行が見えない。title が1対1なら名前は出ない。up は上へずらす量。
     */
    static void talk(String title, int up, String[]... rows) {
        AccessibilityNodeInfo root = node(LINE, "", 0, 0, 1080, 2400);
        int y = 2100 + up;
        for (String[] r : rows) y -= height(r);
        for (String[] r : rows) {
            boolean mine = r[0].equals("自分");
            if (!mine && !r[0].isEmpty()) {
                root.children.add(row(descNode(LINE, r[0] + "のプロフィール画像", 22, y, 105, y + 83), "android.widget.ImageView"));
                root.children.add(node(LINE, r[0], 122, y, 122 + r[0].length() * 30, y + 32));
            }
            int top = y + 50;
            boolean quote = r.length > 3;
            int wide = Math.max(width(r[1], 42), quote ? 80 + Math.max(width(r[2], 35), width(r[3], 33)) : 0);
            int left = mine ? 1044 - 76 - wide : 118;
            int bottom = y + height(r) - 10;
            AccessibilityNodeInfo in = root;
            if (talkBoxes) {
                in = node(LINE, "", left, top, left + 76 + wide, bottom);
                in.className = "android.widget.FrameLayout";
                root.children.add(in);
            }
            if (quote) {
                int q = top + 20;
                if (r[2] != null) in.children.add(node(LINE, r[2], left + 116, q, left + 116 + width(r[2], 35), q + 46));
                int lines = r[3].length() > 15 ? 2 : 1;
                in.children.add(node(LINE, r[3], left + 116, q + 48, left + 116 + width(r[3], 33), q + 48 + 42 * lines));
                if (r[3].equals("写真")) in.children.add(row(descNode(LINE, "", left + 400, q, left + 500, q + 90), "android.widget.ImageView"));
                top += 145 + 42 * (lines - 1);
            }
            if (r[1].equals("画像")) {
                // 写真での返信は、文の代わりに大きな画像が付く（実機での形は未確認）
                in.children.add(row(descNode(LINE, "", left + 34, top + 20, left + 334, bottom - 10), "android.widget.ImageView"));
            } else {
                in.children.add(node(LINE, r[1], left + 36, top + 20, left + 36 + width(r[1], 42), bottom - 20));
            }
            root.children.add(node(LINE, "12:16", mine ? left - 70 : left + 90 + wide, bottom - 40,
                    mine ? left - 10 : left + 150 + wide, bottom - 10));
            y += height(r);
        }
        // 画面の外（上）へ出た部品と、見出しの下に隠れた部品は渡さない
        root.children.removeIf(n -> n.bounds.top < 260);
        root.children.add(node(LINE, title, 190, 180, 710, 230));
        AccessibilityNodeInfo input = node(LINE, "メッセージを入力", 380, 2236, 850, 2310);
        input.editable = true;
        root.children.add(input);
        AccessibilityService.root = root;
        event(LINE);
    }

    static AccessibilityNodeInfo row(AccessibilityNodeInfo n, String className) {
        n.className = className;
        return n;
    }

    static int width(String s, int each) {
        return s == null ? 0 : Math.min(s.length() * each, 560);
    }

    static int height(String[] r) {
        int body = r[1].equals("画像") ? 300 : 92 + 50 * (r[1].length() * 42 / 561);
        return 60 + body + (r.length > 3 ? 145 + (r[3].length() > 15 ? 42 : 0) : 0);
    }

    static String said() {
        return String.join("", spoken());
    }

    /** 前の画面を既読にしてから rows を1つずつ足し、読んだ文を比べる。want が空なら読まない。 */
    static void talkSays(String name, String title, String[][] old, String[][] rows, String... want) throws Exception {
        for (boolean boxes : new boolean[]{false, true}) {
            talkBoxes = boxes;
            freshService();
            List<String[]> shown = new ArrayList<>(Arrays.asList(old));
            talk(title, 0, shown.toArray(new String[0][]));
            settle(4000);
            check(spoken().isEmpty(), name + " baseline: " + spoken());
            for (int i = 0; i < rows.length; i++) {
                AudioTrack.SPOKEN.clear();
                shown.add(rows[i]);
                talk(title, 0, shown.toArray(new String[0][]));
                settle(4000);
                check(said().equals(want[i]), name + (boxes ? " (with boxes) " : " ") + i + ": " + spoken());
            }
        }
    }

    static final String GROUP = "集まり(492)";

    // リプライは「誰から誰へ」と本文だけを読み、引用された文は読まない
    static void lineReplies() throws Exception {
        String[][] intro = {{"鈴木", "佐藤", "鈴木から佐藤へのリプライ。"}, {"", "佐藤", "佐藤へのリプライ。"},
                {"鈴木", "", "鈴木からのリプライ。"}, {"", "", "リプライ。"},
                // 長い名前は、読点の所で先に鳴らし始める
                {"とても長い名前の人", "もっと長い名前の人さん", "とても長い名前の人から、もっと長い名前の人さんへのリプライ。"}};
        for (String[] i : intro) {
            check(SelectionReadService.replyIntro(i[0], i[1]).equals(i[2]), "reply intro " + i[2]);
        }
        check(TextPlayer.playUnits(intro[4][2]).get(0).equals("とても長い名前の人から、"), "long reply intro starts early");
        String[][] old = {{"鈴木", "いちごの方が好きです"}, {"佐藤", "前からある発言です"}};
        talkSays("reply", GROUP, old, new String[][]{
                {"佐藤", "はい", "鈴木", "いちごの方が好きです"},       // 短い返信
                {"", "それな", "鈴木", "いちごの方が好きです"},         // 同じ人が続けて返信
                {"", "返信ではない続きです"},
                {"鈴木", "りんごがいいと言ったのは誰ですか", "佐藤", "はい"},
                {"佐藤", "名前が要る発言です"},
                {"高橋🌸", "写真への返信", "佐藤(´・ω・`)", "写真"},
                {"高橋🌸", "スタンプへの返信", "知らない人", "スタンプ"},
                {"高橋🌸", "絵文字への返信", "鈴木", "😊😊"},
                {"高橋🌸", "顔文字への返信", "鈴木", "(^^)"},
                {"高橋🌸", "長い文への返信", "鈴木", "これはとても長い発言で、引用の中では途中で切れて表示されるのだ…"},
                {"高橋🌸", "改行への返信", "鈴木", "買い物\n牛乳\n卵"},
                {"鈴木", "自分で自分に返信", "鈴木", "いちごの方が好きです"},
                {"鈴木", "名前の行が見えない返信", null, "いちごの方が好きです"},
                {"佐藤", "画像", "鈴木", "この店の写真ある？"}},
                "佐藤から鈴木へのリプライ。はい", "佐藤から鈴木へのリプライ。それな", "返信ではない続きです",
                "鈴木から佐藤へのリプライ。りんごがいいと言ったのは誰ですか", "佐藤、名前が要る発言です",
                "高橋から佐藤へのリプライ。写真への返信", "高橋から知らない人へのリプライ。スタンプへの返信",
                "高橋から鈴木へのリプライ。絵文字への返信", "高橋から鈴木へのリプライ。顔文字への返信",
                "高橋から鈴木へのリプライ。長い文への返信", "高橋から鈴木へのリプライ。改行への返信",
                "鈴木から鈴木へのリプライ。自分で自分に返信", "鈴木からのリプライ。名前の行が見えない返信",
                "佐藤から鈴木へのリプライ。画像");
        check(!diagLog().contains("鈴木") && !diagLog().contains("佐藤"), "reply names not in diag");
        check(diagLog().contains("リプライ(相手の名前なし)"), "reply noted in diag: " + normalDiagLog());
        // 1対1のトークでは、送った人の名前が画面に出ないので、相手だけ言う
        talkSays("reply private", "山田さん", new String[][]{{"", "前からある発言です"}}, new String[][]{
                {"", "はい", "田中", "明日は何時に行けばいいですか"}, {"", "返信ではない発言です"},
                {"自分", "うん", "山田さん", "返信ではない発言です"}, {"", "最後の発言です"}},
                "田中へのリプライ。はい", "返信ではない発言です", "", "最後の発言です");
        // 自分のリプライは読まない（短い本文は右端まで届かないので、位置では見分けにくい）
        talkSays("own reply", GROUP, old, new String[][]{
                {"自分", "はい", "鈴木", "いちごの方が好きです"}, {"自分", "長めの自分の返信です、どうでしょうか", "佐藤", "はい"},
                {"佐藤", "自分への返信です", "田中", "はい"}},
                "", "", "佐藤から田中へのリプライ。自分への返信です");
    }

    // 「自分の文章も読む」がオンなら、自分のリプライも相手の名前から読む
    static void lineOwnReplyReadAloud() throws Exception {
        talkBoxes = false;
        freshService();
        SharedPreferences.get("auto_read").edit().putBoolean("muse_auto_read_own", true).apply();
        String[] old = {"鈴木", "前からある発言です"};
        talk(GROUP, 0, old);
        settle(4000);
        talk(GROUP, 0, old, new String[]{"自分", "はい", "鈴木", "前からある発言です"});
        settle(5000);
        check(said().equals("鈴木へのリプライ。はい"), "own reply when reading own: " + spoken());
    }

    // 画面から消えて時間がたった発言の引用も、同じ文の再送とみなして読まない。
    // 引用のせいで、同時に届いた上の新着を読み落とさない。
    static void lineReplyToOldMessage() throws Exception {
        for (boolean boxes : new boolean[]{false, true}) {
            talkBoxes = boxes;
            freshService();
            String longOld = "ずっと前に届いていた、三十文字を超える長めの発言なのだ。今はもう見えない。";
            String[] a = {"鈴木", longOld}, b = {"佐藤", "短い昔の発言"}, c = {"佐藤", "間の発言です"};
            talk(GROUP, 0, a, b);
            settle(4000);
            talk(GROUP, 0, c);
            settle(30000);
            AudioTrack.SPOKEN.clear();
            talk(GROUP, 0, c, new String[]{"高橋", "同時に届いた新しい発言です"}, new String[]{"佐藤", "うん", "鈴木", longOld},
                    new String[]{"鈴木", "そう", "佐藤", "短い昔の発言"});
            settle(15000);
            check(said().equals("高橋、同時に届いた新しい発言です佐藤から鈴木へのリプライ。うん鈴木から佐藤へのリプライ。そう"),
                    "reply to an old message: " + spoken());
        }
    }

    // 似た位置に並ぶだけの、リプライでない発言は「リプライ」と言わない
    static void lineNotReply() throws Exception {
        for (int left : new int[]{200, 234, 260}) {
            talkBoxes = false;
            freshService();
            AccessibilityNodeInfo[] uppers = {
                    node(LINE, "右寄せの自分の長い発言です、画面の左のほうまで届いています", left, 1900, 1000, 2000),
                    node(LINE, "鈴木さんがグループに参加しました、よろしく", left, 1940, 1080 - left, 1980)};
            for (int i = 0; i < uppers.length; i++) {
                freshService();
                talk("山田さん", 0, new String[]{"", "前からある発言です"});
                settle(4000);
                talk("山田さん", 0, new String[]{"", "新しい発言です"});
                AccessibilityService.root.children.add(uppers[i]);
                event(LINE);
                settle(8000);
                check(!said().contains("リプライ") && said().contains("新しい発言です"),
                        "not a reply " + left + "/" + i + ": " + spoken());
            }
        }
    }

    // さかのぼって見える昔のリプライは、戻ったときも含めて読まない
    static void lineReplyHistory() throws Exception {
        for (boolean boxes : new boolean[]{false, true}) {
            talkBoxes = boxes;
            freshService();
            String[][] all = new String[24][];
            String[] who = {"鈴木", "佐藤", "高橋"};
            for (int i = 0; i < all.length; i++) {
                all[i] = i % 2 == 0 ? new String[]{who[i % 3], i % 4 == 0 ? "うん" : "昔の返信その" + i, who[(i + 1) % 3], "昔の発言その" + (i - 1)}
                        : new String[]{who[i % 3], "昔の発言その" + i};
            }
            talk(GROUP, 0, all);
            settle(8000);
            int at = 0;
            for (int step : new int[]{300, 500, 700, 900, -600, -900, -900, 800, 1200, -2000}) {
                scrollEvent(step > 0 ? 50_000 - at : 50_001 - at - step);
                at = Math.max(0, at + step);
                talk(GROUP, at, all);
                settle(3000);
                check(spoken().isEmpty(), "reply history at " + at + ": " + spoken());
            }
            String[][] more = Arrays.copyOf(all, all.length + 1);
            more[all.length] = new String[]{"佐藤", "新しい返信です", "高橋", "昔の発言その5"};
            talk(GROUP, 0, more);
            settle(5000);
            check(said().equals("佐藤から高橋へのリプライ。新しい返信です"), "new reply after history: " + spoken());
        }
    }

    // 顔文字と絵文字は読まない。それだけの発言は名前も読まず、次の人の名前もずれない
    static void lineFacesAndEmoji() throws Exception {
        String[][] old = {{"鈴木", "前からある発言です"}};
        talkSays("faces", GROUP, old, new String[][]{
                {"鈴木", "ありがとう(´・ω・`)😊"}, {"佐藤", "(*´ω｀*)"}, {"鈴木", "助かった❤️また明日ね^^"},
                {"佐藤", "👍👍"}, {"佐藤", "1️⃣2️⃣3️⃣"}, {"佐藤", "（明日）も(3人)で行く(^^)/"}, {"", "m(_ _)m"}, {"", "行ける❓"},
                {"鈴木", "(^o^)", "佐藤", "行ける❓"}, {"鈴木", "行くよ(^o^)", "佐藤", "行ける❓"}, {"佐藤", "（笑）"}},
                "鈴木、ありがとう", "", "助かった また明日ね", "", "", "佐藤、（明日）も(3人)で行く", "", "行ける？",
                "", "鈴木から佐藤へのリプライ。行くよ", "佐藤、（笑）");
        // 同じ顔文字だけの発言が続いても、まとめて届いても、読まない
        talkBoxes = false;
        freshService();
        talk(GROUP, 0, old);
        settle(4000);
        talk(GROUP, 0, old[0], new String[]{"佐藤", "(^^)"}, new String[]{"鈴木", "(^^)"}, new String[]{"佐藤", "最初に読む発言です"},
                new String[]{"鈴木", "(T_T)"}, new String[]{"佐藤", "続けて読む発言です"});
        settle(12000);
        check(said().equals("佐藤、最初に読む発言です続けて読む発言です"), "faces in a batch: " + spoken());
        // 顔文字だけが違う同じ文は、別の発言として両方読む
        AudioTrack.SPOKEN.clear();
        freshService();
        talk(GROUP, 0, old);
        settle(4000);
        String[] x = {"佐藤", "了解です(^^)"}, y = {"佐藤", "了解です(T_T)"};
        talk(GROUP, 0, old[0], x);
        settle(4000);
        talk(GROUP, 0, old[0], x, y);
        settle(4000);
        check(said().equals("佐藤、了解です了解です"), "same words with different faces: " + spoken());
        // 読まなかったことは診断に1回残す。前からあるものは残さない
        for (String face : new String[]{"(>_<)", "(´・ω・`)", "😊"}) {
            freshService();
            String[] past = {"鈴木", "(^^)"}, past2 = {"鈴木", "(*´ω｀*)"};
            talk(GROUP, 0, old[0], past, past2);
            settle(4000);
            check(!diagLog().contains("顔文字・絵文字だけ"), "old faces not noted in diag");
            talk(GROUP, 0, old[0], past, past2, new String[]{"佐藤", face});
            settle(3000);
            check(countOccurrences(normalDiagLog(), "顔文字・絵文字だけのため読まない") == 1 && !normalDiagLog().contains(face),
                    "face only noted once in diag: " + face + "\n" + normalDiagLog());
        }
    }

    // 読み始めまでの時間は、顔文字が無い文と変わらない
    static void lineFaceKeepsSpeed() throws Exception {
        long[] took = new long[2];
        String[] bodies = {"明日の集合は九時です。", "明日の(^^)集合は九時です。"};
        for (int i = 0; i < 2; i++) {
            talkBoxes = false;
            freshService();
            talk(GROUP, 0, new String[]{"鈴木", "前からある発言です"});
            settle(4000);
            long t0 = Handler.nowMs;
            talk(GROUP, 0, new String[]{"鈴木", "前からある発言です"}, new String[]{"鈴木", bodies[i]});
            while (spoken().isEmpty() && Handler.nowMs - t0 < 5000) settle(50);
            took[i] = Handler.nowMs - t0;
        }
        check(took[0] == took[1] && took[0] < 1000, "start time with a face: " + took[0] + "ms / " + took[1] + "ms");
    }

    // Museでは、顔文字も絵文字も今までどおり渡す
    static void museKeepsFaces() throws Exception {
        freshService();
        museScreen("前からある返事なのだ。ここは読まないのだ。");
        settle(3000);
        museScreen("前からある返事なのだ。ここは読まないのだ。", "新しい返事なのだ(^^)😊これは最後まで読むのだ。");
        settle(6000);
        check(said().contains("(^^)😊"), "muse text is unchanged: " + spoken());
    }

    // v0.6.30: 画面の端の丸は、いまの声のキャラの顔。輪だけが読み上げで変わる
    static void readingMarkShowsVoice() throws Exception {
        ReadingMark.last = null;
        freshService();
        ReadingMark mark = ReadingMark.last;
        check(mark != null && mark.character().equals("ずんだもん") && !mark.reading(),
                "mark shows the face of the voice, waiting");
        ReadingMark.CHANGES.clear();
        int loads = FaceIcon.loads;
        museChatScreen(new String[][]{
                {"過去の返信なのだ。これは既読登録だけされるはずなのだ。", "0"}});
        settle(2000);
        museChatScreen(new String[][]{
                {"過去の返信なのだ。これは既読登録だけされるはずなのだ。", "0"},
                {"お願いします", "1"},
                {"できたよ〜", "0"}});
        settle(3000);
        check(countSpoken("できたよ〜") == 1
                        && ReadingMark.CHANGES.equals(Arrays.asList("読み上げ中", "待機")),
                "mark ring follows reading: " + ReadingMark.CHANGES);
        check(FaceIcon.loads == loads, "no picture is loaded while reading");

        SharedPreferences voice = SharedPreferences.get("voice");
        voice.edit().putInt("styleId", 2).apply();
        check(ReadingMark.last == mark && mark.character().equals("四国めたん"),
                "mark follows a changed voice");

        SelectionReadService.setOwnScreenShown(true);
        settle(0);
        loads = FaceIcon.loads;
        voice.edit().putInt("styleId", 3).apply();
        check(FaceIcon.loads == loads, "no mark over our own screens");
        SelectionReadService.setOwnScreenShown(false);
        settle(0);
        check(ReadingMark.last != mark && ReadingMark.last.character().equals("ずんだもん")
                        && !ReadingMark.last.reading(),
                "mark returns with the voice chosen in the app");

        service.onUnbind(null);
        loads = FaceIcon.loads;
        voice.edit().putInt("styleId", 2).apply();
        check(FaceIcon.loads == loads, "stopped service ignores voice changes");
    }

    public static void main(String[] args) throws Exception {
        callTest(15000);
        callTest(40000);
        callTest(120000);
        repeatOffScreen();
        repeatSameContext();
        repeatOnScreen();
        containedReply();
        sameTalkReturn();
        eightAtOnce();
        titleFirst();
        returnAfter20sNoNew();
        scrollUpReturnNoReread();
        listThenFirstTalk();
        listReturnNoNew();
        listReturnOneNew();
        titleAppearsLater();
        backButtonTitleSwitch();
        unreadDividerNearTop();
        lineBodyDiagMaskedInOtherApp();
        diagDedupeScanAndSeenOnly();
        scanBeforeOnDoneKeepsQueue();
        fastStartCompleteSentence();
        fastStartStreamingDiff();
        fastStartNonCompleteWaitsBriefly();
        museIdleCommaStreaming();
        diagSkipAlternatingApps();
        lineBrowsingNeedsScrollPosition();
        fastStartLine();
        stagedTopDown();
        stagedBottomUp();
        stagedImageLate();
        newThenOwnReply();
        returnStagedSeenShort();
        titleUnavailableSecondTalk();
        repeatWhileAway(true);
        repeatWhileAway(false);
        unreadDividerWithButtons();
        museStreamingSentenceBoundary();
        groupSenderNameNotRead();
        historyScrollUpDown(4, false);
        historyScrollUpDown(4, true);
        historyScrollUpDown(9, false);
        historyScrollUpDown(9, true);
        newWhileBrowsingPast();
        keyboardOpenCloseButtons();
        longGrowing();
        museShortReplyOnce();
        museShortReplyGradual();
        museShortUiNotRead();
        museEnglishLongReply();
        museShortConversation();
        museReplyRightAfterSend();
        museSameReplyAgain();
        museHeadingsInReply();
        museLongReply();
        museFixedName();
        museJumpBack();
        museFlingBack();
        lineSpeakerNames();
        lineNoNameInPrivateTalk();
        linePreviewBar();
        lineReactionLabel();
        lineReplies();
        lineOwnReplyReadAloud();
        lineReplyToOldMessage();
        lineNotReply();
        lineReplyHistory();
        lineFacesAndEmoji();
        lineFaceKeepsSpeed();
        museKeepsFaces();
        readingMarkShowsVoice();
        System.out.println("ALL PASS (service)");
    }
}
