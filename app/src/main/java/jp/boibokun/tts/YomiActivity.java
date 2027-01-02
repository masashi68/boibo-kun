package jp.boibokun.tts;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/** 読み間違いを直す画面。登録した言葉の一覧と、英単語の読み方、試し読み。 */
public class YomiActivity extends BaseActivity {
    private static final String TEXT = "text";

    private YomiDict dict;
    private LinearLayout warning;
    private TextView wordsTitle;
    private LinearLayout words;
    private EditText sentence;
    private TextView reading;
    private YomiVoice voice;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        dict = YomiDict.get(this);
        LinearLayout body = Ui.page(this, "読み間違いを直す", true);

        warning = Ui.card(body, null);
        Ui.label(warning, "登録した言葉を使わずに読んでいます");
        Ui.text(warning, "登録した言葉の準備中にアプリが続けて落ちたため、止めています。"
                + "最後に登録した言葉を直すか消すと、もう一度使い始めます。");
        Ui.secondary(warning, "そのままもう一度使ってみる", () -> {
            dict.retry();
            update();
        });

        LinearLayout add = Ui.card(body, null);
        Ui.text(add, "読み間違える言葉に、正しい読みを付けられます。次に読む文から使い、"
                + "アプリを更新しても残ります。");
        Ui.primary(add, "言葉を登録する", () -> edit(null));

        words = Ui.card(body, "登録した言葉");
        wordsTitle = (TextView) body.getChildAt(body.indexOfChild(words) - 1);

        LinearLayout english = Ui.card(body, "英単語");
        Switch s = Ui.toggle(english, "英単語をカタカナで読む",
                "GitHub を「ギットハブ」のように読みます。辞書に無い単語は推測なので、"
                        + "違うときは上で登録してください。AI や URL などの略語は"
                        + "1文字ずつ読みます");
        s.setChecked(dict.english());
        s.setOnCheckedChangeListener((v, checked) -> dict.setEnglish(checked));

        LinearLayout test = Ui.card(body, "文を読ませて確かめる");
        sentence = input(test, "例: 月見里さんがGitHubにpushした", "読ませる文", false);
        sentence.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        sentence.setMaxLines(4);
        if (savedInstanceState != null) sentence.setText(savedInstanceState.getString(TEXT));
        reading = Ui.note(test, "");
        reading.setVisibility(View.GONE);
        Button listen = Ui.secondary(test, "", this::listen);
        voice = new YomiVoice(this, listen, "読み方を見て、聞いてみる");

        LinearLayout about = Ui.card(body, null);
        Ui.link(about, "使っている辞書と利用条件", this::showLicenses);
        update();
    }

    /** 1つの入力欄。カードの中で左右をそろえる。 */
    static EditText input(LinearLayout card, String hint, String description,
            boolean singleLine) {
        EditText e = new EditText(card.getContext());
        e.setSingleLine(singleLine); // 高さの最小値より先に決める（後だと消える）
        e.setHint(hint);
        e.setContentDescription(description);
        e.setTextSize(18);
        e.setMinHeight(Ui.dp(card.getContext(), 48));
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.setMargins(Ui.dp(card.getContext(), 12), 0, Ui.dp(card.getContext(), 12), 0);
        card.addView(e, lp);
        return e;
    }

    private void edit(String surface) {
        startActivity(new Intent(this, YomiEditActivity.class)
                .putExtra(YomiEditActivity.SURFACE, surface));
    }

    private void update() {
        warning.setVisibility(dict.paused()
                ? View.VISIBLE : View.GONE);
        List<UserWords.Word> list = dict.list();
        wordsTitle.setText(list.isEmpty() ? "登録した言葉"
                : "登録した言葉（" + list.size() + "語）");
        words.removeAllViews();
        if (list.isEmpty()) {
            Ui.note(words, "まだありません。");
            return;
        }
        for (int i = 0; i < list.size(); i++) {
            UserWords.Word w = list.get(i);
            if (i > 0) Ui.divider(words);
            Ui.link(words, Ui.twoLines(this, w.surface, w.kana), () -> edit(w.surface));
        }
    }

    private void listen() {
        String text = sentence.getText().toString().trim();
        if (text.isEmpty() && !voice.active()) {
            sentence.setError("文を入れてください");
            sentence.requestFocus();
            return;
        }
        voice.toggle(text);
        if (voice.active()) {
            voice.reading(text, kana -> {
                reading.setVisibility(View.VISIBLE);
                reading.setText(kana == null ? "読みを調べられませんでした。"
                        : "読み: " + kana);
            });
        }
    }

    private void showLicenses() {
        String text;
        try (InputStream in = getAssets().open("yomi/NOTICE.txt")) {
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) all.write(buf, 0, n);
            text = all.toString("UTF-8");
        } catch (IOException e) {
            text = "表示できませんでした: " + e;
        }
        new AlertDialog.Builder(this)
                .setTitle("使っている辞書と利用条件")
                .setMessage(text)
                .setPositiveButton("閉じる", null)
                .show();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString(TEXT, sentence.getText().toString());
    }

    @Override
    protected void onResume() {
        super.onResume();
        update();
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
