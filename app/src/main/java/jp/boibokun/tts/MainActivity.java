package jp.boibokun.tts;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/** 設定・テスト画面（最小限）。 */
public class MainActivity extends Activity {
    private TextToSpeech tts;
    private TextView status;
    private TextView diag;
    private TextView credit;
    private TextView currentVoice;
    private TextView accessibilityStatus;
    private TextView autoDiag;
    private TextView speedLabel;
    private TextView seenCount;
    private Button testButton;
    private LinearLayout serviceBanner;
    private TextView serviceBannerText;
    private Button serviceBannerButton;
    private Button notificationPermissionButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("読み上げボイボ君");
        title.setTextSize(24);
        layout.addView(title);

        credit = new TextView(this);
        layout.addView(credit);
        updateCredit();

        // 常駐読み上げ（ユーザー補助）の状態を最上部に大きく出す。
        // アプリ更新でオフにされても、ここから1タップで設定へ戻れる。
        serviceBanner = new LinearLayout(this);
        serviceBanner.setOrientation(LinearLayout.VERTICAL);
        int bannerPad = (int) (12 * getResources().getDisplayMetrics().density);
        serviceBanner.setPadding(bannerPad, bannerPad, bannerPad, bannerPad);
        serviceBannerText = new TextView(this);
        serviceBannerText.setTextSize(18);
        serviceBannerText.setTypeface(Typeface.DEFAULT_BOLD);
        serviceBanner.addView(serviceBannerText);
        serviceBannerButton = new Button(this);
        serviceBannerButton.setText("ユーザー補助設定を開く");
        serviceBannerButton.setOnClickListener(v -> openAccessibilitySettings());
        serviceBanner.addView(serviceBannerButton);
        notificationPermissionButton = new Button(this);
        notificationPermissionButton.setText("オフになったら通知で知らせる（通知を許可）");
        notificationPermissionButton.setOnClickListener(v -> requestNotificationPermission());
        serviceBanner.addView(notificationPermissionButton);
        layout.addView(serviceBanner);

        status = new TextView(this);
        status.setText("状態: 未初期化（初回は辞書とモデルの展開に少し時間がかかります）");
        layout.addView(status);

        Button initButton = new Button(this);
        initButton.setText("エンジンを初期化する");
        initButton.setOnClickListener(v -> initialize());
        layout.addView(initButton);

        testButton = new Button(this);
        testButton.setOnClickListener(v -> testSpeak(false));
        layout.addView(testButton);

        diag = new TextView(this);
        layout.addView(diag);
        Button diagButton = new Button(this);
        diagButton.setText("診断数値を更新");
        diagButton.setOnClickListener(v -> updateDiag());
        layout.addView(diagButton);
        updateDiag();

        TextView voiceTitle = new TextView(this);
        voiceTitle.setText("\n声の選択");
        voiceTitle.setTextSize(18);
        layout.addView(voiceTitle);
        currentVoice = new TextView(this);
        layout.addView(currentVoice);
        updateCurrentVoice();
        Button voiceButton = new Button(this);
        voiceButton.setText("声を選ぶ");
        voiceButton.setOnClickListener(v ->
                startActivity(new Intent(this, VoiceSelectActivity.class)));
        layout.addView(voiceButton);

