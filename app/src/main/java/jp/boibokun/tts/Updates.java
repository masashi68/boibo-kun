package jp.boibokun.tts;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.Log;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * 新しい版を調べ、ダウンロードし、Androidのインストール画面に渡す。
 * 入れるかどうかは、必ずその画面で利用者が決める（勝手には入れ替えない）。
 *
 * 調べるのは、このアプリの画面を開いたときだけ。読み上げの部品
 * （SelectionReadService、BoiboTtsService）からは呼ばない。通信と確認は、
 * 読み上げの邪魔をしないよう、優先度を下げた別のスレッドで行う。
 */
final class Updates {
    private static final String TAG = "BoiboKun";
    private static final String PREFS = "update";
    private static final String AUTO_KEY = "auto";
    private static final String TRIED_AT_KEY = "triedAt";
    private static final String ASKED_AT_KEY = "askedAt";
    private static final String TAG_KEY = "tag";
    private static final String URL_KEY = "url";
    private static final String BYTES_KEY = "bytes";
    private static final String SHA_KEY = "sha256";
    /** 自動で確かめる間隔。うまくいかなかったときは1時間後から。 */
    private static final long DAY_MS = 24 * 60 * 60 * 1000L;
    private static final long RETRY_MS = 60 * 60 * 1000L;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** 接続を開くところ。画面のテストでは代用品にする。 */
    static GitHub.Opener opener = url -> (HttpURLConnection) url.openConnection();

    /** 調べている・ダウンロードしている1回分。画面を離れても続く。 */
    private static final class Job {
        UpdateState.Phase phase;
        long done;
        volatile boolean cancelled;
    }

    // 以下はメインスレッドだけで読み書きする
    private static Job job;
    private static UpdateProblem problem;
    private static boolean opened;
    /** いま見えている画面。変わったことがあれば知らせる。 */
    private static Activity screen;
    private static Runnable onChange;

    private Updates() {}

    // ---- いまの状態 ----

