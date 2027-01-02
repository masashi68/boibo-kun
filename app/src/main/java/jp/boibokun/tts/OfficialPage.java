package jp.boibokun.tts;

/**
 * キャラの公式ページと、アイコンが公式の絵ではないキャラの説明。
 * 2027-01-02 に、ページを1つずつ開いて公式のものと確かめ、規約を読んで分けた。
 * キャラの権利元か作者のページで、できるだけ姿が見られるページにした。
 * Androidの部品を使わないので、tests/ui で確かめられる。
 */
final class OfficialPage {
    private OfficialPage() {}

    /** 無ければ null（そのときは画面に出さない）。 */
    static String urlOf(String character) {
        switch (character) {
            case "ずんだもん":
                return "https://zunko.jp/#charaZM";
            case "四国めたん":
                return "https://zunko.jp/#charaSM";
            case "九州そら":
                return "https://zunko.jp/#charaKS2";
            case "中国うさぎ":
                return "https://zunko.jp/#charaCU";
            case "中部つるぎ":
                return "https://zunko.jp/#charaCT";
            case "東北ずん子":
                return "https://zunko.jp/#charaTZ";
            case "東北きりたん":
                return "https://zunko.jp/#charaTK";
            case "東北イタコ":
                return "https://zunko.jp/#charaTI";
            case "あんこもん":
                return "https://zunko.jp/#charaUN";
            case "No.7":
                return "https://voiceseven.com/";
            case "玄野武宏":
                return "https://virvoxproject.com/character/kurono";
            case "白上虎太郎":
                return "https://virvoxproject.com/character/shirakami";
            case "青山龍星":
                return "https://virvoxproject.com/character/aoyama";
            case "雀松朱司":
                return "https://virvoxproject.com/character/suzumematsu";
            case "麒ヶ島宗麟":
                return "https://virvoxproject.com/character/kigashima";
            case "黒沢冴白":
                return "https://virvoxproject.com/character/kurosawa";
            case "春日部つむぎ":
                return "https://tsumugi-official.studio.site/top";
            case "雨晴はう":
                return "https://amehau.com/characters/amehare-hau";
            case "波音リツ":
                return "https://www.canon-voice.com/";
            case "冥鳴ひまり":
                return "https://www.meimeihimari.com/voicevox";
            case "もち子さん":
                return "https://vtubermochio.wixsite.com/mochizora";
            case "WhiteCUL":
                return "https://www.whitecul.net/";
            case "後鬼":
                return "https://xn--n8jychz0k1d.com/character/?goki";
            case "ちび式じい":
                return "https://shiki-rowen-taigen.com/%E3%83%97%E3%83%AD%E3%83%95%E3%82%A3%E3%83%BC%E3%83%AB/";
            case "櫻歌ミコ":
                return "https://voicevox35miko.studio.site/";
            case "小夜/SAYO":
                return "https://316soramegu.wixsite.com/sayo-official";
            case "ナースロボ＿タイプＴ":
                return "https://www.krnr.top/blank";
            case "春歌ナナ":
                return "https://nanahira.jp/haruka_nana/";
            case "猫使アル": case "猫使ビィ":
                return "https://nekotukarb.wixsite.com/nekonohako/%E8%A4%87%E8%A3%BD-%E7%8C%AB%E4%BD%BF%E3%81%A3%E3%81%A6-2";
            case "満別花丸":
                return "https://100hanamaru.wixsite.com/manbetsu-hanamaru";
            case "琴詠ニア":
                return "https://n-air-app.nicovideo.jp/#near";
            case "ぞん子":
                return "https://zonko.zone-energy.jp/";
            case "夜語トバリ": case "暁記ミタマ":
                return "https://yogataritobari.studio.site/";
            case "里石ユカ":
                return "https://satoishiyuka.wixsite.com/satoishi";
            case "離途":
                return "https://litmus9.com/voicebank/";
            case "ユーレイちゃん":
                return "https://u-stella.co.jp/u-rey-profile/";
            case "あいえるたん":
                return "https://www.infiniteloop.co.jp/special/iltan/";
            case "ブイブイ・コバコ":
                return "https://vv-cobaco.com/";
            // 本家は、規約だけのページか、開けないページだった
            case "†聖騎士 紅桜†":
                return "https://voicevox.hiroshiba.jp/product/horinaito_benizakura/";
            case "剣崎雌雄":
                return "https://voicevox.hiroshiba.jp/product/kenzaki_mesuo/";
            case "栗田まろん":
                return "https://voicevox.hiroshiba.jp/product/kurita_maron/";
            case "Voidoll":
                return "https://voicevox.hiroshiba.jp/product/voidoll/";
            // VOICEVOX Nemo
            case "女声1": case "女声2": case "女声3": case "女声4": case "女声5":
            case "女声6": case "男声1": case "男声2": case "男声3":
                return "https://voicevox.hiroshiba.jp/nemo/";
            default:
                return null;
        }
    }

    /** アイコンが公式の絵ではない理由。公式の絵を出しているキャラは null。 */
    static String noteOf(String character) {
        switch (character) {
            // 配り直しや、公式の絵をそのまま使うことを、規約で禁止している
            case "春日部つむぎ": case "雨晴はう": case "波音リツ": case "もち子さん":
            case "WhiteCUL": case "小夜/SAYO": case "ナースロボ＿タイプＴ":
            case "春歌ナナ": case "猫使アル": case "猫使ビィ": case "ぞん子":
            case "離途": case "ユーレイちゃん": case "剣崎雌雄":
                return "規約により、公式の絵は使えません。姿は公式ページで見られます";
            // アプリに入れて配ってよいかが、規約に書いていないか、読み取れない
            case "玄野武宏": case "白上虎太郎": case "青山龍星": case "雀松朱司":
            case "麒ヶ島宗麟": case "黒沢冴白": case "冥鳴ひまり": case "後鬼":
            case "ちび式じい": case "櫻歌ミコ": case "満別花丸": case "琴詠ニア":
            case "夜語トバリ": case "暁記ミタマ": case "里石ユカ": case "あいえるたん":
            case "ブイブイ・コバコ": case "栗田まろん": case "Voidoll":
                return "公式の絵を使ってよいか、確認できていません。姿は公式ページで"
                        + "見られます";
            case "女声1": case "女声2": case "女声3": case "女声4": case "女声5":
            case "女声6": case "男声1": case "男声2": case "男声3":
                return "この声にはキャラの絵がありません";
            // 公式の絵ではないので、取り違えないように書く
            case "†聖騎士 紅桜†":
                return "絵は画像AIで作ったファンアートです。公式の姿は公式ページで"
                        + "見られます";
            default:
                return null;
        }
    }
}
