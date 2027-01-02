package jp.boibokun.tts;

import static jp.boibokun.tts.LineScreen.*;

import android.content.SharedPreferences;
import android.media.AudioTrack;
import android.os.Handler;

import java.util.ArrayList;
import java.util.List;

/**
 * LINEのリプライが、吹き出し全体の説明文として届くとき（実機 2027-01-02）に、
 * 「誰から誰へのリプライ」と返信の本文だけを読むか。
 *
 * 元の文と本文の間に入る7文字の言葉は、まだわかっていない。どの言葉でも外せるか
 * を、いくつもの言葉で確かめる。名前と文は作り物。
 */
public class LineReplyTextTest {
    static final String[] JOINTS = {"。メッセージ：", "リプライ内容：", "。リプライ: ", "。返信内容は：",
            "、返信の本文：", "。その返信は、", "に対する返信 "};

    static void check(boolean ok, String name, String detail) {
        System.out.println((ok ? "PASS " : "FAIL ") + name + (ok ? "" : " " + detail));
        if (ok) return;
        System.out.println(ServiceTest.diagLog());
        if (!Boolean.getBoolean("keepGoing")) System.exit(1);
    }

    static String text(String to, String original, String joint, String body) {
        return to + "のメッセージへのリプライ。" + to + "の元のメッセージ：" + original + joint + body;
    }

    static String body(LineReplyText r, String to, String original, String joint, String body) {
        LineReplyText.Parts p = r.parse(text(to, original, joint, body));
        return p == null ? "（違う）" : p.to.equals(to) ? p.body : "（名前 " + p.to + "）";
    }

    /** 元の文を2つ見れば、どの言葉でも覚えて、次からは元の文を見ていなくても分ける。 */
    static void learning() {
        for (String joint : JOINTS) {
            LineReplyText r = new LineReplyText();
            String[][] seen = {{"ねこ", "きのうの空は、とてもきれいでした", "ほんとにね"},
                    {"いぬ", "土曜の昼に駅の前で会いましょう", "行けるよ、たぶん"},
                    {"うさぎ", "新しい靴を買ったので見てほしい", "ほんと！？"}};
            for (String[] s : seen) {
                r.see(s[1]);
                r.parse(text(s[0], s[1], joint, s[2]));
            }
            check(r.joint().equals(joint), "LINEリプライ つなぎを覚える「" + joint + "」", r.joint());
            String[][] more = {{"たぬき", "前に見ていない文。「メモ：傘」を忘れずに。", "うん"},
                    {"山田の弟", "写真", "いい写真"}, {"☆★(^^)", "スタンプ", "わらった"},
                    {"きつね", "はい", "はい"}, {"ねこ", "https://example.com/a?b=c", "あとで見る：夜に"},
                    {"ねこ", "一行目 二行目 三行目", "返信も 二行 あるよ。最後は丸。"},
                    {"いぬ", "とても長い元の文なので、途中で省かれて、ここで切れて…", "なるほど"},
                    {"あなた", "自分が書いた文", "ありがとう"}, {"ねこ", "", "元の文が無い"},
                    {"ねこ", "え", "え"}, {"ねこ", "うん", "うんうん"}};
            for (String[] m : more) {
                String got = body(r, m[0], m[1], joint, m[2]);
                check(m[2].equals(got), "LINEリプライ 「" + joint + "」で分ける（" + m[0] + "へ「" + m[2] + "」）", got);
            }
            // 覚えた言葉を次に起動したときに戻す
            LineReplyText next = new LineReplyText();
            next.restore(r.joint());
            check("はじめの返信".equals(body(next, "ねこ", "まだ見ていない元の文", joint, "はじめの返信")),
                    "LINEリプライ 起動した直後も分ける「" + joint + "」", "");
        }
    }