    /** 「0.6.32」の形。分からなければ null。 */
    static String current(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    static UpdateState state(Context c) {
        Release latest = latest(c);
        return UpdateState.of(current(c), askedAt(c) > 0, latest,
                job == null ? UpdateState.Phase.IDLE : job.phase,
                job == null ? 0 : job.done,
                latest != null && latest.hasApk() && apk(c, latest).exists(),
                opened, c.getPackageManager().canRequestPackageInstalls(), problem);
    }

    /** ダウンロード中なら進みぐあい（0〜100）、そうでなければ -1。 */
    static int percent(Context c) {
        Release latest = latest(c);
        return job == null || latest == null || job.phase != UpdateState.Phase.DOWNLOADING
                ? -1 : (int) (100 * job.done / latest.bytes);
    }

    /** 最初の画面に出す、新しい版。無いとき、自動がオフのときは null。 */
    static Release notice(Context c) {
        if (!isAuto(c)) return null;
        Release latest = latest(c);
        return latest != null && latest.hasApk() && latest.isNewerThan(current(c))
                ? latest : null;
    }

    /** 前に聞いたときの、公開されている最新の版。 */
    static Release latest(Context c) {
        SharedPreferences p = prefs(c);
        String tag = p.getString(TAG_KEY, "");
        return tag.isEmpty() ? null : new Release(tag, p.getString(URL_KEY, ""),
                p.getLong(BYTES_KEY, 0), p.getString(SHA_KEY, ""));
    }

    /** 最後に聞けた時刻。まだなら0。 */
    static long askedAt(Context c) {
        return prefs(c).getLong(ASKED_AT_KEY, 0);
    }

    static boolean isAuto(Context c) {
        return prefs(c).getBoolean(AUTO_KEY, true);
    }

    static void setAuto(Context c, boolean on) {
        prefs(c).edit().putBoolean(AUTO_KEY, on).apply();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---- 画面とのつながり ----

    static void watch(Activity a, Runnable change) {
        screen = a;
        onChange = change;
    }

    static void unwatch(Activity a) {
        if (screen != a) return;
        screen = null;
        onChange = null;
    }

    private static void changed() {
        if (onChange != null) onChange.run();
    }

    // ---- 調べる ----

    /** 画面を開いたときに呼ぶ。前に調べてから1日たっていなければ何もしない。 */
    static void checkDaily(Context c) {
        if (job != null || !isAuto(c)) return;
        SharedPreferences p = prefs(c);
        long now = System.currentTimeMillis();
        long asked = now - p.getLong(ASKED_AT_KEY, 0);
        long tried = now - p.getLong(TRIED_AT_KEY, 0);
        // 時計を戻したときは負になる。そのときも調べる
        if (asked >= 0 && asked < DAY_MS || tried >= 0 && tried < RETRY_MS) return;
        check(c, false);
    }

    /** ボタンから。すぐに調べる。 */
    static void checkNow(Context c) {
        if (job == null) check(c, true);
    }

    private static void check(Context c, boolean byButton) {
        Context app = c.getApplicationContext();
        prefs(app).edit().putLong(TRIED_AT_KEY, System.currentTimeMillis()).apply();
        start(UpdateState.Phase.CHECKING);
        background(job, j -> {
            clearParts(app);
            Release r = new GitHub(opener).latest();
            MAIN.post(() -> {
                prefs(app).edit()
                        .putLong(ASKED_AT_KEY, System.currentTimeMillis())
                        .putString(TAG_KEY, r == null ? "" : r.tag)
                        .putString(URL_KEY, r == null ? "" : r.apkUrl)
                        .putLong(BYTES_KEY, r == null ? 0 : r.bytes)
                        .putString(SHA_KEY, r == null ? "" : r.sha256)
                        .apply();
                finish(j, null);
            });
        }, byButton);
    }

    // ---- ダウンロードして渡す ----

    /** ファイルがもうあれば、ダウンロードせずに確かめ直して渡す。 */
    static void download(Activity a) {
        Release r = latest(a);
        if (job != null || r == null || !r.hasApk() || !r.isNewerThan(current(a))) return;
        Context app = a.getApplicationContext();
        boolean saved = apk(app, r).exists();
        start(saved ? UpdateState.Phase.VERIFYING : UpdateState.Phase.DOWNLOADING);
        background(job, j -> {
            File apk = apk(app, r);
            if (!saved) {
                clear(app);
                File dir = dir(app);
                dir.mkdirs();
                // Androidが入れるときにも写しを作るので、その分も要る
                long need = r.bytes * 3;
                if (dir.getUsableSpace() < need) {
                    throw new UpdateProblem("空き容量が足りません。"
                            + UpdateState.megabytes(need) + "MBほど空けてから、"
                            + "もう一度押してください。");
                }
                File part = File.createTempFile("apk", ".part", dir);
                try {
                    if (!new GitHub(opener).download(r, part, done -> MAIN.post(() -> {
                        j.done = done;
                        if (job == j) changed();
                    }), () -> j.cancelled)) return;
                    MAIN.post(() -> {
                        if (job != j) return;
                        j.phase = UpdateState.Phase.VERIFYING;
                        changed();
                    });
                    verify(app, part, r);
                    if (!part.renameTo(apk)) throw new UpdateProblem(GitHub.NOT_SAVED);
                } finally {
                    part.delete();
                }
            } else {
                try {
                    if (!GitHub.matches(apk, r)) {
                        throw new UpdateProblem("保存してあったファイルが壊れていたので、"
                                + "消しました。もう一度押すと、ダウンロードし直します。");
                    }
                    verify(app, apk, r);
                } catch (UpdateProblem e) {
                    apk.delete();
                    throw e;
                }
            }
            MAIN.post(() -> {
                if (job != j) return;
                finish(j, null);
                if (screen instanceof UpdateActivity) {
                    openInstaller(screen, r);
                } else {
                    Toast.makeText(app, "新しい版の準備ができました。最初の画面の"
                            + "「アプリの更新」から更新できます", Toast.LENGTH_LONG).show();
                }
            });
        }, true);
    }

    static void cancel() {
        if (job == null || job.phase != UpdateState.Phase.DOWNLOADING) return;
        job.cancelled = true;
        finish(job, null);
    }

    /** Androidのインストール画面を出す。ここから先は利用者とAndroidが決める。 */
    private static void openInstaller(Activity a, Release r) {
        opened = true;
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(UpdateFileProvider.uri(a, apk(a, r)),
                            UpdateFileProvider.APK_TYPE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (Exception e) {
            Log.e(TAG, "installer not opened", e);
            problem = new UpdateProblem("Androidの確認画面を開けませんでした。");
        }
        changed();
    }

    /** 入れてよいファイルか。Androidも入れるときに同じことを調べるが、先に理由を出す。 */
    private static void verify(Context c, File file, Release r) throws UpdateProblem {
        PackageManager pm = c.getPackageManager();
        // Android 9 は、新しいほうの指定だけではファイルの署名を読まない
        int flags = PackageManager.GET_SIGNATURES
                | (Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : 0);
        PackageInfo now;
        try {
            now = pm.getPackageInfo(c.getPackageName(), flags);
        } catch (PackageManager.NameNotFoundException e) {
            throw new IllegalStateException(e); // 自分自身なので起きない
        }
        PackageInfo next = pm.getPackageArchiveInfo(file.getPath(), flags);
        if (next == null) {
            throw new UpdateProblem("ダウンロードしたファイルが壊れていました。"
                    + "入れずに消しました。もう一度試してください。");
        }
        if (!c.getPackageName().equals(next.packageName)) {
            throw UpdateProblem.wrongFile("公開されているファイルが、このアプリの"
                    + "ものではありませんでした。入れずに消しました。");
        }
        if (signers(next).isEmpty() || !signers(next).equals(signers(now))) {
            throw UpdateProblem.wrongFile("公開されているファイルの署名（作った人のしるし）が、"
                    + "いま入っているアプリと違います。上書きできないので、"
                    + "入れずに消しました。");
        }
        if (code(next) <= code(now) || !r.version.equals(next.versionName)) {
            throw UpdateProblem.wrongFile("公開されているファイルの版（v" + next.versionName
                    + "）が、案内の v" + r.version + " と合わないか、いまより"
                    + "新しくありません。入れずに消しました。");
        }
    }

    @SuppressWarnings("deprecation")
    private static long code(PackageInfo p) {
        return Build.VERSION.SDK_INT >= 28 ? p.getLongVersionCode() : p.versionCode;
    }

    @SuppressWarnings("deprecation")
    private static Set<Signature> signers(PackageInfo p) {
        Signature[] s = Build.VERSION.SDK_INT >= 28 && p.signingInfo != null
                ? p.signingInfo.getApkContentsSigners() : p.signatures;
        return s == null ? Collections.emptySet() : new HashSet<>(Arrays.asList(s));
    }

    // ---- 裏の仕事 ----

    private interface Work {
        void run(Job j) throws Exception;
    }

    private static void start(UpdateState.Phase phase) {
        job = new Job();
        job.phase = phase;
        problem = null;
        opened = false;
        changed();
    }

    private static void background(Job j, Work work, boolean byButton) {
        new Thread(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            try {
                work.run(j);
            } catch (Exception e) {
                Log.w(TAG, "update", e);
                UpdateProblem reason = e instanceof UpdateProblem ? (UpdateProblem) e
                        : new UpdateProblem(e instanceof IOException
                                ? "通信できませんでした。電波やWi-Fiを確かめて、"
                                        + "もう一度押してください。"
                                : "思わぬ理由で止まりました。\n" + e);
                // 自動で調べたときの失敗は、何も頼まれていないので画面に出さない
                MAIN.post(() -> finish(j, byButton ? reason : null));
            }
        }, "boibokun-update").start();
    }

    private static void finish(Job j, UpdateProblem reason) {
        if (job != j) return; // やめた後に届いた結果
        job = null;
        problem = reason;
        changed();
    }

    // ---- ファイルの置き場所 ----

    static File dir(Context c) {
        return new File(c.getFilesDir(), "update");
    }

    private static File apk(Context c, Release r) {
        return new File(dir(c), "boibo-kun-" + r.version + ".apk");
    }

    /** ダウンロードしたものを全部消す（更新が終わった後と、取り直す前）。 */
    static void clear(Context c) {
        File[] all = dir(c).listFiles();
        if (all != null) for (File f : all) f.delete();
    }

    /** 途中でアプリが終わって残った、作りかけのファイルを消す。 */
    private static void clearParts(Context c) {
        File[] parts = dir(c).listFiles((d, name) -> name.endsWith(".part"));
        if (parts != null) for (File f : parts) f.delete();
    }
}
