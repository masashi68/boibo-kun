package jp.boibokun.tts;

import android.Manifest;
import android.accessibilityservice.AccessibilityService;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Button;
import android.widget.TextView;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 常駐読み上げ（ユーザー補助）。
 * 他アプリでテキストが選択されたら画面端に「読む」ボタンを浮かせ、
 * タップで選択文を選択中の声・設定速度で読み上げる。再生中は「止める」になる。
 *
 * 実験機能「Muse自動読み上げ」（既定オフ）: オン時のみ、Museアプリ
 * （com.facebook.aura）等の対象アプリの画面変化を見張り、新しく表示された
 * まとまったテキストブロックを選択中の声・設定速度で自動読み上げする。
 * 既読登録（初回）はスイッチをオンにした瞬間・対象パッケージ設定を
 * 変更した瞬間・サービス再起動直後の最初のスキャンだけ。アプリ切替時には
 * 既読登録しない（離れている間に届いた返信を既読化しないため）。
 * 添付カード表示等でイベントスキャンを取りこぼす場合に備え、対象アプリが
 * 前面にある間は1.5秒間隔の定期再スキャンでも拾う。新規ブロックは
 * ストリーミング途中の部分テキストを掴まないよう、同一内容を2回連続で
 * 確認してから（上限6秒）読み上げ・既読登録する。
 * 自分の発言（右寄せバブル）は画面上の位置で判定して除外し、
 * アシスタントの返信だけを読む（「自分の文章も読む」スイッチで解除可）。
 * 既読ハッシュはSharedPreferencesに永続化する（上限5000件）ので、
 * サービス再起動・アップデート後も過去ログを読み直さない。過去ログ
 * 扱いは「上方向スクロール」直後（2秒以内）に初出したブロックに限定
 * する。下方向スクロール（新着返信への自動スクロール含む）直後の初出は
 * 新着として読む。方向不明時は画面下部寄りなら新着、上部寄りなら
 * 過去ログと位置で判定する（v0.4.8では方向を問わず過去ログ扱いして
 * 新着返信を読み漏らした）。
 * 複数ブロックは画面上のY座標（上→下）の順に読む。安定確認の確定
 * タイミングがずれても、再生待ち行列全体を表示順に並べ替える。
 * 画面内容そのものは保存しない・送信しない（保存するのは既読判定の
 * ハッシュだけ）。
 */
public class SelectionReadService extends AccessibilityService {
    private static final String TAG = "BoiboKun";
    private static final long HIDE_DELAY_MS = 6000;

    // Muse自動読み上げ（実験）の設定。MainActivity の切り替えと共有する。
    static final String AUTO_PREFS = "auto_read";
    static final String AUTO_KEY = "muse_auto_read";
    static final String AUTO_PACKAGE_KEY = "muse_auto_package"; // 手入力の対象パッケージ（部分一致）
    static final String AUTO_OWN_KEY = "muse_auto_read_own";   // 自分の文章も読む（既定オフ）
    // 状態インジケータ（画面端の小さな「読」丸）。サービス有効時のみ出るので、
    // 消えていたらオフと分かる。再生中はオレンジになる。既定オン。
    static final String INDICATOR_KEY = "status_indicator";
    static final String INDICATOR_X_KEY = "status_indicator_x"; // px、左端から
    static final String INDICATOR_Y_KEY = "status_indicator_y"; // px、上端から
    // 既読ハッシュの永続化。generation はメイン画面の「既読履歴をクリア」で
    // 増え、サービス側は変化を検知して読み直す（クリア直後は表示中ブロックを
    // 既読登録し直すので読み直しにはならない）。
    static final String SEEN_PREFS = "auto_seen";
    static final String SEEN_KEY = "hashes";        // 改行区切り、古い順
    static final String SEEN_GEN_KEY = "generation";
    // 自動読み上げ診断（直近数件をメイン画面に表示。候補テキストは先頭30文字まで）
    static final String DIAG_PREFS = "auto_diag";
    static final String DIAG_LOG_KEY = "log";
    // アプリ更新でユーザー補助がオフにされた場合の検知・案内用。
    // アプリ自身では再有効化できないため、通知とメイン画面警告で
    // 1タップで設定へ戻れるようにする。
    static final String SERVICE_CONNECTED_AT_KEY = "service_connected_at";
    static final String SERVICE_DISCONNECTED_AT_KEY = "service_disconnected_at";
    static final int SERVICE_OFF_NOTIFICATION_ID = 5401;
    private static final String SERVICE_OFF_CHANNEL_ID = "service_off";

