package jp.boibokun.tts;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

/**
 * アプリ更新直後の検知。
 * Android（機種によっては特に）はアプリ更新時にユーザー補助サービスを
 * オフにすることがあり、アプリ自身では再有効化できない。
 * 更新前にサービスが接続されていた、または自動読み上げスイッチが
 * オンなのに、更新後にサービスが無効になっていたら、
 * 切断を記録して通知で知らせる（タップでユーザー補助設定へ）。
 * 通知権限が無い場合はメイン画面の警告表示が代替になる。
 */
public class PackageReplacedReceiver extends BroadcastReceiver {
    private static final String TAG = "BoiboKun";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null
                || !Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) {
            return;
        }
        try {
            SharedPreferences prefs = context.getSharedPreferences(
                    SelectionReadService.AUTO_PREFS, Context.MODE_PRIVATE);
            boolean autoOn = prefs.getBoolean(SelectionReadService.AUTO_KEY, false)
                    || prefs.getBoolean(SelectionReadService.AUTO_LINE_KEY, false);
            long connectedAt = prefs.getLong(
                    SelectionReadService.SERVICE_CONNECTED_AT_KEY, 0);
            long disconnectedAt = prefs.getLong(
                    SelectionReadService.SERVICE_DISCONNECTED_AT_KEY, 0);
            // 更新直前に接続されていたか（更新で落とされると onUnbind が
            // 来ないため、接続時刻が切断時刻より新しいまま残る）
            boolean wasConnected = connectedAt > disconnectedAt;
            boolean enabled = SelectionReadService.isServiceEnabled(context);
            Log.i(TAG, "package replaced: autoOn=" + autoOn
                    + " wasConnected=" + wasConnected + " enabled=" + enabled);
            if (!enabled && (autoOn || wasConnected)) {
                SelectionReadService.recordServiceDisconnected(context);
                SelectionReadService.notifyServiceOff(context);
            }
            StatusWidgetProvider.refresh(context);
            // 更新に使ったファイル（約110MB）は、もう要らない
            Updates.clear(context);
        } catch (Exception e) {
            Log.e(TAG, "package replaced check failed", e);
        }
    }
}
