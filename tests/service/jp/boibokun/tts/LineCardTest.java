package jp.boibokun.tts;

import static jp.boibokun.tts.LineScreen.*;

import android.accessibilityservice.AccessibilityService;
import android.content.SharedPreferences;
import android.media.AudioTrack;
import android.os.Handler;
import android.view.accessibility.AccessibilityNodeInfo;

/**
 * LINEで、リンクのカード（画像・題名・説明文）と、URLに付く「外部リンク」を
 * 読まないか。ふつうの発言が抜けないか。画面は LineScreen。
 */
public class LineCardTest {
    static final String TITLE = "ベランダで育てるミニトマトの始め方、苗の選び方から水やり、支柱の立て方、とりごろの見分け方まで全部まとめ【保存版】";
    static final String TEXT = "春に植えて夏にたくさん実らせるこつを、写真つきで順番に説明します。土と肥料と日当たりのことも書いています。"
            + "質問は一番下の欄へ。くわしくは https://example.com/about を見てください。";
    static final String URL = "https://example.com/garden/tomato_2027?from=home&page=12";

    static void check(boolean ok, String name, String detail) {
        System.out.println((ok ? "PASS " : "FAIL ") + name + (ok ? "" : " " + detail));
        if (ok) return;
        System.out.println(ServiceTest.diagLog() + "\n" + diag().getString("line_skip_log", ""));
        if (!Boolean.getBoolean("keepGoing")) System.exit(1);
    }

    static void expect(String want, String name) {
        check(said().equals(want), name, "読んだ=" + said() + " 正しい=" + want);
    }

    static String shapeName() {
        return new String[]{"説明文の吹き出し", "文字の吹き出し", "文字だけ", "説明文と文字"}[message] + "・"
                + new String[]{"題名と説明が別", "1つの説明文", "両方"}[card] + "・"
                + new String[]{"画像は届かない", "説明の無い画像", "「画像」"}[image]
                + (replaced ? "・URLは「外部リンク」だけ" : "");
    }

    /** 実機のスクショと同じ並び。お知らせ、URL、カード、リアクション、次の発言。 */
    static void sameAsPhone(boolean word) throws Exception {
        shape(BUBBLE, SPLIT, NO_IMAGE);
        replaced = word;
        boot();
        say("ねこ", "前からある発言です");
        open();
        say("いぬ", "来週の遠足の持ち物を、だれかまとめてくれると助かります");
        say("うさぎ", "水筒と敷物と、あとは帽子があればいいと思う");
        link("たぬき", URL).card(TITLE, TEXT, 368).reacted();
        say("ねこ", "なるほど");
        arrive();
        ServiceTest.settle(9000);
        expect("いぬ、来週の遠足の持ち物を、だれかまとめてくれると助かります|うさぎ、水筒と敷物と、あとは帽子があればいいと思う|ねこ、なるほど",
                "LINEカード 実機と同じ形: カードもURLの説明も読まない " + shapeName());
    }

    /** 届き方の組み合わせ。発言もカードも1つの説明文だと見分けられないので除く（README）。 */
    interface Scene {
        void run() throws Exception;
    }

    static boolean half; // 半分だけ見える場面か
    static int turn;     // 何番目の組み合わせか
    static int scenes;   // 何番目の場面か
    static boolean all;  // 全部の組み合わせを動かすか（引数 all。数分かかる）
    static int part;     // 手分けして動かすときの番号と数
    static int parts = 1;

    /**
     * ふだんは、どの場面も実機の診断に合う2つの形と、ほかの形の8つに1つで動かす。場面ごとに
     * ずらすので、どの形もどこかの場面で通る。
     */
    static void allShapes(Scene scene) throws Exception {
        int nth = 0;
        scenes++;
        for (int n = 0; n < 4 * 3 * 3 * 2; n++) {
            int m = n / 18;
            int c = n / 6 % 3;
            int i = n / 2 % 3;
            boolean word = n % 2 == 1;
            boolean spoken = m == BUBBLE || m == WITH_TEXT;
            if (spoken && (c == MERGED || half && c == BOTH) || !spoken && word
                    || c == MERGED && i != NO_IMAGE) continue;
            boolean phone = m == BUBBLE && c == SPLIT && i == NO_IMAGE;
            if (!all && !phone && (nth++ + scenes) % 8 != 0) continue;
            if (turn++ % parts != part) continue;
            shape(m, c, i);
            replaced = word;
            boot();
            say("ねこ", "前からある発言です");
            open();
            scene.run();
        }
    }