    /** まだ言葉を覚えていない、最初の1件。 */
    static void first() {
        for (String joint : JOINTS) {
            boolean colon = joint.contains("：") || joint.contains(":");
            LineReplyText r = new LineReplyText();
            r.see("きのうの空は、とてもきれいでした");
            String got = body(r, "ねこ", "きのうの空は、とてもきれいでした", joint, "ほんとにね");
            check(got.equals(colon ? "ほんとにね" : (joint + "ほんとにね").trim()),
                    "LINEリプライ 最初の1件（元の文を見ている）「" + joint + "」", got);
            LineReplyText n = new LineReplyText();
            got = body(n, "ねこ", "まだ見ていない、昨日の夜の文", joint, "ほんとにね");
            check(colon ? "ほんとにね".equals(got) : got == null,
                    "LINEリプライ 最初の1件（元の文を見ていない）「" + joint + "」", got);
        }
        // 返信への返信が1組あれば、元の文を見ていなくても、どの言葉でも覚える
        for (String joint : JOINTS) {
            for (int turn = 0; turn < 2; turn++) {
                LineReplyText c = new LineReplyText();
                String up = text("ねこ", "ずっと前の元の文", joint, "裏口から入るとすぐだよ");
                String down = text("いぬ", "裏口から入るとすぐだよ", joint, "ほんと！？");
                c.parse(turn == 0 ? up : down);
                c.parse(turn == 0 ? down : up);
                check(c.joint().equals(joint) && "裏口から入るとすぐだよ".equals(c.parse(up).body)
                        && "ほんと！？".equals(c.parse(down).body), "LINEリプライ 返信への返信から覚える「" + joint + "」", c.joint());
            }
        }
        // LINEの言葉が変わったら、覚え直す
        LineReplyText r = new LineReplyText();
        r.restore("。古い言葉：");
        String[] olds = {"一つめの元の文です", "二つめの元の文です", "三つめの元の文です"};
        for (String o : olds) {
            r.see(o);
            r.parse(text("ねこ", o, "。新しい：", o.substring(0, 2) + "への返事"));
        }
        check(r.joint().equals("。新しい："), "LINEリプライ 言葉が変わったら覚え直す", r.joint());
        // 書き出しが同じ返信が続いても、本文の頭まで言葉に入れない
        LineReplyText s = new LineReplyText();
        String[] bodies = {"そうだね、行こう", "そうだね、やめよう", "そうだね、明日にしよう", "わかった", "まだ寝てた"};
        for (int i = 0; i < bodies.length; i++) {
            s.see(i + "番めの元の文です");
            s.parse(text("ねこ", i + "番めの元の文です", "。その返信は、", bodies[i]));
        }
        check(s.joint().equals("。その返信は、"), "LINEリプライ 同じ書き出しの本文を巻きこまない", s.joint());
    }

    /**
     * 診断からわかるのは、元の文のほかに7文字多いことだけ。その一部が本文の後ろに
     * あっても、元の文は読まず、本文は全部読む。
     */
    static void splitWords() {
        for (String[] words : new String[][]{{"。返信は「", "」です"}, {"返信内容：", "。完"}, {"", "という返信です"}}) {
            LineReplyText r = new LineReplyText();
            String[] originals = {"一つめの元の文です", "二つめの元の文です", "三つめの元の文です"};
            String[] bodies = {"そうだね", "行けるよ、たぶん", "ほんと！？"};
            for (int i = 0; i < 3; i++) {
                r.see(originals[i]);
                r.parse(text("ねこ", originals[i], words[0], bodies[i] + words[1]));
            }
            for (int i = 0; i < 3; i++) {
                String got = body(r, "ねこ", originals[i], words[0], bodies[i] + words[1]);
                check(got != null && got.equals(bodies[i] + words[1]),
                        "LINEリプライ 前提を変える: 本文の後ろにも決まり文句「" + words[0] + "…" + words[1] + "」", got);
            }
            String got = body(r, "ねこ", "まだ見ていない文です", words[0], "なるほど" + words[1]);
            check(got == null || got.startsWith("なるほど"),
                    "LINEリプライ 前提を変える: 見ていない元の文は読まない「" + words[0] + "…" + words[1] + "」", got);
        }
    }

    /** リプライではない文。 */
    static void notReplies() {
        LineReplyText r = new LineReplyText();
        for (String t : new String[]{"ねこのメッセージへのリプライ。まだ返してないの？", "昨日の、ねこのメッセージへのリプライ、読んだ？",
                "ねこのメッセージへのリプライ。いぬの元のメッセージ：ちがう人", "リプライ", "元のメッセージ：なし"}) {
            check(r.parse(t) == null && !LineReplyText.isReply(t), "LINEリプライではない文「" + t + "」", "");
        }
    }

