package android.speech.tts;
import java.util.List;
public abstract class TextToSpeechService extends android.content.Context {
    public void onCreate() { }
    public void onDestroy() { }
    protected abstract int onIsLanguageAvailable(String l, String c, String v);
    protected abstract String[] onGetLanguage();
    protected abstract int onLoadLanguage(String l, String c, String v);
    protected abstract void onStop();
    protected abstract void onSynthesizeText(SynthesisRequest r, SynthesisCallback c);
    public List<Voice> onGetVoices() { return null; }
    public int onLoadVoice(String n) { return 0; }
    public int onIsValidVoiceName(String n) { return 0; }
    public String onGetDefaultVoiceNameFor(String l, String c, String v) { return null; }
}