    /** カードの形、URLの書き方、遅れて出るカード。 */
    static void cardForms() throws Exception {
        allShapes(() -> {
            link("たぬき", URL).card(TITLE, TEXT, 368).reacted();
            say("たぬき", "これ");
            arrive();
            ServiceTest.settle(5000);
            expect("たぬき、これ", "LINEカード 直後の短い発言は読む " + shapeName());
        });
        allShapes(() -> {
            link("たぬき", "この話すき\n" + URL).card("土の話", "うまく育つこつ", 368);
            arrive();
            ServiceTest.settle(5000);
            expect("たぬき、この話すき", "LINEカード URLと一緒に書いた本文だけ読む " + shapeName());
        });
        allShapes(() -> {
            LineScreen.Row r = link("たぬき", URL).card(TITLE, TEXT, 520);
            r.cardsHidden = true;
            arrive();
            ServiceTest.settle(1500);
            say("いぬ", "どんな話？");
            arrive();
            ServiceTest.settle(2500);
            r.cardsHidden = false;
            arrive();
            ServiceTest.settle(4000);
            expect("いぬ、どんな話？", "LINEカード 後から出たカード " + shapeName());
        });
        allShapes(() -> {
            link("たぬき", "1つめ " + URL + "\n2つめ " + URL + "&b=1").card(TITLE, TEXT, 368).card("別の題名", "別の説明", 300);
            say("いぬ", "2つもありがとう");
            arrive();
            ServiceTest.settle(6000);
            expect("たぬき、1つめ 2つめ|いぬ、2つもありがとう", "LINEカード 1つの発言にURLが2つ " + shapeName());
        });
        allShapes(() -> {
            link("たぬき", URL).card("文だけのカードの題名", TEXT, 0);
            say("いぬ", "ほう");
            link("うさぎ", URL + "&c=2").card("小さい絵のカード", "説明の文がここに入ります", -150);
            say("いぬ", "ふむ");
            arrive();
            ServiceTest.settle(6000);
            expect("いぬ、ほう|ふむ", "LINEカード 画像が無い・小さい " + shapeName());
        });
    }

    /** 題名しか無いカードと、半分だけ見えているカード。 */
    static void halfShown() throws Exception {
        allShapes(() -> {
            link("たぬき", URL).card("題名しか無いカードです", "", 368);
            say("いぬ", "いいね");
            arrive();
            ServiceTest.settle(5000);
            expect("いぬ、いいね", "LINEカード 題名だけ " + shapeName());
        });
        // 送って出入りする。下から少しずつ出てくる所と、上へ少しずつ消える所
        half = true;
        allShapes(() -> {
            divider = rows.size();
            StringBuilder want = new StringBuilder();
            for (int i = 1; i <= 6; i++) {
                link("たぬき", URL + "&n=" + i).card(i + "番の" + TITLE, i + "番の" + TEXT, 368);
                say("いぬ", "第" + i + "話の感想です");
                want.append(i == 1 ? "いぬ、" : "|").append("第").append(i).append("話の感想です");
            }
            openUnread(1);
            ServiceTest.settle(1000);
            while (scroll < end()) {
                swipe(92);
                pause(120);
            }
            ServiceTest.settle(8000);
            for (int i = 0; i < 12; i++) {
                swipe(-170);
                pause(100);
            }
            for (int i = 0; i < 12; i++) {
                swipe(170);
                pause(100);
            }
            ServiceTest.settle(4000);
            expect(want.toString(), "LINEカード 送って出入りする " + shapeName());
        });
        half = false;
        // ほかのアプリから戻ると、URLは画面の外で、カードから下だけが見える
        for (int cut = 60; cut < 760; cut += all ? 50 : 100) {
            for (int c = 0; c < 4; c++) {
                shape(BUBBLE, c % 2 == 0 ? SPLIT : BOTH, NO_IMAGE);
                replaced = c >= 2;
                boot();
                say("ねこ", "前からある発言です");
                open();
                ServiceTest.otherApp();
                ServiceTest.settle(5000);
                LineScreen.Row r = link("たぬき", URL).card(TITLE, TEXT, 368);
                say("いぬ", "カードの次の発言");
                for (int i = 0; i < 9; i++) say("うさぎ", "その次の発言その" + i + "です。少し長めに書いて、画面の下までうめます");
                layout();
                scroll = r.y + 62 + cut;
                window(LINE);
                post();
                ServiceTest.settle(1500);
                String said = said();
                check(!said.contains("トマト") && !said.contains("春に") && !said.contains("外部")
                        && said.contains("カードの次の発言"), "LINEカード 上が" + cut + "だけ隠れている " + shapeName(), said);
            }
        }
        // 一覧の上にアナウンスの帯が重なっている（最初のスクショ）
        for (int word = 0; word < 2; word++) underNotice(word == 1);
    }

