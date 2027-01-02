package jp.boibokun.tts;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.LeadingMarginSpan;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * 診断。読む・読まないの判定の記録を、できるだけ1枚の画像に収まるように
 * 小さめの字で詰めて並べる。設定の画面と分かれたので、画像だけで状況が
 * 分かるよう、バージョンと今の設定も先頭に出す。
 */
public class DiagActivity extends BaseActivity {
    private static final String NONE = "まだ記録がありません";

    private TextView summary;
    private TextView judge;
    private TextView talk;
    private TextView play;
    private TextView skip;
    private TextView reader;
    private TextView synth;
    private TestSpeaker speaker;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout header = Ui.header(this, "診断", true);
        Button refresh = Ui.button(this, "更新", R.color.soft, R.color.accent);
        refresh.setContentDescription("診断を更新");
        refresh.setOnClickListener(v -> update());
        header.addView(refresh);
        LinearLayout body = Ui.page(this, header);

        LinearLayout log = Ui.card(body, null);
        ((LinearLayout.LayoutParams) log.getLayoutParams()).topMargin = 0;
        summary = lines(log);
        judge = section(log, "自動読み上げ診断（直近の判定）");
        talk = section(log, "トーク名判定（直近5行）");
        play = section(log, "Muse再生開始（直近10行）");
        skip = section(log, "Museで読まなかった文（直近6行）");
        reader = section(log, "小説アプリなどからの読み上げ（直近5回、単位はミリ秒）");
        synth = section(log, "声の合成");

