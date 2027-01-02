package jp.boibokun.tts;

import jp.hiroshiba.voicevoxcore.AccentPhrase;
import jp.hiroshiba.voicevoxcore.AudioQuery;

/**
 * 速さ・高さ・声の調整を、合成の直前に AudioQuery へ書き込む。
 * どの入口（Muse・LINE・選択・共有・試聴・読書アプリ）から読むときも、
 * 必ずここを通る。調整が標準なら、調整機能が付く前と同じ値になる
 * （疑問文の語尾上げは AudioQuery でなく合成のオプションなので、ここには無い）。
 */
final class AudioQueryTuner {
    private static final double PITCH_MAX = 0.15;

    private AudioQueryTuner() {}

    /**
     * @param speechRate 速さ（100 = 等速）。読書アプリから呼ばれたときは相手の指定
     * @param pitch      高さの指定（100 = 標準）。読書アプリから呼ばれたときは相手の指定
     */
    static void apply(AudioQuery query, int speechRate, int pitch, VoiceTuning tuning) {
        query.speedScale = VoiceTuning.speedScale(speechRate);
        // 読書アプリ側の高さと、このアプリの高さは足し合わせる。
        // 片方だけ使う人には、その値がそのまま効く。
        double caller = clampPitch((pitch / 100.0 - 1.0) * 0.2);
        query.pitchScale = clampPitch(
                caller + tuning.get(VoiceTuning.Item.PITCH) / 100.0);
        query.intonationScale = tuning.get(VoiceTuning.Item.INTONATION) / 100.0;
        query.volumeScale = tuning.get(VoiceTuning.Item.VOLUME) / 100.0;
        // 標準は 0.01 / 0.03 秒。文の切れ目の無音を短くして間延びを減らす
        query.prePhonemeLength = tuning.querySecBefore();
        query.postPhonemeLength = tuning.querySecAfter();
        // CORE には「、」の間の倍率が無い（ENGINE の pauseLengthScale）ので、
        // ENGINE と同じ計算をここでする
        int pause = tuning.get(VoiceTuning.Item.PAUSE);
        if (pause != 100) {
            for (AccentPhrase phrase : query.accentPhrases) {
                if (phrase.pauseMora != null) {
                    phrase.pauseMora.vowelLength *= pause / 100.0;
                }
            }
        }
    }

    private static double clampPitch(double v) {
        return Math.max(-PITCH_MAX, Math.min(PITCH_MAX, v));
    }
}
