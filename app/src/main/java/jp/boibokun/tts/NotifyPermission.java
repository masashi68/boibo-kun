package jp.boibokun.tts;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;

/** 「オフになったら知らせる」通知の許可（Android 13以降）。 */
final class NotifyPermission {
    private static final int REQUEST = 5401;
    private static final int REQUEST_BY_BUTTON = 5402;
    private static boolean couldExplainBefore;

    private NotifyPermission() {}

    /** スイッチを入れたついでに求める。許可済み・不要なら何もしない。 */
    static void request(Activity a) {
        request(a, REQUEST);
    }

    /** ボタンから求める。もう聞けない状態なら、通知の設定画面を開く。 */
    static void requestByButton(Activity a) {
        request(a, REQUEST_BY_BUTTON);
    }

    private static void request(Activity a, int code) {
        if (Build.VERSION.SDK_INT < 33
                || SelectionReadService.canPostNotifications(a)) return;
        couldExplainBefore = a.shouldShowRequestPermissionRationale(
                Manifest.permission.POST_NOTIFICATIONS);
        a.requestPermissions(
                new String[]{Manifest.permission.POST_NOTIFICATIONS}, code);
    }

    /**
     * 以前に何度か断っていると、Androidは確認を出さずにすぐ「不許可」を返す。
     * そのままではボタンを押しても何も起きないので、設定画面へ案内する。
     */
    static void onResult(Activity a, int code) {
        if (code != REQUEST_BY_BUTTON || Build.VERSION.SDK_INT < 33
                || SelectionReadService.canPostNotifications(a)) return;
        if (!couldExplainBefore && !a.shouldShowRequestPermissionRationale(
                Manifest.permission.POST_NOTIFICATIONS)) {
            Ui.open(a, new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, a.getPackageName()));
        }
    }
}
