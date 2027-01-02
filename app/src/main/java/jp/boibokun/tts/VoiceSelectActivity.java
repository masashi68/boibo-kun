package jp.boibokun.tts;

import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 声の選択画面。キャラの名前か話し方（「セクシー」など）で探し、キャラを開いて、
 * その中から声を選ぶ。話し方で見つけたときは、合う声だけを開いて見せる。
 * 声の行を押す=選択、右の「試聴」=選択を変えずにその声でサンプル再生。
 * 未ダウンロードの声は試聴でもダウンロードし、終わったら自動で試聴する
 * （選択は変えない）。進みぐあい・失敗・試聴中は、一覧をどこまで
 * 送っていても見える画面下の欄に出す。
 *
 * FOR_MIX を付けて開くと、声を混ぜる相手を選ぶ画面になる。混ぜてよい声だけを
 * 出し、選んだら前の画面へ戻る。
 */
public class VoiceSelectActivity extends BaseActivity {
    private static final String PREVIEW_TEXT = "こんにちは、読み上げのテストなのだ。";
    static final String FOR_MIX = "forMix";
    /** 探した結果がこの人数以下なら、押さなくても声の一覧まで開く。 */
    private static final int AUTO_OPEN_MAX = 2;
    /** 話し方で探したときは、合う声がこの数以下なら、全員分を開く。 */
    private static final int AUTO_OPEN_VOICES = 20;

    /** 1キャラ分の見出しと声の一覧。声の行は初めて見せるときに作る。 */
    private static final class Group {
        String character;
        List<VoiceCatalog.Entry> entries;
        /** 話し方で見つけた声。そのキャラの声を全部見せるときは null。 */
        List<VoiceCatalog.Entry> hits;
        LinearLayout box;
        Button head;
        Drawable face;
        LinearLayout styles;
        /** 話し方に合わない残りの声も見せるボタン。 */
        Button more;
        boolean opened;
        boolean open;
        final Map<VoiceCatalog.Entry, Row> rows = new IdentityHashMap<>();
    }

    private static final class Row {
        VoiceCatalog.Entry entry;
        View box;
        Button select;
        Button preview;
    }

    /** ダウンロード中の声。画面を離れても続くので、画面とは別に持つ。 */
    private static final class Download {
        VoiceCatalog.Entry entry;
        boolean selectAfter;
        boolean forMix;
        boolean previewAfter;
        long done;
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    // 以下2つはメインスレッドだけで読み書きする
    private static Download download;
    private static WeakReference<VoiceSelectActivity> screen = new WeakReference<>(null);

    private final List<Group> groups = new ArrayList<>();
    /** 混ぜる相手を選んでいるか。 */
    private boolean forMix;
    private ScrollView scroll;
    private EditText search;
    private Button searchClear;
    private TextView notFound;
    private TextView barTitle;
    private TextView barStatus;
    private ProgressBar barProgress;
    private Button barPreviewButton;
    /** 下の欄に出す声（最後に押した声）。 */
    private VoiceCatalog.Entry focusedEntry;
    /** 下の欄に出す知らせ。null なら選択中かどうかだけを出す。 */
    private String message;
    private boolean messageIsError;

    // 試聴状態。世代番号で、止めた旧再生の onDone が新再生を消さないようにする。
    private TextPlayer previewPlayer;
    private volatile int previewingStyleId = -1;
    private volatile int previewGeneration = 0;
    /** 画面が前面にあるか。ダウンロード完了後の自動試聴は前面のときだけ行う。 */
    private volatile boolean foreground = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        screen = new WeakReference<>(this);
        forMix = getIntent().getBooleanExtra(FOR_MIX, false);
        focusedEntry = download != null ? download.entry
                : current() != null ? current() : VoicePrefs.selectedEntry(this);

        LinearLayout root = Ui.column(this);
        root.addView(Ui.header(this, forMix ? "混ぜる相手を選ぶ" : "声を選ぶ", true));
        root.addView(searchBox(), Ui.matchWrap());

