package jp.boibokun.tts;
import android.content.Context;
import jp.hiroshiba.voicevoxcore.AudioQuery;
import jp.hiroshiba.voicevoxcore.blocking.*;
/** 読み方の辞書の代わり（中身は tests/yomi で調べる）。文をそのまま渡す。 */
final class YomiDict {
    static YomiDict get(Context c) { return new YomiDict(); }
    void attach(OpenJtalk o) { }
    AudioQuery query(Synthesizer s, String text, int style)
            throws Exception {
        return s.createAudioQuery(text, style);
    }
}
