package jp.boibokun.tts;

/**
 * 公式 voicevox_vvm 0.18.0 リリースの .vvm 一覧と中身。
 * キャラクター/スタイルは VOICEVOX CORE の VoiceModelFile メタデータ
 * (voicevox_voice_model_file_create_metas_json) で実際に読み取って生成した。
 * 読み上げ用 (streaming_talk) のみ。s0.vvm (frame_decode) と s1.vvm (sing) は除外。
 * 出典: https://github.com/VOICEVOX/voicevox_vvm/releases/tag/0.18.0
 */
final class VoiceCatalog {
    static final String VVM_VERSION = "0.18.0";
    static final String DOWNLOAD_BASE =
            "https://github.com/VOICEVOX/voicevox_vvm/releases/download/" + VVM_VERSION + "/";
    static final String BUNDLED_FILE = "0.vvm";

    static final class Entry {
        final String file;
        final long sizeBytes;
        final String character;
        final String styleName;
        final int styleId;
        Entry(String file, long sizeBytes, String character, String styleName, int styleId) {
            this.file = file; this.sizeBytes = sizeBytes;
            this.character = character; this.styleName = styleName; this.styleId = styleId;
        }
    }

    static final Entry[] ENTRIES = {
            new Entry("0.vvm", 59308488L, "四国めたん", "ノーマル", 2),
            new Entry("0.vvm", 59308488L, "四国めたん", "あまあま", 0),
            new Entry("0.vvm", 59308488L, "四国めたん", "ツンツン", 6),
            new Entry("0.vvm", 59308488L, "四国めたん", "セクシー", 4),
            new Entry("0.vvm", 59308488L, "ずんだもん", "ノーマル", 3),
            new Entry("0.vvm", 59308488L, "ずんだもん", "あまあま", 1),
            new Entry("0.vvm", 59308488L, "ずんだもん", "ツンツン", 7),
            new Entry("0.vvm", 59308488L, "ずんだもん", "セクシー", 5),
            new Entry("0.vvm", 59308488L, "春日部つむぎ", "ノーマル", 8),
            new Entry("0.vvm", 59308488L, "雨晴はう", "ノーマル", 10),
            new Entry("1.vvm", 60571189L, "冥鳴ひまり", "ノーマル", 14),
            new Entry("2.vvm", 59308683L, "九州そら", "ノーマル", 16),
            new Entry("2.vvm", 59308683L, "九州そら", "あまあま", 15),
            new Entry("2.vvm", 59308683L, "九州そら", "ツンツン", 18),
            new Entry("2.vvm", 59308683L, "九州そら", "セクシー", 17),
            new Entry("3.vvm", 63346737L, "波音リツ", "ノーマル", 9),
            new Entry("3.vvm", 63346737L, "波音リツ", "クイーン", 65),
            new Entry("3.vvm", 63346737L, "中国うさぎ", "ノーマル", 61),
            new Entry("3.vvm", 63346737L, "中国うさぎ", "おどろき", 62),
            new Entry("3.vvm", 63346737L, "中国うさぎ", "こわがり", 63),
            new Entry("3.vvm", 63346737L, "中国うさぎ", "へろへろ", 64),
            new Entry("4.vvm", 59304904L, "玄野武宏", "ノーマル", 11),
            new Entry("4.vvm", 59304904L, "剣崎雌雄", "ノーマル", 21),
            new Entry("5.vvm", 57611312L, "四国めたん", "ささやき", 36),
            new Entry("5.vvm", 57611312L, "四国めたん", "ヒソヒソ", 37),
            new Entry("5.vvm", 57611312L, "ずんだもん", "ささやき", 22),
            new Entry("5.vvm", 57611312L, "ずんだもん", "ヒソヒソ", 38),
            new Entry("5.vvm", 57611312L, "九州そら", "ささやき", 19),
            new Entry("6.vvm", 59304854L, "No.7", "ノーマル", 29),
            new Entry("6.vvm", 59304854L, "No.7", "アナウンス", 30),
            new Entry("6.vvm", 59304854L, "No.7", "読み聞かせ", 31),
            new Entry("7.vvm", 58326212L, "後鬼", "人間ver.", 27),
            new Entry("7.vvm", 58326212L, "後鬼", "ぬいぐるみver.", 28),
            new Entry("8.vvm", 59304782L, "WhiteCUL", "ノーマル", 23),
            new Entry("8.vvm", 59304782L, "WhiteCUL", "たのしい", 24),
            new Entry("8.vvm", 59304782L, "WhiteCUL", "かなしい", 25),
            new Entry("8.vvm", 59304782L, "WhiteCUL", "びえーん", 26),
            new Entry("9.vvm", 58328935L, "白上虎太郎", "ふつう", 12),
            new Entry("9.vvm", 58328935L, "白上虎太郎", "わーい", 32),
            new Entry("9.vvm", 58328935L, "白上虎太郎", "びくびく", 33),
            new Entry("9.vvm", 58328935L, "白上虎太郎", "おこ", 34),
            new Entry("9.vvm", 58328935L, "白上虎太郎", "びえーん", 35),
            new Entry("10.vvm", 58327087L, "玄野武宏", "喜び", 39),
            new Entry("10.vvm", 58327087L, "玄野武宏", "ツンギレ", 40),
            new Entry("10.vvm", 58327087L, "玄野武宏", "悲しみ", 41),
            new Entry("10.vvm", 58327087L, "ちび式じい", "ノーマル", 42),
            new Entry("11.vvm", 61687324L, "櫻歌ミコ", "ノーマル", 43),
            new Entry("11.vvm", 61687324L, "櫻歌ミコ", "第二形態", 44),
            new Entry("11.vvm", 61687324L, "櫻歌ミコ", "ロリ", 45),
            new Entry("11.vvm", 61687324L, "ナースロボ＿タイプＴ", "ノーマル", 47),
            new Entry("11.vvm", 61687324L, "ナースロボ＿タイプＴ", "楽々", 48),
            new Entry("11.vvm", 61687324L, "ナースロボ＿タイプＴ", "恐怖", 49),
            new Entry("11.vvm", 61687324L, "ナースロボ＿タイプＴ", "内緒話", 50),
            new Entry("12.vvm", 59305189L, "†聖騎士 紅桜†", "ノーマル", 51),
            new Entry("12.vvm", 59305189L, "雀松朱司", "ノーマル", 52),
            new Entry("12.vvm", 59305189L, "麒ヶ島宗麟", "ノーマル", 53),
            new Entry("13.vvm", 61686018L, "春歌ナナ", "ノーマル", 54),
            new Entry("13.vvm", 61686018L, "猫使アル", "ノーマル", 55),
            new Entry("13.vvm", 61686018L, "猫使アル", "おちつき", 56),
            new Entry("13.vvm", 61686018L, "猫使アル", "うきうき", 57),
            new Entry("13.vvm", 61686018L, "猫使ビィ", "ノーマル", 58),
            new Entry("13.vvm", 61686018L, "猫使ビィ", "おちつき", 59),
            new Entry("13.vvm", 61686018L, "猫使ビィ", "人見知り", 60),
            new Entry("14.vvm", 66281498L, "栗田まろん", "ノーマル", 67),
            new Entry("14.vvm", 66281498L, "あいえるたん", "ノーマル", 68),
            new Entry("14.vvm", 66281498L, "満別花丸", "ノーマル", 69),
            new Entry("14.vvm", 66281498L, "満別花丸", "元気", 70),
            new Entry("14.vvm", 66281498L, "満別花丸", "ささやき", 71),
            new Entry("14.vvm", 66281498L, "満別花丸", "ぶりっ子", 72),
            new Entry("14.vvm", 66281498L, "満別花丸", "ボーイ", 73),
            new Entry("14.vvm", 66281498L, "琴詠ニア", "ノーマル", 74),
            new Entry("15.vvm", 67265793L, "ずんだもん", "ヘロヘロ", 75),
            new Entry("15.vvm", 67265793L, "ずんだもん", "なみだめ", 76),
            new Entry("15.vvm", 67265793L, "青山龍星", "ノーマル", 13),
            new Entry("15.vvm", 67265793L, "青山龍星", "熱血", 81),
            new Entry("15.vvm", 67265793L, "青山龍星", "不機嫌", 82),
            new Entry("15.vvm", 67265793L, "青山龍星", "喜び", 83),
            new Entry("15.vvm", 67265793L, "青山龍星", "しっとり", 84),
            new Entry("15.vvm", 67265793L, "青山龍星", "かなしみ", 85),
            new Entry("15.vvm", 67265793L, "青山龍星", "囁き", 86),
            new Entry("15.vvm", 67265793L, "もち子さん", "ノーマル", 20),
            new Entry("15.vvm", 67265793L, "もち子さん", "セクシー／あん子", 66),
            new Entry("15.vvm", 67265793L, "もち子さん", "泣き", 77),
            new Entry("15.vvm", 67265793L, "もち子さん", "怒り", 78),
            new Entry("15.vvm", 67265793L, "もち子さん", "喜び", 79),
            new Entry("15.vvm", 67265793L, "もち子さん", "のんびり", 80),
            new Entry("15.vvm", 67265793L, "小夜/SAYO", "ノーマル", 46),
            new Entry("16.vvm", 59303880L, "後鬼", "人間（怒り）ver.", 87),
            new Entry("16.vvm", 59303880L, "後鬼", "鬼ver.", 88),
            new Entry("17.vvm", 59304258L, "Voidoll", "ノーマル", 89),
            new Entry("18.vvm", 62519486L, "ぞん子", "ノーマル", 90),
            new Entry("18.vvm", 62519486L, "ぞん子", "低血圧", 91),
            new Entry("18.vvm", 62519486L, "ぞん子", "覚醒", 92),
            new Entry("18.vvm", 62519486L, "ぞん子", "実況風", 93),
            new Entry("18.vvm", 62519486L, "中部つるぎ", "ノーマル", 94),
            new Entry("18.vvm", 62519486L, "中部つるぎ", "怒り", 95),
            new Entry("18.vvm", 62519486L, "中部つるぎ", "ヒソヒソ", 96),
            new Entry("18.vvm", 62519486L, "中部つるぎ", "おどおど", 97),
            new Entry("18.vvm", 62519486L, "中部つるぎ", "絶望と敗北", 98),
            new Entry("19.vvm", 60021787L, "離途", "ノーマル", 99),
            new Entry("19.vvm", 60021787L, "離途", "シリアス", 101),
            new Entry("19.vvm", 60021787L, "黒沢冴白", "ノーマル", 100),
            new Entry("20.vvm", 60535324L, "ユーレイちゃん", "ノーマル", 102),
            new Entry("20.vvm", 60535324L, "ユーレイちゃん", "甘々", 103),
            new Entry("20.vvm", 60535324L, "ユーレイちゃん", "哀しみ", 104),
            new Entry("20.vvm", 60535324L, "ユーレイちゃん", "ささやき", 105),
            new Entry("20.vvm", 60535324L, "ユーレイちゃん", "ツクモちゃん", 106),
            new Entry("21.vvm", 63195138L, "猫使アル", "つよつよ", 110),
            new Entry("21.vvm", 63195138L, "猫使アル", "へろへろ", 111),
            new Entry("21.vvm", 63195138L, "猫使ビィ", "つよつよ", 112),
            new Entry("21.vvm", 63195138L, "東北ずん子", "ノーマル", 107),
            new Entry("21.vvm", 63195138L, "東北きりたん", "ノーマル", 108),
            new Entry("21.vvm", 63195138L, "東北イタコ", "ノーマル", 109),
            new Entry("22.vvm", 63409684L, "あんこもん", "ノーマル", 113),
            new Entry("22.vvm", 63409684L, "あんこもん", "つよつよ", 114),
            new Entry("22.vvm", 63409684L, "あんこもん", "よわよわ", 115),
            new Entry("22.vvm", 63409684L, "あんこもん", "けだるげ", 116),
            new Entry("23.vvm", 60022581L, "あんこもん", "ささやき", 117),
            new Entry("24.vvm", 60024319L, "夜語トバリ", "ノーマル", 118),
            new Entry("24.vvm", 60024319L, "夜語トバリ", "明るい", 119),
            new Entry("24.vvm", 60024319L, "夜語トバリ", "哀しみ", 120),
            new Entry("24.vvm", 60024319L, "夜語トバリ", "呆れ", 121),
            new Entry("24.vvm", 60024319L, "暁記ミタマ", "ノーマル", 122),
            new Entry("24.vvm", 60024319L, "暁記ミタマ", "怒り", 123),
            new Entry("24.vvm", 60024319L, "暁記ミタマ", "哀しみ", 124),
            new Entry("24.vvm", 60024319L, "暁記ミタマ", "ささやき", 125),
            new Entry("24.vvm", 60024319L, "里石ユカ", "つぼみ", 126),
            new Entry("25.vvm", 60022590L, "ブイブイ・コバコ", "ノーマル", 127),
            new Entry("n0.vvm", 75175864L, "女声1", "ノーマル", 10005),
            new Entry("n0.vvm", 75175864L, "女声2", "ノーマル", 10007),
            new Entry("n0.vvm", 75175864L, "女声3", "ノーマル", 10004),
            new Entry("n0.vvm", 75175864L, "女声4", "ノーマル", 10003),
            new Entry("n0.vvm", 75175864L, "女声5", "ノーマル", 10008),
            new Entry("n0.vvm", 75175864L, "女声6", "ノーマル", 10006),
            new Entry("n0.vvm", 75175864L, "男声1", "ノーマル", 10001),
            new Entry("n0.vvm", 75175864L, "男声2", "ノーマル", 10000),
            new Entry("n0.vvm", 75175864L, "男声3", "ノーマル", 10002),
    };

    static Entry findByStyleId(int styleId) {
        for (Entry e : ENTRIES) if (e.styleId == styleId) return e;
        return null;
    }

    /**
     * クレジット表記。VOICEVOX公式のキャラクター情報（voicevox_resource の
     * policy.md、2027-01-02に確認）が指定する書き方に合わせる。ほとんどは
     * 「VOICEVOX:キャラ名」で、次のキャラだけ違う。
     */
    static String creditFor(String character) {
        switch (character) {
            case "もち子さん": return "VOICEVOX:もち子(cv 明日葉よもぎ)";
            case "Voidoll": return "VOICEVOX:Voidoll(CV:丹下桜)";
            case "ユーレイちゃん": return "VOICEVOX:ユーレイちゃん(CV:神崎零)";
            case "里石ユカ": return "VOICEVOX:里石ユカ（つぼみ）";
            case "女声1": case "女声2": case "女声3":
            case "女声4": case "女声5": case "女声6":
            case "男声1": case "男声2": case "男声3":
                return "VOICEVOX Nemo"; // だれの声かは書かない
            default: return "VOICEVOX:" + character;
        }
    }
}
