package jp.boibokun.tts;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;

/**
 * 声を混ぜる（モーフィング、実験機能）。相手と割合を選び、元の声と
 * 混ぜた声を、画面下のボタンで聞き比べる。
 */
public class MixActivity extends BaseActivity {
    /** 聞き比べの文。母音も子音もかたよらないようにしてある。 */
    private static final String LISTEN_TEXT =
            "こんにちは。2つの声を混ぜて、読み上げのテストをしています。";

    private enum Sound { NONE, BASE, MIXED }

    private Switch onSwitch;
    private Button baseRow;
    private Button partnerRow;
    private StepSlider percent;
    private TextView status;
    private ProgressBar progress;
    private Button retry;
    private TextView rule;
    private TextView credit;
    private Button baseButton;
    private Button mixedButton;

    private TextPlayer player;
    private Sound playing = Sound.NONE;
    /** 止めた前の再生の終わりが、次の再生の表示を消さないための番号。 */
    private int generation;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = Ui.column(this);
        root.addView(Ui.header(this, "声を混ぜる", true));
        LinearLayout body = Ui.scrollBody(this, root);

        Ui.note(body, "2つの声の中間の音色で読みます（モーフィング、実験機能）。"
                + "高さや話し方は、元の声のままです。");
        LinearLayout card = Ui.card(body, null);
        onSwitch = Ui.toggle(card, "声を混ぜる", "オフなら、いつもの声で読みます");
        onSwitch.setOnCheckedChangeListener((v, on) -> {
            if (on == MixPrefs.isOn(this)) return;
            MixPrefs.setOn(this, on);
            MixMaker.ensure(this);
            refresh();
        });
        Ui.divider(card);
        baseRow = Ui.link(card, "", () -> startActivity(
                new Intent(this, VoiceSelectActivity.class)));
        Ui.divider(card);
        partnerRow = Ui.link(card, "", () -> startActivity(
                new Intent(this, VoiceSelectActivity.class)
                        .putExtra(VoiceSelectActivity.FOR_MIX, true)));
        Ui.divider(card);
        percent = new StepSlider(card, "割合", "相手の声を混ぜる割合",
                "相手の声を減らす", "相手の声を増やす",
                VoiceMix.MIN, VoiceMix.MAX, 5,
                () -> MixPrefs.percent(this),
                value -> MixPrefs.setPercent(this, value),
                value -> value + "%");
        Ui.note(card, "0%は元の声、100%は相手の音色です。");

        status = Ui.text(body, "");
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ((LinearLayout.LayoutParams) status.getLayoutParams()).topMargin =
                Ui.dp(this, 16);
        progress = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setContentDescription("準備の進みぐあい");
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.setMargins(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        body.addView(progress, lp);
        retry = Ui.secondary(body, "もう一度準備する", () -> {
            MixMaker.ensure(this);
            refresh();
        });
        rule = Ui.note(body, "");
        ((LinearLayout.LayoutParams) rule.getLayoutParams()).topMargin =
                Ui.dp(this, 12);
        credit = Ui.note(body, "");

        root.addView(bottomBar(), Ui.matchWrap());
        Ui.show(this, root);
        refresh();
    }

