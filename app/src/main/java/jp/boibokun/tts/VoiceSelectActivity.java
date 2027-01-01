package jp.boibokun.tts;

import android.app.Activity;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * 声の選択画面（メイン画面から分離）。
 * 行タップ=選択、行右の「試聴」ボタン=選択を変えずにその声でサンプル再生。
 * 未ダウンロードの声は試聴でダウンロード→完了後に自動で試聴する（選択は変えない）。
 */
public class VoiceSelectActivity extends Activity {
    private static final String PREVIEW_TEXT = "こんにちは、読み上げのテストなのだ。";

    private TextView status;
    private LinearLayout voiceList;
    private TextView barLabel;
    private Button barPreviewButton;
    /** 下部バーが対象とする声（最後にタップ/選択/試聴した声）。 */
    private VoiceCatalog.Entry focusedEntry;
    private volatile boolean downloading = false;
    private volatile int downloadingStyleId = -1;

    // 試聴状態。世代番号で、止めた旧再生の onDone が新再生を消さないようにする。
    private TextPlayer previewPlayer;
    private volatile int previewingStyleId = -1;
    private volatile int previewGeneration = 0;
    /** 画面が前面にあるか。ダウンロード完了後の自動試聴は前面のときだけ行う。 */
    private volatile boolean foreground = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("声の選択");
        title.setTextSize(24);
        layout.addView(title);

        TextView note = new TextView(this);
        note.setText("ずんだもん同梱、他は公式リリースからダウンロード。\n"
                + "行タップで選択、「試聴」で選択を変えずに聞き比べできます。");
        layout.addView(note);

        status = new TextView(this);
        layout.addView(status);
        updateStatusSelected();

        Button backButton = new Button(this);
        backButton.setText("戻る");
        backButton.setOnClickListener(v -> finish());
        layout.addView(backButton);

        voiceList = new LinearLayout(this);
        voiceList.setOrientation(LinearLayout.VERTICAL);
        layout.addView(voiceList);
        focusedEntry = VoicePrefs.selectedEntry(this);
        refreshVoiceList();

