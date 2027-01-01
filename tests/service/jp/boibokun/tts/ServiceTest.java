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
 */
public class ServiceTest {
    static final String LINE = "jp.naver.line.android";
    static final String MUSE = "com.facebook.aura";
    static SelectionReadService service;

    static void check(boolean ok, String name) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) {
            System.out.println("  spoken=" + AudioTrack.SPOKEN);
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

    static void event(String pkg) {
        AccessibilityEvent e = new AccessibilityEvent();
        e.type = AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED;
        e.pkg = pkg;
        service.onAccessibilityEvent(e);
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
        longGrowing();
        System.out.println("ALL PASS (service)");
    }
}