        TextView speedTitle = new TextView(this);
        speedTitle.setText("\n読み上げ速度");
        speedTitle.setTextSize(18);
        layout.addView(speedTitle);
        speedLabel = new TextView(this);
        layout.addView(speedLabel);
        SeekBar speedBar = new SeekBar(this);
        speedBar.setMax(VoicePrefs.SPEED_MAX - VoicePrefs.SPEED_MIN);
        speedBar.setProgress(VoicePrefs.speedPercent(this) - VoicePrefs.SPEED_MIN);
        speedBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) {
                    VoicePrefs.setSpeedPercent(MainActivity.this,
                            progress + VoicePrefs.SPEED_MIN);
                }
                updateSpeedLabel();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        layout.addView(speedBar);
        Button sampleButton = new Button(this);
        sampleButton.setText("この速度で試聴");
        sampleButton.setOnClickListener(v -> testSpeak(true));
        layout.addView(sampleButton);
        TextView speedNote = new TextView(this);
        speedNote.setText("自動読み上げ・常駐選択読み上げ・選択/共有読み上げ・テスト再生に"
                + "適用されます。読書アプリ等からTTSエンジン経由で読む場合は、"
                + "そのアプリ側の速度指定が優先されます。");
        layout.addView(speedNote);
        updateSpeedLabel();

        Button settingsButton = new Button(this);
        settingsButton.setText("TTS設定を開く");
        settingsButton.setOnClickListener(v -> {
            try {
                startActivity(new Intent("com.android.settings.TTS_SETTINGS"));
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            }
        });
        layout.addView(settingsButton);

        TextView residentTitle = new TextView(this);
        residentTitle.setText("\n常駐読み上げ（ユーザー補助）");
        residentTitle.setTextSize(18);
        layout.addView(residentTitle);
        accessibilityStatus = new TextView(this);
        layout.addView(accessibilityStatus);
        Button accessibilityButton = new Button(this);
        accessibilityButton.setText("ユーザー補助設定を開く");
        accessibilityButton.setOnClickListener(v -> openAccessibilitySettings());
        layout.addView(accessibilityButton);
        TextView residentHowto = new TextView(this);
        residentHowto.setText("有効にすると、ブラウザ等の他アプリでテキストを選択したときに"
                + "「読む」ボタンが浮かび、タップで選択文を読み上げます（再生中は「止める」）。"
                + "ボタンはドラッグで移動できます。\n"
                + "有効化の手順: 上のボタン → インストール済みアプリ（またはダウンロードしたアプリ）"
                + "→「読み上げボイボ君（常駐読み上げ）」をオン。\n"
                + "※サイドロードしたアプリはAndroid 13以降「制限付き設定」で有効化できない場合があります。"
                + "その場合は 設定 > アプリ > 読み上げボイボ君 > 右上メニュー >「制限付き設定を許可」"
                + "を先に行ってから、もう一度有効化してください。");
        layout.addView(residentHowto);
        Switch indicatorSwitch = new Switch(this);
        indicatorSwitch.setText("状態インジケータを表示（画面端の「読」丸）");
        android.content.SharedPreferences indicatorPrefs =
                getSharedPreferences(SelectionReadService.AUTO_PREFS, MODE_PRIVATE);
        indicatorSwitch.setChecked(indicatorPrefs.getBoolean(
                SelectionReadService.INDICATOR_KEY, true));
        indicatorSwitch.setOnCheckedChangeListener((v, checked) -> indicatorPrefs.edit()
                .putBoolean(SelectionReadService.INDICATOR_KEY, checked).apply());
        layout.addView(indicatorSwitch);
        TextView indicatorNote = new TextView(this);
        indicatorNote.setText("常駐読み上げが有効な間、画面端に小さな「読」丸が出ます"
                + "（待機中は緑、再生中はオレンジ。ドラッグで移動、タップでこの画面）。"
                + "丸が消えていたら常駐読み上げがオフです。邪魔な場合は上のスイッチで消せます。\n"
                + "ホーム画面ウィジェット「読み上げ状態」を置くと、オフのときも"
                + "「読み上げ OFF」と灰色で表示され、タップで設定へ飛べます。\n"
                + "※ユーザー補助のショートカットボタン（画面端の浮動ボタン）は"
                + "オン/オフで見た目が変わらず、間違って押すと止まってしまいます。"
                + "ユーザー補助設定でショートカット自体をオフにしておくのがおすすめです"
                + "（本体のスイッチだけオンにしてください）。");
        layout.addView(indicatorNote);
        updateAccessibilityStatus();

        TextView autoTitle = new TextView(this);
        autoTitle.setText("\nMuse自動読み上げ（実験）");
        autoTitle.setTextSize(18);
        layout.addView(autoTitle);
        Switch autoSwitch = new Switch(this);
        autoSwitch.setText("Museアプリの新しい返信を自動で読み上げる");
        android.content.SharedPreferences autoPrefs =
                getSharedPreferences(SelectionReadService.AUTO_PREFS, MODE_PRIVATE);
        autoSwitch.setChecked(autoPrefs.getBoolean(SelectionReadService.AUTO_KEY, false));
        autoSwitch.setOnCheckedChangeListener((v, checked) -> {
            autoPrefs.edit()
                    .putBoolean(SelectionReadService.AUTO_KEY, checked).apply();
            if (checked) {
                // 更新でサービスがオフになったときに気づけるよう通知許可を求める
                requestNotificationPermission();
                if (!SelectionReadService.isServiceEnabled(this)) {
                    Toast.makeText(this,
                            "常駐読み上げ（ユーザー補助）がオフです。"
                                    + "上のボタンからオンに戻してください",
                            Toast.LENGTH_LONG).show();
                }
            }
            updateAccessibilityStatus();
        });
        layout.addView(autoSwitch);
        Switch ownSwitch = new Switch(this);
        ownSwitch.setText("自分の文章も読む（既定オフ: 返信だけ読む）");
        ownSwitch.setChecked(autoPrefs.getBoolean(
                SelectionReadService.AUTO_OWN_KEY, false));
        ownSwitch.setOnCheckedChangeListener((v, checked) -> autoPrefs.edit()
                .putBoolean(SelectionReadService.AUTO_OWN_KEY, checked).apply());
        layout.addView(ownSwitch);
        TextView autoNote = new TextView(this);
        autoNote.setText("※実験機能です。常駐読み上げ（ユーザー補助）が有効なときだけ働きます。"
                + "Museアプリの画面に表示された文字を拾う方式のため、"
                + "同じ文を二度読んだり、返信でない文字を読んだりする場合があります。"
                + "自分の発言は右寄せ表示で判定して除外しますが、判定が外れる場合は"
                + "診断ログの「自分の発言として除外」行を確認してください。"
                + "Muse側の読み上げ音声添付と重なることもあります。"
                + "再生中は浮動ボタン「止める」で止められます。既定はオフです。");
        layout.addView(autoNote);
        seenCount = new TextView(this);
        layout.addView(seenCount);
        Button seenClearButton = new Button(this);
        seenClearButton.setText("既読履歴をクリア");
        seenClearButton.setOnClickListener(v -> {
            android.content.SharedPreferences seenPrefs = getSharedPreferences(
                    SelectionReadService.SEEN_PREFS, MODE_PRIVATE);
            seenPrefs.edit()
                    .remove(SelectionReadService.SEEN_KEY)
                    .putInt(SelectionReadService.SEEN_GEN_KEY,
                            seenPrefs.getInt(SelectionReadService.SEEN_GEN_KEY, 0) + 1)
                    .apply();
            updateSeenCount();
            Toast.makeText(this, "既読履歴をクリアしました"
                    + "（表示中の文章は既読登録し直すので読み直しません）",
                    Toast.LENGTH_LONG).show();
        });
        layout.addView(seenClearButton);
        updateSeenCount();

        TextView autoPkgLabel = new TextView(this);
        autoPkgLabel.setText("対象パッケージ名（任意・部分一致）。"
                + "通常はMuseアプリ（com.facebook.aura）と、名前に muse を含むアプリが対象です。"
                + "読まれない場合は下の診断に出る実際のパッケージ名を入れてください。");
        layout.addView(autoPkgLabel);
        EditText autoPkgInput = new EditText(this);
        autoPkgInput.setHint("例: com.example.muse");
        autoPkgInput.setSingleLine(true);
        autoPkgInput.setText(autoPrefs.getString(
                SelectionReadService.AUTO_PACKAGE_KEY, ""));
        layout.addView(autoPkgInput);
        Button autoPkgSave = new Button(this);
        autoPkgSave.setText("対象パッケージ名を保存");
        autoPkgSave.setOnClickListener(v -> {
            autoPrefs.edit().putString(SelectionReadService.AUTO_PACKAGE_KEY,
                    autoPkgInput.getText().toString().trim()).apply();
            Toast.makeText(this, "保存しました", Toast.LENGTH_SHORT).show();
        });
        layout.addView(autoPkgSave);

        TextView autoDiagTitle = new TextView(this);
        autoDiagTitle.setText("\n自動読み上げ診断（直近の判定）");
        autoDiagTitle.setTextSize(18);
        layout.addView(autoDiagTitle);
        autoDiag = new TextView(this);
        layout.addView(autoDiag);
        Button autoDiagButton = new Button(this);
        autoDiagButton.setText("自動読み上げ診断を更新");
        autoDiagButton.setOnClickListener(v -> updateAutoDiag());
        layout.addView(autoDiagButton);
        updateAutoDiag();

        TextView howto = new TextView(this);
        howto.setText("\n登録手順:\n"
                + "1. 上の「エンジンを初期化する」を押して完了を待つ\n"
                + "2. 「TTS設定を開く」→ 優先するエンジンで「読み上げボイボ君」を選ぶ\n"
                + "   （設定 > ユーザー補助 > テキスト読み上げ でも可）\n"
                + "3. 読書アプリ側で好みの読み上げ速度にして再生する（エンジン経由はアプリ側指定が優先）\n");
        layout.addView(howto);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(layout, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        StatusWidgetProvider.refresh(this);
        if (diag != null) updateDiag();
        if (accessibilityStatus != null) updateAccessibilityStatus();
        if (autoDiag != null) updateAutoDiag();
        if (currentVoice != null) updateCurrentVoice();
        if (credit != null) updateCredit();
        if (seenCount != null) updateSeenCount();
    }

    private void openAccessibilitySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (Exception e) {
            Toast.makeText(this, "設定を開けませんでした: " + e, Toast.LENGTH_LONG).show();
        }
    }

    /** Android 13以降の通知許可を求める（許可済み・不要なら何もしない）。 */
    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && !SelectionReadService.canPostNotifications(this)) {
            requestPermissions(
                    new String[]{Manifest.permission.POST_NOTIFICATIONS}, 5401);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode,
            String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (accessibilityStatus != null) updateAccessibilityStatus();
    }

    /**
     * 常駐読み上げ（ユーザー補助サービス）の状態を表示する。
     * 無効なときは最上部の警告バナーと設定ボタンを目立たせる
     * （アプリ更新でオフにされた場合にすぐ気づいて戻せるように）。
     */
    private void updateAccessibilityStatus() {
        boolean on = SelectionReadService.isServiceEnabled(this);
        accessibilityStatus.setText("状態: " + (on ? "有効" : "無効"));
        if (serviceBanner == null) return;
        android.content.SharedPreferences prefs = getSharedPreferences(
                SelectionReadService.AUTO_PREFS, MODE_PRIVATE);
        boolean autoOn = prefs.getBoolean(SelectionReadService.AUTO_KEY, false);
        long connectedAt = prefs.getLong(
                SelectionReadService.SERVICE_CONNECTED_AT_KEY, 0);
        long disconnectedAt = prefs.getLong(
                SelectionReadService.SERVICE_DISCONNECTED_AT_KEY, 0);
        if (on) {
            SelectionReadService.cancelServiceOffNotification(this);
            serviceBanner.setBackgroundColor(Color.rgb(220, 245, 220));
            serviceBannerText.setTextColor(Color.rgb(20, 90, 20));
            serviceBannerText.setText("常駐読み上げ: 有効");
            serviceBannerButton.setVisibility(View.GONE);
            notificationPermissionButton.setVisibility(
                    autoOn && !SelectionReadService.canPostNotifications(this)
                            ? View.VISIBLE : View.GONE);
        } else {
            serviceBanner.setBackgroundColor(Color.rgb(255, 225, 225));
            serviceBannerText.setTextColor(Color.rgb(160, 20, 20));
            StringBuilder text = new StringBuilder("⚠ 常駐読み上げ: オフ");
            if (autoOn) {
                text.append("\n自動読み上げはオンですが、ユーザー補助サービスが"
                        + "オフのため読み上げられません。アプリの更新で"
                        + "オフにされた可能性があります。");
            }
            if (disconnectedAt > 0 && disconnectedAt >= connectedAt) {
                text.append("\n前回切断: ").append(new java.text.SimpleDateFormat(
                        "yyyy-MM-dd HH:mm", java.util.Locale.JAPAN)
                        .format(new java.util.Date(disconnectedAt)));
            }
            text.append("\n下のボタン → インストール済みアプリ →"
                    + "「読み上げボイボ君（常駐読み上げ）」をオンに戻してください。");
            serviceBannerText.setText(text.toString());
            serviceBannerButton.setVisibility(View.VISIBLE);
            notificationPermissionButton.setVisibility(
                    !SelectionReadService.canPostNotifications(this)
                            ? View.VISIBLE : View.GONE);
        }
    }

    /** 永続化された既読ハッシュの件数を表示する。 */
    private void updateSeenCount() {
        String stored = getSharedPreferences(
                SelectionReadService.SEEN_PREFS, MODE_PRIVATE)
                .getString(SelectionReadService.SEEN_KEY, "");
        int count = (stored == null || stored.isEmpty())
                ? 0 : stored.split("\n").length;
        seenCount.setText("既読履歴: " + count + "件"
                + "（過去ログを読み直さないための記録。本文は保存されません）");
    }

    /** 自動読み上げの直近判定（パッケージ名・理由・候補先頭30文字）。 */
    private void updateAutoDiag() {
        String log = getSharedPreferences(SelectionReadService.DIAG_PREFS, MODE_PRIVATE)
                .getString(SelectionReadService.DIAG_LOG_KEY, "");
        autoDiag.setText(log.isEmpty()
                ? "まだ記録がありません（常駐読み上げを有効にして他アプリを開くと記録されます）"
                : log);
    }

    /** 直近の合成実績。RTFが 100/速度% を超えると合成が再生に追いつかない。 */
    private void updateDiag() {
        android.content.SharedPreferences p = getSharedPreferences("diag", MODE_PRIVATE);
        long synthMs = p.getLong("lastSynthMs", -1);
        if (synthMs < 0) {
            diag.setText("\n診断: まだ合成実績なし（テスト読み上げか読書アプリで再生後に更新）");
            return;
        }
        diag.setText(String.format(java.util.Locale.US,
                "\n診断（直近の1文）:\n合成時間 %d ms / 音声長 %.2f 秒 / RTF %.2f\n"
                        + "文字数 %d / CPUスレッド %d\n"
                        + "直近リクエスト: %d文字・%d文 / 前回完了からの間隔 %d ms\n"
                        + "※RTF>%.2fだと%d%%再生に合成が追いつかず文間に待ちが出ます",
                synthMs,
                p.getFloat("lastAudioSec", -1),
                p.getFloat("lastRtf", -1),
                p.getInt("lastChars", -1),
                p.getInt("cpuThreads", -1),
                p.getInt("lastRequestChars", -1),
                p.getInt("lastRequestSentences", -1),
                p.getLong("lastGapMs", -1),
                100.0 / VoicePrefs.speedPercent(this),
                VoicePrefs.speedPercent(this)));
    }

    private void updateCredit() {
        VoiceCatalog.Entry e = VoicePrefs.selectedEntry(this);
        credit.setText(VoiceCatalog.creditFor(e.character)
                + "\n個人利用専用の試作です。公開・再配布はしません。");
    }

    /** 現在選択中の声を表示する（声選択画面から戻ったとき onResume で更新）。 */
    private void updateCurrentVoice() {
        VoiceCatalog.Entry e = VoicePrefs.selectedEntry(this);
        currentVoice.setText("現在の声: " + e.character + " " + e.styleName);
    }

    private void initialize() {
        status.setText("状態: 初期化中…");
        new Thread(() -> {
            try {
                VoicevoxEngine.get(this);
                runOnUiThread(() -> status.setText("状態: 初期化完了"));
            } catch (Exception e) {
                runOnUiThread(() -> status.setText("状態: 初期化失敗 " + e));
            }
        }, "boibokun-init").start();
    }

    /** 速度表示とテストボタン文言を現在値に合わせる。 */
    private void updateSpeedLabel() {
        int speed = VoicePrefs.speedPercent(this);
        if (speedLabel != null) {
            speedLabel.setText("現在の速度: " + speed + "%（"
                    + VoicePrefs.SPEED_MIN + "%〜" + VoicePrefs.SPEED_MAX + "%）");
        }
        if (testButton != null) {
            testButton.setText("テスト読み上げ（" + speed + "%）");
        }
    }

    private void testSpeak(boolean sampleOnly) {
        if (tts == null) {
            tts = new TextToSpeech(this, result -> {
                if (result == TextToSpeech.SUCCESS) {
                    tts.setLanguage(Locale.JAPAN);
                    speakNow(sampleOnly);
                } else {
                    Toast.makeText(this, "TTS初期化失敗: " + result, Toast.LENGTH_LONG).show();
                }
            }, getPackageName());
        } else {
            speakNow(sampleOnly);
        }
    }

    private void speakNow(boolean sampleOnly) {
        int speed = VoicePrefs.speedPercent(this);
        tts.setSpeechRate(speed / 100f);
        VoiceCatalog.Entry e = VoicePrefs.selectedEntry(this);
        String text = sampleOnly
                ? "速度は" + speed + "パーセントなのだ。このくらいの速さで読むのだ。"
                : "ぼくは読み上げボイボ君なのだ。" + e.character + "の声で、小説を読み上げるのだ。"
                        + "速度は" + speed + "パーセントなのだ。途切れずに読めるか、試してほしいのだ。";
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "boibokun-test");
    }

    @Override
    protected void onDestroy() {
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
        super.onDestroy();
    }
}