    /** ユーザー補助サービスが設定上有効かどうか。 */
    static boolean isServiceEnabled(Context context) {
        String enabled = Settings.Secure.getString(
                context.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        String component = context.getPackageName() + "/"
                + SelectionReadService.class.getName();
        String shortComponent = context.getPackageName() + "/.SelectionReadService";
        return enabled != null
                && (enabled.contains(component) || enabled.contains(shortComponent));
    }

    /** 通知権限があるか（Android 12以前は不要）。 */
    static boolean canPostNotifications(Context context) {
        return Build.VERSION.SDK_INT < 33
                || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * 「常駐読み上げがオフになりました」通知を出す。
     * タップでユーザー補助設定を開く。権限が無ければ何もせず false。
     */
    static boolean notifyServiceOff(Context context) {
        if (!canPostNotifications(context)) return false;
        NotificationManager nm = (NotificationManager)
                context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return false;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    SERVICE_OFF_CHANNEL_ID, "常駐読み上げの状態",
                    NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("ユーザー補助サービスがオフになったときのお知らせ");
            nm.createNotificationChannel(channel);
        }
        Intent settings = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pending = PendingIntent.getActivity(context, 0, settings,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(context, SERVICE_OFF_CHANNEL_ID)
                : new Notification.Builder(context);
        Notification notification = builder
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("常駐読み上げがオフになりました")
                .setContentText("タップしてユーザー補助設定で「読み上げボイボ君（常駐読み上げ）」をオンに戻してください")
                .setStyle(new Notification.BigTextStyle().bigText(
                        "アプリの更新などでユーザー補助サービスがオフになった可能性があります。"
                                + "タップしてユーザー補助設定を開き、"
                                + "「読み上げボイボ君（常駐読み上げ）」をオンに戻してください。"))
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build();
        nm.notify(SERVICE_OFF_NOTIFICATION_ID, notification);
        return true;
    }

    /** サービスが戻ったらオフ通知を消す。 */
    static void cancelServiceOffNotification(Context context) {
        NotificationManager nm = (NotificationManager)
                context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(SERVICE_OFF_NOTIFICATION_ID);
    }

    /** 切断を記録する（次回起動時の案内・更新検知に使う）。 */
    static void recordServiceDisconnected(Context context) {
        context.getSharedPreferences(AUTO_PREFS, Context.MODE_PRIVATE).edit()
                .putLong(SERVICE_DISCONNECTED_AT_KEY, System.currentTimeMillis())
                .apply();
    }
    private static final int DIAG_MAX_LINES = 12;
    private static final long AUTO_DEBOUNCE_MS = 150; // 最後の変化から静止を待つ
    private static final long AUTO_DEBOUNCE_CAP_MS = 600; // 変化が続いてもこれ以上先延ばししない
    private static final int AUTO_MIN_CHARS = 20;      // これ未満のブロックは対象外
    private static final int AUTO_SEEN_MAX = 5000;     // 既読ハッシュ保持上限（永続化）
    // 上方向スクロール直後に初出したブロックを過去ログとみなす時間窓。
    // 下方向スクロール（新着への自動スクロール）直後の初出は新着として
    // 読む。方向不明時は位置判定（下部寄り=新着）に寄せる。
    private static final long AUTO_SCROLL_PAST_WINDOW_MS = 2000;
    // 方向不明時の新着判定: ブロック中心が画面高のこの割合より下なら新着。
    // キーボード表示で表示領域が圧縮されても新着は入力欄の直上に来るため
    // 閾値は低め（0.45）に置く。
    private static final float AUTO_NEW_CENTER_Y_MIN = 0.45f;
    // 最下部例外（上スクロール直後でも新着とみなす中心Y閾値）。
    private static final float AUTO_BOTTOM_CENTER_Y_MIN = 0.40f;
    // 過去ログとして既読登録した直後でも、短時間内に画面下部で再確認
    // できたら誤判定として救済して読む窓。
    private static final long AUTO_PAST_RESCUE_WINDOW_MS = 10000;
    private static final int AUTO_MAX_CHARS = 4000;    // 1回の自動読み上げ上限
    // 定期再スキャン: 添付カード表示等でウィンドウが再構成され、イベント
    // スキャンが候補なし／既読のみで終わっても取りこぼさないための保険。
    // 対象アプリ前面時のみ0.5秒間隔。ただし候補集合が変わらない状態が
    // 続いたら実質1.5秒間隔に間引いて電池・CPU負荷を抑える
    // （イベントが来たら即座に通常頻度へ戻る）。
    private static final long AUTO_PERIODIC_MS = 500;
    // 安定確認: 新規ブロックは同一内容を2回（350ms以上あけて、確認スキャンは
    // 0.4秒後）確認してから読む。ストリーミング途中の部分テキストを
    // 既読化・読み上げしないため。文末記号で終わる完成形らしいブロックは
    // 初出から350ms経っていれば1回確認で確定する（部分読みになっても
    // 完成形との差分だけ後から読む仕組みがある）。
    // 成長が続いても初出から6秒で打ち切って最新形を読む（遅延の上限）。
    private static final long AUTO_CONFIRM_MS = 400;
    private static final long AUTO_STABLE_MIN_MS = 350;
    private static final long AUTO_STABLE_CAP_MS = 6000;
    private static final long AUTO_PENDING_KEEP_MS = 10000; // 一時的に消えた候補の保持
    private static final int AUTO_QUEUE_MAX = 5;            // 再生中キューの上限
    private static final int AUTO_READ_TEXTS_MAX = 20;      // 接頭辞判定用の直近読み上げ保持
    // 自己回復ウォッチドッグ: 「ふと気がつくと読み上げなくなってる」対策。
    // 定期スキャンループの死亡・安定確認待ち／順序待ち／再生キューの詰まり・
    // 再生中フラグの張り付きを検知して強制的に解消する。
    private static final long AUTO_WATCHDOG_MS = 5000;      // ウォッチドッグ間隔
    private static final long AUTO_STALL_MS = 10000;        // 詰まりとみなす時間
    private static final long AUTO_PLAY_GRACE_MS = 15000;   // 再生想定時間への上乗せ
    private static final long AUTO_PLAY_MIN_TIMEOUT_MS = 30000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager windowManager;
    private Button button;
    private WindowManager.LayoutParams params;
    private TextView indicator;
    private WindowManager.LayoutParams indicatorParams;
    private String selectedText;
    private TextPlayer player;
    private final Runnable hideRunnable = this::hideButton;

    // Muse自動読み上げの状態
    private final LinkedHashSet<String> seenHashes = new LinkedHashSet<>();
    private boolean seenLoaded = false;   // 永続化された既読を読み込み済みか
    private int seenGeneration = -1;      // 読み込み時の generation
    private boolean seenDirty = false;    // 未保存の既読追加があるか
    // 直近のスクロール（過去ログ判定用）。方向は 1=下方向（新しい方へ）、
    // -1=上方向（過去へ）、0=不明。
    private long lastScrollAtMs = 0;
    private int lastScrollDirection = 0;
    private boolean lastScrollAtBottom = false;
    private int lastScrollY = -1;
    private int lastScrollFromIndex = -1;
    private int lastScrollToIndex = -1;
    // 過去ログとして既読登録したブロック（ハッシュ→登録時刻）。
    // 誤判定救済用に直近分だけ保持する。
    private final LinkedHashMap<String, Long> pastExcludedAtMs = new LinkedHashMap<>();
    // 再生待ち行列（最大5件）。ブロック単位で持ち、初出時刻と画面上の
    // Y位置で表示順（上→下）に並べ替える。安定確認の確定タイミングが
    // ずれても、上のブロックが下のブロックより先に読まれるようにする。
    private static final class QueuedBlock {
        String text;
        int top;          // 画面上の上端Y（不明なら Integer.MAX_VALUE）
        long firstSeenMs; // 成長チェーンの初出
        long enqueuedMs;  // キュー投入時刻（順序待ちの上限判定用）
        long seq;         // 同条件時の安定順序
        String boundsLabel = ""; // 診断用位置（L/R/中心）
    }
    private final ArrayList<QueuedBlock> pendingAutoQueue = new ArrayList<>();
    private long autoQueueSeq = 0;
    private long lastOrderHoldDiagAtMs = 0;
    // 上のブロックが安定確認待ちの間、下のブロックの再生開始を待つ上限。
    // これを超えたら順序より読み漏らし回避を優先して再生する。
    private static final long AUTO_ORDER_HOLD_MAX_MS = 2500;
    // 安定確認待ちの新規候補（キー=ハッシュ）。同一内容を2回確認するまで
    // 読み上げ・既読登録しない。接頭辞関係の成長は同一候補として引き継ぐ。
    private static final class PendingBlock {
        String text;
        long firstSeenMs;  // 成長チェーンの初出（上限判定用）
        long detectedMs;   // この形を最初に検出した時刻（所要時間診断用）
        long lastSeenMs;
        int sightings;
        int top = Integer.MAX_VALUE; // 画面上の上端Y（順序判定用）
    }
    // 安定確認を通過したブロック（表示順ソート用の位置・初出付き）
    private static final class ReadyBlock {
        String text;
        int top = Integer.MAX_VALUE;
        long firstSeenMs;
        String boundsLabel = ""; // 診断用位置（L/R/中心）
    }
    private final LinkedHashMap<String, PendingBlock> pendingBlocks = new LinkedHashMap<>();
    // 候補ブロックとその画面上の位置・送信者ヒント（自分の発言の除外判定用）
    private static final class BlockInfo {
        String text;
        Rect bounds;      // 画面座標。取得できなければ null
        // 祖先ノードの bounds（近い順、最大8段）。テキスト自体は全幅でも
        // 親バブルが右寄せなら自分の発言と判定するために保持する。
        List<Rect> ancestorBounds = new ArrayList<>();
        Rect ownBounds;   // 自分の発言判定に一致した bounds（診断用）
        String hint = ""; // 祖先ノードの contentDescription 等（送信者判定用）
    }
    // 自分の発言判定（右寄せバブル）: 右端が画面右端近くにあり、左端が
    // 画面左寄りでなく、中心が右に寄っているもの。
    // 実測（2027-01-01 スクショ）: 自分のバブル L≈0.13 R≈0.96 中心≈0.55、
    // アシスタント返信 L≈0.04 R≈0.89 中心≈0.47。旧閾値 L>=0.16 では
    // 自分の長文バブルが漏れたため L>=0.10 / R>=0.90 / 中心>=0.52 に緩めた。
    // 返信は L と中心の両方で条件を満たさないので除外されない。
    private static final float OWN_LEFT_MIN = 0.10f;
    private static final float OWN_RIGHT_MIN = 0.90f;
    private static final float OWN_CENTER_MIN = 0.52f;
    // 直近に読み上げた本文（上限打ち切りで部分を読んだ後、完成形が来たら
    // 差分だけ読む／既読部分の再読を避けるため）
    private final ArrayDeque<String> recentReadTexts = new ArrayDeque<>();
    private boolean periodicRunning = false;
    private boolean watchdogRunning = false;
    private long lastPeriodicTickMs = 0;  // 定期ループが最後に回った時刻
    private long lastScanAtMs = 0;        // 直近スキャン実行時刻（診断用）
    private long autoPlayingSinceMs = 0;  // 自動読み上げ再生開始時刻（0=再生なし）
    private long autoPlayingTimeoutMs = 0;
    private long autoStopRequestedAtMs = 0; // ウォッチドッグが停止を要求した時刻
    private String lastScanSignature = "";
    private int unchangedPeriodicCount = 0;
    private int periodicSkipCounter = 0;
    private String lastPeriodicDiagKey;
    private long lastPeriodicDiagAtMs = 0;
    // 次回スキャンは既読登録のみ。立つのはサービス再起動直後（初期値）と、
    // スイッチをオンにした／対象パッケージ設定を変更した瞬間だけ。
    // アプリ切替では立てない（離れている間に届いた返信を既読化しないため）。
    private boolean baselinePending = true;
    private String lastWindowPackage;
    private boolean scanPending = false; // 予約済みスキャンがあるか（診断用）
    private long scanFirstScheduledAtMs = 0; // 最初の予約時刻（先延ばし上限用）
    private final Runnable autoScanRunnable = () -> {
        try {
            scanMuseWindow(false, false);
        } catch (Exception e) {
            Log.e(TAG, "auto scan failed", e);
            diag(lastWindowPackage, "scan",
                    "スキャン例外(継続): " + e.getClass().getSimpleName(), null);
        }
    };
    private final Runnable periodicRunnable = new Runnable() {
        @Override
        public void run() {
            lastPeriodicTickMs = System.currentTimeMillis();
            try {
                if (!isAutoEnabled()) {
                    periodicRunning = false;
                    return;
                }
                // 対象アプリが前面に見えているときだけ再スキャンする。
                // 候補集合が3回連続で変わらなければ3回に2回休んで
                // 実質1.5秒間隔にする（変化イベントで解除）。
                // 署名は候補ハッシュ集合なので、新規ブロックが現れれば
                // 必ず署名が変わり、間引き中でも次の実スキャンで検出する。
                boolean backoff = unchangedPeriodicCount >= 3
                        && pendingBlocks.isEmpty();
                if (isTargetForeground()
                        && (!backoff || (periodicSkipCounter++ % 3 == 0))) {
                    scanMuseWindow(false, true);
                }
            } catch (Exception e) {
                // 例外でループを死なせない（これが「いつの間にか止まる」の
                // 主因になり得る）。診断に残して次回へ進む。
                Log.e(TAG, "periodic scan failed", e);
                diag(lastWindowPackage, "periodic",
                        "定期スキャン例外(継続): " + e.getClass().getSimpleName(), null);
            } finally {
                if (isAutoEnabled()) {
                    handler.postDelayed(this, AUTO_PERIODIC_MS);
                } else {
                    periodicRunning = false;
                }
            }
        }
    };

    /** 自己回復ウォッチドッグ本体。5秒ごとに詰まりを点検する。 */
    private final Runnable watchdogRunnable = new Runnable() {
        @Override
        public void run() {
            try {
                if (isAutoEnabled()) runWatchdog();
            } catch (Exception e) {
                Log.e(TAG, "watchdog failed", e);
            } finally {
                if (isAutoEnabled()) {
                    handler.postDelayed(this, AUTO_WATCHDOG_MS);
                } else {
                    watchdogRunning = false;
                }
            }
        }
    };
    private int baselineRetries = 0;
    private int rootFailRetries = 0; // root取得失敗時の短い再試行（上限あり）
    private String lastDiagSkipPackage;
    private long lastDiagSkipAtMs = 0;
    private android.content.SharedPreferences.OnSharedPreferenceChangeListener prefsListener;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        getSharedPreferences(AUTO_PREFS, MODE_PRIVATE).edit()
                .putLong(SERVICE_CONNECTED_AT_KEY, System.currentTimeMillis())
                .apply();
        cancelServiceOffNotification(this);
        StatusWidgetProvider.refresh(this);
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        showIndicator();
        player = new TextPlayer(this, error -> handler.post(() -> {
            autoPlayingSinceMs = 0;
            autoStopRequestedAtMs = 0;
            if (error != null) Log.e(TAG, "read failed", error);
            hideButton();
            // 自動読み上げのキューがあれば表示順で続けて読む。割り込みはしない。
            if (isAutoEnabled()) {
                tryStartQueuedAutoRead();
            } else {
                pendingAutoQueue.clear();
            }
            updateIndicator();
        }));
        // スイッチ／対象パッケージ変更を検知し、その時点の表示を即時に既読登録する
        // （デバウンス待ちの間に来た新規返信まで既読化しないため）
        prefsListener = (prefs, key) -> {
            if (INDICATOR_KEY.equals(key)) {
                if (isIndicatorEnabled()) {
                    showIndicator();
                } else {
                    hideIndicator();
                }
            }
            if (AUTO_KEY.equals(key) || AUTO_PACKAGE_KEY.equals(key)) {
                if (isAutoEnabled()) {
                    baselinePending = true;
                    baselineRetries = 0;
                    handler.post(() -> scanMuseWindow(true, false));
                    ensurePeriodic();
                    warmUpEngine();
                } else {
                    if (scanPending) {
                        diag(lastWindowPackage, "scan", "スキャン取消(スイッチオフ)", null);
                    }
                    scanPending = false;
                    handler.removeCallbacks(autoScanRunnable);
                    handler.removeCallbacks(periodicRunnable);
                    handler.removeCallbacks(watchdogRunnable);
                    periodicRunning = false;
                    watchdogRunning = false;
                    autoPlayingSinceMs = 0;
                    pendingBlocks.clear();
                    pendingAutoQueue.clear();
                }
            }
        };
        getSharedPreferences(AUTO_PREFS, MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(prefsListener);
        if (isAutoEnabled()) {
            ensurePeriodic();
            warmUpEngine();
        }
        Log.i(TAG, "SelectionReadService connected");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        int type = event.getEventType();
        if (type == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED) {
            if (player != null && player.isPlaying()) return;
            String text = extractSelectedText(event);
            if (text != null && !text.trim().isEmpty()) {
                selectedText = text;
                showButton();
            } else {
                hideButton();
            }
        } else if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            // 画面が切り替わったら（再生中でなければ）ボタンを消す
            if (player == null || !player.isPlaying()) {
                hideButton();
            }
            CharSequence pkgCs = event.getPackageName();
            String pkg = pkgCs != null ? pkgCs.toString() : null;
            if (pkg != null && !pkg.equals(lastWindowPackage)) {
                lastWindowPackage = pkg;
                if (isMusePackage(pkg)) {
                    diag(pkg, "window", isAutoEnabled() ? "対象・スキャン予約" : "対象だがスイッチオフ", null);
                    // アプリ切替では既読登録しない。離れている間に届いた返信や
                    // 切替直後に表示された返信も、既読ハッシュに無ければ
                    // 新規として読み上げる（通常スキャンを予約するだけ）。
                    if (isAutoEnabled()) {
                        scheduleAutoScan();
                        ensurePeriodic();
                    }
                } else {
                    // 対象外アプリのイベントでは予約済みスキャンをキャンセルしない。
                    // スクリーンショットUIやランチャー等の割り込みで
                    // 新規返信のスキャンが消えるのを防ぐため。
                    diag(pkg, "window", scanPending
                            ? "対象外パッケージ(スキャン維持)" : "対象外パッケージ", null);
                }
            }
        } else if (type == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            // スクロールで表示された過去ログを新着と区別するため記録する。
            // スキャン自体は内容変化イベントと定期再スキャンに任せる。
            CharSequence pkgCs = event.getPackageName();
            String pkg = pkgCs != null ? pkgCs.toString() : null;
            if (pkg != null && isMusePackage(pkg) && isAutoEnabled()) {
                long nowMs = System.currentTimeMillis();
                int scrollY = event.getScrollY();
                int maxScrollY = event.getMaxScrollY();
                int fromIndex = event.getFromIndex();
                int toIndex = event.getToIndex();
                int direction = 0;
                if (scrollY >= 0 && lastScrollY >= 0 && scrollY != lastScrollY) {
                    direction = scrollY > lastScrollY ? 1 : -1;
                } else if (fromIndex >= 0 && lastScrollFromIndex >= 0
                        && fromIndex != lastScrollFromIndex) {
                    // scrollY が取れないアプリ（Compose等）では表示範囲の
                    // 移動方向で判定する。末尾側へ動けば下方向。
                    direction = fromIndex > lastScrollFromIndex ? 1 : -1;
                } else if (toIndex >= 0 && lastScrollToIndex >= 0
                        && toIndex != lastScrollToIndex) {
                    direction = toIndex > lastScrollToIndex ? 1 : -1;
                }
                if (direction != 0) {
                    lastScrollDirection = direction;
                } else if (nowMs - lastScrollAtMs > 500) {
                    // 方向が取れないスクロールが単発で来たら、古い方向を
                    // 引き継がない（過去の上スクロールが新着到着時の
                    // 自動スクロールに誤って適用されるのを防ぐ）。
                    lastScrollDirection = 0;
                }
                lastScrollAtMs = nowMs;
                if (fromIndex >= 0 && event.getItemCount() > 0) {
                    // 表示範囲の末尾到達で最下部判定（scrollY代替）
                    lastScrollAtBottom = toIndex >= event.getItemCount() - 1;
                }
                if (scrollY >= 0) lastScrollY = scrollY;
                if (fromIndex >= 0) lastScrollFromIndex = fromIndex;
                if (toIndex >= 0) lastScrollToIndex = toIndex;
                if (maxScrollY > 0 && scrollY >= 0) {
                    lastScrollAtBottom = scrollY >= maxScrollY - 2;
                }
            }
        } else if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            CharSequence pkgCs = event.getPackageName();
            String pkg = pkgCs != null ? pkgCs.toString() : null;
            if (pkg != null && isMusePackage(pkg)) {
                if (isAutoEnabled()) {
                    scheduleAutoScan();
                    ensurePeriodic();
                } else {
                    diagSkip(pkg, "content", "スイッチオフ");
                }
            } else if (pkg != null && !pkg.equals(getPackageName())) {
                diagSkip(pkg, "content", "対象外パッケージ");
            }
        }
    }

