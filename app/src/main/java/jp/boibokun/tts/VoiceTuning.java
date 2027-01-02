package jp.boibokun.tts;

/**
 * 声の調整（抑揚・高さ・音量・間・疑問文の語尾）の値ひとそろい。
 * VOICEVOX CORE の AudioQuery と合成オプションで変えられる項目のうち、
 * 読み上げで意味のあるものを全部持つ。速さは VoicePrefs.speedPercent。
 * 出力の周波数とステレオは、聞こえ方が変わらないので対象にしない。
 *
 * 変更できないオブジェクトなので、読み始めに1つ取り出して最後まで使えば、
 * 途中で設定が変わっても1回の読み上げの中で声が混ざらない。
 * Androidの部品を使わないので、tests/tuning で確かめられる。
 */
final class VoiceTuning {
    /** 数で変える項目。値は整数で持つ。範囲はVOICEVOXのエディタと同じ。 */
    enum Item {
        INTONATION("tuneIntonation", "抑揚", 0, 200, 100, 5),
        // 1 = VOICEVOXの音高 0.01
        PITCH("tunePitch", "高さ", -15, 15, 0, 1),
        // 0%は無音になり故障と見分けがつかないので、下は10%まで
        VOLUME("tuneVolume", "音量", 10, 200, 100, 5),
        // 「文と文の間」と「読み始めの間」は 1 = 0.01秒。標準は、
        // 調整機能が付く前の固定値
        GAP("tuneGap", "文と文の間", 0, 150, 3, 5),
        PAUSE("tunePause", "「、」の間", 0, 200, 100, 10),
        LEAD("tuneLead", "読み始めの間", 0, 150, 1, 5);

        final String key;
        final String name;
        final int min;
        final int max;
        final int standard;
        /** −/＋ ボタン1回分。 */
        final int step;

        Item(String key, String name, int min, int max, int standard, int step) {
            this.key = key;
            this.name = name;
            this.min = min;
            this.max = max;
            this.standard = standard;
            this.step = step;
        }

        int clamp(int v) {
            return Math.max(min, Math.min(max, v));
        }

        /** 画面に出す値。 */
        String text(int v) {
            switch (this) {
                case PITCH: return v > 0 ? "+" + v : String.valueOf(v);
                case GAP:
                case LEAD: return v / 100 + "." + v / 10 % 10 + v % 10 + "秒";
                default: return v + "%";
            }
        }
    }

    static final VoiceTuning STANDARD = new VoiceTuning(standards(), true, null);

    /** 前の読み上げからこれだけ空いたら、次を「読み始め」とみなす。 */
    static final long LEAD_AFTER_MS = 1500;

    /** 読点で分けて合成した所に入れる間（秒）。丸ごと合成したときに近い長さ。 */
    private static final double COMMA_SEC = 0.15;

    private final int[] values;
    /**
     * 「？」で終わる文の語尾を上げるか。VOICEVOX本来の既定はオン。CORE 0.17.3 の
     * Java版だけは指定しないとオフになるので、合成のたびに必ず指定する。
     */
    final boolean upspeak;
    /** 声の混ぜ方。混ぜないなら null。声の選び方なので、「標準」かどうかには数えない。 */
    final VoiceMix mix;

    private VoiceTuning(int[] values, boolean upspeak, VoiceMix mix) {
        this.values = values;
        this.upspeak = upspeak;
        this.mix = mix;
    }

    private static int[] standards() {
        Item[] items = Item.values();
        int[] v = new int[items.length];
        for (Item i : items) v[i.ordinal()] = i.standard;
        return v;
    }

    int get(Item item) {
        return values[item.ordinal()];
    }

    VoiceTuning with(Item item, int value) {
        int[] v = values.clone();
        v[item.ordinal()] = item.clamp(value);
        return new VoiceTuning(v, upspeak, mix);
    }

    VoiceTuning withUpspeak(boolean on) {
        return new VoiceTuning(values, on, mix);
    }

    VoiceTuning withMix(VoiceMix mix) {
        return new VoiceTuning(values, upspeak, mix);
    }

    boolean isStandard() {
        return valuesKey().equals(STANDARD.valuesKey());
    }

