package jp.boibokun.tts;

/**
 * 声の混ぜ方（モーフィング）。元の声・混ぜる相手・割合。
 * 変更できないオブジェクトで、声の調整（VoiceTuning）と一緒に読み始めに
 * 1つ取り出して最後まで使う。
 */
final class VoiceMix {
    static final int MIN = 0;
    static final int MAX = 100;
    static final int STANDARD = 50;

    final int baseStyleId;
    final int partnerStyleId;
    /** 混ぜる割合（%）。0で元の声、100で相手の音色。 */
    final int percent;

    VoiceMix(int baseStyleId, int partnerStyleId, int percent) {
        this.baseStyleId = baseStyleId;
        this.partnerStyleId = partnerStyleId;
        this.percent = Math.max(MIN, Math.min(MAX, percent));
    }

    /** 同じ音になる混ぜ方なら同じ文字列。 */
    String key() {
        return baseStyleId + "+" + partnerStyleId + "@" + percent;
    }
}
