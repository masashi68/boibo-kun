package jp.boibokun.tts;
import android.content.Context;
class VoicePrefs {
    static volatile VoiceTuning tuning = VoiceTuning.STANDARD;
    static VoiceTuning tuning(Context c) { return tuning; }
}