    // ---- Muse自動読み上げ（実験） ----

    private boolean isAutoEnabled() {
        return getSharedPreferences(AUTO_PREFS, MODE_PRIVATE)
                .getBoolean(AUTO_KEY, false);
    }

    /**
     * 対象判定: Museアプリ（com.facebook.aura）、パッケージ名に "muse" を
     * 含むアプリ、またはメイン画面で手入力した文字列を部分一致で含む
     * アプリ（自アプリ除く）。
     */
    private boolean isMusePackage(String pkg) {
        if (pkg == null || pkg.equals(getPackageName())) return false;
        String lower = pkg.toLowerCase(Locale.ROOT);
        if (lower.equals("com.facebook.aura")) return true;
        if (lower.contains("muse")) return true;
        String manual = getSharedPreferences(AUTO_PREFS, MODE_PRIVATE)
                .getString(AUTO_PACKAGE_KEY, "");
        return manual != null && !manual.trim().isEmpty()
                && lower.contains(manual.trim().toLowerCase(Locale.ROOT));
    }

    /** 診断記録: 時刻・パッケージ・イベント・判定結果・候補先頭30文字を保存。 */
    private void diag(String pkg, String eventKind, String result, String candidate) {
        String time = new java.text.SimpleDateFormat("HH:mm:ss", Locale.US)
                .format(new java.util.Date());
        StringBuilder sb = new StringBuilder();
        sb.append(time).append(' ').append(pkg).append(' ')
                .append(eventKind).append(' ').append(result);
        if (candidate != null && !candidate.isEmpty()) {
            String flat = candidate.replaceAll("\\s+", " ").trim();
            sb.append(" [").append(flat.length()).append("字] ")
                    .append(flat.substring(0, Math.min(30, flat.length())));
        }
        android.content.SharedPreferences p =
                getSharedPreferences(DIAG_PREFS, MODE_PRIVATE);
        String old = p.getString(DIAG_LOG_KEY, "");
        String[] lines = old.isEmpty() ? new String[0] : old.split("\n");
        StringBuilder log = new StringBuilder(sb);
        for (int i = 0; i < lines.length && i < DIAG_MAX_LINES - 1; i++) {
            log.append('\n').append(lines[i]);
        }
        p.edit().putString(DIAG_LOG_KEY, log.toString()).apply();
        Log.i(TAG, "auto-diag " + sb);
    }

    /** 頻発する「対象外／スイッチオフ」はパッケージ変化時か10秒に1回だけ記録。 */
    private void diagSkip(String pkg, String eventKind, String result) {
        long now = System.currentTimeMillis();
        if (pkg.equals(lastDiagSkipPackage) && now - lastDiagSkipAtMs < 10_000) return;
        lastDiagSkipPackage = pkg;
        lastDiagSkipAtMs = now;
        diag(pkg, eventKind, result, null);
    }

    private void scheduleAutoScan() {
        unchangedPeriodicCount = 0; // 変化イベントで定期スキャン頻度を戻す
        scheduleAutoScan(AUTO_DEBOUNCE_MS);
    }

    private void scheduleAutoScan(long delayMs) {
        if (!isAutoEnabled()) return;
        // 既読登録はここでは行わない。baselinePending が立っている場合
        // （再起動直後・スイッチオン・対象設定変更の直後）だけ、
        // スキャン側で初回として既読登録のみになる。
        long nowMs = System.currentTimeMillis();
        if (scanPending && delayMs == AUTO_DEBOUNCE_MS
                && nowMs - scanFirstScheduledAtMs >= AUTO_DEBOUNCE_CAP_MS) {
            return; // 変化が続いても既存予約をこれ以上先延ばししない
        }
        if (!scanPending) scanFirstScheduledAtMs = nowMs;
        handler.removeCallbacks(autoScanRunnable);
        scanPending = true;
        handler.postDelayed(autoScanRunnable, delayMs);
    }

    /** 定期再スキャン（0.5秒間隔）を開始する（多重起動防止）。 */
    private void ensurePeriodic() {
        if (!isAutoEnabled()) return;
        long now = System.currentTimeMillis();
        if (periodicRunning && lastPeriodicTickMs > 0
                && now - lastPeriodicTickMs > AUTO_STALL_MS) {
            // ループが死んでいるのにフラグだけ立っている状態を解消する
            handler.removeCallbacks(periodicRunnable);
            periodicRunning = false;
            diag(lastWindowPackage, "watchdog",
                    "定期スキャンループ停止を検知し再開(直近スキャン "
                            + timeLabel(lastScanAtMs) + ")", null);
        }
        if (!periodicRunning) {
            periodicRunning = true;
            lastPeriodicTickMs = now;
            handler.postDelayed(periodicRunnable, AUTO_PERIODIC_MS);
        }
        if (!watchdogRunning) {
            watchdogRunning = true;
            handler.postDelayed(watchdogRunnable, AUTO_WATCHDOG_MS);
        }
    }

    private String timeLabel(long ms) {
        if (ms <= 0) return "なし";
        return new java.text.SimpleDateFormat("HH:mm:ss", Locale.US)
                .format(new java.util.Date(ms));
    }

