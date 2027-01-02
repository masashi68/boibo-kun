package jp.boibokun.tts;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** 画面に出す言葉と、キャラ検索のテスト（Androidの部品を使わない部分）。 */
public class UiTest {
    static void check(boolean ok, String name) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) System.exit(1);
    }

    static List<String> search(String query) {
        List<String> out = new ArrayList<>();
        for (String c : VoiceSearch.byCharacter().keySet()) {
            if (VoiceSearch.matches(c, query)) out.add(c);
        }
        return out;
    }

    static void found(String query, String... expected) {
        List<String> got = search(query);
        check(got.equals(java.util.Arrays.asList(expected)),
                "search " + query + " -> " + got);
    }

    /**
     * クレジットの書き方。VOICEVOX公式の voicevox_resource（e32182f、2027-01-02）の
     * policy.md に「」で書かれているものを、全員分そのまま写した。
     */
    static final String[][] CREDITS = {
            {"四国めたん", "VOICEVOX:四国めたん"},
            {"ずんだもん", "VOICEVOX:ずんだもん"},
            {"春日部つむぎ", "VOICEVOX:春日部つむぎ"},
            {"雨晴はう", "VOICEVOX:雨晴はう"},
            {"冥鳴ひまり", "VOICEVOX:冥鳴ひまり"},
            {"九州そら", "VOICEVOX:九州そら"},
            {"波音リツ", "VOICEVOX:波音リツ"},
            {"中国うさぎ", "VOICEVOX:中国うさぎ"},
            {"玄野武宏", "VOICEVOX:玄野武宏"},
            {"剣崎雌雄", "VOICEVOX:剣崎雌雄"},
            {"No.7", "VOICEVOX:No.7"},
            {"後鬼", "VOICEVOX:後鬼"},
            {"WhiteCUL", "VOICEVOX:WhiteCUL"},
            {"白上虎太郎", "VOICEVOX:白上虎太郎"},
            {"ちび式じい", "VOICEVOX:ちび式じい"},
            {"櫻歌ミコ", "VOICEVOX:櫻歌ミコ"},
            {"ナースロボ＿タイプＴ", "VOICEVOX:ナースロボ＿タイプＴ"},
            {"†聖騎士 紅桜†", "VOICEVOX:†聖騎士 紅桜†"},
            {"雀松朱司", "VOICEVOX:雀松朱司"},
            {"麒ヶ島宗麟", "VOICEVOX:麒ヶ島宗麟"},
            {"春歌ナナ", "VOICEVOX:春歌ナナ"},
            {"猫使アル", "VOICEVOX:猫使アル"},
            {"猫使ビィ", "VOICEVOX:猫使ビィ"},
            {"栗田まろん", "VOICEVOX:栗田まろん"},
            {"あいえるたん", "VOICEVOX:あいえるたん"},
            {"満別花丸", "VOICEVOX:満別花丸"},
            {"琴詠ニア", "VOICEVOX:琴詠ニア"},
            {"青山龍星", "VOICEVOX:青山龍星"},
            {"もち子さん", "VOICEVOX:もち子(cv 明日葉よもぎ)"},
            {"小夜/SAYO", "VOICEVOX:小夜/SAYO"},
            {"Voidoll", "VOICEVOX:Voidoll(CV:丹下桜)"},
            {"ぞん子", "VOICEVOX:ぞん子"},
            {"中部つるぎ", "VOICEVOX:中部つるぎ"},
            {"離途", "VOICEVOX:離途"},
            {"黒沢冴白", "VOICEVOX:黒沢冴白"},
            {"ユーレイちゃん", "VOICEVOX:ユーレイちゃん(CV:神崎零)"},
            {"東北ずん子", "VOICEVOX:東北ずん子"},
            {"東北きりたん", "VOICEVOX:東北きりたん"},
            {"東北イタコ", "VOICEVOX:東北イタコ"},
            {"あんこもん", "VOICEVOX:あんこもん"},
            {"夜語トバリ", "VOICEVOX:夜語トバリ"},
            {"暁記ミタマ", "VOICEVOX:暁記ミタマ"},
            {"里石ユカ", "VOICEVOX:里石ユカ（つぼみ）"},
            {"ブイブイ・コバコ", "VOICEVOX:ブイブイ・コバコ"},
            {"女声1", "VOICEVOX Nemo"},
            {"女声2", "VOICEVOX Nemo"},
            {"女声3", "VOICEVOX Nemo"},
            {"女声4", "VOICEVOX Nemo"},
            {"女声5", "VOICEVOX Nemo"},
            {"女声6", "VOICEVOX Nemo"},
            {"男声1", "VOICEVOX Nemo"},
            {"男声2", "VOICEVOX Nemo"},
            {"男声3", "VOICEVOX Nemo"}
    };

    static void credits() {
        Map<String, String> want = new java.util.LinkedHashMap<>();
        for (String[] c : CREDITS) want.put(c[0], c[1]);
        check(want.keySet().equals(VoiceSearch.byCharacter().keySet()),
                "credit list has every character: " + want.size());
        for (String c : want.keySet()) {
            check(VoiceCatalog.creditFor(c).equals(want.get(c)),
                    "credit " + c + ": " + VoiceCatalog.creditFor(c));
        }
    }

    /** 名前では合わず、話し方で見つかる声。画面と同じ順に調べる。 */
    static List<String> stylesOf(String query) {
        List<String> out = new ArrayList<>();
        if (query == null) return out;
        for (Map.Entry<String, List<VoiceCatalog.Entry>> e
                : VoiceSearch.byCharacter().entrySet()) {
            if (VoiceSearch.matches(e.getKey(), query)) continue;
            for (VoiceCatalog.Entry v : VoiceSearch.byStyle(e.getValue(), query)) {
                out.add(v.character + ":" + v.styleName);
            }
        }
        return out;
    }

    static void styles(String query, String expected) {
        String got = String.join(", ", stylesOf(query));
        check(got.equals(expected), "style search " + query + " -> " + got);
    }

    /** コピーする診断は、見出しを画面の順に並べ、中身を省かない。 */
    static void diagText() {
        Map<String, String> sections = new java.util.LinkedHashMap<>();
        sections.put("トーク名判定（直近5行）", "20:01:02 一行目\n20:01:01 二行目");
        sections.put("LINE再生開始（直近10行）", "まだ記録がありません");
        check(DiagText.all("2027-01-02 20:15:00", "バージョン: v0\n常駐 オン", sections).equals(
                "読み上げボイボ君の診断 2027-01-02 20:15:00\nバージョン: v0\n常駐 オン\n"
                        + "\n■ トーク名判定（直近5行）\n20:01:02 一行目\n20:01:01 二行目\n"
                        + "\n■ LINE再生開始（直近10行）\nまだ記録がありません\n"), "diag copy text");
        check(DiagText.copyNote(true).contains("相手の発言もコピーに入ります"), "diag note on");
        check(DiagText.copyNote(false).contains("LINEは文字数だけ")
                && DiagText.copyNote(false).contains("Museの文の書き出しは入り"), "diag note off");
    }

    public static void main(String[] args) {
        credits();
        diagText();
        // ---- いま読むか（全部の組み合わせ） ----
        for (int i = 0; i < 32; i++) {
            boolean on = (i & 1) != 0, ever = (i & 2) != 0;
            boolean muse = (i & 4) != 0, line = (i & 8) != 0, failed = (i & 16) != 0;
            HomeState s = HomeState.of(on, ever, muse, line, failed);
            boolean reads = on && !failed && (muse || line);
            check((s.kind == HomeState.Kind.OK) == reads,
                    "state ok only when it reads: " + i + " " + s.title);
            check(s.title.contains("自動で読みます") == reads,
                    "state title matches: " + i);
            // 読むはずが読めないときは、必ず次にすることを1つ示す
            check(s.kind != HomeState.Kind.WARN || s.next != HomeState.Next.NONE,
                    "state warn has next step: " + i);
            if (!failed && !on) {
                check(s.next == (ever ? HomeState.Next.ACCESSIBILITY
                        : HomeState.Next.SETUP), "state off next step: " + i);
            }
        }
        check(HomeState.of(true, true, true, false, false).title
                .equals("Museを自動で読みます"), "state muse only");
        check(HomeState.of(true, true, false, true, false).title
                .equals("LINEを自動で読みます"), "state line only");
        check(HomeState.of(true, true, true, true, false).title
                .equals("MuseとLINEを自動で読みます"), "state both");
        check(HomeState.of(false, true, true, true, false).detail
                .startsWith("MuseとLINEのスイッチはオンですが、"), "state off names apps");
        check(HomeState.widgetSub(false, true, true).equals("タップしてオンに戻す")
                        && HomeState.widgetSub(true, true, false).equals("自動: Muse")
                        && HomeState.widgetSub(true, false, false)
                                .equals("自動で読むアプリなし"),
                "widget sub text");

        // ---- キャラごとにまとめる ----
        Map<String, List<VoiceCatalog.Entry>> all = VoiceSearch.byCharacter();
        int total = 0;
        Set<Integer> ids = new HashSet<>();
        for (Map.Entry<String, List<VoiceCatalog.Entry>> e : all.entrySet()) {
            for (VoiceCatalog.Entry v : e.getValue()) {
                total++;
                ids.add(v.styleId);
                if (!v.character.equals(e.getKey())) check(false, "group " + v.character);
            }
        }
        check(total == VoiceCatalog.ENTRIES.length && ids.size() == total,
                "group keeps every voice: " + total);
        check(all.get("ずんだもん").size() == 8, "group joins separated voices");
        // 漢字や英字の名前には、ひらがなの読みが必ずある
        for (String c : all.keySet()) {
            boolean kanaOnly = c.matches("[ぁ-ゖァ-ヶー・]+");
            String r = VoiceSearch.readingOf(c);
            check(kanaOnly || (r != null && r.matches("[ぁ-ゖー0-9]+")),
                    "reading exists: " + c + " " + r);
        }

        // ---- 名前で探す ----
        found("ずんだ", "ずんだもん");
        found("ズンダ", "ずんだもん");
        found("ひまり", "冥鳴ひまり");
        found("めいめい", "冥鳴ひまり");
        found("東北", "東北ずん子", "東北きりたん", "東北イタコ");
        found("とうほく", "東北ずん子", "東北きりたん", "東北イタコ");
        found("white", "WhiteCUL");
        found("ＷＨＩＴＥ", "WhiteCUL");
        found("ほわいと", "WhiteCUL");
        found("no7", "No.7");
        found("なんばーせぶん", "No.7");
        found("さよ", "小夜/SAYO");
        found("sayo", "小夜/SAYO");
        found("紅桜", "†聖騎士 紅桜†");
        found("聖騎士紅桜", "†聖騎士 紅桜†");
        found("麒ヶ島", "麒ヶ島宗麟");
        found("ブイブイコバコ", "ブイブイ・コバコ");
        found(" くろさわ ", "黒沢冴白");
        found("いないキャラ");
        check(search("").size() == all.size() && search(" 　").size() == all.size()
                && search(null).size() == all.size(), "search empty shows all");

        // ---- 話し方で探す ----
        // 漢字の入った話し方は、どれもひらがなの読みだけでも見つかる
        for (VoiceCatalog.Entry e : VoiceCatalog.ENTRIES) {
            String r = VoiceSearch.styleReading(VoiceSearch.normalize(e.styleName));
            List<VoiceCatalog.Entry> one = new ArrayList<>();
            one.add(e);
            boolean ok = r.matches("[ぁ-ゖーa-z]+");
            for (String q : new String[]{e.styleName, r,
                    e.character + " " + e.styleName, e.character + "の" + r}) {
                ok &= VoiceSearch.byStyle(one, q).size() == 1;
            }
            if (!ok) check(false, "style not found: " + e.character
                    + " " + e.styleName + " " + r);
        }
        check(true, "every style found by its name, reading and character");
        String sexy = "四国めたん:セクシー, ずんだもん:セクシー, 九州そら:セクシー, "
                + "もち子さん:セクシー／あん子";
        styles("セクシー", sexy);
        styles("せくしー", sexy);
        styles("ｾｸｼｰ", sexy);
        styles("セクシ", sexy);
        styles("ヒソヒソ", "四国めたん:ヒソヒソ, ずんだもん:ヒソヒソ, 中部つるぎ:ヒソヒソ");
        styles("ツンツン", "四国めたん:ツンツン, ずんだもん:ツンツン, 九州そら:ツンツン");
        String whisper = "四国めたん:ささやき, ずんだもん:ささやき, 九州そら:ささやき, "
                + "満別花丸:ささやき, 青山龍星:囁き, ユーレイちゃん:ささやき, "
                + "あんこもん:ささやき, 暁記ミタマ:ささやき";
        styles("ささやき", whisper);
        styles("囁き", whisper);
        styles("よろこび", "玄野武宏:喜び, 青山龍星:喜び, もち子さん:喜び");
        styles("悲しみ", "玄野武宏:悲しみ, 青山龍星:かなしみ, ユーレイちゃん:哀しみ, "
                + "夜語トバリ:哀しみ, 暁記ミタマ:哀しみ");
        styles("悲しい", "WhiteCUL:かなしい");
        styles("いかり", "後鬼:人間（怒り）ver., もち子さん:怒り, 中部つるぎ:怒り, 暁記ミタマ:怒り");
        // 名前と話し方の組。順番と空白の有無は問わない
        for (String q : new String[]{"ずんだもん ささやき", "ずんだもん　ささやき",
                "ささやき ずんだもん", "ずんだ ささ", "ずんだもんささやき",
                "ささやきずんだもん", "ずんだもんのささやき", "ずんだもん の ささやき"}) {
            styles(q, "ずんだもん:ささやき");
        }
        styles("めたん ヒソ", "四国めたん:ヒソヒソ");
        styles("あおやま おこ", "");
        styles("青山 ささやき", "青山龍星:囁き");
        styles("ずんだもん いかり", "");
        styles("", "");
        styles(null, "");
        styles("、。", "");
        // 名前だけで探したときは、ほかのキャラの声が混ざらない
        for (String c : all.keySet()) {
            List<String> got = stylesOf(c);
            got.addAll(stylesOf(VoiceSearch.readingOf(c)));
            if (!got.isEmpty()) check(false, "name search shows others: " + c + " " + got);
        }
        check(true, "name search shows only that character");

        // ---- 頭文字のアイコン ----
        check(FaceInitial.of("もち子さん").equals("も") && FaceInitial.of("†聖騎士 紅桜†").equals("聖")
                && FaceInitial.of("WhiteCUL").equals("W") && FaceInitial.of("女声3").equals("女3")
                && FaceInitial.of("小夜/SAYO").equals("小"), "face initial");
        Set<String> faces = new HashSet<>();
        for (String c : all.keySet()) {
            FaceInitial.Tone tone = FaceInitial.toneOf(c);
            if (tone != null && !faces.add(FaceInitial.of(c) + tone)) {
                check(false, "face not distinct: " + c);
            }
        }
        check(faces.size() == 42, "every initial differs from the others: " + faces.size());

        // ---- 公式ページと、アイコンが公式の絵ではない理由 ----
        Map<String, Integer> notes = new TreeMap<>();
        for (String c : all.keySet()) {
            String url = OfficialPage.urlOf(c);
            if (url == null || !url.matches("https://[a-z0-9.-]+/[!-~]*")) {
                check(false, "bad official page: " + c + " " + url);
            }
            notes.merge(("" + OfficialPage.noteOf(c)).split("。")[0], 1, Integer::sum);
        }
        check(OfficialPage.urlOf("いないキャラ") == null, "every character has an https page");
        check(notes.toString().equals("{null=10, この声にはキャラの絵がありません=9, "
                + "公式の絵を使ってよいか、確認できていません=19, 絵は画像AIで作ったファンアートです=1, "
                + "規約により、公式の絵は使えません=14}"),
                "reasons for no official picture: " + notes);
        System.out.println("ALL PASS (ui)");
    }
}
