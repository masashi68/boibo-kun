package jp.boibokun.tts;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 声をキャラごとにまとめ、名前と話し方（「セクシー」「ささやき」など）で探す。
 * 漢字・カタカナ・英字の名前と話し方も、ひらがなの読みで見つかるようにする。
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

    /**
     * 話し方に出てくる漢字の言葉の読み。探す言葉と話し方の両方をこの読みに
     * そろえて比べるので、「ささやき」で「囁き」も、「悲しみ」で「かなしみ」も
     * 見つかる。下の段は、話し方ではかなで書かれている言葉の漢字。
     */
    private static final String[][] STYLE_WORDS = {
            {"読み聞かせ", "よみきかせ"},
            {"ぶりっ子", "ぶりっこ"},
            {"第二形態", "だいにけいたい"},
            {"内緒話", "ないしょばなし"},
            {"人見知り", "ひとみしり"},
            {"低血圧", "ていけつあつ"},
            {"実況風", "じっきょうふう"},
            {"不機嫌", "ふきげん"},
            {"あん子", "あんこ"},
            {"明るい", "あかるい"},
            {"悲しみ", "かなしみ"},
            {"哀しみ", "かなしみ"},
            {"人間", "にんげん"},
            {"喜び", "よろこび"},
            {"怒り", "いかり"},
            {"泣き", "なき"},
            {"囁き", "ささやき"},
            {"呆れ", "あきれ"},
            {"甘々", "あまあま"},
            {"楽々", "らくらく"},
            {"恐怖", "きょうふ"},
            {"元気", "げんき"},
            {"熱血", "ねっけつ"},
            {"覚醒", "かくせい"},
            {"絶望", "ぜつぼう"},
            {"敗北", "はいぼく"},
            {"鬼", "おに"},

            {"落ち着き", "おちつき"},
            {"悲しい", "かなしい"},
            {"楽しい", "たのしい"},
            {"怖がり", "こわがり"},
            {"驚き", "おどろき"},
            {"普通", "ふつう"},
            {"涙目", "なみだめ"},
    };

    /** 探すときに比べる形にそろえた、1つの声の名前と話し方。 */
    private static final class Key {
        final String name;
        final String reading;
        final String style;
        final String styleReading;

        Key(VoiceCatalog.Entry e) {
            name = normalize(e.character);
            String r = readingOf(e.character);
            reading = r == null ? name : normalize(r);
            style = normalize(e.styleName);
            styleReading = styleReading(style);
        }

        boolean nameHas(String q) {
            return name.contains(q) || reading.contains(q);
        }

        boolean styleHas(String q) {
            return style.contains(q) || styleReading.contains(styleReading(q));
        }

        /** 「ずんだもんささやき」「セクシーのずんだもん」のように続けた形か。 */
        boolean joined(String q) {
            for (int i = 2; i <= q.length() - 2; i++) {
                String a = q.substring(0, i);
                String b = q.substring(i);
                if (pair(a, b)) return true;
                if (b.length() > 2 && b.charAt(0) == 'の' && pair(a, b.substring(1))) {
                    return true;
                }
            }
            return false;
        }

        private boolean pair(String a, String b) {
            return nameHas(a) && styleHas(b) || styleHas(a) && nameHas(b);
        }
    }

    /** 文字を打つたびに比べるので、そろえた形は最初に1度だけ作る。 */
    private static final Map<VoiceCatalog.Entry, Key> KEYS = new IdentityHashMap<>();
    static {
        for (VoiceCatalog.Entry e : VoiceCatalog.ENTRIES) KEYS.put(e, new Key(e));
    }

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
     * 話し方で探す。キャラの名前だけで合うときは matches が先に見つけるので、
     * ここでは話し方か、名前と話し方の組（「ずんだもん ささやき」。順番と空白の
     * 有無は問わない）に合う声を返す。無ければ空。
     */
    static List<VoiceCatalog.Entry> byStyle(List<VoiceCatalog.Entry> entries,
            String query) {
        List<VoiceCatalog.Entry> out = new ArrayList<>();
        String q = normalize(query);
        if (q.isEmpty()) return out;
        List<String> words = new ArrayList<>();
        for (String w : query.split("[\\s\u3000]+")) {
            String n = normalize(w);
            if (!n.isEmpty()) words.add(n);
        }
        for (VoiceCatalog.Entry e : entries) {
            Key k = KEYS.get(e);
            boolean each = true;
            for (String w : words) each &= k.nameHas(w) || k.styleHas(w);
            if (each || k.styleHas(q) || k.joined(q)) out.add(e);
        }
        return out;
    }

    /** そろえた文字の中の漢字の言葉を、読みに置きかえる。 */
    static String styleReading(String normalized) {
        String s = normalized;
        for (String[] w : STYLE_WORDS) s = s.replace(w[0], w[1]);
        return s;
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