    /** 実機のスクショと同じ並び（名前、元の文、続けて返信した人）。 */
    static void onScreen() throws Exception {
        for (String joint : JOINTS) {
            for (int seen = 0; seen < 2; seen++) {
                shape(BUBBLE, SPLIT, NO_IMAGE);
                boot();
                say("ねこ", "前からある発言です");
                open();
                if (seen == 1) SharedPreferences.get("auto_read").edit().putString("line_reply_joint", joint).apply();
                if (seen == 1) restart();
                reply("ねこ", "くま", "ずっと前の、画面に出ていない元の文です", joint, "傘は持っていったほうがいいね");
                say("ねこ", "駅前の店は昼に混むので、十一時ごろに集まるのがよさそう");
                reply("くま", "ねこ", "駅前の店は昼に混むので、十一時ごろに集まるのがよさそう", joint, "裏通りの店なら、いつでも座れるみたいだよ");
                reply("青い鳥・北の窓の家", "ねこ", "傘は持っていったほうがいいね", joint, "ほんと！？");
                say("青い鳥・北の窓の家", "改札の前で待ってるね");
                reply("青い鳥・北の窓の家", "くま", "裏通りの店なら、いつでも座れるみたいだよ", joint, "二階の窓側がおすすめです");
                arrive();
                ServiceTest.settle(9000);
                String said = said().replace("。|", "。");
                String want = "ねこからくまへのリプライ。傘は持っていったほうがいいね"
                        + "|駅前の店は昼に混むので、十一時ごろに集まるのがよさそう|くまからねこへのリプライ。裏通りの店なら、いつでも座れるみたいだよ"
                        + "|青い鳥 北の窓の家から、ねこへのリプライ。ほんと！？|改札の前で待ってるね"
                        + "|青い鳥 北の窓の家から、くまへのリプライ。二階の窓側がおすすめです";
                check(said.equals(want), "LINEリプライ 実機と同じ並び「" + joint + "」" + (seen == 1 ? "覚えた後" : "初めて"),
                        "\n  読んだ=" + said + "\n  正しい=" + want);
            }
        }
    }

    /** サービスを起動し直す。覚えた言葉は設定に残る。 */
    static void restart() throws Exception {
        Handler.clearAll();
        ServiceTest.service = new SelectionReadService();
        ServiceTest.service.onServiceConnected();
        ServiceTest.settle(100);
        post();
        ServiceTest.settle(6000);
        AudioTrack.SPOKEN.clear();
    }

    /** リプライとURL・カード・写真・短い本文・自分の返信が混ざる画面。 */
    static void mixed() throws Exception {
        for (int way = 0; way < 4; way++) {
            final int message = way < 2 ? BUBBLE : WITH_TEXT;
            final boolean word = way % 2 == 1;
            mixed(message, word);
        }
    }

