package jp.boibokun.tts;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * ブラウザ等のテキスト選択メニュー（PROCESS_TEXT）と共有メニュー（SEND）から
 * テキストを受け取り、選択中の声で読み上げる画面。完了で自動的に閉じる。
 * 再生自体は TextPlayer（常駐読み上げと共通）。
 */
public class ReadTextActivity extends Activity {
    private TextView statusView;
    private TextPlayer player;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String text = extractText(getIntent());
        if (text == null || text.trim().isEmpty()) {
            finish();
            return;
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        statusView = new TextView(this);
        statusView.setText("読み上げ中…");
        statusView.setTextSize(18);
        root.addView(statusView);

        Button stopButton = new Button(this);
        stopButton.setText("停止");
        stopButton.setOnClickListener(v -> {
            if (player != null) player.stop();
            finish();
        });
        root.addView(stopButton);

        TextView bodyView = new TextView(this);
        bodyView.setText(text);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(bodyView);
        root.addView(scroll);
        setContentView(root);

        player = new TextPlayer(this, new TextPlayer.Listener() {
            @Override
            public void onProgress(int index, int total) {
                runOnUiThread(() -> statusView.setText(
                        "読み上げ中… (" + (index + 1) + "/" + total + ")"));
            }

            @Override
            public void onDone(Exception error) {
                if (error != null) {
                    runOnUiThread(() -> statusView.setText(
                            "読み上げに失敗しました: " + error.getMessage()));
                    new Thread(() -> {
                        try { Thread.sleep(1500); } catch (InterruptedException ignored) { }
                        if (!isFinishing()) runOnUiThread(ReadTextActivity.this::finish);
                    }).start();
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
