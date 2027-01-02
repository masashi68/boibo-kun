package jp.boibokun.tts;

import android.content.Context;
import java.util.*;

/** 合成の代わり。1フレームごとに「何番目の文の何フレーム目か」を書いた音を返す。 */
final class VoicevoxEngine {
    static final int SAMPLE_RATE = 24000;
    static final int FRAME_BYTES = 512;
    /** 1文字の長さ（フレーム）と、1フレームを作る時間（ms）。 */
    static final int PER_CHAR = 14;
    static volatile double cost = 1;
    static volatile String failOn;
    static final List<String> SENTENCES = Collections.synchronizedList(new ArrayList<>());
    static final List<String> REQUESTS = Collections.synchronizedList(new ArrayList<>());
    static final List<String> TUNINGS = Collections.synchronizedList(new ArrayList<>());
    static final List<Integer> SIZES = Collections.synchronizedList(new ArrayList<>());

    static final class Speech {
        final int id, frames;
        Speech(int id, int frames) { this.id = id; this.frames = frames; }
    }

    static boolean isInitialized() { return true; }
    static VoicevoxEngine get(Context c) { return new VoicevoxEngine(); }

    Speech prepare(String text, int rate, int pitch, VoiceTuning v) throws Exception {
        TUNINGS.add(v.summary());
        if (text.equals(failOn)) throw new Exception("failed: " + text);
        REQUESTS.add(text + "|" + rate + "|" + pitch);
        synchronized (SENTENCES) {
            SENTENCES.add(text);
            return new Speech(SENTENCES.size() - 1, text.length() * PER_CHAR);
        }
    }

    byte[] render(Speech s, int from, int to, SpeechPace pace) throws Exception {
        if (from < 0 || to > s.frames || from >= to) throw new Exception("range");
        double ms = (to - from + SpeechPace.EXTRA) * cost;
        SIZES.add(to - from);
        Thread.sleep((long) ms);
        pace.record(to - from, ms);
        byte[] b = new byte[(to - from) * FRAME_BYTES];
        for (int f = from; f < to; f++) {
            int at = (f - from) * FRAME_BYTES;
            b[at] = (byte) s.id; b[at + 1] = (byte) (s.id >> 8); b[at + 4] = 1;
            b[at + 2] = (byte) f; b[at + 3] = (byte) (f >> 8);
        }
        return b;
    }
}