    static void mixed(int message, boolean word) throws Exception {
        String joint = JOINTS[0];
        List<Object[]> scenes = new ArrayList<>();
        scenes.add(new Object[]{"本文にURLとカード", (LineCardTest.Scene) () -> {
            reply("ねこ", "いぬ", "おすすめの話ある？", joint, "これ https://example.com/w").card(LineCardTest.TITLE, LineCardTest.TEXT, 368);
            say("いぬ", "ありがとう");
        }, "ねこからいぬへのリプライ。これ|いぬ、ありがとう"});
        scenes.add(new Object[]{"元の文がURLで、その上にカード", (LineCardTest.Scene) () -> {
            link("いぬ", LineCardTest.URL).card(LineCardTest.TITLE, LineCardTest.TEXT, 368).reacted();
            reply("ねこ", "いぬ", LineCardTest.URL, joint, "見たよ");
            LineScreen.Row r = reply("うさぎ", "いぬ", LineCardTest.URL, joint, "私も");
            r.spoken = text("いぬ", LineCardTest.URL, joint, "私も"); // 元の文だけ、URLのまま
        }, "ねこからいぬへのリプライ。見たよ|うさぎからいぬへのリプライ。私も"});
        scenes.add(new Object[]{"本文がURLだけで、下にカード", (LineCardTest.Scene) () -> {
            say("いぬ", "その話の続きはどこにあるの？");
            arrive();
            ServiceTest.settle(3000);
            reply("ねこ", "いぬ", "その話の続きはどこにあるの？", joint, LineCardTest.URL).card(LineCardTest.TITLE, LineCardTest.TEXT, 368);
            say("いぬ", "ありがとう");
            reply("うさぎ", "ねこ", LineCardTest.URL, joint, "この話すき https://example.com/w").card("土の話", "うまく育つこつ", 200);
            reply("うさぎ", "いぬ", "ありがとう", joint, "https://example.com/v");
        }, "いぬ、その話の続きはどこにあるの？|ありがとう|うさぎからねこへのリプライ。この話すき"});
        scenes.add(new Object[]{"元が写真とスタンプ", (LineCardTest.Scene) () -> {
            photo("いぬ", 300);
            reply("ねこ", "いぬ", "写真", joint, "いい色");
            reply("うさぎ", "いぬ", "スタンプを送信しました", joint, "かわいい");
        }, "いぬ、画像|ねこからいぬへのリプライ。いい色|うさぎからいぬへのリプライ。かわいい"});
        scenes.add(new Object[]{"短い本文と、同じ本文の続き", (LineCardTest.Scene) () -> {
            reply("ねこ", "いぬ", "行く？", joint, "はい");
            reply("うさぎ", "いぬ", "行く？", joint, "はい");
            say("ねこ", "はい");
            reply("ねこ", "うさぎ", "はい", joint, "はい！");
        }, "ねこからいぬへのリプライ。はい|うさぎからいぬへのリプライ。はい|ねこ、はい|ねこからうさぎへのリプライ。はい！"});
        scenes.add(new Object[]{"自分の返信と、自分への返信", (LineCardTest.Scene) () -> {
            say("いぬ", "みんな元気？");
            reply("", "いぬ", "みんな元気？", joint, "元気だよ、ありがとう");
            reply("いぬ", "自分の名前", "元気だよ、ありがとう", joint, "よかった");
            reply("ねこ", "ねこ", "前からある発言です", joint, "自分で返すけど");
        }, "いぬ、みんな元気？|いぬから自分の名前へのリプライ。よかった|ねこからねこへのリプライ。自分で返すけど"});
        scenes.add(new Object[]{"記号だけ・顔文字だけの本文", (LineCardTest.Scene) () -> {
            reply("ねこ", "いぬ", "どう？", joint, "(^^)");
            reply("うさぎ", "いぬ", "どう？", joint, "！！");
            say("いぬ", "そうか");
        }, "いぬ、そうか"});
        scenes.add(new Object[]{"人が書いた似た文", (LineCardTest.Scene) () -> {
            say("いぬ", "ねこのメッセージへのリプライ。まだ返してないの？");
            say("ねこ", "元のメッセージ：どれのこと");
        }, "いぬ、ねこのメッセージへのリプライ。まだ返してないの？|ねこ、元のメッセージ：どれのこと"});
        for (Object[] scene : scenes) {
            shape(message, SPLIT, NO_IMAGE);
            replaced = word;
            boot();
            SharedPreferences.get("auto_read").edit().putString("line_reply_joint", joint).apply();
            say("ねこ", "前からある発言です");
            restart();
            open();
            ((LineCardTest.Scene) scene[1]).run();
            arrive();
            ServiceTest.settle(7000);
            String said = said().replace("リプライ。|", "リプライ。");
            check(said.equals(scene[2]), "LINEリプライ " + scene[0] + (message == WITH_TEXT ? "・説明文と文字" : "")
                    + (word ? "・URLは「外部リンク」だけ" : ""), "読んだ=" + said);
        }
    }

    /** 診断には、つなぎの言葉だけが残り、名前と文は残らない。 */
    static void logs() throws Exception {
        shape(BUBBLE, SPLIT, NO_IMAGE);
        boot();
        say("ねこ", "前からある発言です");
        open();
        say("いぬ", "いちごの方が好きです");
        reply("ねこ", "いぬ", "いちごの方が好きです", JOINTS[1], "みかんもいいよ");
        say("いぬ", "ぶどうも捨てがたい");
        reply("うさぎ", "いぬ", "ぶどうも捨てがたい", JOINTS[1], "わかる");
        arrive();
        ServiceTest.settle(7000);
        String play = diag().getString("line_play_log", "");
        check(play.contains("リプライ(相手の名前あり) つなぎ「" + JOINTS[1] + "」"),
                "LINEリプライ つなぎの言葉が診断に残る", play);
        for (String word : new String[]{"ねこ", "いぬ", "うさぎ", "いちご", "みかん", "ぶどう", "わかる"}) {
            check(!play.contains(word) && !diag().getString("line_skip_log", "").contains(word),
                    "LINEリプライの記録に「" + word + "」が無い", play);
        }
        check(JOINTS[1].equals(SharedPreferences.get("auto_read").getString("line_reply_joint", "")),
                "LINEリプライ 覚えた言葉が次の起動まで残る", "");
    }

    public static void main(String[] args) throws Exception {
        String only = args.length > 0 ? args[0] : "";
        if (only.isEmpty() || only.equals("text")) {
            learning();
            first();
            notReplies();
            splitWords();
        }
        if (only.isEmpty() || only.equals("screen")) onScreen();
        if (only.isEmpty() || only.equals("mixed")) mixed();
        if (only.isEmpty() || only.equals("logs")) logs();
        System.out.println("ALL PASS (LINEのリプライの説明文)");
    }
}
