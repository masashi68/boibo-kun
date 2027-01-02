package jp.hiroshiba.voicevoxcore.blocking;
import jp.hiroshiba.voicevoxcore.AudioQuery;
public class Synthesizer {
    public AudioQuery createAudioQuery(String text, int styleId) {
        return new AudioQuery(text);
    }
    public AudioQuery createAudioQueryFromKana(String kana, int styleId) {
        if (kana.contains("失")) throw new IllegalArgumentException(kana);
        return new AudioQuery("記法:" + kana);
    }
}