    /** 同じ音になる調整なら同じ文字列。先読みした音を使えるかの判定用。 */
    String key() {
        return valuesKey() + (mix == null ? "" : mix.key());
    }

    private String valuesKey() {
        return java.util.Arrays.toString(values) + upspeak;
    }

    /** 標準から変えた項目だけを並べた文。全部標準なら空。 */
    String summary() {
        StringBuilder b = new StringBuilder();
        for (Item i : Item.values()) {
            if (get(i) == i.standard) continue;
            b.append(b.length() > 0 ? "・" : "").append(i.name).append(' ')
                    .append(i.text(get(i)));
        }
        if (!upspeak) b.append(b.length() > 0 ? "・" : "").append("語尾上げ オフ");
        return b.toString();
    }

    // ---- 音の前後に足す無音 ----
    // 標準より長い分は、合成に含めず後から足す。合成に含めると、無音にも
    // 合成の時間がかかり、読み始めが遅くなるため。

    /** 合成に含める、文の前の無音（秒）。 */
    double querySecBefore() {
        return Math.min(get(Item.LEAD), Item.LEAD.standard) / 100.0;
    }

    /** 合成に含める、文の後の無音（秒）。 */
    double querySecAfter() {
        return Math.min(get(Item.GAP), Item.GAP.standard) / 100.0;
    }

    /** しばらく黙っていた後の読み始めに、先に鳴らす無音（バイト数）。 */
    int leadBytes(int speechRate) {
        return bytes((get(Item.LEAD) - Item.LEAD.standard) / 100.0, speechRate);
    }

    /**
     * この文の後に足す無音（バイト数）。標準なら0。読点で切った所は文の終わり
     * ではないので、「、」の間を長くした分だけ足す。
     */
    int gapBytes(String sentence, int speechRate) {
        if (endsWithComma(sentence)) {
            return Math.max(0, commaBytes(speechRate) - STANDARD.commaBytes(speechRate));
        }
        // 区切りの無いまま80字で切った所（BoiboTtsService.splitSentences）
        if (sentence.length() >= 80 && Character.isLetterOrDigit(
                sentence.charAt(sentence.length() - 1))) {
            return 0;
        }
        return bytes((get(Item.GAP) - Item.GAP.standard) / 100.0, speechRate);
    }

    /** 読点で分けて合成した所に入れる間（バイト数）。 */
    int commaBytes(int speechRate) {
        return bytes(COMMA_SEC * get(Item.PAUSE) / 100.0, speechRate);
    }

    private static boolean endsWithComma(String s) {
        return s.endsWith("、") || s.endsWith("，") || s.endsWith(",");
    }

    /** 間も、VOICEVOXと同じく速さに合わせて伸び縮みさせる。 */
    private static int bytes(double sec, int speechRate) {
        if (sec <= 0) return 0;
        return (int) (sec * VoicevoxEngine.SAMPLE_RATE / speedScale(speechRate)) * 2;
    }

    /**
     * 標準より間を長くした分、再生がどれだけ延びうるか（ミリ秒、多めの見積もり）。
     * 再生が固まったかどうかの見張りが、長い間を固まったと取り違えないため。
     */
    long extraMs(String text, int speechRate) {
        int gaps = 1;
        int commas = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ("。！？!?\n".indexOf(c) >= 0) gaps++;
            else if ("、，,・：:".indexOf(c) >= 0) commas++;
        }
        double ms = Math.max(0, get(Item.LEAD) - Item.LEAD.standard) * 10.0
                + gaps * Math.max(0, get(Item.GAP) - Item.GAP.standard) * 10.0
                // 「、」1つの標準の間は0.5秒以内とみる
                + commas * Math.max(0, get(Item.PAUSE) - 100) * 5.0;
        return (long) (ms / speedScale(speechRate));
    }

    /**
     * 速さの指定（100 = 等速）を倍率にする。上限は画面設定の最大300%に
     * 合わせる。VOICEVOX CORE 0.17.3 の AudioQuery.validate() が speedScale に
     * 課すのは「負・NaN・±infinityでないこと」だけで、2.0超も許容される
     * （同梱core-srcのAudioQuery.java）。
     */
    static double speedScale(int speechRate) {
        return Math.max(0.5, Math.min(3.0, speechRate / 100.0));
    }
}
