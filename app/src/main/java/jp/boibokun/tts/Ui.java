package jp.boibokun.tts;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * 画面の部品。どの画面も同じ見た目・同じ余白・同じ押しやすさにするため、
 * 色（values / values-night）と大きさはここだけで決める。
 * 高さは固定せず最小値だけを決め、文字を大きくしても切れないようにする。
 */
final class Ui {
    private Ui() {}

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    // ---- 画面の枠 ----

    /**
     * 見出し（戻る＋題名）と、縦に流れる本文を持つ画面を作って表示する。
     *
     * @return 部品を足していく本文
     */
    static LinearLayout page(Activity a, String title, boolean back) {
        return page(a, header(a, title, back));
    }

    static LinearLayout page(Activity a, LinearLayout header) {
        LinearLayout root = column(a);
        root.addView(header);
        LinearLayout body = scrollBody(a, root);
        show(a, root);
        return body;
    }

    /** 縦に流れる本文を root に足す。画面下に固定する欄は、この後に足す。 */
    static LinearLayout scrollBody(Activity a, LinearLayout root) {
        LinearLayout body = column(a);
        body.setPadding(dp(a, 16), 0, dp(a, 16), dp(a, 24));
        ScrollView scroll = new ScrollView(a);
        scroll.addView(body, matchWrap());
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return body;
    }

