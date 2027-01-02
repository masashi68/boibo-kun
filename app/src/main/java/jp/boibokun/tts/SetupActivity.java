package jp.boibokun.tts;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 使い方と最初の設定。順番にやることを並べ、できているかをその場で示す。
 * 設定アプリから戻るたびに onResume で確かめ直す。
 */
public class SetupActivity extends BaseActivity {
    private TestSpeaker speaker;
    private TextView voiceStep;
    private TextView serviceStep;
    private LinearLayout serviceHelp;
    private Button serviceOpen;
    private TextView appStep;
    private TextView notifyStep;
    private Button notifyButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout body = Ui.page(this, "使い方と最初の設定", true);

        LinearLayout voice = Ui.card(body, "最初の設定");
        voiceStep = Ui.label(voice, "");
        Ui.note(voice, "最初の1回は声の準備があるので、少し時間がかかります。");
        Button listen = Ui.secondary(voice, "",
                () -> speaker.toggle(TestSpeaker.shortText(this)));
        speaker = new TestSpeaker(this, listen, "聞いてみる");

        LinearLayout service = Ui.card(body, null);
        serviceStep = Ui.label(service, "");
        Ui.note(service, "MuseやLINEを自動で読む、ほかのアプリで選んだ文字を読む、"
                + "の両方に必要です。");
        serviceHelp = Ui.column(this);
        service.addView(serviceHelp, Ui.matchWrap());
        Ui.text(serviceHelp, "1. 下の「ユーザー補助設定を開く」を押す\n"
                + "2.「インストール済みアプリ」（または「ダウンロードしたアプリ」）を開く\n"
                + "3.「読み上げボイボ君（常駐読み上げ）」をオンにする");
        Ui.primary(serviceHelp, "ユーザー補助設定を開く",
                () -> Ui.openAccessibilitySettings(this));
        Ui.label(serviceHelp, "「制限付き設定」と出てオンにできないとき");
        Ui.text(serviceHelp, "1. 下の「アプリ情報を開く」を押す\n"
                + "2. 右上のメニュー（︙）から「制限付き設定を許可」を選ぶ\n"
                + "3. もう一度、上の手順でオンにする");
        Ui.secondary(serviceHelp, "アプリ情報を開く", () -> Ui.open(this,
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null))));
        serviceOpen = Ui.secondary(service, "ユーザー補助設定を開く",
                () -> Ui.openAccessibilitySettings(this));

        LinearLayout app = Ui.card(body, null);
        appStep = Ui.label(app, "");
        Ui.note(app, "最初の画面の「Muse」「LINE」のスイッチをオンにします。"
                + "オンにしたとき見えている文章は読まず、次に届いた分から読みます。");

        LinearLayout notify = Ui.card(body, null);
        notifyStep = Ui.label(notify, "");
        Ui.note(notify, "アプリを更新すると、Androidが常駐読み上げをオフにすることが"
                + "あります。通知を許可しておくと、オフになったときに気づけます。");
        notifyButton = Ui.secondary(notify, "通知を許可する",
                () -> NotifyPermission.requestByButton(this));

        LinearLayout use = Ui.card(body, "使い方");
        Ui.label(use, "選んだ文字を読む");
        Ui.note(use, "ブラウザなどで文字を選ぶと「読む」ボタンが出ます。押すと読み、"
                + "もう一度押すと止まります。ボタンは指で動かせます。\n"
                + "ボタンが出ないアプリでは、文字を選んだときのメニューか「共有」から"
                + "「読み上げボイボ君で読む」を選びます。");
        Ui.label(use, "オンかオフかを見分ける");
        Ui.note(use, "画面の端に、いまの声のキャラの丸が出ます。輪が緑なら待っているところ、"
                + "オレンジなら読んでいるところです。丸が無ければ常駐読み上げがオフです"
                + "（「詳しい設定」で丸を消したときを除く）。丸は指で動かせ、"
                + "押すとこのアプリが開きます。このアプリを開いている間は出ません。\n"
                + "ホーム画面にウィジェット「読み上げ状態」を置くと、"
                + "オフのときも分かります。");
        Ui.label(use, "ユーザー補助のショートカットはオフに");
        Ui.note(use, "画面の端に出るユーザー補助のショートカットボタンは、"
                + "オンとオフの見た目が同じで、間違って押すと読み上げが止まります。"
                + "ユーザー補助設定で、ショートカットだけオフにするのがおすすめです。");
        Ui.label(use, "うまく読まないとき");
        Ui.note(use, "画面に出た文字を拾って読むため、同じ文を2回読んだり、"
                + "返事ではない文字を読んだりすることがあります。Muse側の読み上げ音声と"
                + "重なることもあります。最初の画面の「診断」に、読んだ・読まなかった"
                + "理由が残ります。");

        LinearLayout engine = Ui.card(body, "読書アプリで使う");
        Ui.text(engine, "1. 下の「TTS設定を開く」を押す\n"
                + "　（設定 > ユーザー補助 > テキスト読み上げ でも開けます）\n"
                + "2.「優先するエンジン」で「読み上げボイボ君」を選ぶ\n"
                + "3. 読書アプリで好みの速さにして再生する");
        Ui.note(engine, "声はこのアプリで選んだもの、速さは読書アプリで決めたものに"
                + "なります。");
        Ui.secondary(engine, "TTS設定を開く", this::openTtsSettings);
        update();
    }

    private void openTtsSettings() {
        try {
            startActivity(new Intent("com.android.settings.TTS_SETTINGS"));
        } catch (Exception e) {
            Ui.openAccessibilitySettings(this);
        }
    }

    private void update() {
        String engine = VoicevoxEngine.initState;
        voiceStep.setText(step(1, "声が出るか確かめる",
                "初期化失敗".equals(engine) ? "失敗（理由は「診断」）"
                        : VoicevoxEngine.isInitialized() ? "声の準備ずみ" : null));
        boolean on = SelectionReadService.isServiceEnabled(this);
        serviceStep.setText(step(2, "常駐読み上げをオンにする", on ? "オン" : "まだオフ"));
        serviceHelp.setVisibility(on ? View.GONE : View.VISIBLE);
        serviceOpen.setVisibility(on ? View.VISIBLE : View.GONE);
        SharedPreferences prefs = getSharedPreferences(
                SelectionReadService.AUTO_PREFS, MODE_PRIVATE);
        String apps = HomeState.apps(
                prefs.getBoolean(SelectionReadService.AUTO_KEY, false),
                prefs.getBoolean(SelectionReadService.AUTO_LINE_KEY, false));
        appStep.setText(step(3, "自動で読むアプリを選ぶ",
                apps.isEmpty() ? "まだなし" : apps + "がオン"));
        boolean can = SelectionReadService.canPostNotifications(this);
        notifyStep.setText(step(4, "オフになったら通知で知らせる",
                Build.VERSION.SDK_INT < 33 ? "設定は不要" : can ? "許可ずみ" : "まだ"));
        notifyButton.setVisibility(can ? View.GONE : View.VISIBLE);
    }

    private CharSequence step(int number, String what, String state) {
        return Ui.twoLines(this, number + ". " + what,
                state == null ? null : "いま: " + state);
    }

    @Override
    protected void onResume() {
        super.onResume();
        update();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode,
            String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        NotifyPermission.onResult(this, requestCode);
        update();
    }

    @Override
    protected void onDestroy() {
        speaker.shutdown();
        super.onDestroy();
    }
}