    /**
     * 詰まりの自己回復:
     * - 定期ループ死亡 → 再開
     * - 安定確認待ちが10秒以上進まない → 強制確定してキューへ
     * - 再生キュー先頭が10秒以上開始されない（順序待ち等）→ 強制開始
     * - 再生中フラグが想定時間+余裕を超えて張り付く → 停止要求、
     *   それでも解除されなければ強制リセットして次へ進む
     */
    private void runWatchdog() {
        long now = System.currentTimeMillis();
        ensurePeriodic();
        updateIndicator(); // 再生状態の色ずれを定期的に直す
        boolean playing = player != null && player.isPlaying();

        // 再生中フラグの張り付き
        if (playing && autoPlayingSinceMs > 0
                && now - autoPlayingSinceMs > autoPlayingTimeoutMs) {
            if (autoStopRequestedAtMs == 0) {
                autoStopRequestedAtMs = now;
                diag(lastWindowPackage, "watchdog",
                        "再生タイムアウトで停止要求(再生"
                                + ((now - autoPlayingSinceMs) / 1000) + "秒 直近スキャン "
                                + timeLabel(lastScanAtMs) + ")", null);
                player.stop();
            } else if (now - autoStopRequestedAtMs > 3000) {
                diag(lastWindowPackage, "watchdog",
                        "再生フラグを強制リセット(直近スキャン "
                                + timeLabel(lastScanAtMs) + ")", null);
                player.forceReset();
                autoPlayingSinceMs = 0;
                autoStopRequestedAtMs = 0;
                playing = false;
            }
        }

        // 安定確認待ちの強制確定（画面から消えたまま等で進まないもの）
        if (!pendingBlocks.isEmpty()) {
            loadSeenIfNeeded();
            Iterator<Map.Entry<String, PendingBlock>> it =
                    pendingBlocks.entrySet().iterator();
            boolean enqueued = false;
            while (it.hasNext()) {
                Map.Entry<String, PendingBlock> e = it.next();
                PendingBlock pb = e.getValue();
                if (now - pb.firstSeenMs <= AUTO_STALL_MS) continue;
                it.remove();
                if (seenHashes.contains(e.getKey())
                        || isCoveredByRecentRead(pb.text)) {
                    diag(lastWindowPackage, "watchdog",
                            "安定確認待ちを破棄(既読/包含 " 
                                    + ((now - pb.firstSeenMs) / 1000) + "秒)", pb.text);
                    continue;
                }
                markSeen(e.getKey());
                QueuedBlock qb = new QueuedBlock();
                qb.text = pb.text;
                qb.top = pb.top;
                qb.firstSeenMs = pb.firstSeenMs;
                qb.enqueuedMs = now;
                qb.seq = autoQueueSeq++;
                pendingAutoQueue.add(qb);
                rememberReadText(pb.text);
                enqueued = true;
                diag(lastWindowPackage, "watchdog",
                        "安定確認待ちを強制確定(" 
                                + ((now - pb.firstSeenMs) / 1000) + "秒 直近スキャン "
                                + timeLabel(lastScanAtMs) + ")", pb.text);
            }
            if (enqueued) {
                pendingAutoQueue.sort(Comparator
                        .comparingLong((QueuedBlock q) -> q.firstSeenMs)
                        .thenComparingInt(q -> q.top)
                        .thenComparingLong(q -> q.seq));
                while (pendingAutoQueue.size() > AUTO_QUEUE_MAX) {
                    pendingAutoQueue.remove(0);
                }
                persistSeen();
            }
        }

        // 再生キューの詰まり（順序待ちが解けない等）
        if (!pendingAutoQueue.isEmpty() && !playing) {
            QueuedBlock head = pendingAutoQueue.get(0);
            if (now - head.enqueuedMs > AUTO_STALL_MS) {
                diag(lastWindowPackage, "watchdog",
                        "再生キュー詰まりを強制開始(待ち"
                                + ((now - head.enqueuedMs) / 1000) + "秒 直近スキャン "
                                + timeLabel(lastScanAtMs) + ")", head.text);
                pendingAutoQueue.remove(0);
                startAutoRead(head.text);
            } else {
                tryStartQueuedAutoRead();
            }
        }
    }

    /**
     * 対象アプリが前面に見えているか。定期再スキャンはこのときだけ行う
     * （裏に回った対象アプリの古い表示を拾わないため）。
     */
    private boolean isTargetForeground() {
        AccessibilityNodeInfo active = getRootInActiveWindow();
        if (active != null) {
            CharSequence pkgCs = active.getPackageName();
            boolean target = pkgCs != null && isMusePackage(pkgCs.toString());
            active.recycle();
            if (target) return true;
        }
        try {
            for (AccessibilityWindowInfo window : getWindows()) {
                if (!window.isActive() && !window.isFocused()) continue;
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                CharSequence pkgCs = root.getPackageName();
                boolean target = pkgCs != null && isMusePackage(pkgCs.toString());
                root.recycle();
                if (target) return true;
            }
        } catch (Exception e) {
            Log.e(TAG, "getWindows failed", e);
        }
        return false;
    }

    /** 定期スキャンの診断は同一結果を間引く（結果変化時か30秒に1回）。 */
    private void diagPeriodic(String pkg, String result, String candidate) {
        long now = System.currentTimeMillis();
        String key = pkg + "|" + result;
        if (key.equals(lastPeriodicDiagKey) && now - lastPeriodicDiagAtMs < 30_000) return;
        lastPeriodicDiagKey = key;
        lastPeriodicDiagAtMs = now;
        diag(pkg, "periodic",
                result + " (直近スキャン " + timeLabel(lastScanAtMs) + ")", candidate);
    }

    /**
     * 可視テキストを収集し、新規ブロックだけ読み上げる。
     * baselineOnly=true はスイッチオン／対象パッケージ設定変更直後の
     * 即時スキャンで、その時点の表示を既読登録するだけ
     * （新規返信の既読化を避けるため即時に行う）。
     * アプリ切替直後の通常スキャンでは既読登録せず、既読ハッシュに
     * 無いブロックは新規として読み上げる。
     * periodic=true は1.5秒間隔の定期再スキャン（取りこぼし拾い）。
     * 新規ブロックは安定確認（同一内容2回、350ms以上あけて）を経てから
     * 読み上げ・既読登録する。成長が続いても初出から6秒で打ち切る。
     */
    /** 永続化された既読ハッシュを読み込む（クリア検知時は読み直す）。 */
    private void loadSeenIfNeeded() {
        android.content.SharedPreferences p =
                getSharedPreferences(SEEN_PREFS, MODE_PRIVATE);
        int gen = p.getInt(SEEN_GEN_KEY, 0);
        if (seenLoaded && gen == seenGeneration) return;
        boolean cleared = seenLoaded; // 初回読み込みでなくクリアによる読み直し
        seenHashes.clear();
        String stored = p.getString(SEEN_KEY, "");
        if (stored != null && !stored.isEmpty()) {
            for (String h : stored.split("\n")) {
                if (!h.isEmpty()) seenHashes.add(h);
            }
        }
        trimSeen();
        seenLoaded = true;
        seenGeneration = gen;
        seenDirty = false;
        if (cleared) {
            // クリア直後は表示中ブロックを既読登録し直して読み直しを防ぐ
            baselinePending = true;
            baselineRetries = 0;
            pendingBlocks.clear();
            diag(lastWindowPackage, "scan",
                    "既読履歴クリアを検知(表示中を既読登録し直す)", null);
        }
    }

    /** 既読登録する（保存はスキャン終了時にまとめて行う）。 */
    private void markSeen(String hash) {
        if (seenHashes.add(hash)) seenDirty = true;
    }

    /** 既読ハッシュを上限で切り詰めて永続化する（変更があるときだけ）。 */
    private void persistSeen() {
        trimSeen();
        if (!seenDirty) return;
        seenDirty = false;
        getSharedPreferences(SEEN_PREFS, MODE_PRIVATE).edit()
                .putString(SEEN_KEY, String.join("\n", seenHashes))
                .putInt(SEEN_GEN_KEY, seenGeneration)
                .apply();
    }

    private void scanMuseWindow(boolean baselineOnly, boolean periodic) {
        lastScanAtMs = System.currentTimeMillis();
        loadSeenIfNeeded();
        try {
            scanMuseWindowInternal(baselineOnly, periodic);
        } catch (Exception e) {
            Log.e(TAG, "scan failed", e);
            diag(lastWindowPackage, periodic ? "periodic" : "scan",
                    "スキャン例外(継続): " + e.getClass().getSimpleName()
                            + " 直近スキャン " + timeLabel(lastScanAtMs), null);
        } finally {
            persistSeen();
        }
    }

