package jp.boibokun.tts;

import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * アプリの更新。新しい版があるかと、次に押すものを一番上に1つだけ出す。
 * 中身は Updates（調べる・ダウンロードする・Androidに渡す）と
 * UpdateState（画面の言葉）にある。
 */
public class UpdateActivity extends BaseActivity {
    private LinearLayout card;
    private TextView title;
    private TextView detail;
    private ProgressBar progress;
    private Button mainButton;
    private Button subButton;
    private LinearLayout firstTime;
    private TextView askedAt;
    private UpdateState state;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout body = Ui.page(this, "アプリの更新", true);

        card = Ui.card(body, null);
        ((LinearLayout.LayoutParams) card.getLayoutParams()).topMargin = 0;
        title = Ui.label(card, "");
        title.setTextSize(20);
        // 進みぐあいの数字まで読み上げ続けないよう、見出しだけを画面読み上げに伝える
        title.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        detail = Ui.text(card, "");
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setContentDescription("ダウンロードの進みぐあい");
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.setMargins(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 4));
        card.addView(progress, lp);
        mainButton = Ui.primary(card, "", this::onButton);
        subButton = Ui.secondary(card, "", this::onButton);
        // この枠の色の上でも、ボタンだと分かるように白くする
        subButton.setBackground(Ui.ripple(this, getColor(R.color.card), 24));

        LinearLayout after = Ui.card(body, "更新すると");
        Ui.text(after, "設定、選んだ声、登録した言葉、既読履歴は、そのまま残ります。");
        Ui.text(after, "更新のあと、Androidが常駐読み上げをオフにすることがあります。"
                + "終わったら、このアプリを開いてください。オフになっていれば、"
                + "一番上に戻し方が出ます。");
        firstTime = Ui.column(this);
        after.addView(firstTime, Ui.matchWrap());
        Ui.label(firstTime, "はじめて更新するとき");
        Ui.text(firstTime, "Androidに、このアプリからのインストールは許可されていないと"
                + "言われます。「設定」を押し、「この提供元のアプリを許可」をオンにして"
                + "戻ると、続きができます。");
        Ui.divider(after);
        Ui.link(after, Ui.twoLines(this, "変更点を見る",
                        "GitHubの公開ページを、スマホのブラウザで開きます"),
                () -> {
                    Release latest = Updates.latest(this);
                    Ui.openWeb(this, latest == null ? Release.PAGES : latest.page());
                });

        LinearLayout how = Ui.card(body, "新しい版の確かめ方");
        Switch auto = Ui.toggle(how, "自動で確かめる",
                "このアプリを開いたとき、1日1回まで。あれば最初の画面でお知らせします");
        auto.setChecked(Updates.isAuto(this));
        auto.setOnCheckedChangeListener((v, on) -> Updates.setAuto(this, on));
        Ui.note(how, "GitHubの公開ページに、最新の版の番号を聞くだけです。"
                + "読んだ文章や設定、使い方は送りません。GitHubには、"
                + "Webページを見るときと同じように、接続元のIPアドレスが伝わります。");
        askedAt = Ui.note(how, "");
    }

    private void update() {
        state = Updates.state(this);
        Ui.stateColors(card, state.kind, title, detail);
        if (!state.title.contentEquals(title.getText())) title.setText(state.title);
        detail.setText(state.detail);
        int percent = Updates.percent(this);
        progress.setVisibility(percent < 0 ? View.GONE : View.VISIBLE);
        progress.setProgress(Math.max(0, percent));
        // 更新へ進むボタンだけを目立たせる
        boolean main = state.next == UpdateState.Next.DOWNLOAD
                || state.next == UpdateState.Next.INSTALL;
        mainButton.setVisibility(main ? View.VISIBLE : View.GONE);
        subButton.setVisibility(main || state.next == UpdateState.Next.NONE
                ? View.GONE : View.VISIBLE);
        (main ? mainButton : subButton).setText(state.button);
        firstTime.setVisibility(getPackageManager().canRequestPackageInstalls()
                ? View.GONE : View.VISIBLE);
        long at = Updates.askedAt(this);
        askedAt.setText("最後に確かめた時刻: " + (at == 0 ? "まだありません"
                : new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.JAPAN)
                        .format(new Date(at))));
    }

    private void onButton() {
        switch (state.next) {
            case CHECK: Updates.checkNow(this); break;
            case DOWNLOAD:
            case INSTALL: Updates.download(this); break;
            case CANCEL: Updates.cancel(); break;
            default: break;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        Updates.watch(this, this::update);
        update();
        Updates.checkDaily(this);
    }

    @Override
    protected void onPause() {
        Updates.unwatch(this);
        super.onPause();
    }
}