    static void underNotice(boolean word) throws Exception {
        shape(BUBBLE, SPLIT, NO_IMAGE);
        replaced = word;
        boot();
        say("ねこ", "前からある発言です");
        open();
        ServiceTest.otherApp();
        ServiceTest.settle(5000);
        notice = "この集まりの決まりごと";
        LineScreen.Row r = link("たぬき", URL).card(TITLE, TEXT, 368);
        link("いぬ", URL + "&d=3").card("次の題名です", TEXT, 368);
        say("うさぎ", "どちらも見たよ");
        for (int i = 0; i < 6; i++) notice("きつねが参加しました");
        layout();
        scroll = r.y + 62 + 95 + 22 + 290;
        window(LINE);
        post();
        ServiceTest.settle(5000);
        expect("うさぎ、どちらも見たよ", "LINEカード アナウンスの帯の下 " + shapeName());
    }

    /** カードに似た、読むべきもの。 */
    static void notCards() throws Exception {
        allShapes(() -> {
            photo("たぬき", 440);
            say("たぬき", "昨日の空");
            photo("いぬ", 300);
            say("うさぎ", "きれいだね。どこで撮ったの");
            arrive();
            ServiceTest.settle(6000);
            expect("たぬき、画像|昨日の空|いぬ、画像|うさぎ、きれいだね。|どこで撮ったの",
                    "LINEカードではない 写真の次の発言 " + shapeName());
        });
        allShapes(() -> {
            link("たぬき", URL);
            say("たぬき", "これ見て");
            say("たぬき", "すごくいい話だから、時間のあるときに最後まで見てほしい");
            say("いぬ", "見る");
            arrive();
            ServiceTest.settle(6000);
            expect("たぬき、これ見て|すごくいい話だから、時間のあるときに最後まで見てほしい|いぬ、見る",
                    "LINEカードではない カードの出ないURLの次の発言 " + shapeName());
        });
        allShapes(() -> {
            link("たぬき", URL);
            photo("たぬき", 400);
            say("たぬき", "その本の表紙");
            say("いぬ", "ありがとう");
            arrive();
            ServiceTest.settle(6000);
            expect("たぬき、画像|その本の表紙|いぬ、ありがとう",
                    "LINEカードではない URLの次の写真と発言 " + shapeName());
        });
        // URLと関係のない箱（投票など）は、今までどおり
        allShapes(() -> {
            say("いぬ", "投票を作ったよ");
            poll("たぬき", "次に集まる日", "土曜と日曜のどちらがいい");
            arrive();
            ServiceTest.settle(6000);
            expect("いぬ、投票を作ったよ|たぬき、次に集まる日|土曜と日曜のどちらがいい",
                    "LINEカードではない 名前のすぐ下の箱 " + shapeName());
        });
    }

