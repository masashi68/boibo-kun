package jp.boibokun.tts;

import android.content.Context;
import android.content.res.AssetManager;
import android.system.Os;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

import jp.hiroshiba.voicevoxcore.blocking.OpenJtalk;
import jp.hiroshiba.voicevoxcore.blocking.Synthesizer;

/** 読み方の辞書。表は本物（assets/yomi）、CORE と Android は代わりを使う。 */
public class YomiTest {
    private static int count;

    static void check(boolean ok, String name) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) System.exit(1);
        count++;
    }

    static void same(Object expected, Object actual, String name) {
        check(String.valueOf(expected).equals(String.valueOf(actual)),
                name + (String.valueOf(expected).equals(String.valueOf(actual)) ? ""
                        : ": 期待「" + expected + "」 実際「" + actual + "」"));
    }

    private static File assets;
    private static Yomi yomi;

    static Reader read(String name) throws IOException {
        return new InputStreamReader(new FileInputStream(
                new File(assets, "yomi/" + name)), StandardCharsets.UTF_8);
    }

    static String prepare(String text, String... own) {
        return yomi.prepare(text, new WordFinder(Arrays.asList(own)), true,
                w -> "<" + w + ">");
    }

    static void fix(String text, String expected, String... own) {
        same(expected, prepare(text, own), "「" + text + "」");
    }

    public static void main(String[] args) throws Exception {
        assets = new File(args[0]);
        yomi = new Yomi(read("english.tsv"), read("fixes.tsv"));
        english();
        japanese();
        numbers();
        ownWords();
        kana();
        readings();
        store();
        dict();
        model();
        System.out.println("ALL PASS (yomi " + count + ")");
    }

    private static void english() {
        fix("GitHubにpushしておいたよ。", "ギットハブにプッシュしておいたよ。");
        fix("今日は Claude を使う", "今日はクロードを使う");
        fix("error logを見た", "エラーログを見た");
        fix("AIとURLとhtml", "AIとURLとhtml");
        fix("ＬＩＮＥとＧｉｔＨｕｂ", "ラインとギットハブ");
        fix("zundamonzを使う", "<zundamonz>を使う");
        fix("readJSONFile", "リードジェイソンファイル");
        fix("review-fixesに入れた", "レビューフィクシーズに入れた");
        fix("MAP-Eの回線", "MAP-Eの回線");
        fix("Wi-Fiが切れた", "ワイファイが切れた");
        fix("Thank you very much", "サンキューベリーマッチ");
        fix("I don't know", "Iドントノウ");
        fix("the endとthe box", "ジエンドとザボックス");
        fix("a penとプランa", "アペンとプランa");
        fix("XYZWを見る", "XYZWを見る");
        fix("No.1です", "No.1です");
        fix("qkzとab", "qkzとab");
        fix("aaaaaaaaaaaaaaaaaaaaaaaaa", "aaaaaaaaaaaaaaaaaaaaaaaaa");
        fix("それなw", "それな、わら");
        fix("面白いｗｗｗまた明日", "面白い、わら、また明日");
        fix("5wの電球", "5wの電球");
        same("GitHubに push した3ケン", yomi.prepare("GitHubに push した3件",
                WordFinder.NONE, false, null), "英単語の切り替えがオフなら英字に触らない");
        same("ギットハブとzundamonz", yomi.prepare("GitHubとzundamonz",
                WordFinder.NONE, true, null), "推測が使えなくても、表にある単語は読む");
        fix("今日は雨です。\n明日は晴れ", "今日は雨です。\n明日は晴れ");
        fix("", "");
        fix("😀と\uD83D", "😀と\uD83D");
    }

    private static void japanese() {
        fix("何でもいいよ。何で？", "なんでもいいよ。なんで？");
        fix("如何ですか、幾何でした", "如何ですか、幾何でした");
        fix("お腹が空いた。席が空く", "お腹がすいた。席があく");
        fix("偏差値は五十、値は五", "偏差値は五十、アタイは五");
        fix("賠償額に加え、額に汗", "賠償額に加え、ひたいに汗");
        fix("年表にまとめ、表にまとめる", "年表にまとめ、ヒョウにまとめる");
        fix("次の表情", "次の表情");
        fix("青山龍星の声、小夜/SAYOの声", "アオヤマリュウセイの声、サヨの声");
        fix("液体中に、体中に", "液体中に、からだじゅうに");
    }

    private static void numbers() {
        fix("3件と13件と４３件と30件", "3ケンと13ケンと４３ケンと30件");
        fix("10:30に集合、9:05発", "10時30分に集合、9時5分発");
        fix("18:00から", "18時から");
        fix("16:10と1:2と10:30:15", "16:10と1:2と10:30:15");
        fix("2027/1/5と2027-01-05", "2027年1月5日と2027年1月5日");
        fix("2027/13/5と12027/1/5", "2027/13/5と12027/1/5");
        fix("残り5GB、512MBです", "残り5ギガバイト、512メガバイトです");
        fix("$1,200.50です", "1,200.50ドルです");
        fix("$5k", "$5k");
        fix("v0.6.27です", "v0.6.27です");
    }

    private static void ownWords() {
        fix("FGNETCHECKとｆｇｎｅｔｃｈｅｃｋ", "FGNetCheckとFGNetCheck", "FGNetCheck");
        fix("AIとMAIL", "AIとメール", "ai".toUpperCase());
        fix("RAINのAI君", "レインのAI君", "AI");
        fix("claude codeを使う", "Claude Codeを使う", "Claude Code");
        fix("何でもと何で", "何でもとなんで", "何でも");
        fix("3件と3件目", "3件と3ケン目", "3件と");
        fix("何で買う", "何で買う", "で買");
        same("東京都", new WordFinder(Arrays.asList("東京", "東京都", "京都"))
                .at("東京都庁", 0), "長い言葉を先に当てる");
        same(null, new WordFinder(Collections.singletonList("3")).at("13", 1),
                "数字の途中には当てない");
    }

    private static void kana() {
        same("シノノメ", YomiKana.clean(" しののめ　"), "ひらがなをカタカナにする");
        same("ガギハナジズオ", YomiKana.clean("ｶﾞｷﾞはなぢづを"), "半角カナと同じ音の字をそろえる");
        same("トーキョー", YomiKana.clean("と-きょ〜"), "のばす音の書き方をそろえる");
        for (String ok : new String[]{"シノノメ", "ヴァイオリン", "クヮ", "アッ", "ンゴロ",
                "キャット", "トゥデイ"}) {
            same(null, YomiKana.error(ok), "使える読み " + ok);
        }
        for (String bad : new String[]{"", "東", "ABC", "ーア", "ャア", "ッア", "アャョ",
                "アッッ", "アッャ", "ヌヮ", "😀", "ア。",
                String.join("", Collections.nCopies(51, "ア"))}) {
            check(YomiKana.error(bad) != null, "使えない読み「" + bad + "」を断る");
        }
        check(YomiKana.error("カAP").contains("「A」"), "使えない文字を名指しする");
        for (String bad : new String[]{"", "。", "　", "😀", "「」"}) {
            check(YomiKana.surfaceError(YomiKana.cleanSurface(bad)) != null,
                    "使えない言葉「" + bad + "」を断る");
        }
        same("東 雲", YomiKana.cleanSurface("　東\n雲\t"), "言葉の前後の空白と改行を除く");
        same("[シャ, ッ, キ, ン, ー]", YomiKana.moras("シャッキンー"), "拍の数え方");
        same("[ク, ォ, ー, ツ]", YomiKana.moras("クォーツ"), "拍の数え方は CORE と同じ");
        same("トーキョー", YomiKana.stretched("トウキョウ"), "のばす音をすすめる");
        same("ケータイ", YomiKana.stretched("ケイタイ"), "のばす音をすすめる（エイ）");
        same(null, YomiKana.stretched("シノノメ"), "のばす所が無ければすすめない");
        same(null, YomiKana.stretched("イノウェ"), "小さい字の前は変えない");
        same("ズ'ンダモンデ_ス", YomiKana.sample("ズンダモン", 1), "試し読み: 1つ目で下がる");
        same("ズンダモンデ'_ス", YomiKana.sample("ズンダモン", 0), "試し読み: 下がらない");
        same("トオキョ'オデ_ス", YomiKana.sample("トーキョー", 3), "試し読み: 「ー」は前の音");
        same("ンンアアデ'_ス", YomiKana.sample("ンーアー", 0), "試し読み: 「ン」をのばす");
        boolean[][] high = {{false, true, true}, {true, false, false}, {false, true, false}};
        for (int a = 0; a < 3; a++) {
            for (int i = 0; i < 3; i++) {
                check(YomiKana.high(i, a) == high[a][i], "高く読む拍 " + a + "-" + i);
            }
        }
    }

    private static UserWords.Word word(String s, String k, int a, boolean strong) {
        return new UserWords.Word(s, k, a, strong);
    }

    private static String list(UserWords w) {
        StringBuilder sb = new StringBuilder();
        for (UserWords.Word x : w.list()) {
            sb.append(x.surface).append('=').append(x.kana).append(x.accent)
                    .append(x.strong ? "! " : " ");
        }
        return sb.toString().trim();
    }

    private static void store() throws Exception {
        File dir = Files.createTempDirectory("yomi").toFile();
        File file = new File(dir, "a/words.tsv");
        UserWords w = new UserWords(file);
        same("", list(w), "はじめは空");
        w.put(null, word("東雲", "シノノメ", 0, false));
        w.put(null, word("FGNetCheck", "エフジーネットチェック", 6, true));
        same("FGNetCheck=エフジーネットチェック6! 東雲=シノノメ0", list(new UserWords(file)),
                "作り直しても（アプリの更新後も）残る。新しい順");
        w.put(null, word("fgnetcheck", "エフジー", 0, false));
        same("fgnetcheck=エフジー0 東雲=シノノメ0", list(w), "大文字・小文字だけの違いは置き換え");
        w.put("東雲", word("ＦＧＮｅｔＣｈｅｃｋ", "ネット", 1, false));
        same("ＦＧＮｅｔＣｈｅｃｋ=ネット1", list(w), "直した結果が別の言葉と重なれば1つにする");
        w.remove("fgnetcheck");
        same("", list(new UserWords(file)), "消せる");
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(("# x\nこわれた行\n東\tヒガシ\t9\t0\n南\tみなみ\t0\t0\n"
                    + "北\tキタ\tx\t0\n西\tニシ\t0\t0\n西\tサイ\t1\t0\n").getBytes("UTF-8"));
        }
        same("西=ニシ0", list(new UserWords(file)), "壊れた行は読み飛ばし、残りを使う");
        // 書けなければ、手元の一覧も変えない
        File blocked = new File(dir, "b");
        check(blocked.createNewFile(), "準備");
        UserWords no = new UserWords(new File(blocked, "words.tsv"));
        try {
            no.put(null, word("東雲", "シノノメ", 0, false));
            check(false, "書けないときは知らせる");
        } catch (IOException e) {
            same("", list(no), "書けなければ、手元の一覧も変えない");
        }
    }

    private static YomiDict fresh(Context c) throws Exception {
        Field f = YomiDict.class.getDeclaredField("instance");
        f.setAccessible(true);
        f.set(null, null);
        return YomiDict.get(c);
    }

    private static void dict() throws Exception {
        Context.root = Files.createTempDirectory("app").toFile();
        AssetManager.root = assets;
        Context c = new Context();
        Synthesizer s = new Synthesizer();
        OpenJtalk core = new OpenJtalk();
        YomiDict d = fresh(c);
        d.attach(core);
        same("ギットハブを見る", d.query(s, "GitHubを見る", 3).text, "声にする直前に直す");
        same(0, core.used, "登録が無ければ CORE の辞書に触らない");

        int before = YomiDict.revision();
        d.put(null, word("東", "ヒガシ", 0, false));
        d.put(null, word("FGNetCheck", "エフジーネットチェック", 6, true));
        check(YomiDict.revision() > before, "登録すると、先読みした古い声を使わない印が変わる");
        same("\u3e00のギットハブ", d.query(s, "fgnetcheckのGitHub", 3).text,
                "英字を含む登録語は、代わりの字にして渡す");
        d.query(s, "もう1文", 3);
        same(1, core.used, "次の1文から効き、変わらない間は作り直さない");
        same("\u3e00", core.dict.words.get(0).surface, "辞書にも同じ字で登録する");
        same(10, core.dict.words.get(0).priority, "代わりの字は、ほかと取り合わないので一番強く");
        same(7, core.dict.words.get(1).priority, "1文字は弱め（ほかの言葉を壊さない）");
        check(Os.tmpdir != null && new File(Os.tmpdir).isDirectory(),
                "Android で要る作業場所を先に用意する");
        File guard = new File(c.getFilesDir(), "yomi/applying");
        check(!guard.exists(), "無事に済めば、途中の印を消す");

        same("記法:ズ'ンダモンデ_ス", d.query(s, YomiDict.preview("ズンダモン", 1), 3).text,
                "試し読みは記法のまま声にする");
        same("失敗", d.query(s, "\uE000失'_敗", 3).text, "記法が通らなければ、普通に読む");
        same("エフジーネットチェック", d.reading("fgnetcheck"), "今の読みを調べられる");
        same(2, d.suggestAccent("シノノメ"), "高さをすすめる");
        same(0, d.suggestAccent("アア"), "最後まで下がらないなら0");

        symbols(d, s, core);

        d.setEnglish(false);
        same("GitHub", d.query(s, "GitHub", 3).text, "英単語の切り替えが次の文から効く");
        same(false, fresh(c).english(), "切り替えは保存される");
        d = fresh(c);
        d.setEnglish(true);
        OpenJtalk next = new OpenJtalk();
        d.attach(next);
        same(2, next.dict.words.size(), "アプリが起き直したら、登録した言葉を渡し直す");

        // 辞書を作る途中でアプリごと落ちた: 2回続いたら登録語を使わずに起きる
        for (int i = 0; i < 2; i++) {
            OpenJtalk bad = new OpenJtalk();
            bad.crash = true;
            d = fresh(c);
            try {
                d.attach(bad);
                check(false, "落ちるはず");
            } catch (ThreadDeath e) {
                check(guard.exists(), (i + 1) + "回目: 途中の印が残る");
            }
        }
        OpenJtalk quiet = new OpenJtalk();
        d = fresh(c);
        d.attach(quiet);
        check(d.paused() && quiet.used == 0, "2回続けて落ちたら、登録した言葉を使わない");
        check(d.query(s, "fgnetcheckのGitHub", 3).text.endsWith("のギットハブ"),
                "止めている間も読み上げは続く");
        same(2, d.list().size(), "登録した言葉は消さない");
        same("登録2語（停止中）", d.summary().replace("・英単語の推測なし", ""),
                "診断には数と状態だけを出す");
        d.remove("FGNetCheck");
        d.query(s, "次の文", 3);
        check(!d.paused() && quiet.used == 1, "言葉を直すと、もう一度使い始める");
        d.remove("東");
        d.query(s, "次の文", 3);
        same(0, quiet.dict.words.size(), "全部消したら、空の辞書を渡して元に戻す");
    }

    /** 「C++」のように、記号を含む登録語。 */
    private static void symbols(YomiDict d, Synthesizer s, OpenJtalk core) throws Exception {
        for (String own : new String[]{"C++", "U-NEXT", "3D", "\"引用\"", "♪", "山﨑", "ﾃｽﾄ"}) {
            d.put(null, word(own, "テストヨミー", 1, false));
            String said = d.query(s, "これは" + own + "です", 3).text;
            check(said.length() == 6 && !said.contains(own), "「" + own + "」を1文字にして渡す");
            same("コレハテストヨミーデス", d.reading("これは" + own + "です"),
                    "「" + own + "」が登録した読みになる");
            same(said, d.query(s, "これは" + own + "です", 3).text, "同じ言葉は同じ字のまま");
            d.remove(own);
            check(!said.equals(d.query(s, "これは" + own + "です", 3).text),
                    "「" + own + "」を消すと元に戻る");
        }
        d.put(null, word("東雲", "シノノメ", 0, true));
        same("東雲の空", d.query(s, "東雲の空", 3).text, "漢字とかなの言葉は、そのまま渡す");
        same(9, core.dict.words.get(0).priority, "2文字以上で強めなら9");
        d.remove("東雲");

        d.put(null, word("C++", "シープラプラ", 4, false));
        String mark = d.query(s, "C++", 3).text;
        same("今日は" + mark + "を使う", d.query(s, "今日は C++ を使う", 3).text,
                "登録語の前後の空白で、間を空けない");
        same("今日　は", d.query(s, "今日" + mark + "は", 3).text,
                "もとの文にある同じ字を、登録語と取り違えない");
        core.fail = true;
        d.put("C++", word("C++", "シープラスプラス", 4, false));
        d.put(null, word("C#", "シーシャープ", 3, false));
        same("シープラプラトC#", d.reading("C++とC#"),
                "辞書を渡せなかったときは、渡せている分だけを使う");
        core.fail = false;
        d.remove("C#");
        same("シープラスプラス", d.reading("C++"), "渡せたら、新しい読みになる");
        d.remove("C++");
    }

    private static void readings() throws Exception {
        OpenJtalk core = new OpenJtalk();
        String[][] cases = {{"トーキョーを見る", "トーキョーヲ見ル"}, {"ものを取る", "モノヲ取ル"},
                {"ケーエー", "ケーエー"}, {"ほしいもの", "ホシイモノ"}, {"オーサカ", "オーサカ"},
                {"シャー", "シャー"}, {"クォーツとフュ", "クォーツトフュ"},
                {"くぉーい", "クォーイ"}, {"くぉおい", "クォオイ"}, {"デェト", "デェト"}, {"", ""}};
        for (String[] c : cases) {
            same(c[1], YomiReading.show(c[0], part -> {
                YomiReading r = new YomiReading();
                for (jp.hiroshiba.voicevoxcore.AccentPhrase p : core.analyze(part)) {
                    java.util.List<String> moras = new java.util.ArrayList<>();
                    for (jp.hiroshiba.voicevoxcore.Mora m : p.moras) moras.add(m.text);
                    r.add(moras, false);
                }
                return r;
            }, i -> null), "ふつうの書き方で見せる「" + c[0] + "」");
        }
        YomiReading winter = new YomiReading();
        winter.add(Arrays.asList("フ", "ユ"), false);
        same("フユ", YomiReading.show("冬", part -> winter, i -> null), "冬を「フュ」にしない");
        YomiReading two = new YomiReading();
        two.add(Arrays.asList("コ", "ノ"), false);
        two.add(Arrays.asList("オ", "ト"), true);
        same("コノオト、", YomiReading.show("この音", part -> two, i -> null),
                "句の頭の母音は、前の音とつなげない");
    }

    /** 公式のモデルは大きいのでリポジトリに無い。取得済みのときだけ確かめる。 */
    private static void model() throws Exception {
        File file = new File(assets, "yomi/c2k.safetensors");
        if (!file.exists()) {
            System.out.println("SKIP kanalizer のモデルが無い（./setup-deps.sh の前）");
            return;
        }
        Kanalizer k = new Kanalizer(Files.readAllBytes(file.toPath()));
        same("カナライザー", k.convert("kanalizer"), "kanalizer 本家のテストと同じ答え");
        same("ヤマシタ", k.convert("yamashita"), "英単語の推測");
        same(null, k.convert("Git"), "英小文字だけを受け付ける");
        try {
            new Kanalizer(new byte[100]);
            check(false, "壊れたモデルを断る");
        } catch (IOException e) {
            check(true, "壊れたモデルを断る");
        }
    }
}
