package jp.boibokun.tts;

import java.util.Map;

/** 診断をコピーするときの文。画面と同じ見出しを、同じ順に並べる。 */
final class DiagText {
    /** コピーする前に読む、何が入るかの説明。lineBody は「LINEの本文も診断に残す」。 */
    static String copyNote(boolean lineBody) {
        return lineBody
                ? "「LINEの本文も診断に残す」がオンなので、相手の発言もコピーに入ります。"
                        + "貼る先に気をつけてください。"
                : "下の記録を全部コピーします。Museの文の書き出しは入りますが、LINEは文字数"
                        + "だけです（本文を残す設定をオンにしていた間の分は、消えるまで入ります）。";
    }

    /**
     * 全部をつないだ文。summary は版と設定、sections は見出しと中身（画面の順）。
     * 記録には時刻しか無いので、コピーした日時を先頭に付ける。
     */
    static String all(String copiedAt, CharSequence summary,
            Map<String, ? extends CharSequence> sections) {
        StringBuilder out = new StringBuilder("読み上げボイボ君の診断 ")
                .append(copiedAt).append('\n').append(summary).append('\n');
        for (Map.Entry<String, ? extends CharSequence> s : sections.entrySet()) {
            out.append("\n■ ").append(s.getKey()).append('\n').append(s.getValue()).append('\n');
        }
        return out.toString();
    }
}