    /**
     * 人が書いた「外部リンク」。後ろに言葉が続けば読む。この5文字だけの発言は、URLだけの
     * 発言と同じ説明文になるかもしれないので読まない（画面の文字として届けば読む）。
     */
    static void people() throws Exception {
        for (int form = 0; form < 3; form++) {
            shape(form == 2 ? BUBBLE_TEXT : BUBBLE, SPLIT, NO_IMAGE);
            replaced = form == 1;
            boot();
            say("ねこ", "前からある発言です");
            open();
            say("いぬ", "外部リンクは開かないでね");
            say("いぬ", "外部リンク");
            link("たぬき", "ここの外部リンクの話 " + URL).card(TITLE, TEXT, 368);
            say("いぬ", "example.comの話だね");
            arrive();
            ServiceTest.settle(7000);
            expect("いぬ、外部リンクは開かないでね|" + (form == 2 ? "外部リンク|" : "")
                    + "たぬき、ここの外部リンクの話|いぬ、example.comの話だね",
                    "LINE 人が書いた「外部リンク」 " + shapeName());
        }
        String[][] names = {{"外部リンク https://a.example/b", ""}, {"外部リンクhttps://a.example/b", ""},
                {"見て 外部リンク https://a.example/b いいよ", "見て いいよ"}, {"https://a.example/b 外部リンク", ""},
                {"外部リンク: https://a.example/b", ""}, {"見て外部リンク https://a.example/b", "見て"},
                {"https://a.example/b 外部リンクなので注意", "外部リンクなので注意"},
                // URLが「外部リンク」に置きかわった形
                {"外部リンク", ""}, {"この話すき 外部リンク", "この話すき"}, {"見て 外部リンク いいよ", "見て いいよ"},
                {"外部リンク 外部リンク", ""}, {"1つめ 外部リンク\n2つめ 外部リンク", "1つめ 2つめ"},
                {"ここの外部リンクの話 外部リンク", "ここの外部リンクの話"}, {"a.exampleの話 外部リンク", "a.exampleの話"},
                {"外部リンクは開かないでね", "外部リンクは開かないでね"}, {"外部リンクなので注意", "外部リンクなので注意"},
                {"見て外部リンク", "見て外部リンク"}, {"「外部リンク」って何", "「外部リンク」って何"}};
        for (String[] n : names) {
            String got = LineCard.dropLinkName(LineCard.restoreUrl(n[0]))
                    .replaceAll("https?://[\\x21-\\x7e]+", " ").replaceAll("\\s+", " ").trim();
            check(got.equals(n[1]), "LINE URLの説明を外す " + n[0], got);
        }
        // 「動画」「写真」などの言葉があっても、URLのある発言は本文を読む
        for (int word = 0; word < 2; word++) {
            shape(BUBBLE, SPLIT, NO_IMAGE);
            replaced = word == 1;
            boot();
            say("ねこ", "前からある発言です");
            open();
            link("たぬき", "この動画すき " + URL).card(TITLE, TEXT, 368);
            link("いぬ", "写真はここ\n" + URL + "&p=1").card("土の話", "うまく育つこつ", 200);
            arrive();
            ServiceTest.settle(6000);
            expect("たぬき、この動画すき|いぬ、写真はここ", "LINE 「動画」「写真」と書いたURLの発言 " + shapeName());
        }
        // 言葉とつながった形。下にカードがあれば本文だけを読み、無ければそのまま読む。
        // カードが後から出ても、画面の外へ出ても、読み直さない
        for (int way = 0; way < 4; way++) {
            shape(BUBBLE, SPLIT, NO_IMAGE);
            replaced = true;
            boot();
            say("ねこ", "前からある発言です");
            open();
            LineScreen.Row r = link("たぬき", "この話を見て" + URL);
            if (way != 1) r.card(TITLE, TEXT, 368);
            r.cardsHidden = way == 2;
            if (way != 3) say("いぬ", "見たよ");
            arrive();
            ServiceTest.settle(4000);
            r.cardsHidden = false;
            arrive();
            ServiceTest.settle(4000);
            for (int i = 0; i < 6; i++) {
                say("うさぎ", "その次の発言その" + i + "です。少し長めに書いて、画面の下までうめます");
                arrive();
                ServiceTest.settle(1500);
            }
            swipe(-300);
            ServiceTest.settle(1500);
            swipe(300);
            ServiceTest.settle(6000);
            String said = said();
            String want = "たぬき、この話を見て" + (way == 1 || way == 2 ? "外部リンク" : "") + (way == 3 ? "" : "|いぬ、見たよ");
            check(said.startsWith(want + "|うさぎ、その次の発言その0") && said.split("この話を見て", -1).length == 2
                    && !said.contains("トマト"), "LINE 「見て外部リンク」 "
                    + new String[]{"カードあり", "カードなし", "カードが後から出る", "次の発言なし"}[way], said);
        }
    }

