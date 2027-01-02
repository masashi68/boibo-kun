package android.speech.tts;
public final class SynthesisRequest {
    private final String text; private final int rate, pitch;
    public SynthesisRequest(String text, int rate, int pitch) {
        this.text = text; this.rate = rate; this.pitch = pitch;
    }
    public CharSequence getCharSequenceText() { return text; }
    public int getSpeechRate() { return rate; }
    public int getPitch() { return pitch; }
}