    private void scanMuseWindowInternal(boolean baselineOnly, boolean periodic) {
        if (!baselineOnly && !periodic) scanPending = false;
        if (!isAutoEnabled()) {
            if (!periodic) {
                diag(lastWindowPackage, "scan", "スキャン取消(スイッチオフ)", null);
            }
            return;
        }
        AccessibilityNodeInfo root = findTargetRoot();
        if (root == null) {
            if (periodic) {
                diagPeriodic(lastWindowPackage, "対象ウィンドウなし(root取得失敗)", null);
            } else {
                diag(lastWindowPackage, "scan", "対象ウィンドウなし(root取得失敗)", null);
            }
            retryBaseline(baselineOnly);
            // 候補なしで終わっても定期再スキャンが拾う。加えて通常スキャン
            // 失敗時は短い再試行も入れる（添付カード再構成中の一時失敗対策。
            // 対象アプリを離れた後の無限再試行を避けるため上限3回・対象前面時のみ）。
            if (!baselineOnly && !periodic && rootFailRetries < 3
                    && isMusePackage(lastWindowPackage)) {
                rootFailRetries++;
                scheduleAutoScan(1500);
            }
            return;
        }
        rootFailRetries = 0;
        try {
            CharSequence pkgCs = root.getPackageName();
            String pkg = pkgCs != null ? pkgCs.toString() : null;
            if (!periodic) {
                diag(pkg, "scan", baselineOnly ? "スキャン実行(既読登録)" : "スキャン実行", null);
            }
            LinkedHashMap<String, BlockInfo> blocks = new LinkedHashMap<>();
            collectBlocks(root, 0, blocks, new int[]{0}, "");
            List<BlockInfo> kept = dropContained(blocks);
            // 定期スキャンの間引き判定用に候補集合の署名を更新する。
            // イベントスキャンでも更新し、間引きが新規出現を見逃さない
            // ようにする（署名=候補ハッシュ集合なので新規ブロックで
            // 必ず変わり、unchanged がリセットされて通常頻度に戻る）。
            {
                StringBuilder sig = new StringBuilder();
                for (BlockInfo b : kept) sig.append(hashOf(b.text)).append(',');
                if (sig.toString().equals(lastScanSignature)) {
                    if (periodic) unchangedPeriodicCount++;
                } else {
                    lastScanSignature = sig.toString();
                    unchangedPeriodicCount = 0;
                }
            }
            Rect rootBounds = new Rect();
            root.getBoundsInScreen(rootBounds);
            int screenWidth = rootBounds.width() > 0 ? rootBounds.width()
                    : getResources().getDisplayMetrics().widthPixels;
            int screenHeight = rootBounds.height() > 0 ? rootBounds.height()
                    : getResources().getDisplayMetrics().heightPixels;
            long now = System.currentTimeMillis();

            if (baselineOnly || baselinePending) {
                // 初回（再起動直後・スイッチオン・対象設定変更直後）:
                // その時点の表示を既読登録のみ
                for (BlockInfo block : kept) markSeen(hashOf(block.text));
                trimSeen();
                pendingBlocks.clear();
                baselinePending = false;
                baselineRetries = 0;
                diag(pkg, "scan", "既読登録(初回) ブロック" + kept.size() + "件",
                        kept.isEmpty() ? null : kept.get(0).text);
                return;
            }

            // 新規候補を安定確認待ちに入れ、安定したものだけ確定する
            List<ReadyBlock> ready = new ArrayList<>();
            int unstable = 0;
            int ownExcluded = 0;
            int pastExcluded = 0;
            boolean readOwn = getSharedPreferences(AUTO_PREFS, MODE_PRIVATE)
                    .getBoolean(AUTO_OWN_KEY, false);
            for (BlockInfo info : kept) {
                String rawBlock = info.text;
                // URLとリンクプレビュー部分を除いた本文を読む。
                // ハッシュは原文で取り、既読判定を安定させる。
                String block = cleanForReading(rawBlock);
                String hash = hashOf(rawBlock);
                if (block.length() < 5) {
                    if (!seenHashes.contains(hash)) {
                        markSeen(hash);
                        diag(pkg, periodic ? "periodic" : "scan",
                                "カード文言として除外(URL/リンクプレビューのみ)",
                                rawBlock);
                    }
                    pendingBlocks.remove(hash);
                    continue;
                }
                if (seenHashes.contains(hash)) {
                    // 過去ログとして既読登録した直後（10秒以内）に、画面
                    // 下部で再確認でき、上方向スクロール中でなければ
                    // 誤判定として救済し、新着として読み直す。
                    Long pastAt = pastExcludedAtMs.get(hash);
                    float cy = centerYRatio(info, screenHeight);
                    if (pastAt != null && now - pastAt <= AUTO_PAST_RESCUE_WINDOW_MS
                            && lastScrollDirection >= 0
                            && cy >= AUTO_NEW_CENTER_Y_MIN) {
                        seenHashes.remove(hash);
                        seenDirty = true;
                        pastExcludedAtMs.remove(hash);
                        diag(pkg, periodic ? "periodic" : "scan",
                                "過去ログ判定を救済して読む(方向"
                                        + (lastScrollDirection > 0 ? "下" : "不明")
                                        + (lastScrollAtBottom ? " 最下部" : "")
                                        + " " + boundsYLabel(info, screenHeight) + ")",
                                block);
                    } else {
                        pendingBlocks.remove(hash);
                        continue;
                    }
                }
                // 添付/ダウンロードカードのUI文言（ファイル名・保存通知・
                // サイズ表記）は読まずに既読登録する。本文中にファイル名が
                // 含まれる通常の返信は、ブロック全体がカード文言でない限り読む。
                String cardReason = cardUiReason(block);
                if (cardReason != null) {
                    markSeen(hash);
                    pendingBlocks.remove(hash);
                    diag(pkg, periodic ? "periodic" : "scan",
                            "カード文言として除外(" + cardReason + ")", block);
                    continue;
                }
                // 自分の発言（右寄せバブル）は読まずに既読登録する
                if (!readOwn && isOwnMessage(info, screenWidth)) {
                    markSeen(hash);
                    pendingBlocks.remove(hash);
                    ownExcluded++;
                    diag(pkg, periodic ? "periodic" : "scan",
                            "自分の発言として除外 " + boundsLabel(info, screenWidth), block);
                    continue;
                }
                // 直近に読んだ本文に包含される（部分再表示）なら既読扱い
                if (isCoveredByRecentRead(block)) {
                    markSeen(hash);
                    pendingBlocks.remove(hash);
                    continue;
                }
                // 上方向スクロール直後（方向不明時は画面上部寄り）に
                // 初出したブロックは過去ログとして既読登録のみ行い
                // 読まない。下方向スクロール直後・画面下部寄りの初出は
                // 新着として読む。安定確認待ち／その成長形も除外しない
                // （isScrollRevealedPast 内で判定）。
                if (!pendingBlocks.containsKey(hash) && !hasPendingPrefix(block)
                        && isScrollRevealedPast(info, screenHeight, now)) {
                    markSeen(hash);
                    pastExcludedAtMs.put(hash, now);
                    pastExcluded++;
                    diag(pkg, periodic ? "periodic" : "scan",
                            "過去ログとして既読登録(スクロール"
                                    + (now - lastScrollAtMs) + "ms前 方向"
                                    + (lastScrollDirection > 0 ? "下"
                                            : lastScrollDirection < 0 ? "上" : "不明")
                                    + (lastScrollAtBottom ? " 最下部" : "")
                                    + " " + boundsYLabel(info, screenHeight) + ")",
                            block);
                    continue;
                }
                PendingBlock pb = pendingBlocks.get(hash);
                if (pb == null) {
                    pb = new PendingBlock();
                    pb.text = block;
                    pb.firstSeenMs = inheritFirstSeen(block, now);
                    pb.sightings = 0;
                    pendingBlocks.put(hash, pb);
                }
                if (pb.sightings == 0) pb.detectedMs = now;
                pb.lastSeenMs = now;
                pb.sightings++;
                if (info.bounds != null) pb.top = info.bounds.top;
                boolean stable = pb.sightings >= 2
                        && now - pb.firstSeenMs >= AUTO_STABLE_MIN_MS;
                // 文末記号で終わる完成形らしいブロックは、初出から
                // 350ms経っていれば1回確認で確定して開始を速める。
                // 万一部分読みになっても完成形との差分だけ後から読む。
                if (!stable && looksComplete(block)
                        && now - pb.firstSeenMs >= AUTO_STABLE_MIN_MS) {
                    stable = true;
                }
                boolean capped = now - pb.firstSeenMs >= AUTO_STABLE_CAP_MS;
                if (stable || capped) {
                    ReadyBlock rb = new ReadyBlock();
                    rb.text = block;
                    rb.top = pb.top;
                    rb.firstSeenMs = pb.firstSeenMs;
                    rb.boundsLabel = boundsLabel(info, screenWidth);
                    ready.add(rb);
                    markSeen(hash);
                    pendingBlocks.remove(hash);
                    if (capped && !stable) {
                        diag(pkg, periodic ? "periodic" : "scan",
                                "安定待ち上限で確定", block);
                    }
                    if (!block.equals(rawBlock)) {
                        diag(pkg, periodic ? "periodic" : "scan",
                                "URL/プレビューを除去して読む", block);
                    }
                } else {
                    unstable++;
                }
            }
            trimSeen();
            prunePending(now);

            if (ready.isEmpty()) {
                String result = kept.isEmpty() ? "候補なし ブロック0件"
                        : unstable > 0 ? "安定確認待ち " + unstable + "件"
                        : pastExcluded > 0 ? "過去ログのみ既読登録 " + pastExcluded + "件"
                        : ownExcluded > 0 ? "自分の発言のみ除外 " + ownExcluded + "件"
                        : "既読のみ ブロック" + kept.size() + "件";
                String cand = kept.isEmpty() ? null : kept.get(0).text;
                if (periodic) {
                    diagPeriodic(pkg, result, cand);
                } else {
                    diag(pkg, "scan", result, cand);
                }
                // 安定確認待ちがあれば確認スキャンを予約する。
                // 候補なし／既読のみでも定期再スキャンが後から拾う。
                if (unstable > 0) scheduleAutoScan(AUTO_CONFIRM_MS);
                // 順序待ちで止まっていたキューがあれば開始を試みる
                // （上のブロックが消えた／待ち上限を超えた場合の救済）。
                if (player == null || !player.isPlaying()) {
                    tryStartQueuedAutoRead();
                }
                return;
            }

            // 表示順（上→下）に並べ替える。添付カードを挟んで前後に
            // テキストがある場合も、Y座標順なら自然に上から読める。
            ready.sort(Comparator
                    .comparingLong((ReadyBlock r) -> r.firstSeenMs)
                    .thenComparingInt(r -> r.top));
            // 上限打ち切りで部分を読んだ後の完成形は差分だけ読む
            List<ReadyBlock> toRead = new ArrayList<>();
            for (ReadyBlock rb : ready) {
                String diff = diffFromRecentRead(rb.text);
                if (!diff.trim().isEmpty()) {
                    ReadyBlock d = new ReadyBlock();
                    d.text = diff.length() > AUTO_MAX_CHARS
                            ? diff.substring(0, AUTO_MAX_CHARS) : diff;
                    d.top = rb.top;
                    d.firstSeenMs = rb.firstSeenMs;
                    d.boundsLabel = rb.boundsLabel;
                    toRead.add(d);
                }
                rememberReadText(rb.text);
            }
            String kind = periodic ? "periodic" : "scan";
            if (toRead.isEmpty()) {
                diag(pkg, kind, "既読部分のみで省略", ready.get(0).text);
                if (unstable > 0) scheduleAutoScan(AUTO_CONFIRM_MS);
                return;
            }
            // ブロック単位で待ち行列へ表示順に挿入する。再生中のものは
            // 止めない。上のブロックが安定確認待ちなら、下のブロックの
            // 再生開始は tryStartQueuedAutoRead 側で少し待つ。
            for (ReadyBlock rb : toRead) {
                QueuedBlock qb = new QueuedBlock();
                qb.text = rb.text;
                qb.top = rb.top;
                qb.firstSeenMs = rb.firstSeenMs;
                qb.enqueuedMs = now;
                qb.seq = autoQueueSeq++;
                qb.boundsLabel = rb.boundsLabel;
                pendingAutoQueue.add(qb);
            }
            pendingAutoQueue.sort(Comparator
                    .comparingLong((QueuedBlock q) -> q.firstSeenMs)
                    .thenComparingInt(q -> q.top)
                    .thenComparingLong(q -> q.seq));
            while (pendingAutoQueue.size() > AUTO_QUEUE_MAX) {
                pendingAutoQueue.remove(0); // 上限超過は古い方を落とす
            }
            if (player != null && player.isPlaying()) {
                diag(pkg, kind, "キュー(" + pendingAutoQueue.size() + "件)",
                        toRead.get(0).text);
            } else {
                tryStartQueuedAutoRead();
            }
            if (unstable > 0) scheduleAutoScan(AUTO_CONFIRM_MS);
        } finally {
            root.recycle();
        }
    }

