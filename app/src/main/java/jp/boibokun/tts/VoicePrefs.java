package jp.boibokun.tts;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;

/** 選択中の声（キャラクター/スタイル）・読み上げ速度・声の調整の永続化、モデル配置。 */
final class VoicePrefs {
    private static final String PREFS = "voice";
    static final String STYLE_KEY = "styleId";
    static final int DEFAULT_STYLE_ID = 3; // ずんだもん ノーマル（同梱 0.vvm）

    // 読み上げ速度（%）。自動読み上げ・常駐選択読み上げ・PROCESS_TEXT/共有・
    // テスト再生に適用する。TTSエンジン経由（ymo等）は呼び出し側の速度指定を
    // 優先し、この設定では上書きしない。新規インストール時の既定は100%。
    static final int SPEED_MIN = 50;
    static final int SPEED_MAX = 300;
    static final int SPEED_DEFAULT = 100;
    private static final String SPEED_KEY = "speedPercent";

    static int speedPercent(Context context) {
        int v = prefs(context).getInt(SPEED_KEY, SPEED_DEFAULT);
        return Math.max(SPEED_MIN, Math.min(SPEED_MAX, v));
    }

    static void setSpeedPercent(Context context, int percent) {
        int v = Math.max(SPEED_MIN, Math.min(SPEED_MAX, percent));
        prefs(context).edit().putInt(SPEED_KEY, v).apply();
    }

    // 声の調整（抑揚・高さなど）。速さと違い、TTSエンジン経由にも効く。
    private static final String UPSPEAK_KEY = "tuneUpspeak";

    static VoiceTuning tuning(Context context) {
        SharedPreferences p = prefs(context);
        VoiceTuning t = VoiceTuning.STANDARD
                .withUpspeak(p.getBoolean(
                        UPSPEAK_KEY, VoiceTuning.STANDARD.upspeak));
        for (VoiceTuning.Item i : VoiceTuning.Item.values()) {
            t = t.with(i, p.getInt(i.key, i.standard));
        }
        return t.withMix(MixPrefs.current(context));
    }

    static void setTuning(Context context, VoiceTuning tuning) {
        SharedPreferences.Editor e = prefs(context).edit()
                .putBoolean(UPSPEAK_KEY, tuning.upspeak);
        for (VoiceTuning.Item i : VoiceTuning.Item.values()) {
            e.putInt(i.key, tuning.get(i));
        }
        e.apply();
    }

    private VoicePrefs() {}

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static int selectedStyleId(Context context) {
        return prefs(context).getInt(STYLE_KEY, DEFAULT_STYLE_ID);
    }

    static VoiceCatalog.Entry selectedEntry(Context context) {
        VoiceCatalog.Entry e = VoiceCatalog.findByStyleId(selectedStyleId(context));
        return e != null ? e : VoiceCatalog.findByStyleId(DEFAULT_STYLE_ID);
    }

    static void select(Context context, VoiceCatalog.Entry entry) {
        prefs(context).edit()
                .putInt(STYLE_KEY, entry.styleId)
                .putString("character", entry.character)
                .putString("styleName", entry.styleName)
                .putString("file", entry.file)
                .apply();
    }

    /** モデル保存先（アプリ内部ストレージ）。同梱 0.vvm もここへ展開される。 */
    static File modelDir(Context context) {
        return new File(context.getFilesDir(), "voicevox/model");
    }

    static File modelFile(Context context, String fileName) {
        return new File(modelDir(context), fileName);
    }

    /** ダウンロード済み（同梱含む）かどうか。サイズ一致まで見る。 */
    static boolean isDownloaded(Context context, VoiceCatalog.Entry entry) {
        if (VoiceCatalog.BUNDLED_FILE.equals(entry.file)) return true;
        File f = modelFile(context, entry.file);
        return f.exists() && f.length() == entry.sizeBytes;
    }
}
