package jp.boibokun.tts;

/**
 * 顔の絵を使えないキャラの、丸いアイコンに入れる頭文字と地の色。
 * Androidの部品を使わないので、tests/ui で確かめられる。
 */
final class FaceInitial {
    private FaceInitial() {}

    /** 地の色の名前。並びは res/values/colors.xml の face_colors と同じ。 */
    enum Tone {
        PINK, RED, VERMILION, DEEP_ORANGE, ORANGE, YELLOW_GREEN, GREEN, TEAL,
        SKY, BLUE, INDIGO, PURPLE, MAGENTA, BROWN, OLIVE
    }

    /**
     * 名前の最初の文字。記号は飛ばす（「†聖騎士 紅桜†」は「聖」）。
     * 「女声1」から「女声6」のように番号で分かれる名前は、番号も付ける。
     */
    static String of(String character) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < character.length() && b.length() == 0; i++) {
            char c = character.charAt(i);
            if (Character.isLetterOrDigit(c)) b.append(c);
        }
        char last = character.charAt(character.length() - 1);
        if (character.length() > 1 && last >= '0' && last <= '9') b.append(last);
        return b.toString();
    }

    /**
     * キャラの配色に寄せた地の色。VOICEVOX公式サイトがそのキャラの色として
     * 使っている色の系統（赤系、青系など）に合わせ、濃さはこのアプリで決めた。
     * 絵から色を取ってはいない。女声・男声（n0.vvm）はキャラではなく、
     * 公式の色も無いので、見分けるためだけに違う色を付けた。
     */
    static Tone toneOf(String character) {
        switch (character) {
            case "小夜/SAYO":
                return Tone.PINK;
            case "櫻歌ミコ": case "†聖騎士 紅桜†": case "猫使アル": case "黒沢冴白":
            case "女声5":
                return Tone.RED;
            case "波音リツ": case "雀松朱司":
                return Tone.VERMILION;
            case "琴詠ニア":
                return Tone.DEEP_ORANGE;
            case "春日部つむぎ": case "麒ヶ島宗麟": case "ナースロボ＿タイプＴ":
            case "あいえるたん":
                return Tone.ORANGE;
            case "白上虎太郎": case "満別花丸": case "暁記ミタマ":
                return Tone.YELLOW_GREEN;
            case "剣崎雌雄": case "ブイブイ・コバコ": case "女声1":
                return Tone.GREEN;
            case "玄野武宏": case "栗田まろん": case "女声6":
                return Tone.TEAL;
            case "雨晴はう": case "WhiteCUL": case "ちび式じい": case "猫使ビィ":
            case "もち子さん": case "Voidoll": case "ユーレイちゃん": case "女声4":
                return Tone.SKY;
            case "後鬼": case "青山龍星": case "離途": case "男声3":
                return Tone.BLUE;
            case "夜語トバリ": case "女声2":
                return Tone.INDIGO;
            case "冥鳴ひまり": case "ぞん子": case "男声1":
                return Tone.PURPLE;
            case "春歌ナナ": case "里石ユカ":
                return Tone.MAGENTA;
            case "女声3":
                return Tone.BROWN;
            case "男声2":
                return Tone.OLIVE;
            default:
                return null;
        }
    }
}