        ScrollView scroll = new ScrollView(this);
        scroll.addView(layout, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 下部フローティング試聴バー: スクロール中でも最後に触れた声をすぐ試聴できる
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(pad, pad / 2, pad, pad / 2);
        bar.setBackgroundColor(0xFFEEEEEE);
        barLabel = new TextView(this);
        bar.addView(barLabel, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        barPreviewButton = new Button(this);
        barPreviewButton.setOnClickListener(v -> {
            if (focusedEntry != null) onPreviewClicked(focusedEntry);
        });
        bar.addView(barPreviewButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(root);
        updateBar();
    }

    @Override
    protected void onResume() {
        super.onResume();
        foreground = true;
    }

    @Override
    protected void onPause() {
        foreground = false;
        super.onPause();
        stopPreview();
    }

    @Override
    protected void onDestroy() {
        foreground = false;
        stopPreview();
        if (previewPlayer != null) {
            previewPlayer.shutdown();
            previewPlayer = null;
        }
        super.onDestroy();
    }

    private void updateStatusSelected() {
        VoiceCatalog.Entry e = VoicePrefs.selectedEntry(this);
        status.setText("現在の声: " + e.character + " " + e.styleName);
    }

    /** 声一覧を再描画する。選択中 / ダウンロード済み / 未ダウンロードを表示。 */
    private void refreshVoiceList() {
        voiceList.removeAllViews();
        int selectedId = VoicePrefs.selectedStyleId(this);
        String lastCharacter = null;
        for (VoiceCatalog.Entry e : VoiceCatalog.ENTRIES) {
            if (!e.character.equals(lastCharacter)) {
                lastCharacter = e.character;
                TextView header = new TextView(this);
                header.setText(e.character);
                header.setTextSize(16);
                voiceList.addView(header);
            }
            boolean downloaded = VoicePrefs.isDownloaded(this, e);
            boolean selected = e.styleId == selectedId;

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);

            Button b = new Button(this);
            String state = selected ? "選択中"
                    : downloaded ? (VoiceCatalog.BUNDLED_FILE.equals(e.file) ? "同梱" : "DL済")
                    : String.format(Locale.US, "未DL %.0fMB", e.sizeBytes / 1_000_000.0);
            b.setText(e.character + " " + e.styleName + " [" + state + "]");
            b.setOnClickListener(v -> onVoiceClicked(e));
            row.addView(b, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button preview = new Button(this);
            if (e.styleId == previewingStyleId) {
                preview.setText("止める");
            } else if (e.styleId == downloadingStyleId) {
                preview.setText("DL中…");
            } else {
                preview.setText("試聴");
            }
            preview.setOnClickListener(v -> onPreviewClicked(e));
            row.addView(preview, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));

            voiceList.addView(row);
        }
        updateBar();
    }

    /** 下部バーの表示を focusedEntry と試聴/DL状態に合わせる。 */
    private void updateBar() {
        if (barLabel == null || focusedEntry == null) return;
        boolean selected = focusedEntry.styleId == VoicePrefs.selectedStyleId(this);
        barLabel.setText(focusedEntry.character + " " + focusedEntry.styleName
                + (selected ? " [選択中]" : ""));
        if (focusedEntry.styleId == previewingStyleId) {
            barPreviewButton.setText("止める");
        } else if (focusedEntry.styleId == downloadingStyleId) {
            barPreviewButton.setText("DL中…");
        } else {
            barPreviewButton.setText("試聴");
        }
    }

    private void onVoiceClicked(VoiceCatalog.Entry entry) {
        focusedEntry = entry;
        if (VoicePrefs.isDownloaded(this, entry)) {
            selectVoice(entry);
        } else {
            downloadVoice(entry, true, false);
        }
    }

    /** 試聴ボタン: 選択は変えずにその声でサンプルを再生する。 */
    private void onPreviewClicked(VoiceCatalog.Entry entry) {
        focusedEntry = entry;
        if (entry.styleId == previewingStyleId) {
            stopPreview();
            refreshVoiceList();
            return;
        }
        if (!VoicePrefs.isDownloaded(this, entry)) {
            // ダウンロード完了後に自動で試聴（選択は変えない）
            downloadVoice(entry, false, true);
            return;
        }
        startPreview(entry);
    }

    private void startPreview(VoiceCatalog.Entry entry) {
        // 画面を離れている・破棄済みのときは鳴らさない
        // （ダウンロード完了後の自動試聴が裏で鳴るのを防ぐ）
        if (!foreground || isFinishing() || isDestroyed()) return;
        stopPreview();
        int generation = ++previewGeneration;
        previewingStyleId = entry.styleId;
        status.setText("状態: 試聴中 " + entry.character + " " + entry.styleName
                + "（速度 " + VoicePrefs.speedPercent(this) + "%）");
        refreshVoiceList();
        if (previewPlayer == null) {
            // 既定リスナーは使わない。再生ごとに下のリスナーを渡し、
            // その再生の世代を捕捉させる（初回世代のまま張り付くのを防ぐ）
            previewPlayer = new TextPlayer(this, error -> { });
        }
        previewPlayer.start(PREVIEW_TEXT, entry, error -> runOnUiThread(() -> {
            if (generation != previewGeneration) return;
            previewingStyleId = -1;
            if (error != null) {
                status.setText("状態: 試聴失敗 " + error);
            } else {
                updateStatusSelected();
            }
            refreshVoiceList();
        }));
    }

    private void stopPreview() {
        previewGeneration++;
        previewingStyleId = -1;
        if (previewPlayer != null && previewPlayer.isPlaying()) {
            previewPlayer.stop();
        }
    }

    private void selectVoice(VoiceCatalog.Entry entry) {
        VoicePrefs.select(this, entry);
        refreshVoiceList();
        status.setText("状態: 声を「" + entry.character + " " + entry.styleName
                + "」に変更（次回合成から反映）");
        // エンジンが起動済みなら先にモデルを読み込んでおく
        new Thread(() -> {
            try {
                VoicevoxEngine.get(this).ensureEntryLoaded(entry);
            } catch (Exception ex) {
                runOnUiThread(() -> status.setText("状態: モデル読み込み失敗 " + ex));
            }
        }, "boibokun-voice-switch").start();
    }

    /**
     * 公式 GitHub リリースから .vvm を内部ストレージへダウンロードする。
     *
     * @param selectAfter  完了後にその声を選択する（行タップ経由）
     * @param previewAfter 完了後にその声を試聴する（試聴ボタン経由、選択は変えない）
     */
    private void downloadVoice(VoiceCatalog.Entry entry, boolean selectAfter, boolean previewAfter) {
        if (downloading) {
            Toast.makeText(this, "ダウンロード中です", Toast.LENGTH_SHORT).show();
            return;
        }
        downloading = true;
        downloadingStyleId = entry.styleId;
        status.setText("状態: " + entry.file + " をダウンロード中…");
        refreshVoiceList();
        new Thread(() -> {
            try {
                File dir = VoicePrefs.modelDir(this);
                dir.mkdirs();
                File tmp = new File(dir, entry.file + ".tmp");
                HttpURLConnection conn = (HttpURLConnection)
                        new URL(VoiceCatalog.DOWNLOAD_BASE + entry.file).openConnection();
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(30_000);
                conn.setReadTimeout(60_000);
                long done = 0;
                try (InputStream in = conn.getInputStream();
                     OutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    long lastReport = 0;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        done += n;
                        if (done - lastReport > 5_000_000) {
                            lastReport = done;
                            long d = done;
                            runOnUiThread(() -> status.setText(String.format(Locale.US,
                                    "状態: %s ダウンロード中 %.0f / %.0f MB",
                                    entry.file, d / 1e6, entry.sizeBytes / 1e6)));
                        }
                    }
                }
                if (tmp.length() != entry.sizeBytes) {
                    tmp.delete();
                    throw new java.io.IOException("サイズ不一致: " + tmp.length()
                            + " != " + entry.sizeBytes);
                }
                File dest = VoicePrefs.modelFile(this, entry.file);
                if (!tmp.renameTo(dest)) {
                    throw new java.io.IOException("rename failed");
                }
                runOnUiThread(() -> {
                    downloading = false;
                    downloadingStyleId = -1;
                    refreshVoiceList();
                    if (selectAfter) {
                        selectVoice(entry);
                    } else if (previewAfter) {
                        if (foreground && !isFinishing() && !isDestroyed()) {
                            startPreview(entry);
                        } else {
                            // 画面を離れている間に完了した場合は鳴らさない
                            status.setText("状態: ダウンロード完了 "
                                    + entry.character + " " + entry.styleName);
                        }
                    }
                });
            } catch (Exception ex) {
                runOnUiThread(() -> {
                    downloading = false;
                    downloadingStyleId = -1;
                    status.setText("状態: ダウンロード失敗 " + ex);
                    refreshVoiceList();
                });
            }
        }, "boibokun-download").start();
    }
}
