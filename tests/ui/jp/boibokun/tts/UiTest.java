package jp.boibokun.tts;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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

    public static void main(String[] args) {
        credits();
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
        System.out.println("ALL PASS (ui)");
    }
}
