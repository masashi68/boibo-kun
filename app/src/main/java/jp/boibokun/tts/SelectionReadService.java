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
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Button;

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
 * 変更した瞬間だけ。サービス再起動直後は、永続化された既読履歴が
 * 空の場合（本当の初回）だけ初回扱いにし、履歴があれば再起動後に
 * 最初に見えた新着も通常どおり読む。アプリ切替時には既読登録しない
 * （離れている間に届いた返信を既読化しないため）。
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
    // 時刻源。テストでは仮想時計に差し替えて、通話待ち・安定確認・
    // ウォッチドッグ等の時間依存経路を実時間なしで再現する。
    static volatile java.util.function.LongSupplier timeSource =
            System::currentTimeMillis;
    static long nowMs() { return timeSource.getAsLong(); }
    private static final long HIDE_DELAY_MS = 6000;

    // Muse自動読み上げ（実験）の設定。MainActivity の切り替えと共有する。
    static final String AUTO_PREFS = "auto_read";
    static final String AUTO_KEY = "muse_auto_read";
    static final String AUTO_LINE_KEY = "line_auto_read"; // LINE自動読み上げ（既定オフ）
    static final String MUSE_PACKAGE = "com.facebook.aura";
    static final String LINE_PACKAGE = "jp.naver.line.android";
    // 対象アプリ種別。既読ハッシュ・最小文字数・除外ルール・自分の発言
    // 閾値をアプリ別に分けるために使う。
    static final String KIND_MUSE = "Muse";
    static final String KIND_LINE = "LINE";
    static final String AUTO_PACKAGE_KEY = "muse_auto_package"; // 手入力の対象パッケージ（部分一致）
    static final String AUTO_OWN_KEY = "muse_auto_read_own";   // 自分の文章も読む（既定オフ）
    // LINE本文を診断ログに残すか（既定オフ。オフなら文字数と判定理由だけ）
    static final String DIAG_LINE_BODY_KEY = "diag_line_body";
    // リプライの説明文で、元の文と返信の本文の間に入るLINEの決まり文句
    static final String LINE_REPLY_JOINT_KEY = "line_reply_joint";
    // 状態インジケータ（画面端の、いまの声のキャラの丸）。サービス有効時のみ
    // 出るので、消えていたらオフと分かる。再生中は輪がオレンジになる。既定オン。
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
    // トーク名判定だけの別枠（直近5行）。通常診断12行から押し出されても
    // 実機で確認できるようにする。本文・トーク名自体は残さない。
    static final String DIAG_TALK_LOG_KEY = "talk_log";
    // Museの「再生開始」だけの別枠（直近10行）。通常診断が対象外
    // パッケージ等で埋まっても、初出からの時間と遅れの内訳・文字数を
    // 実機で確認できるようにする。本文は残さない。
    static final String DIAG_PLAY_LOG_KEY = "play_log";
    /** Museで読まなかった理由の直近分（本文は残さない）。通常の診断は
     * 他アプリの記録で流れるので、読み漏れの原因を後から追えるよう分ける。 */
    static final String DIAG_SKIP_LOG_KEY = "muse_skip_log";
    // LINEの「再生開始」と読まなかった理由（別枠）。本文と名前は残さない
    static final String DIAG_LINE_PLAY_LOG_KEY = "line_play_log";
    static final String DIAG_LINE_SKIP_LOG_KEY = "line_skip_log";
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
                .putLong(SERVICE_DISCONNECTED_AT_KEY, nowMs())
                .apply();
    }
    private static final int DIAG_MAX_LINES = 12;
    private static final int DIAG_TALK_MAX_LINES = 5;
    private static final int DIAG_PLAY_MAX_LINES = 10;
    private static final String MUSE_HIDDEN_LABEL = " 画面外";
    private static final String MUSE_SCROLL_LABEL = " スクロール";
    private static final int DIAG_SKIP_MAX_LINES = 6;
    private static final int DIAG_LINE_PLAY_MAX_LINES = 10;
    private static final int DIAG_LINE_SKIP_MAX_LINES = 8;
    // LINEトーク表示直後の既読登録は、段階表示が落ち着くまで続ける。
    // 未知ブロックが出なくなって2秒、最長6秒。開いて約2秒以内に
    // 届いた新着は過去分と区別できないため読まない（説明書に明記）。
    private static final long LINE_BASELINE_QUIET_MS = 2000;
    private static final long LINE_BASELINE_MAX_MS = 6000;
    // 入力欄が消えてからこの間は、画面が移る途中とみなして判断しない
    private static final long LINE_INPUT_GONE_MS = 1500;
    private static final long LINE_TITLE_GONE_MS = 1000; // トーク名が消えたとき
    // 区切りの下が空いているとき、上の未読が出てくるのを待つ上限
    private static final long LINE_HOLE_WAIT_MS = 900;
    // 離れた所へ飛んだとき、スクロールの知らせを待つ上限
    private static final long LINE_JUMP_WAIT_MS = 300;
    private static final long AUTO_DEBOUNCE_MS = 50; // 最後の変化から静止を待つ
    private static final long AUTO_DEBOUNCE_CAP_MS = 250; // 変化が続いてもこれ以上先延ばししない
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
    private static final int AUTO_MAX_CHARS = 4000;    // キュー1項目の上限（超過分は分割して積む）
    // 定期再スキャン: 添付カード表示等でウィンドウが再構成され、イベント
    // スキャンが候補なし／既読のみで終わっても取りこぼさないための保険。
    // 対象アプリ前面時のみ0.25秒間隔。ただし候補集合が変わらない状態が
    // 続いたら実質1.5秒間隔に間引いて電池・CPU負荷を抑える
    // （イベントが来たら即座に通常頻度へ戻る）。
    private static final long AUTO_PERIODIC_MS = 250;
    // 安定確認（LINE）: 文末記号で終わる完成形らしいブロックは初出で
    // 即確定する。文末記号で終わらないブロックは同一内容を2回
    // （150ms以上あけて、確認スキャンは0.15秒後）確認してから読む。
    // 成長が続いても初出から2秒で打ち切って最新形を読む。
    // Museはストリーミングで文の途中で切れないよう、文末
    // （。！？や改行）までを先に読み、残りは次の文末まで待つ
    // （museConfirmLength）。0.8秒伸びなければ残りも読み、文末が
    // 無いまま2秒たったら「、」で切り、それも無ければ伸びが
    // 止まるまで待つ。続きは差分だけをチェーン順に読むため
    // 二重読みにはならない。ただし何も再生しておらず待ち行列も
    // 空のときは、読み始めを速くするため「、」（8文字以上たまった
    // 所）でもすぐ読み始め、区切りが無ければ0.3秒伸びなかった
    // 時点で読む（museIdleLength）。再生中は文末待ちのまま。
    private static final long AUTO_CONFIRM_MS = 150;
    private static final long AUTO_STABLE_MIN_MS = 150;
    private static final long AUTO_STABLE_CAP_MS = 2000;
    private static final long AUTO_MUSE_QUIET_MS = 800;
    private static final long AUTO_MUSE_COMMA_MS = 2000;
    // LINE復帰直後、本文だけ既読で文脈が未読の短文を保留する時間。
    // 直前の発言が段階表示でまだ出ていないことがあるため、見始めて
    // 2秒たってから文脈で判断する。
    private static final long LINE_SHORT_HOLD_MS = 2000;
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
    private View indicator;
    private ReadingMark indicatorMark;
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
    private long lastUpScrollAtMs = 0; // 直近の上方向スクロール時刻
    private int lastScrollDirection = 0;
    private long lastScrollDirAtMs = 0; // 向きがわかった最後のスクロール
    private boolean lastScrollAtBottom = false;
    private int lastScrollY = -1;
    private int lastScrollFromIndex = -1;
    private int lastScrollToIndex = -1;
    private int lastScrollCount = -1; // そのときの一覧の件数
    private long lastScrollToldAtMs = 0; // 最後の知らせ（量が0のものも含む）
    // 上の記録は、今見ているアプリのもの。MuseとLINEでは位置の数え方が違う
    // ので、アプリが変わったら入れ替える（混ぜると、下へ動いても上へ
    // さかのぼったように見える）。
    private static final class ScrollMemo {
        long atMs;
        long upAtMs;
        long dirAtMs;
        int direction;
        boolean atBottom;
        int y = -1;
        int from = -1;
        int to = -1;
        int count = -1;
        long toldAtMs;
    }
    private final java.util.HashMap<String, ScrollMemo> scrollMemos =
            new java.util.HashMap<>();
    private String scrollKind = KIND_MUSE;
    // 過去ログとして既読登録したブロック（ハッシュ→登録時刻）。
    // 誤判定救済用に直近分だけ保持する。
    private final LinkedHashMap<String, Long> pastExcludedAtMs = new LinkedHashMap<>();
    // LINEメディア（画像/スタンプ等）を読んだ時刻（ハッシュ→時刻）。
    // 同じ大きさ・説明のメディアが後から再送された場合、一定時間後に
    // 画面下部で再検出したら新しいものとして読み直すための記録。
    private final LinkedHashMap<String, Long> mediaSeenAtMs = new LinkedHashMap<>();
    private static final long AUTO_MEDIA_REPEAT_MS = 180000;
    // LINEで画面に現れたテキスト（本文→初出時刻・位置）。リプライの
    // 引用部分が既出の文と一致・包含・近似する場合に、引用だけ除いて
    // 返信本文を読むため。時刻と位置を持つのは、今まさに読もうとして
    // いるブロック自身を「既出」と誤認しないため（同一スキャンで
    // 上にある元メッセージは既出として使ってよい）。
    private static final class LineTextSeen {
        long atMs;
        int top = Integer.MAX_VALUE;
        long scanSeq;
    }
    private long currentLineScanSeq = 0;
    private final LinkedHashMap<String, LineTextSeen> recentLineTexts =
            new LinkedHashMap<>();
    // 直近の引用剥がし診断（引用の先頭・本文の先頭）。診断ログ用。
    private String lastQuoteDiag = "";
    // 再生待ち行列（最大5件）。ブロック単位で持ち、初出時刻と画面上の
    // Y位置で表示順（上→下）に並べ替える。安定確認の確定タイミングが
    // ずれても、上のブロックが下のブロックより先に読まれるようにする。
    // 上限に達した状態で同じ返信の続き（同一バッチ／連続確定）が来たら、
    // 古い項目を捨てる代わりに末尾の既存項目へ連結する。既読登録済みの
    // ブロックを捨てると二度と読まれないため、捨てるのは連結できない
    // 場合だけにし、その場合は診断ログに残す。
    private static final class QueuedBlock {
        String text;
        int top;          // 画面上の上端Y（不明なら Integer.MAX_VALUE）
        long firstSeenMs; // 成長チェーンの初出
        long enqueuedMs;  // キュー投入時刻（順序待ちの上限判定用）
        long seq;         // 同条件時の安定順序
        String kind = ""; // 対象種別（Muse / LINE）。順序待ち判定用
        long batch;       // 同時検出バッチ番号（バッチ内はY順）
        String boundsLabel = ""; // 診断用位置（L/R/中心）
        boolean media;    // LINEメディアのラベル（本文への連結対象外）
        long chainId;     // 同じブロックの続き（差分）を束ねるID（0=単独）
        int chainIndex;   // チェーン内の断片順（届いた順）
        String speaker = ""; // LINEグループの発言者名（わからなければ空）
        String replyTo;   // リプライなら引用された人（わからなければ空）。違えば null
        int orderTop;     // 並び順に使うY（続きは元ブロックのYを引き継ぐ）
        // 再生開始診断の遅れ内訳用。
        long orderWaitMs;       // バッチ収集・上の安定確認待ちで待った時間
        long orderWaitSinceMs;  // 順序待ちに入った時刻（0=待ち中でない）
        long focusWaitMs;       // 音声フォーカス待ちで待った時間
        long focusWaitSinceMs;  // フォーカス待ちに入った時刻
        long playbackWaitMs;    // 前項目の再生等でキューにいた時間（開始時確定）
        long startAttemptMs;    // 再生開始を試みた時刻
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
        long lastGrowthMs; // Muse: 最後に本文が伸びた時刻（静止判定用）
        long remainderSinceMs; // Muse: 未読の残りが出始めた時刻
        int sightings;
        String kind = ""; // 対象種別（Muse / LINE）
        int top = Integer.MAX_VALUE; // 画面上の上端Y（順序判定用）
        boolean media;    // LINEメディア（画像/スタンプ等）のラベル読み
        LineOrder.Item line; // LINE: どの発言か
    }
    // 安定確認を通過したブロック（表示順ソート用の位置・初出付き）
    private static final class ReadyBlock {
        long museTurn;
        String museCtx = "";
        String text;
        int top = Integer.MAX_VALUE;
        long firstSeenMs;
        String kind = ""; // 対象種別（Muse / LINE）
        long batch;
        String boundsLabel = ""; // 診断用位置（L/R/中心）
        boolean media;    // LINEメディア（画像/スタンプ等）のラベル読み
        long chainId;
        int chainIndex;
        int orderTop;
        String speaker = ""; // LINEグループの発言者名
        String replyTo;      // リプライなら引用された人（わからなければ空）
        String speech;       // LINE: 顔文字と絵文字を外した、声にする文
    }
    // 同一バッチとみなす初出時刻の幅。LINEの未読はトーク表示時に
    // まとめて現れるが、描画・安定確認の都合で検出が数百ms〜秒単位で
    // ずれる。初出時刻を第一キーにすると、先に検出された最下部の
    // 新着から読んでしまう（下→上）ため、バッチ内ではY座標（上→下、
    // 時系列）を優先する。
    private static final long AUTO_BATCH_WINDOW_MS = 3000;
    // LINEはキュー投入後この時間だけ開始を待ってバッチを集める
    // （上の未読が少し遅れて検出されても順序に入れられるように。
    // スキャン間隔の短縮に合わせて600ms→300ms。上の未読が安定確認
    // 待ちの間は順序待ちが別に効く）。
    private static final long AUTO_LINE_COLLECT_MS = 300;

    // バッチ番号の採番状態。直近の確定から窓内に確定したブロックは
    // 同じバッチとしてY座標順に読む（境界で割れないよう状態で持つ）。
    private long currentBatch = 0;
    private long currentBatchLastMs = 0;
    private String currentBatchKind = "";

    /** 確定ブロックにバッチ番号を割り当てる。 */
    private long assignBatch(String kind, long now) {
        // LINEは同じトークの間、会話の中の位置（LineOrder）だけで並べる。
        // 時間で分けると、遅れて確定した上の発言が後回しになる。
        if (!kind.equals(currentBatchKind)
                || (!KIND_LINE.equals(kind)
                        && now - currentBatchLastMs > AUTO_BATCH_WINDOW_MS)) {
            currentBatch++;
            currentBatchKind = kind;
        }
        currentBatchLastMs = now;
        return currentBatch;
    }

    /** 表示順比較: バッチ→Y座標（上→下）→初出。 */
    private static int compareBatchOrder(long aBatch, long aFirst, int aTop,
                                         long bBatch, long bFirst, int bTop) {
        if (aBatch != bBatch) return Long.compare(aBatch, bBatch);
        if (aTop != bTop) return Integer.compare(aTop, bTop);
        return Long.compare(aFirst, bFirst);
    }

    /**
     * キュー表示順比較。同じブロックの続き（差分）は元ブロックの
     * orderTop（初出時のY）を引き継ぐため、自動スクロールで続きの
     * 現在Yが小さくなっても先に割り込まない。チェーン内は届いた順
     * （chainIndex）、Y順は別々のブロックの間だけで使う。
     */
    static int compareOrder(long aBatch, int aOrderTop, long aChain,
                            int aChainIndex, long aFirst, long aSeq,
                            long bBatch, int bOrderTop, long bChain,
                            int bChainIndex, long bFirst, long bSeq) {
        if (aBatch != bBatch) return Long.compare(aBatch, bBatch);
        if (aOrderTop != bOrderTop) return Integer.compare(aOrderTop, bOrderTop);
        if (aChain != bChain) return Long.compare(aChain, bChain);
        if (aChainIndex != bChainIndex) {
            return Integer.compare(aChainIndex, bChainIndex);
        }
        if (aFirst != bFirst) return Long.compare(aFirst, bFirst);
        return Long.compare(aSeq, bSeq);
    }

    /** 音声フォーカス失敗時に項目をキューへ戻すべきか。 */
    static boolean shouldRequeueFocus(boolean focusError, boolean hasBlock) {
        return focusError && hasBlock;
    }

    /** フォーカス失敗の再試行間隔（5秒から倍々、上限30秒）。 */
    static long focusRetryDelayMs(int retryCount) {
        long delay = 5000L << Math.min(Math.max(retryCount - 1, 0), 3);
        return Math.min(delay, 30000L);
    }

    /**
     * LINE既読判定キー。短い文は前後の文脈（直上の発言・送信者ヒント等）
     * を含め、同じ短文が別の文脈で来たら別発言として読めるようにする。
     * 長い文は本文だけで十分一意なので文脈を含めない（文脈変化による
     * 読み直しを避ける）。
     */
    static String lineSeenKey(String text, String context) {
        if (text == null) return "";
        if (text.length() > 30 || context == null || context.isEmpty()) {
            return text;
        }
        return text + "\nctx:" + context;
    }

    /**
     * 同じ短文の再送らしいか。しばらく画面に無かったものが画面下部に
     * 現れた場合だけ新発言とみなす。上スクロールで過去分を表示した
     * 場合は再送にしない。
     * 直前の発言（文脈）まで同じで既読済み（contextSeen）の場合は、
     * さらに次の両方を満たすときだけ再送とみなす:
     * - LINEのスキャンが途切れていない（前回のLINEスキャンから
     *   3秒以内）。別アプリに移って戻っただけの場合、見ていなかった
     *   時間を「画面に無かった時間」に数えて既読の短文を読み直して
     *   しまうため。
     * - その短文を最後に見た後に上方向スクロールをしていない。
     *   上へスクロールして過去分を見てから下へ戻った場合の再表示を
     *   再送と誤認しないため。新着到着時の自動スクロール（下方向）は
     *   除外条件にしない。
     * - その短文を最後に見たのが、連続してLINEトークを見始めた時刻
     *   以後である。一覧・別アプリから同じトークへ戻り、段階表示の
     *   2回目のスキャンで既読短文が現れた場合、1回目のスキャンで
     *   スキャン連続性だけは回復してしまうため、見始めた時刻より前に
     *   最後に見た短文は再送にしない。
     */
    static boolean isLineRepeatOccurrence(boolean plainSeen, boolean contextSeen,
                                          long msSinceVisible, float centerY,
                                          int scrollDirection,
                                          boolean scanContinuous,
                                          boolean upScrollSinceVisible,
                                          long lastVisibleAtMs,
                                          long continuousSinceMs) {
        if (!plainSeen || msSinceVisible <= 10000
                || centerY < 0.55f || scrollDirection < 0) {
            return false;
        }
        // 連続して見始める前に最後に見た短文は、文脈が変わって
        // 見えても再送にしない。復帰時の段階表示で直上の発言が
        // まだ出ていないと、既読短文の文脈だけが変わって見えるため。
        if (continuousSinceMs <= 0 || lastVisibleAtMs < continuousSinceMs) {
            return false;
        }
        if (contextSeen && (!scanContinuous || upScrollSinceVisible)) {
            return false;
        }
        return true;
    }

    /**
     * 復帰直後の短文保留: 本文だけ既読で文脈が未読の短文は、直前の
     * 発言が段階表示でまだ出ていないことがあるため、見始めて2秒以内は
     * 既読登録も読み上げもせず保留する。保留中は「最後に見た時刻」を
     * 更新しない。直前の発言が無い（文脈が空）場合は保留せず、
     * 今までどおり読まない。
     */
    static boolean isLineShortHold(boolean plainSeen, boolean contextSeen,
                                   boolean hasPrev, long now,
                                   long continuousSinceMs,
                                   long prevVisibleAtMs) {
        return plainSeen && !contextSeen && hasPrev
                && continuousSinceMs > 0
                && prevVisibleAtMs < continuousSinceMs
                && now - continuousSinceMs < 2000;
    }

    /**
     * 保留の2秒が過ぎた後の判断: 文脈が未読で直前の発言が見えていれば、
     * 離れている間に届いた新しい発言として読む。文脈まで既読なら
     * 読まない（段階表示で直前が出そろった既読短文）。
     */
    static boolean isLineShortJudgeRead(boolean plainSeen, boolean contextSeen,
                                        boolean hasPrev, long now,
                                        long continuousSinceMs,
                                        long prevVisibleAtMs) {
        return plainSeen && !contextSeen && hasPrev
                && continuousSinceMs > 0
                && prevVisibleAtMs < continuousSinceMs
                && now - continuousSinceMs >= 2000;
    }

    private final LinkedHashMap<String, PendingBlock> pendingBlocks = new LinkedHashMap<>();
    // 候補ブロックとその画面上の位置・送信者ヒント（自分の発言の除外判定用）
    private static final class BlockInfo {
        String speaker = ""; // LINEグループの発言者名（わからなければ空）
        String replyTo;        // リプライなら引用された人（わからなければ空）。違えば null
        boolean lineOwn;       // 自分のリプライか（文字の位置では見分けにくいもの）
        LineReply.Piece piece; // LINE: 画面のどの部品か
        List<BlockInfo> twins; // LINE: 同じ署名で、ほかの場所にもある画像
        boolean card;          // LINE: リンクのカードの文か画像（読まない）
        boolean underLink;     // LINE: URLのある発言のすぐ下か（診断用）
        String replySplit;     // LINE: リプライの説明文を分けた手がかり（診断用）。違えば null
        String linkName;       // LINE: 下のカードを見てURLに戻す前の文。違えば null
        LineOrder.Item line;   // LINE: 会話の中の位置（位置が取れなければ null）
        boolean unread;        // LINE: 「ここから未読メッセージ」より下か
        String text;
        boolean museShort;     // Museの20字未満
        String museCtx = "";   // 直上の文（同じ短文の別発言を見分ける）
        boolean museAfterOwn;  // 直上が自分の発言か
        boolean museAnswer;    // 送信を見届けた自分の発言より下か
        long museTurn;         // 送信を確認できた回の番号（0=対象外）
        String museBase;       // 回の番号を付ける前の既読ハッシュの元
        BlockInfo museContainer; // 離れた場所で同じ文を含む別ブロック
        boolean museInReply;   // 返事の枠の中にある短い文（見出し等）か
        boolean museHasNext;   // 同じ枠で、すぐ下に続きの文があるか
        boolean museOldPart;   // 隣の文（続き、無ければ上の文）が既読か
        boolean museBelow;     // 前回の画面に見えていた文より下に現れたか
        int museKey;           // 会話の中での並び順（スクロールで変わらない）
        boolean museOld;       // さかのぼって現れた過去の文か
        boolean museRepeat;    // 会話の一番下に新しく出たか（診断用）
        boolean museCut;       // 直上の文が見えず、既読か判断できない短い文か
        boolean museHidden;    // 画面の外にある文か
        Rect museFrame;        // 返事の枠（同じ枠の文は同じ返事）
        Rect bounds;      // 画面座標。取得できなければ null
        // 祖先ノードの bounds（近い順、最大8段）。テキスト自体は全幅でも
        // 親バブルが右寄せなら自分の発言と判定するために保持する。
        List<Rect> ancestorBounds = new ArrayList<>();
        Rect ownBounds;   // 自分の発言判定に一致した bounds（診断用）
        String hint = ""; // 祖先ノードの contentDescription 等（送信者判定用）
        // LINEメディア（画像/スタンプ等）用。mediaLabel が非nullなら
        // text は読み上げラベル（「画像」等）、hashText は既読判定用の
        // 署名（ラベルだけだと全メディアが同一ハッシュになるため）。
        String mediaLabel;
        String mediaReason = ""; // 判定根拠（診断用）
        String hashText;         // 既読ハッシュの元文字列（nullなら text）
        boolean quoteHint;       // 説明文に「返信」「リプライ」等がある
        boolean ownQuoteHint;    // 自ノードの説明文に「返信」等がある
        String viewId = "";      // 自ノードの viewId
        boolean quoteViewId;     // 自分/祖先の viewId が reply/quote 系
        boolean ownQuoteViewId;  // 自ノードの viewId が reply/quote 系
        boolean quotePreview;    // 構造判定で引用プレビューとみなした
        boolean combinedParent;  // 子ブロック複数を含む結合ブロック
        String quoteStrippedFrom; // 構造判定で剥がした引用文（診断用）
        // text が getText() でなく contentDescription 由来か。
        // 「戻る」ボタン等の説明文だけのノードをトーク名と取り違えないため。
        boolean fromContentDescription;
        String plainText = ""; // getText() の文字列（トーク名判定用）

        /** 同じ署名の画像のうち、先に出す側に、もう片方を覚えさせる。 */
        void addTwin(BlockInfo other) {
            if (twins == null) twins = new ArrayList<>();
            twins.add(other);
            if (other.twins != null) twins.addAll(other.twins);
        }
    }

    private static String hashTextOf(BlockInfo info) {
        return info.hashText != null ? info.hashText : info.text;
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
    private static final class ReadChain {
        String text;
        long chainId;
        int orderTop;
        long firstSeenMs;
        long batch;
        int nextIndex = 1;
        String ctx = ""; // 20字未満の本文は、直上の文も同じときだけ続きとみなす
        long turn;       // Museの回の番号。別の回の同じ文は続きとみなさない
    }
    private final ArrayDeque<ReadChain> recentReadTexts = new ArrayDeque<>();
    /** Museの短い文の観察記録（ハッシュ→初出・最後に伸びた時刻）。 */
    private static final class ShortTrack { long turn; String text; String ctx; long first; long since; boolean grew; }
    private final LinkedHashMap<String, ShortTrack> museShortTracks = new LinkedHashMap<>();
    private java.util.HashMap<String, Integer> musePrevShortCount = new java.util.HashMap<>();
    private long lastMuseScanAtMs = 0;
    // 送信を見届けた（返事がまだ無い状態で見えた）自分の発言。これより
    // 下に出るものは新しい返事で、スクロール直後でも過去分ではない。
    private String museSentText;
    private String museSentAnswer = ""; // 前回、そのすぐ下にあった返事
    private java.util.HashSet<String> museVisibleTexts = new java.util.HashSet<>();
    private long museSentSeenAtMs = 0;
    private static final long MUSE_SENT_KEEP_MS = 30 * 60_000;
    // 入力欄が「文字あり→空」になり、同じ頃に自分の発言が増えたら、送信
    // したと確認できる。その発言より下の返事には回の番号を付け、前に
    // 読んだ文と同じ文でも読む（スクロールでは入力欄が変わらない）。
    private static final long MUSE_SEND_WINDOW_MS = 3000;
    private String museInputText = "";    // 今回のスキャンで見えた入力中の文
    private boolean museHintShown = false; // 今回、入力欄の案内文が見えたか
    private boolean museHintEver = false;
    private boolean museInputFilled = false;
    private long museSendAtMs = 0;
    private String museTyped = "";        // 入力欄で最後に見えた文
    private long museTurnSendAtMs = 0;    // 最後の回のもとになった送信
    // 前回の画面に見えていた文（上から順）。今回の画面と突き合わせて、
    // 下に続いた文・さかのぼって現れた過去の文・画面の外へ出た文を
    // 見分ける。画面に入りきらない長い返事でも、同じ回の返事として扱える。
    private static final class MuseItem {
        String text;
        boolean own;
        boolean ui;       // 枠の外の短い文字（ボタン名等かもしれない）
        long turn;        // 返事: 何回目の返事か / 自分の発言: そこから始まる回
        long upTurn;      // 自分の発言: すぐ上の返事の回
        long seenAt;      // 初めて見えた時刻
        long newAt;       // 自分の発言: 会話の一番下に現れた時刻
        boolean sure;          // 自分の発言: 送ったばかりと確かめられたか
        boolean fresh;         // 前から見えていた文の下に、新しく出た文か
        boolean attached; // 自分の発言: 前回見えていた文の下に増えたか
        int key;
        int top;
        int bottom;
        String base;      // 既読ハッシュの元と直上の文（短い文の見分け用）
        String ctx = "";
        boolean cut;
        BlockInfo info;
    }
    /** 送信を確認できた1回分のやりとり。 */
    private static final class MuseTurn {
        // この回の文と、そのすぐ上の文（上が一つに決まらなければ空文字）
        final java.util.HashMap<String, String> before = new java.util.HashMap<>();
        long id;
        String own;
        String above = "";  // 自分の発言のすぐ上の文
        String first = "";  // 返事の最初の文
        final java.util.LinkedHashSet<String> texts = new java.util.LinkedHashSet<>();
    }
    private List<MuseItem> museItems = new ArrayList<>();
    private long museItemsAtMs = 0;
    private final ArrayDeque<MuseTurn> museTurns = new ArrayDeque<>(); // 新しい順
    private List<MuseItem> museGone = new ArrayList<>(); // 今回、画面の外へ出た文
    private MuseItem museBottom;    // 会話の一番下の文
    private boolean museBack = false; // さかのぼって見ている間か
    private long museBackAtMs = 0;
    private String museBottomUp = "";    // そのすぐ上の文
    private String museBottomUpper = ""; // さらに上の文
    private static final long MUSE_FLOW_MS = 1000;
    private int museFlow = 0;       // 画面が実際に動いた向き（1=下へ、-1=上へ）
    private long museFlowAtMs = 0;
    private int museDirTrust = 0;   // 知らせの向きが実際と合っていた回数（逆なら減る）
    // 画面が動いても同じ位置に残る短い文字（画面上部の名前等）
    private final java.util.HashSet<String> museFixed = new java.util.HashSet<>();
    private Rect museFrameNow;      // 収集中の返事の枠
    private int museScreenWidth = 0;
    private long chainCounter = 0;
    // LINE短文の再送判定用: 本文ハッシュ→最後に画面で見た時刻
    private final LinkedHashMap<String, Long> linePlainVisibleAtMs =
            new LinkedHashMap<>();
    // LINE初回表示・トーク切替の既読登録用。トークは画面上部の
    // トーク名で識別する（表示集合の入れ替わり率では、8件同時の
    // 新着をトーク切替と誤判定したり、同じトークへ戻ったときの
    // 新着を既読化したりするため）。
    private boolean lineFirstScanPending = true;
    private long lastLineScanAtMs = 0; // 前回のLINEスキャン時刻（連続性判定用）
    // 連続してLINEトークを見始めた時刻。スキャンが3秒超途切れた／
    // 一覧画面を挟んだ／別トークへ移ったら見直す。既読短文の再送
    // 判定で「最後に見たのが見始めた後か」を確かめるために使う。
    private long lineContinuousSinceMs = 0;
    // 直前にトーク一覧画面を見ていたか。一覧の後に開いたトークで
    // トーク名が取れない場合も、過去分を読み上げないよう既読登録する。
    private boolean lineAfterListScreen = false;
    private String currentLineTalkTitle;
    private boolean lineTalkBaselinePending = false;
    // 説明文だけのボタン（getText() が空でクラス名が Button で終わる）を
    // 発言対象から外した記録。実機でボタンの形を確かめられるよう、
    // 同じラベル＋クラスは診断に1回だけ残す。
    private final LinkedHashSet<String> lineButtonDiagSeen = new LinkedHashSet<>();
    private final ArrayList<String> lineButtonExcludedThisScan = new ArrayList<>();
    // グループ送信者名。送信者アイコンの説明文「○○のプロフィール」
    // 「○○のプロフィール画像」「○○のプロフィール写真」から○○を
    // 覚え、本文が名前と完全一致するブロック（名前表示）を発言候補
    // から外す。説明文の形は想定で実機未確認のため、外したときは
    // 名前自体を残さず文字数だけ診断に1回残す。上限500件・古い順削除。
    private final LinkedHashSet<String> lineSenderNames = new LinkedHashSet<>();
    // 今の画面に出ている発言者名とその上端Y（名前を読むため）
    private static final class LineName {
        final String name;
        final int top;
        LineName(String name, int top) {
            this.name = name;
            this.top = top;
        }
    }
    private final ArrayList<LineName> lineNamesNow = new ArrayList<>();
    // 今の画面の文字と画像の位置（リプライの吹き出しを見つけるため）
    private final ArrayList<LineReply.Piece> linePieces = new ArrayList<>();
    private final LineCard lineCard = new LineCard();
    private final LineReplyText lineReplyText = new LineReplyText();
    // リプライの本文と引用（カードと取り違えないため）
    private final LinkedHashSet<LineReply.Piece> lineReplyParts = new LinkedHashSet<>();
    private static final String LINE_CARD_MARK = "【カード】";
    // カードを初めて見た時刻（落ち着いて見えたら既読にする）
    private final LinkedHashMap<String, Long> lineCardSeenAtMs = new LinkedHashMap<>();
    private int lineListBottom = -1;   // 発言の一覧の下端（一覧の部品が取れなければ負）
    // URLのすぐ下の画像で、その下がまだ見えないものを見つけた時刻。カードの画像か
    // 写真か、下が見えるまで待つ。見えないままなら写真として読む
    private long lineWaitSinceMs = 0;
    private static final long LINE_PICTURE_WAIT_MS = 2000;
    // 今の画面と前回の画面にある、字の無い顔文字・絵文字だけの文。もともと
    // 発言候補に入らないので、読まなかったことを診断に残すためだけに使う
    private LinkedHashSet<String> lineFacesNow = new LinkedHashSet<>();
    private LinkedHashSet<String> lineFacesBefore = new LinkedHashSet<>();
    private String lineSpokenName = ""; // 直前に読んだ発言の発言者
    private long lineSpokenAtMs = 0;
    // 同じ人の発言が続いても、これだけ間が空いたら名前を読み直す
    private static final long LINE_NAME_AGAIN_MS = 3 * 60_000;
    private final LinkedHashSet<String> lineSenderNameDiagSeen =
            new LinkedHashSet<>();
    // LINE入力欄（isEditable）の上端Y。毎スキャン -1 に初期化し、
    // collectBlocks で見えている入力欄の上端を覚える。入力欄より下
    // （縦中心が入力欄上端以上）のブロックは下部ボタン名等として
    // 発言候補から外す（キーボード開閉でボタン名を読む対策。
    // 文言一覧では除外しない）。
    private int lineInputTop = -1;
    private int lineInputTopBefore = -1; // 入力欄が最後に見えたときの上端
    private long lineInputSeenAtMs = 0;  // 入力欄が最後に見えた時刻（0=まだ見ていない）
    private long lineUntitledSinceMs = 0; // トーク名が見えなくなった時刻（0=見えている）
    // 発言が会話のどこにあるか（読む順番と、未読の側かどうか）
    private final LineOrder lineOrder = new LineOrder();
    // 開いた直後、区切りがまだ見えないうちに既読にした発言。区切りが見えたら、
    // 区切りより下のものは未読に戻す。
    private static final class LineTentative {
        LineOrder.Item item;
        String hash;
        boolean counted;
        final List<String> hashes = new ArrayList<>();
    }
    private final ArrayList<LineTentative> lineTentative = new ArrayList<>();
    // 既読の番号→それを付けた発言。未読の中に、同じ短文が同じ文の後に2回
    // 出たとき、2つ目を読み終えたものと取り違えないため。
    private final LinkedHashMap<String, LineOrder.Item> lineReadItems =
            new LinkedHashMap<>();
    private boolean lineBaselineUntitled = false; // トーク名が出る前に始めた既読登録か
    private long lineTalkSinceMs = 0;  // このトークを見始めた時刻
    private boolean lineTalkFromStart = true; // 起動（オン）して最初のトークか
    private long lineApartSinceMs = 0; // 前の画面とつながらない画面を見た時刻
    private int linePlacedFrom = -1;   // 前に位置を付けたとき、画面の一番上が何番目だったか
    // 区切りのすぐ下に、まだ何も出ていない場所があるか（その場所の位置）
    private int lineHoleKey = Integer.MAX_VALUE;
    private long lineHoleSinceMs = 0;
    private String lineSkipLogged = ""; // 続けて同じ理由を残さないため
    // LINE過去閲覧中: 上方向スクロールで過去を見ている間は、見えた
    // 発言を読まず既読登録だけする。通常時に一番下の発言の位置
    // （末尾）を毎スキャン覚え、末尾が再び見える／最下部になったら
    // 閲覧中を解除してその回から通常判定に戻す（末尾より下の未読は
    // 新着として読む）。閲覧中は末尾を更新しない。
    private int lineTailKey = Integer.MAX_VALUE; // 一番下の発言の位置（まだ無ければ最大値）
    private boolean lineBrowsingPast = false;
    // トーク表示直後の既読登録（表示が落ち着くまで続ける）。
    private boolean lineBaselineSettling = false;
    private long lineBaselineStartedAtMs = 0;
    private long lineBaselineLastUnknownAtMs = 0;
    private int lineBaselineOnlyCount = 0;
    private boolean lineBaselineDividerSeen = false;
    // トーク名判定の診断用。前回スキャンで判定したトーク名（null=取れず／
    // 一覧画面）と、判定が変わったときに1行だけ残すための保留情報。
    // トーク名自体は診断に残さない（文字数・位置・前回との関係だけ）。
    private String lastDetectedLineTalkTitle;
    private boolean lineTalkTitleDetectionSeen = false;
    private boolean pendingTalkTitleDiag = false;
    private boolean pendingTalkTitleFound = false;
    private int pendingTalkTitleChars = 0;
    private int pendingTalkTitleTop = -1;
    private float pendingTalkTitleTopRatio = -1f;
    private String pendingTalkTitleRelation = ""; // 初回／同じ／別
    // 音声フォーカス失敗時の再試行（項目を消さずに待つ）
    private QueuedBlock currentAutoBlock;
    // 実際に音が鳴り始めた時点で「再生開始」診断を出す対象。
    // 手動の選択読み上げが割り込んだら消す。
    private QueuedBlock autoPlaybackDiagBlock;
    private long focusRetryUntilMs = 0;
    private int focusRetryCount = 0;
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
    // 「スキャン実行」「既読のみ」の診断間引き用（カテゴリ→直前の内容キー）。
    // イベントスキャンごとにこの2行が対で増え、診断12行枠を埋めるため、
    // 同内容は内容が変わるまで繰り返し残さない。
    private final LinkedHashMap<String, String> lastDedupedDiagKey =
            new LinkedHashMap<>();
    // 次回スキャンは既読登録のみ。立つのはスイッチをオンにした／対象
    // パッケージ設定を変更した瞬間と、既読履歴が空のまま初回読み込み
    // したとき（loadSeenIfNeeded）だけ。サービス再起動直後に無条件で
    // 立てると、履歴があるのに再起動後最初に見えた新着まで既読化して
    // 読まれなくなるため、初期値は空にする。
    // アプリ切替では立てない（離れている間に届いた返信を既読化しないため）。
    private final java.util.HashSet<String> baselinePendingKinds =
            new java.util.HashSet<>();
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
            lastPeriodicTickMs = nowMs();
            try {
                if (!isAutoEnabled()) {
                    periodicRunning = false;
                    return;
                }
                // 対象アプリが前面に見えているときだけ再スキャンする。
                // 候補集合が6回連続で変わらなければ6回に5回休んで
                // 実質1.5秒間隔にする（変化イベントで解除。間隔を
                // 0.25秒に短縮しても、変化なし時の実質間隔は従来どおり
                // 1.5秒に保って電池・CPU負荷を増やさない）。
                // 署名は候補ハッシュ集合なので、新規ブロックが現れれば
                // 必ず署名が変わり、間引き中でも次の実スキャンで検出する。
                boolean backoff = unchangedPeriodicCount >= 6
                        && pendingBlocks.isEmpty();
                if (isTargetForeground()
                        && (!backoff || (periodicSkipCounter++ % 6 == 0))) {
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
    // 「対象外パッケージ」等の診断間引き（パッケージ→最後に残した時刻）。
    // アプリごとに60秒に1回まで。2つのアプリが交互に来ても間引きが
    // 効き、Museの記録が押し出されないようにする。
    private final java.util.HashMap<String, Long> lastDiagSkipAt =
            new java.util.HashMap<>();
    private android.content.SharedPreferences.OnSharedPreferenceChangeListener prefsListener;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        getSharedPreferences(AUTO_PREFS, MODE_PRIVATE).edit()
                .putLong(SERVICE_CONNECTED_AT_KEY, nowMs())
                .apply();
        cancelServiceOffNotification(this);
        StatusWidgetProvider.refresh(this);
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        connected = this;
        showIndicator();
        player = new TextPlayer(this, new TextPlayer.Listener() {
            @Override
            public void onPlaybackStarted(long synthMs) {
                handler.post(() -> {
                    QueuedBlock block = autoPlaybackDiagBlock;
                    if (block == null) return;
                    autoPlaybackDiagBlock = null;
                    long elapsed = Math.max(0, nowMs() - block.firstSeenMs);
                    if (KIND_MUSE.equals(block.kind)) {
                        // Museの再生開始は別枠（直近10行）に、初出からの
                        // 時間と遅れの内訳・文字数だけ残す。本文は残さない。
                        appendPlayDiag(elapsed, block, synthMs);
                    } else {
                        String play = "再生開始 初出から" + elapsed + "ms 内訳 前項目待ち"
                                + block.playbackWaitMs + "ms 合成" + synthMs
                                + "ms 順序待ち" + block.orderWaitMs + "ms ";
                        appendLinePlayDiag(play, block);
                        diagForKind(block.kind, lastWindowPackage, "scan",
                                play + block.boundsLabel
                                        + " 並び" + block.orderTop
                                        + " 残キュー " + queueOrderLabel(),
                                block.text);
                    }
                });
            }

            @Override
            public void onDone(Exception error) {
                handler.post(() -> {
            autoPlayingSinceMs = 0;
            autoStopRequestedAtMs = 0;
            boolean focusError =
                    error instanceof TextPlayer.FocusUnavailableException;
            if (error != null && !focusError) Log.e(TAG, "read failed", error);
            hideButton();
            if (shouldRequeueFocus(focusError, currentAutoBlock != null)
                    && isAutoEnabled()) {
                // 通話中等でフォーカスを取れなかった／着信で止まった項目は
                // 消さずにキュー先頭へ戻し、時間を空けて再試行する。
                QueuedBlock focusWaiting = currentAutoBlock;
                if (focusWaiting.focusWaitSinceMs == 0) {
                    focusWaiting.focusWaitSinceMs = nowMs();
                }
                autoPlaybackDiagBlock = null;
                pendingAutoQueue.add(0, focusWaiting);
                lineSpokenName = ""; // 読み直すときは名前から読む
                currentAutoBlock = null;
                focusRetryCount++;
                long delay = focusRetryDelayMs(focusRetryCount);
                focusRetryUntilMs = nowMs() + delay;
                // 本文の伏せ判定は表示中アプリでなく項目のkindで決める
                // （別アプリ画面でLINE発言を再生待ちしても本文を残さない）。
                diagForKind(focusWaiting.kind, lastWindowPackage, "scan",
                        "音声フォーカス不可のため待機(再試行" + focusRetryCount
                                + "回目 " + (delay / 1000) + "秒後 残キュー"
                                + pendingAutoQueue.size() + "件)",
                        focusWaiting.text);
                handler.postDelayed(
                        SelectionReadService.this::tryStartQueuedAutoRead, delay);
                updateIndicator();
                return;
            }
            currentAutoBlock = null;
            autoPlaybackDiagBlock = null;
            if (error == null) focusRetryCount = 0;
            // 自動読み上げのキューがあれば表示順で続けて読む。割り込みはしない。
            if (isAutoEnabled()) {
                tryStartQueuedAutoRead();
            } else {
                pendingAutoQueue.clear();
            }
                    updateIndicator();
                });
            }
        });
        // スイッチ／対象パッケージ変更を検知し、その時点の表示を即時に既読登録する
        // （デバウンス待ちの間に来た新規返信まで既読化しないため）
        prefsListener = (prefs, key) -> {
            if (VoicePrefs.STYLE_KEY.equals(key)) updateIndicatorFace();
            if (INDICATOR_KEY.equals(key)) {
                if (isIndicatorEnabled()) {
                    showIndicator();
                } else {
                    hideIndicator();
                }
            }
            if (AUTO_KEY.equals(key) || AUTO_LINE_KEY.equals(key)
                    || AUTO_PACKAGE_KEY.equals(key)) {
                if (isAutoEnabled()) {
                    // オンにした種別だけ初回既読登録する（他方は継続）
                    if (AUTO_LINE_KEY.equals(key)) {
                        if (prefs.getBoolean(AUTO_LINE_KEY, false)) {
                            baselinePendingKinds.add(KIND_LINE);
                        }
                    } else if (prefs.getBoolean(AUTO_KEY, false)) {
                        baselinePendingKinds.add(KIND_MUSE);
                    }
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
        VoicePrefs.prefs(this).registerOnSharedPreferenceChangeListener(prefsListener);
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
            if (LINE_PACKAGE.equalsIgnoreCase(pkg)) {
                // 画面が変わったら、前の一覧の何番目かとは比べられない
                useScrollOf(KIND_LINE);
                lastScrollY = -1;
                lastScrollFromIndex = -1;
                lastScrollToIndex = -1;
                linePlacedFrom = -1;
            }
            if (pkg != null && !pkg.equals(lastWindowPackage)) {
                String prevPkg = lastWindowPackage;
                lastWindowPackage = pkg;
                // LINEを開いただけでは既読登録しない。同じトークへ戻った
                // 場合、離れている間の新着を読めるようにするため。
                // 過去分の既読登録は、スキャン側でトーク名の変化
                // （別トークを開いた）・初回表示・スイッチオンを
                // 検知したときだけ行う。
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
                long nowMs = nowMs();
                int scrollY = event.getScrollY();
                int maxScrollY = event.getMaxScrollY();
                int fromIndex = event.getFromIndex();
                int toIndex = event.getToIndex();
                useScrollOf(targetKind(pkg));
                int direction = 0;
                // LINEの一覧は位置（scrollY）がいつも0で、代わりに動いた量が
                // 届く。トークを開いたときや並べ直しでも知らせが来るが、その
                // ときの量は0で、利用者が動かしたものではない。
                int moved = LINE_PACKAGE.equalsIgnoreCase(pkg) && Build.VERSION.SDK_INT >= 28
                        ? event.getScrollDeltaY() : -1; // -1 は量が届かないとき
                boolean still = moved == 0;
                if (moved > 0 || moved < -1) {
                    direction = moved > 0 ? 1 : -1;
                } else if (still) {
                    // 返信の引用を押して元の発言へ飛んだとき等は、量が0のまま
                    // 離れた所が映る。開いた直後は、未読の区切りへ飛ぶので除く。
                    if (fromIndex >= 0 && toIndex >= 0 && toIndex < lastScrollFromIndex
                            && event.getItemCount() >= lastScrollCount
                            && nowMs - lineTalkSinceMs > LINE_BASELINE_MAX_MS) {
                        direction = -1;
                        still = false;
                    } else if (fromIndex > lastScrollToIndex && lastScrollToIndex >= 0
                            && nowMs - lineTalkSinceMs > LINE_BASELINE_MAX_MS) {
                        direction = 1; // 「↓」で下へ飛んだ
                        still = false;
                    }
                } else if (scrollY >= 0 && lastScrollY >= 0 && scrollY != lastScrollY) {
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
                    lastScrollDirAtMs = nowMs;
                    if (direction < 0) {
                        lastUpScrollAtMs = nowMs;
                        // LINEで上方向（過去へ）スクロールしたら
                        // 「過去を閲覧中」にする。閲覧中に見えた発言は
                        // 読まず既読登録だけし、末尾は更新しない。
                        // スクロール位置が取れるときだけ有効にする
                        // （取れないと最下部で解除できず、黙ったままに
                        // なることがあるため）。
                        if (LINE_PACKAGE.equalsIgnoreCase(pkg)
                                && ((fromIndex >= 0 && toIndex >= 0
                                        && event.getItemCount() > 0)
                                    || (maxScrollY > 0 && scrollY >= 0))) {
                            lineBrowsingPast = true;
                        }
                    }
                } else if (!still && nowMs - lastScrollAtMs > 500) {
                    // 方向が取れないスクロールが単発で来たら、古い方向を
                    // 引き継がない（過去の上スクロールが新着到着時の
                    // 自動スクロールに誤って適用されるのを防ぐ）。
                    lastScrollDirection = 0;
                }
                if (!still) lastScrollAtMs = nowMs;
                if (fromIndex >= 0 && event.getItemCount() > 0) {
                    // 表示範囲の末尾到達で最下部判定（scrollY代替）
                    lastScrollAtBottom = toIndex >= event.getItemCount() - 1;
                }
                if (scrollY >= 0) lastScrollY = scrollY;
                if (fromIndex >= 0) lastScrollFromIndex = fromIndex;
                if (toIndex >= 0) lastScrollToIndex = toIndex;
                lastScrollCount = event.getItemCount();
                lastScrollToldAtMs = nowMs;
                if (maxScrollY > 0 && scrollY >= 0) {
                    lastScrollAtBottom = scrollY >= maxScrollY - 2;
                }
                // スクロール位置が最下部になったら過去閲覧中を解除する
                // （次のスキャンから通常判定。末尾より下の未読は読む）。
                // 上方向スクロール直後でまだ最下部付近の場合は解除しない。
                if (LINE_PACKAGE.equalsIgnoreCase(pkg)
                        && lastScrollAtBottom && direction >= 0) {
                    lineBrowsingPast = false;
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

    /** スクロールの記録を、kind のアプリのものに切り替える。 */
    private void useScrollOf(String kind) {
        if (kind == null || kind.equals(scrollKind)) return;
        ScrollMemo m = new ScrollMemo();
        m.atMs = lastScrollAtMs;
        m.upAtMs = lastUpScrollAtMs;
        m.dirAtMs = lastScrollDirAtMs;
        m.direction = lastScrollDirection;
        m.atBottom = lastScrollAtBottom;
        m.y = lastScrollY;
        m.from = lastScrollFromIndex;
        m.to = lastScrollToIndex;
        m.count = lastScrollCount;
        m.toldAtMs = lastScrollToldAtMs;
        scrollMemos.put(scrollKind, m);
        m = scrollMemos.get(kind);
        if (m == null) m = new ScrollMemo();
        lastScrollAtMs = m.atMs;
        lastUpScrollAtMs = m.upAtMs;
        lastScrollDirAtMs = m.dirAtMs;
        lastScrollDirection = m.direction;
        lastScrollAtBottom = m.atBottom;
        lastScrollY = m.y;
        lastScrollFromIndex = m.from;
        lastScrollToIndex = m.to;
        lastScrollCount = m.count;
        lastScrollToldAtMs = m.toldAtMs;
        scrollKind = kind;
    }

    private boolean isAutoEnabled() {
        android.content.SharedPreferences p =
                getSharedPreferences(AUTO_PREFS, MODE_PRIVATE);
        return p.getBoolean(AUTO_KEY, false) || p.getBoolean(AUTO_LINE_KEY, false);
    }

    /** パッケージの対象種別。対象外・該当スイッチオフなら null。 */
    private String targetKind(String pkg) {
        if (pkg == null || pkg.equals(getPackageName())) return null;
        android.content.SharedPreferences p =
                getSharedPreferences(AUTO_PREFS, MODE_PRIVATE);
        String lower = pkg.toLowerCase(Locale.ROOT);
        if (lower.equals(LINE_PACKAGE)) {
            return p.getBoolean(AUTO_LINE_KEY, false) ? KIND_LINE : null;
        }
        if (!p.getBoolean(AUTO_KEY, false)) return null;
        if (lower.equals(MUSE_PACKAGE) || lower.contains("muse")) return KIND_MUSE;
        String manual = p.getString(AUTO_PACKAGE_KEY, "");
        if (manual != null && !manual.trim().isEmpty()
                && lower.contains(manual.trim().toLowerCase(Locale.ROOT))) {
            return KIND_MUSE;
        }
        return null;
    }

    /** 既読ハッシュ。Museは従来形式のまま（既読履歴を壊さない）、
     * LINEは接頭辞で分けて同文の衝突を避ける。 */
    private String hashFor(String kind, String text) {
        return KIND_LINE.equals(kind) ? hashOf("LINE\n" + text) : hashOf(text);
    }

    /**
     * 対象判定: Museアプリ（com.facebook.aura）、パッケージ名に "muse" を
     * 含むアプリ、またはメイン画面で手入力した文字列を部分一致で含む
     * アプリ（自アプリ除く）。
     */
    private boolean isMusePackage(String pkg) {
        return targetKind(pkg) != null;
    }

    /**
     * 診断記録: 時刻・パッケージ・イベント・判定結果・候補先頭30文字を
     * 診断画面用に保存する。Logcat には本文先頭を出さない（候補は
     * 文字数だけ、判定結果に埋め込まれた引用・本文・説明文の先頭も伏せる）。
     */
    private void diag(String pkg, String eventKind, String result, String candidate) {
        diag(pkg, eventKind, result, candidate, LINE_PACKAGE.equals(pkg));
    }

    /**
     * 項目のkindで本文の伏せ判定をする診断。再生開始・順序待ち・
     * 音声フォーカス待ち・ウォッチドッグ強制確定／強制開始など、
     * 表示中アプリ（pkg）が項目の出所と違う場面で使う。別アプリ画面で
     * LINE発言を再生しても、設定オフなら本文を診断に残さない。
     */
    private void diagForKind(String kind, String pkg, String eventKind,
                             String result, String candidate) {
        diag(pkg, eventKind, result, candidate, KIND_LINE.equals(kind));
    }

    private void diag(String pkg, String eventKind, String result,
                      String candidate, boolean candidateIsLine) {
        if (candidate != null) candidate = LineCard.asArrived(candidate);
        // 「スキャン実行」「既読のみ」は同内容なら間引く（定期スキャンは
        // diagPeriodic 側で30秒間引き済みなので対象外）。
        if ("scan".equals(eventKind) && result != null) {
            String category = result.startsWith("スキャン実行") ? "scanExec"
                    : result.startsWith("既読のみ") ? "seenOnly" : null;
            if (category != null) {
                String key = pkg + "|" + result + "|"
                        + (candidate == null ? "" : hashOf(candidate));
                if (key.equals(lastDedupedDiagKey.get(category))) return;
                lastDedupedDiagKey.put(category, key);
            }
        }
        String time = new java.text.SimpleDateFormat("HH:mm:ss", Locale.US)
                .format(new java.util.Date());
        // LINE本文は既定で診断に残さない（文字数と判定理由だけ）。
        // 引用診断の引用・本文の先頭も同じく伏せる。設定で残すこともできる。
        boolean hideLineBody = candidateIsLine
                && !getSharedPreferences(AUTO_PREFS, MODE_PRIVATE)
                        .getBoolean(DIAG_LINE_BODY_KEY, false);
        String shownResult = hideLineBody && result != null
                ? result.replaceAll("「[^」]*」", "「…」")
                        .replaceAll("説明文:[^)]*", "説明文:…")
                : result;
        StringBuilder sb = new StringBuilder();
        sb.append(time).append(' ').append(appLabel(pkg)).append(' ')
                .append(eventKind).append(' ').append(shownResult);
        int candidateChars = -1;
        if (candidate != null && !candidate.isEmpty()) {
            String flat = candidate.replaceAll("\\s+", " ").trim();
            candidateChars = flat.length();
            sb.append(" [").append(flat.length()).append("字]");
            if (!hideLineBody) {
                sb.append(' ').append(
                        flat.substring(0, Math.min(30, flat.length())));
            }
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
        String logResult = result == null ? ""
                : result.replaceAll("「[^」]*」", "「…」")
                        .replaceAll("説明文:[^)]*", "説明文:…");
        Log.i(TAG, "auto-diag " + time + ' ' + appLabel(pkg) + ' '
                + eventKind + ' ' + logResult
                + (candidateChars >= 0 ? " [" + candidateChars + "字]" : ""));
    }

    /** 診断用の対象アプリ名（例: [LINE] jp.naver.line.android）。 */
    private String appLabel(String pkg) {
        if (pkg == null) return "null";
        if (pkg.equalsIgnoreCase(LINE_PACKAGE)) return "[LINE] " + pkg;
        if (pkg.equalsIgnoreCase(MUSE_PACKAGE)) return "[Muse] " + pkg;
        return pkg;
    }

    /**
     * Museの「再生開始」を別枠（直近10行）に残す。初出からの時間、
     * 前項目待ち・合成・順序待ちの内訳と文字数だけ。本文は残さない。
     */
    private void appendPlayDiag(long elapsedMs, QueuedBlock block, long synthMs) {
        String time = new java.text.SimpleDateFormat("HH:mm:ss", Locale.US)
                .format(new java.util.Date());
        String line = time + " 再生開始 初出から" + elapsedMs
                + "ms 内訳 前項目待ち" + block.playbackWaitMs
                + "ms 合成" + synthMs
                + "ms 順序待ち" + block.orderWaitMs + "ms "
                + block.text.length() + "字"
                + (block.boundsLabel.contains(MUSE_HIDDEN_LABEL) ? MUSE_HIDDEN_LABEL : "")
                + (block.boundsLabel.contains(MUSE_SCROLL_LABEL) ? block.boundsLabel
                        .substring(block.boundsLabel.indexOf(MUSE_SCROLL_LABEL)) : "");
        android.content.SharedPreferences prefs =
                getSharedPreferences(DIAG_PREFS, MODE_PRIVATE);
        String old = prefs.getString(DIAG_PLAY_LOG_KEY, "");
        String[] lines = old.isEmpty() ? new String[0] : old.split("\n");
        StringBuilder log = new StringBuilder(line);
        for (int i = 0; i < lines.length && i < DIAG_PLAY_MAX_LINES - 1; i++) {
            log.append('\n').append(lines[i]);
        }
        prefs.edit().putString(DIAG_PLAY_LOG_KEY, log.toString()).apply();
        Log.i(TAG, "auto-diag-play " + line);
    }

    /**
     * LINEの「再生開始」を別枠（直近10行）に残す。並びは会話の中の位置で、
     * 読んだ順に大きくなっていれば上から読めている。名前と本文は残さない。
     */
    private void appendLinePlayDiag(String play, QueuedBlock block) {
        appendLineLog(DIAG_LINE_PLAY_LOG_KEY, DIAG_LINE_PLAY_MAX_LINES,
                play + block.text.length() + "字 " + block.boundsLabel
                        + " 並び" + block.orderTop + " 残り" + pendingAutoQueue.size() + "件");
        lineSkipLogged = "";
    }

    /** LINEで読まなかった理由を別枠（直近8行）に残す。続く同じ理由は1行にする。 */
    private void appendLineSkipDiag(String reason, int chars) {
        String line = reason + (chars > 0 ? " " + chars + "字" : "");
        if (line.equals(lineSkipLogged)) return;
        lineSkipLogged = line;
        appendLineLog(DIAG_LINE_SKIP_LOG_KEY, DIAG_LINE_SKIP_MAX_LINES, line);
    }

    private void appendLineLog(String key, int max, String line) {
        android.content.SharedPreferences prefs =
                getSharedPreferences(DIAG_PREFS, MODE_PRIVATE);
        StringBuilder log = new StringBuilder(
                new java.text.SimpleDateFormat("HH:mm:ss", Locale.US)
                        .format(new java.util.Date())).append(' ').append(line);
        int count = 1;
        for (String old : prefs.getString(key, "").split("\n")) {
            if (!old.isEmpty() && count++ < max) log.append('\n').append(old);
        }
        prefs.edit().putString(key, log.toString()).apply();
    }

    /** Museで読まなかった理由を別枠（直近6行）に、理由と文字数だけ残す。 */
    private void appendSkipDiag(String reason, String block) {
        String line = new java.text.SimpleDateFormat("HH:mm:ss", Locale.US)
                .format(new java.util.Date()) + " " + reason + " " + block.length() + "字";
        android.content.SharedPreferences prefs =
                getSharedPreferences(DIAG_PREFS, MODE_PRIVATE);
        String[] lines = prefs.getString(DIAG_SKIP_LOG_KEY, "").split("\n");
        StringBuilder log = new StringBuilder(line);
        for (int i = 0; i < lines.length && i < DIAG_SKIP_MAX_LINES - 1; i++) {
            if (!lines[i].isEmpty()) log.append('\n').append(lines[i]);
        }
        prefs.edit().putString(DIAG_SKIP_LOG_KEY, log.toString()).apply();
    }

    /** 頻発する「対象外／スイッチオフ」はアプリごとに60秒に1回だけ記録。 */
    private void diagSkip(String pkg, String eventKind, String result) {
        long now = nowMs();
        Long last = lastDiagSkipAt.get(pkg);
        if (last != null && now - last < 60_000) return;
        if (lastDiagSkipAt.size() > 50) lastDiagSkipAt.clear();
        lastDiagSkipAt.put(pkg, now);
        diag(pkg, eventKind, result, null);
    }

    private void scheduleAutoScan() {
        unchangedPeriodicCount = 0; // 変化イベントで定期スキャン頻度を戻す
        scheduleAutoScan(AUTO_DEBOUNCE_MS);
    }

    private void scheduleAutoScan(long delayMs) {
        if (!isAutoEnabled()) return;
        // 既読登録はここでは行わない。baselinePending が立っている場合
        // （既読履歴が空の初回・スイッチオン・対象設定変更の直後）だけ、
        // スキャン側で初回として既読登録のみになる。
        long nowMs = nowMs();
        if (scanPending && delayMs == AUTO_DEBOUNCE_MS
                && nowMs - scanFirstScheduledAtMs >= AUTO_DEBOUNCE_CAP_MS) {
            return; // 変化が続いても既存予約をこれ以上先延ばししない
        }
        if (!scanPending) scanFirstScheduledAtMs = nowMs;
        handler.removeCallbacks(autoScanRunnable);
        scanPending = true;
        handler.postDelayed(autoScanRunnable, delayMs);
    }

    /** 定期再スキャン（0.25秒間隔）を開始する（多重起動防止）。 */
    private void ensurePeriodic() {
        if (!isAutoEnabled()) return;
        long now = nowMs();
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
        long now = nowMs();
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
                // 強制リセットした項目の onDone はもう来ない（来ても
                // 世代不一致で無視される）ため、再生中項目の記録も消す。
                // 残すと tryStartQueuedAutoRead が二度と次を開始できない。
                currentAutoBlock = null;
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
                // 画面に見え続けている候補（長いストリーミングで文末待ち
                // 等）は強制確定しない。消えたまま進まないものだけ拾う。
                if (now - pb.lastSeenMs <= AUTO_STALL_MS) continue;
                it.remove();
                if (KIND_LINE.equals(pb.kind)) {
                    // LINEは、ボタンの名前や別の画面の見出しが画面の切り替わりで
                    // 1回だけ見えることがある。見え続けなかったものは読まない
                    // （既読にもしないので、発言ならまた見えたときに読む）。
                    appendLineSkipDiag("1回見えただけで消えた", pb.text.length());
                    continue;
                }
                if (seenHashes.contains(e.getKey())
                        || (!pb.media && isCoveredByRecentRead(pb.text, 0))) {
                    diagForKind(pb.kind, lastWindowPackage, "watchdog",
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
                qb.kind = pb.kind;
                qb.batch = assignBatch(pb.kind, now);
                qb.media = pb.media;
                qb.orderTop = pb.top;
                qb.chainId = pb.media ? 0 : ++chainCounter;
                enqueueQueued(qb, lastWindowPackage, "watchdog");
                if (!pb.media) {
                    ReadChain chain = new ReadChain();
                    chain.chainId = qb.chainId;
                    chain.orderTop = qb.orderTop;
                    chain.firstSeenMs = pb.firstSeenMs;
                    chain.batch = qb.batch;
                    rememberReadText(pb.text, chain);
                }
                enqueued = true;
                diagForKind(pb.kind, lastWindowPackage, "watchdog",
                        "安定確認待ちを強制確定("
                                + ((now - pb.firstSeenMs) / 1000) + "秒 直近スキャン "
                                + timeLabel(lastScanAtMs) + ")", pb.text);
            }
            if (enqueued) {
                // 並び替え・上限処理（末尾連結／破棄診断）は enqueueQueued 済み
                persistSeen();
            }
        }

        // 再生キューの詰まり（順序待ちが解けない等）。ただし音声
        // フォーカス待ち（通話中）の間は強制開始しない。強制開始すると
        // フォーカス失敗で戻すための currentAutoBlock が無く、待って
        // いた返信が全部消えてしまうため。
        // currentAutoBlock が残っている間は、再生終了通知（onDone）が
        // まだ届いていない可能性がある。その間に次を取り出すと
        // currentAutoBlock が上書きされ、遅れて届いた前の項目の
        // フォーカス失敗が上書き後の項目を戻して前の項目が消える。
        if (!pendingAutoQueue.isEmpty() && !playing
                && currentAutoBlock == null
                && now >= focusRetryUntilMs) {
            QueuedBlock head = pendingAutoQueue.get(0);
            if (now - head.enqueuedMs > AUTO_STALL_MS) {
                diagForKind(head.kind, lastWindowPackage, "watchdog",
                        "再生キュー詰まりを強制開始(待ち"
                                + ((now - head.enqueuedMs) / 1000) + "秒 直近スキャン "
                                + timeLabel(lastScanAtMs) + ")", head.text);
                pendingAutoQueue.remove(0);
                currentAutoBlock = head;
                finalizeQueuedWaits(head, now);
                startAutoRead(head);
                prefetchNextAuto();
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
        long now = nowMs();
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
        if (!seenLoaded) {
            lineReplyText.restore(getSharedPreferences(AUTO_PREFS, MODE_PRIVATE)
                    .getString(LINE_REPLY_JOINT_KEY, ""));
        }
        seenLoaded = true;
        seenGeneration = gen;
        seenDirty = false;
        if (!cleared && seenHashes.isEmpty()) {
            // 永続化された既読履歴が空の場合だけ本当の初回として、
            // 表示中の過去ログを既読登録のみにする。履歴があれば
            // サービス再起動後でも初回扱いせず、最初に見えた新着を読む。
            // （スイッチオンで明示的に立てた初回扱いはここでは消さない）
            baselinePendingKinds.add(KIND_MUSE);
            baselinePendingKinds.add(KIND_LINE);
        }
        if (cleared) {
            // クリア直後は表示中ブロックを既読登録し直して読み直しを防ぐ
            baselinePendingKinds.add(KIND_MUSE);
            baselinePendingKinds.add(KIND_LINE);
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
        lastScanAtMs = nowMs();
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
            String kind = targetKind(pkg);
            if (kind == null) return;
            boolean isLine = KIND_LINE.equals(kind);
            useScrollOf(kind);
            if (!periodic) {
                diag(pkg, "scan", baselineOnly ? "スキャン実行(既読登録)" : "スキャン実行", null);
            }
            Rect rootBounds = new Rect();
            root.getBoundsInScreen(rootBounds);
            int screenWidth = rootBounds.width() > 0 ? rootBounds.width()
                    : getResources().getDisplayMetrics().widthPixels;
            int screenHeight = rootBounds.height() > 0 ? rootBounds.height()
                    : getResources().getDisplayMetrics().heightPixels;
            LinkedHashMap<String, BlockInfo> blocks = new LinkedHashMap<>();
            lineButtonExcludedThisScan.clear();
            linePieces.clear();
            lineListBottom = -1;
            lineInputTop = -1;
            museInputText = "";
            museHintShown = false;
            museFrameNow = null;
            museScreenWidth = screenWidth;
            collectBlocks(root, 0, blocks, new int[]{0}, "", isLine ? 2 : AUTO_MIN_CHARS, isLine);
            if (isLine) {
                lineFacesBefore = lineFacesNow;
                lineFacesNow = new LinkedHashSet<>();
                for (LineReply.Piece p : linePieces) {
                    if (isFaceOnly(p.text)) lineFacesNow.add(p.text);
                }
                takeLineReplies(blocks, screenWidth, screenHeight);
                takeLineCards(blocks, screenWidth, screenHeight);
                // 送信者名表示と入力欄より下のボタン名等は、包含除去や
                // 既読判定より前の段階で発言候補から外す。名前を文脈
                // （直上の発言）や既出記録に入れないためでもある。
                filterLineSenderNamesAndInputArea(blocks, pkg, periodic,
                        screenWidth, screenHeight);
            }
            for (String label : lineButtonExcludedThisScan) {
                if (lineButtonDiagSeen.add(label)) {
                    diag(pkg, periodic ? "periodic" : "scan",
                            "ボタン説明文として除外 " + label, null);
                }
            }
            if (isLine) {
                // 包含除去で子ノード（引用プレビュー・返信本文）が結合
                // ブロックに吸収される前に、構造で引用を特定する。
                // あわせて子ブロック本文を既出として記録しておく
                // （結合ブロックだけ残っても剥がせるように）。
                markLineQuoteStructure(blocks);
                currentLineScanSeq++;
                long recordNow = nowMs();
                for (BlockInfo b : blocks.values()) {
                    if (b.mediaLabel != null || b.quotePreview
                            || b.combinedParent || b.card
                            || isLineHeaderBlock(b, screenHeight)) continue;
                    String clean = cleanLineForReading(b.text);
                    if (clean.length() >= 2 && lineUiReason(clean) == null) {
                        recordLineText(clean, recordNow,
                                b.bounds != null ? b.bounds.top
                                        : Integer.MAX_VALUE);
                    }
                }
            }
            if (!isLine) filterMuseInputHint(blocks, pkg, periodic, screenHeight);
            List<BlockInfo> kept = dropContained(blocks, isLine);
            if (isLine) setLineSpeakers(kept, screenWidth);
            java.util.HashMap<String, Integer> museShortCount = new java.util.HashMap<>();
            if (!isLine) {
                String above = "";
                boolean aboveOwn = false;
                for (BlockInfo b : kept) {
                    b.museCtx = above;
                    b.museAfterOwn = aboveOwn;
                    aboveOwn = isOwnMessage(b, screenWidth, kind);
                    if (b.museShort) {
                        b.hashText = "短文\n" + b.text + "\n↑" + above;
                        museShortCount.merge(b.text, 1, Integer::sum);
                    }
                    above = b.text.length() > 60 ? b.text.substring(0, 60) : b.text;
                }
                markMuseAnswers(kept, screenWidth, nowMs());
                // 離れた場所にある同じ文は、送信を確認できた返事だけ残す
                boolean baseline = baselinePendingKinds.contains(kind);
                kept.removeIf(b -> {
                    if (b.museContainer == null || (b.museTurn != 0
                            && b.museContainer.museTurn != b.museTurn)
                            || isOwnMessage(b, screenWidth, kind)) return false;
                    // 初回の既読登録では、隠れる文も登録する（後で読まない）
                    if (baseline) markSeen(hashFor(kind, hashTextOf(b)));
                    return true;
                });
                markMuseInReply(kept, screenWidth, kind);
            }
            // 定期スキャンの間引き判定用に候補集合の署名を更新する。
            // イベントスキャンでも更新し、間引きが新規出現を見逃さない
            // ようにする（署名=候補ハッシュ集合なので新規ブロックで
            // 必ず変わり、unchanged がリセットされて通常頻度に戻る）。
            {
                StringBuilder sig = new StringBuilder();
                for (BlockInfo b : kept) sig.append(hashFor(kind, hashTextOf(b))).append(',');
                if (sig.toString().equals(lastScanSignature)) {
                    if (periodic) unchangedPeriodicCount++;
                } else {
                    lastScanSignature = sig.toString();
                    unchangedPeriodicCount = 0;
                }
            }
            long now = nowMs();

            if (isLine && !isLineListScreen(kept, screenHeight)) {
                String why = lineNotReady(kept, screenHeight, now);
                if (why != null) {
                    // トークの外の画面や、画面が移る途中では、ボタンの名前や
                    // 見出しを発言と見分けられないので、何も決めずに待つ。
                    appendLineSkipDiag(why, 0);
                    diagPeriodic(pkg, why, null);
                    if (now - lineInputSeenAtMs < LINE_INPUT_GONE_MS
                            || now - lineUntitledSinceMs < LINE_TITLE_GONE_MS) {
                        scheduleAutoScan(AUTO_CONFIRM_MS);
                    }
                    startWaitingRead();
                    return;
                }
            }

            // LINEスキャンの連続性（前回から3秒以内か）。別アプリへ
            // 移っている間はLINEをスキャンしないので、戻った直後の
            // スキャンでは途切れている。既読の短文の再送判定で使う。
            boolean lineScanContinuous = isLine && lastLineScanAtMs > 0
                    && now - lastLineScanAtMs <= 3000;
            if (isLine) {
                if (!lineScanContinuous || lineContinuousSinceMs == 0) {
                    lineContinuousSinceMs = now;
                }
                lastLineScanAtMs = now;
                // トーク一覧画面では新着プレビュー文を読まない
                // （読むのはトーク画面を開いている間だけ）。一覧で
                // 既読登録も消費しないので、次に開いたトークの過去分は
                // トーク名検出時の既読登録で読まれない。
                if (isLineListScreen(kept, screenHeight)) {
                    // 一覧にいる間はトークを見ていない。連続性判定を
                    // 切らないと、同じトークへ戻ったとき既読の短文が
                    // 再送扱いで読み直される。
                    lastLineScanAtMs = 0;
                    lineContinuousSinceMs = 0;
                    lineAfterListScreen = true;
                    // 一覧画面へ移ったら表示落ち着き待ちの既読登録は
                    // 打ち切る。同じトークへ戻ったとき、一覧にいた間の
                    // 新着まで既読登録しないため（段階表示の過去分は
                    // 下に既読発言がある場合の判定で拾う）。
                    lineBaselineSettling = false;
                    // 一覧ではトーク名判定は「なし」。同じトークへ戻った
                    // ときに判定変化として診断へ1行残せるよう記録だけ更新する。
                    lastDetectedLineTalkTitle = null;
                    lineTalkTitleDetectionSeen = true;
                    if (periodic) {
                        diagPeriodic(pkg, "LINE一覧画面のため読まない", null);
                    } else {
                        diag(pkg, "scan", "LINE一覧画面のため読まない", null);
                    }
                    return;
                }
            }

            // LINEトーク名判定とヘッダー除外。ヘッダー領域（トーク名判定に
            // 使う範囲）のブロックは発言として読まない（「戻る」ボタンや
            // トーク名自体、未読数バッジ等）。文脈・既読登録の対象からも外す。
            String talkTitle = null;
            int lineDividerTop = -1;
            int lineDividerBottom = -1;
            if (isLine) {
                BlockInfo titleBlock = detectLineTalkTitleBlock(kept, screenHeight);
                talkTitle = titleBlock != null
                        ? titleBlock.plainText.trim() : null;
                noteLineTalkTitleDetection(talkTitle, titleBlock, screenHeight);
                // 未読区切りはヘッダー領域内（画面上部）にあることもある。
                // ヘッダー除外で消える前に位置を控え、既読登録判定で使う。
                for (BlockInfo b : kept) {
                    if (b.bounds != null
                            && b.text.contains("ここから未読メッセージ")) {
                        lineDividerBottom = Math.max(lineDividerBottom,
                                b.bounds.bottom);
                        lineDividerTop = Math.max(lineDividerTop, b.bounds.top);
                    }
                }
                kept.removeIf(b -> isLineHeaderBlock(b, screenHeight)
                        || b.text.contains("ここから未読メッセージ"));
                if (isOtherLineTalk(talkTitle)) startOtherLineTalk();
                if (!lineScanContinuous) {
                    lineOrder.forgetDivider();
                    lineTalkSinceMs = now;
                }
                if (!placeLineBlocks(kept, lineDividerTop, lineDividerBottom, now)) {
                    scheduleAutoScan(AUTO_CONFIRM_MS);
                    startWaitingRead();
                    return;
                }
                findLineHole(lineDividerBottom, screenHeight, now);
            }

            // LINE短文の文脈（直上の発言・送信者ヒント）。同じ短文でも
            // 文脈が違えば別発言として既読判定できるようにする。
            java.util.IdentityHashMap<BlockInfo, String> lineContext =
                    new java.util.IdentityHashMap<>();
            java.util.IdentityHashMap<BlockInfo, Boolean> lineHasPrev =
                    new java.util.IdentityHashMap<>();
            java.util.HashMap<String, Long> linePrevVisible =
                    new java.util.HashMap<>(linePlainVisibleAtMs);
            if (isLine) {
                List<BlockInfo> byTop = new ArrayList<>(kept);
                byTop.sort(Comparator.comparingInt(
                        b -> b.bounds != null ? b.bounds.top : Integer.MAX_VALUE));
                String prevText = "";
                for (BlockInfo b : byTop) {
                    String ctx = prevText;
                    if (b.hint != null && !b.hint.isEmpty()) {
                        ctx = ctx.isEmpty() ? b.hint : ctx + "|" + b.hint;
                    }
                    lineContext.put(b, ctx.length() > 60
                            ? ctx.substring(0, 60) : ctx);
                    lineHasPrev.put(b, !prevText.isEmpty());
                    if (b.mediaLabel == null) {
                        String clean = cleanLineForReading(b.text);
                        boolean hasPrev = !prevText.isEmpty();
                        if (clean.length() >= 2 && lineUiReason(clean) == null) {
                            prevText = clean;
                        }
                        // 保留中の短文は「最後に見た時刻」を更新しない。
                        // 更新すると、2秒後の判断で復帰前から見ていた
                        // ことになって新しい発言として読めなくなる。
                        boolean hold = clean.length() <= 30 && !b.unread
                                && isLineShortHold(
                                        seenHashes.contains(
                                                hashFor(kind, hashTextOf(b))),
                                        seenHashes.contains(hashFor(kind,
                                                lineSeenKey(clean,
                                                        lineContext.get(b)))),
                                        hasPrev, now, lineContinuousSinceMs,
                                        linePrevVisible.getOrDefault(
                                                hashFor(kind, hashTextOf(b)),
                                                0L));
                        if (!hold) {
                            linePlainVisibleAtMs.put(
                                    hashFor(kind, hashTextOf(b)), now);
                        }
                    }
                }
                while (linePlainVisibleAtMs.size() > 1000) {
                    Iterator<String> it = linePlainVisibleAtMs.keySet().iterator();
                    it.next();
                    it.remove();
                }
                // LINEの過去分既読登録は、トーク名で識別して行う。
                // - 初回表示・スイッチオン直後: 見えている分を既読登録
                // - 別トークを開いた（トーク名が変わった）: 同上
                // - 同じトークのまま／同じトークへ戻った: 既読登録せず、
                //   見たことのない発言だけ読む（離れている間の新着・
                //   8件同時の新着を消さない）
                // トーク名だけ先に表示されて発言がまだ無い間は、既読
                // 登録を消費せず待つ（発言が1件以上出てから登録する。
                // 1件だけのトークの過去分も読まないため）。
                // トーク名が取れない場合でも、一覧画面の後に開いた
                // トークでは既読登録する（2つ目以降のトークの過去分を
                // 読まないことを優先し、一覧にいた間の新着は読まない）。
                // 一覧を挟まない直接の切替で名前が取れない場合は切替
                // 判定ができず、既読ハッシュ頼みになる（説明書に明記）。
                boolean hasMessages = hasLineMessages(kept, screenHeight);
                if (talkTitle != null) {
                    if (currentLineTalkTitle == null) {
                        // トーク一覧から最初に開いたトーク等、トーク名を
                        // 初めて取れた場合も既読登録する。一覧表示で
                        // 初回の既読登録を使い切っていると、名前を入れる
                        // だけでは過去の発言とトーク名を読んでしまう。
                        currentLineTalkTitle = talkTitle;
                        lineTalkBaselinePending = true;
                    } else if (!talkTitle.equals(currentLineTalkTitle)) {
                        currentLineTalkTitle = talkTitle;
                        lineTalkBaselinePending = true;
                    }
                    lineAfterListScreen = false;
                }
                boolean lineBaselineWanted = lineFirstScanPending
                        || lineTalkBaselinePending
                        || baselinePendingKinds.contains(KIND_LINE)
                        || (talkTitle == null && lineAfterListScreen);
                if (lineBaselineWanted && !hasMessages) {
                    if (periodic) {
                        diagPeriodic(pkg, "LINE既読登録待ち(発言表示待ち)",
                                null);
                    } else diag(pkg, "scan",
                            "LINE既読登録待ち(発言表示待ち トーク名"
                                    + (talkTitle != null ? "あり" : "なし")
                                    + ")", null);
                    return;
                }
                if (lineBaselineWanted) {
                    // トークを開き直したら過去閲覧中を解除する。
                    lineBrowsingPast = false;
                    lineBaselineUntitled = talkTitle == null;
                    // 段階表示に備え、既読登録は表示が落ち着くまで
                    // 続ける（未知ブロックが出なくなって2秒、最長6秒）。
                    startLineBaselineSettling(now);
                    baselinePendingKinds.remove(KIND_LINE);
                    lineFirstScanPending = false;
                    lineTalkBaselinePending = false;
                    lineAfterListScreen = false;
                } else if (!lineBaselineSettling) {
                    // 既読登録が走らない判定変化（同じトークへ戻った等）も
                    // 1行だけ残す。既読登録が走る場合は件数が確定する
                    // 表示落ち着き完了時に残す。
                    emitPendingTalkTitleDiag(pkg, 0, lineDividerBottom >= 0);
                }
                if (lineBaselineSettling) {
                    // 表示落ち着き中も通常時の末尾（画面一番下の発言）を
                    // 覚えておく。開いてすぐ上へスクロールした場合に、
                    // 戻ったときの閲覧中解除判定に使うため。閲覧中は
                    // 末尾を更新しない。
                    if (!lineBrowsingPast) {
                        noteLineTail(kept);
                    }
                    if (lineOrder.hasDivider()) {
                        lineBaselineDividerSeen = true;
                        releaseLineTentative();
                    }
                    boolean settled = now - lineBaselineLastUnknownAtMs
                                    >= LINE_BASELINE_QUIET_MS
                            || now - lineBaselineStartedAtMs
                                    >= LINE_BASELINE_MAX_MS;
                    if (settled) {
                        finishLineBaselineSettling(pkg);
                    } else {
                        // 区切りより下は未読。区切りが一瞬取れなかったり、
                        // 下へ送って画面の外へ出たりしても、前に見た位置で
                        // 判断する（画面に区切りがあるかだけで決めると、
                        // 待っている未読まで既読にして捨ててしまう）。
                        List<BlockInfo> belowDivider = new ArrayList<>();
                        boolean hasUnknown = false;
                        for (BlockInfo block : kept) {
                            if (isUnknownLineBlock(block, lineContext)) {
                                hasUnknown = true;
                            }
                            if (block.unread) belowDivider.add(block);
                        }
                        if (hasUnknown) {
                            lineBaselineLastUnknownAtMs = now;
                        }
                        for (BlockInfo block : kept) {
                            if (block.unread) continue;
                            LineTentative tentative = lineOrder.hasDivider()
                                    ? null : newLineTentative(block, lineContext);
                            if (markLineBaselineBlock(block, lineContext, now)) {
                                lineBaselineOnlyCount++;
                                if (tentative != null) tentative.counted = true;
                            }
                            if (tentative != null) lineTentative.add(tentative);
                            else markLineDone(block.line, lineHash(block, lineContext));
                            pendingBlocks.remove(hashFor(kind, hashTextOf(block)));
                            if (block.mediaLabel == null) {
                                pendingBlocks.remove(hashFor(kind, lineSeenKey(
                                        cleanLineForReading(block.text),
                                        lineContext.get(block))));
                            }
                        }
                        trimSeen();
                        if (belowDivider.isEmpty()) {
                            // 落ち着くまでの診断は最後に1行だけ残すため、
                            // ここでは記録しない。
                            startWaitingRead();
                            return;
                        }
                        kept = belowDivider;
                    }
                }
            }

            if (isLine && !lineBaselineSettling) {
                // LINE過去閲覧中（上スクロールで過去を見ている間）の処理。
                // 覚えた末尾が再び見える／スクロール位置が最下部なら
                // 閲覧中を解除し、その回から通常判定に戻す。解除できない
                // 間は、見えた発言を読まず既読登録だけし、pendingBlocks
                // からも外し、末尾は更新しない。
                if (lineBrowsingPast
                        && (lastScrollAtBottom
                                || lineTailVisible(kept))) {
                    lineBrowsingPast = false;
                }
                if (lineBrowsingPast) {
                    int marked = 0;
                    List<BlockInfo> waiting = new ArrayList<>();
                    for (BlockInfo block : kept) {
                        if (!isGenuineLineMessage(block)) continue;
                        if (block.unread && (isLinePending(block, lineContext)
                                || (!block.line.done && lastScrollDirection > 0))) {
                            // 下へ送っていたときに見えて、読む順番を待っている
                            // 未読や、また下へ送って出てきた未読。少し上へ
                            // 戻っただけで捨てない。
                            waiting.add(block);
                            continue;
                        }
                        if (markLineBaselineBlock(block, lineContext, now)) {
                            marked++;
                        }
                        pendingBlocks.remove(
                                hashFor(kind, hashTextOf(block)));
                        if (block.mediaLabel == null) {
                            pendingBlocks.remove(hashFor(kind, lineSeenKey(
                                    cleanLineForReading(block.text),
                                    lineContext.get(block))));
                        }
                    }
                    trimSeen();
                    markLineDone(kept, lineContext);
                    if (marked > 0) {
                        appendLineSkipDiag("さかのぼって見ている間の発言 " + marked + "件", 0);
                        diag(pkg, periodic ? "periodic" : "scan",
                                "過去閲覧中のため既読登録のみ " + marked + "件",
                                null);
                    } else if (periodic) {
                        diagPeriodic(pkg, "過去閲覧中", null);
                    }
                    if (waiting.isEmpty()) {
                        startWaitingRead();
                        return;
                    }
                    kept = waiting;
                }
                // 通常時は一番下にある発言の位置を末尾として毎スキャン
                // 覚える（UI文言は末尾にしない）。
                noteLineTail(kept);
            }

            if (baselinePendingKinds.contains(kind)) {
                // 初回（既読履歴が空・スイッチオン・対象設定変更直後、
                // LINE表示開始・トーク切替直後）: その時点の表示を
                // 既読登録のみ。ただしLINEの「ここから未読メッセージ」
                // 区切りより下は未読として通常どおり読む。
                int dividerBottom = isLine ? lineDividerBottom : -1;
                List<BlockInfo> belowDivider = new ArrayList<>();
                int baselineOnlyCount = 0;
                for (BlockInfo block : kept) {
                    if (dividerBottom >= 0 && block.bounds != null
                            && block.bounds.top > dividerBottom) {
                        belowDivider.add(block);
                        continue;
                    }
                    if (!block.text.contains("ここから未読メッセージ")) {
                        baselineOnlyCount++;
                    }
                    String h = hashFor(kind, hashTextOf(block));
                    markSeen(h);
                    if (block.museBase != null) markSeen(hashFor(kind, block.museBase));
                    if (isLine && block.mediaLabel == null) {
                        markSeen(hashFor(kind, lineSeenKey(
                                cleanLineForReading(block.text),
                                lineContext.get(block))));
                    }
                    if (block.mediaLabel != null) mediaSeenAtMs.put(h, now);
                    if (isLine && block.mediaLabel == null
                            && !block.quotePreview && !block.combinedParent) {
                        recordLineText(cleanLineForReading(block.text), now,
                                block.bounds != null ? block.bounds.top
                                        : Integer.MAX_VALUE);
                    }
                }
                trimSeen();
                baselinePendingKinds.remove(kind);
                baselineRetries = 0;
                if (isLine) {
                    emitPendingTalkTitleDiag(pkg, baselineOnlyCount,
                            dividerBottom >= 0);
                }
                if (!belowDivider.isEmpty()) {
                    diag(pkg, "scan", "既読登録(初回)＋未読区切り以下"
                            + belowDivider.size() + "件を読む", null);
                    kept = belowDivider;
                } else {
                    pendingBlocks.clear();
                    diag(pkg, "scan", "既読登録(初回) ブロック" + kept.size() + "件",
                            kept.isEmpty() ? null : kept.get(0).text);
                    return;
                }
            }

            if (isLine) {
                for (String face : lineFacesNow) {
                    if (!lineFacesBefore.contains(face)) noteFaceOnly(pkg, periodic, face);
                }
            }

            // 新規候補を安定確認待ちに入れ、安定したものだけ確定する
            List<ReadyBlock> ready = new ArrayList<>();
            boolean museShortBurst = false;
            boolean museScanGap = now - lastMuseScanAtMs > 3000;
            java.util.HashMap<String, Integer> musePrevCount = new java.util.HashMap<>();
            if (!isLine) {
                if (now - lastMuseScanAtMs <= 3000) musePrevCount = musePrevShortCount;
                musePrevShortCount = museShortCount;
                lastMuseScanAtMs = now;
                int fresh = 0;
                java.util.HashSet<String> visible = new java.util.HashSet<>();
                for (BlockInfo b : kept) {
                    if (!b.museShort) continue;
                    String h = hashFor(kind, hashTextOf(b));
                    visible.add(h);
                    if (!seenHashes.contains(h) && !museShortTracks.containsKey(h)
                            && !b.museInReply
                            && !isOwnMessage(b, screenWidth, kind)) fresh++;
                }
                // 一度に3件以上出たら、別の会話を開いた過去分とみなす
                museShortBurst = fresh >= 3;
                museShortTracks.entrySet().removeIf(e -> !visible.contains(e.getKey())
                        && now - e.getValue().since > 3000);
            }
            int unstable = 0;
            int ownExcluded = 0;
            int pastExcluded = 0;
            boolean readOwn = getSharedPreferences(AUTO_PREFS, MODE_PRIVATE)
                    .getBoolean(AUTO_OWN_KEY, false);
            for (BlockInfo info : kept) {
                String rawBlock = info.text;
                // URLとリンクプレビュー部分を除いた本文を読む。
                // ハッシュは原文で取り、既読判定を安定させる。
                boolean isMedia = info.mediaLabel != null;
                String block = isMedia ? info.mediaLabel
                        : isLine ? cleanLineForReading(rawBlock)
                        : cleanForReading(rawBlock);
                String plainHash = hashFor(kind, info.museBase != null
                        ? info.museBase : hashTextOf(info));
                // LINE短文は文脈付きキーで既読判定する（同じ短文の
                // 別発言を読めるように）。長文・メディアは従来どおり。
                String hash = isLine && !isMedia
                        ? hashFor(kind, lineSeenKey(block, lineContext.get(info)))
                        : hashFor(kind, hashTextOf(info));
                if (isLine && !isMedia && block.length() <= 30 && info.line != null) {
                    if (info.line.ownHash == null && isOtherLineHash(info, hash)) {
                        info.line.ownHash = hashFor(kind,
                                hashTextOf(info) + "\n#" + info.line.key);
                    }
                    if (info.line.ownHash != null) hash = info.line.ownHash;
                }
                if (info.linkName != null && seenHashes.contains(hashFor(kind, lineSeenKey(
                        cleanLineForReading(info.linkName), lineContext.get(info))))) {
                    markSeen(hash); // カードが出る前に、「外部リンク」も本文として読んだ
                }
                if (info.card) {
                    // カードは、読む代わりに、落ち着いて見えたら既読にする
                    Long since = lineCardSeenAtMs.putIfAbsent(hash, now);
                    if (since != null && now - since >= AUTO_STABLE_MIN_MS
                            && !seenHashes.contains(hash)) {
                        markSeen(hash);
                        markSeen(plainHash);
                        if (isMedia) mediaSeenAtMs.put(hash, now);
                    }
                    continue;
                }
                // LINE本文の既出記録は包含除去前の子ブロック単位で
                // 済ませてある（結合ブロックを記録すると引用判定が
                // 自分自身に当たって効かなくなるため）。
                if (block.length() < (isLine ? 2 : info.museShort ? 2 : 5)) {
                    if (!seenHashes.contains(hash)) {
                        markSeen(hash);
                        diag(pkg, periodic ? "periodic" : "scan",
                                "カード文言として除外(URL/リンクプレビューのみ)",
                                rawBlock);
                        if (isLine && LineCard.hasUrl(rawBlock)) {
                            appendLineSkipDiag("URLだけの発言 説明文にURLの文字"
                                    + (LineCard.isNameless(rawBlock) ? "なし" : "あり"), 0);
                        }
                    }
                    pendingBlocks.remove(hash);
                    continue;
                }
                if (isLine && info.unread && info.line.done) {
                    // 読み終えた未読。上の発言が画面から出て文脈の見え方が
                    // 変わっても、もう一度読まない
                    pendingBlocks.remove(hash);
                    continue;
                }
                if (isLine && !isMedia && block.length() <= 30) {
                    boolean plainSeen = seenHashes.contains(plainHash);
                    boolean contextSeen = seenHashes.contains(hash);
                    Long prevVis = linePrevVisible.get(plainHash);
                    long msSinceVisible = prevVis == null
                            ? Long.MAX_VALUE : now - prevVis;
                    // 同時刻の上スクロールも「見えなくなった原因」とみなす
                    boolean upScrollSinceVisible = prevVis != null
                            && lastUpScrollAtMs >= prevVis;
                    boolean hasPrev = Boolean.TRUE.equals(lineHasPrev.get(info));
                    if (!info.unread && countPlainOccurrences(kept, kind,
                                    plainHash) <= 1
                            && isLineShortHold(plainSeen, contextSeen, hasPrev,
                                    now, lineContinuousSinceMs,
                                    prevVis == null ? 0 : prevVis)) {
                        // 復帰直後の保留: 既読登録も読み上げもせず、
                        // 2秒たって直前の発言が出そろってから判断する。
                        // 確認スキャンで再評価できるよう安定待ち扱いにする。
                        unstable++;
                        continue;
                    }
                    boolean judgeRead = !info.unread
                            && countPlainOccurrences(kept, kind, plainHash) <= 1
                            && isLineShortJudgeRead(plainSeen, contextSeen,
                                    hasPrev, now, lineContinuousSinceMs,
                                    prevVis == null ? 0 : prevVis);
                    if (judgeRead) {
                        diag(pkg, periodic ? "periodic" : "scan",
                                "離れている間に届いた同じ短文として読む", block);
                    } else if (isLineRepeatOccurrence(plainSeen, contextSeen,
                            msSinceVisible, centerYRatio(info, screenHeight),
                            lastScrollDirection, lineScanContinuous,
                            upScrollSinceVisible,
                            prevVis == null ? 0 : prevVis,
                            lineContinuousSinceMs)) {
                        // 文脈まで同じで既読済みでも、再送として読み直す
                        if (contextSeen) {
                            seenHashes.remove(hash);
                            seenDirty = true;
                        }
                        diag(pkg, periodic ? "periodic" : "scan",
                                "同じ短文の再送として読む(文脈既読=" + contextSeen
                                        + " スキャン連続=" + lineScanContinuous
                                        + " 上スクロール後再表示="
                                        + upScrollSinceVisible + " 不在"
                                        + (msSinceVisible / 1000) + "秒)", block);
                    } else if (plainSeen && !contextSeen
                            // 未読の側の発言は、前に別の所で同じ短い文を
                            // 見ていても、まだ読んでいなければ読む
                            && !(info.unread && !info.line.done)
                            && !(info.line != null && lineOrder.isNewest(info.line))
                            && !pendingBlocks.containsKey(hash)
                            && countPlainOccurrences(kept, kind, plainHash) <= 1
                            && ((msSinceVisible <= 3000
                                            && !(info.line != null
                                                    && lineOrder.isFresh(info.line)))
                                    || lastScrollDirection < 0
                                    || prevVis == null
                                    || prevVis < lineContinuousSinceMs)) {
                        // 直前まで見えていた同じ発言（文脈の見え方が
                        // 変わっただけ）か、上スクロールで表示した過去分。
                        // ただし安定確認待ちに入っているものは除く:
                        // 再送として検出した直後の確認スキャンで
                        // 「直前まで見えていた」に当たって消えるため。
                        markSeen(hash);
                    }
                }
                if (seenHashes.contains(hash) && isMedia) {
                    // 同じ署名のメディアが一定時間後に画面下部で再検出
                    // されたら、再送された新しいものとして読み直す
                    // （同じ大きさのスタンプ連続送信対策）。
                    Long seenAt = mediaSeenAtMs.get(hash);
                    float mcy = centerYRatio(info, screenHeight);
                    if (seenAt != null && now - seenAt > AUTO_MEDIA_REPEAT_MS
                            && mcy >= 0.55f) {
                        seenHashes.remove(hash);
                        seenDirty = true;
                        diag(pkg, periodic ? "periodic" : "scan",
                                "メディア再送として読む(" + info.mediaReason
                                        + " " + boundsYLabel(info, screenHeight) + ")",
                                block);
                    }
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
                        if (info.museRepeat) appendSkipDiag("前に読んだ文と同じ", block);
                        pendingBlocks.remove(hash);
                        continue;
                    }
                }
                // 区切りが見えていれば、その上は利用者が読み終えた発言
                if (isLine && lineDividerTop >= 0 && info.bounds != null
                        && !info.unread && !pendingBlocks.containsKey(hash)) {
                    markSeen(hash);
                    markSeen(plainHash);
                    if (isMedia) mediaSeenAtMs.put(hash, now);
                    pastExcluded++;
                    appendLineSkipDiag("区切りより上", block.length());
                    continue;
                }
                // 段階表示で後から現れた過去分: 初めて見えたブロックの
                // 下に既読の発言があれば、過去分として既読登録だけする。
                // 判定は初見時だけ行い、安定確認待ちに入ったものには
                // 使わない（新着の直後に自分が返信した場合に、新着が
                // 自分の返信より上にあるからと消えないため）。
                // 未読区切りより下には使わない。
                if (isLine && info.bounds != null
                        && !info.unread
                        && !pendingBlocks.containsKey(hash)
                        && (isMedia || !hasPendingPrefix(block))
                        && hasSeenGenuineLineBelow(info, kept, lineContext)) {
                    markSeen(hash);
                    markSeen(plainHash);
                    if (isMedia) mediaSeenAtMs.put(hash, now);
                    pastExcluded++;
                    appendLineSkipDiag("下に読み終えた発言がある", block.length());
                    diag(pkg, periodic ? "periodic" : "scan",
                            "過去分として既読登録(下に既読発言 "
                                    + boundsYLabel(info, screenHeight) + ")",
                            block);
                    continue;
                }
                // LINEリプライの引用部分（元メッセージのプレビュー）は
                // 除外し、返信本文だけ読む。引用だけのブロックは読まない。
                if (isLine && !isMedia) {
                    String stripped = stripLineQuote(block, info, now);
                    if (stripped == null) {
                        markSeen(hash);
                        pendingBlocks.remove(hash);
                        diag(pkg, periodic ? "periodic" : "scan",
                                "引用プレビューとして除外 " + lastQuoteDiag,
                                block);
                        continue;
                    }
                    if (!stripped.equals(block)
                            || info.quoteStrippedFrom != null) {
                        diag(pkg, periodic ? "periodic" : "scan",
                                "引用部分を除外して読む " + lastQuoteDiag,
                                block);
                        if (info.replyTo == null && !stripped.equals(block)) {
                            info.replyTo = "";
                        }
                        block = stripped;
                    }
                }
                // 添付/ダウンロードカードのUI文言（ファイル名・保存通知・
                // サイズ表記）は読まずに既読登録する。本文中にファイル名が
                // 含まれる通常の返信は、ブロック全体がカード文言でない限り読む。
                // メディアのラベル（「スタンプ」等）はカード文言除外の
                // 対象にしない（ラベル自体が定型文言と一致するため）。
                String cardReason = isMedia ? null
                        : isLine ? lineUiReason(block) : null;
                if (cardReason == null && !isMedia) cardReason = cardUiReason(block);
                if (cardReason != null) {
                    if (!isLine) appendSkipDiag("カード文言(" + cardReason + ")", block);
                    markSeen(hash);
                    pendingBlocks.remove(hash);
                    diag(pkg, periodic ? "periodic" : "scan",
                            "カード文言として除外(" + cardReason + ")", block);
                    continue;
                }
                // 自分の発言（右寄せバブル）は読まずに既読登録する
                if (!readOwn && isOwnMessage(info, screenWidth, kind)) {
                    markSeen(hash);
                    pendingBlocks.remove(hash);
                    ownExcluded++;
                    if (!isLine) {
                        appendSkipDiag("自分の発言 " + boundsLabel(info, screenWidth), block);
                    }
                    diag(pkg, periodic ? "periodic" : "scan",
                            "自分の発言として除外 " + boundsLabel(info, screenWidth), block);
                    continue;
                }
                // 顔文字と絵文字は声にしない。それだけの発言は、名前も含めて
                // 読まない。既読や文脈の判定には、外す前の文を使い続ける。
                String speech = isLine && !isMedia ? LineSpeech.of(block) : null;
                if (speech != null && speech.isEmpty()) {
                    markSeen(hash);
                    markSeen(plainHash);
                    pendingBlocks.remove(hash);
                    noteFaceOnly(pkg, periodic, block);
                    continue;
                }
                // 直近に読んだ本文に包含される（部分再表示）なら既読扱い。
                // メディアのラベルは短く通常文に含まれやすいので対象外。
                if (!isMedia && !info.museShort && !(isLine && block.length() <= 30)
                        && isCoveredByRecentRead(block, info.museTurn)) {
                    if (!isLine) appendSkipDiag("読んだ文に含まれる", block);
                    markSeen(hash);
                    pendingBlocks.remove(hash);
                    continue;
                }
                // Museで、前に見えていた文より上に現れた文は過去分
                if (info.museOld && !info.museAnswer && !pendingBlocks.containsKey(hash)) {
                    appendSkipDiag("過去分(スクロール" + (lastScrollAtMs == 0 ? "なし"
                            : (now - lastScrollAtMs) + "ms前") + " 上に出た "
                            + boundsYLabel(info, screenHeight) + ")", block);
                    markSeen(hash);
                    pastExcluded++;
                    continue;
                }
                // 上方向スクロール直後（方向不明時は画面上部寄り）に
                // 初出したブロックは過去ログとして既読登録のみ行い
                // 読まない。下方向スクロール直後・画面下部寄りの初出は
                // 新着として読む。安定確認待ち／その成長形も除外しない
                // （isScrollRevealedPast 内で判定）。
                if (!pendingBlocks.containsKey(hash)
                        && (isMedia || !hasPendingPrefix(block))
                        && !info.museAnswer
                        && !info.museBelow
                        && !info.unread
                        && !(info.line != null && lineOrder.isNewest(info.line))
                        && isScrollRevealedPast(info, screenHeight, now)) {
                    if (isLine) {
                        appendLineSkipDiag("スクロールの直後(方向" + lastScrollDirection
                                + ") " + boundsYLabel(info, screenHeight), block.length());
                    }
                    if (!isLine) {
                        appendSkipDiag("過去分(スクロール" + (now - lastScrollAtMs)
                                + "ms前 方向" + lastScrollDirection + " "
                                + boundsYLabel(info, screenHeight) + ")", block);
                    }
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
                ShortTrack shortTrack = null;
                if (info.museShort) {
                    if (info.museCut) continue;
                    shortTrack = museShortTracks.get(hash);
                    if (shortTrack == null) {
                        // 前から見えていた文（直上の見え方が変わっただけ）か、
                        // 別の会話を開いたときの過去分は、既読登録だけする
                        Integer before = musePrevCount.get(info.text);
                        boolean direct = info.museTurn != 0
                                && (info.museAfterOwn || info.museInReply);
                        // 句点のない短い文で、続きが既読のものや、久しぶりに
                        // 見た画面で上の文が既読のものは、前からある返事の一部
                        boolean oldPart = info.museInReply && info.museTurn == 0
                                && info.museOldPart
                                && (info.museHasNext || museScanGap)
                                && museConfirmLength(block, 0, 0) == 0;
                        if (!direct && (oldPart || (museShortBurst && !info.museInReply)
                                || (before != null
                                        && museShortCount.get(info.text) <= before))) {
                            markSeen(hash);
                            continue;
                        }
                        shortTrack = new ShortTrack();
                        shortTrack.text = block;
                        shortTrack.ctx = info.museCtx;
                        shortTrack.turn = info.museTurn;
                        shortTrack.first = now;
                        shortTrack.since = now;
                        for (ShortTrack t : museShortTracks.values()) {
                            if (block.startsWith(t.text) && t.ctx.equals(info.museCtx)
                                    && t.turn == info.museTurn) {
                                shortTrack.first = Math.min(shortTrack.first, t.first);
                                shortTrack.grew = true;
                            }
                        }
                        museShortTracks.put(hash, shortTrack);
                    }
                    boolean idle = currentAutoBlock == null
                            && pendingAutoQueue.isEmpty()
                            && (player == null || !player.isPlaying());
                    boolean shortReady = info.museHasNext
                            ? museHeadingReady(block)
                            : museShortReady(block, now - shortTrack.since, idle,
                                    shortTrack.grew || info.museAfterOwn
                                            || info.museInReply);
                    if (!shortReady) {
                        // ボタン名や作業中の表示かもしれないので、安定待ちに
                        // 入れず（他の項目を待たせない）、既読にもしない
                        continue;
                    }
                }
                PendingBlock pb = pendingBlocks.get(hash);
                if (pb == null) {
                    pb = new PendingBlock();
                    pb.text = block;
                    pb.kind = kind;
                    pb.media = isMedia;
                    pb.line = info.line;
                    // メディアのラベルは接頭辞関係で誤って引き継がない
                    if (isMedia) {
                        pb.firstSeenMs = now;
                        pb.lastGrowthMs = now;
                        pb.remainderSinceMs = now;
                    } else {
                        inheritPending(pb, block, now);
                        if (!isLine) {
                            for (ShortTrack t : museShortTracks.values()) {
                                if (block.startsWith(t.text) && t.ctx.equals(info.museCtx)
                                    && t.turn == info.museTurn) {
                                    pb.firstSeenMs = Math.min(pb.firstSeenMs, t.first);
                                }
                            }
                            if (shortTrack != null) pb.lastGrowthMs = shortTrack.since;
                        }
                    }
                    pb.sightings = 0;
                    pendingBlocks.put(hash, pb);
                }
                if (pb.sightings == 0) pb.detectedMs = now;
                pb.lastSeenMs = now;
                pb.sightings++;
                if (!isLine) pb.top = info.museKey;
                else if (info.line != null) pb.top = info.line.key;
                boolean stable;
                boolean capped;
                String confirmText = block;
                boolean partial = false;
                if (!isLine && !isMedia) {
                    // Muse: 文末までを先に読み、残りは次の文末まで待つ。
                    // 文の途中で切って読む回数を減らすため、成長中の
                    // 残りは文末・静止・読点の条件を満たすまで確定しない。
                    int already = alreadyReadPrefixLen(block, info.museCtx,
                            info.museTurn);
                    String remaining = block.substring(already);
                    int confirmLen = museConfirmLength(remaining,
                            now - pb.lastGrowthMs,
                            now - pb.remainderSinceMs);
                    if (currentAutoBlock == null && pendingAutoQueue.isEmpty()
                            && (player == null || !player.isPlaying())) {
                        // 何も再生しておらず待ち行列も空なら、読み始めを
                        // 速くする。「、」でもすぐ読み始め、区切りが
                        // 無ければ0.3秒伸びなかった時点で読む。続きは
                        // 差分だけを順番に読むため二重読みにはならない。
                        int first = museIdleLength(remaining,
                                now - pb.lastGrowthMs);
                        if (first > 0) confirmLen = first;
                    }
                    // 続きの段落が出ていれば書き終わっているので全部読む
                    if (info.museHasNext) confirmLen = remaining.length();
                    stable = confirmLen > 0;
                    capped = false;
                    if (stable) {
                        confirmText = block.substring(0, already + confirmLen);
                        partial = confirmText.length() < block.length();
                    }
                } else {
                    stable = pb.sightings >= 2
                            && now - pb.firstSeenMs >= AUTO_STABLE_MIN_MS;
                    // 文末記号で終わる完成形らしいブロックは初出で即確定
                    // して開始を速める。
                    if (!stable && looksComplete(block)) {
                        stable = true;
                    }
                    capped = now - pb.firstSeenMs >= AUTO_STABLE_CAP_MS;
                }
                if (stable || capped) {
                    ReadyBlock rb = new ReadyBlock();
                    rb.text = confirmText;
                    rb.museCtx = info.museCtx;
                    rb.museTurn = info.museTurn;
                    rb.kind = kind;
                    rb.media = isMedia;
                    rb.batch = assignBatch(kind, now);
                    rb.top = pb.top;
                    rb.firstSeenMs = pb.firstSeenMs;
                    rb.boundsLabel = boundsLabel(info, screenWidth);
                    rb.speaker = info.speaker;
                    rb.speech = speech;
                    rb.replyTo = info.replyTo;
                    if (rb.replyTo != null) {
                        rb.boundsLabel += " リプライ(相手の名前"
                                + (rb.replyTo.isEmpty() ? "なし)" : "あり)");
                    }
                    if (info.replySplit != null) rb.boundsLabel += info.replySplit;
                    if (isLine) rb.boundsLabel += lineSpotLabel(info, now);
                    if (info.museHidden) rb.boundsLabel += MUSE_HIDDEN_LABEL;
                    if (!isLine && lastScrollAtMs > 0 && now - lastScrollAtMs <= 5000) {
                        // さかのぼりで誤って読んだときに、原因を見分けるため
                        rb.boundsLabel += MUSE_SCROLL_LABEL + (now - lastScrollAtMs)
                                + "ms前 Y" + lastScrollY + " 番号" + lastScrollFromIndex
                                + "-" + lastScrollToIndex + " 向き" + lastScrollDirection
                                + "/" + museFlow + " 一致" + museDirTrust;
                    }
                    ready.add(rb);
                    if (!partial) {
                        markSeen(hash);
                        markSeen(plainHash);
                    } else {
                        // 残りはまだ読んでいないので全体を既読にしない。
                        // 次のスキャンで残りの文末・静止を待って差分を読む。
                        diag(pkg, periodic ? "periodic" : "scan",
                                "文末まで先に読む(残り"
                                        + (block.length() - confirmText.length())
                                        + "字は次の文末待ち)", confirmText);
                    }
                    if (isMedia) {
                        mediaSeenAtMs.put(hash, now);
                        diag(pkg, periodic ? "periodic" : "scan",
                                "メディアとして読む(" + info.mediaReason + " "
                                        + rb.boundsLabel + ")", block);
                    }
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
            if (isLine) markLineDone(kept, lineContext);
            else readMuseGone(ready, now);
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
                startWaitingRead();
                return;
            }

            // 表示順（上→下）に並べ替える。添付カードを挟んで前後に
            // テキストがある場合も、Y座標順なら自然に上から読める。
            ready.sort((a, b) -> compareBatchOrder(
                    a.batch, a.firstSeenMs, a.top,
                    b.batch, b.firstSeenMs, b.top));
            // 部分を読んだ後の完成形は差分だけ読む。差分が4000字を
            // 超えても残りを捨てず、キュー投入時に分割して積む
            // （enqueueQueued）。全文を直近本文に記録しても残りが
            // キューに残るので、既読部分として消えることはない。
            List<ReadyBlock> toRead = new ArrayList<>();
            for (ReadyBlock rb : ready) {
                if (rb.media) {
                    // ラベルは差分計算・直近本文記録の対象にしない
                    rb.orderTop = rb.top;
                    toRead.add(rb);
                    continue;
                }
                // LINEはストリーミング成長しないので差分化しない
                // （前の短文で始まる新発言を削らないため）。
                ReadChain chain = KIND_LINE.equals(rb.kind)
                        ? null : findReadChain(rb.text, rb.museCtx, rb.museTurn);
                String diff = chain == null ? rb.text
                        : rb.text.substring(chain.text.length()).trim();
                if (!diff.trim().isEmpty()) {
                    ReadyBlock d = new ReadyBlock();
                    d.text = rb.speech != null ? rb.speech : diff;
                    d.replyTo = rb.replyTo;
                    d.kind = rb.kind;
                    d.top = rb.top;
                    d.boundsLabel = rb.boundsLabel;
                    d.speaker = rb.speaker;
                    // 4000字超の差分はキュー投入時に分割され、分割片が
                    // chainIndex を連番で使う。次の続きの番号が分割片と
                    // 重ならないよう、分割した数だけ nextIndex を進める。
                    int chunkCount = splitForQueue(diff).size();
                    if (chain != null) {
                        // 続きは元ブロックの並び順（バッチ・orderTop・
                        // 初出）を引き継ぎ、チェーン内は届いた順に読む。
                        // 自動スクロールで現在のYが小さくなっても
                        // 先の断片より前に割り込まない。
                        d.batch = chain.batch;
                        d.chainId = chain.chainId;
                        d.chainIndex = chain.nextIndex;
                        chain.nextIndex += chunkCount;
                        d.orderTop = chain.orderTop;
                        d.firstSeenMs = chain.firstSeenMs;
                    } else {
                        d.batch = rb.batch;
                        d.chainId = ++chainCounter;
                        d.chainIndex = 0;
                        d.orderTop = rb.top;
                        d.firstSeenMs = rb.firstSeenMs;
                        chain = new ReadChain();
                        chain.chainId = d.chainId;
                        chain.orderTop = d.orderTop;
                        chain.firstSeenMs = d.firstSeenMs;
                        chain.batch = d.batch;
                        chain.turn = rb.museTurn;
                        chain.nextIndex = chunkCount;
                    }
                    toRead.add(d);
                }
                if (chain != null) {
                    chain.ctx = rb.museCtx;
                    rememberReadText(rb.text, chain);
                }
            }
            toRead.sort((a, b) -> compareOrder(
                    a.batch, a.orderTop, a.chainId, a.chainIndex,
                    a.firstSeenMs, 0,
                    b.batch, b.orderTop, b.chainId, b.chainIndex,
                    b.firstSeenMs, 0));
            String diagKind = periodic ? "periodic" : "scan";
            if (toRead.isEmpty()) {
                diag(pkg, diagKind, "既読部分のみで省略", ready.get(0).text);
                if (unstable > 0) scheduleAutoScan(AUTO_CONFIRM_MS);
                return;
            }
            // ブロック単位で待ち行列へ表示順に挿入する。再生中のものは
            // 止めない。上のブロックが安定確認待ちなら、下のブロックの
            // 再生開始は tryStartQueuedAutoRead 側で少し待つ。
            // 4000字超の分割・上限時の末尾連結・破棄診断は enqueueQueued。
            int merged = 0;
            for (ReadyBlock rb : toRead) {
                QueuedBlock qb = new QueuedBlock();
                qb.text = rb.text;
                qb.top = rb.top;
                qb.firstSeenMs = rb.firstSeenMs;
                qb.enqueuedMs = now;
                qb.seq = autoQueueSeq++;
                qb.kind = rb.kind;
                qb.batch = rb.batch;
                qb.boundsLabel = rb.boundsLabel;
                qb.media = rb.media;
                qb.chainId = rb.chainId;
                qb.chainIndex = rb.chainIndex;
                qb.orderTop = rb.orderTop;
                qb.speaker = rb.speaker;
                qb.replyTo = rb.replyTo;
                merged += enqueueQueued(qb, pkg, diagKind);
            }
            if (merged > 0) {
                diag(pkg, diagKind,
                        "キュー上限のため続きを末尾に連結(" + merged + "件)",
                        toRead.get(0).text);
            }
            diag(pkg, diagKind, "キュー順序 " + queueOrderLabel(),
                    toRead.get(0).text);
            if (player != null && player.isPlaying()) {
                diag(pkg, diagKind, "キュー(" + pendingAutoQueue.size() + "件)",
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
    private static boolean isJapaneseChar(char c) {
        return (c >= 'ぁ' && c <= 'ん') || (c >= 'ァ' && c <= 'ヶ')
                || (c >= '一' && c <= '鿿') || c == '々';
    }

    /**
     * 日本語の文らしいか。句点・感嘆符等で終わる文、読点を含む文、
     * 述語らしい終わり方の文を文とみなす。プレビューカードの
     * タイトル（名詞句）とは区別し、文が続く場合は切り落とさない。
     */
    private static boolean hasJapaneseSentence(String s) {
        boolean japanese = false;
        boolean hiragana = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (isJapaneseChar(c)) japanese = true;
            if (c >= 'ぁ' && c <= 'ん') hiragana = true;
            if (japanese && "。！？!?".indexOf(c) >= 0) return true;
        }
        if (hiragana && s.contains("、")) return true;
        String t = s.trim();
        return hiragana && (t.endsWith("のだ") || t.endsWith("です")
                || t.endsWith("ます") || t.endsWith("してほしい")
                || t.endsWith("ください") || t.endsWith("である")
                || t.endsWith("だった") || t.endsWith("している")
                || t.endsWith("する") || t.endsWith("した")
                || t.endsWith("ある") || t.endsWith("いる")
                || t.endsWith("ので") || t.endsWith("から")
                || t.endsWith("けど") || t.endsWith("だよ")
                || t.endsWith("だね") || t.endsWith("よ")
                || t.endsWith("ね"));
    }

    /** 助詞を含むか（文の断片らしく、プレビューのタイトルらしくない）。 */
    private static boolean hasSentenceParticle(String s) {
        for (int i = 0; i < s.length(); i++) {
            if ("はがをにへとでも".indexOf(s.charAt(i)) >= 0) return true;
        }
        return false;
    }

    /**
     * マーカー直後が助詞・句読点なら、文中で使われている語
     * （例:「github.comの設定」「New Releaseを確認」）であり、
     * プレビューカードの並びではない。
     */
    private static boolean markerUsedInSentence(String t, int markerEnd) {
        return markerEnd < t.length()
                && "のはがをにへとでもや、。！？".indexOf(t.charAt(markerEnd)) >= 0;
    }

    /** マーカーから末尾までがリンクプレビューらしい並びか。 */
    private static boolean isPreviewSuffix(String marker, String suffix) {
        String s = suffix.trim();
        String lower = s.toLowerCase(Locale.ROOT);
        if ("New Release".equals(marker)) {
            return s.equals(marker)
                    || s.matches("(?s)New Release\\s+v?\\d[^\\s]*(\\s+.*)?")
                    || lower.endsWith("github.com");
        }
        if ("Contributor".equals(marker)) {
            return s.equals(marker)
                    || s.matches("(?s)Contributor\\s+[A-Za-z0-9_.\\-]+(\\s+github\\.com)?")
                    || lower.endsWith("github.com");
        }
        // github.com 単体、または後ろにプレビューの見出しが続く並び
        return lower.equals("github.com")
                || s.matches("(?is)github\\.com\\s+(New Release|Contributor)\\b.*");
    }

    /**
     * プレビューカードらしい末尾の開始位置を返す（無ければ -1）。
     * マーカーを含むだけで切らず、後ろに日本語文が続く場合・文中で
     * 使われている場合・URLの一部である場合は切らない。
     * 例:「原因が分かったのだ。github.comの設定が古かったので、…」
     * は全文残し、「…なのだ。New Release v0.5.0 … github.com」は
     * New Release 以降を切り落とす。
     */
    private static int findPreviewCut(String t) {
        String[] markers = {"New Release", "Contributor", "github.com"};
        String lower = t.toLowerCase(Locale.ROOT);
        int pos = 0;
        while (pos < t.length()) {
            int idx = -1;
            String marker = null;
            for (String m : markers) {
                int found = "github.com".equals(m)
                        ? lower.indexOf(m, pos) : t.indexOf(m, pos);
                if (found >= 0 && (idx < 0 || found < idx)) {
                    idx = found;
                    marker = m;
                }
            }
            if (idx < 0 || marker == null) return -1;
            int end = idx + marker.length();
            pos = end;
            if (idx == 0) continue; // 先頭は全体判定（cardUiReason）に任せる
            char before = t.charAt(idx - 1);
            // 空白・句点等の区切りで始まらないものは、文やURLに
            // 埋め込まれた語（例: https://github.com/…）として切らない
            if (!Character.isWhitespace(before)
                    && "。！？」』）)】".indexOf(before) < 0) {
                continue;
            }
            if (markerUsedInSentence(t, end)) continue;
            // 前が文らしくない（「v0.6.4 New Release」のような
            // プレビュー見出しだけの並び）場合は、ここで切って
            // 見出しの一部だけ読む形にしない。全体判定に任せる。
            String prefix = t.substring(0, idx)
                    .replaceAll("(?i)https?://[\\x21-\\x7e]+", " ")
                    .replaceAll("(?i)www\\.[\\x21-\\x7e]+", " ");
            if (!prefix.contains("。") && !prefix.contains("！")
                    && !prefix.contains("？") && !prefix.contains(". ")
                    && !hasJapaneseSentence(prefix)) {
                continue;
            }
            String suffix = t.substring(idx);
            if (hasJapaneseSentence(suffix.substring(marker.length()))) continue;
            if (!isPreviewSuffix(marker, suffix)) continue;
            if ("github.com".equals(marker)
                    && suffix.trim().equalsIgnoreCase("github.com")) {
                // 末尾のドメインだけの場合は、直前の区切り以降が
                // バージョン・リポジトリ名等のプレビューらしい並び
                // ならその区切りから切り、文の断片（「詳細は
                // github.com」等）なら切らない。それ以外は従来どおり
                // ドメイン表記だけを落とす。
                int segmentStart = Math.max(
                        Math.max(t.lastIndexOf('。', idx - 1),
                                t.lastIndexOf('！', idx - 1)),
                        t.lastIndexOf('？', idx - 1)) + 1;
                while (segmentStart < idx
                        && Character.isWhitespace(t.charAt(segmentStart))) {
                    segmentStart++;
                }
                String segment = t.substring(segmentStart, idx).trim();
                if (segment.isEmpty()) return idx;
                boolean previewSegment = segment.contains("/")
                        || segment.contains("New Release")
                        || segment.contains("Contributor")
                        || segment.matches("(?s).*\\bv?\\d+\\.\\d+.*");
                if (previewSegment && segmentStart > 0) return segmentStart;
                if (!previewSegment && hasSentenceParticle(segment)) continue;
                return idx;
            }
            return idx;
        }
        return -1;
    }

    /**
     * ブロック全体がリンクプレビューカードだけか。句点が無くても、
     * マーカーを含む普通の文（「New Releaseを確認してほしい」
     * 「github.comの設定が古い」等）は全体除外しない。
     */
    private static boolean isPreviewOnlyBlock(String t) {
        if (hasJapaneseSentence(t)) return false;
        String[] markers = {"New Release", "Contributor", "github.com"};
        String lower = t.toLowerCase(Locale.ROOT);
        for (String marker : markers) {
            int from = 0;
            while (true) {
                int idx = "github.com".equals(marker)
                        ? lower.indexOf(marker, from) : t.indexOf(marker, from);
                if (idx < 0) break;
                if (markerUsedInSentence(t, idx + marker.length())) return false;
                from = idx + marker.length();
            }
        }
        if (t.equals("New Release") || t.equals("Contributor")
                || lower.equals("github.com")) {
            return true;
        }
        if ((t.startsWith("New Release ") || t.startsWith("Contributor "))
                && isPreviewSuffix(
                        t.startsWith("New Release") ? "New Release" : "Contributor", t)) {
            return true;
        }
        if (lower.endsWith("github.com")) {
            String before = t.substring(0, t.length() - "github.com".length()).trim();
            if (before.isEmpty() || hasJapaneseSentence(before)) return false;
            if (before.contains(" New Release") || before.contains(" Contributor")) {
                return true;
            }
            return before.length() <= 160 && !hasSentenceParticle(before);
        }
        // 「v0.6.4 New Release」のように見出しが後ろにある並び
        for (String marker : new String[]{"New Release", "Contributor"}) {
            int idx = t.indexOf(" " + marker);
            if (idx > 0) {
                String before = t.substring(0, idx).trim();
                if (before.length() <= 80 && !hasSentenceParticle(before)
                        && isPreviewSuffix(marker, t.substring(idx + 1))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 読み上げ用にURLとリンクプレビュー部分を除去する。
     * 例:「Releaseも付けたのだ。 https://github.com/... APK付き…なのだ。
     * New Release v0.5.0 … github.com」→ 本文だけ残す。
     * 後ろに日本語文が続くマーカー（「github.comの設定が…」等）は
     * 本文の一部として残す。
     */
    private String cleanForReading(String block) {
        String t = block;
        int cut = findPreviewCut(t);
        if (cut > 0) t = t.substring(0, cut);
        // URL除去
        t = t.replaceAll("(?i)https?://[\\x21-\\x7e]+", " ");
        t = t.replaceAll("(?i)www\\.[\\x21-\\x7e]+", " ");
        // 末尾に残ったドメイン表記だけのトークンを除去。ただし
        // 「詳細は github.com」のように文の目的語になっている
        // github.com は残す。
        java.util.regex.Matcher domain = java.util.regex.Pattern
                .compile("(?i)\\s+([\\w-]+\\.(?:com|jp|net|org|io|gg|dev|app))\\s*$")
                .matcher(t);
        if (domain.find()) {
            boolean keep = false;
            if (domain.group(1).equalsIgnoreCase("github.com")) {
                String prefix = t.substring(0, domain.start());
                int segmentStart = Math.max(
                        Math.max(prefix.lastIndexOf('。'), prefix.lastIndexOf('！')),
                        prefix.lastIndexOf('？')) + 1;
                keep = hasSentenceParticle(prefix.substring(segmentStart));
            }
            if (!keep) t = t.substring(0, domain.start());
        }
        return t.replaceAll("\\s+", " ").trim();
    }

    private String cardUiReason(String block) {
        String t = block.trim();
        // リンクプレビューカードだけのブロック。マーカーを含むだけの
        // 普通の文（句点なし含む）は全体除外しない。
        if (isPreviewOnlyBlock(t)) {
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

    /**
     * Museの未読の残りのうち、今読んでよい長さを返す（0=まだ待つ）。
     * 文末（。！？!?や改行）までを先に読み、残りは次の文末まで待つ。
     * 0.8秒伸びなければ残りも読む。文末が無いまま2秒たったら
     * 「、」で切り、それも無ければ伸びが止まるまで待つ。
     */
    static int museConfirmLength(String remaining, long msSinceGrowth,
                                 long msSinceRemainder) {
        if (remaining == null || remaining.isEmpty()) return 0;
        int boundary = -1;
        for (int i = 0; i < remaining.length(); i++) {
            char c = remaining.charAt(i);
            if ("。！？!?\n".indexOf(c) >= 0
                    || isMuseLineBreak(remaining, i)
                    || isMuseLatinEnd(remaining, i)) boundary = i + 1;
        }
        if (boundary > 0) {
            // 文末直後の閉じ括弧等も同じ文に含める
            while (boundary < remaining.length()
                    && "」』）)]…".indexOf(remaining.charAt(boundary)) >= 0) {
                boundary++;
            }
            return boundary;
        }
        if (msSinceGrowth >= 800) return remaining.length();
        if (msSinceRemainder >= 2000) {
            int comma = remaining.lastIndexOf('、');
            if (comma > 0) return comma + 1;
        }
        return 0;
    }

    /**
     * 何も再生しておらず待ち行列も空のときの、Museの未読の残りの
     * うち今読んでよい長さ（0=文末規則に任せる／まだ待つ）。
     * 「、」（8文字以上たまった所）でもすぐ読み始め、区切りが
     * 無ければ0.3秒伸びなかった時点で残り全部を読む。
     */
    /**
     * Museの20字未満の文を読んでよいか。文末があるか、読点まで8字以上
     * たまったか、0.8秒伸びずに返事とみなせる（表示中に伸びた、または
     * 自分の発言のすぐ下に出た）ときだけ読む。語尾では判定しないので、
     * 口調を選ばない。作業中の表示やボタン名は読まない。
     */
    static boolean museShortReady(String s, long quietMs, boolean idle, boolean reply) {
        String t = s.trim();
        String l = t.toLowerCase(Locale.ROOT);
        if (t.endsWith("…") || t.endsWith("...") || t.endsWith("中") || t.endsWith("中です")
                || t.endsWith("ています") || t.endsWith("でいます")
                || l.matches("(thinking|searching|loading|working|reading|writing|generating|analyzing)\\b.*")) {
            return false;
        }
        if (museConfirmLength(s, 0, 0) > 0) return true;
        if (idle && s.lastIndexOf('、') + 1 >= 8) return true;
        if (!reply || quietMs < 800) return false;
        return !isMuseButtonLabel(l);
    }

    /**
     * 返事の枠の中で、すぐ下に続きの文がある短い文（見出し・箇条書き）を
     * 読んでよいか。続きが出た時点で書き終わっているので、待たずに読む。
     * 作業の経過表示とボタン名だけは外す。
     */
    static boolean museHeadingReady(String s) {
        String l = s.trim().toLowerCase(Locale.ROOT);
        return !l.endsWith("…") && !l.endsWith("...")
                && !l.matches("(考え|思考|検索|調査|生成|入力|読み込み|処理)中(です)?|.*[てで]います")
                && !l.matches("(thinking|searching|loading|working|generating|analyzing)\\b.*")
                && !isMuseButtonLabel(l);
    }

    private static boolean isMuseButtonLabel(String l) {
        return l.matches("コピー|編集|共有|再生成|再試行|再送信|送信|送信済み|配信済み|既読|もっと見る|copy|edit|share|retry|sent|delivered|read");
    }

    /** 英文の文末（4字以上たまった後の「英字＋. ＋空白」）か。 */
    static boolean isMuseLatinEnd(String s, int i) {
        return i >= 4 && s.charAt(i) == '.' && i + 1 < s.length()
                && s.charAt(i + 1) == ' ' && s.charAt(i - 1) < 128
                && Character.isLetter(s.charAt(i - 1)) && s.charAt(i - 2) != '.';
    }

    static boolean isMuseLineBreak(String s, int i) {
        if (i < 8 || i + 1 >= s.length() || s.charAt(i) != ' ') return false;
        char p = s.charAt(i - 1);
        if (!isJapaneseChar(p) && "ー」』）)】…：:".indexOf(p) < 0) return false;
        char n = s.charAt(i + 1);
        if (isJapaneseChar(n) || "-・•●○■□◆▶*#「『【（(".indexOf(n) >= 0) return true;
        int j = i + 1;
        while (j < s.length() && s.charAt(j) >= '0' && s.charAt(j) <= '9') j++;
        return j > i + 1 && j < s.length() && ".)．）".indexOf(s.charAt(j)) >= 0;
    }

    static int museIdleLength(String r, long msSinceGrowth) {
        if (r == null || r.isEmpty()) return 0;
        for (int i = 0; i < r.length(); i++) {
            if ("。！？!?".indexOf(r.charAt(i)) >= 0
                    || isMuseLineBreak(r, i) || isMuseLatinEnd(r, i)) return 0; // 文末規則に任せる
        }
        int k = r.lastIndexOf('、');
        if (k + 1 >= 8) return k + 1;
        return msSinceGrowth >= 300 ? r.length() : 0;
    }

    /** 直近に読んだ本文のうち、このブロックの接頭辞になっている長さ。 */
    private int alreadyReadPrefixLen(String block, String ctx, long turn) {
        int best = 0;
        for (ReadChain read : recentReadTexts) {
            if (turn != 0 && read.turn != turn) continue;
            if (read.text.length() < AUTO_MIN_CHARS && !read.ctx.equals(ctx)) continue;
            if (block.startsWith(read.text)) {
                best = Math.max(best, read.text.length());
            }
        }
        return best;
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
            if (!old.media
                    && (block.startsWith(old.text) || old.text.startsWith(block))) {
                first = Math.min(first, old.firstSeenMs);
                it.remove();
            }
        }
        return first;
    }

    /**
     * 成長したブロックの安定確認状態を引き継ぐ。初出と未読の残りの
     * 開始時刻は旧候補から引き継ぎ、本文が伸びていれば最終成長時刻を
     * 今にする（Museの文末待ち判定用）。
     */
    private void inheritPending(PendingBlock pb, String block, long now) {
        pb.firstSeenMs = now;
        pb.lastGrowthMs = now;
        pb.remainderSinceMs = now;
        Iterator<Map.Entry<String, PendingBlock>> it =
                pendingBlocks.entrySet().iterator();
        while (it.hasNext()) {
            PendingBlock old = it.next().getValue();
            // LINEの発言は伸びない。書き出しが同じ別の発言（「了解」と
            // 「了解です」等）を同じものとみなすと、互いに消し合って
            // 上の発言だけ確定が遅れ、順番が入れ替わる。
            boolean same = pb.line != null && old.line != null
                    ? pb.line == old.line
                    : block.startsWith(old.text) || old.text.startsWith(block);
            if (!old.media && same) {
                pb.firstSeenMs = Math.min(pb.firstSeenMs, old.firstSeenMs);
                pb.remainderSinceMs = Math.min(pb.remainderSinceMs,
                        old.remainderSinceMs > 0
                                ? old.remainderSinceMs : old.firstSeenMs);
                if (block.length() == old.text.length()
                        && old.lastGrowthMs > 0) {
                    pb.lastGrowthMs = old.lastGrowthMs;
                }
                it.remove();
            }
        }
    }

    /** 一時的に画面から消えた安定確認待ち候補を一定時間で捨てる。 */
    private void prunePending(long now) {
        pendingBlocks.values().removeIf(pb -> now - pb.lastSeenMs > AUTO_PENDING_KEEP_MS);
    }

    /** 直近に読んだ本文がこのブロックを包含しているか（再読防止）。 */
    private boolean isCoveredByRecentRead(String block, long turn) {
        for (ReadChain read : recentReadTexts) {
            if (turn != 0 && read.turn != turn) continue;
            if (read.text.contains(block)) return true;
        }
        return false;
    }

    /**
     * 直近に読んだ本文が接頭辞なら差分（続き）だけを返す。
     * 接頭辞関係がなければブロック全体を返す。
     */
    /** 直近に読んだ本文が接頭辞なら、そのチェーンを返す（続き判定）。 */
    private ReadChain findReadChain(String block, String ctx, long turn) {
        ReadChain best = null;
        for (ReadChain read : recentReadTexts) {
            if (turn != 0 && read.turn != turn) continue;
            if (read.text.length() < AUTO_MIN_CHARS && !read.ctx.equals(ctx)) continue;
            if (block.startsWith(read.text) && block.length() > read.text.length()
                    && (best == null || read.text.length() > best.text.length())) {
                best = read;
            }
        }
        return best;
    }

    private void rememberReadText(String block, ReadChain chain) {
        chain.text = block;
        recentReadTexts.remove(chain);
        recentReadTexts.addLast(chain);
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
     * （既読履歴が空の場合の初回扱いは通常スキャン側で処理され、
     * ここでは消えない。）
     */
    private void retryBaseline(boolean baselineOnly) {
        if (!baselineOnly || baselinePendingKinds.isEmpty()) return;
        if (baselineRetries < 5) {
            baselineRetries++;
            handler.postDelayed(() -> scanMuseWindow(true, false), 300);
        } else {
            // Muse側は対象が前面に無いままなら断念する（持ち越すと
            // 切替直後の新規返信まで既読化するため）。LINE側は断念しない:
            // スイッチはボイボ君画面で入れるため、その時点でLINEは前面に
            // 無いのが普通で、断念すると次に開いたトークの過去分を
            // 読み上げてしまう。LINEを実際に表示したスキャンで登録する。
            boolean keepLine = baselinePendingKinds.contains(KIND_LINE);
            baselinePendingKinds.remove(KIND_MUSE);
            baselineRetries = 0;
            diag(lastWindowPackage, "scan", keepLine
                    ? "LINE既読登録は次回LINE表示時まで保持"
                    : "既読登録を断念(root対象外)", null);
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
                LineSpeech.of("(^^)"); // 顔文字の形の一覧も、先に用意しておく
                VoicevoxEngine.get(this);
            } catch (Exception e) {
                Log.e(TAG, "engine warm-up failed", e);
            }
        }, "boibokun-warmup").start();
    }

    /** 診断用: キューの読み順をY座標（top）の並びで表す。 */
    private String queueOrderLabel() {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < pendingAutoQueue.size(); i++) {
            if (i > 0) sb.append(" -> ");
            QueuedBlock q = pendingAutoQueue.get(i);
            sb.append(q.kind).append("#").append(q.batch)
                    .append(":top=").append(q.top)
                    .append("/ord=").append(q.orderTop)
                    .append("/ch=").append(q.chainId)
                    .append(".").append(q.chainIndex);
        }
        return sb.append(']').toString();
    }

    private void sortPendingQueue() {
        pendingAutoQueue.sort((a, b) -> compareOrder(
                a.batch, a.orderTop, a.chainId, a.chainIndex,
                a.firstSeenMs, a.seq,
                b.batch, b.orderTop, b.chainId, b.chainIndex,
                b.firstSeenMs, b.seq));
    }

    /**
     * 4000字を超える本文を、捨てずにキュー項目単位へ分割する。
     * 上限近くに文末記号・改行があればそこで切り、文の途中で
     * 切れる範囲を小さくする。無ければ上限で切る。
     */
    private List<String> splitForQueue(String text) {
        List<String> chunks = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            while (start < text.length()
                    && (text.charAt(start) == ' ' || text.charAt(start) == '\n')) {
                start++;
            }
            if (start >= text.length()) break;
            if (text.length() - start <= AUTO_MAX_CHARS) {
                chunks.add(text.substring(start));
                break;
            }
            int limit = start + AUTO_MAX_CHARS;
            int end = limit;
            int windowStart = limit - 500;
            for (int i = limit - 1; i >= windowStart; i--) {
                char c = text.charAt(i);
                if ("。！？!?\n".indexOf(c) >= 0) {
                    end = i + 1;
                    while (end < limit
                            && "」』）)】".indexOf(text.charAt(end)) >= 0) {
                        end++;
                    }
                    break;
                }
            }
            chunks.add(text.substring(start, end));
            start = end;
        }
        if (chunks.isEmpty()) chunks.add(text);
        return chunks;
    }

    /**
     * キューへ積む。4000字超は分割して全て積む。上限（5件）に達して
     * いる状態で同じ返信の続き（同一バッチ、または直前に積んだ末尾へ
     * 続く連続確定）が来たら、古い項目を捨てず末尾の既存項目へ連結
     * する（メディアラベルは連結しない）。連結できず上限超過で捨てる
     * 場合は、既読登録済みで二度と読まれないことが分かるよう診断に
     * 残す。連結した件数を返す。
     */
    private int enqueueQueued(QueuedBlock qb, String pkg, String diagKind) {
        int merged = 0;
        List<String> chunks = qb.media
                ? java.util.Collections.singletonList(qb.text)
                : splitForQueue(qb.text);
        for (int i = 0; i < chunks.size(); i++) {
            QueuedBlock item = qb;
            if (i > 0) {
                item = new QueuedBlock();
                item.top = qb.top;
                item.firstSeenMs = qb.firstSeenMs;
                item.enqueuedMs = qb.enqueuedMs;
                item.seq = autoQueueSeq++;
                item.kind = qb.kind;
                item.batch = qb.batch;
                item.boundsLabel = qb.boundsLabel;
                item.media = qb.media;
                item.chainId = qb.chainId;
                item.chainIndex = qb.chainIndex + i;
                item.orderTop = qb.orderTop;
                item.speaker = qb.speaker;
            }
            item.text = chunks.get(i);
            if (pendingAutoQueue.size() >= AUTO_QUEUE_MAX && !item.media
                    && item.chainId != 0) {
                // 連結先は末尾ではなく、同じチェーンの直前の断片。
                // 末尾へ付けると並べ替え後に違う場所へつながってしまう。
                QueuedBlock target = null;
                for (QueuedBlock q : pendingAutoQueue) {
                    if (!q.media && q.chainId == item.chainId
                            && (target == null
                                    || q.chainIndex > target.chainIndex)) {
                        target = q;
                    }
                }
                if (target != null) {
                    target.text = target.text.endsWith("\n")
                            || target.text.endsWith(" ")
                            ? target.text + item.text
                            : target.text + "\n" + item.text;
                    merged++;
                    continue;
                }
            }
            pendingAutoQueue.add(item);
            sortPendingQueue();
            prefetchNextAuto();
            if (pendingAutoQueue.size() > AUTO_QUEUE_MAX) {
                // 連結先が無い場合は上限を超えても破棄しない。既読登録
                // 済みのブロックを捨てると二度と読まれないため。
                diagForKind(item.kind, pkg, diagKind,
                        "キュー上限超過だが破棄せず保持("
                                + pendingAutoQueue.size() + "件)",
                        item.text);
            }
        }
        return merged;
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
        // 再生終了通知（onDone）が届く前は次を開始しない。TextPlayer は
        // isPlaying()=false にしてから onDone を post するため、その間に
        // スキャンが走ると次の項目を取り出して currentAutoBlock を
        // 上書きし、遅れて届いた前の項目のフォーカス失敗が上書き後の
        // 項目をキューへ戻して、前の項目が消えてしまう。
        if (currentAutoBlock != null) return;
        QueuedBlock head = pendingAutoQueue.get(0);
        long now = nowMs();
        if (now < focusRetryUntilMs) {
            if (head.focusWaitSinceMs == 0) head.focusWaitSinceMs = now;
            return;
        }
        // LINEは投入直後の短時間だけ開始を待って未読バッチを集める。
        // 上の未読が少し遅れて検出されても、Y順ソートで先に読める。
        if (KIND_LINE.equals(head.kind)
                && now - head.enqueuedMs < AUTO_LINE_COLLECT_MS) {
            if (head.orderWaitSinceMs == 0) head.orderWaitSinceMs = now;
            scheduleAutoScan(AUTO_CONFIRM_MS);
            return;
        }
        // 区切りのすぐ下がまだ空いていれば、そこに未読が出るのを少し待つ
        if (KIND_LINE.equals(head.kind) && head.orderTop > lineHoleKey
                && now - lineHoleSinceMs < LINE_HOLE_WAIT_MS
                && now - head.enqueuedMs < LINE_HOLE_WAIT_MS) {
            if (head.orderWaitSinceMs == 0) head.orderWaitSinceMs = now;
            scheduleAutoScan(AUTO_CONFIRM_MS);
            return;
        }
        for (PendingBlock pb : pendingBlocks.values()) {
            // LINEでは、上の未読が安定確認待ちなら初出の前後を問わず
            // 待つ（検出が新着より遅れた古い未読を後回しにしない）。
            boolean sameBatch = KIND_LINE.equals(head.kind)
                    ? KIND_LINE.equals(pb.kind)
                            && pb.firstSeenMs <= head.enqueuedMs + AUTO_BATCH_WINDOW_MS
                    : pb.firstSeenMs <= head.firstSeenMs + 1000;
            if (pb.top < head.orderTop
                    && sameBatch
                    && now - head.enqueuedMs < AUTO_ORDER_HOLD_MAX_MS) {
                if (now - lastOrderHoldDiagAtMs >= 2000) {
                    lastOrderHoldDiagAtMs = now;
                    diagForKind(head.kind, lastWindowPackage, "scan",
                            "順序待ち(上のブロック安定確認中)", head.text);
                }
                if (head.orderWaitSinceMs == 0) head.orderWaitSinceMs = now;
                scheduleAutoScan(AUTO_CONFIRM_MS);
                return;
            }
        }
        pendingAutoQueue.remove(0);
        currentAutoBlock = head;
        finalizeQueuedWaits(head, now);
        startAutoRead(head);
        prefetchNextAuto();
    }

    /** 読むのを待っている項目があれば始める（走査を途中で終えるとき用）。 */
    private void startWaitingRead() {
        if (player == null || !player.isPlaying()) tryStartQueuedAutoRead();
    }

    /**
     * 再生中に、待ち行列先頭の最初の文を先読み合成しておく。
     * 項目の切り替わりで合成待ちの無音が出ないようにするため。
     * 今の再生の文が常に優先される（TextPlayer側で保証）。
     */
    private void prefetchNextAuto() {
        if (player != null && player.isPlaying() && !pendingAutoQueue.isEmpty()) {
            String name = currentAutoBlock != null ? currentAutoBlock.speaker : "";
            player.prefetch(withSpeaker(pendingAutoQueue.get(0), name));
        }
    }

    /** キュー待ちの内訳（順序待ち・フォーカス待ち・前項目待ち）を確定する。 */
    private void finalizeQueuedWaits(QueuedBlock head, long now) {
        if (head.orderWaitSinceMs > 0) {
            head.orderWaitMs += Math.max(0, now - head.orderWaitSinceMs);
            head.orderWaitSinceMs = 0;
        }
        if (head.focusWaitSinceMs > 0) {
            head.focusWaitMs += Math.max(0, now - head.focusWaitSinceMs);
            head.focusWaitSinceMs = 0;
        }
        head.startAttemptMs = now;
        head.playbackWaitMs = Math.max(0, now - head.enqueuedMs
                - head.orderWaitMs - head.focusWaitMs);
    }

    /**
     * 発言者が変わったときだけ、本文の前に名前を付ける。リプライは、同じ人の
     * 続きでも「誰から誰へのリプライ」と言ってから本文を読む。
     */
    private static String withSpeaker(QueuedBlock q, String before) {
        if (q.replyTo != null) return replyIntro(q.speaker, q.replyTo) + q.text;
        return q.speaker.isEmpty() || q.speaker.equals(before) ? q.text
                : q.speaker + "、" + q.text;
    }

    /** リプライの前置き。画面からわからない名前は言わない。 */
    static String replyIntro(String from, String to) {
        if (from.isEmpty()) return to.isEmpty() ? "リプライ。" : to + "へのリプライ。";
        if (to.isEmpty()) return from + "からのリプライ。";
        // 名前が長いと、全部作り終えるまで声が出ない。読点を入れると、そこまでで
        // 先に鳴らし始める（TextPlayer.playUnits）
        String pause = from.length() + to.length() > 10 ? "、" : "";
        return from + "から" + pause + to + "へのリプライ。";
    }

    private void startAutoRead(QueuedBlock head) {
        long spokenAt = nowMs();
        String text = withSpeaker(head,
                spokenAt - lineSpokenAtMs <= LINE_NAME_AGAIN_MS ? lineSpokenName : "");
        lineSpokenName = head.speaker;
        lineSpokenAtMs = spokenAt;
        autoPlaybackDiagBlock = currentAutoBlock;
        // 再生想定時間: 1文字あたり約300msを速度%で割った値+余裕。
        // これを超えて再生中フラグが張り付いたらウォッチドッグが解除する。
        int speed = Math.max(50, VoicePrefs.speedPercent(this));
        autoPlayingTimeoutMs = Math.max(AUTO_PLAY_MIN_TIMEOUT_MS,
                text.length() * 300L * 100L / speed + AUTO_PLAY_GRACE_MS)
                + VoicePrefs.tuning(this).extraMs(text, speed);
        autoPlayingSinceMs = nowMs();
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
                               String ancestorHint, int minChars, boolean isLine) {
        collectBlocks(node, depth, out, budget, ancestorHint, new ArrayList<>(),
                "", minChars, isLine);
    }

    private void collectBlocks(AccessibilityNodeInfo node, int depth,
                               LinkedHashMap<String, BlockInfo> out, int[] budget,
                               String ancestorHint, List<Rect> ancestorBounds,
                               String ancestorViewIds,
                               int minChars, boolean isLine) {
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
        String viewId = "";
        try {
            String vid = node.getViewIdResourceName();
            if (vid != null) viewId = vid;
        } catch (Exception ignored) {
        }
        String childViewIds = viewId.isEmpty() ? ancestorViewIds
                : ancestorViewIds.isEmpty() ? viewId
                : ancestorViewIds + " " + viewId;
        if (!isLine && node.isVisibleToUser() && node.isEditable()
                && nodeBounds.width() > 0 && nodeBounds.height() > 0) {
            // Museは最も下の入力欄を覚える（上の検索欄等と取り違えない）
            if (nodeBounds.top >= lineInputTop) {
                lineInputTop = nodeBounds.top;
                museInputText = node.isPassword() || node.isShowingHintText()
                        ? "" : flatten(node.getText());
            }
        }
        if (isLine && node.isVisibleToUser() && node.isEditable()
                && nodeBounds.width() > 0 && nodeBounds.height() > 0) {
            // 入力欄の上端を覚える（複数あれば最も上のもの）。
            // 入力欄より下のブロックは下部ボタン名等として後で外す。
            if (lineInputTop < 0 || nodeBounds.top < lineInputTop) {
                lineInputTop = nodeBounds.top;
            }
        }
        if (isLine && node.getClassName() != null
                && node.getClassName().toString().endsWith("RecyclerView")
                && nodeBounds.width() >= museScreenWidth * 0.95f) {
            lineListBottom = Math.max(lineListBottom, nodeBounds.bottom);
        }
        // Museの長い返事は下のほうが画面の外にある。見えている返事の枠の
        // 中なら、画面の外の文も続きとして集める（枠ごと見えないものや、
        // 別の画面の部品は集めない）。
        boolean visible = node.isVisibleToUser();
        boolean hidden = !isLine && !visible && museFrameNow != null
                && placeMuseHidden(nodeBounds);
        if ((visible || hidden) && !node.isEditable() && !node.isPassword()) {
            // WebView/Compose系は text が空で contentDescription に本文がある
            // 場合があるため、長い方を採用する
            String text = flatten(node.getText());
            String desc = flatten(node.getContentDescription());
            if (isLine) learnLineSenderName(desc);
            if (isLine && isLineReactionLabel(desc)) {
                // リアクションのボタンの説明文。短い発言の吹き出しに付いて
                // いると、発言より長いので、そちらを読んでしまう
                lineButtonExcludedThisScan.add(desc);
                desc = "";
            }
            String words = isLine && !LineReplyText.isReply(desc) ? LineCard.restoreUrl(desc) : desc;
            String best = desc.length() > text.length() ? words : text;
            // LINEの画面下部ボタン（「カメラ」「音声メッセージ」等）は
            // 説明文だけのボタンで、未読区切りより下にあると発言として
            // 読まれてしまう。getText() が空でクラス名が Button で
            // 終わるノード（ImageButton 等）は発言対象から外す。
            // 実機のボタンがこの形かは未確認のため、診断に1回だけ残す。
            String nodeClass = node.getClassName() != null
                    ? node.getClassName().toString() : "";
            boolean buttonDescOnly = isLine && text.isEmpty()
                    && nodeClass.endsWith("Button");
            if (buttonDescOnly && !desc.isEmpty()) {
                lineButtonExcludedThisScan.add(desc + " (" + nodeClass + ")");
            }
            // LINEのテキストなしメディア（画像/スタンプ等）はラベルで読む。
            // キャプション等の本文があるノードは通常テキストとして扱う。
            // ボタンはメディア判定でも拾わない。子孫の本文は通常どおり
            // 集める（ボタン内のラベル等）。
            // リプライと、URLのある発言は、「動画」等の言葉があっても写真や動画ではない。
            String[] media = isLine && !buttonDescOnly && !LineReplyText.isReply(desc)
                    && !LineCard.mayHaveUrl(desc) ? detectLineMedia(node, text, desc, nodeBounds) : null;
            if (buttonDescOnly) best = "";
            if (isLine && media == null && !buttonDescOnly && text.isEmpty()
                    && !desc.isEmpty() && isLineIcon(nodeClass, nodeBounds)) {
                // 入力欄の中の絵文字ボタンや共有ボタンのように、字が画面に
                // 出ていない部品は発言ではない。説明文には人の名前が入ることが
                // あるので、診断には字数と種類だけ残す
                lineButtonExcludedThisScan.add(desc.length() + "字 (" + nodeClass + ")");
                best = "";
            }
            LineReply.Piece piece = null;
            if (isLine && (media != null || !(best.isEmpty() && desc.isEmpty()))) {
                boolean view = text.isEmpty() && nodeClass.endsWith("ImageView");
                // 端が切れて小さく見えている画像は、メディアの大きさに足りない
                piece = addLinePiece(desc.length() > text.length() ? words : text, nodeBounds,
                        !text.isEmpty(),
                        media != null || view && nodeBounds.width() >= museScreenWidth * 0.3f,
                        text.isEmpty() && best.isEmpty() || view);
            }
            if (media != null) {
                BlockInfo info = new BlockInfo();
                info.piece = piece;
                info.text = media[0];
                info.mediaLabel = media[0];
                info.mediaReason = media[1];
                info.bounds = nodeBounds.width() > 0 ? nodeBounds : null;
                info.ancestorBounds = new ArrayList<>(ancestorBounds);
                info.hint = ancestorHint;
                info.hashText = mediaSignature(media[0], desc, node, nodeBounds);
                info.fromContentDescription = text.isEmpty();
                info.plainText = text;
                BlockInfo prev = out.get(info.hashText);
                if (prev == null || leftOf(info) < leftOf(prev)) {
                    if (prev != null) info.addTwin(prev);
                    out.put(info.hashText, info);
                } else {
                    prev.addTwin(info);
                }
            } else if (best.length() >= minChars && hasEnoughLetters(best, minChars)) {
                BlockInfo info = new BlockInfo();
                info.text = best;
                // 並びや既読の判断には、届いたままの文を使う
                if (isLine && !best.equals(LineCard.asArrived(best))) info.hashText = desc;
                info.piece = piece;
                // getText() に文字が無く説明文だけのノード（「戻る」ボタン等）は
                // 由来を記録する。getText() があるノードは、説明文の方が長くて
                // text にそちらを採用していてもトーク名候補になり得る
                // （その場合は plainText をトーク名として使う）。
                info.fromContentDescription = text.isEmpty();
                info.plainText = text;
                info.bounds = nodeBounds.width() > 0 ? nodeBounds : null;
                info.ancestorBounds = new ArrayList<>(ancestorBounds);
                info.hint = ancestorHint;
                info.museFrame = museFrameNow;
                info.museHidden = hidden;
                String quoteHay = (desc + " " + ancestorHint)
                        .toLowerCase(Locale.ROOT);
                info.quoteHint = quoteHay.contains("返信")
                        || quoteHay.contains("リプライ")
                        || quoteHay.contains("引用")
                        || quoteHay.contains("reply");
                String ownHay = desc.toLowerCase(Locale.ROOT);
                info.ownQuoteHint = ownHay.contains("返信")
                        || ownHay.contains("リプライ")
                        || ownHay.contains("引用")
                        || ownHay.contains("reply");
                info.viewId = viewId;
                String vidHay = (viewId + " " + ancestorViewIds)
                        .toLowerCase(Locale.ROOT);
                info.quoteViewId = vidHay.contains("reply")
                        || vidHay.contains("quote")
                        || vidHay.contains("reference")
                        || vidHay.contains("original_message")
                        || vidHay.contains("quoted");
                String ownVid = viewId.toLowerCase(Locale.ROOT);
                info.ownQuoteViewId = ownVid.contains("reply")
                        || ownVid.contains("quote")
                        || ownVid.contains("reference")
                        || ownVid.contains("original_message")
                        || ownVid.contains("quoted");
                // LINEでは同じ短文（「了解です」等）が画面内に複数
                // あっても別発言として扱うため、本文+位置をキーにする。
                // 同じ吹き出しの親子重複は位置がほぼ同じなので1件に
                // まとまり、包含除去でも落とせる。
                String key = best;
                if (isLine && info.bounds != null) {
                    key = best + "\n@" + (info.bounds.top / 16)
                            + "," + (info.bounds.left / 16);
                }
                BlockInfo prev = out.get(key);
                if (!isLine && prev != null && prev.bounds != null
                        && info.bounds != null
                        && !boundsOverlap(prev.bounds, info.bounds)) {
                    // Museで同じ文が離れた場所にもう一つある（同じ返事が
                    // 再び届いた等）。別のブロックとして残す。
                    key = best + "\n@" + info.bounds.top + "," + info.bounds.left;
                    prev = out.get(key);
                }
                if (prev == null || leftOf(info) < leftOf(prev)) {
                    out.put(key, info);
                }
            } else if (!isLine && text.length() >= 2
                    && text.length() < AUTO_MIN_CHARS
                    && hasEnoughLetters(text, 2)
                    && !nodeClass.endsWith("Button")) {
                BlockInfo info = new BlockInfo();
                info.text = text;
                info.plainText = text;
                info.museShort = true;
                info.bounds = nodeBounds.width() > 0 ? nodeBounds : null;
                info.ancestorBounds = new ArrayList<>(ancestorBounds);
                info.hint = ancestorHint;
                info.museFrame = museFrameNow;
                info.museHidden = hidden;
                out.put(text + "\n@" + nodeBounds.top + "," + nodeBounds.left, info);
            } else if (!buttonDescOnly && !desc.isEmpty() && !(isLine && best.isEmpty())
                    && desc.length() < Math.max(minChars, 20)) {
                // 短い contentDescription は送信者ヒントの可能性があるので
                // 子孫へ引き継ぐ（例: "You sent" のようなラベル）
                hint = ancestorHint.isEmpty() ? desc : ancestorHint + " / " + desc;
            }
        }
        if (isLine && !visible) {
            // 返信の本文だけが画面の外にあるときも、引用を発言として読まない
            String text = flatten(node.getText());
            if (!text.isEmpty()) addLinePiece(text, nodeBounds, true, false, false);
        }
        Rect outerFrame = museFrameNow;
        if (!isLine && outerFrame == null && visible && !node.isEditable()
                && node.getChildCount() > 0
                && isMuseFrame(nodeBounds)) {
            museFrameNow = nodeBounds;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                collectBlocks(child, depth + 1, out, budget, hint, childAncestors,
                        childViewIds, minChars, isLine);
                child.recycle();
            }
        }
        museFrameNow = outerFrame;
    }

    /**
     * 説明文だけの部品が、発言ではなくアイコンらしいか。発言の字は、相手のもの
     * なら画面幅の0.14から始まり、自分のものなら右端の近くで終わる。
     */
    private boolean isLineIcon(String className, Rect r) {
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        if (sw <= 0 || sh <= 0 || r.width() <= 0) return false;
        boolean small = r.width() <= sw * 0.15f && r.height() <= sh * 0.07f;
        if (small && className.endsWith("ImageView")) return true;
        boolean column = r.left >= sw * 0.10f && r.left < sw * 0.20f;
        return !column && (small || !matchesOwnBounds(r, sw, KIND_LINE));
    }

    /** 字も数字も無い、顔文字・絵文字だけの文か。 */
    private static boolean isFaceOnly(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isLetterOrDigit(text.charAt(i))) return false;
        }
        return !text.isEmpty() && LineSpeech.of(text).isEmpty();
    }

    private void noteFaceOnly(String pkg, boolean periodic, String text) {
        diag(pkg, periodic ? "periodic" : "scan", "顔文字・絵文字だけのため読まない", text);
    }

    private LineReply.Piece addLinePiece(String text, Rect bounds, boolean plain,
                                         boolean picture, boolean icon) {
        if (bounds.width() <= 0 || bounds.height() <= 0) return null;
        LineReply.Piece piece = new LineReply.Piece(text, bounds, plain, picture, icon);
        linePieces.add(piece);
        return piece;
    }

    /**
     * リプライの引用（元の発言の名前と文）を発言候補から外し、返信の本文に
     * 「誰への返信か」を付ける。引用は前に出た発言の写しなので、残すと発言
     * として読まれ、下に既読の発言があると見て上の新着まで読まなくなる。
     */
    private void takeLineReplies(LinkedHashMap<String, BlockInfo> blocks,
                                 int screenWidth, int screenHeight) {
        splitLineReplies(blocks);
        LinkedHashSet<String> names = new LinkedHashSet<>(lineSenderNames);
        for (BlockInfo b : blocks.values()) {
            if (isLineNameLabel(b, screenWidth, screenHeight)) names.add(b.text.trim());
        }
        lineReplyParts.clear();
        for (LineReply reply : LineReply.find(linePieces, screenWidth, screenHeight, names)) {
            lineReplyParts.add(reply.body);
            for (LineReply.Piece p : linePieces) {
                if (reply.covers(p.at)) lineReplyParts.add(p);
            }
            blocks.values().removeIf(b -> b.bounds != null
                    && (reply.covers(b.bounds) || isWholeReply(b, reply)));
            for (BlockInfo b : blocks.values()) {
                if (b.bounds == null
                        || (b.mediaLabel == null && !b.text.equals(reply.body.text))
                        || Math.abs(b.bounds.top - reply.body.at.top) > 16
                        || Math.abs(b.bounds.left - reply.body.at.left) > 16) continue;
                b.replyTo = speakableName(LineSpeech.of(reply.to));
                b.lineOwn = reply.own;
            }
        }
    }

    /**
     * 吹き出し全体の説明文として届いたリプライを、返信の本文だけにする。既読と
     * 並びの判定には、元の説明文を使い続ける。
     */
    private void splitLineReplies(LinkedHashMap<String, BlockInfo> blocks) {
        List<BlockInfo> byTop = new ArrayList<>();
        for (BlockInfo b : blocks.values()) {
            if (b.mediaLabel == null && b.bounds != null) byTop.add(b);
        }
        // 上にある発言への返信が多いので、上から順に見る
        byTop.sort(Comparator.comparingInt(b -> b.bounds.top));
        String before = lineReplyText.joint();
        for (BlockInfo b : byTop) { // 先に全部見て、分け方を覚える
            if (lineReplyText.parse(b.text) == null) lineReplyText.see(b.text);
        }
        for (BlockInfo b : byTop) {
            LineReplyText.Parts parts = lineReplyText.parse(b.text);
            if (parts == null) {
                lineReplyText.see(b.text);
                lineReplyText.see(LineCard.asArrived(b.text));
                lineReplyText.see(LineCard.dropLinkName(b.text));
                continue;
            }
            b.hashText = b.text;
            b.quoteHint = false;
            b.ownQuoteHint = false;
            b.replyTo = speakableName(LineSpeech.of(parts.to));
            b.replySplit = parts.body == null ? " 本文の始まりがわからない"
                    : parts.sure ? " つなぎ「" + lineReplyText.joint() + "」" : " つなぎは未確定";
            // 本文がわからないときは、元の文を読まずに、返信が来たことだけ伝える
            b.text = parts.body == null ? "内容は画面で見てください" : LineCard.restoreUrl(parts.body);
            lineReplyText.see(LineCard.asArrived(b.text));
            int at = linePieces.indexOf(b.piece);
            if (at >= 0) {
                b.piece = b.piece.replyOnly(b.text);
                linePieces.set(at, b.piece);
            }
        }
        String joint = lineReplyText.joint();
        if (!joint.equals(before)) {
            getSharedPreferences(AUTO_PREFS, MODE_PRIVATE).edit()
                    .putString(LINE_REPLY_JOINT_KEY, joint).apply();
        }
    }

    /**
     * URLの下に出るカードの文と画像に印を付ける。印の付いたものは読まず、名前や
     * 引用としても扱わない。
     */
    private void takeLineCards(LinkedHashMap<String, BlockInfo> blocks,
                               int screenWidth, int screenHeight) {
        List<BlockInfo> shown = new ArrayList<>(blocks.values());
        if (isLineListScreen(shown, screenHeight) || lineInputSeenAtMs > 0 && lineInputTop <= 0
                && detectLineTalkTitleBlock(shown, screenHeight) == null) {
            lineCard.clear(); // トーク一覧の名前と文も、縦に続いている
            return;
        }
        // 一覧の下端がわからなければ、入力欄との間に少し空きがあるものとする
        int bottom = lineListBottom > 0 ? lineListBottom
                : (lineInputTop > 0 ? lineInputTop : screenHeight) - Math.round(screenHeight * 0.02f);
        lineCard.find(linePieces, screenWidth, screenHeight, bottom, lineReplyParts, lineSenderNames);
        if (lineCard.waiting.isEmpty()) lineWaitSinceMs = 0;
        else if (lineWaitSinceMs == 0) lineWaitSinceMs = nowMs();
        boolean waited = lineWaitSinceMs > 0 && nowMs() - lineWaitSinceMs >= LINE_PICTURE_WAIT_MS;
        // 吹き出しの中にも本文が届いていれば、片方だけを読む。URLがあると文が違って
        // 見えるので、ここで外す
        blocks.values().removeIf(b -> lineCard.repeated.contains(b.piece));
        for (BlockInfo b : new ArrayList<>(blocks.values())) {
            if (b.piece == null) continue;
            String joined = lineCard.joinedUrl(b.text);
            if (joined != null) {
                b.linkName = b.text;
                if (b.hashText == null) b.hashText = b.text;
                b.text = joined;
            }
            b.underLink = lineCard.below.contains(b.piece);
            boolean wait = !waited && lineCard.waiting.contains(b.piece);
            if (!wait && !lineCard.pieces.contains(b.piece)) continue;
            BlockInfo other = null; // 同じ大きさの、カードではない写真
            if (b.twins != null) {
                for (BlockInfo t : b.twins) {
                    if (!lineCard.pieces.contains(t.piece) && !lineCard.waiting.contains(t.piece)) other = t;
                }
            }
            if (other != null) blocks.put(hashTextOf(b), other);
            else if (wait) blocks.values().remove(b);
            else {
                // 読まないだけで、並びや過去分かどうかの判断には、発言と同じように使う。
                // 人が題名と同じ文を書いたときに既読と取り違えないよう、別の文にする
                b.card = true;
                if (b.hashText != null) b.hashText = LINE_CARD_MARK + b.hashText;
                b.text = LINE_CARD_MARK + b.text;
            }
        }
        while (lineCardSeenAtMs.size() > 200) {
            lineCardSeenAtMs.remove(lineCardSeenAtMs.keySet().iterator().next());
        }
        for (LineCard.Found card : lineCard.cards) {
            if (!card.fresh) continue;
            StringBuilder line = new StringBuilder("リンクのカード(" + card.why + ")");
            for (LineReply.Piece p : card.texts) {
                line.append(' ').append(p.text.length()).append("字 ").append(rectLabel(p.at, screenWidth))
                        .append(" 上端").append(p.at.top).append(" 高さ").append(p.at.height());
            }
            appendLineSkipDiag(line.toString(), 0);
        }
    }

    /** 引用と本文を1つにまとめた説明文のある、吹き出し全体の部品か。 */
    private static boolean isWholeReply(BlockInfo b, LineReply reply) {
        return !reply.body.text.isEmpty() && !b.text.equals(reply.body.text)
                && b.text.contains(reply.body.text) && b.text.contains(reply.quoted)
                && b.bounds.top <= reply.body.at.top && b.bounds.bottom >= reply.body.at.bottom;
    }

    /** 左寄せの吹き出し（返事の枠）らしい大きさか。画面幅いっぱいの一覧は除く。 */
    private boolean isMuseFrame(Rect r) {
        float w = museScreenWidth;
        return r.height() > 0 && r.width() >= w * 0.1f && r.right <= w * 0.95f
                && r.left < w * 0.3f;
    }

    /**
     * 画面の外にある文の位置を、並び順が保たれる値に直す。画面の外の部品は
     * 表示範囲で切り取られて上下が逆転した値になることがある。枠の見えている
     * 範囲より上か下にあるものだけを使い、それ以外（透明な部品等）は使わない。
     */
    private boolean placeMuseHidden(Rect r) {
        if (r.width() <= 0 || r.left < museFrameNow.left - 1
                || r.right > museFrameNow.right + 1) return false;
        if (r.top >= museFrameNow.bottom - 1) {
            r.bottom = r.top + 1;
            return true;
        }
        if (r.bottom <= museFrameNow.top + 1) {
            r.top = r.bottom - 1;
            return true;
        }
        return false;
    }

    /**
     * 送信者アイコンの説明文から送信者名を覚える。
     * 「○○のプロフィール」「○○のプロフィール画像」
     * 「○○のプロフィール写真」の○○部分を名前集合に入れる
     * （上限500件、古い順に削除。再び見えた名前は新しい側へ移す）。
     * 説明文がこの形なのは想定で、実機では未確認。
     */
    private void learnLineSenderName(String desc) {
        if (desc == null || desc.isEmpty()) return;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^(.{1,40}?)のプロフィール(画像|写真)?$")
                .matcher(desc.trim());
        if (!m.matches()) return;
        String name = m.group(1).trim();
        if (name.isEmpty()) return;
        lineSenderNames.remove(name);
        lineSenderNames.add(name);
        while (lineSenderNames.size() > 500) {
            Iterator<String> it = lineSenderNames.iterator();
            it.next();
            it.remove();
        }
    }

    /**
     * Museの入力欄の案内文（「メッセージ」等）と、入力欄より下の短い
     * 文字を候補から外す。送信すると入力欄が空になって案内文が戻り、
     * 自分の発言のすぐ下に出た短い返事と区別できないため。入力欄の
     * 位置が取れない画面に備え、案内文そのものも文言で外す。
     */
    private void filterMuseInputHint(LinkedHashMap<String, BlockInfo> blocks,
                                     String pkg, boolean periodic, int screenHeight) {
        // 入力欄の位置がわからなくても、案内文が見えればその下は部品の文字
        for (BlockInfo b : blocks.values()) {
            if (b.museShort && b.bounds != null && isMuseInputHint(b.text)) {
                lineInputTop = Math.max(lineInputTop, b.bounds.top);
            }
        }
        boolean known = lineInputTop > screenHeight * 0.3f;
        boolean framed = false; // 返事の枠が取れている画面か
        for (BlockInfo b : blocks.values()) framed |= b.museFrame != null;
        Iterator<BlockInfo> it = blocks.values().iterator();
        while (it.hasNext()) {
            BlockInfo b = it.next();
            if (!b.museShort) continue;
            // 返事の枠の中の文は、入力欄の裏に隠れていても返事の一部
            boolean below = known && b.bounds != null
                    && !(b.museFrame != null && b.museFrame.top < lineInputTop)
                    && (b.bounds.top + b.bounds.bottom) / 2 >= lineInputTop;
            boolean hint = isMuseInputHint(b.text);
            if (hint) museHintShown = true;
            if (!below && !hint) {
                // 返事は左寄せなので、枠の外で左端から離れた短い文字は部品
                // （画面上部の名前等）。枠が取れない画面では表のマス目と
                // 区別できないので、画面の上の方だけにする。画面が動いても
                // 同じ位置に残っていた文字も部品とみなす
                if (b.museFrame == null && b.bounds != null
                        && !isOwnMessage(b, museScreenWidth, KIND_MUSE)
                        && (museFixed.contains(museSpot(b))
                                || b.bounds.left >= museScreenWidth * 0.3f
                                && (framed || b.bounds.bottom < screenHeight * 0.3f))) {
                    it.remove();
                }
                continue;
            }
            it.remove();
            if (lineButtonDiagSeen.add("Muse入力欄 " + b.text)) {
                diag(pkg, periodic ? "periodic" : "scan",
                        "入力欄の文字として除外", b.text);
            }
        }
    }

    private static String museSpot(BlockInfo b) {
        return b.text + "\n@" + b.bounds.left + "," + b.bounds.top + "," + b.bounds.bottom;
    }

    static boolean isMuseInputHint(String s) {
        return s.trim().toLowerCase(Locale.ROOT).matches(
                "メッセージ(を(入力|送信|書く|作成))?(してください)?(…|\\.{3})?"
                        + "|((type|send|write) a )?message(…|\\.{3})?");
    }

    /**
     * 送信を見届けた自分の発言より下にあるブロックへ、新しい返事の印を
     * 付ける。過去の会話をさかのぼったときは、下から順に現れるので、
     * 自分の発言が「返事がまだ無い状態」で見えることは通常ない。
     * 前回のスキャンでも見えていたときだけ使う（別アプリへ移って戻った
     * ときは続きとみなす）。昔の同じ発言と取り違えないよう、すぐ上に前回
     * 見えていなかった文があるか、前回すぐ下にあった返事が別の文に
     * 変わっていたら使わない。
     */
    private void markMuseAnswers(List<BlockInfo> kept, int screenWidth, long now) {
        int own = -1;
        String answer = "";
        for (int i = 0; i < kept.size(); i++) {
            BlockInfo b = kept.get(i);
            if (isOwnMessage(b, screenWidth, KIND_MUSE)) {
                own = i;
                answer = "";
            } else if (!b.museShort && answer.isEmpty()) {
                answer = b.text;
            }
        }
        String before = museSentText;
        String beforeAnswer = museSentAnswer;
        java.util.HashSet<String> visible = museVisibleTexts;
        trackMuse(kept, screenWidth, now);
        museSentText = null;
        museVisibleTexts = new java.util.HashSet<>();
        for (BlockInfo b : kept) museVisibleTexts.add(b.text);
        if (own < 0) return;
        boolean sent = kept.get(own).text.equals(before)
                && now - museSentSeenAtMs <= MUSE_SENT_KEEP_MS
                && (own == 0 || visible.contains(kept.get(own - 1).text))
                && (answer.startsWith(beforeAnswer) || beforeAnswer.startsWith(answer));
        if (!sent && !answer.isEmpty()) return;
        museSentText = kept.get(own).text;
        museSentAnswer = answer;
        museSentSeenAtMs = now;
        if (!sent) return;
        for (int i = own + 1; i < kept.size(); i++) kept.get(i).museAnswer = true;
    }

    /**
     * 返事の枠の中にある20字未満の文（見出し・箇条書き・句点のない
     * 一言）に印を付ける。返事の文と同じ枠に入っているか、左端が
     * そろって上下に続いているものを、同じ返事の一部とみなす。
     */
    private void markMuseInReply(List<BlockInfo> kept, int screenWidth, String kind) {
        int n = kept.size();
        for (int from = 0, to; from < n; from = to + 1) {
            // from〜to: 上下に続いている、自分の発言ではない文のまとまり
            to = from;
            if (isOwnMessage(kept.get(from), screenWidth, kind)) continue;
            while (to + 1 < n && !isOwnMessage(kept.get(to + 1), screenWidth, kind)
                    && museSameReply(kept.get(to), kept.get(to + 1), screenWidth)) to++;
            BlockInfo head = kept.get(from);
            boolean reply = head.museAfterOwn && museHeadingReady(head.text);
            for (int i = from; i <= to; i++) reply |= !kept.get(i).museShort;
            if (!reply || from == to) continue;
            for (int i = to; i >= from; i--) {
                BlockInfo b = kept.get(i);
                if (!b.museShort) {
                    // 続きの段落が出ていれば、この段落は書き終わっている
                    b.museHasNext = i < to && !(kept.get(i + 1).museShort
                            && !museHeadingReady(kept.get(i + 1).text));
                    continue;
                }
                b.museInReply = true;
                b.museHasNext = i < to;
                BlockInfo next = kept.get(i < to ? i + 1 : i - 1);
                b.museOldPart = (i < to && next.museOldPart)
                        || seenHashes.contains(hashFor(kind, hashTextOf(next)));
            }
        }
    }

    private boolean museSameReply(BlockInfo upper, BlockInfo lower, int screenWidth) {
        if (upper.bounds == null || lower.bounds == null) return false;
        if (upper.museFrame != null && upper.museFrame == lower.museFrame) return true;
        // 枠の中の部品ではなく、上に重なって見えているだけの文字（画面上部の
        // 名前等）は、位置が枠の内側でも返事ではない
        if (upper.museFrame != null || lower.museFrame != null) {
            return upper.museFrame != null && lower.museFrame != null
                    && museStacked(upper, lower, screenWidth);
        }
        for (Rect r : upper.ancestorBounds) {
            // 画面幅いっぱいの一覧ではなく、左寄せの枠（吹き出し）だけ
            if (r.right <= screenWidth * 0.95f && r.width() >= screenWidth * 0.1f
                    && r.left <= lower.bounds.left && r.right >= lower.bounds.right
                    && r.top <= lower.bounds.top && r.bottom >= lower.bounds.bottom) {
                return true;
            }
        }
        return museStacked(upper, lower, screenWidth);
    }

    private static boolean museStacked(BlockInfo upper, BlockInfo lower, int screenWidth) {
        return Math.abs(upper.bounds.left - lower.bounds.left) <= screenWidth * 0.09f
                && lower.bounds.top - upper.bounds.bottom <= screenWidth * 0.12f;
    }

    /**
     * 前回の画面と今回の画面を突き合わせ、各文に回の番号と会話の中での
     * 並び順を付ける。回の番号は、送信を確認できた自分の発言より下の返事に
     * 付け、既読ハッシュに含める。前に読んだ文と同じ文も、新しい返事なら
     * 一度だけ読める。自分の発言が画面の外へ出ても、前回の文との重なりを
     * たどって同じ回とわかる。
     * 送信を確認できないとき（音声入力等）は番号を付けず、同じ文は読まない
     * （過去の会話の読み直しを防ぐほうを優先する）。
     */
    private void trackMuse(List<BlockInfo> kept, int screenWidth, long now) {
        if (museHintShown) museHintEver = true;
        boolean typed = !museInputText.isEmpty() && !isMuseInputHint(museInputText);
        boolean filled = typed || (museHintEver && !museHintShown);
        if (museInputFilled && !filled && now - lastMuseScanAtMs <= MUSE_SEND_WINDOW_MS) {
            museSendAtMs = now;
        }
        if (typed) museTyped = museInputText;
        else if (filled && !museInputFilled) museTyped = "";
        museInputFilled = filled;
        museGone = new ArrayList<>();

        List<MuseItem> prev = now - museItemsAtMs <= MUSE_SENT_KEEP_MS
                ? museItems : new ArrayList<>();
        int n = kept.size();
        List<MuseItem> cur = new ArrayList<>();
        int anchors = 0;
        for (BlockInfo b : kept) {
            MuseItem c = new MuseItem();
            c.info = b;
            c.text = b.text;
            c.own = isOwnMessage(b, screenWidth, KIND_MUSE);
            c.ui = b.museShort && !c.own && b.museFrame == null;
            c.top = b.bounds != null ? b.bounds.top : 0;
            c.bottom = b.bounds != null ? b.bounds.bottom : 0;
            c.seenAt = now;
            cur.add(c);
            if (!c.ui) anchors++;
        }
        // 会話の文が見えていない画面（読み込み中等）では、前回の記憶を残す
        if (anchors == 0) return;
        // 最後のスクロールで向きがわからなければ、続けて届いた直前の知らせの
        // 向きを使う（間が空いていれば使わない）
        int dir = now - lastScrollAtMs <= MUSE_SEND_WINDOW_MS
                && lastScrollAtMs - lastScrollDirAtMs <= 300 ? lastScrollDirection : 0;
        // スクロールの知らせの向きは、取れないことも、長い返事をまたぐと逆に
        // なることもある。取れないときは、直前に画面が実際に動いた向きを使う
        // （下へ動いていたのは、すぐに切り返すことがあるので、ごく直前だけ）
        int told = lastScrollAtMs >= museItemsAtMs ? dir : 0;
        if (museDirTrust <= -3) dir = -dir; // いつも逆に届くアプリ
        int flow = lastScrollAtMs >= museFlowAtMs && now - museFlowAtMs
                <= (museFlow < 0 ? MUSE_FLOW_MS : MUSE_FLOW_MS / 4) ? museFlow : 0;
        if (dir == 0) dir = flow;
        int moved = lastScrollAtMs >= museItemsAtMs ? dir : 0;
        int[] plain = alignMuse(cur, prev, dir < 0, null), at = plain;
        int shift = told == 0 ? 0 : museShift(cur, plain, prev);
        if (shift != 0) {
            museDirTrust = Math.max(-10, Math.min(10, museDirTrust + (shift * told < 0 ? 1 : -1)));
        }
        boolean fits = museAligned(cur, at, prev, moved, false);
        // 前と同じ文の多い返事では、昔の返事と一致してしまうことがある。
        // 前回の下のほうの文から順に、それが動いた分だけ全体が動いたと
        // 考えて合わせ直す。
        // キーボードの開閉では、画面の動きとスクロールの向きが食い違うことが
        // ある。自分の発言まで一致していれば、向きは問わない。ただし、返事を
        // 待っている発言が見えていれば、そちらを優先する
        boolean loose = !fits && museAligned(cur, plain, prev, moved, true);
        int lowest = prev.size() - 1;
        while (lowest > 0 && prev.get(lowest).ui) lowest--;
        for (int j = lowest; j >= 0 && !fits; j--) {
            if (loose && (j < lowest || !prev.get(j).own)) break;
            for (int i = n - 1; i >= 0 && !fits; i--) {
                if (cur.get(i).ui || museMatch(cur.get(i), prev.get(j), false) == 0) continue;
                at = alignMuse(cur, prev, dir < 0, museMoved(cur.get(i), prev.get(j)));
                fits = at[i] == j && museAligned(cur, at, prev, moved, false);
                if (loose) break; // 一番下の自分の発言だけを比べる
            }
        }
        if (!fits && loose) {
            at = plain;
            fits = true;
        }
        if (!fits) java.util.Arrays.fill(at, -1);
        int first = -1, last = -1;
        for (int i = 0; i < n; i++) {
            if (at[i] < 0 || cur.get(i).ui) continue;
            if (first < 0) first = i;
            last = i;
        }
        if (first < 0) java.util.Arrays.fill(at, -1);
        for (int i = 0; i < n && first >= 0; i++) {
            MuseItem c = cur.get(i);
            if (at[i] >= 0 && c.ui && c.info.bounds != null
                    && c.top == prev.get(at[i]).top && c.bottom == prev.get(at[i]).bottom
                    && Math.abs(museMoved(cur.get(first), prev.get(at[first]))) > 30
                    && Math.abs(museMoved(cur.get(last), prev.get(at[last]))) > 30) {
                if (museFixed.size() >= 100) museFixed.clear();
                museFixed.add(museSpot(c.info));
            }
        }
        boolean[] hit = new boolean[n];
        for (int i = 0; i < n; i++) {
            if (at[i] < 0) continue;
            MuseItem c = cur.get(i), p = prev.get(at[i]);
            hit[i] = true;
            c.turn = p.turn;
            c.upTurn = p.upTurn;
            c.seenAt = p.seenAt;
            c.newAt = p.newAt;
            c.attached = p.attached;
            c.sure = p.sure;
        }
        // 前回と重なった文が「テスト」「はい」のような、何度も出てくる短い文
        // だけなら、別の場所へ飛んだのかもしれない。同じ位置にあるか、送った
        // ばかりの発言か、いくつも続けて重なったときだけ、同じ場所と言い切る
        boolean firm = false;
        int shared = 0;
        for (int i = 0; i < n; i++) {
            MuseItem c = cur.get(i);
            if (!hit[i] || c.ui) continue;
            firm |= ++shared >= 3 || Math.abs(museMoved(c, prev.get(at[i]))) <= 30
                    || (c.own ? c.sure && now - c.newAt <= MUSE_SENT_KEEP_MS
                            : c.text.length() >= 10);
        }
        if (first >= 0 && dir <= 0 && (!firm && dir < 0 || museOrderDiffers(cur, first))) {
            // さかのぼっていて、「該当なし」のような短い文しか重ならないか、
            // 上に続く文が前に見た並びと違えば、昔の返事にある同じ文
            java.util.Arrays.fill(at, -1);
            java.util.Arrays.fill(hit, false);
            first = last = -1;
            for (MuseItem c : cur) {
                c.turn = c.upTurn = c.newAt = 0;
                c.seenAt = now;
                c.attached = c.sure = false;
            }
        }
        boolean sending = now - museSendAtMs <= MUSE_SEND_WINDOW_MS;
        if (first >= 0) {
            int a = museMoved(cur.get(first), prev.get(at[first]));
            int z = museMoved(cur.get(last), prev.get(at[last]));
            int real = a > 30 && z > 30 ? -1 : a < -30 && z < -30 ? 1 : 0;
            if (real != 0) {
                museFlow = real;
                museFlowAtMs = now;
            }
        } else if (flow < 0 && !sending) {
            dir = -1;
            museFlowAtMs = now;
        } else if (dir == 0 && !sending && !prev.isEmpty()
                && lastScrollAtMs >= museItemsAtMs) {
            dir = -1; // 手がかりが無ければ、さかのぼったとみなす
        }
        setMuseKeys(cur, at, prev, dir);
        markMuseGone(cur, at, prev, first, last, now);
        MuseTurn newest = museTurns.peekFirst();
        // さかのぼって、前回と重ならないほど飛んだか。同じ文が何度も出てくる
        // 会話では、文だけで今の返事の続きと見分けられないので、回を付けない
        boolean lost = first < 0 && !prev.isEmpty()
                && (dir < 0 || (museBack && now - museBackAtMs <= 10 * 60_000))
                && !sending;
        long tail = 0; // 前回の画面の一番下の回
        for (MuseItem p : prev) if (!p.ui) tail = p.turn;

        // 自分の発言: 新しい送信か、前に見た回の発言が戻ってきたか
        int lowestOwn = -1;
        for (int i = 0; i < n; i++) if (cur.get(i).own) lowestOwn = i;
        for (int i = 0; i < n; i++) {
            MuseItem c = cur.get(i);
            if (!c.own) continue;
            MuseItem up = museNear(cur, i, -1), down = museNear(cur, i, 1);
            if (!hit[i] && i == lowestOwn && i > first) {
                c.newAt = now;
                c.attached = up == null || (first >= 0 && first < i);
                c.upTurn = up == null ? tail : 0;
                c.sure = c.attached && (firm || now - museSendAtMs <= MUSE_SEND_WINDOW_MS);
            }
            if (i == lowestOwn && c.turn == 0 && c.newAt > 0
                    && now - c.newAt <= MUSE_SEND_WINDOW_MS
                    && museSendAtMs > museTurnSendAtMs
                    && now - museSendAtMs <= MUSE_SEND_WINDOW_MS
                    && (c.attached || dir > 0
                            || (!museTyped.isEmpty() && museSameText(museTyped, c.text)))) {
                MuseTurn t = new MuseTurn();
                t.id = newest != null ? Math.max(now, newest.id + 1) : now;
                t.own = c.text;
                museTurns.addFirst(t);
                while (museTurns.size() > 4) museTurns.removeLast();
                museTurnSendAtMs = museSendAtMs;
                c.turn = t.id;
                c.sure = true;
                for (int k = i + 1; k < n; k++) {
                    if (cur.get(k).seenAt >= c.newAt) cur.get(k).turn = t.id;
                }
                // 送信の確認より先に読み始めた返事は、この回の返事として続ける
                for (ReadChain chain : recentReadTexts) {
                    if (chain.turn == 0 && chain.firstSeenMs >= c.newAt) chain.turn = t.id;
                }
            }
            if (c.turn == 0 && down != null && !down.own && !lost) {
                for (MuseTurn t : museTurns) {
                    if (!c.text.equals(t.own)) continue;
                    // 同じ文の別の発言と取り違えないよう、すぐ下の返事の回か、
                    // 上下の文も確かめる
                    boolean same = hit[cur.indexOf(down)] ? down.turn == t.id
                            : t.first.isEmpty() || !museGrown(t.first, down.text) ? false
                            : up != null ? up.text.equals(t.above) && !t.above.isEmpty()
                            : first < 0 && dir >= 0 && t == newest;
                    if (same) {
                        c.turn = t.id;
                        break;
                    }
                }
            }
            MuseTurn t = museTurn(c.turn);
            if (t != null) {
                if (up != null) t.above = up.text;
                if (down != null && !down.own) t.first = down.text;
            }
        }

        // 返事: 上の自分の発言か、前回の文から回を決める
        long lead = -1; // -1=まだわからない
        for (int i = 0; i < n; i++) {
            MuseItem c = cur.get(i);
            if (c.own) {
                lead = c.turn;
            } else if (hit[i]) {
                if (!c.ui && (lead < 0 || c.turn > 0)) lead = c.turn;
            } else if (lead > 0 && c.turn == 0) {
                c.turn = lead;
            }
        }
        if (!lost) labelMuseAbove(cur, hit, first, tail, dir, now);
        int known = trackMuseBottom(cur, hit, prev, at, first, dir, now);

        for (int i = 0; i < n; i++) {
            MuseItem c = cur.get(i);
            BlockInfo b = c.info;
            MuseItem up = museNear(cur, i, -1);
            if (c.own && up != null) c.upTurn = up.turn;
            b.museBelow = first >= 0 && first < i && !hit[i] && (firm || dir > 0)
                    && !(dir < 0 && prev.get(at[first]).top == cur.get(first).top);
            c.fresh = hit[i] ? prev.get(at[i]).fresh : b.museBelow;
            b.museOld = !hit[i] && (i <= known || (first >= 0 && i < first
                    && museMoved(cur.get(first), prev.get(at[first])) > 0));
            b.museKey = c.key;
            b.museRepeat = !hit[i] && !c.ui && !c.own && !b.museOld && !museBack
                    && (first < 0 ? dir > 0 : i > last);
            MuseTurn t = c.own ? null : museTurn(c.turn);
            if (b.museShort && hit[i]) {
                // 短い文は直上の文と組で見分ける。見え方が変わっても、同じ
                // 文だとわかっているので、初めて見たときの組を引き継ぐ
                MuseItem p = prev.get(at[i]);
                String old = p.base + (p.turn != 0 ? "\n#" + p.turn : "");
                String fresh = hashTextOf(b) + (t != null ? "\n#" + t.id : "");
                if (p.cut) {
                    b.museCut = up == null;
                } else if (seenHashes.contains(hashFor(KIND_MUSE, old))) {
                    markSeen(hashFor(KIND_MUSE, fresh));
                } else if (p.base != null) {
                    b.hashText = p.base;
                    b.museCtx = p.ctx;
                }
            }
            c.base = hashTextOf(b);
            c.ctx = b.museCtx;
            if (!hit[i] && up == null && b.museShort && !b.museAfterOwn
                    && (dir < 0 || (first >= 0 && i < first)
                            || (first < 0 && t != null && t.texts.contains(c.text)))) {
                b.museCut = true; // 直上の文が画面の外で、前に読んだ文か判断できない
            }
            c.cut = b.museCut;
            if (t == null) continue;
            b.museAnswer = true;
            b.museTurn = t.id;
            b.museBase = hashTextOf(b);
            b.hashText = b.museBase + "\n#" + t.id;
            if (hit[i]) t.texts.remove(prev.get(at[i]).text);
            t.texts.add(c.text);
            if (up != null && !c.ui) {
                String same = t.before.putIfAbsent(c.text, up.text);
                if (same != null && !museGrown(same, up.text)) t.before.put(c.text, "");
            }
        }
        museItems = cur;
        museItemsAtMs = now;
    }

    /**
     * 一番上の自分の発言より上、または前回の文より上に現れた文の回を決める。
     * 前回の文と重ならないほど速く動いたときは、その回で見た文を手がかりに
     * する。はっきりしない文は、読んだことのない文だけをその回の返事とみなす
     * （昔の返事を読み直さない）。
     */
    private void labelMuseAbove(List<MuseItem> cur, boolean[] hit, int first,
                                long tail, int dir, long now) {
        int end = 0;
        while (end < cur.size() && !cur.get(end).own && !(hit[end] && !cur.get(end).ui)) end++;
        if (end == 0) return;
        long guess = 0;
        boolean sure = false;
        boolean byText = false; // 見覚えのある文を手がかりにしたか
        int from = 0;
        if (first >= 0) {
            MuseItem next = end < cur.size() ? cur.get(end) : null;
            if (next == null) return;
            guess = next.own ? next.upTurn : next.turn;
            sure = !next.own;
        } else {
            MuseTurn newest = museTurns.peekFirst();
            // 前からある自分の発言が見えていれば、その上は昔の返事
            if (end < cur.size() && cur.get(end).newAt != now) return;
            boolean following = newest != null && tail == newest.id;
            // 一番新しい返事を見ていて、さらに下へ動いたなら、その続き
            if (following && (dir > 0 || (dir == 0 && newest.texts.isEmpty()))) guess = tail;
            for (MuseTurn t : museTurns) {
                if (guess != 0) break;
                for (int i = 0; i < end && guess == 0; i++) {
                    if (cur.get(i).text.length() >= 20
                            && t.texts.contains(cur.get(i).text)) {
                        guess = t.id;
                        byText = true;
                    }
                }
            }
            sure = dir >= 0;
            // さかのぼって見ている間や、向きがわからず、送信していないのに
            // 知らない自分の発言が見えるときは、昔の会話へ飛んだとみなす
            boolean old = museBack && now - museBackAtMs <= 10 * 60_000
                    || (dir == 0 && end < cur.size()
                            && now - museSendAtMs > MUSE_SEND_WINDOW_MS);
            if (guess == 0 && dir >= 0 && tail > 0 && !old) {
                guess = newest.id;
                sure = dir > 0;
            }
        }
        MuseTurn t = museTurn(guess);
        if (t == null) return;
        while (from < end && cur.get(from).ui) from++; // 画面上部の見出し等は除く
        for (int i = from; i < end; i++) {
            if (!cur.get(i).ui && !t.first.isEmpty() && cur.get(i).text.equals(t.first)) from = i;
        }
        for (int i = from; i < end; i++) {
            MuseItem c = cur.get(i);
            if (c.turn != 0) continue;
            // 「配送」のような短い見出しは昔の返事にもあるので、すぐ上の文も確かめる
            if (!sure && c.info.museShort && (i == 0 || cur.get(i - 1).turn != t.id)) continue;
            if (byText && !t.texts.contains(c.text)) {
                // 続けて見えている前の回の文なら、その回のものとする
                for (MuseTurn o : museTurns) {
                    if (c.turn == 0 && o.texts.contains(c.text)) c.turn = o.id;
                }
                if (c.turn != 0) continue;
            }
            if (sure || t.texts.contains(c.text)
                    || !seenHashes.contains(hashFor(KIND_MUSE, hashTextOf(c.info)))) {
                c.turn = t.id;
            }
        }
    }

    /**
     * 会話の一番下の文を覚え、さかのぼって見ている間かを判断する。戻る
     * 途中で現れた、飛ばして見えなかった文も過去分とわかる。過去分と
     * 言える最後の位置を返す（-1=なし）。
     */
    private int trackMuseBottom(List<MuseItem> cur, boolean[] hit, List<MuseItem> prev,
                                int[] at, int first, int dir, long now) {
        int lowest = -1, known = -1;
        for (int i = 0; i < cur.size(); i++) {
            MuseItem c = cur.get(i);
            if (c.ui) continue;
            lowest = i;
            if (museBottom != null && (c.key == museBottom.key && hit[i]
                    || (c.own == museBottom.own && c.text.length() >= 10
                            && c.turn == museBottom.turn && museGrown(museBottom.text, c.text))
                    || (museBack && museSameSpot(cur, i)))) {
                known = i;
            }
        }
        boolean back = museBack && now - museBackAtMs <= 10 * 60_000;
        if (known < 0 && museBottom != null && !back) {
            back = first >= 0 ? museMoved(cur.get(first), prev.get(at[first])) > 0 : dir < 0;
            museBack = back;
            museBackAtMs = now;
            if (!back) setMuseBottom(cur, lowest);
            return back && dir < 0 && first < 0 ? lowest : -1;
        }
        MuseTurn newest = museTurns.peekFirst(); // さかのぼった後に送信したか
        boolean sent = newest != null && newest.id > museBackAtMs
                && cur.get(lowest).turn == newest.id;
        boolean atEnd = lastScrollAtBottom && now - lastScrollAtMs <= MUSE_SEND_WINDOW_MS && dir >= 0;
        if (known < 0 && back && lastScrollAtMs < museItemsAtMs && first >= 0) {
            // スクロールしていないのに、見えていた文の下に増えた文は新しい
            int end = lowest;
            while (end >= 0 && (!hit[end] || cur.get(end).ui)) end--;
            if (end >= 0 && end < lowest && museNear(prev, at[end], 1) == null
                    && Math.abs(museMoved(cur.get(end), prev.get(at[end]))) <= 30) known = end;
        }
        if (known < 0 && back && !sent && !atEnd) return lowest;
        museBack = false;
        setMuseBottom(cur, lowest);
        return back ? known : -1;
    }

    private void setMuseBottom(List<MuseItem> cur, int i) {
        museBottom = cur.get(i);
        MuseItem up = museNear(cur, i, -1);
        MuseItem upper = up == null ? null : museNear(cur, cur.indexOf(up), -1);
        museBottomUp = up == null ? "" : up.text;
        museBottomUpper = upper == null ? "" : upper.text;
    }

    /** 画面が動いた量。2つ以上の文が同じだけ動いたときだけわかる（0=不明）。 */
    private static int museShift(List<MuseItem> cur, int[] at, List<MuseItem> prev) {
        int shift = 0, count = 0;
        for (int i = 0; i < cur.size(); i++) {
            if (at[i] < 0 || cur.get(i).ui) continue;
            int m = cur.get(i).top - prev.get(at[i]).top;
            if (cur.get(i).bottom - prev.get(at[i]).bottom != m) continue; // 端で切れている
            if (count++ > 0 && Math.abs(m - shift) > 4) return 0;
            shift = m;
        }
        return count >= 2 && Math.abs(shift) > 30 ? shift : 0;
    }

    /** i番目の文から上へたどり、同じ回で前に見た並びと食い違うか。 */
    private boolean museOrderDiffers(List<MuseItem> cur, int i) {
        MuseTurn t = museTurn(cur.get(i).turn);
        while (t != null && !cur.get(i).own) {
            String want = t.before.get(cur.get(i).text);
            MuseItem up = museNear(cur, i, -1);
            if (want == null || want.isEmpty() || up == null) return false;
            if (!museGrown(want, up.text) && !museGrown(up.text, want)) return true;
            i = cur.indexOf(up);
        }
        return false;
    }

    /** 前に一番下だった文の場所へ戻ったか。上の2つの文も確かめる。 */
    private boolean museSameSpot(List<MuseItem> cur, int i) {
        MuseItem c = cur.get(i), up = museNear(cur, i, -1);
        // 送信していないのに下に自分の発言があれば、昔の同じ返事
        for (int k = i + 1; k < cur.size(); k++) if (cur.get(k).own) return false;
        if (c.own != museBottom.own || up == null || !up.text.equals(museBottomUp)
                || !museGrown(museBottom.text, c.text)) return false;
        if (c.text.length() >= 10 || up.text.length() >= 20) return true;
        MuseItem upper = museNear(cur, cur.indexOf(up), -1);
        return upper != null && upper.text.equals(museBottomUpper)
                && c.text.length() + up.text.length() + upper.text.length() >= 10;
    }

    private MuseTurn museTurn(long id) {
        for (MuseTurn t : museTurns) if (id != 0 && t.id == id) return t;
        return null;
    }

    private static MuseItem museNear(List<MuseItem> items, int i, int step) {
        for (int k = i + step; k >= 0 && k < items.size(); k += step) {
            if (!items.get(k).ui) return items.get(k);
        }
        return null;
    }

    /** 書き足された文か（作業の経過表示などの短い文は、同じ文だけを同じとみなす）。 */
    private static boolean museGrown(String before, String after) {
        return after.equals(before) || after.startsWith(before)
                || (after.length() >= 10 && before.length() - after.length() <= 3
                        && before.startsWith(after));
    }

    private static boolean museSameText(String a, String b) {
        return a.replaceAll("\\s", "").equals(b.replaceAll("\\s", ""));
    }

    /**
     * 今回の各文が前回のどの文かを返す（-1=前回は見えていなかった）。
     * 並び順を保ったまま、重なりが最も大きくなる対応を選ぶ。同じ文が
     * 続くときは、上へのスクロール中なら下の文、それ以外は上の文とみなす。
     */
    private static int[] alignMuse(List<MuseItem> cur, List<MuseItem> prev, boolean up,
                                   Integer moved) {
        int n = cur.size(), m = prev.size();
        int[] at = new int[n];
        java.util.Arrays.fill(at, -1);
        int tail = m - 1;
        while (tail > 0 && prev.get(tail).ui) tail--;
        int[][] best = new int[n + 1][m + 1];
        int[][] pair = new int[n + 1][m + 1]; // i と j を対応させたときの値
        for (int i = n - 1; i >= 0; i--) {
            for (int j = m - 1; j >= 0; j--) {
                MuseItem c = cur.get(up ? n - 1 - i : i), p = prev.get(up ? m - 1 - j : j);
                int w = museMatch(c, p, (up ? m - 1 - j : j) == tail);
                if (moved != null && Math.min(Math.abs(c.top - p.top - moved),
                        Math.abs(c.bottom - p.bottom - moved)) > 30) w = 0;
                // 隣どうしで続けて一致するほうを選ぶ
                if (w > 0) pair[i][j] = w + Math.max(best[i + 1][j + 1],
                        pair[i + 1][j + 1] > 0 ? pair[i + 1][j + 1] + 5 : 0);
                best[i][j] = Math.max(pair[i][j], Math.max(best[i + 1][j], best[i][j + 1]));
            }
        }
        boolean next = false;
        for (int i = 0, j = 0; i < n && j < m; ) {
            if (pair[i][j] > 0 && (next || pair[i][j] == best[i][j])) {
                at[up ? n - 1 - i : i] = up ? m - 1 - j : j;
                next = pair[i + 1][j + 1] > 0
                        && pair[i + 1][j + 1] + 5 >= best[i + 1][j + 1];
                i++;
                j++;
            } else if (best[i][j] == best[i][j + 1]) {
                j++;
            } else {
                i++;
            }
        }
        return at;
    }

    /**
     * 突き合わせが位置とも合っているか。前と同じ文の返事がもう一度届いて
     * 画面が飛んだときは、文だけなら前の返事と一致してしまう。スクロールと
     * 逆向きに動いているか、画面内に残るはずの自分の発言が無ければ別物。
     */
    private boolean museAligned(List<MuseItem> cur, int[] at, List<MuseItem> prev,
                                int dir, boolean loose) {
        int first = -1, last = -1, top = Integer.MAX_VALUE, bottom = Integer.MIN_VALUE;
        boolean own = false; // 自分の発言まで一致しているか
        for (int i = 0; i < cur.size(); i++) {
            MuseItem c = cur.get(i);
            if (c.ui) continue;
            if (c.bottom - c.top > 1) { // 1=画面の外の文
                top = Math.min(top, c.top);
                bottom = Math.max(bottom, c.bottom);
            }
            if (at[i] < 0) continue;
            own |= c.own;
            if (first < 0) first = i;
            last = i;
        }
        if (first < 0) return true;
        int up = museMoved(cur.get(first), prev.get(at[first]));
        int down = museMoved(cur.get(last), prev.get(at[last]));
        if (!(own && loose) && up * dir > 0 && down * dir > 0
                && Math.min(Math.abs(up), Math.abs(down)) > museScreenWidth * 0.1f) {
            return false;
        }
        MuseItem tail = null;
        for (MuseItem p : prev) if (!p.ui) tail = p;
        MuseTurn newest = museTurns.peekFirst();
        if (!own && newest != null && newest.texts.isEmpty() && tail.own && tail.turn == newest.id
                && lastScrollAtMs >= museItemsAtMs && dir >= 0
                && down > (bottom - top) * 0.4f) {
            // 送信して返事を待っている間に、その発言が消えるほど飛んだ
            return false;
        }
        // 一致した文にはさまれた長い文が別の文に入れ替わっていたり、自分の
        // 発言が消えていたりしたら、別の場所
        boolean[] used = new boolean[prev.size()];
        for (int j : at) if (j >= 0) used[j] = true;
        for (int i = first, before = first; i <= last; i++) {
            if (at[i] < 0 || cur.get(i).ui) continue;
            boolean was = false, is = false;
            // 自分の発言どうしにはさまれた返事は、短くても入れ替わらない
            int least = cur.get(i).own && cur.get(before).own ? 5 : 20;
            for (int j = at[before] + 1; j < at[i]; j++) {
                if (prev.get(j).own) return false;
                was |= !used[j] && prev.get(j).text.length() >= least;
            }
            for (int k = before + 1; k < i; k++) {
                // 会話の途中に自分の発言が増えることはない
                if (cur.get(k).own) return false;
                is |= at[k] < 0 && cur.get(k).text.length() >= least;
            }
            if (was && is) return false;
            before = i;
        }
        // 動いた後も画面内に残るはずの文が無ければ別物（書きかけの最後の
        // 文は、書き終わりに表示が変わることがあるので除く）
        if (dir >= 0) bottom = Math.max(bottom, lineInputTop);
        // 送信していないのに一致した文より下に知らない自分の発言があれば、
        // 前回の最後の文も残っていなければならない
        boolean weak = true; // 一致したのが自分の発言だけか
        int edge = top;      // 枠の外の短い文字も含めた上端
        for (MuseItem c : cur) if (c.bottom - c.top > 1) edge = Math.min(edge, c.top);
        for (int i = first; i <= last; i++) weak &= at[i] < 0 || cur.get(i).ui || cur.get(i).own;
        boolean later = false;
        for (int i = last + 1; i < cur.size(); i++) later |= cur.get(i).own;
        later &= lastMuseScanAtMs - museSendAtMs > MUSE_SEND_WINDOW_MS;
        for (int j = 0; j < prev.size(); j++) {
            MuseItem p = prev.get(j);
            if (p.ui && weak && p.text.length() >= 5
                    && (j < at[first] ? dir == 0 && p.top + up >= edge && p.bottom + up <= bottom
                            : j > at[last] && later
                                    && p.top + down >= top && p.bottom + down <= bottom)) {
                boolean found = false;
                for (MuseItem c : cur) found |= c.text.equals(p.text);
                if (!found) return false;
            }
            if (p.ui || (j >= at[first] && j <= at[last]) || p.bottom - p.top <= 1
                    || !(p.own || (p.text.length() >= 20 && (p != tail || later)))) continue;
            int y = j < at[first] ? up : down;
            if (p.top + y >= top && p.bottom + y <= bottom) return false;
        }
        return true;
    }

    private static int museMatch(MuseItem c, MuseItem p, boolean tail) {
        if (c.own != p.own || c.ui != p.ui) return 0;
        if (c.text.equals(p.text)) return c.ui ? 1 : 40 + Math.min(c.text.length(), 60);
        // 書き足されている途中の文は、一番下の1つだけ
        return tail && !c.own && !c.ui && museGrown(p.text, c.text) ? 20 : 0;
    }

    /** 会話の中での並び順を付ける。前回と同じ文は同じ値を引き継ぐ。 */
    private void setMuseKeys(List<MuseItem> cur, int[] at, List<MuseItem> prev, int dir) {
        final int step = 1000;
        int n = cur.size();
        int low = 0, high = 0;
        for (MuseItem p : prev) {
            low = Math.min(low, p.key);
            high = Math.max(high, p.key);
        }
        for (int i = 0; i < n; ) {
            if (at[i] >= 0) {
                cur.get(i).key = prev.get(at[i]).key;
                i++;
                continue;
            }
            int to = i;
            while (to < n && at[to] < 0) to++;
            int count = to - i;
            for (int k = 0; k < count; k++) {
                int key;
                if (i > 0 && to < n) {
                    long a = cur.get(i - 1).key, b = prev.get(at[to]).key;
                    key = (int) (a + (b - a) * (k + 1) / (count + 1));
                } else if (to < n) {
                    key = prev.get(at[to]).key - step * (count - k);
                } else if (i > 0) {
                    key = cur.get(i - 1).key + step * (k + 1);
                } else {
                    key = dir < 0 ? low - step * (count - k) : high + step * (k + 1);
                }
                cur.get(i + k).key = key;
            }
            i = to;
        }
    }

    /**
     * 前回見えていて、今回スクロールで画面の外へ出た文を覚える。その場で
     * 別の文に置き換わったもの（作業の経過表示等）は含めない。
     */
    private void markMuseGone(List<MuseItem> cur, int[] at, List<MuseItem> prev,
                              int first, int last, long now) {
        if (now - museItemsAtMs > MUSE_SEND_WINDOW_MS) return;
        if (first < 0) {
            if (now - lastScrollAtMs <= 1000) museGone.addAll(prev);
            return;
        }
        int top = Integer.MAX_VALUE, bottom = Integer.MIN_VALUE;
        for (MuseItem c : cur) {
            if (c.ui || c.bottom - c.top <= 1) continue; // 1=画面の外の文
            top = Math.min(top, c.top);
            bottom = Math.max(bottom, c.bottom);
        }
        for (int j = 0; j < prev.size(); j++) {
            MuseItem p = prev.get(j);
            if (p.ui || p.own) continue;
            if (j < at[first]) {
                if (p.bottom + museMoved(cur.get(first), prev.get(at[first])) <= top + 4) museGone.add(p);
            } else if (j > at[last]) {
                if (p.top + museMoved(cur.get(last), prev.get(at[last])) >= bottom - 4) museGone.add(p);
            }
        }
    }

    /** 同じ文が画面上で動いた量。端で切れているほうの値は使わない。 */
    private static int museMoved(MuseItem c, MuseItem p) {
        int a = c.top - p.top, b = c.bottom - p.bottom;
        return Math.abs(a) >= Math.abs(b) ? a : b;
    }

    /**
     * 読む前に画面の外へ出た返事を読む。書き終わりを待っている間に
     * スクロールされると、そのままでは読まれずに消えてしまう。
     */
    private void readMuseGone(List<ReadyBlock> ready, long now) {
        for (MuseItem p : museGone) {
            // さかのぼって通り過ぎた昔の文は読まない
            if (p.turn == 0 && !p.fresh) continue;
            String hash = hashFor(KIND_MUSE, hashTextOf(p.info));
            PendingBlock pb = pendingBlocks.get(hash);
            ShortTrack track = museShortTracks.get(hash);
            if (seenHashes.contains(hash) || (pb != null && pb.lastSeenMs == now)
                    || (pb == null && (track == null || !p.info.museInReply
                            || !museHeadingReady(p.text)))) continue;
            ReadyBlock rb = new ReadyBlock();
            // 書きかけのURLの頭は読まない
            rb.text = cleanForReading(p.text)
                    .replaceAll("(?i)(?<![a-z])htt?p?s?:?/?/?$", "").trim();
            if (rb.text.length() < 2) continue;
            rb.museCtx = p.info.museCtx;
            rb.museTurn = p.turn;
            rb.kind = KIND_MUSE;
            rb.batch = assignBatch(KIND_MUSE, now);
            rb.top = p.key;
            rb.firstSeenMs = pb != null ? pb.firstSeenMs : track.first;
            ready.add(rb);
            markSeen(hash);
            if (p.info.museBase != null) markSeen(hashFor(KIND_MUSE, p.info.museBase));
            pendingBlocks.remove(hash);
            museShortTracks.remove(hash);
        }
        museGone.clear();
    }

    /**
     * 送信者名表示と入力欄より下のブロックを発言候補から外す。
     * - 本文が覚えた送信者名と完全一致するブロックは、メディア以外
     *   なら外す。診断には名前自体を残さず「送信者名として除外
     *   （N字）」を同じ名前につき1回だけ残す。
     * - 入力欄（lineInputTop）が見えているとき、縦中心が入力欄上端
     *   以上のブロックは下部ボタン名等として外す（文言一覧では
     *   除外しない。Buttonクラス除外は従来どおり併用）。
     */
    private void filterLineSenderNamesAndInputArea(
            LinkedHashMap<String, BlockInfo> blocks,
            String pkg, boolean periodic, int screenWidth, int screenHeight) {
        lineNamesNow.clear();
        Rect bar = null; // 新着の帯。名前と本文が別の部品のこともある
        for (BlockInfo b : blocks.values()) {
            if (isLinePreviewBar(b, screenWidth, screenHeight)) bar = b.bounds;
        }
        Iterator<Map.Entry<String, BlockInfo>> it =
                blocks.entrySet().iterator();
        while (it.hasNext()) {
            BlockInfo b = it.next().getValue();
            if (bar != null && b.mediaLabel == null && b.bounds != null && !b.card
                    && Math.abs(b.bounds.top - bar.top) <= screenHeight * 0.006f
                    && Math.abs(b.bounds.bottom - bar.bottom) <= screenHeight * 0.006f) {
                it.remove();
                if (lineButtonDiagSeen.add("新着の帯")) {
                    diag(pkg, periodic ? "periodic" : "scan",
                            "入力欄の上の新着表示として除外", null);
                }
                continue;
            }
            boolean label = isLineNameLabel(b, screenWidth, screenHeight);
            if (b.mediaLabel == null && !b.card
                    && (label || lineSenderNames.contains(b.text.trim()))) {
                it.remove();
                // 返信の引用の中にある名前は、発言者ではない
                if (b.bounds != null && b.bounds.left < screenWidth * 0.16f) {
                    lineNamesNow.add(new LineName(b.text.trim(), b.bounds.top));
                }
                String diagKey = hashOf(b.text.trim());
                if (lineSenderNameDiagSeen.add(diagKey)) {
                    while (lineSenderNameDiagSeen.size() > 500) {
                        Iterator<String> dit =
                                lineSenderNameDiagSeen.iterator();
                        dit.next();
                        dit.remove();
                    }
                    diag(pkg, periodic ? "periodic" : "scan",
                            "送信者名として除外（" + b.text.trim().length()
                                    + "字）", null);
                }
                continue;
            }
            if (lineInputTop > 0 && b.bounds != null
                    && (b.bounds.top + b.bounds.bottom) / 2 >= lineInputTop) {
                it.remove();
            }
        }
    }

    /**
     * 上を見ている間に新着があると入力欄のすぐ上に出る、「名前:本文」の
     * 1行表示か。一番新しい発言の予告なので、読むと順番が崩れる。発言の
     * 吹き出しはアイコンの分だけ右にあるので、左端の位置で見分ける。
     */
    private boolean isLinePreviewBar(BlockInfo b, int screenWidth, int screenHeight) {
        int lineInputTop = this.lineInputTop > 0 ? this.lineInputTop : lineInputTopBefore;
        return lineInputTop > 0 && b.mediaLabel == null && b.bounds != null
                && !b.plainText.isEmpty()
                && b.bounds.left < screenWidth * 0.09f
                && b.bounds.bottom <= lineInputTop + screenHeight * 0.01f
                && b.bounds.bottom >= lineInputTop - screenHeight * 0.08f
                && b.bounds.height() <= screenHeight * 0.07f;
    }

    /**
     * グループの吹き出しの上に出る発言者名か。実機では名前の左端が画面幅の
     * 0.11、本文は0.14以上にあり、名前は本文より文字が小さい。
     */
    private static boolean isLineNameLabel(BlockInfo b, int screenWidth, int screenHeight) {
        return b.mediaLabel == null && b.bounds != null && !b.plainText.isEmpty()
                && b.text.length() <= 40
                && b.bounds.left >= screenWidth * 0.09f
                && b.bounds.left < screenWidth * 0.128f
                && b.bounds.height() <= screenHeight * 0.025f;
    }

    /**
     * 各発言に発言者名を付ける。名前は同じ人の続く発言の一番上にだけ出る
     * ので、すぐ上の名前を引き継ぐ。自分の発言をはさんだら引き継がない。
     */
    private void setLineSpeakers(List<BlockInfo> kept, int screenWidth) {
        if (lineNamesNow.isEmpty()) return;
        for (BlockInfo b : kept) {
            if (b.bounds == null || isOwnMessage(b, screenWidth, KIND_LINE)) continue;
            LineName near = null;
            for (LineName n : lineNamesNow) {
                if (n.top <= b.bounds.top && (near == null || n.top > near.top)) near = n;
            }
            if (near == null) continue;
            boolean own = false;
            for (BlockInfo o : kept) {
                own |= o.bounds != null && o.bounds.top > near.top
                        && o.bounds.top < b.bounds.top
                        && isOwnMessage(o, screenWidth, KIND_LINE);
            }
            if (!own) b.speaker = speakableName(LineSpeech.of(near.name));
        }
    }

    /** 名前から絵文字や記号を除き、読める形にする。 */
    static String speakableName(String name) {
        String s = name.replaceAll("[^\\p{L}\\p{N}ー々〆 ]", " ").replaceAll(" +", " ").trim();
        return s.length() > 20 ? s.substring(0, 20) : s;
    }

    /** LINEの発言らしいブロックか（末尾・過去閲覧の判定用。UI文言除く）。 */
    private boolean isGenuineLineMessage(BlockInfo b) {
        if (b == null || b.bounds == null || b.quotePreview
                || b.combinedParent) {
            return false;
        }
        if (b.mediaLabel != null) return true;
        String clean = cleanLineForReading(b.text);
        return clean.length() >= 2 && lineUiReason(clean) == null;
    }

    /** これまでに見た一番下の位置を覚える（さかのぼって見ている間は除く）。 */
    private void noteLineTail(List<BlockInfo> kept) {
        for (BlockInfo b : kept) {
            if (b.line == null || !isGenuineLineMessage(b)) continue;
            if (lineTailKey == Integer.MAX_VALUE || b.line.key > lineTailKey) {
                lineTailKey = b.line.key;
            }
        }
    }

    /** 覚えた末尾の発言か、それより下の発言が、今の画面に見えているか。 */
    private boolean lineTailVisible(List<BlockInfo> kept) {
        for (BlockInfo b : kept) {
            if (b.line != null && b.line.key >= lineTailKey) return true;
        }
        return false;
    }

    /**
     * LINEのテキストなしメディア（画像/スタンプ/動画/ファイル等）を判定し、
     * {読み上げラベル, 判定根拠} を返す。メディアでなければ null。
     * 実機のノード構造は未確認のため、contentDescription・viewId・
     * クラス名のパターンを広めに拾いつつ、バブルサイズに近い大きさの
     * ノードだけを対象にしてアイコン・アバター等の誤検出を避ける。
     * 本文テキストがあるノード（キャプション付き等）は対象外。
     */
    private String[] detectLineMedia(AccessibilityNodeInfo node, String text,
                                     String desc, Rect bounds) {
        // 本文らしいテキストがある場合は通常メッセージとして読む。
        // ラベルそのもの（「写真」等）だけのテキストはメディア扱い可。
        if (text.length() > 12) return null;
        String className = node.getClassName() != null
                ? node.getClassName().toString() : "";
        String viewId = "";
        try {
            String vid = node.getViewIdResourceName();
            if (vid != null) viewId = vid;
        } catch (Exception ignored) {
        }
        String hay = (desc + " " + viewId).toLowerCase(Locale.ROOT);
        // 通話系はメディアメッセージではない
        if (hay.contains("通話") || hay.contains("call")) return null;
        // 送信者アイコン等のプロフィール画像はメディアではない
        if (desc.contains("プロフィール") || desc.contains("アイコン")
                || hay.contains("profile")) return null;

        String label = null;
        String reason = null;
        // 説明文が長い文（本文が説明文に入っている等）の場合は
        // キーワード誤検出を避けるため、短い説明文か送信通知形だけ拾う。
        boolean descUsable = desc.length() <= 30
                || desc.contains("を送信しました") || desc.contains("が送信");
        String[][] patterns = {
                {"スタンプ", "stamp", "sticker", "スタンプ"},
                {"ボイスメッセージ", "voice_message", "voicemessage",
                        "ボイスメッセージ", "音声メッセージ"},
                {"動画", "video", "movie", "動画"},
                {"位置情報", "location", "位置情報"},
                {"ファイル", "file", "ファイル"},
                {"連絡先", "contact", "連絡先"},
                {"画像", "photo", "image", "picture", "写真", "画像"},
        };
        for (String[] p : patterns) {
            for (int i = 1; i < p.length; i++) {
                String kw = p[i];
                boolean inViewId = viewId.toLowerCase(Locale.ROOT).contains(kw);
                boolean inDesc = descUsable
                        && desc.toLowerCase(Locale.ROOT).contains(kw);
                if (inViewId || inDesc) {
                    label = p[0];
                    reason = (inViewId ? "viewId:" : "説明文:")
                            + (inViewId ? viewId : desc);
                    break;
                }
            }
            if (label != null) break;
        }
        boolean keywordHit = label != null;
        if (label == null) {
            // 説明文なしの大きなImageViewは画像バブルとみなす
            // （スタンプは説明文/viewIdで拾える前提。拾えなければ画像と読む）。
            boolean imageClass = className.endsWith("ImageView")
                    || className.endsWith("ImageButton");
            if (!imageClass || !text.isEmpty() || desc.length() > 12) return null;
            label = "画像";
            reason = "クラス:" + className
                    + (desc.isEmpty() ? "" : " 説明文:" + desc);
        }
        if (!isMediaBubbleSize(bounds, keywordHit)) return null;
        return new String[]{label, reason};
    }

    /**
     * メディアバブルらしい大きさか。画面比で判定し、アイコン・
     * アバター（小さい）、背景・全画面表示（大きすぎる）を除く。
     * キーワード判定済みのものは少し緩める（ボイス/ファイルの
     * 横長で低いバブル等）。
     */
    private boolean isMediaBubbleSize(Rect bounds, boolean keywordHit) {
        if (bounds == null || bounds.width() <= 0 || bounds.height() <= 0) {
            return false;
        }
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        if (sw <= 0 || sh <= 0) return false;
        float w = (float) bounds.width() / sw;
        float h = (float) bounds.height() / sh;
        float left = (float) bounds.left / sw;
        float right = (float) bounds.right / sw;
        float top = (float) bounds.top / sh;
        float minW = keywordHit ? 0.12f : 0.16f;
        float minH = keywordHit ? 0.035f : 0.05f;
        return w >= minW && w <= 0.88f
                && h >= minH && h <= 0.60f
                && left >= 0.06f && right <= 0.995f
                && top >= 0.03f;
    }

    /** メディアの既読署名。説明文・大きさ・左位置で区別する。 */
    private String mediaSignature(String label, String desc,
                                  AccessibilityNodeInfo node, Rect bounds) {
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        int wBucket = sw > 0 ? Math.round(20f * bounds.width() / sw) : 0;
        int hBucket = sh > 0 ? Math.round(20f * bounds.height() / sh) : 0;
        int lBucket = sw > 0 ? Math.round(10f * bounds.left / sw) : 0;
        String viewId = "";
        try {
            String vid = node.getViewIdResourceName();
            if (vid != null) viewId = vid;
        } catch (Exception ignored) {
        }
        return "MEDIA\n" + label + "\n" + desc + "\n" + viewId
                + "\n" + wBucket + "x" + hBucket + "L" + lBucket;
    }

    private int leftOf(BlockInfo info) {
        return info.bounds != null ? info.bounds.left : Integer.MAX_VALUE;
    }

    /**
     * 自分の発言か。送信者ヒントが明確ならそれを優先し、なければ
     * 画面上の位置（右寄せバブル）で判定する。位置が取れない場合は
     * 除外しない（返信の読み漏らしを避けるため）。
     */
    private boolean isOwnMessage(BlockInfo info, int screenWidth, String kind) {
        if (info.lineOwn) return true;
        String hint = info.hint.toLowerCase(Locale.ROOT);
        if (hint.contains("you sent") || hint.contains("your message")
                || hint.contains("あなたが送信") || hint.contains("自分のメッセージ")) {
            return true;
        }
        if (screenWidth <= 0) return false;
        // テキストノード自体に加え、祖先（親バブル）の bounds も見る。
        // 全幅コンテナは L≈0・中心≈0.5 で条件を満たさないため誤判定しない。
        if (matchesOwnBounds(info.bounds, screenWidth, kind)) {
            info.ownBounds = info.bounds;
            return true;
        }
        for (Rect r : info.ancestorBounds) {
            if (matchesOwnBounds(r, screenWidth, kind)) {
                info.ownBounds = r;
                return true;
            }
        }
        return false;
    }

    private boolean matchesOwnBounds(Rect r, int screenWidth, String kind) {
        if (r == null || r.width() <= 0) return false;
        float left = (float) r.left / screenWidth;
        float right = (float) r.right / screenWidth;
        float center = (left + right) / 2f;
        if (KIND_LINE.equals(kind)) {
            // LINEの自分のバブルは右端≈0.97、左端は長さで0.2〜0.6。
            // 相手のバブルは左端≈0.15・右端は最大でも0.85程度。
            // 実機未確認のため診断のL/R/Cで調整できるよう記録する。
            return left >= 0.18f && right >= 0.92f && center >= 0.58f;
        }
        return left >= OWN_LEFT_MIN && right >= OWN_RIGHT_MIN
                && center >= OWN_CENTER_MIN;
    }

    /** LINE用: 末尾の既読・時刻や日付区切りを取り除いて本文だけ残す。 */
    private String cleanLineForReading(String block) {
        String t = cleanForReading(LineCard.dropLinkName(block));
        t = t.replaceAll("\\s*既読\\s*$", "");
        t = t.replaceAll("\\s*(午前|午後)?\\s*[0-9]{1,2}:[0-9]{2}\\s*$", "");
        t = t.replaceAll("\\s*既読\\s*$", "");
        return t.trim();
    }

    /** LINEで画面に現れた本文を引用判定用に記録する（直近200件）。 */
    private void recordLineText(String text, long now, int top) {
        if (text == null || text.length() < 2) return;
        LineTextSeen seen = recentLineTexts.remove(text);
        if (seen == null) {
            seen = new LineTextSeen();
            seen.atMs = now;
            seen.scanSeq = currentLineScanSeq;
            seen.top = top;
        } else {
            // 初出時刻・スキャンは保持し、位置は最も上のものを残す。
            // 並びは最新側へ移して、使われている文が残るようにする。
            if (top < seen.top) seen.top = top;
        }
        recentLineTexts.put(text, seen);
        while (recentLineTexts.size() > 200) {
            Iterator<String> it = recentLineTexts.keySet().iterator();
            it.next();
            it.remove();
        }
    }

    private static String headOf(String s, int n) {
        if (s == null) return "";
        String flat = s.replaceAll("\\s+", " ").trim();
        return flat.substring(0, Math.min(n, flat.length()));
    }

    private void setQuoteDiag(String quote, String body, String reason) {
        lastQuoteDiag = "(" + reason + " 引用「" + headOf(quote, 20)
                + "」本文「" + headOf(body, 20) + "」)";
    }

    /** block の idx 以降と q の共通接頭辞長。 */
    private static int commonPrefixLen(String block, int idx, String q) {
        int max = Math.min(block.length() - idx, q.length());
        int i = 0;
        while (i < max && block.charAt(idx + i) == q.charAt(i)) i++;
        return i;
    }

    /**
     * block の idx 以降が q の前方にどれだけ近似一致するか、block側の
     * 消費文字数を返す。一致率8割以上で8字以上一致した最長を採用。
     * 空白と…は読み飛ばす（引用プレビューの短縮・改行差対策）。
     */
    private static int fuzzyPrefixLen(String block, int idx, String q) {
        int i = idx;
        int j = 0;
        int matches = 0;
        int best = 0;
        while (i < block.length() && j < q.length()) {
            char bc = block.charAt(i);
            char qc = q.charAt(j);
            if (bc == qc) {
                matches++;
                i++;
                j++;
            } else if (bc == ' ' || bc == '…') {
                i++;
                continue;
            } else if (qc == ' ' || qc == '…') {
                j++;
                continue;
            } else {
                i++;
                j++;
            }
            if (j >= 8 && matches * 5 >= j * 4) {
                // q の大半を消費したか、引用の切れ目らしい位置なら候補
                if (j >= q.length() * 7 / 10
                        || i >= block.length()
                        || block.charAt(i) == '…'
                        || block.charAt(i) == ' ') {
                    best = i - idx;
                }
            }
        }
        return best;
    }

    /** 既出として引用判定に使ってよい記録か（自分自身の誤認防止）。 */
    private boolean lineTextEligible(LineTextSeen seen, BlockInfo info) {
        if (seen.scanSeq < currentLineScanSeq) return true;
        // 同一スキャンでも、対象ブロックより上にある元メッセージは
        // 既出として使ってよい。
        return info.bounds != null && seen.top < info.bounds.top - 4;
    }

    /**
     * 既出文 q が block の先頭付近にある引用らしい場合に
     * {引用部分, 残りの本文, 引用の終了位置} を返す。返信の目印
     * （hasMarker）が無ければ常に null（普通の文を削らない）。
     */
    static String[] quoteStripCandidate(String block, String q,
                                        boolean hasMarker) {
        if (!hasMarker || q.length() < 4 || q.equals(block)) return null;
        int maxIdx = Math.min(40, block.length() - 2);
        for (int idx = 0; idx <= maxIdx; idx++) {
            int end = -1;
            int common = commonPrefixLen(block, idx, q);
            if (common == q.length()) {
                end = idx + common; // 完全一致
            } else if (common >= 6
                    && (idx + common >= block.length()
                            || block.charAt(idx + common) == '…'
                            || common >= 12)) {
                end = idx + common; // 短縮表示された引用の前方一致
            } else {
                int fuzzy = fuzzyPrefixLen(block, idx, q);
                if (fuzzy >= 8) end = idx + fuzzy; // 近似一致
            }
            if (end <= 0 || end >= block.length()) continue;
            String rest = block.substring(end)
                    .replaceAll("^[\\s:：・…]+", "").trim();
            if (rest.length() < 1 || lineUiReason(rest) != null) continue;
            boolean hasLetter = false;
            for (int i = 0; i < rest.length(); i++) {
                if (Character.isLetterOrDigit(rest.charAt(i))) {
                    hasLetter = true;
                    break;
                }
            }
            if (!hasLetter) continue;
            return new String[]{block.substring(idx, end), rest,
                    String.valueOf(end)};
        }
        return null;
    }

    /**
     * LINEリプライの引用部分を除いた本文を返す。引用だけのブロック
     * （元メッセージのプレビュー単体）は null。
     * v0.6.3 の「既出文の完全一致包含」だけでは、短縮表示（末尾…）・
     * 送信者名付き結合・短い元メッセージの全文引用で剥がれなかった。
     * ここでは構造判定（markLineQuoteStructure）の結果を最優先し、
     * 次に既出文との前方一致・近似一致で剥がす。引用プレビュー単体は
     * 既出でなくても引用らしい特徴（構造・viewId・短縮＋返信ヒント・
     * 自ノードの返信説明文＋小さい表示）があれば除外に倒す。
     */
    private String stripLineQuote(String block, BlockInfo info, long now) {
        lastQuoteDiag = "";
        if (info.replySplit != null) return block; // 元の文はもう外してある
        if (info.quotePreview) {
            setQuoteDiag(block, "", "構造判定");
            return null;
        }
        if (info.quoteStrippedFrom != null) {
            setQuoteDiag(info.quoteStrippedFrom, block, "構造判定");
            return block;
        }
        // 返信の目印（構造判定は上で処理済み。ここでは viewId・返信
        // 説明文）が無いブロックは、前の発言と書き出しが似ていても
        // 削らない。普通の文の前半を引用と誤判定して消すため。
        boolean hasMarker = info.quoteHint || info.quoteViewId
                || info.ownQuoteHint || info.ownQuoteViewId;
        if (!hasMarker) return block;
        // 結合ブロック（送信者名＋引用＋返信本文）から引用を剥がす。
        // 最も長く剥がせる候補を選ぶ。
        String bestRest = null;
        String bestQuote = null;
        int bestEnd = -1;
        for (Map.Entry<String, LineTextSeen> e : recentLineTexts.entrySet()) {
            String q = e.getKey();
            if (q.length() < 4 || q.equals(block)) continue;
            if (!lineTextEligible(e.getValue(), info)) continue;
            String[] cand = quoteStripCandidate(block, q, hasMarker);
            if (cand == null) continue;
            int end = Integer.parseInt(cand[2]);
            if (end > bestEnd) {
                bestEnd = end;
                bestQuote = cand[0];
                bestRest = cand[1];
            }
        }
        if (bestRest != null) {
            setQuoteDiag(bestQuote, bestRest, "既出一致");
            return bestRest;
        }
        // 引用プレビュー単体らしいか
        boolean truncated = block.endsWith("…") || block.endsWith("...");
        String core = truncated
                ? block.replaceAll("(…|\\.\\.\\.)$", "").trim() : block;
        if (info.ownQuoteViewId) {
            setQuoteDiag(block, "", "viewId");
            return null;
        }
        if (truncated && (info.quoteHint || info.ownQuoteHint)) {
            setQuoteDiag(block, "", "短縮+返信ヒント");
            return null;
        }
        if (info.ownQuoteHint && info.bounds != null) {
            int sw = getResources().getDisplayMetrics().widthPixels;
            int sh = getResources().getDisplayMetrics().heightPixels;
            if (sh > 0 && sw > 0
                    && info.bounds.height() <= sh * 0.045f
                    && info.bounds.width() <= sw * 0.80f) {
                setQuoteDiag(block, "", "返信説明文+小表示");
                return null;
            }
        }
        if (core.length() >= 4 && (truncated || info.quoteHint
                || info.ownQuoteHint)) {
            for (Map.Entry<String, LineTextSeen> e
                    : recentLineTexts.entrySet()) {
                String q = e.getKey();
                if (!lineTextEligible(e.getValue(), info)) continue;
                // 全文引用（q と同長）も含める。v0.6.3 は q が core より
                // 長い場合だけだったため、短い元メッセージが漏れた。
                boolean known = q.equals(core) || q.contains(core)
                        || commonPrefixLen(core, 0, q)
                                >= Math.min(core.length(), q.length()) * 4 / 5
                                && commonPrefixLen(core, 0, q) >= 6
                        || fuzzyPrefixLen(core, 0, q) >= 8;
                if (known) {
                    setQuoteDiag(block, "", "既出一致");
                    return null;
                }
            }
        }
        return block;
    }

    private static final class QuotePair {
        BlockInfo upper;
        BlockInfo lower;
        Rect ancestor;
        boolean marked; // 「返信」等の目印があるか
    }

    /**
     * 包含除去前の生ブロックから、リプライバブルの構造（同一バブル内に
     * 上下に積まれた引用プレビュー＋返信本文）を特定する。
     * - 上ブロックに quotePreview を立て、単体では読まない。
     * - 結合ブロック（引用＋本文を含む親）は本文だけに書き換える。
     * 通常バブルはテキストが1つだけなので、バブル幅の共通祖先内に
     * 縦積みテキストが2つあること自体が強い手がかりになる。送信者名＋
     * 本文の組でも上（名前）が除外されるだけで本文は読める。
     */
    private void markLineQuoteStructure(
            LinkedHashMap<String, BlockInfo> blocks) {
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        if (sw <= 0 || sh <= 0) return;
        List<BlockInfo> cands = new ArrayList<>();
        for (BlockInfo b : blocks.values()) {
            if (b.mediaLabel != null || b.bounds == null || b.card) continue;
            String clean = cleanLineForReading(b.text);
            if (clean.length() >= 2 && lineUiReason(clean) == null) {
                cands.add(b);
            }
        }
        // 子ブロックを複数含む結合ブロックを先に印付けする
        for (BlockInfo b : cands) {
            int contained = 0;
            for (BlockInfo c : cands) {
                if (c != b && b.text.length() > c.text.length() + 2
                        && b.text.contains(c.text)) {
                    contained++;
                }
            }
            if (contained >= 2) b.combinedParent = true;
        }
        List<QuotePair> pairs = new ArrayList<>();
        for (BlockInfo upper : cands) {
            if (upper.combinedParent) continue;
            for (BlockInfo lower : cands) {
                if (lower == upper || lower.combinedParent) continue;
                Rect ub = upper.bounds;
                Rect lb = lower.bounds;
                int gap = lb.top - ub.bottom;
                if (gap < -sh * 0.01f || gap > sh * 0.05f) continue;
                int overlap = Math.min(ub.right, lb.right)
                        - Math.max(ub.left, lb.left);
                // 自分のリプライは本文が右寄せで重なりが小さいことが
                // あるため、返信ヒントがある場合は緩める。
                float overlapMin = (upper.quoteHint || upper.quoteViewId
                        || upper.ownQuoteHint) ? 0.25f : 0.5f;
                if (overlap < Math.min(ub.width(), lb.width())
                        * overlapMin) {
                    continue;
                }
                // URL本文＋リンクプレビューの組を引用と誤認しない
                if (upper.text.contains("http")
                        || lower.text.contains("http")) continue;
                Rect ancestor = null;
                for (Rect r : upper.ancestorBounds) {
                    if (r.width() > sw * 0.92f || r.left < sw * 0.03f) {
                        continue;
                    }
                    if (r.top > ub.top + sh * 0.01f
                            || r.bottom < lb.bottom - sh * 0.01f
                            || r.left > Math.min(ub.left, lb.left) + sw * 0.02f
                            || r.right < Math.max(ub.right, lb.right)
                                    - sw * 0.02f) {
                        continue;
                    }
                    if (ub.top - r.top > sh * 0.04f
                            || r.bottom - lb.bottom > sh * 0.04f) {
                        continue; // バブルに対して上下の余白が大きすぎる
                    }
                    boolean shared = false;
                    for (Rect r2 : lower.ancestorBounds) {
                        if (r.equals(r2)) {
                            shared = true;
                            break;
                        }
                    }
                    if (shared) {
                        ancestor = r;
                        break;
                    }
                }
                if (ancestor == null) continue;
                boolean strong = upper.quoteHint || lower.quoteHint
                        || upper.quoteViewId || lower.quoteViewId
                        || upper.ownQuoteHint;
                int features = 0;
                if (ub.left >= lb.left + sw * 0.008f) features++; // 字下げ
                if (ub.height() <= lb.height() * 0.92f) features++; // 小さい字
                if (ub.width() <= lb.width() * 0.98f) features++;
                if (upper.text.endsWith("…")
                        || upper.text.endsWith("...")) features++;
                String upperClean = cleanLineForReading(upper.text);
                for (String q : recentLineTexts.keySet()) {
                    if (q.equals(upperClean) || q.contains(upperClean)
                            || commonPrefixLen(upperClean, 0, q) >= 8) {
                        features++; // 既出の文
                        break;
                    }
                }
                if (!strong && features < 2) continue;
                QuotePair pair = new QuotePair();
                pair.upper = upper;
                pair.lower = lower;
                pair.ancestor = ancestor;
                pair.marked = strong;
                pairs.add(pair);
            }
        }
        // 下の本文を先に確定する（名前＋引用＋本文の三段でも本文が残る）
        pairs.sort(Comparator.comparingInt(
                (QuotePair p) -> p.lower.bounds.top).reversed());
        for (QuotePair pair : pairs) {
            pair.upper.quotePreview = true;
            if (!pair.lower.quotePreview
                    && pair.lower.quoteStrippedFrom == null) {
                pair.lower.quoteStrippedFrom = pair.upper.text;
                if (pair.marked && pair.lower.replyTo == null) pair.lower.replyTo = "";
            }
            // 同じバブル内で本文より上にあるものは全て引用側
            for (BlockInfo c : cands) {
                if (c == pair.lower || c.combinedParent
                        || c.bounds == null) continue;
                if (c.bounds.bottom <= pair.lower.bounds.top + sh * 0.01f
                        && c.bounds.top >= pair.ancestor.top - sh * 0.01f
                        && c.bounds.left >= pair.ancestor.left - sw * 0.02f
                        && c.bounds.right <= pair.ancestor.right
                                + sw * 0.02f) {
                    c.quotePreview = true;
                }
            }
            // 結合ブロックは返信本文だけに書き換える
            for (BlockInfo b : blocks.values()) {
                if (b.combinedParent
                        && b.text.contains(pair.upper.text)
                        && b.text.contains(pair.lower.text)) {
                    b.text = pair.lower.text;
                    b.bounds = pair.lower.bounds;
                    b.fromContentDescription = pair.lower.fromContentDescription;
                    b.plainText = pair.lower.plainText;
                    b.quoteStrippedFrom = pair.upper.text;
                    b.replyTo = pair.lower.replyTo;
                }
            }
        }
    }

    /** 「リアクションのオプションを表示」のような、リアクション操作の説明文か。 */
    static boolean isLineReactionLabel(String s) {
        return s.trim().matches("リアクション((の|を).{1,20}|する|ボタン)?");
    }

    /** LINEのUI文言らしいブロックなら除外理由を返す。 */
    private static String lineUiReason(String block) {
        String t = block.trim();
        if (t.isEmpty()) return "空";
        if (t.startsWith("リアクションのオプション")) return "LINEリアクション操作";
        if (t.startsWith("ここから未読メッセージ")) return "LINE未読の区切り";
        // 既読・時刻・日付区切り
        if (t.matches("既読(\\s*[0-9]+)?")) return "LINE既読表示";
        if (t.matches("(午前|午後)?\\s*[0-9]{1,2}:[0-9]{2}")) return "LINE時刻";
        if (t.matches("[0-9]{4}年[0-9]{1,2}月[0-9]{1,2}日(\\s*[(（][月火水木金土日][)）])?")
                || t.matches("[0-9]{1,2}月[0-9]{1,2}日(\\s*[(（][月火水木金土日][)）])?")
                || t.equals("今日") || t.equals("昨日")) return "LINE日付区切り";
        // スタンプ・絵文字・記号のみ（文字・数字を含まない）
        boolean hasLetterOrDigit = false;
        for (int i = 0; i < t.length(); i++) {
            if (Character.isLetterOrDigit(t.charAt(i))) {
                hasLetterOrDigit = true;
                break;
            }
        }
        if (!hasLetterOrDigit) return "LINEスタンプ/絵文字のみ";
        // 入力欄・タブ・カード等の定型文言（ブロック全体が一致/短文）
        // 送信者アイコン等の説明文（「プロフィール」と読み上げる誤検出対策）
        if (t.matches("プロフィール(画像|写真)?")
                || t.matches(".{1,20}のプロフィール(画像|写真)?")
                || t.equals("アイコン") || t.equals("プロフィールアイコン")) {
            return "LINEプロフィール説明文";
        }
        String[] labels = {
                "メッセージを入力", "メッセージ", "スタンプ", "絵文字",
                "写真・動画", "アルバム", "ノート", "通話", "ビデオ通話",
                "音声通話", "グループ通話", "メンバー", "招待", "検索",
                "ホーム", "トーク", "ニュース", "ウォレット", "VOOM",
                "未読メッセージ", "ここから未読メッセージ",
                "通話が終了しました", "不在着信", "着信がありました"};
        for (String label : labels) {
            if (t.equals(label)) return "LINEカード/タブ文言";
        }
        if (t.length() <= 40 && !t.contains("。")
                && (t.contains("通話が終了") || t.contains("不在着信")
                        || t.contains("アルバムに写真を追加")
                        || t.contains("ノートを作成")
                        || t.contains("が参加しました")
                        || t.contains("が退出しました")
                        || t.contains("招待しました"))) {
            return "LINEカード文言";
        }
        return null;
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
        if (info.bounds == null) return false; // 位置不明は新着優先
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
            if (!pb.media
                    && (block.startsWith(pb.text) || pb.text.startsWith(block))) return true;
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

    /** 同じ本文のブロックが画面内にいくつあるか（別発言の判定用）。 */
    private int countPlainOccurrences(List<BlockInfo> kept, String kind,
                                      String plainHash) {
        int count = 0;
        for (BlockInfo b : kept) {
            if (b.mediaLabel == null
                    && hashFor(kind, hashTextOf(b)).equals(plainHash)) {
                count++;
            }
        }
        return count;
    }

    /**
     * LINEのトーク一覧画面らしいか。ヘッダー領域に見出し「トーク」が
     * あり、トーク画面の入力欄（「メッセージを入力」）が無い場合に
     * 一覧とみなす。トーク名が「トーク」のトークでは入力欄があるため
     * 一覧と誤判定しない。
     */
    private boolean isLineListScreen(List<BlockInfo> kept, int screenHeight) {
        if (screenHeight <= 0) return false;
        boolean headerTalk = false;
        for (BlockInfo b : kept) {
            String t = b.text.trim();
            if (t.equals("メッセージを入力")) return false;
            if (b.bounds != null
                    && b.bounds.top <= screenHeight * 0.09f
                    && b.bounds.bottom <= screenHeight * 0.14f
                    && t.equals("トーク")) {
                headerTalk = true;
            }
        }
        return headerTalk;
    }

    /** LINEヘッダー領域（トーク名判定に使う範囲）のブロックか。 */
    private boolean isLineHeaderBlock(BlockInfo b, int screenHeight) {
        return b != null && b.bounds != null && screenHeight > 0
                && b.bounds.top <= screenHeight * 0.09f
                && b.bounds.bottom <= screenHeight * 0.14f;
    }

    /**
     * トーク名判定の変化を記録する。判定が変わったときだけ診断用の
     * 保留情報を作り、既読登録件数が確定した時点で1行残す
     * （emitPendingTalkTitleDiag）。トーク名自体は残さない。
     */
    private void noteLineTalkTitleDetection(String talkTitle,
                                            BlockInfo titleBlock,
                                            int screenHeight) {
        boolean changed = !lineTalkTitleDetectionSeen
                || (talkTitle == null
                        ? lastDetectedLineTalkTitle != null
                        : !talkTitle.equals(lastDetectedLineTalkTitle));
        if (changed) {
            pendingTalkTitleDiag = true;
            pendingTalkTitleFound = talkTitle != null;
            pendingTalkTitleChars = talkTitle != null ? talkTitle.length() : 0;
            pendingTalkTitleTop = titleBlock != null && titleBlock.bounds != null
                    ? titleBlock.bounds.top : -1;
            pendingTalkTitleTopRatio = pendingTalkTitleTop >= 0 && screenHeight > 0
                    ? (float) pendingTalkTitleTop / screenHeight : -1f;
            pendingTalkTitleRelation = currentLineTalkTitle == null ? "初回"
                    : talkTitle != null
                            && talkTitle.equals(currentLineTalkTitle) ? "同じ"
                    : "別";
        }
        lastDetectedLineTalkTitle = talkTitle;
        lineTalkTitleDetectionSeen = true;
    }

    /** 保留中のトーク名判定変化を別枠診断に1行残す（無ければ何もしない）。 */
    private void emitPendingTalkTitleDiag(String pkg, int baselineOnlyCount,
                                          boolean hasDivider) {
        if (!pendingTalkTitleDiag) return;
        pendingTalkTitleDiag = false;
        String y = pendingTalkTitleTop >= 0
                ? pendingTalkTitleTop + String.format(Locale.US, "(%.2f)",
                        pendingTalkTitleTopRatio)
                : "なし";
        String time = new java.text.SimpleDateFormat("HH:mm:ss", Locale.US)
                .format(new java.util.Date());
        String line = time + " トーク名判定変化 取れた="
                + (pendingTalkTitleFound ? "あり" : "なし")
                + " 文字数=" + pendingTalkTitleChars
                + " 位置Y=" + y
                + " 前回=" + pendingTalkTitleRelation
                + " 既読登録のみ=" + baselineOnlyCount + "件"
                + " 未読区切り=" + (hasDivider ? "あり" : "なし");
        android.content.SharedPreferences prefs =
                getSharedPreferences(DIAG_PREFS, MODE_PRIVATE);
        String old = prefs.getString(DIAG_TALK_LOG_KEY, "");
        String[] lines = old.isEmpty() ? new String[0] : old.split("\n");
        StringBuilder log = new StringBuilder(line);
        for (int i = 0; i < lines.length && i < DIAG_TALK_MAX_LINES - 1; i++) {
            log.append('\n').append(lines[i]);
        }
        prefs.edit().putString(DIAG_TALK_LOG_KEY, log.toString()).apply();
        Log.i(TAG, "auto-diag-talk " + line);
    }

    /**
     * LINEの画面を読んでよい状態か。よければ null、まだなら理由。入力欄を一度も
     * 見ていない間（取れない端末など）は、判断の材料が無いので止めない。
     */
    private String lineNotReady(List<BlockInfo> kept, int screenHeight, long now) {
        boolean titled = detectLineTalkTitleBlock(kept, screenHeight) != null;
        if (titled) {
            lineUntitledSinceMs = 0;
        } else if (lineUntitledSinceMs == 0 || now - lastLineScanAtMs > 3000) {
            lineUntitledSinceMs = now;
        }
        if (!titled && currentLineTalkTitle != null && !lineAfterListScreen
                && now - lineUntitledSinceMs < LINE_TITLE_GONE_MS) {
            // 別のトークへ移る途中かもしれない。前のトークの続きとして読み
            // 始めると、名前が出たときに順番を付け直せない
            return "トーク名が消えた直後";
        }
        if (lineInputTop > 0) {
            lineInputSeenAtMs = now;
            lineInputTopBefore = lineInputTop;
            return null;
        }
        if (lineInputSeenAtMs == 0) return null;
        if (!titled) return "トークの画面ではない";
        return now - lineInputSeenAtMs < LINE_INPUT_GONE_MS ? "入力欄が消えた直後" : null;
    }

    /** 前に見ていたのとは別のトーク（初めて見るトークを含む）が出たか。 */
    private boolean isOtherLineTalk(String talkTitle) {
        if (talkTitle == null) return lineAfterListScreen;
        // トーク名だけ遅れて出たのなら、さっきから見ているトーク
        if (lineBaselineSettling && lineBaselineUntitled) return false;
        return !talkTitle.equals(currentLineTalkTitle);
    }

    private void startOtherLineTalk() {
        lineOrder.clear();
        lineTentative.clear();
        lineReadItems.clear();
        lineTailKey = Integer.MAX_VALUE;
        linePlacedFrom = -1;
        lineInputTopBefore = lineInputTop;
        lineTalkSinceMs = nowMs();
        lineTalkFromStart = lineFirstScanPending
                || baselinePendingKinds.contains(KIND_LINE);
        currentBatchKind = ""; // 前のトークの残りは、先に読み終える
        pendingBlocks.values().removeIf(pb -> KIND_LINE.equals(pb.kind));
    }

    /**
     * 今の画面の発言に、会話の中の位置と、未読の側かどうかを付ける。離れた所へ
     * 飛んだ直後で、上と下のどちらへ飛んだかまだわからないときは false。
     */
    private boolean placeLineBlocks(List<BlockInfo> kept, int dividerTop,
                                    int dividerBottom, long now) {
        List<BlockInfo> blocks = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        for (BlockInfo b : kept) {
            if (b.bounds == null) continue;
            blocks.add(b);
            String text = hashTextOf(b);
            texts.add(b.card && text.startsWith(LINE_CARD_MARK)
                    ? text.substring(LINE_CARD_MARK.length()) : text);
        }
        int[] tops = new int[blocks.size()];
        int[] bottoms = new int[blocks.size()];
        boolean[] cards = new boolean[blocks.size()];
        for (int i = 0; i < tops.length; i++) {
            tops[i] = blocks.get(i).bounds.top;
            bottoms[i] = blocks.get(i).bounds.bottom;
            cards[i] = blocks.get(i).card;
        }
        lineOrder.setCards(cards);
        if (dividerTop < 0 && !lineBaselineSettling && lineOrder.isApart(texts, tops, bottoms)) {
            // 返信の引用を押すと元の発言へ、「↓」を押すと一番下へ飛ぶ。画面の
            // 中身のほうが、スクロールの知らせより先に変わることがある。
            if (lineApartSinceMs == 0) lineApartSinceMs = now;
            boolean told = lastScrollToldAtMs >= lineApartSinceMs - LINE_JUMP_WAIT_MS;
            if (!told && now - lineApartSinceMs < LINE_JUMP_WAIT_MS) return false;
            // 前より上か、前の場所がわからず一番下でもないなら、昔の発言
            if (told && lastScrollFromIndex >= 0 && (linePlacedFrom >= 0
                    ? lastScrollFromIndex < linePlacedFrom : !lastScrollAtBottom)) {
                lineBrowsingPast = true;
            }
        }
        lineApartSinceMs = 0;
        // 共通の発言が無いほど大きく動いたとき、上へ動いたのかどうか。開いた
        // 直後は、一番下が映ってから未読の区切りへ飛ぶことがある。
        boolean upward = (dividerTop >= 0 && !lineTentative.isEmpty())
                || (linePlacedFrom >= 0 && lastScrollFromIndex >= 0
                        ? lastScrollFromIndex < linePlacedFrom
                        : lastScrollDirection < 0);
        linePlacedFrom = lastScrollFromIndex;
        List<LineOrder.Item> items = lineOrder.place(texts, tops, bottoms,
                dividerTop, upward, lineBrowsingPast && !lastScrollAtBottom);
        for (int i = 0; i < tops.length; i++) {
            BlockInfo b = blocks.get(i);
            b.line = items.get(i);
            b.unread = dividerTop >= 0 ? tops[i] > dividerBottom
                    : lineOrder.isUnread(b.line);
        }
        return true;
    }

    /**
     * 開いた直後に、区切りのすぐ下がまだ空いていないかを調べる。下の発言だけ
     * 先に出てきたときに、そこから読み始めないため。
     */
    private void findLineHole(int dividerBottom, int screenHeight, long now) {
        int y = -1;
        if (dividerBottom >= 0 && now - lineTalkSinceMs < LINE_BASELINE_MAX_MS) {
            int[][] ranges = new int[linePieces.size()][];
            for (int i = 0; i < ranges.length; i++) {
                Rect at = linePieces.get(i).at;
                ranges[i] = new int[]{at.top, at.bottom};
            }
            int end = lineInputTop > 0 ? lineInputTop : screenHeight;
            y = LineOrder.holeBelow(dividerBottom, end, ranges,
                    Math.round(screenHeight * 0.075f));
        }
        if (y < 0) {
            lineHoleKey = Integer.MAX_VALUE;
            return;
        }
        if (lineHoleKey == Integer.MAX_VALUE) lineHoleSinceMs = now;
        lineHoleKey = lineOrder.keyOfScreen(y);
    }

    private LineTentative newLineTentative(BlockInfo block,
            java.util.IdentityHashMap<BlockInfo, String> lineContext) {
        LineTentative t = new LineTentative();
        t.item = block.line;
        t.hash = lineHash(block, lineContext);
        for (String h : new String[]{hashFor(KIND_LINE, hashTextOf(block)),
                t.hash}) {
            if (!seenHashes.contains(h)) t.hashes.add(h);
        }
        return t;
    }

    /** 区切りが見えたので、その前に既読にした発言のうち、区切りより下を未読に戻す。 */
    private void releaseLineTentative() {
        int released = 0;
        for (LineTentative t : lineTentative) {
            if (!lineOrder.isUnread(t.item) || t.hashes.isEmpty()) continue;
            for (String h : t.hashes) {
                seenHashes.remove(h);
                mediaSeenAtMs.remove(h);
            }
            seenDirty = true;
            if (t.counted) lineBaselineOnlyCount--;
            released++;
        }
        lineTentative.clear();
        if (released > 0) appendLineSkipDiag("区切りが後から見えたので未読に戻した "
                + released + "件", 0);
    }

    /** LINEの発言の、既読の判定に使う番号（短い文は直上の発言も含む）。 */
    private String lineHash(BlockInfo block,
            java.util.IdentityHashMap<BlockInfo, String> lineContext) {
        if (block.line != null && block.line.ownHash != null) return block.line.ownHash;
        return block.mediaLabel != null ? hashFor(KIND_LINE, hashTextOf(block))
                : hashFor(KIND_LINE, lineSeenKey(
                        cleanLineForReading(block.text), lineContext.get(block)));
    }

    /** 読む順番を待っているか、安定確認の途中か。 */
    private boolean isLinePending(BlockInfo block,
            java.util.IdentityHashMap<BlockInfo, String> lineContext) {
        if (pendingBlocks.containsKey(lineHash(block, lineContext))) return true;
        for (PendingBlock pb : pendingBlocks.values()) {
            if (pb.line != null && pb.line == block.line) return true;
        }
        return false;
    }

    /** 既読になった発言を、会話の中の位置にも印す。 */
    private void markLineDone(List<BlockInfo> kept,
            java.util.IdentityHashMap<BlockInfo, String> lineContext) {
        for (BlockInfo b : kept) {
            String hash = lineHash(b, lineContext);
            if (seenHashes.contains(hash)) markLineDone(b.line, hash);
        }
    }

    private void markLineDone(LineOrder.Item item, String hash) {
        if (item == null || item.done) return;
        item.done = true;
        lineReadItems.putIfAbsent(hash, item);
        while (lineReadItems.size() > 400) {
            Iterator<String> it = lineReadItems.keySet().iterator();
            it.next();
            it.remove();
        }
    }

    /**
     * 短い文の番号が、別の発言のものではないか。「はい」が3つ続いたり、毎朝
     * 「おはよう」の後に「おはよう」が来たりすると、番号が重なる。
     */
    private boolean isOtherLineHash(BlockInfo info, String hash) {
        PendingBlock pb = pendingBlocks.get(hash);
        if (pb != null && pb.line != null && info.line != null && pb.line != info.line
                && !info.line.done) return true;
        if (!(info.unread || lineOrder.isNewest(info.line)) || info.line.done
                || !seenHashes.contains(hash)) return false;
        LineOrder.Item read = lineReadItems.get(hash);
        // 起動してから初めて見るトークでは、起動する前に読んだのかもしれない
        return read != null ? read != info.line : !lineTalkFromStart;
    }

    /** 診断用: 画面のどこにあり、区切りより下か、直前にスクロールしたか。 */
    private String lineSpotLabel(BlockInfo info, long now) {
        return (info.underLink ? " URLのすぐ下" : "")
                + " 上端" + (info.bounds != null ? info.bounds.top : -1)
                + (info.unread ? " 区切りの下" : "")
                + (lastScrollAtMs > 0 && now - lastScrollAtMs <= 5000
                        ? " スクロール" + (now - lastScrollAtMs) + "ms前 番号"
                                + lastScrollFromIndex + "-" + lastScrollToIndex
                                + " 向き" + lastScrollDirection : "");
    }

    /** トーク表示直後の既読登録（表示落ち着き待ち）を開始する。 */
    private void startLineBaselineSettling(long now) {
        lineBaselineSettling = true;
        lineBaselineStartedAtMs = now;
        lineBaselineLastUnknownAtMs = now;
        lineBaselineOnlyCount = 0;
        lineBaselineDividerSeen = false;
        lineContinuousSinceMs = now;
    }

    /** 表示落ち着き待ちを終え、診断を最後に1行だけ残す。 */
    private void finishLineBaselineSettling(String pkg) {
        if (!lineBaselineSettling) return;
        lineBaselineSettling = false;
        for (LineTentative t : lineTentative) markLineDone(t.item, t.hash);
        lineTentative.clear();
        emitPendingTalkTitleDiag(pkg, lineBaselineOnlyCount,
                lineBaselineDividerSeen);
        diag(pkg, "scan", "既読登録(表示落ち着き) 既読登録のみ"
                + lineBaselineOnlyCount + "件 未読区切り"
                + (lineBaselineDividerSeen ? "あり" : "なし"), null);
    }

    /** LINEブロックがまだ既読でない（未知の）ものか。 */
    private boolean isUnknownLineBlock(
            BlockInfo block,
            java.util.IdentityHashMap<BlockInfo, String> lineContext) {
        String plainHash = hashFor(KIND_LINE, hashTextOf(block));
        if (block.mediaLabel != null) return !seenHashes.contains(plainHash);
        String contextHash = hashFor(KIND_LINE, lineSeenKey(
                cleanLineForReading(block.text), lineContext.get(block)));
        return !seenHashes.contains(plainHash)
                || !seenHashes.contains(contextHash);
    }

    /**
     * LINEブロックを既読登録だけする。新規に登録した発言らしい
     * ブロック（未読区切り自体を除く）なら true。
     */
    private boolean markLineBaselineBlock(
            BlockInfo block,
            java.util.IdentityHashMap<BlockInfo, String> lineContext,
            long now) {
        boolean unknown = isUnknownLineBlock(block, lineContext);
        String h = hashFor(KIND_LINE, hashTextOf(block));
        markSeen(h);
        if (block.mediaLabel == null) {
            markSeen(hashFor(KIND_LINE, lineSeenKey(
                    cleanLineForReading(block.text), lineContext.get(block))));
            if (!block.quotePreview && !block.combinedParent) {
                recordLineText(cleanLineForReading(block.text), now,
                        block.bounds != null ? block.bounds.top
                                : Integer.MAX_VALUE);
            }
        } else {
            mediaSeenAtMs.put(h, now);
        }
        return unknown
                && !block.text.contains("ここから未読メッセージ");
    }

    /**
     * 初見ブロックの下に既読の発言があるか。下の発言に数えるのは
     * getText() に文字があり、LINEのUI文言でないものだけ（時刻・
     * 入力欄・下部ボタンを数えると新着まで消えるため）。
     */
    private boolean hasSeenGenuineLineBelow(
            BlockInfo candidate, List<BlockInfo> kept,
            java.util.IdentityHashMap<BlockInfo, String> lineContext) {
        if (candidate.bounds == null) return false;
        int candidateCenter = (candidate.bounds.top + candidate.bounds.bottom) / 2;
        for (BlockInfo other : kept) {
            if (other == candidate || other.bounds == null
                    || other.mediaLabel != null) continue;
            int otherCenter = (other.bounds.top + other.bounds.bottom) / 2;
            if (otherCenter <= candidateCenter) continue;
            if (other.plainText == null || other.plainText.trim().isEmpty()) {
                continue;
            }
            String clean = cleanLineForReading(other.text);
            if (clean.length() < 2 || lineUiReason(clean) != null) continue;
            // 短文は本文だけ既読でも別発言の可能性があるため、文脈付き
            // キーが既読の場合だけ「既読の発言」と数える（長文は
            // 文脈付きキー＝本文キーになる）。
            String contextHash = hashFor(KIND_LINE, lineSeenKey(
                    clean, lineContext.get(other)));
            LineOrder.Item read = lineReadItems.get(contextHash);
            if (seenHashes.contains(contextHash)
                    && (read == null || read == other.line)) {
                return true;
            }
        }
        return false;
    }

    /**
     * LINEのトーク名（画面上部ヘッダー）を推定する。取れなければ null。
     * ヘッダー領域（画面高の上9%以内）にある短いテキストのうち、
     * UI定型文言でない最も上のものをトーク名とみなす。発言バブルは
     * ヘッダーより下に表示される前提。
     * contentDescription 由来のブロック（「戻る」ボタン等、getText() に
     * 文字が無いもの）は候補にしない。実機では一番上のブロックが
     * 「戻る」[2字]で、どのトークでも同じ名前と判定されてトーク切替の
     * 既読登録が走らず、過去分がまとめて読まれていた。
     * 「戻る」「前に戻る」「検索」「メニュー」「その他」と数字だけの
     * 文字（未読数バッジ等）も候補から除く。
     */
    private BlockInfo detectLineTalkTitleBlock(List<BlockInfo> kept,
                                               int screenHeight) {
        if (screenHeight <= 0) return null;
        BlockInfo best = null;
        for (BlockInfo b : kept) {
            if (b.mediaLabel != null || b.bounds == null) continue;
            if (b.fromContentDescription) continue;
            if (!isLineHeaderBlock(b, screenHeight)) continue;
            // トーク名は getText() の文字だけを使う（説明文だけの
            // 「戻る」ボタン等は plainText が空なので候補にならない）。
            String t = b.plainText != null ? b.plainText.trim() : "";
            if (t.isEmpty() || t.length() > 40) continue;
            if (t.equals("戻る") || t.equals("前に戻る") || t.equals("検索")
                    || t.equals("メニュー") || t.equals("その他")) continue;
            if (t.matches("[0-9０-９]+")) continue;
            if (lineUiReason(t) != null) continue;
            if (t.contains("ここから未読メッセージ")) continue;
            if (best == null || b.bounds.top < best.bounds.top
                    || (b.bounds.top == best.bounds.top
                            && b.bounds.left < best.bounds.left)) {
                best = b;
            }
        }
        return best;
    }

    /** LINE画面に発言らしいブロック（ヘッダーより下）が1件以上あるか。 */
    private boolean hasLineMessages(List<BlockInfo> kept, int screenHeight) {
        for (BlockInfo b : kept) {
            if (b.bounds != null && screenHeight > 0
                    && b.bounds.bottom <= screenHeight * 0.14f) {
                continue; // ヘッダー領域は発言に数えない
            }
            if (b.mediaLabel != null) return true;
            String clean = cleanLineForReading(b.text);
            if (clean.length() >= 2 && lineUiReason(clean) == null) {
                return true;
            }
        }
        return false;
    }

    /** 2つの枠が親子・同じ吹き出しとみなせるほど重なっているか。 */
    private boolean boundsOverlap(Rect a, Rect b) {
        if (a == null || b == null) return false;
        Rect inter = new Rect();
        if (!inter.setIntersect(a, b)) return false;
        long interArea = (long) inter.width() * inter.height();
        long minArea = Math.min((long) a.width() * a.height(),
                (long) b.width() * b.height());
        return minArea > 0 && interArea * 2 >= minArea;
    }

    /**
     * 親子で重複するブロック（短い方が長い方に含まれる）を落とす。
     * LINEでは、枠が重なる（親子・同じ吹き出し）ときだけ包含除去する。
     * 位置を見ずに文字の包含だけで落とすと、自分の「ところで資料は
     * 届きましたか」に対する相手の「届きました」のような短い返事や、
     * 同じ短文の別発言が消えてしまうため。
     */
    private List<BlockInfo> dropContained(LinkedHashMap<String, BlockInfo> blocks,
                                          boolean isLine) {
        List<BlockInfo> sorted = new ArrayList<>(blocks.values());
        sorted.sort(Comparator.comparingInt((BlockInfo b) -> b.text.length()).reversed()
                .thenComparing(Comparator.comparingLong(
                        (BlockInfo b) -> b.bounds != null
                                ? (long) b.bounds.width() * b.bounds.height() : 0L)
                        .reversed()));
        List<BlockInfo> kept = new ArrayList<>();
        for (BlockInfo block : sorted) {
            boolean contained = false;
            BlockInfo apart = null; // Museで、離れた場所にある同じ文を含むもの
            for (BlockInfo k : kept) {
                if (k.card != block.card) continue;
                boolean kMedia = k.mediaLabel != null;
                boolean bMedia = block.mediaLabel != null;
                if (kMedia && bMedia) {
                    // 親コンテナと子ImageView等、同じメディアの二重検出は
                    // 重なりが大きい方だけ残す（大きい方を優先）。
                    if (mediaOverlap(k.bounds, block.bounds)) {
                        contained = true;
                        break;
                    }
                } else if (!kMedia && !bMedia && k.text.contains(block.text)
                        && ((!isLine && !block.museShort)
                                || boundsOverlap(k.bounds, block.bounds)
                                || (k.bounds == null && block.bounds == null
                                        && k.text.equals(block.text)))) {
                    if (!isLine && !block.museShort && k.bounds != null
                            && block.bounds != null
                            && !boundsOverlap(k.bounds, block.bounds)) {
                        if (apart == null && k.museContainer == null) apart = k;
                        continue;
                    }
                    contained = true;
                    break;
                }
                // メディアのラベル（「画像」等）と通常文は包含判定しない
            }
            if (contained) continue;
            if (apart != null) {
                if (apart.text.equals(block.text) && leftOf(block) < leftOf(apart)) {
                    apart.museContainer = block;
                } else {
                    block.museContainer = apart;
                }
            }
            kept.add(block);
        }
        // 包含除去は長さ順で行うが、返す順序は画面上の表示順（上→下）に
        // する。長さ順のままだと下の長いブロックから先に読んでしまう。
        // 位置不明のブロックは末尾（同士は左端順）。
        // 返事の枠の中の文は枠ごとにまとめる（枠の上のほうが画面の外へ
        // 出ていても、画面上部の見出しの文字が間に入らない）。
        kept.sort(Comparator
                .comparingInt((BlockInfo b) -> b.bounds == null ? Integer.MAX_VALUE
                        : b.museFrame != null ? b.museFrame.top : b.bounds.top)
                .thenComparingInt((BlockInfo b) -> b.bounds != null
                        ? b.bounds.top : Integer.MAX_VALUE)
                .thenComparingInt(this::leftOf));
        return kept;
    }

    /** 2つのメディアboundsが同じものとみなせるほど重なっているか。 */
    private boolean mediaOverlap(Rect a, Rect b) {
        if (a == null || b == null) return false;
        Rect inter = new Rect();
        if (!inter.setIntersect(a, b)) return false;
        long interArea = (long) inter.width() * inter.height();
        long minArea = Math.min((long) a.width() * a.height(),
                (long) b.width() * b.height());
        return minArea > 0 && interArea * 2 >= minArea;
    }

    /** 時刻・記号・数字だけの短文らしいものを除くための最低限の判定。 */
    private boolean hasEnoughLetters(String text, int minChars) {
        int letters = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isLetter(c)) letters++;
        }
        // LINE等の短文対象では文字1つ以上あれば候補にする
        // （時刻・既読・スタンプ等は除外ルールで先に落とす）。
        return letters >= (minChars < AUTO_MIN_CHARS ? 1 : 10);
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
        long now = nowMs();
        pastExcludedAtMs.values().removeIf(
                at -> now - at > AUTO_PAST_RESCUE_WINDOW_MS);
    }

    /** イベント情報、だめならフォーカスノード／ツリー探索から選択文字列を取る。 */
    private String extractSelectedText(AccessibilityEvent event) {
        // 1) イベント自体: text リスト + fromIndex/toIndex
        List<CharSequence> texts = event.getText();
        int from = event.getFromIndex();
        int to = event.getToIndex();
        // 選択範囲が空（文字入力中のカーソル移動等）ならここで終了し、
        // 画面全体のツリー探索をしない。
        if (from >= 0 && to == from) return null;
        if (texts != null && !texts.isEmpty() && from >= 0 && to > from) {
            for (CharSequence cs : texts) {
                if (cs != null && cs.length() >= to) {
                    return cs.subSequence(from, to).toString();
                }
            }
        }
        // 2) イベント発生元ノード
        AccessibilityNodeInfo source = event.getSource();
        if (source != null) {
            int selStart = source.getTextSelectionStart();
            int selEnd = source.getTextSelectionEnd();
            if (selStart >= 0 && selEnd == selStart) {
                // 発生元でも選択範囲が空ならツリー探索へ進まない
                source.recycle();
                return null;
            }
        }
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

    // ---- 状態インジケータ（画面端の、いまの声のキャラの丸） ----
    // サービス有効時のみ表示されるので、消えていたらオフと分かる。
    // 輪が待機中は緑、再生中はオレンジ。ドラッグで移動でき位置を覚える。
    // タップでメイン画面を開く。既存の「読む/止める」ボタン（右端）と
    // 干渉しないよう初期位置は左端に置く。

    /** このアプリの設定画面が見えている間は、操作の邪魔になるので丸を出さない。 */
    private static boolean ownScreenShown = false;
    private static SelectionReadService connected;

    static void setOwnScreenShown(boolean shown) {
        ownScreenShown = shown;
        if (connected == null) return;
        if (shown) {
            connected.hideIndicator();
        } else {
            connected.showIndicator();
        }
    }

    private boolean isIndicatorEnabled() {
        return getSharedPreferences(AUTO_PREFS, MODE_PRIVATE)
                .getBoolean(INDICATOR_KEY, true);
    }

    private void showIndicator() {
        if (ownScreenShown || !isIndicatorEnabled() || windowManager == null) return;
        if (indicator != null) {
            updateIndicator();
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        int size = (int) (ReadingMark.SIZE_DP * density);
        View view = new View(this);
        view.setContentDescription("読み上げボイボ君を開く");
        // 顔の絵は、丸を出すときと声を変えたときだけ読み込む（読み始めを遅らせない）
        indicatorMark = new ReadingMark(density, indicatorFace());
        view.setBackground(indicatorMark);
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

    /** 再生状態に合わせて輪の色を変える（待機=緑、再生中=オレンジ）。 */
    private void updateIndicator() {
        if (indicator == null) return;
        indicatorMark.setReading(player != null && player.isPlaying());
    }

    private void updateIndicatorFace() {
        if (indicator != null) indicatorMark.setFace(indicatorFace());
    }

    private Drawable indicatorFace() {
        return FaceIcon.of(this, VoicePrefs.selectedEntry(this).character);
    }

    /** インジケータのドラッグ移動（タップと判別。タップはメイン画面を開く）。 */
    private void installIndicatorDrag(View view) {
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
        autoPlaybackDiagBlock = null;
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
            VoicePrefs.prefs(this)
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
        if (connected == this) connected = null;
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
        if (connected == this) connected = null;
        hideIndicator();
        StatusWidgetProvider.refresh(this);
        super.onDestroy();
    }
}
