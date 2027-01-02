package jp.boibokun.tts;

import android.content.Context;
import android.os.Build;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;

/**
 * 数を変える部品。今の値の文字、少しずつ動かす「−」「＋」、大きく動かすつまみ。
 * 値は持たず、いつも設定から読み直して表示する。
 */
final class StepSlider {
    private final int min;
    private final int step;
    private final IntSupplier source;
    private final IntFunction<String> format;
    private final String name;
    private final TextView label;
    private final SeekBar bar;

    /**
     * @param name   値の前に出す名前
     * @param spoken つまみの説明（画面読み上げ用）
     * @param down   「−」の説明（画面読み上げ用）
     * @param up     「＋」の説明（画面読み上げ用）
     * @param step   「−」「＋」1回分。値はこの倍数にそろえながら動かす
     * @param format 値を画面の文字にする
     */
    StepSlider(LinearLayout card, String name, String spoken, String down, String up,
            int min, int max, int step, IntSupplier source, IntConsumer sink,
            IntFunction<String> format) {
        this.min = min;
        this.step = step;
        this.source = source;
        this.format = format;
        this.name = name;
        Context c = card.getContext();

        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(c, 16), Ui.dp(c, 8), Ui.dp(c, 12), 0);
        label = new TextView(c);
        label.setTextSize(16);
        label.setTextColor(c.getColor(R.color.ink));
        row.addView(label, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(stepButton(c, "−", down, -1, sink));
        row.addView(stepButton(c, "＋", up, 1, sink));
        card.addView(row, Ui.matchWrap());

        bar = new SeekBar(c);
        bar.setMax(max - min);
        bar.setKeyProgressIncrement(step);
        bar.setContentDescription(spoken);
        // つまみの上下に余白を足し、指で触れる高さを48dpにする
        bar.setPadding(bar.getPaddingLeft(), Ui.dp(c, 15),
                bar.getPaddingRight(), Ui.dp(c, 15));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar b, int progress, boolean fromUser) {
                if (fromUser) {
                    sink.accept(progress + min);
                    refresh();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { }
        });
        card.addView(bar, Ui.matchWrap());
        refresh();
    }

    private Button stepButton(Context c, String text, String description,
            int direction, IntConsumer sink) {
        Button b = Ui.button(c, text, R.color.soft, R.color.accent);
        b.setContentDescription(description);
        b.setPadding(0, 0, 0, 0);
        b.setTextSize(20);
        b.setOnClickListener(v -> {
            int now = source.getAsInt();
            sink.accept(direction > 0
                    ? (Math.floorDiv(now, step) + 1) * step
                    : Math.floorDiv(now - 1, step) * step);
            refresh();
            b.announceForAccessibility(label.getText());
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                Ui.dp(c, 56), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(Ui.dp(c, 8));
        b.setLayoutParams(lp);
        return b;
    }

    /** 設定の今の値を表示し直す。 */
    void refresh() {
        int value = source.getAsInt();
        String text = format.apply(value);
        label.setText(name + ": " + text);
        if (bar.getProgress() != value - min) bar.setProgress(value - min);
        // 何もしないと、目盛りの中の割合（100%の速さが20%）で読まれてしまう
        if (Build.VERSION.SDK_INT >= 30) bar.setStateDescription(text);
    }
}
