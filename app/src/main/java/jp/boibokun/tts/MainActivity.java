package jp.boibokun.tts;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 毎日使う画面。上から「いま読むか」「どのアプリを読むか」「声と速さ」。
 * たまにしか使わないものは別の画面に分ける:
 * 使い方と最初の設定（SetupActivity）、詳しい設定（DetailSettingsActivity）、
 * 診断（DiagActivity）。
 */
public class MainActivity extends BaseActivity {
    /** 速さの −/＋ ボタン1回分（%）。 */
    private static final int SPEED_STEP = 5;

    private SharedPreferences prefs;
    private LinearLayout stateCard;
    private TextView stateTitle;
    private TextView stateDetail;
    private Button stateButton;
    private Button notifyButton;
    private Switch museSwitch;
    private Switch lineSwitch;
    private Button voiceRow;
    private TextView speedLabel;
    private SeekBar speedBar;
    private TextView credit;
    private TestSpeaker speaker;
    private HomeState state;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(SelectionReadService.AUTO_PREFS, MODE_PRIVATE);
        LinearLayout body = Ui.page(this, "読み上げボイボ君", false);
        addState(body);
        addAutoRead(body);
        addVoiceAndSpeed(body);
        addOtherPages(body);
        addFooter(body);
        updateState();
        updateVoice();
        updateSpeed();
    }

    // ---- いま読むか ----

    private void addState(LinearLayout body) {
        stateCard = Ui.card(body, null);
        ((LinearLayout.LayoutParams) stateCard.getLayoutParams()).topMargin = 0;
        // スイッチを変えて答えが変わったら、画面読み上げにも伝える
        stateCard.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        stateTitle = Ui.label(stateCard, "");
        stateTitle.setTextSize(20);
        stateDetail = Ui.text(stateCard, "");
        stateButton = Ui.primary(stateCard, "", this::onStateButton);
        notifyButton = Ui.secondary(stateCard, "オフになったら通知で知らせる",
                () -> NotifyPermission.requestByButton(this));
    }

    private void updateState() {
        boolean on = SelectionReadService.isServiceEnabled(this);
        boolean muse = prefs.getBoolean(SelectionReadService.AUTO_KEY, false);
        boolean line = prefs.getBoolean(SelectionReadService.AUTO_LINE_KEY, false);
        long connectedAt = prefs.getLong(
                SelectionReadService.SERVICE_CONNECTED_AT_KEY, 0);
        long disconnectedAt = prefs.getLong(
                SelectionReadService.SERVICE_DISCONNECTED_AT_KEY, 0);
        if (on) SelectionReadService.cancelServiceOffNotification(this);
        state = HomeState.of(on, connectedAt > 0 || disconnectedAt > 0, muse, line,
                "初期化失敗".equals(VoicevoxEngine.initState));

        int bg = R.color.idle_bg;
        int ink = R.color.idle_ink;
        if (state.kind == HomeState.Kind.OK) {
            bg = R.color.ok_bg;
            ink = R.color.ok_ink;
        } else if (state.kind == HomeState.Kind.WARN) {
            bg = R.color.warn_bg;
            ink = R.color.warn_ink;
        }
        stateCard.setBackground(Ui.round(getColor(bg), Ui.dp(this, 16)));
        stateTitle.setTextColor(getColor(ink));
        stateDetail.setTextColor(getColor(ink));
        setIfChanged(stateTitle, state.title);
        String detail = state.detail;
        if (state.next == HomeState.Next.ACCESSIBILITY
                && disconnectedAt > 0 && disconnectedAt >= connectedAt) {
            detail += "\nオフになった時刻: " + new SimpleDateFormat(
                    "yyyy-MM-dd HH:mm", Locale.JAPAN).format(new Date(disconnectedAt));
        }
        setIfChanged(stateDetail, detail);
        stateButton.setVisibility(state.next == HomeState.Next.NONE
                ? View.GONE : View.VISIBLE);
        stateButton.setText(state.next == HomeState.Next.SETUP ? "最初の設定を始める"
                : state.next == HomeState.Next.DIAG ? "診断を開く"
                : "ユーザー補助設定を開く");
        boolean canNotify = SelectionReadService.canPostNotifications(this);
        notifyButton.setVisibility(!canNotify
                && (state.kind == HomeState.Kind.OK
                        || state.next == HomeState.Next.ACCESSIBILITY)
                ? View.VISIBLE : View.GONE);
    }

    /** 同じ文字を入れ直すと、画面を開くたびに画面読み上げが繰り返すため。 */
    private static void setIfChanged(TextView view, String text) {
        if (!text.contentEquals(view.getText())) view.setText(text);
    }

    private void onStateButton() {
        if (state.next == HomeState.Next.SETUP) {
            openPage(SetupActivity.class);
        } else if (state.next == HomeState.Next.DIAG) {
            openPage(DiagActivity.class);
        } else {
            Ui.openAccessibilitySettings(this);
        }
    }

    // ---- どのアプリを読むか ----

    private void addAutoRead(LinearLayout body) {
        LinearLayout card = Ui.card(body, "自動で読むアプリ（実験機能）");
        museSwitch = autoSwitch(card, "Muse",
                "新しい返事が画面に出たら読みます", SelectionReadService.AUTO_KEY);
        Ui.divider(card);
        lineSwitch = autoSwitch(card, "LINE",
                "トークを開いている間だけ読みます",
                SelectionReadService.AUTO_LINE_KEY);
    }

    private Switch autoSwitch(LinearLayout card, String name, String note, String key) {
        Switch s = Ui.toggle(card, name, note);
        s.setChecked(prefs.getBoolean(key, false));
        s.setOnCheckedChangeListener((v, checked) -> {
            prefs.edit().putBoolean(key, checked).apply();
            if (checked) {
                // 更新で常駐読み上げがオフになったとき気づけるよう、通知の許可を求める
                NotifyPermission.request(this);
                if (!SelectionReadService.isServiceEnabled(this)) {
                    Toast.makeText(this, "常駐読み上げがオフなので、まだ読みません。"
                                    + "画面の一番上のボタンからオンにしてください",
                            Toast.LENGTH_LONG).show();
                }
            }
            updateState();
            StatusWidgetProvider.refresh(this);
        });
        return s;
    }

    // ---- 声と速さ ----

    private void addVoiceAndSpeed(LinearLayout body) {
        LinearLayout card = Ui.card(body, "声と速さ");
        voiceRow = Ui.link(card, "", () -> openPage(VoiceSelectActivity.class));
        Ui.divider(card);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 12), 0);
        speedLabel = new TextView(this);
        speedLabel.setTextSize(16);
        speedLabel.setTextColor(getColor(R.color.ink));
        row.addView(speedLabel, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(stepButton("−", SPEED_STEP + "%遅くする", -1));
        row.addView(stepButton("＋", SPEED_STEP + "%速くする", 1));
        card.addView(row, Ui.matchWrap());

        speedBar = new SeekBar(this);
        speedBar.setMax(VoicePrefs.SPEED_MAX - VoicePrefs.SPEED_MIN);
        speedBar.setKeyProgressIncrement(SPEED_STEP);
        speedBar.setContentDescription("読み上げの速さ");
        // つまみの上下に余白を足し、指で触れる高さを48dpにする
        speedBar.setPadding(speedBar.getPaddingLeft(), Ui.dp(this, 15),
                speedBar.getPaddingRight(), Ui.dp(this, 15));
        speedBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) {
                    VoicePrefs.setSpeedPercent(MainActivity.this,
                            progress + VoicePrefs.SPEED_MIN);
                    updateSpeed();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        card.addView(speedBar, Ui.matchWrap());
        Button listen = Ui.secondary(card, "", () -> speaker.toggle(
                TestSpeaker.shortText(this)));
        speaker = new TestSpeaker(this, listen, "この声と速さで聞いてみる");
        Ui.note(card, "読書アプリの速さは、そのアプリで決めます。");
    }

    private Button stepButton(String text, String description, int direction) {
        Button b = Ui.button(this, text, R.color.soft, R.color.accent);
        b.setContentDescription(description);
        b.setPadding(0, 0, 0, 0);
        b.setTextSize(20);
        b.setOnClickListener(v -> {
            // 5%刻みの値にそろえながら動かす
            int now = VoicePrefs.speedPercent(this);
            int next = direction > 0 ? now / SPEED_STEP * SPEED_STEP + SPEED_STEP
                    : (now - 1) / SPEED_STEP * SPEED_STEP;
            VoicePrefs.setSpeedPercent(this, next);
            updateSpeed();
            b.announceForAccessibility(speedLabel.getText());
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                Ui.dp(this, 56), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(Ui.dp(this, 8));
        b.setLayoutParams(lp);
        return b;
    }

    /** 選択中の声を表示する（声の選択画面から戻ったとき onResume で更新）。 */
    private void updateVoice() {
        VoiceCatalog.Entry e = VoicePrefs.selectedEntry(this);
        voiceRow.setText(Ui.twoLines(this, "声: " + e.character + " " + e.styleName,
                "キャラの名前で探して選べます"));
        credit.setText(VoiceCatalog.creditFor(e.character)
                + "\n非公式の個人開発アプリです（MITライセンス）。"
                + "VOICEVOX公式とは無関係です。\nバージョン " + Ui.versionName(this));
    }

    private void updateSpeed() {
        int speed = VoicePrefs.speedPercent(this);
        speedLabel.setText("速さ: " + speed + "%");
        if (speedBar.getProgress() != speed - VoicePrefs.SPEED_MIN) {
            speedBar.setProgress(speed - VoicePrefs.SPEED_MIN);
        }
        // 何もしないと、目盛りの中の割合（100%の速さが20%）で読まれてしまう
        if (Build.VERSION.SDK_INT >= 30) speedBar.setStateDescription(speed + "%");
    }

    // ---- ほかの画面・クレジット ----

    private void addOtherPages(LinearLayout body) {
        LinearLayout card = Ui.card(body, "そのほか");
        // 不具合の連絡に使うので、いちばん開きやすい先頭に置く
        Ui.link(card, Ui.twoLines(this, "診断",
                        "読まない・読みすぎる理由を調べる"),
                () -> openPage(DiagActivity.class));
        Ui.divider(card);
        Ui.link(card, Ui.twoLines(this, "使い方と最初の設定",
                        "オンにする手順、読書アプリで使う手順"),
                () -> openPage(SetupActivity.class));
        Ui.divider(card);
        Ui.link(card, Ui.twoLines(this, "詳しい設定",
                        "自分の文章も読む、「読」の丸など"),
                () -> openPage(DetailSettingsActivity.class));
    }

    private void addFooter(LinearLayout body) {
        credit = Ui.note(body, "");
        ((LinearLayout.LayoutParams) credit.getLayoutParams()).topMargin =
                Ui.dp(this, 16);
    }

    private void openPage(Class<? extends Activity> page) {
        startActivity(new Intent(this, page));
    }

    @Override
    protected void onResume() {
        super.onResume();
        StatusWidgetProvider.refresh(this);
        updateState();
        updateVoice();
        updateSpeed();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode,
            String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        NotifyPermission.onResult(this, requestCode);
        updateState();
    }

    @Override
    protected void onDestroy() {
        speaker.shutdown();
        super.onDestroy();
    }
}
