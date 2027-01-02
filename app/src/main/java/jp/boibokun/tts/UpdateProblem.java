package jp.boibokun.tts;

import java.io.IOException;

/** 更新を続けられない理由。getMessage() を、そのまま画面に出す。 */
final class UpdateProblem extends IOException {
    /** もう一度ダウンロードすれば、うまくいくかもしれないか。 */
    final boolean again;

    UpdateProblem(String message) {
        this(message, true);
    }

    private UpdateProblem(String message, boolean again) {
        super(message);
        this.again = again;
    }

    /** 公開されているファイルのほうが違っていて、取り直しても入れられない。 */
    static UpdateProblem wrongFile(String message) {
        return new UpdateProblem(message + "いまの版は、このまま使えます。", false);
    }
}