    /** 自分が送ったURLのカード。「自分の文章も読む」のオンとオフ。 */
    static void ownCards() throws Exception {
        for (int on = 0; on < 2; on++) {
            final boolean own = on == 1;
            allShapes(() -> {
                if (message == TEXT_ONLY) return;
                SharedPreferences.get("auto_read").edit().putBoolean("muse_auto_read_own", own).apply();
                link("", "これ見て " + URL).card("短い題名", TEXT, 368);
                say("いぬ", "見たよ");
                say("", "早いね");
                arrive();
                ServiceTest.settle(6000);
                expect(own ? "これ見て|いぬ、見たよ|早いね" : "いぬ、見たよ",
                        "LINEカード 自分のカード" + (own ? "（自分も読む） " : " ") + shapeName());
            });
        }
    }

    /**
     * 診断とスクショから読み取った形のうち、確かめられていないもの。1つずつ外れても、
     * カードを読まず、発言が抜けないか。
     */
    static void guesses() throws Exception {
        String[] names = {"発言の中の文字も届く", "すき間0", "すき間10", "すき間20", "すき間40", "題名と説明文も説明文で届く",
                "発言の部品が文字の大きさ", "発言の部品が少し内側", "一覧が別の部品", "時刻が言葉で届く", "共有ボタンが別の部品", "名前が届かない", "文字が1.3倍", "文字が1.5倍", "文字が2倍"};
        for (int n = 0; n < names.length * 2; n++) {
            int g = n / 2;
            if (turn++ % parts != part) continue;
            shape(g == 0 ? WITH_TEXT : BUBBLE, SPLIT, NO_IMAGE);
            replaced = n % 2 == 1;
            if (g >= 1 && g <= 4) gap = new int[]{0, 10, 20, 40}[g - 1];
            cardSpoken = g == 5;
            if (g == 6) inset = 37;
            if (g == 7) inset = 12;
            if (g == 8) listType = "ListView";
            nested |= g == 8;
            timeSpoken = g == 9;
            if (g == 10) shareType = "TextView";
            unnamed = g == 11;
            if (g >= 12) font = new float[]{1.3f, 1.5f, 2}[g - 12];
            boot();
            say("ねこ", "前からある発言です");
            open();
            divider = rows.size();
            say("いぬ", "水筒と敷物と、あとは帽子があればいいと思う");
            link("たぬき", URL).card(TITLE, TEXT, 368).reacted();
            say("たぬき", "これ");
            link("うさぎ", "この話すき " + URL).card("土の話", "うまく育つこつ", 200);
            say("うさぎ", "いいよね");
            say("いぬ", "うちの庭です");
            link("たぬき", URL + "&b=2").card("題名しか無いカードです", "", 200);
            say("ねこ", "どれも見たよ");
            openUnread(1);
            ServiceTest.settle(3000);
            while (scroll < end()) {
                swipe(200);
                ServiceTest.settle(600);
            }
            ServiceTest.settle(8000);
            String want = "いぬ、水筒と敷物と、あとは帽子があればいいと思う|たぬき、これ|うさぎ、この話すき|いいよね|いぬ、うちの庭です|ねこ、どれも見たよ";
            expect(unnamed ? want.replaceAll("(いぬ|たぬき|うさぎ|ねこ)、", "") : want,
                    "LINEカード 前提を変える: " + names[g] + (replaced ? "・URLは「外部リンク」だけ" : ""));
        }
    }

