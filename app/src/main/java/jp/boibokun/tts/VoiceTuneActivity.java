package jp.boibokun.tts;

import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Switch;

import java.util.EnumMap;
import java.util.Map;

/**
 * 声の調整。抑揚・高さ・音量・間・疑問文の語尾を変える。
 * 「聞いてみる」は画面下に固定し、どの項目を動かしていてもすぐ試せる。
 */
public class VoiceTuneActivity extends BaseActivity {
    private final Map<VoiceTuning.Item, StepSlider> sliders =
            new EnumMap<>(VoiceTuning.Item.class);
    private Switch upspeak;
    private Button resetButton;
    private TestSpeaker speaker;
    /** 「標準に戻す」の前の調整。聞き比べて元に戻せるよう、画面を閉じるまで覚える。 */
    private VoiceTuning beforeReset;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = Ui.column(this);
        root.addView(Ui.header(this, "声の調整", true));
        LinearLayout body = Ui.scrollBody(this, root);

        Ui.note(body, "Muse・LINE・選んだ文字・読書アプリの、どれを読むときにも"
                + "効きます。変えると、次の読み上げから変わります。");

        LinearLayout voice = Ui.card(body, "声");
        slider(voice, VoiceTuning.Item.INTONATION, "弱くする", "強くする",
                "0%で棒読みになり、大きいほど声の上がり下がりがはっきりします。");
        Ui.divider(voice);
        slider(voice, VoiceTuning.Item.PITCH, "低くする", "高くする",
                "読書アプリでも高さを変えているときは、足し合わせた高さになります。");
        Ui.divider(voice);
        slider(voice, VoiceTuning.Item.VOLUME, "小さくする", "大きくする",
                "スマホの音量とは別です。100%より大きくすると、音が割れることが"
                        + "あります。");
        Ui.divider(voice);
        upspeak = Ui.toggle(voice, "疑問文の語尾を上げる",
                "「？」で終わる文の最後を、少しのばして高くします");
        upspeak.setOnCheckedChangeListener((v, on) -> {
            VoiceTuning now = VoicePrefs.tuning(this);
            if (now.upspeak != on) save(now.withUpspeak(on));
        });

        LinearLayout gaps = Ui.card(body, "間");
        slider(gaps, VoiceTuning.Item.GAP, "短くする", "長くする",
                "「。」「？」や改行のあとの間です。");
        Ui.divider(gaps);
        slider(gaps, VoiceTuning.Item.PAUSE, "短くする", "長くする",
                "文の途中で休む長さです。");
        Ui.divider(gaps);
        slider(gaps, VoiceTuning.Item.LEAD, "短くする", "長くする",
                "読み始めの音が欠けるときに長くします。続けて読んでいる間は"
                        + "入りません。");
        Ui.divider(gaps);
        Ui.note(gaps, "間は速さ100%のときの長さです。速く読むほど短くなります。");

        root.addView(bottomBar(), Ui.matchWrap());
        Ui.show(this, root);
        refresh();
    }

    private void slider(LinearLayout card, VoiceTuning.Item item,
            String down, String up, String note) {
        sliders.put(item, new StepSlider(card, item.name, item.name,
                item.name + "を" + down, item.name + "を" + up,
                item.min, item.max, item.step,
                () -> VoicePrefs.tuning(this).get(item),
                value -> save(VoicePrefs.tuning(this).with(item, value)),
                // 「標準」の2字が行の終わりで分かれないよう、つなぐ印を挟む
                value -> item.text(value)
                        + (value == item.standard ? "（標\u2060準）" : "")));
        // つまみの下の余白の分だけ、説明を近づける
        ((LinearLayout.LayoutParams) Ui.note(card, note).getLayoutParams())
                .topMargin = -Ui.dp(this, 6);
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
        resetButton = Ui.button(this, "", R.color.soft, R.color.accent);
        resetButton.setOnClickListener(v -> onReset());
        Button listen = Ui.button(this, "", R.color.accent, R.color.on_accent);
        speaker = new TestSpeaker(this, listen, "聞いてみる");
        listen.setOnClickListener(v -> speaker.toggle(TestSpeaker.TUNE_TEXT));
        row.addView(resetButton, half(0));
        row.addView(listen, half(Ui.dp(this, 8)));
        bar.addView(row, Ui.matchWrap());
        return bar;
    }

    private static LinearLayout.LayoutParams half(int marginStart) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        lp.setMarginStart(marginStart);
        return lp;
    }

    /** 標準に戻す。もう一度押すと、戻す前の調整になる（聞き比べ用）。 */
    private void onReset() {
        VoiceTuning now = VoicePrefs.tuning(this);
        if (!now.isStandard()) {
            beforeReset = now;
            VoicePrefs.setTuning(this, VoiceTuning.STANDARD);
        } else if (beforeReset != null) {
            VoicePrefs.setTuning(this, beforeReset);
        }
        refresh();
        resetButton.announceForAccessibility(
                VoicePrefs.tuning(this).isStandard() ? "標準に戻しました"
                        : "戻す前の調整にしました");
    }

    private void save(VoiceTuning tuning) {
        VoicePrefs.setTuning(this, tuning);
        refreshReset();
    }

    private void refresh() {
        for (StepSlider s : sliders.values()) s.refresh();
        upspeak.setChecked(VoicePrefs.tuning(this).upspeak);
        refreshReset();
    }

    private void refreshReset() {
        boolean standard = VoicePrefs.tuning(this).isStandard();
        resetButton.setText(standard && beforeReset != null
                ? "調整を元に戻す" : "標準に戻す");
        boolean usable = !standard || beforeReset != null;
        resetButton.setEnabled(usable);
        resetButton.setAlpha(usable ? 1f : 0.5f);
    }

    @Override
    protected void onDestroy() {
        speaker.shutdown();
        super.onDestroy();
    }
}
