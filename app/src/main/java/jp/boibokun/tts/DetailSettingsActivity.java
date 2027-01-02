package jp.boibokun.tts;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** 一度決めたらあまり触らない設定。 */
public class DetailSettingsActivity extends BaseActivity {
    private TextView seenCount;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SharedPreferences prefs = getSharedPreferences(
                SelectionReadService.AUTO_PREFS, MODE_PRIVATE);
        LinearLayout body = Ui.page(this, "詳しい設定", true);

        LinearLayout basic = Ui.card(body, "読み方と表示");
        prefSwitch(basic, prefs, SelectionReadService.AUTO_OWN_KEY, false,
                "自分の文章も読む", "オフなら、相手の文章だけ読みます");
        Ui.divider(basic);
        prefSwitch(basic, prefs, SelectionReadService.INDICATOR_KEY, true,
                "画面の端にキャラの丸を出す",
                "いまの声のキャラのアイコンです。輪が緑なら待機中、オレンジなら"
                        + "読み上げ中。このアプリを開いている間は出ません");

        LinearLayout seen = Ui.card(body, "既読履歴");
        seenCount = Ui.text(seen, "");
        Ui.note(seen, "一度読んだ文章や過去の会話を読み直さないための記録です。"
                + "本文は保存していません。");
        Ui.secondary(seen, "既読履歴をクリア", this::confirmClearSeen);

        LinearLayout target = Ui.card(body, "Museとして読むアプリ");
        Ui.note(target, "ふつうは空のままで使えます（com.facebook.aura と、名前に "
                + "muse を含むアプリが対象）。Museを読まないときだけ、「診断」に出る"
                + "パッケージ名を入れてください。名前の一部でもかまいません。");
        EditText input = new EditText(this);
        input.setHint("例: com.example.muse");
        input.setContentDescription("対象パッケージ名");
        input.setSingleLine(true);
        input.setText(prefs.getString(SelectionReadService.AUTO_PACKAGE_KEY, ""));
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.setMargins(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        input.setMinHeight(Ui.dp(this, 48));
        target.addView(input, lp);
        Ui.secondary(target, "対象パッケージ名を保存", () -> {
            prefs.edit().putString(SelectionReadService.AUTO_PACKAGE_KEY,
                    input.getText().toString().trim()).apply();
            Toast.makeText(this, "保存しました", Toast.LENGTH_SHORT).show();
        });
        updateSeenCount();
    }

    static Switch prefSwitch(LinearLayout card, SharedPreferences prefs, String key,
            boolean defaultValue, String main, String sub) {
        Switch s = Ui.toggle(card, main, sub);
        s.setChecked(prefs.getBoolean(key, defaultValue));
        s.setOnCheckedChangeListener((v, checked) ->
                prefs.edit().putBoolean(key, checked).apply());
        return s;
    }

    private void confirmClearSeen() {
        new AlertDialog.Builder(this)
                .setTitle("既読履歴をクリアしますか")
                .setMessage("元に戻せません。クリアすると、過去の会話を開いたときに"
                        + "読み直すことがあります。いま表示中の文章は読み直しません。")
                .setPositiveButton("クリアする", (d, w) -> clearSeen())
                .setNegativeButton("やめる", null)
                .show();
    }

    private void clearSeen() {
        SharedPreferences seen = getSharedPreferences(
                SelectionReadService.SEEN_PREFS, MODE_PRIVATE);
        seen.edit()
                .remove(SelectionReadService.SEEN_KEY)
                .putInt(SelectionReadService.SEEN_GEN_KEY,
                        seen.getInt(SelectionReadService.SEEN_GEN_KEY, 0) + 1)
                .apply();
        updateSeenCount();
        Toast.makeText(this, "既読履歴をクリアしました", Toast.LENGTH_SHORT).show();
    }

    private void updateSeenCount() {
        String stored = getSharedPreferences(
                SelectionReadService.SEEN_PREFS, MODE_PRIVATE)
                .getString(SelectionReadService.SEEN_KEY, "");
        int count = stored == null || stored.isEmpty()
                ? 0 : stored.split("\n").length;
        seenCount.setText("いまの記録: " + count + "件");
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateSeenCount();
    }
}
