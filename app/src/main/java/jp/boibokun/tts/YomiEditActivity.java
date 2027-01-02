package jp.boibokun.tts;

import android.app.AlertDialog;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.text.style.UnderlineSpan;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.List;

/**
 * 言葉を1つ登録・直す画面。アクセントの知識が無くても決められるよう、
 * 高さは候補を聞いて選ぶだけにする。
 */
public class YomiEditActivity extends BaseActivity {
    /** 直す言葉。無ければ新しく登録する。 */
    static final String SURFACE = "surface";
    private static final String KANA = "kana";
    private static final String STRONG = "strong";
    private static final String ACCENT = "accent";
    private static final String CHOSEN = "chosen";

    private YomiDict dict;
    private String before;
    private EditText surface;
    private TextView surfaceNote;
    private EditText kana;
    private TextView kanaNote;
    private Button stretch;
    private LinearLayout pitchCard;
    private LinearLayout pitches;
    private Switch strong;
    private YomiVoice voice;
    /** いまの高さ。chosen が false の間は、読みに合わせて自動で決める。 */
    private int accent;
    private boolean chosen;
    private boolean showAll;
    private String shownKana = "";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        dict = YomiDict.get(this);
        String target = getIntent().getStringExtra(SURFACE);
        UserWords.Word word = target == null ? null : dict.find(target);
        before = word == null ? null : word.surface;
        LinearLayout body = Ui.page(this, before == null ? "言葉を登録" : "読みを直す", true);

        LinearLayout first = Ui.card(body, "言葉");
        surface = YomiActivity.input(first, "例: 月見里", "登録する言葉", true);
        surfaceNote = Ui.note(first, "文章に出てくるとおりに入れてください。");

        LinearLayout second = Ui.card(body, "読み");
        kana = YomiActivity.input(second, "例: やまなし", "読み（ひらがなかカタカナ）",
                true);
        kana.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        kanaNote = Ui.note(second, "");
        stretch = Ui.secondary(second, "", () -> {
            String s = YomiKana.stretched(reading());
            if (s != null) {
                kana.setText(s);
                kana.setSelection(s.length());
            }
        });

        pitchCard = Ui.card(body, "声の高さ（アクセント）");
        Ui.note(pitchCard, "色の付いた文字を高く読みます。押すと聞けて、"
                + "最後に押したものを使います。分からなければ、そのままで大丈夫です。");
        pitches = Ui.column(this);
        pitchCard.addView(pitches, Ui.matchWrap());

        LinearLayout last = Ui.card(body, null);
        Button listen = Ui.secondary(last, "", this::listen);
        voice = new YomiVoice(this, listen, "この読みで聞いてみる");
        Ui.primary(last, before == null ? "登録する" : "保存する", this::save);
        if (before != null) Ui.secondary(last, "この言葉を消す", this::confirmRemove);

        LinearLayout more = Ui.card(body, "登録しても読みが変わらないとき");
        strong = Ui.toggle(more, "この読みをもっと優先する",
                "ほかの言葉の読みが変わることがあるので、ふだんはオフのままにします");

