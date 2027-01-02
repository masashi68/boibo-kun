package jp.boibokun.tts;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

/**
 * キャラの丸いアイコン。声の一覧、最初の画面の声の行、画面の端の丸
 * （ReadingMark）で使う。
 * 公式の決まりで、アプリに入れて配ってよいと分かった絵だけを使い、ほかの
 * キャラは頭文字にする。†聖騎士 紅桜†だけは、規約で認められたファンアート
 * （画像AIの絵）。絵の出典と根拠は assets/faces/NOTICE.txt。
 * 絵を足すときは、imageOf の表・res/drawable-nodpi・NOTICE の3つをそろえる
 * （tests/run-tests.py が食い違いを調べる）。
 */
final class FaceIcon {
    private FaceIcon() {}

    private static final int ROW_DP = 44;
    /** 文字を大きくしている人には、この倍率までアイコンも大きくする。 */
    private static final float MAX_SCALE = 1.5f;
    /** 明るい地の色に置く文字の色。 */
    private static final int DARK_LETTER = 0xFF1A1D19;

    private static int imageOf(String character) {
        switch (character) {
            case "ずんだもん": return R.drawable.face_zundamon;
            case "四国めたん": return R.drawable.face_metan;
            case "九州そら": return R.drawable.face_sora;
            case "中国うさぎ": return R.drawable.face_usagi;
            case "中部つるぎ": return R.drawable.face_tsurugi;
            case "東北ずん子": return R.drawable.face_zunko;
            case "東北きりたん": return R.drawable.face_kiritan;
            case "東北イタコ": return R.drawable.face_itako;
            case "あんこもん": return R.drawable.face_anko;
            case "No.7": return R.drawable.face_no7;
            case "†聖騎士 紅桜†": return R.drawable.face_benizakura;
            default: return 0;
        }
    }

    static Drawable of(Context c, String character) {
        int image = imageOf(character);
        if (image != 0) return c.getDrawable(image);
        FaceInitial.Tone tone = FaceInitial.toneOf(character);
        int[] colors = c.getResources().getIntArray(R.array.face_colors);
        return new Initial(FaceInitial.of(character),
                colors[tone == null ? 0 : tone.ordinal()]);
    }

    /** 行の先頭用。大きさを決めてあり、setCompoundDrawablesRelative に渡せる。 */
    static Drawable forRow(Context c, String character) {
        Drawable d = of(c, character);
        float scale = c.getResources().getConfiguration().fontScale;
        int size = Ui.dp(c, ROW_DP * Math.max(1f, Math.min(MAX_SCALE, scale)));
        d.setBounds(0, 0, size, size);
        return d;
    }

    /** 色の丸に頭文字を置く。文字は、地の色の上で見やすいほうの色にする。 */
    private static final class Initial extends Drawable {
        private final String text;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint letter = new Paint(Paint.ANTI_ALIAS_FLAG);

        Initial(String text, int color) {
            this.text = text;
            fill.setColor(color);
            float light = Color.luminance(color) + 0.05f;
            letter.setColor(1.05f / light >= light
                    / (Color.luminance(DARK_LETTER) + 0.05f) ? Color.WHITE : DARK_LETTER);
            letter.setTypeface(Typeface.DEFAULT_BOLD);
            letter.setTextAlign(Paint.Align.CENTER);
        }

        @Override
        protected void onBoundsChange(Rect b) {
            letter.setTextSize(b.height() * (text.length() > 1 ? 0.4f : 0.5f));
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            float x = b.exactCenterX();
            float y = b.exactCenterY();
            canvas.drawCircle(x, y, Math.min(b.width(), b.height()) / 2f, fill);
            canvas.drawText(text, x, y - (letter.ascent() + letter.descent()) / 2f, letter);
        }

        @Override
        public void setAlpha(int alpha) {
            fill.setAlpha(alpha);
            letter.setAlpha(alpha);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter filter) {
            fill.setColorFilter(filter);
            letter.setColorFilter(filter);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