    /** 診断に、カードだとわかる行だけが残る。名前・文・URLは残らない。 */
    static void logs() throws Exception {
        for (int word = 0; word < 2; word++) logs(word == 1);
        talkList();
    }

    /** トーク一覧に縦に並ぶ名前と文は、カードではない。記録を埋めず、同じ文の発言も読む。 */
    static void talkList() throws Exception {
        shape(TEXT_ONLY, SPLIT, NO_IMAGE);
        boot();
        say("ねこ", "前からある発言です");
        open();
        title = null;
        rows.clear();
        AccessibilityNodeInfo list = part("FrameLayout", "", "", 0, 0, W, 2400);
        list.children.add(part("TextView", "トーク", "", 60, 70, 300, 150));
        for (int i = 0; i < 5; i++) {
            list.children.add(part("TextView", "集まりその" + i, "", 200, 350 + i * 200, 600, 398 + i * 200));
            list.children.add(part("TextView", "一覧に出ている文その" + i, "", 200, 402 + i * 200, 900, 450 + i * 200));
        }
        AccessibilityService.root = list;
        window(LINE);
        ServiceTest.event(LINE);
        ServiceTest.settle(3000);
        String skip = diag().getString("line_skip_log", "");
        check(said().isEmpty() && !skip.contains("リンクのカード"), "LINEカードではない トーク一覧", said() + "\n" + skip);
        title = "集まり";
        say("ねこ", "前からある発言です");
        say("いぬ", "ひとつ前の発言です");
        divider = rows.size();
        link("たぬき", URL);
        say("たぬき", "一覧に出ている文その2");
        openUnread(divider);
        ServiceTest.settle(6000);
        expect("たぬき、一覧に出ている文その2", "LINEカードではない 一覧に出ていた文と同じ発言");
    }

    static void logs(boolean word) throws Exception {
        sameAsPhone(word);
        String skip = diag().getString("line_skip_log", "");
        check(skip.contains("リンクのカード(縦に続く文) ") && skip.contains("L=0.14 R=0.67")
                && skip.split("\n").length <= 8, "LINEカード 読まなかったことが診断に残る", skip);
        check(skip.contains("URLだけの発言 説明文にURLの文字" + (word ? "なし" : "あり"))
                && !skip.contains("URLの文字" + (word ? "あり" : "なし")),
                "LINEカード 説明文にURLの文字が" + (word ? "無い" : "有る") + "ことが診断に残る", skip);
        for (String own : new String[]{"トマト", "苗", "春", "http", "example", "たぬき", "保存版"}) {
            check(!skip.contains(own) && !diag().getString("line_play_log", "").contains(own),
                    "LINEカードの記録に「" + own + "」が無い", skip);
        }
    }

    public static void main(String[] args) throws Exception {
        // 引数: [場面][-何番目-いくつに分ける] [all]
        String[] way = (args.length > 0 ? args[0] : "").split("-");
        String only = way[0].equals("all") ? "" : way[0];
        all = args.length > 0 && args[args.length - 1].equals("all");
        if (way.length > 2) {
            part = Integer.parseInt(way[1]);
            parts = Integer.parseInt(way[2]);
        }
        if (only.isEmpty() || only.equals("logs")) logs();
        if (only.isEmpty() || only.equals("forms")) cardForms();
        if (only.isEmpty() || only.equals("half")) halfShown();
        if (only.isEmpty() || only.equals("not")) notCards();
        if (only.isEmpty() || only.equals("people")) people();
        if (only.isEmpty() || only.equals("own")) ownCards();
        if (only.isEmpty() || only.equals("guess")) guesses();
        System.out.println("ALL PASS (LINEのカード)");
    }
}