        if (word != null) {
            surface.setText(word.surface);
            kana.setText(word.kana);
            accent = word.accent;
            chosen = true;
            strong.setChecked(word.strong);
        }
        if (state != null) {
            // 画面の向きを変えたときなど、入力の途中を引き継ぐ
            surface.setText(state.getString(SURFACE));
            kana.setText(state.getString(KANA));
            strong.setChecked(state.getBoolean(STRONG));
            accent = state.getInt(ACCENT);
            chosen = state.getBoolean(CHOSEN);
        }
        surface.addTextChangedListener(watch(this::updateSurface));
        kana.addTextChangedListener(watch(this::updateKana));
        shownKana = reading();
        updateSurface();
        updateKana();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString(SURFACE, surface.getText().toString());
        out.putString(KANA, kana.getText().toString());
        out.putBoolean(STRONG, strong.isChecked());
        out.putInt(ACCENT, accent);
        out.putBoolean(CHOSEN, chosen);
    }

    private static TextWatcher watch(Runnable changed) {
        return new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { changed.run(); }
        };
    }

    private String word() {
        return YomiKana.cleanSurface(surface.getText().toString());
    }

    private String reading() {
        return YomiKana.clean(kana.getText().toString());
    }

    /** 言葉の下に、重なり・注意・今の読みを出す。 */
    private void updateSurface() {
        String word = word();
        String error = YomiKana.surfaceError(word);
        surfaceNote.setTextColor(getColor(R.color.ink_sub));
        if (word.isEmpty()) {
            surfaceNote.setText("文章に出てくるとおりに入れてください。");
            return;
        }
        if (error != null) {
            surfaceNote.setTextColor(getColor(R.color.warn_ink));
            surfaceNote.setText(error);
            return;
        }
        UserWords.Word same = dict.find(word);
        StringBuilder note = new StringBuilder();
        if (same != null && (before == null || !same.surface.equals(before))) {
            note.append("「").append(same.surface).append("」は「").append(same.kana)
                    .append("」で登録済みです。保存すると置き換えます。");
        } else if (word.length() == 1) {
            note.append("1文字だけだと、ほかの言葉の中の同じ文字まで変わることが"
                    + "あります。「").append(word)
                    .append("さん」のように、前後も入れると確実です。");
        }
        String more = note.length() == 0 ? "" : "\n" + note;
        surfaceNote.setText("今の読み: 調べています…" + more);
        voice.reading(word, now -> {
            if (!word.equals(word())) return;
            surfaceNote.setText((now == null ? "今の読みは調べられませんでした。"
                    : "今の読み: " + now) + more);
        });
    }

    private void updateKana() {
        String kana = reading();
        String error = YomiKana.error(kana);
        boolean wrong = error != null && !kana.isEmpty();
        kanaNote.setTextColor(getColor(wrong ? R.color.warn_ink : R.color.ink_sub));
        kanaNote.setText(wrong ? error : "ひらがなかカタカナで入れてください。");
        String longer = error == null ? YomiKana.stretched(kana) : null;
        stretch.setVisibility(longer == null ? View.GONE : View.VISIBLE);
        if (longer != null) stretch.setText("「" + longer + "」とのばして読む");
        if (!kana.equals(shownKana)) {
            shownKana = kana;
            chosen = false;
            showAll = false;
            accent = 0;
        }
        updatePitches();
        if (error == null && !chosen) {
            voice.accent(kana, answer -> {
                if (answer == null || chosen || !kana.equals(reading())) return;
                accent = Integer.parseInt(answer);
                updatePitches();
            });
        }
    }

    /** 高さの候補。はじめは今のものと「下がらない」だけを出す。 */
    private void updatePitches() {
        pitches.removeAllViews();
        String kana = reading();
        boolean ok = YomiKana.error(kana) == null;
        pitchCard.setVisibility(ok ? View.VISIBLE : View.GONE);
        // 見出しはカードの1つ前の部品
        LinearLayout body = (LinearLayout) pitchCard.getParent();
        body.getChildAt(body.indexOfChild(pitchCard) - 1)
                .setVisibility(ok ? View.VISIBLE : View.GONE);
        if (!ok) return;
        List<String> moras = YomiKana.moras(kana);
        if (accent > moras.size()) accent = 0;
        boolean few = moras.size() <= 3;
        for (int a = 0; a <= moras.size(); a++) {
            if (!few && !showAll && a != accent) continue;
            pitches.addView(pitchRow(moras, a), Ui.matchWrap());
        }
        if (!few && !showAll) {
            Ui.secondary(pitches, "ほかの高さも聞いて選ぶ（全部で"
                    + (moras.size() + 1) + "通り）", () -> {
                showAll = true;
                updatePitches();
            });
        }
    }

    private Button pitchRow(List<String> moras, int a) {
        SpannableStringBuilder text = new SpannableStringBuilder(a == accent ? "● " : "○ ");
        for (int i = 0; i < moras.size(); i++) {
            int from = text.length();
            text.append(moras.get(i));
            if (!YomiKana.high(i, a)) continue;
            for (Object span : new Object[]{new ForegroundColorSpan(getColor(R.color.accent)),
                    new StyleSpan(Typeface.BOLD), new UnderlineSpan()}) {
                text.setSpan(span, from, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        String how = a == 0 ? "最後まで下がらない"
                : a == moras.size() ? "言葉のすぐ後で下がる"
                : "「" + moras.get(a - 1) + "」の後で下がる";
        Button b = Ui.rowButton(this, Ui.twoLines(this, text, how));
        b.setContentDescription(reading() + "、" + how
                + (a == accent ? "、選択中" : "") + "。押すと聞けます");
        b.setOnClickListener(v -> {
            accent = a;
            chosen = true;
            updatePitches();
            voice.play(YomiDict.preview(reading(), a));
        });
        return b;
    }

    private void listen() {
        if (voice.active()) {
            voice.stop();
        } else if (valid()) {
            voice.play(YomiDict.preview(reading(), accent));
        }
    }

    /** 読みが使えるか。使えなければ、その欄で理由を見せる。 */
    private boolean valid() {
        String error = YomiKana.error(reading());
        if (error == null) return true;
        kana.setError(error);
        kana.requestFocus();
        return false;
    }

    private void save() {
        String word = word();
        String error = YomiKana.surfaceError(word);
        if (error != null) {
            surface.setError(error);
            surface.requestFocus();
            return;
        }
        if (!valid()) return;
        try {
            dict.put(before, new UserWords.Word(word, reading(), accent, strong.isChecked()));
        } catch (IOException e) {
            failed(e);
            return;
        }
        Toast.makeText(this, "「" + word + "」を登録しました。次に読む文から使います",
                Toast.LENGTH_SHORT).show();
        finish();
    }

    private void confirmRemove() {
        new AlertDialog.Builder(this)
                .setTitle("「" + before + "」を消しますか")
                .setMessage("登録した読みが消え、もとの読み方に戻ります。")
                .setPositiveButton("消す", (d, w) -> {
                    try {
                        dict.remove(before);
                        finish();
                    } catch (IOException e) {
                        failed(e);
                    }
                })
                .setNegativeButton("やめる", null)
                .show();
    }

    private void failed(IOException e) {
        new AlertDialog.Builder(this)
                .setTitle("保存できませんでした")
                .setMessage("本体の空き容量を確かめて、もう一度試してください。\n" + e)
                .setPositiveButton("閉じる", null)
                .show();
    }

    @Override
    protected void onStop() {
        voice.stop();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        voice.shutdown();
        super.onDestroy();
    }
}
