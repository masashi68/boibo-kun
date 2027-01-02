package jp.boibokun.tts;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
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
 * 診断（DiagActivity）、アプリの更新（UpdateActivity）。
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
    private LinearLayout updateBox;
    private TextView updateTitle;
    private Button updateRow;
    /** この画面を開いてから、もう触ったか。 */
    private boolean touched;
    private Switch museSwitch;
    private Switch lineSwitch;
    private Button voiceRow;
    private StepSlider speed;
    private Button tuneRow;
    private Button mixRow;
    private TextView credit;
    private TestSpeaker speaker;
    private HomeState state;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(SelectionReadService.AUTO_PREFS, MODE_PRIVATE);
        LinearLayout body = Ui.page(this, "読み上げボイボ君", false);
        addState(body);
        addUpdate(body);
        addAutoRead(body);
        addVoiceAndSpeed(body);
        addOtherPages(body);
        addFooter(body);
        updateState();
        updateVoice();
        updateTuning();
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

        Ui.stateColors(stateCard, state.kind, stateTitle, stateDetail);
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

    // ---- 新しい版のお知らせ ----

    /** 枠の場所だけを取っておく。中身は、新しい版があるときに初めて作る。 */
    private void addUpdate(LinearLayout body) {
        updateBox = Ui.column(this);
        body.addView(updateBox, Ui.matchWrap());
    }

    private void updateNotice() {
        Release latest = Updates.notice(this);
        updateRow.setText(Ui.twoLines(this, "アプリの更新", latest != null
                ? "新しい版 v" + latest.version + " があります"
                : "新しい版があるか確かめる"));
        if (latest == null) {
            updateBox.setVisibility(View.GONE);
            return;
        }
        // 触り始めてから枠が増えると、下のスイッチがずれて押し間違える。
        // そのときは、次にこの画面を開いたときに出す
        if (touched && updateBox.getVisibility() == View.GONE) return;
        if (updateTitle == null) {
            LinearLayout card = Ui.card(updateBox, null);
            updateTitle = Ui.label(card, "");
            Ui.text(card, "いまは " + Ui.versionName(this) + " です。");
            Ui.secondary(card, "更新の画面を開く",
                    () -> openPage(UpdateActivity.class));
        }
        updateBox.setVisibility(View.VISIBLE);
        setIfChanged(updateTitle, "新しい版 v" + latest.version + " があります");
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        touched = true;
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
        voiceRow.setCompoundDrawablePadding(Ui.dp(this, 12));
        Ui.divider(card);

        speed = new StepSlider(card, "速さ", "読み上げの速さ",
                SPEED_STEP + "%遅くする", SPEED_STEP + "%速くする",
                VoicePrefs.SPEED_MIN, VoicePrefs.SPEED_MAX, SPEED_STEP,
                () -> VoicePrefs.speedPercent(this),
                value -> VoicePrefs.setSpeedPercent(this, value),
                value -> value + "%");
        Button listen = Ui.secondary(card, "", () -> speaker.toggle(
                TestSpeaker.shortText(this)));
        speaker = new TestSpeaker(this, listen, "この声と速さで聞いてみる");
        Ui.note(card, "読書アプリの速さは、そのアプリで決めます。");
        Ui.divider(card);
        tuneRow = Ui.link(card, "", () -> openPage(VoiceTuneActivity.class));
        Ui.divider(card);
        Ui.link(card, Ui.twoLines(this, "読み間違いを直す",
                        "ユーザー辞書に読みを登録します"),
                () -> openPage(YomiActivity.class));
        Ui.divider(card);
        mixRow = Ui.link(card, "", () -> openPage(MixActivity.class));
    }

    /** 選択中の声を表示する（声の選択画面から戻ったとき onResume で更新）。 */
    private void updateVoice() {
        VoiceCatalog.Entry e = VoicePrefs.selectedEntry(this);
        voiceRow.setText(Ui.twoLines(this, "声: " + e.character + " " + e.styleName,
                "名前や話し方で探して選べます"));
        voiceRow.setCompoundDrawablesRelative(FaceIcon.forRow(this, e.character), null,
                voiceRow.getCompoundDrawablesRelative()[2], null);
        VoiceCatalog.Entry partner = MixPrefs.isOn(this) ? MixPrefs.partner(this) : null;
        mixRow.setText(Ui.twoLines(this, "声を混ぜる: "
                        + (partner != null ? partner.character + " " + partner.styleName
                                + " " + MixPrefs.percent(this) + "%"
                        : MixPrefs.isOn(this) ? "相手を選んでください" : "オフ"),
                partner != null && MixPrefs.current(this) == null
                        ? "準備中です。終わるまでは、いつもの声で読みます"
                        : "2つの声の中間の音色で読みます（実験機能）"));
        credit.setText((partner != null ? MixActivity.credits(e, partner)
                : VoiceCatalog.creditFor(e.character))
                + "\n非公式の個人開発アプリです（MITライセンス）。"
                + "VOICEVOX公式とは無関係です。\nバージョン " + Ui.versionName(this));
    }

    private void updateTuning() {
        String changed = VoicePrefs.tuning(this).summary();
        tuneRow.setText(Ui.twoLines(this,
                changed.isEmpty() ? "声の調整: 標準" : "声の調整: 変更あり",
                changed.isEmpty() ? "抑揚・高さ・音量・間などを変えられます" : changed));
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
                        "自分の文章も読む、画面の端の丸など"),
                () -> openPage(DetailSettingsActivity.class));
        Ui.divider(card);
        updateRow = Ui.link(card, "", () -> openPage(UpdateActivity.class));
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
        // 準備の途中でアプリが終わっていたら、ここで続きを始める
        MixMaker.ensure(this);
        updateVoice();
        speed.refresh();
        updateTuning();
        touched = false;
        Updates.watch(this, this::updateNotice);
        updateNotice();
        // 画面が出るのを待たせないよう、描いた後に調べ始める
        updateBox.post(() -> Updates.checkDaily(this));
    }

    @Override
    protected void onPause() {
        Updates.unwatch(this);
        super.onPause();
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
