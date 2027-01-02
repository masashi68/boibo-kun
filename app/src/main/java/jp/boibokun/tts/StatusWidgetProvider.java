package jp.boibokun.tts;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.provider.Settings;
import android.widget.RemoteViews;

/**
 * ホーム画面ウィジェット: 常駐読み上げ（ユーザー補助）のオン/オフと、
 * 自動で読むアプリの表示。
 * ユーザー補助ショートカットボタンはオン/オフで見た目が変わらず
 * 見分けがつかないため、こちらで一目で分かるようにする。
 * サービスがオフのときはサービス自身のオーバーレイも出せないので、
 * オフ表示はこのウィジェットが担う。
 * タップで、有効ならメイン画面、無効ならユーザー補助設定を開く。
 * 状態変化時（サービス接続/切断・更新直後・メイン画面表示・
 * 自動読み上げのスイッチ操作）に
 * refresh() で更新し、加えて updatePeriodMillis で定期更新する。
 */
public class StatusWidgetProvider extends AppWidgetProvider {

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] appWidgetIds) {
        for (int id : appWidgetIds) {
            manager.updateAppWidget(id, buildViews(context));
        }
    }

    /** 配置済みウィジェット全部を現在の状態に更新する。 */
    static void refresh(Context context) {
        try {
            AppWidgetManager manager = AppWidgetManager.getInstance(context);
            int[] ids = manager.getAppWidgetIds(
                    new ComponentName(context, StatusWidgetProvider.class));
            if (ids == null || ids.length == 0) return;
            RemoteViews views = buildViews(context);
            for (int id : ids) {
                manager.updateAppWidget(id, views);
            }
        } catch (Exception ignored) {
            // ウィジェット更新失敗で本体を止めない
        }
    }

    private static RemoteViews buildViews(Context context) {
        boolean on = SelectionReadService.isServiceEnabled(context);
        SharedPreferences prefs = context.getSharedPreferences(
                SelectionReadService.AUTO_PREFS, Context.MODE_PRIVATE);
        RemoteViews views = new RemoteViews(
                context.getPackageName(), R.layout.widget_status);
        views.setTextViewText(R.id.widget_status_text,
                on ? "読み上げ ON" : "読み上げ OFF");
        views.setTextViewText(R.id.widget_status_sub,
                HomeState.widgetSub(on,
                        prefs.getBoolean(SelectionReadService.AUTO_KEY, false),
                        prefs.getBoolean(SelectionReadService.AUTO_LINE_KEY, false)));
        views.setInt(R.id.widget_status_root, "setBackgroundResource",
                on ? R.drawable.widget_bg_on : R.drawable.widget_bg_off);
        views.setTextColor(R.id.widget_status_text,
                on ? Color.WHITE : Color.rgb(230, 230, 230));
        views.setTextColor(R.id.widget_status_sub,
                on ? Color.rgb(220, 245, 220) : Color.rgb(230, 230, 230));
        Intent tap = on
                ? new Intent(context, MainActivity.class)
                : new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        tap.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pending = PendingIntent.getActivity(context, 1, tap,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.widget_status_root, pending);
        return views;
    }
}
