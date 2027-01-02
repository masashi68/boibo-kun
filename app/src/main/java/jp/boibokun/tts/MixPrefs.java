package jp.boibokun.tts;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

/** 声を混ぜる設定（普段はオフ）と、組み合わせごとの音色の差の置き場所。 */
final class MixPrefs {
    private static final String TAG = "BoiboKun";
    private static final String ON_KEY = "mixOn";
    private static final String PARTNER_KEY = "mixPartner";
    private static final String PERCENT_KEY = "mixPercent";

    /** 直前に使った記録。読むたびにファイルを開かないため。 */
    private static String cachedName;
    private static MixProfile cached;

    private MixPrefs() {}

    static boolean isOn(Context c) {
        return VoicePrefs.prefs(c).getBoolean(ON_KEY, false);
    }

    static void setOn(Context c, boolean on) {
        VoicePrefs.prefs(c).edit().putBoolean(ON_KEY, on).apply();
    }

    static int percent(Context c) {
        int v = VoicePrefs.prefs(c).getInt(PERCENT_KEY, VoiceMix.STANDARD);
        return Math.max(VoiceMix.MIN, Math.min(VoiceMix.MAX, v));
    }

    static void setPercent(Context c, int percent) {
        VoicePrefs.prefs(c).edit().putInt(PERCENT_KEY, percent).apply();
    }

    static void setPartner(Context c, VoiceCatalog.Entry partner) {
        VoicePrefs.prefs(c).edit().putInt(PARTNER_KEY, partner.styleId).apply();
    }

    /** 選んである相手。まだ選んでいないか、今の声とは混ぜられないなら null。 */
    static VoiceCatalog.Entry partner(Context c) {
        SharedPreferences p = VoicePrefs.prefs(c);
        if (!p.contains(PARTNER_KEY)) return null;
        VoiceCatalog.Entry e = VoiceCatalog.findByStyleId(p.getInt(PARTNER_KEY, 0));
        return MixRules.allowed(VoicePrefs.selectedEntry(c), e) ? e : null;
    }

    /**
     * 読み上げに使う混ぜ方。オフのとき、混ぜられない組のとき、準備
     * （MixMaker）がまだのときは null で、いつもの声のまま読む。
     */
    static VoiceMix current(Context c) {
        if (!isOn(c)) return null;
        VoiceCatalog.Entry base = VoicePrefs.selectedEntry(c);
        VoiceCatalog.Entry partner = partner(c);
        if (partner == null || !isReady(c, base, partner)) return null;
        return new VoiceMix(base.styleId, partner.styleId, percent(c));
    }

    // ---- 音色の差の記録 ----

    private static File file(Context c, int baseId, int partnerId) {
        return new File(c.getFilesDir(), "voicevox/mix/v" + MixProfile.VERSION
                + "-" + baseId + "-" + partnerId + ".bin");
    }

    static boolean isReady(Context c, VoiceCatalog.Entry base,
            VoiceCatalog.Entry partner) {
        return file(c, base.styleId, partner.styleId).length() > 0;
    }

    static synchronized void save(Context c, VoiceCatalog.Entry base,
            VoiceCatalog.Entry partner, MixProfile profile) throws IOException {
        File f = file(c, base.styleId, partner.styleId);
        f.getParentFile().mkdirs();
        File tmp = new File(f.getPath() + ".tmp");
        try (DataOutputStream out = new DataOutputStream(
                new BufferedOutputStream(new FileOutputStream(tmp)))) {
            profile.write(out);
        }
        if (!tmp.renameTo(f)) throw new IOException("rename failed: " + f);
        cachedName = null;
    }

    /** この混ぜ方に使う記録。読めなければ消して null（次に作り直す）。 */
    static synchronized MixProfile profile(Context c, VoiceMix mix) {
        File f = file(c, mix.baseStyleId, mix.partnerStyleId);
        if (f.getName().equals(cachedName)) return cached;
        try (DataInputStream in = new DataInputStream(
                new BufferedInputStream(new FileInputStream(f)))) {
            cached = MixProfile.read(in);
            cachedName = f.getName();
            return cached;
        } catch (IOException e) {
            Log.e(TAG, "mix profile broken: " + f, e);
            f.delete();
            return null;
        }
    }
}