    private View bottomBar() {
        LinearLayout bar = Ui.column(this);
        bar.setBackgroundColor(getColor(R.color.card));
        View line = new View(this);
        line.setBackgroundColor(getColor(R.color.line));
        bar.addView(line, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 1)));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        baseButton = Ui.button(this, "", R.color.soft, R.color.accent);
        baseButton.setOnClickListener(v -> toggle(Sound.BASE));
        mixedButton = Ui.button(this, "", R.color.accent, R.color.on_accent);
        mixedButton.setOnClickListener(v -> toggle(Sound.MIXED));
        row.addView(baseButton, half(0));
        row.addView(mixedButton, half(Ui.dp(this, 8)));
        bar.addView(row, Ui.matchWrap());
        return bar;
    }

    private static LinearLayout.LayoutParams half(int marginStart) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        lp.setMarginStart(marginStart);
        return lp;
    }

    // ---- 聞き比べ ----

    private void toggle(Sound sound) {
        boolean stop = playing == sound;
        generation++;
        playing = Sound.NONE;
        if (stop) {
            player.stop();
            refreshButtons();
            return;
        }
        if (player == null) player = new TextPlayer(this, error -> { });
        int id = generation;
        playing = sound;
        // 声を指定して読むと、混ぜずにその声のまま鳴る
        player.start(LISTEN_TEXT,
                sound == Sound.BASE ? VoicePrefs.selectedEntry(this) : null,
                error -> runOnUiThread(() -> {
                    if (id != generation) return;
                    playing = Sound.NONE;
                    refreshButtons();
                    if (error != null) {
                        android.widget.Toast.makeText(this,
                                "声を出せませんでした。もう一度押してください。\n" + error,
                                android.widget.Toast.LENGTH_LONG).show();
                    }
                }));
        refreshButtons();
    }

    private void stopSound() {
        generation++;
        playing = Sound.NONE;
        if (player != null) player.stop();
    }

    // ---- 表示 ----

    private void refresh() {
        VoiceCatalog.Entry base = VoicePrefs.selectedEntry(this);
        VoiceCatalog.Entry partner = MixPrefs.partner(this);
        boolean on = MixPrefs.isOn(this);
        onSwitch.setChecked(on);
        baseRow.setText(Ui.twoLines(this, "元の声: " + name(base),
                "ふだんの読み上げに使う声です"));
        boolean possible = MixRules.hasPartner(base);
        partnerRow.setText(Ui.twoLines(this, "混ぜる相手: "
                        + (partner != null ? name(partner)
                        : possible ? "まだ選んでいません" : "なし"),
                possible ? "混ぜられる声だけが出ます" : "この声は混ぜられません"));
        partnerRow.setEnabled(possible);
        partnerRow.setAlpha(possible ? 1f : 0.5f);
        percent.refresh();
        rule.setText(ruleText(base));
        credit.setText(partner == null ? VoiceCatalog.creditFor(base.character)
                : credits(base, partner));

        MixMaker.State making = MixMaker.state();
        boolean mine = making != null && partner != null && making.isFor(base, partner);
        boolean waiting = on && mine && making.error == null;
        boolean failed = on && mine && making.error != null;
        String text = "";
        if (on && !possible) {
            text = "この声は混ぜられないので、いつもの声で読みます。";
        } else if (on && partner == null) {
            text = "混ぜる相手を選んでください。それまでは、いつもの声で読みます。";
        } else if (failed) {
            text = "準備できませんでした。いつもの声で読みます。\n" + making.error;
        } else if (waiting) {
            text = "準備しています（" + making.progress + "%）。終わるまでは、"
                    + "いつもの声で読みます。初めての組み合わせのときだけ、"
                    + "1〜2分かかります。";
        } else if (!on && partner != null) {
            text = "「声を混ぜる」をオンにすると、聞き比べられます。";
        } else if (MixPrefs.current(this) != null) {
            text = "準備できました。次に読む文から、混ぜた声になります。";
        }
        if (!text.contentEquals(status.getText())) status.setText(text);
        status.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        progress.setVisibility(waiting ? View.VISIBLE : View.GONE);
        if (waiting) progress.setProgress(making.progress);
        retry.setVisibility(failed ? View.VISIBLE : View.GONE);
        refreshButtons();
    }

    private void refreshButtons() {
        baseButton.setText(playing == Sound.BASE ? "止める" : "元の声を聞く");
        mixedButton.setText(playing == Sound.MIXED ? "止める" : "混ぜた声を聞く");
        boolean usable = playing == Sound.MIXED || MixPrefs.current(this) != null;
        mixedButton.setEnabled(usable);
        mixedButton.setAlpha(usable ? 1f : 0.5f);
    }

    private static String name(VoiceCatalog.Entry e) {
        return e.character + " " + e.styleName;
    }

    private static String ruleText(VoiceCatalog.Entry base) {
        String head = "混ぜられる相手は、キャラごとに公式の決まりがあります。";
        switch (MixRules.permitOf(base.character)) {
            case ALL:
                return head + base.character + "は、混ぜることに制限の無い"
                        + "キャラとなら、だれとでも混ぜられます。";
            case SELF_ONLY:
                return head + base.character + "は、同じ" + base.character
                        + "の別の声とだけ混ぜられます。";
            default:
                return head + base.character + "は、ほかの声と混ぜられません。";
        }
    }

    /** 両方のキャラのクレジット。同じキャラどうしなら1つ。 */
    static String credits(VoiceCatalog.Entry base, VoiceCatalog.Entry partner) {
        String a = VoiceCatalog.creditFor(base.character);
        String b = VoiceCatalog.creditFor(partner.character);
        return a.equals(b) ? a : a + "、" + b;
    }

    @Override
    protected void onResume() {
        super.onResume();
        MixMaker.listen(this::refresh);
        MixMaker.ensure(this);
        refresh();
    }

    @Override
    protected void onPause() {
        MixMaker.listen(null);
        stopSound();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (player != null) player.shutdown();
        super.onDestroy();
    }
}