        LinearLayout tools = Ui.card(body, "調べるとき");
        Ui.note(tools, "おかしいと思ったら、すぐにこの画面を開いて画像を残すと、"
                + "理由を調べられます。古い記録から消えていきます。");
        Button test = Ui.secondary(tools, "",
                () -> speaker.toggle(TestSpeaker.longText(this)));
        speaker = new TestSpeaker(this, test, "");
        Ui.note(tools, "読み終わってから「更新」を押すと、合成にかかった時間が出ます。");
        Ui.divider(tools);
        DetailSettingsActivity.prefSwitch(tools,
                getSharedPreferences(SelectionReadService.AUTO_PREFS, MODE_PRIVATE),
                SelectionReadService.DIAG_LINE_BODY_KEY, false,
                "LINEの本文も診断に残す",
                "オフなら文字数だけ。オンの間の画像には、相手の発言が写ります");
        update();
    }

    private TextView section(LinearLayout card, String title) {
        TextView t = lines(card);
        t.setText(title);
        t.setTextSize(12);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(getColor(R.color.accent));
        Ui.heading(t);
        ((LinearLayout.LayoutParams) t.getLayoutParams()).topMargin = Ui.dp(this, 6);
        return lines(card);
    }

    private TextView lines(LinearLayout card) {
        TextView t = Ui.text(card, "");
        t.setTextSize(11);
        t.setLineSpacing(0, 1f);
        // 日本語の字が入ると行間が広がるのを止め、1枚に入る行を増やす
        if (Build.VERSION.SDK_INT >= 28) t.setFallbackLineSpacing(false);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) t.getLayoutParams();
        lp.setMargins(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        return t;
    }

    /** 2段目以降を字下げし、どこからが次の記録かを見やすくする。 */
    private CharSequence log(String s, String empty) {
        if (s == null || s.isEmpty()) return empty;
        SpannableString out = new SpannableString(s);
        int from = 0;
        while (from < s.length()) {
            int to = s.indexOf('\n', from);
            to = to < 0 ? s.length() : to + 1;
            out.setSpan(new LeadingMarginSpan.Standard(0, Ui.dp(this, 10)),
                    from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            from = to;
        }
        return out;
    }

    private void update() {
        SharedPreferences d = getSharedPreferences(
                SelectionReadService.DIAG_PREFS, MODE_PRIVATE);
        summary.setText(log(summaryText(), ""));
        judge.setText(log(d.getString(SelectionReadService.DIAG_LOG_KEY, ""),
                NONE + "（常駐読み上げをオンにして他のアプリを開くと記録されます）"));
        talk.setText(log(d.getString(SelectionReadService.DIAG_TALK_LOG_KEY, ""), NONE));
        play.setText(log(d.getString(SelectionReadService.DIAG_PLAY_LOG_KEY, ""), NONE));
        skip.setText(log(d.getString(SelectionReadService.DIAG_SKIP_LOG_KEY, ""), NONE));
        reader.setText(log(getSharedPreferences("diag", MODE_PRIVATE)
                .getString(BoiboTtsService.TTS_LOG_KEY, ""), NONE));
        synth.setText(log(synthText(), ""));
        speaker.setIdleText("テスト読み上げ（" + VoicePrefs.speedPercent(this) + "%）");
    }

    private String summaryText() {
        SharedPreferences p = getSharedPreferences(
                SelectionReadService.AUTO_PREFS, MODE_PRIVATE);
        VoiceCatalog.Entry e = VoicePrefs.selectedEntry(this);
        String pkg = p.getString(SelectionReadService.AUTO_PACKAGE_KEY, "");
        String tuned = VoicePrefs.tuning(this).summary();
        String yomi = YomiDict.get(this).summary();
        VoiceCatalog.Entry partner = MixPrefs.isOn(this) ? MixPrefs.partner(this) : null;
        return "バージョン: " + Ui.versionName(this)
                + "\n常駐 " + onOff(SelectionReadService.isServiceEnabled(this))
                + " / Muse " + onOff(p.getBoolean(SelectionReadService.AUTO_KEY, false))
                + " / LINE " + onOff(p.getBoolean(
                        SelectionReadService.AUTO_LINE_KEY, false))
                + " / 自分の文章 " + onOff(p.getBoolean(
                        SelectionReadService.AUTO_OWN_KEY, false))
                + " / " + e.character + " " + e.styleName
                + " " + VoicePrefs.speedPercent(this) + "%"
                + (tuned.isEmpty() ? "" : " / 調整 " + tuned)
                + (yomi.isEmpty() ? "" : " / 読み " + yomi)
                + (partner == null ? "" : " / 混ぜる " + partner.character + " "
                        + partner.styleName + " " + MixPrefs.percent(this) + "%"
                        + (MixPrefs.current(this) == null ? "（準備中）" : ""))
                + (pkg == null || pkg.isEmpty() ? "" : " / 対象 " + pkg);
    }

    private static String onOff(boolean on) {
        return on ? "オン" : "オフ";
    }

    /** 直近の合成実績。RTFが 100/速度% を超えると合成が再生に追いつかない。 */
    private String synthText() {
        SharedPreferences p = getSharedPreferences("diag", MODE_PRIVATE);
        String error = p.getString("autoInitError", "");
        String init = "自動初期化: " + p.getString("autoInitState", "未初期化")
                + "（" + p.getLong("autoInitMs", 0) + " ms"
                + (p.getBoolean("autoInitReextracted", false) ? "・再展開あり" : "")
                + "）"
                + (error == null || error.isEmpty() ? ""
                        : "\n自動初期化エラー: " + error);
        long synthMs = p.getLong("lastSynthMs", -1);
        if (synthMs < 0) {
            return "まだ合成実績なし（テスト読み上げか読書アプリで再生後に更新）\n" + init;
        }
        int speed = VoicePrefs.speedPercent(this);
        return String.format(Locale.US,
                "直近の1文: 合成時間 %d ms / 音声長 %.2f 秒 / RTF %.2f"
                        + " / 文字数 %d / CPUスレッド %d\n"
                        + "直近リクエスト: %d文字・%d文 / 前回完了からの間隔 %d ms\n"
                        + "※RTF>%.2fだと%d%%再生に合成が追いつかず文間に待ちが出ます\n",
                synthMs,
                p.getFloat("lastAudioSec", -1),
                p.getFloat("lastRtf", -1),
                p.getInt("lastChars", -1),
                p.getInt("cpuThreads", -1),
                p.getInt("lastRequestChars", -1),
                p.getInt("lastRequestSentences", -1),
                p.getLong("lastGapMs", -1),
                100.0 / speed, speed) + init;
    }

    @Override
    protected void onResume() {
        super.onResume();
        update();
    }

    @Override
    protected void onDestroy() {
        speaker.shutdown();
        super.onDestroy();
    }
}