    /**
     * 添付/ダウンロードカードや作業中ステータスのUI文言らしいブロック
     * なら除外理由を返す。ブロック全体がファイル名・保存通知・サイズ
     * 表記・進行中ステータスの場合だけ除外し、本文中にそれらを含む
     * 通常の返信文は除外しない。
     */
    /**
     * 読み上げ用にURLとリンクプレビュー部分を除去する。
     * 例:「Releaseも付けたのだ。 https://github.com/... APK付き…なのだ。
     * New Release v0.5.0 … github.com」→ 本文だけ残す。
     * プレビューだけのブロックは空に近い文字列になる。
     */
    private String cleanForReading(String block) {
        String t = block;
        // プレビューカードらしい末尾を切り落とす（本文の句点より後にある場合）
        String[] markers = {"New Release", "Contributor", "github.com"};
        for (String marker : markers) {
            int idx = t.indexOf(marker);
            if (idx > 0 && t.substring(0, idx).contains("。")) {
                t = t.substring(0, idx);
            }
        }
        // URL除去
        t = t.replaceAll("(?i)https?://\\S+", " ");
        t = t.replaceAll("(?i)www\\.\\S+", " ");
        // 末尾に残ったドメイン表記だけのトークンを除去
        t = t.replaceAll("(?i)\\s+[\\w-]+\\.(com|jp|net|org|io|gg|dev|app)\\s*$", "");
        return t.replaceAll("\\s+", " ").trim();
    }

    private String cardUiReason(String block) {
        String t = block.trim();
        // リンクプレビューカードだけのブロック（本文の句点なし）
        if (!t.contains("。") && (t.contains("New Release")
                || t.contains("Contributor")
                || t.toLowerCase(Locale.ROOT).endsWith("github.com"))) {
            return "リンクプレビュー";
        }
        // ライブワーク表示（例:「ずん / SelectionReadService を編集中」）。
        // ブロック全体が短く、進行中ステータスで終わるものだけ除外する。
        // 句点を含む通常の返信文は対象外。
        if (t.length() <= 60 && !t.contains("。")
                && (t.endsWith("を編集中") || t.endsWith("編集中")
                        || t.endsWith("を実行中") || t.endsWith("実行中")
                        || t.endsWith("を処理中") || t.endsWith("処理中")
                        || t.endsWith("作業中") || t.endsWith("を確認中")
                        || t.endsWith("を調査中") || t.endsWith("を生成中")
                        || t.toLowerCase(Locale.ROOT).endsWith("working")
                        || t.toLowerCase(Locale.ROOT).endsWith("editing"))) {
            return "作業中ステータス";
        }
        // ダウンロードカードの文言（「ダウンロード中」「ダウンロードに
        // 保存されました」等）。単体だけでなく、ファイル名・サイズ・
        // 保存通知が結合したブロックも、全体がカード文言で構成される
        // なら除外する（v0.5.4で結合形が40字制限をすり抜けて読まれた）。
        // 句点のある通常の返信文（文として「ダウンロード」を含む長文）は
        // 除外しない: 句点が途中にある、または定型文・ファイル名・
        // サイズ等を取り除いても本文が残る場合は読む。
        String[] dlPhrases = {
                "ダウンロードに保存されました", "ダウンロードに保存しました",
                "ダウンロードが完了しました", "ダウンロードが完了",
                "ダウンロードしています", "ダウンロードできませんでした",
                "ダウンロードに失敗しました", "ダウンロードに失敗",
                "ダウンロード完了", "ダウンロード中",
                "保存されました", "保存しました",
                "saved to downloads", "download complete", "downloading"};
        String lowerT = t.toLowerCase(Locale.ROOT);
        boolean hasDlPhrase = false;
        for (String phrase : dlPhrases) {
            if (lowerT.contains(phrase)) { hasDlPhrase = true; break; }
        }
        if (hasDlPhrase) {
            // 句点・感嘆符が文末以外にある＝文らしい返信
            boolean sentenceLike = false;
            for (int i = 0; i < t.length() - 1; i++) {
                if ("。！？!?".indexOf(t.charAt(i)) >= 0) {
                    sentenceLike = true;
                    break;
                }
            }
            // 定型文・ファイル名・サイズ・進捗・区切り記号を取り除いた残り
            String rest = lowerT;
            for (String phrase : dlPhrases) rest = rest.replace(phrase, " ");
            rest = rest.replaceAll(
                    "[\\w.\\-]+\\.(apk|mp3|wav|m4a|pdf|zip|png|jpe?g|gif|webp"
                            + "|mp4|mov|txt|md|csv|json|docx|xlsx|pptx)\\b", " ");
            rest = rest.replaceAll("[0-9][0-9,.]*\\s*(b|kb|mb|gb|tb|%)", " ");
            rest = rest.replaceAll("\\b(apk|pdf|zip|mp3|mp4)\\b", " ");
            rest = rest.replaceAll("[\\s、。・…:：\\-—_/()\\[\\]「」]+", "");
            if (!sentenceLike && t.length() <= 60 && rest.length() <= 8) {
                return "ダウンロードカード";
            }
            if (t.length() <= 160 && rest.length() <= 8) {
                return "ダウンロードカード(結合)";
            }
        }
        // サイズ表記だけの行（例: 105 MB / 1.2 GB / 500 KB）
        if (t.matches("(?i)^[0-9][0-9,.]*\\s*(B|KB|MB|GB|TB)$")) {
            return "サイズ表記";
        }
        // ファイル名らしいブロック: 空白が少なく、既知の拡張子で終わり、
        // 日本語の文（助詞・句読点）を含まない英数字+記号の羅列。
        // 本文中にファイル名を含む返信は空白・日本語文を含むため除外されない。
        String lower = t.toLowerCase(Locale.ROOT);
        String[] exts = {".apk", ".mp3", ".wav", ".m4a", ".pdf", ".zip",
                ".png", ".jpg", ".jpeg", ".gif", ".webp", ".mp4", ".mov",
                ".txt", ".md", ".csv", ".json", ".docx", ".xlsx", ".pptx"};
        for (String ext : exts) {
            // ファイル名単体、または「ファイル名 サイズ表記」の組み合わせ
            if (lower.endsWith(ext)
                    || lower.matches(".*\\" + ext + "\\s+[0-9][0-9,.]*\\s*(b|kb|mb|gb|tb)$")) {
                int spaces = 0;
                boolean hasJapaneseSentence = false;
                for (int i = 0; i < t.length(); i++) {
                    char c = t.charAt(i);
                    if (c == ' ' || c == '　') spaces++;
                    if ("。！？、".indexOf(c) >= 0) hasJapaneseSentence = true;
                }
                if (spaces <= 2 && !hasJapaneseSentence && t.length() <= 120) {
                    return "ファイル名";
                }
                break;
            }
        }
        return null;
    }

    /** 文末記号で終わる完成形らしいブロックか（安定確認の短縮用）。 */
    private boolean looksComplete(String block) {
        String t = block.trim();
        if (t.isEmpty()) return false;
        char last = t.charAt(t.length() - 1);
        return "。！？!?…」』）)]".indexOf(last) >= 0;
    }

    /**
     * 成長チェーンの初出時刻を引き継ぐ。前回候補が今回ブロックの接頭辞
     * （またはその逆）なら同一返信の成長とみなし、旧候補を置き換える。
     */
    private long inheritFirstSeen(String block, long now) {
        long first = now;
        Iterator<Map.Entry<String, PendingBlock>> it = pendingBlocks.entrySet().iterator();
        while (it.hasNext()) {
            PendingBlock old = it.next().getValue();
            if (block.startsWith(old.text) || old.text.startsWith(block)) {
                first = Math.min(first, old.firstSeenMs);
                it.remove();
            }
        }
        return first;
    }

    /** 一時的に画面から消えた安定確認待ち候補を一定時間で捨てる。 */
    private void prunePending(long now) {
        pendingBlocks.values().removeIf(pb -> now - pb.lastSeenMs > AUTO_PENDING_KEEP_MS);
    }

    /** 直近に読んだ本文がこのブロックを包含しているか（再読防止）。 */
    private boolean isCoveredByRecentRead(String block) {
        for (String read : recentReadTexts) {
            if (read.contains(block)) return true;
        }
        return false;
    }

    /**
     * 直近に読んだ本文が接頭辞なら差分（続き）だけを返す。
     * 接頭辞関係がなければブロック全体を返す。
     */
    private String diffFromRecentRead(String block) {
        String best = null;
        for (String read : recentReadTexts) {
            if (block.startsWith(read) && block.length() > read.length()
                    && (best == null || read.length() > best.length())) {
                best = read;
            }
        }
        return best == null ? block : block.substring(best.length()).trim();
    }

    private void rememberReadText(String block) {
        recentReadTexts.remove(block);
        recentReadTexts.addLast(block);
        while (recentReadTexts.size() > AUTO_READ_TEXTS_MAX) {
            recentReadTexts.pollFirst();
        }
    }

    /**
     * 対象パッケージのウィンドウrootを探す。アクティブウィンドウが
     * 対象外（スクリーンショットUI等の割り込み）でも、getWindows() の
     * 中に対象アプリのウィンドウがあればそのrootを返す。
     * 呼び出し側で recycle すること。
     */
    private AccessibilityNodeInfo findTargetRoot() {
        AccessibilityNodeInfo active = getRootInActiveWindow();
        if (active != null) {
            CharSequence pkgCs = active.getPackageName();
            if (pkgCs != null && isMusePackage(pkgCs.toString())) {
                return active;
            }
            active.recycle();
        }
        try {
            for (AccessibilityWindowInfo window : getWindows()) {
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                CharSequence pkgCs = root.getPackageName();
                if (pkgCs != null && isMusePackage(pkgCs.toString())) {
                    return root;
                }
                root.recycle();
            }
        } catch (Exception e) {
            Log.e(TAG, "getWindows failed", e);
        }
        return null;
    }

    /**
     * 即時既読登録でrootがまだ対象アプリでない場合、少し待って再試行する。
     * 再試行しても対象アプリでなければ既読登録は断念する。そのまま
     * baselinePending を持ち越すと、後で対象アプリへ切り替えたときに
     * その間に届いた新規返信まで既読化してしまうため。
     * （サービス再起動直後の初回扱いは通常スキャン側で処理され、
     * ここでは消えない。）
     */
    private void retryBaseline(boolean baselineOnly) {
        if (!baselineOnly || !baselinePending) return;
        if (baselineRetries < 5) {
            baselineRetries++;
            handler.postDelayed(() -> scanMuseWindow(true, false), 300);
        } else {
            baselinePending = false;
            baselineRetries = 0;
            diag(lastWindowPackage, "scan", "既読登録を断念(root対象外)", null);
        }
    }

    /**
     * エンジン（辞書・モデル）を裏で先に読み込んでおく。初回の自動読み上げで
     * モデルロード待ちが発生して開始が遅れるのを防ぐ。シングルトンなので
     * 読み込み済みなら即返る。
     */
    private void warmUpEngine() {
        new Thread(() -> {
            try {
                VoicevoxEngine.get(this);
            } catch (Exception e) {
                Log.e(TAG, "engine warm-up failed", e);
            }
        }, "boibokun-warmup").start();
    }

