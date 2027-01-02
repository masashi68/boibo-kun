package jp.boibokun.tts;

import java.util.Arrays;
import java.util.List;

import jp.hiroshiba.voicevoxcore.AccentPhrase;
import jp.hiroshiba.voicevoxcore.AudioQuery;
import jp.hiroshiba.voicevoxcore.Mora;

/**
 * 1文の音の並び。どのフレームがどの音（音素）の、どのあたりかを持つ。
 * 長さの数え方は、VOICEVOX CORE が公開している計算方法
 * （AudioQuery::frame_length の説明）のとおり。
 */
final class PhonemeFrames {
    /** VOICEVOX の音素。先頭は無音。ほかの文字列は SILENCE として扱う。 */
    static final String[] NAMES = {
            "pau", "A", "E", "I", "N", "O", "U", "a", "b", "by", "ch", "cl", "d",
            "dy", "e", "f", "g", "gw", "gy", "h", "hy", "i", "j", "k", "kw", "ky",
            "m", "my", "n", "ny", "o", "p", "py", "r", "ry", "s", "sh", "t", "ts",
            "ty", "u", "v", "w", "y", "z"};
    static final int SILENCE = 0;
    /** 1つの音を、始め・中・終わりに分ける。 */
    static final int PARTS = 3;

    private static final double FRAME_RATE = 93.75;
    /** 疑問文の語尾で足される母音の長さ（秒）。 */
    private static final double UPSPEAK_SEC = 0.15;
    private static final double UPSPEAK_PITCH = 0.3;
    private static final double UPSPEAK_PITCH_MAX = 6.5;

    /** フレームごとの音素の番号（NAMES の添字）。 */
    int[] phoneme = new int[256];
    /** フレームごとの位置（0から PARTS-1）。 */
    int[] part = new int[256];
    /** フレームごとの声の高さ（Hz）。声帯の震えない音は0。 */
    float[] pitch = new float[256];
    int length;

    private PhonemeFrames() {}

    static PhonemeFrames of(AudioQuery query, boolean upspeak) {
        PhonemeFrames f = new PhonemeFrames();
        float speed = (float) query.speedScale;
        f.add("pau", query.prePhonemeLength, 0, speed);
        for (AccentPhrase phrase : query.accentPhrases) {
            List<Mora> moras = phrase.moras;
            for (Mora m : moras) f.add(m, speed);
            if (upspeak && phrase.isInterrogative && !moras.isEmpty()) {
                Mora end = moras.get(moras.size() - 1);
                if (end.pitch != 0) {
                    f.add(end.vowel, UPSPEAK_SEC, Math.min(
                            end.pitch + UPSPEAK_PITCH, UPSPEAK_PITCH_MAX), speed);
                }
            }
            if (phrase.pauseMora != null) f.add(phrase.pauseMora, speed);
        }
        f.add("pau", query.postPhonemeLength, 0, speed);
        return f;
    }

    private void add(Mora m, float speed) {
        if (m.consonant != null && m.consonantLength != null) {
            add(m.consonant, m.consonantLength, m.pitch, speed);
        }
        add(m.vowel, m.vowelLength, m.pitch, speed);
    }

    private void add(String name, double sec, double logPitch, float speed) {
        // 端数は偶数のほうへ丸める。32ビットの小数で計算する所まで合わせる
        float whole = (float) Math.rint((float) sec * (float) FRAME_RATE);
        int n = (int) Math.rint(whole / speed);
        if (length + n > phoneme.length) {
            int size = Math.max(length + n, phoneme.length * 2);
            phoneme = Arrays.copyOf(phoneme, size);
            part = Arrays.copyOf(part, size);
            pitch = Arrays.copyOf(pitch, size);
        }
        int id = Math.max(SILENCE, Arrays.asList(NAMES).indexOf(name));
        float hz = logPitch > 0 ? (float) Math.exp(logPitch) : 0;
        for (int i = 0; i < n; i++, length++) {
            phoneme[length] = id;
            part[length] = (2 * i + 1) * PARTS / (2 * n);
            pitch[length] = hz;
        }
    }
}