        LinearLayout list = Ui.column(this);
        list.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 24));
        notFound = Ui.text(list, "");
        notFound.setVisibility(View.GONE);
        notFound.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        for (Map.Entry<String, List<VoiceCatalog.Entry>> e
                : VoiceSearch.byCharacter().entrySet()) {
            List<VoiceCatalog.Entry> entries = e.getValue();
            if (forMix) entries.removeIf(x -> !MixRules.allowed(
                    VoicePrefs.selectedEntry(this), x));
            if (!entries.isEmpty()) addGroup(list, e.getKey(), entries);
        }
        Ui.note(list, "キャラを押すと声の一覧が開きます。声を押すと"
                + (forMix ? "混ぜる相手になり、" : "その声に変わり、")
                + "「試聴」なら変えずに聞けます。\n"
                + "上の欄では「セクシー」「ささやき」のような話し方でも探せます。"
                + "「ずんだもん ささやき」のように、名前と続けても探せます。\n"
                + "まだ入っていない声は、VOICEVOX公式の配布元からダウンロードします"
                + "（1回 約58〜75MB。同じファイルに入っている声は一度で使えます）。");
        String about = "顔の絵の出典と利用条件";
        Button faces = Ui.rowButton(this, about);
        faces.setTextColor(getColor(R.color.accent));
        faces.setOnClickListener(v -> Ui.notice(this, about, "faces/NOTICE.txt"));
        list.addView(faces, Ui.matchWrap());
        scroll = new ScrollView(this);
        scroll.addView(list, Ui.matchWrap());
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(bottomBar(), Ui.matchWrap());
        Ui.show(this, root);

        applySearch();
        // 使用中の声がどこにあるか分かるよう、そのキャラの位置から始める
        scroll.post(() -> {
            for (Group g : groups) {
                if (g.character.equals(focusedEntry.character)) {
                    scroll.scrollTo(0, Math.max(0, g.box.getTop() - Ui.dp(this, 8)));
                }
            }
        });
    }

    /** いま選ばれている声。混ぜる相手をまだ選んでいなければ null。 */
    private VoiceCatalog.Entry current() {
        return forMix ? MixPrefs.partner(this) : VoicePrefs.selectedEntry(this);
    }

    // ---- 名前と話し方で探す ----

    private View searchBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), Ui.dp(this, 8));
        search = new EditText(this);
        search.setHint("名前や話し方で探す（ひらがなも可）");
        search.setTextSize(16);
        search.setSingleLine(true);
        search.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH
                | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        search.setMinHeight(Ui.dp(this, 48));
        search.setOnEditorActionListener((v, action, event) -> {
            // 打つたびに絞り込むので、確定では結果が見えるようキーボードを閉じる
            hideKeyboard();
            return true;
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                applySearch();
                scroll.scrollTo(0, 0);
            }
        });
        box.addView(search, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        searchClear = Ui.button(this, "消す", R.color.soft, R.color.accent);
        searchClear.setContentDescription("探す言葉を消す");
        searchClear.setOnClickListener(v -> search.setText(""));
        box.addView(searchClear);
        return box;
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager)
                getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
        search.clearFocus();
    }

    /**
     * 名前か話し方に合うキャラだけを出す。空なら全部を出し、使用中のキャラを開く。
     * 名前で合えばそのキャラの声を全部、話し方で合えば合う声だけを見せる。
     */
    private void applySearch() {
        String query = search.getText().toString();
        boolean all = VoiceSearch.normalize(query).isEmpty();
        VoiceCatalog.Entry now = current();
        String selected = now == null ? "" : now.character;
        int found = 0;
        int voices = 0;
        List<Group> byStyle = new ArrayList<>();
        for (Group g : groups) {
            boolean byName = VoiceSearch.matches(g.character, query);
            List<VoiceCatalog.Entry> hits = byName ? g.entries
                    : VoiceSearch.byStyle(g.entries, query);
            g.hits = hits.size() == g.entries.size() ? null : hits;
            g.box.setVisibility(hits.isEmpty() ? View.GONE : View.VISIBLE);
            if (hits.isEmpty()) continue;
            found++;
            if (!byName) {
                byStyle.add(g);
                voices += hits.size();
            }
        }
        for (Group g : groups) {
            setOpen(g, all ? g.character.equals(selected) || groups.size() == 1
                    : g.box.getVisibility() == View.VISIBLE
                            && (found <= AUTO_OPEN_MAX || voices <= AUTO_OPEN_VOICES
                                    && byStyle.contains(g)));
        }
        searchClear.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
        notFound.setVisibility(found == 0 ? View.VISIBLE : View.GONE);
        if (found == 0) {
            notFound.setText("「" + query.trim() + "」に合う"
                    + (forMix ? "、混ぜられる声は" : "声は") + "見つかりません。"
                    + "キャラの名前や話し方の一部だけでも探せます。");
        }
        refresh();
    }

    // ---- 一覧 ----

    private void addGroup(LinearLayout list, String character,
            List<VoiceCatalog.Entry> entries) {
        Group g = new Group();
        g.character = character;
        g.entries = entries;
        g.box = Ui.column(this);
        g.box.setBackground(Ui.round(getColor(R.color.card), Ui.dp(this, 16)));
        g.box.setClipToOutline(true);
        g.head = Ui.rowButton(this, character);
        g.head.setCompoundDrawablePadding(Ui.dp(this, 12));
        g.face = FaceIcon.forRow(this, character);
        g.head.setOnClickListener(v -> {
            setOpen(g, !g.open);
            refresh();
        });
        g.box.addView(g.head, Ui.matchWrap());
        g.styles = Ui.column(this);
        g.box.addView(g.styles, Ui.matchWrap());
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.bottomMargin = Ui.dp(this, 8);
        list.addView(g.box, lp);
        groups.add(g);
    }

    private void setOpen(Group g, boolean open) {
        g.open = open;
        g.styles.setVisibility(open ? View.VISIBLE : View.GONE);
        if (!open) return;
        if (!g.opened) addPageLink(g);
        g.opened = true;
        int at = 0;
        for (VoiceCatalog.Entry e : g.entries) {
            boolean show = g.hits == null || g.hits.contains(e);
            Row r = g.rows.get(e);
            if (r == null && show) {
                r = newRow(e);
                g.styles.addView(r.box, at, Ui.matchWrap());
                g.rows.put(e, r);
            }
            if (r == null) continue;
            r.box.setVisibility(show ? View.VISIBLE : View.GONE);
            at++;
        }
        if (g.more == null && g.hits != null) {
            g.more = Ui.rowButton(this, "");
            g.more.setTextColor(getColor(R.color.accent));
            g.more.setOnClickListener(v -> {
                g.hits = null;
                setOpen(g, true);
                refresh();
            });
            g.styles.addView(g.more, g.rows.size(), Ui.matchWrap());
        }
        if (g.more != null) {
            g.more.setVisibility(g.hits == null ? View.GONE : View.VISIBLE);
        }
    }

    /** そのキャラの最後の行。公式ページと、アイコンが公式の絵ではない理由。 */
    private void addPageLink(Group g) {
        String url = OfficialPage.urlOf(g.character);
        if (url == null) return;
        LinearLayout box = Ui.column(this);
        Ui.divider(box);
        String note = OfficialPage.noteOf(g.character);
        Ui.link(box, Ui.twoLines(this, "公式ページを見る",
                note != null ? note : "スマホのブラウザで開きます"),
                () -> Ui.openWeb(this, url));
        g.styles.addView(box, Ui.matchWrap());
    }

    private Row newRow(VoiceCatalog.Entry e) {
        LinearLayout box = Ui.column(this);
        Ui.divider(box);
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(0, 0, Ui.dp(this, 12), 0);
        Row r = new Row();
        r.entry = e;
        r.box = box;
        r.select = Ui.rowButton(this, e.styleName);
        r.select.setOnClickListener(v -> onVoiceClicked(e));
        line.addView(r.select, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r.preview = Ui.button(this, "試聴", R.color.soft, R.color.accent);
        r.preview.setOnClickListener(v -> onPreviewClicked(e));
        line.addView(r.preview);
        box.addView(line, Ui.matchWrap());
        return r;
    }

    /** 一覧と下の欄の文字を今の状態に合わせる（部品は作り直さない）。 */
    private void refresh() {
        VoiceCatalog.Entry now = current();
        int selectedId = now == null ? -1 : now.styleId;
        for (Group g : groups) {
            String using = null;
            for (VoiceCatalog.Entry e : g.entries) {
                if (e.styleId == selectedId) using = e.styleName;
            }
            String sub = g.hits != null ? "合う声 " + g.hits.size() + "種類（全"
                            + g.entries.size() + "種類）"
                    : g.entries.size() + "種類の声"
                            + (using == null ? "" : " ・ " + usedWord() + ": " + using);
            g.head.setText(Ui.twoLines(this, g.character, sub));
            g.head.setContentDescription(g.character + "、" + sub
                    + (g.open ? "、開いています" : "、閉じています"));
            Drawable arrow = getDrawable(g.open ? R.drawable.ic_close : R.drawable.ic_open);
            arrow.setBounds(0, 0, arrow.getIntrinsicWidth(), arrow.getIntrinsicHeight());
            g.head.setCompoundDrawablesRelative(g.face, null, arrow, null);
            if (g.more != null && g.hits != null) {
                g.more.setText("ほかの" + (g.entries.size() - g.hits.size())
                        + "種類の声も見る");
                g.more.setContentDescription(g.character + "の" + g.more.getText());
            }
            for (Row r : g.rows.values()) refreshRow(r, r.entry.styleId == selectedId);
        }
        refreshBar();
    }

    private void refreshRow(Row r, boolean selected) {
        String name = r.entry.character + " " + r.entry.styleName;
        String state = selected ? "✓ " + usedWord()
                : isDownloading(r.entry) ? "ダウンロード中"
                : VoicePrefs.isDownloaded(this, r.entry) ? null
                : "ダウンロード " + megabytes(r.entry.sizeBytes) + "MB";
        r.select.setText(Ui.twoLines(this, r.entry.styleName, state));
        r.select.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        r.select.setContentDescription(name
                + (selected ? "、" + usedWord() : state == null ? "、選ぶ" : "、" + state));
        r.preview.setText(previewLabel(r.entry));
        r.preview.setContentDescription(name + "、" + previewLabel(r.entry));
    }

    private String usedWord() {
        return forMix ? "混ぜる相手" : "使用中";
    }

    private String previewLabel(VoiceCatalog.Entry e) {
        return e.styleId == previewingStyleId ? "止める"
                : isDownloading(e) ? "取得中" : "試聴";
    }

    private static boolean isDownloading(VoiceCatalog.Entry e) {
        return download != null && download.entry.file.equals(e.file);
    }

    private static String megabytes(long bytes) {
        return String.format(Locale.US, "%.0f", bytes / 1e6);
    }

    // ---- 画面下の欄 ----

    private View bottomBar() {
        LinearLayout bar = Ui.column(this);
        bar.setBackgroundColor(getColor(R.color.card));
        View line = new View(this);
        line.setBackgroundColor(getColor(R.color.line));
        bar.addView(line, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 1)));
        barProgress = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        barProgress.setMax(100);
        barProgress.setContentDescription("ダウンロードの進みぐあい");
        bar.addView(barProgress, Ui.matchWrap());
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 4));
        LinearLayout texts = Ui.column(this);
        barTitle = Ui.text(texts, "");
        barTitle.setTypeface(Typeface.DEFAULT_BOLD);
        ((LinearLayout.LayoutParams) barTitle.getLayoutParams()).bottomMargin = 0;
        barStatus = Ui.note(texts, "");
        ((LinearLayout.LayoutParams) barStatus.getLayoutParams()).topMargin = 0;
        barStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        row.addView(texts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        barPreviewButton = Ui.button(this, "試聴", R.color.accent, R.color.on_accent);
        barPreviewButton.setOnClickListener(v -> onPreviewClicked(focusedEntry));
        row.addView(barPreviewButton);
        bar.addView(row, Ui.matchWrap());
        return bar;
    }

    private void refreshBar() {
        VoiceCatalog.Entry selected = current();
        String name = focusedEntry.character + " " + focusedEntry.styleName;
        barTitle.setText(name);
        String text = message;
        if (download != null) {
            text = "ダウンロード中 " + megabytes(download.done) + " / "
                    + megabytes(download.entry.sizeBytes) + "MB";
        } else if (text == null) {
            text = selected == null ? "混ぜる相手をまだ選んでいません"
                    : focusedEntry.styleId != selected.styleId ? usedWord() + ": "
                            + selected.character + " " + selected.styleName
                    : forMix ? "いま混ぜている相手" : "いま使っている声";
        }
        barStatus.setText(text);
        barStatus.setTextColor(getColor(download == null && messageIsError
                ? R.color.warn_ink : R.color.ink_sub));
        barProgress.setVisibility(download != null ? View.VISIBLE : View.GONE);
        if (download != null) {
            barProgress.setProgress((int) (100 * download.done
                    / Math.max(1, download.entry.sizeBytes)));
        }
        barPreviewButton.setText(previewLabel(focusedEntry));
        barPreviewButton.setContentDescription(
                name + "、" + previewLabel(focusedEntry));
    }

    private void say(String text, boolean error) {
        message = text;
        messageIsError = error;
        refresh();
    }

    // ---- 選ぶ・試聴する ----

    private void onVoiceClicked(VoiceCatalog.Entry entry) {
        if (VoicePrefs.isDownloaded(this, entry)) {
            focusedEntry = entry;
            selectVoice(entry);
        } else {
            startDownload(entry, true, false);
        }
    }

    /** 試聴ボタン: 選択は変えずにその声でサンプルを再生する。 */
    private void onPreviewClicked(VoiceCatalog.Entry entry) {
        if (entry.styleId == previewingStyleId) {
            stopPreview();
            say(null, false);
            return;
        }
        if (!VoicePrefs.isDownloaded(this, entry)) {
            // ダウンロード完了後に自動で試聴（選択は変えない）
            startDownload(entry, false, true);
            return;
        }
        focusedEntry = entry;
        startPreview(entry);
    }

    private void startPreview(VoiceCatalog.Entry entry) {
        // 画面を離れている・破棄済みのときは鳴らさない
        // （ダウンロード完了後の自動試聴が裏で鳴るのを防ぐ）
        if (!foreground || isFinishing() || isDestroyed()) return;
        stopPreview();
        int generation = ++previewGeneration;
        previewingStyleId = entry.styleId;
        say("試聴中（速さ " + VoicePrefs.speedPercent(this) + "%）", false);
        if (previewPlayer == null) {
            // 既定リスナーは使わない。再生ごとに下のリスナーを渡し、
            // その再生の世代を捕捉させる（初回世代のまま張り付くのを防ぐ）
            previewPlayer = new TextPlayer(this, error -> { });
        }
        previewPlayer.start(PREVIEW_TEXT, entry, error -> runOnUiThread(() -> {
            if (generation != previewGeneration) return;
            previewingStyleId = -1;
            if (error != null) {
                say("試聴できませんでした。もう一度押してください。\n" + error, true);
            } else {
                say(null, false);
            }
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
        if (forMix) {
            selectPartner(getApplicationContext(), entry);
            finish();
            return;
        }
        select(getApplicationContext(), entry);
        say("この声に変えました。次に読む文から使います", false);
    }

    private static void selectPartner(Context app, VoiceCatalog.Entry entry) {
        MixPrefs.setPartner(app, entry);
        MixMaker.ensure(app);
    }

    /** 声を保存し、エンジンが起動済みなら先にモデルを読み込んでおく。 */
    private static void select(Context app, VoiceCatalog.Entry entry) {
        VoicePrefs.select(app, entry);
        new Thread(() -> {
            try {
                VoicevoxEngine.get(app).ensureEntryLoaded(entry);
                // 声を混ぜているなら、新しい組み合わせの準備を始める
                MixMaker.ensure(app);
            } catch (Exception ex) {
                MAIN.post(() -> tell(app, entry,
                        "この声を読み込めませんでした。別の声を選ぶか、"
                                + "アプリを開き直してください。\n" + ex, true));
            }
        }, "boibokun-voice-switch").start();
    }

    /** 画面があれば下の欄に、もう閉じていれば短い知らせで伝える。 */
    private static void tell(Context app, VoiceCatalog.Entry entry,
            String text, boolean error) {
        VoiceSelectActivity s = screen.get();
        if (s != null && !s.isFinishing() && !s.isDestroyed()) {
            s.focusedEntry = entry;
            s.say(text, error);
        } else {
            Toast.makeText(app, entry.character + " " + entry.styleName + ": " + text,
                    Toast.LENGTH_LONG).show();
        }
    }

    // ---- ダウンロード ----

    /**
     * 公式 GitHub リリースから .vvm を内部ストレージへダウンロードする。
     *
     * @param selectAfter  完了後にその声を選択する（声の行から）
     * @param previewAfter 完了後にその声を試聴する（試聴ボタンから、選択は変えない）
     */
    private void startDownload(VoiceCatalog.Entry entry,
            boolean selectAfter, boolean previewAfter) {
        if (download != null) {
            Toast.makeText(this, download.entry.character + " "
                    + download.entry.styleName + "をダウンロード中です。"
                    + "終わってから押してください", Toast.LENGTH_SHORT).show();
            return;
        }
        Download d = new Download();
        d.entry = entry;
        d.selectAfter = selectAfter;
        d.forMix = forMix;
        d.previewAfter = previewAfter;
        download = d;
        focusedEntry = entry;
        say(null, false);
        Context app = getApplicationContext();
        new Thread(() -> {
            Exception failure = null;
            try {
                fetch(app, d);
            } catch (Exception ex) {
                failure = ex;
            }
            Exception result = failure;
            MAIN.post(() -> finishDownload(app, d, result));
        }, "boibokun-download").start();
    }

    private static void fetch(Context app, Download d) throws Exception {
        VoiceCatalog.Entry entry = d.entry;
        File dir = VoicePrefs.modelDir(app);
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
                if (done - lastReport > 2_000_000) {
                    lastReport = done;
                    long now = done;
                    MAIN.post(() -> {
                        d.done = now;
                        VoiceSelectActivity s = screen.get();
                        if (s != null && download == d) s.refreshBar();
                    });
                }
            }
        }
        if (tmp.length() != entry.sizeBytes) {
            long got = tmp.length();
            tmp.delete();
            throw new java.io.IOException("サイズ不一致: " + got
                    + " != " + entry.sizeBytes);
        }
        if (!tmp.renameTo(VoicePrefs.modelFile(app, entry.file))) {
            throw new java.io.IOException("rename failed");
        }
    }

    private static void finishDownload(Context app, Download d, Exception failure) {
        download = null;
        if (failure != null) {
            tell(app, d.entry, "ダウンロードできませんでした。通信を確かめて、"
                    + "もう一度押してください。\n" + failure, true);
            return;
        }
        if (d.selectAfter && d.forMix) {
            selectPartner(app, d.entry);
            tell(app, d.entry, "混ぜる相手にしました", false);
            VoiceSelectActivity open = screen.get();
            if (open != null && open.foreground && open.forMix) open.finish();
            return;
        }
        if (d.selectAfter) {
            select(app, d.entry);
            tell(app, d.entry, "この声に変えました。次に読む文から使います", false);
            return;
        }
        VoiceSelectActivity s = screen.get();
        if (d.previewAfter && s != null && s.foreground) {
            s.focusedEntry = d.entry;
            s.startPreview(d.entry);
        } else {
            // 画面を離れている間に終わった場合は鳴らさない
            tell(app, d.entry, "ダウンロードが終わりました", false);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        foreground = true;
        refresh();
    }

    @Override
    protected void onPause() {
        foreground = false;
        super.onPause();
        if (previewingStyleId != -1) message = null;
        stopPreview();
        refresh();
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
}