    /**
     * 待ち行列の先頭（表示順で最上位）を再生開始する。
     * 先頭より上（小さいY）に安定確認待ちブロックがあり、その初出が
     * 先頭と同時期なら、上のブロックの確定を少し待って順序を守る。
     * 待ち上限（2.5秒）を超えたら読み漏らし回避を優先して開始する。
     * 再生中のものは止めない（終了時のコールバックで次が始まる）。
     */
    private void tryStartQueuedAutoRead() {
        if (pendingAutoQueue.isEmpty() || !isAutoEnabled()) return;
        if (player != null && player.isPlaying()) return;
        QueuedBlock head = pendingAutoQueue.get(0);
        long now = System.currentTimeMillis();
        for (PendingBlock pb : pendingBlocks.values()) {
            if (pb.top < head.top
                    && pb.firstSeenMs <= head.firstSeenMs + 1000
                    && now - head.enqueuedMs < AUTO_ORDER_HOLD_MAX_MS) {
                if (now - lastOrderHoldDiagAtMs >= 2000) {
                    lastOrderHoldDiagAtMs = now;
                    diag(lastWindowPackage, "scan",
                            "順序待ち(上のブロック安定確認中)", head.text);
                }
                scheduleAutoScan(AUTO_CONFIRM_MS);
                return;
            }
        }
        pendingAutoQueue.remove(0);
        long elapsed = now - head.firstSeenMs;
        diag(lastWindowPackage, "scan", "再生開始 初出から" + elapsed + "ms "
                + head.boundsLabel, head.text);
        startAutoRead(head.text);
    }

    private void startAutoRead(String text) {
        // 再生想定時間: 1文字あたり約300msを速度%で割った値+余裕。
        // これを超えて再生中フラグが張り付いたらウォッチドッグが解除する。
        int speed = Math.max(50, VoicePrefs.speedPercent(this));
        autoPlayingTimeoutMs = Math.max(AUTO_PLAY_MIN_TIMEOUT_MS,
                text.length() * 300L * 100L / speed + AUTO_PLAY_GRACE_MS);
        autoPlayingSinceMs = System.currentTimeMillis();
        autoStopRequestedAtMs = 0;
        selectedText = text;
        showButton();
        handler.removeCallbacks(hideRunnable); // 再生中は消さない
        if (button != null) button.setText("止める");
        player.start(text);
        updateIndicator();
    }

    /**
     * 可視・非編集・まとまった長さのテキストブロックを、画面上の位置と
     * 祖先の contentDescription（送信者ヒント）と一緒に集める。
     * 同じ文が複数箇所にある場合は左端が最も左のものを残す
     * （自分の発言と返信に同じ文があるとき返信側を優先するため）。
     */
    private void collectBlocks(AccessibilityNodeInfo node, int depth,
                               LinkedHashMap<String, BlockInfo> out, int[] budget,
                               String ancestorHint) {
        collectBlocks(node, depth, out, budget, ancestorHint, new ArrayList<>());
    }

    private void collectBlocks(AccessibilityNodeInfo node, int depth,
                               LinkedHashMap<String, BlockInfo> out, int[] budget,
                               String ancestorHint, List<Rect> ancestorBounds) {
        if (node == null || depth > 40 || budget[0]++ > 2000) return;
        String hint = ancestorHint;
        Rect nodeBounds = new Rect();
        node.getBoundsInScreen(nodeBounds);
        List<Rect> childAncestors = new ArrayList<>();
        if (nodeBounds.width() > 0 && nodeBounds.height() > 0) {
            childAncestors.add(nodeBounds);
        }
        for (Rect r : ancestorBounds) {
            if (childAncestors.size() >= 8) break;
            childAncestors.add(r);
        }
        if (node.isVisibleToUser() && !node.isEditable() && !node.isPassword()) {
            // WebView/Compose系は text が空で contentDescription に本文がある
            // 場合があるため、長い方を採用する
            String text = flatten(node.getText());
            String desc = flatten(node.getContentDescription());
            String best = desc.length() > text.length() ? desc : text;
            if (best.length() >= AUTO_MIN_CHARS && hasEnoughLetters(best)) {
                BlockInfo info = new BlockInfo();
                info.text = best;
                info.bounds = nodeBounds.width() > 0 ? nodeBounds : null;
                info.ancestorBounds = new ArrayList<>(ancestorBounds);
                info.hint = ancestorHint;
                BlockInfo prev = out.get(best);
                if (prev == null || leftOf(info) < leftOf(prev)) {
                    out.put(best, info);
                }
            } else if (!desc.isEmpty() && desc.length() < AUTO_MIN_CHARS) {
                // 短い contentDescription は送信者ヒントの可能性があるので
                // 子孫へ引き継ぐ（例: "You sent" のようなラベル）
                hint = ancestorHint.isEmpty() ? desc : ancestorHint + " / " + desc;
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                collectBlocks(child, depth + 1, out, budget, hint, childAncestors);
                child.recycle();
            }
        }
    }

    private int leftOf(BlockInfo info) {
        return info.bounds != null ? info.bounds.left : Integer.MAX_VALUE;
    }

    /**
     * 自分の発言か。送信者ヒントが明確ならそれを優先し、なければ
     * 画面上の位置（右寄せバブル）で判定する。位置が取れない場合は
     * 除外しない（返信の読み漏らしを避けるため）。
     */
    private boolean isOwnMessage(BlockInfo info, int screenWidth) {
        String hint = info.hint.toLowerCase(Locale.ROOT);
        if (hint.contains("you sent") || hint.contains("your message")
                || hint.contains("あなたが送信") || hint.contains("自分のメッセージ")) {
            return true;
        }
        if (screenWidth <= 0) return false;
        // テキストノード自体に加え、祖先（親バブル）の bounds も見る。
        // 全幅コンテナは L≈0・中心≈0.5 で条件を満たさないため誤判定しない。
        if (matchesOwnBounds(info.bounds, screenWidth)) {
            info.ownBounds = info.bounds;
            return true;
        }
        for (Rect r : info.ancestorBounds) {
            if (matchesOwnBounds(r, screenWidth)) {
                info.ownBounds = r;
                return true;
            }
        }
        return false;
    }

    private boolean matchesOwnBounds(Rect r, int screenWidth) {
        if (r == null || r.width() <= 0) return false;
        float left = (float) r.left / screenWidth;
        float right = (float) r.right / screenWidth;
        float center = (left + right) / 2f;
        return left >= OWN_LEFT_MIN && right >= OWN_RIGHT_MIN
                && center >= OWN_CENTER_MIN;
    }

    /**
     * スクロールで表示された過去ログらしいか。過去ログ扱いは上方向
     * スクロール直後（2秒以内）の初出に限定する。
     * - 下方向スクロール直後: 新着返信への自動スクロールを含むので
     *   常に新着として扱う（除外しない）。
     * - 上方向スクロール直後: 原則過去ログ。ただし最下部状態で画面
     *   下部寄りに現れたものは新着として扱う。
     * - 方向不明: 位置判定に寄せる。画面下部寄り（中心Y>=0.45）は
     *   新着、上部寄りは過去ログ。位置不明なら読み漏らし回避を優先
     *   して新着として扱う。
     */
    private boolean isScrollRevealedPast(BlockInfo info, int screenHeight, long now) {
        if (lastScrollAtMs == 0 || now - lastScrollAtMs > AUTO_SCROLL_PAST_WINDOW_MS) {
            return false;
        }
        if (lastScrollDirection > 0) {
            return false; // 下方向（自動スクロール含む）直後は新着
        }
        float centerY = centerYRatio(info, screenHeight);
        if (lastScrollDirection < 0) {
            if (lastScrollAtBottom && centerY >= AUTO_BOTTOM_CENTER_Y_MIN) {
                return false; // 最下部で現れた下部寄りブロックは新着
            }
            return true;
        }
        // 方向不明: 位置で判定する
        if (centerY < 0) return false; // 位置不明は新着優先
        return centerY < AUTO_NEW_CENTER_Y_MIN;
    }

    /** ブロック中心の画面高比。位置不明なら -1。 */
    private float centerYRatio(BlockInfo info, int screenHeight) {
        if (info.bounds == null || screenHeight <= 0) return -1f;
        return (info.bounds.top + info.bounds.bottom) / 2f / screenHeight;
    }

    /** 安定確認待ち候補の成長形（接頭辞関係）か。新着の続きは過去ログにしない。 */
    private boolean hasPendingPrefix(String block) {
        for (PendingBlock pb : pendingBlocks.values()) {
            if (block.startsWith(pb.text) || pb.text.startsWith(block)) return true;
        }
        return false;
    }

    /** 診断用にブロックの縦位置を画面高比で表す。 */
    private String boundsYLabel(BlockInfo info, int screenHeight) {
        if (info.bounds == null || screenHeight <= 0) return "Y=位置不明";
        return String.format(Locale.US, "Y=%.2f-%.2f",
                (float) info.bounds.top / screenHeight,
                (float) info.bounds.bottom / screenHeight);
    }

    /** 診断用にブロック位置を画面幅比で表す。 */
    private String boundsLabel(BlockInfo info, int screenWidth) {
        if (screenWidth <= 0) return "位置不明";
        String label = rectLabel(info.bounds, screenWidth);
        if (info.ownBounds != null && info.ownBounds != info.bounds) {
            label += " バブル" + rectLabel(info.ownBounds, screenWidth);
        }
        return label;
    }

    private String rectLabel(Rect r, int screenWidth) {
        if (r == null) return "位置不明";
        float left = (float) r.left / screenWidth;
        float right = (float) r.right / screenWidth;
        return String.format(Locale.US, "L=%.2f R=%.2f C=%.2f",
                left, right, (left + right) / 2f);
    }

    private String flatten(CharSequence cs) {
        return cs == null ? "" : cs.toString().replaceAll("\\s+", " ").trim();
    }

    /** 親子で重複するブロック（短い方が長い方に含まれる）を落とす。 */
    private List<BlockInfo> dropContained(LinkedHashMap<String, BlockInfo> blocks) {
        List<BlockInfo> sorted = new ArrayList<>(blocks.values());
        sorted.sort(Comparator.comparingInt((BlockInfo b) -> b.text.length()).reversed());
        List<BlockInfo> kept = new ArrayList<>();
        for (BlockInfo block : sorted) {
            boolean contained = false;
            for (BlockInfo k : kept) {
                if (k.text.contains(block.text)) {
                    contained = true;
                    break;
                }
            }
            if (!contained) kept.add(block);
        }
        // 包含除去は長さ順で行うが、返す順序は画面上の表示順（上→下）に
        // する。長さ順のままだと下の長いブロックから先に読んでしまう。
        // 位置不明のブロックは末尾（同士は左端順）。
        kept.sort(Comparator
                .comparingInt((BlockInfo b) -> b.bounds != null
                        ? b.bounds.top : Integer.MAX_VALUE)
                .thenComparingInt(this::leftOf));
        return kept;
    }

