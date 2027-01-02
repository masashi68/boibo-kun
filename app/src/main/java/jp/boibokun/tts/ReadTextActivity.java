package jp.boibokun.tts;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * ブラウザ等のテキスト選択メニュー（PROCESS_TEXT）と共有メニュー（SEND）から
 * テキストを受け取り、選択中の声で読み上げる画面。読み終わると自動で閉じ、
 * 失敗したときは理由を見せたまま閉じない。
 * 再生自体は TextPlayer（常駐読み上げと共通）。
 */
public class ReadTextActivity extends Activity {
    private TextView statusView;
    private TextPlayer player;
    private Button stopButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String text = extractText(getIntent());
        if (text == null || text.trim().isEmpty()) {
            finish();
            return;
        }

        LinearLayout root = Ui.column(this);
        root.addView(Ui.header(this, "読み上げ", false));
        statusView = Ui.text(root, "声を準備しています…");
        statusView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        LinearLayout body = Ui.column(this);
        Ui.text(body, text);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body, Ui.matchWrap());
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 長い文でも押せるよう、止めるボタンはいつも画面の下に置く
        stopButton = Ui.primary(root, "止める", () -> {
            if (player != null) player.stop();
            finish();
        });
        Ui.show(this, root);

        player = new TextPlayer(this, new TextPlayer.Listener() {
            @Override
            public void onProgress(int index, int total) {
                runOnUiThread(() -> statusView.setText(
                        "読み上げ中… (" + (index + 1) + "/" + total + ")"));
            }

            @Override
            public void onDone(Exception error) {
                if (error != null) {
                    // 理由を読めるよう、失敗したときは自動で閉じない
                    runOnUiThread(() -> {
                        statusView.setText("読み上げに失敗しました: " + error.getMessage());
                        statusView.setTextColor(getColor(R.color.warn_ink));
                        stopButton.setText("閉じる");
                    });
                } else if (!isFinishing()) {
                    runOnUiThread(ReadTextActivity.this::finish);
                }
            }
        });
        player.start(text);
    }

    private String extractText(Intent intent) {
        if (intent == null) return null;
        String action = intent.getAction();
        CharSequence cs = null;
        if (Intent.ACTION_PROCESS_TEXT.equals(action)) {
            // EXTRA_PROCESS_TEXT_READONLY の有無によらず読むだけ。結果は返さない。
            cs = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
        } else if (Intent.ACTION_SEND.equals(action)) {
            cs = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        }
        return cs != null ? cs.toString() : null;
    }

    @Override
    protected void onDestroy() {
        if (player != null) player.shutdown();
        super.onDestroy();
    }
}