    /** 画面を表示する。ステータスバー・操作バー・キーボードの分を空ける。 */
    static void show(Activity a, View root) {
        // Android 15 以降は画面が端まで広がり、そのままだと上下が
        // バーの下に隠れる。14以前はシステム側で空くので値は0になる。
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                Insets i = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout()
                        | WindowInsets.Type.ime());
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return insets;
            });
        }
        // 開いた直後に入力欄へカーソルが入り、キーボードが出るのを防ぐ
        root.setFocusableInTouchMode(true);
        a.setContentView(root);
    }

    static LinearLayout header(Activity a, String title, boolean back) {
        LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(a, back ? 4 : 16), dp(a, 8), dp(a, 16), dp(a, 8));
        if (back) {
            Button b = new Button(a);
            b.setContentDescription("戻る");
            b.setBackground(ripple(a, Color.TRANSPARENT, 24));
            Drawable arrow = a.getDrawable(R.drawable.ic_back);
            b.setCompoundDrawablesRelativeWithIntrinsicBounds(arrow, null, null, null);
            b.setStateListAnimator(null);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            b.setPadding(dp(a, 12), 0, dp(a, 12), 0);
            b.setOnClickListener(v -> a.finish());
            bar.addView(b, new LinearLayout.LayoutParams(
                    dp(a, 48), dp(a, 48)));
        }
        TextView t = new TextView(a);
        t.setText(title);
        t.setTextSize(22);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(a.getColor(R.color.ink));
        heading(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (back) lp.setMarginStart(dp(a, 4));
        bar.addView(t, lp);
        bar.setMinimumHeight(dp(a, 56));
        return bar;
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** 関係する項目をまとめる白い枠。title が null なら見出し無し。 */
    static LinearLayout card(LinearLayout body, String title) {
        Context c = body.getContext();
        if (title != null) {
            TextView t = new TextView(c);
            t.setText(title);
            t.setTextSize(15);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setTextColor(c.getColor(R.color.accent));
            heading(t);
            LinearLayout.LayoutParams lp = matchWrap();
            lp.setMargins(dp(c, 4), dp(c, 20), dp(c, 4), 0);
            body.addView(t, lp);
        }
        LinearLayout card = column(c);
        card.setBackground(round(c.getColor(R.color.card), dp(c, 16)));
        card.setClipToOutline(true);
        card.setPadding(0, dp(c, 4), 0, dp(c, 4));
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(c, title != null ? 8 : 12);
        body.addView(card, lp);
        return card;
    }

    // ---- 文字 ----

    /** 画面読み上げ（TalkBack）で見出しとして移動できるようにする。 */
    static void heading(View v) {
        if (Build.VERSION.SDK_INT >= 28) v.setAccessibilityHeading(true);
    }

    static TextView text(LinearLayout parent, CharSequence s) {
        return text(parent, s, 15, R.color.ink);
    }

    /** 補足の説明。本文より小さく、色も一段落とす。 */
    static TextView note(LinearLayout parent, CharSequence s) {
        return text(parent, s, 14, R.color.ink_sub);
    }

    private static TextView text(LinearLayout parent, CharSequence s,
            float size, int color) {
        Context c = parent.getContext();
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(c.getColor(color));
        t.setLineSpacing(0, 1.15f);
        LinearLayout.LayoutParams lp = matchWrap();
        lp.setMargins(dp(c, 16), dp(c, 6), dp(c, 16), dp(c, 6));
        parent.addView(t, lp);
        return t;
    }

    /** カードの中の小見出し。 */
    static TextView label(LinearLayout parent, CharSequence s) {
        TextView t = text(parent, s, 16, R.color.ink);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        heading(t);
        ((LinearLayout.LayoutParams) t.getLayoutParams()).topMargin =
                dp(parent.getContext(), 12);
        return t;
    }

    /** 1行目を大きく、2行目以降を小さい補足にした文字。 */
    static CharSequence twoLines(Context c, CharSequence main, CharSequence sub) {
        SpannableStringBuilder b = new SpannableStringBuilder(main);
        if (sub == null || sub.length() == 0) return b;
        b.append("\n");
        int from = b.length();
        b.append(sub);
        b.setSpan(new RelativeSizeSpan(0.85f), from, b.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.setSpan(new ForegroundColorSpan(c.getColor(R.color.ink_sub)),
                from, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return b;
    }

    static void divider(LinearLayout parent) {
        Context c = parent.getContext();
        View v = new View(c);
        v.setBackgroundColor(c.getColor(R.color.line));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.75f)));
        lp.setMarginStart(dp(c, 16));
        parent.addView(v, lp);
    }

    // ---- 押すもの ----

    /** スイッチの行。行全体が押せる。 */
    static Switch toggle(LinearLayout parent, String main, String sub) {
        Context c = parent.getContext();
        Switch s = new Switch(c);
        s.setText(twoLines(c, main, sub));
        s.setTextSize(16);
        s.setTextColor(c.getColor(R.color.ink));
        s.setLineSpacing(0, 1.1f);
        s.setSwitchPadding(dp(c, 16));
        s.setMinHeight(dp(c, 56));
        s.setGravity(Gravity.CENTER_VERTICAL);
        s.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10));
        s.setBackground(ripple(c, Color.TRANSPARENT, 0));
        parent.addView(s, matchWrap());
        return s;
    }

    /** 別の画面へ進む行。 */
    static Button link(LinearLayout parent, CharSequence text, Runnable onClick) {
        Context c = parent.getContext();
        Button b = rowButton(c, text);
        b.setCompoundDrawablesRelativeWithIntrinsicBounds(
                null, null, c.getDrawable(R.drawable.ic_next), null);
        b.setCompoundDrawablePadding(dp(c, 8));
        b.setOnClickListener(v -> onClick.run());
        parent.addView(b, matchWrap());
        return b;
    }

    /** 左寄せの行ボタン（枠なし）。 */
    static Button rowButton(Context c, CharSequence text) {
        Button b = new Button(c);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(16);
        b.setTypeface(Typeface.DEFAULT);
        b.setTextColor(c.getColor(R.color.ink));
        b.setLineSpacing(0, 1.1f);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setStateListAnimator(null);
        b.setMinHeight(dp(c, 56));
        b.setMinimumHeight(dp(c, 56));
        b.setPadding(dp(c, 16), dp(c, 10), dp(c, 12), dp(c, 10));
        b.setBackground(ripple(c, Color.TRANSPARENT, 0));
        return b;
    }

    /** その画面で一番してほしい操作。1枚のカードに1つまで。 */
    static Button primary(LinearLayout parent, String text, Runnable onClick) {
        Button b = button(parent.getContext(), text,
                R.color.accent, R.color.on_accent);
        b.setOnClickListener(v -> onClick.run());
        parent.addView(b, buttonParams(parent.getContext()));
        return b;
    }

    static Button secondary(LinearLayout parent, String text, Runnable onClick) {
        Button b = button(parent.getContext(), text, R.color.soft, R.color.accent);
        b.setOnClickListener(v -> onClick.run());
        parent.addView(b, buttonParams(parent.getContext()));
        return b;
    }

    static Button button(Context c, String text, int bg, int fg) {
        Button b = new Button(c);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(16);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(c.getColor(fg));
        b.setStateListAnimator(null);
        b.setMinHeight(dp(c, 48));
        b.setMinimumHeight(dp(c, 48));
        b.setMinWidth(dp(c, 48));
        b.setMinimumWidth(dp(c, 48));
        b.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10));
        b.setBackground(ripple(c, c.getColor(bg), 24));
        return b;
    }

    private static LinearLayout.LayoutParams buttonParams(Context c) {
        LinearLayout.LayoutParams lp = matchWrap();
        lp.setMargins(dp(c, 16), dp(c, 8), dp(c, 16), dp(c, 8));
        return lp;
    }

    /** 画面の一番上の答えの色。正常は緑、故障ではない知らせは灰色、困りごとは赤。 */
    static void stateColors(LinearLayout card, HomeState.Kind kind, TextView... texts) {
        Context c = card.getContext();
        boolean ok = kind == HomeState.Kind.OK;
        boolean warn = kind == HomeState.Kind.WARN;
        card.setBackground(round(c.getColor(ok ? R.color.ok_bg
                : warn ? R.color.warn_bg : R.color.idle_bg), dp(c, 16)));
        for (TextView t : texts) {
            t.setTextColor(c.getColor(ok ? R.color.ok_ink
                    : warn ? R.color.warn_ink : R.color.idle_ink));
        }
    }

    static GradientDrawable round(int color, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radiusPx);
        return d;
    }

    /** 押したことが分かる背景。 */
    static Drawable ripple(Context c, int color, int radiusDp) {
        float r = dp(c, radiusDp);
        return new RippleDrawable(
                ColorStateList.valueOf(c.getColor(R.color.press)),
                color == Color.TRANSPARENT ? null : round(color, r),
                round(Color.WHITE, r));
    }

    // ---- Androidの設定画面へ ----

    static void openAccessibilitySettings(Activity a) {
        open(a, new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
    }

    static void open(Activity a, Intent intent) {
        try {
            a.startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(a, "設定を開けませんでした: " + e, Toast.LENGTH_LONG).show();
        }
    }

    /** 同梱した物の出典と利用条件を、そのまま見せる。 */
    static void notice(Activity a, String title, String asset) {
        String text;
        try (InputStream in = a.getAssets().open(asset)) {
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) all.write(buf, 0, n);
            text = all.toString("UTF-8");
        } catch (IOException e) {
            text = "表示できませんでした: " + e;
        }
        new AlertDialog.Builder(a)
                .setTitle(title)
                .setMessage(text)
                .setPositiveButton("閉じる", null)
                .show();
    }

    /** スマホのブラウザで開く。アプリ自身は通信しない。 */
    static void openWeb(Activity a, String url) {
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(a, "ページを開けるブラウザがありません", Toast.LENGTH_LONG).show();
        }
    }

    static String versionName(Context c) {
        try {
            String v = c.getPackageManager()
                    .getPackageInfo(c.getPackageName(), 0).versionName;
            return v == null || v.isEmpty() ? "不明" : "v" + v;
        } catch (Exception e) {
            return "不明";
        }
    }
}