    /** 時刻・記号・数字だけの短文らしいものを除くための最低限の判定。 */
    private boolean hasEnoughLetters(String text) {
        int letters = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isLetter(c)) letters++;
        }
        return letters >= 10;
    }

    private String hashOf(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format(Locale.US, "%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(text.hashCode());
        }
    }

    private void trimSeen() {
        while (seenHashes.size() > AUTO_SEEN_MAX) {
            java.util.Iterator<String> it = seenHashes.iterator();
            it.next();
            it.remove();
        }
        long now = System.currentTimeMillis();
        pastExcludedAtMs.values().removeIf(
                at -> now - at > AUTO_PAST_RESCUE_WINDOW_MS);
    }

    /** イベント情報、だめならフォーカスノード／ツリー探索から選択文字列を取る。 */
    private String extractSelectedText(AccessibilityEvent event) {
        // 1) イベント自体: text リスト + fromIndex/toIndex
        List<CharSequence> texts = event.getText();
        int from = event.getFromIndex();
        int to = event.getToIndex();
        if (texts != null && !texts.isEmpty() && from >= 0 && to > from) {
            for (CharSequence cs : texts) {
                if (cs != null && cs.length() >= to) {
                    return cs.subSequence(from, to).toString();
                }
            }
        }
        // 2) イベント発生元ノード
        AccessibilityNodeInfo source = event.getSource();
        String fromSource = selectedTextOf(source);
        if (source != null) source.recycle();
        if (fromSource != null) return fromSource;
        // 3) アクティブウィンドウのツリーから選択中ノードを探す
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null) {
            String found = findSelectedText(root, 0);
            root.recycle();
            return found;
        }
        return null;
    }

    private String selectedTextOf(AccessibilityNodeInfo node) {
        if (node == null) return null;
        CharSequence text = node.getText();
        int start = node.getTextSelectionStart();
        int end = node.getTextSelectionEnd();
        if (text != null && start >= 0 && end > start && end <= text.length()) {
            return text.subSequence(start, end).toString();
        }
        return null;
    }

    private String findSelectedText(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 40) return null;
        String own = selectedTextOf(node);
        if (own != null) return own;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                String found = findSelectedText(child, depth + 1);
                child.recycle();
                if (found != null) return found;
            }
        }
        return null;
    }

    // ---- 状態インジケータ（画面端の小さな「読」丸） ----
    // サービス有効時のみ表示されるので、消えていたらオフと分かる。
    // 待機中は緑、再生中はオレンジ。ドラッグで移動でき位置を覚える。
    // タップでメイン画面を開く。既存の「読む/止める」ボタン（右端）と
    // 干渉しないよう初期位置は左端に置く。

    private boolean isIndicatorEnabled() {
        return getSharedPreferences(AUTO_PREFS, MODE_PRIVATE)
                .getBoolean(INDICATOR_KEY, true);
    }

    private void showIndicator() {
        if (!isIndicatorEnabled() || windowManager == null) return;
        if (indicator != null) {
            updateIndicator();
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        int size = (int) (32 * density);
        TextView view = new TextView(this);
        view.setText("読");
        view.setTextColor(Color.WHITE);
        view.setTextSize(14);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setGravity(Gravity.CENTER);
        android.content.SharedPreferences prefs =
                getSharedPreferences(AUTO_PREFS, MODE_PRIVATE);
        indicatorParams = new WindowManager.LayoutParams(
                size, size,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        indicatorParams.gravity = Gravity.TOP | Gravity.START;
        indicatorParams.x = prefs.getInt(INDICATOR_X_KEY, (int) (8 * density));
        indicatorParams.y = prefs.getInt(INDICATOR_Y_KEY, (int) (140 * density));
        installIndicatorDrag(view);
        try {
            windowManager.addView(view, indicatorParams);
            indicator = view;
        } catch (Exception e) {
            Log.e(TAG, "indicator add failed", e);
            indicator = null;
            return;
        }
        updateIndicator();
    }

    private void hideIndicator() {
        if (indicator != null) {
            try {
                windowManager.removeView(indicator);
            } catch (Exception ignored) {
            }
            indicator = null;
        }
    }

    /** 再生状態に合わせてインジケータの色を変える（待機=緑、再生中=オレンジ）。 */
    private void updateIndicator() {
        if (indicator == null) return;
        boolean playing = player != null && player.isPlaying();
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(playing
                ? Color.argb(220, 240, 140, 20)
                : Color.argb(200, 46, 158, 59));
        bg.setStroke((int) (1.5f * getResources().getDisplayMetrics().density),
                Color.argb(180, 255, 255, 255));
        indicator.setBackground(bg);
    }

    /** インジケータのドラッグ移動（タップと判別。タップはメイン画面を開く）。 */
    private void installIndicatorDrag(TextView view) {
        final int[] start = new int[4]; // params.x, params.y, rawX, rawY
        final boolean[] dragged = {false};
        view.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    start[0] = indicatorParams.x;
                    start[1] = indicatorParams.y;
                    start[2] = (int) ev.getRawX();
                    start[3] = (int) ev.getRawY();
                    dragged[0] = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int dx = (int) ev.getRawX() - start[2];
                    int dy = (int) ev.getRawY() - start[3];
                    if (Math.abs(dx) > 24 || Math.abs(dy) > 24) {
                        dragged[0] = true;
                    }
                    if (dragged[0]) {
                        // gravity は TOP|START なので x は左端からの距離
                        indicatorParams.x = Math.max(0, start[0] + dx);
                        indicatorParams.y = Math.max(0, start[1] + dy);
                        try {
                            windowManager.updateViewLayout(indicator, indicatorParams);
                        } catch (Exception ignored) {
                        }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (dragged[0]) {
                        getSharedPreferences(AUTO_PREFS, MODE_PRIVATE).edit()
                                .putInt(INDICATOR_X_KEY, indicatorParams.x)
                                .putInt(INDICATOR_Y_KEY, indicatorParams.y)
                                .apply();
                    } else {
                        Intent main = new Intent(this, MainActivity.class);
                        main.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        try {
                            startActivity(main);
                        } catch (Exception ignored) {
                        }
                    }
                    return true;
                default:
                    return false;
            }
        });
    }

    private void showButton() {
        handler.removeCallbacks(hideRunnable);
        if (button == null) {
            button = new Button(this);
            button.setText("読む");
            button.setOnClickListener(v -> onButtonClicked());
            installDrag(button);
            float density = getResources().getDisplayMetrics().density;
            params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.TOP | Gravity.END;
            params.x = (int) (16 * density);
            params.y = (int) (120 * density);
            try {
                windowManager.addView(button, params);
            } catch (Exception e) {
                Log.e(TAG, "overlay add failed", e);
                button = null;
                return;
            }
        } else {
            button.setText("読む");
        }
        handler.postDelayed(hideRunnable, HIDE_DELAY_MS);
    }

    private void hideButton() {
        handler.removeCallbacks(hideRunnable);
        if (button != null) {
            try {
                windowManager.removeView(button);
            } catch (Exception ignored) {
            }
            button = null;
        }
        if (player == null || !player.isPlaying()) {
            selectedText = null;
        }
    }

    private void onButtonClicked() {
        if (player != null && player.isPlaying()) {
            pendingAutoQueue.clear(); // 止めた分・キュー分は既読扱いで再読しない
            player.stop(); // onDone でボタンが消える
            return;
        }
        if (selectedText == null || selectedText.trim().isEmpty()) {
            hideButton();
            return;
        }
        handler.removeCallbacks(hideRunnable); // 再生中は消さない
        if (button != null) button.setText("止める");
        player.start(selectedText);
        updateIndicator();
    }

    /** ボタンをドラッグで動かせるようにする（タップと判別）。 */
    private void installDrag(Button b) {
        final int[] start = new int[4]; // params.x, params.y, rawX, rawY
        final boolean[] dragged = {false};
        b.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    start[0] = params.x;
                    start[1] = params.y;
                    start[2] = (int) ev.getRawX();
                    start[3] = (int) ev.getRawY();
                    dragged[0] = false;
                    return false;
                case MotionEvent.ACTION_MOVE:
                    int dx = (int) ev.getRawX() - start[2];
                    int dy = (int) ev.getRawY() - start[3];
                    if (Math.abs(dx) > 24 || Math.abs(dy) > 24) {
                        dragged[0] = true;
                    }
                    if (dragged[0]) {
                        // gravity は TOP|END なので x は右端からの距離
                        params.x = Math.max(0, start[0] - dx);
                        params.y = Math.max(0, start[1] + dy);
                        try {
                            windowManager.updateViewLayout(button, params);
                        } catch (Exception ignored) {
                        }
                        return true;
                    }
                    return false;
                case MotionEvent.ACTION_UP:
                    return dragged[0]; // ドラッグだったらクリックにしない
                default:
                    return false;
            }
        });
    }

    @Override
    public void onInterrupt() {
        pendingAutoQueue.clear();
        if (player != null) player.stop();
        hideButton();
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        // 意図せず切れた可能性を記録し、自動読み上げがオンなら通知で知らせる。
        // （更新時はプロセスごと落とされ onUnbind が来ないこともあるため、
        //   PackageReplacedReceiver 側でも検知する）
        recordServiceDisconnected(this);
        if (isAutoEnabled()) notifyServiceOff(this);
        if (prefsListener != null) {
            getSharedPreferences(AUTO_PREFS, MODE_PRIVATE)
                    .unregisterOnSharedPreferenceChangeListener(prefsListener);
            prefsListener = null;
        }
        pendingAutoQueue.clear();
        pendingBlocks.clear();
        handler.removeCallbacks(periodicRunnable);
        handler.removeCallbacks(watchdogRunnable);
        periodicRunning = false;
        watchdogRunning = false;
        if (scanPending) {
            diag(lastWindowPackage, "scan", "スキャン取消(サービス終了)", null);
            scanPending = false;
        }
        handler.removeCallbacks(autoScanRunnable);
        if (player != null) player.shutdown();
        hideButton();
        hideIndicator();
        StatusWidgetProvider.refresh(this);
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        recordServiceDisconnected(this);
        if (isAutoEnabled() && !isServiceEnabled(this)) {
            notifyServiceOff(this);
        }
        hideIndicator();
        StatusWidgetProvider.refresh(this);
        super.onDestroy();
    }
}
