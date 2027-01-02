package jp.hiroshiba.voicevoxcore;
import java.util.*;
/** CORE 0.17.3 の AudioQuery の代用品。項目名・型・既定値は本物に合わせる。 */
public final class AudioQuery {
    public List<AccentPhrase> accentPhrases = new ArrayList<>();
    public double speedScale = 1.0, pitchScale = 0.0, intonationScale = 1.0;
    public double volumeScale = 1.0, prePhonemeLength = 0.1, postPhonemeLength = 0.1;
    public int outputSamplingRate = 24000;
    public boolean outputStereo;
}
