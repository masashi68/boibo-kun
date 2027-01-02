package jp.boibokun.tts;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 声をキャラごとにまとめ、名前で探す。
 * 漢字・カタカナ・英字の名前も、ひらがなの読みで見つかるようにする。
 * Androidの部品を使わないので、tests/ui で確かめられる。
 */
final class VoiceSearch {
    private VoiceSearch() {}

    /**
     * 名前の読み。ひらがな・カタカナだけの名前は、名前から分かるので載せない。
     * 出典: VOICEVOX公式「ボイボ寮」の各キャラのページ（アドレスのローマ字）と
     * ピクシブ百科事典「VOICEVOX」のふりがなを突き合わせた。
     * 女声・男声（n0.vvm）はキャラ名ではないので、ふつうの読みを付けた。
     */
    private static final String[][] READINGS = {
            {"四国めたん", "しこくめたん"},
            {"春日部つむぎ", "かすかべつむぎ"},
            {"雨晴はう", "あめはれはう"},
            {"冥鳴ひまり", "めいめいひまり"},
            {"九州そら", "きゅうしゅうそら"},
            {"波音リツ", "なみねりつ"},
            {"中国うさぎ", "ちゅうごくうさぎ"},
            {"玄野武宏", "くろのたけひろ"},
            {"剣崎雌雄", "けんざきめすお"},
            {"No.7", "なんばーせぶん"},
            {"後鬼", "ごき"},
            {"WhiteCUL", "ほわいとかる"},
            {"白上虎太郎", "しらかみこたろう"},
            {"ちび式じい", "ちびしきじい"},
            {"櫻歌ミコ", "おうかみこ"},
            {"ナースロボ＿タイプＴ", "なーすろぼたいぷてぃー"},
            {"†聖騎士 紅桜†", "ほーりーないとべにざくら"},
            {"雀松朱司", "わかまつあかし"},
            {"麒ヶ島宗麟", "きがしまそうりん"},
            {"春歌ナナ", "はるかなな"},
            {"猫使アル", "ねこつかある"},
            {"猫使ビィ", "ねこつかびぃ"},
            {"栗田まろん", "くりたまろん"},
            {"満別花丸", "まんべつはなまる"},
            {"琴詠ニア", "ことよみにあ"},
            {"青山龍星", "あおやまりゅうせい"},
            {"もち子さん", "もちこさん"},
            {"小夜/SAYO", "さよ"},
            {"Voidoll", "ぼいどーる"},
            {"ぞん子", "ぞんこ"},
            {"中部つるぎ", "ちゅうぶつるぎ"},
            {"離途", "りと"},
            {"黒沢冴白", "くろさわこはく"},
            {"東北ずん子", "とうほくずんこ"},
            {"東北きりたん", "とうほくきりたん"},
            {"東北イタコ", "とうほくいたこ"},
            {"夜語トバリ", "よがたりとばり"},
            {"暁記ミタマ", "あかつきみたま"},
            {"里石ユカ", "さといしゆか"},
            {"女声1", "じょせい1"},
            {"女声2", "じょせい2"},
            {"女声3", "じょせい3"},
            {"女声4", "じょせい4"},
            {"女声5", "じょせい5"},
            {"女声6", "じょせい6"},
            {"男声1", "だんせい1"},
            {"男声2", "だんせい2"},
            {"男声3", "だんせい3"},
    };

    static String readingOf(String character) {
        for (String[] r : READINGS) if (r[0].equals(character)) return r[1];
        return null;
    }

    /**
     * キャラごとの声。並びは一覧に最初に出てくる順。
     * 一覧は配布ファイル順なので、同じキャラの声が離れて並んでいる
     * （ずんだもんは 0・5・15.vvm の3か所）。ここで1つにまとめる。
     */
    static Map<String, List<VoiceCatalog.Entry>> byCharacter() {
        Map<String, List<VoiceCatalog.Entry>> out = new LinkedHashMap<>();
        for (VoiceCatalog.Entry e : VoiceCatalog.ENTRIES) {
            List<VoiceCatalog.Entry> list = out.get(e.character);
            if (list == null) {
                list = new ArrayList<>();
                out.put(e.character, list);
            }
            list.add(e);
        }
        return out;
    }

    /** 名前か読みの一部に合うか。空の query はすべてに合う。 */
    static boolean matches(String character, String query) {
        String q = normalize(query);
        if (q.isEmpty()) return true;
        if (normalize(character).contains(q)) return true;
        String reading = readingOf(character);
        return reading != null && normalize(reading).contains(q);
    }

    /**
     * 表記の違いを無くす: 全角と半角、大文字と小文字、カタカナとひらがな、
     * 空白や記号（・_†/. など）。長音「ー」は残す。
     */
    static String normalize(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder(n.length());
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (c >= 'ァ' && c <= 'ヶ') c = (char) (c - 'ァ' + 'ぁ');
            if (c == 'ー' || Character.isLetterOrDigit(c)) b.append(c);
        }
        return b.toString();
    }
}
