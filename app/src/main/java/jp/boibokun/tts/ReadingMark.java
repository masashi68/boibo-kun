package jp.boibokun.tts;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/**
 * 画面の端に出す丸。いまの声のキャラのアイコンを輪で囲み、輪の色と太さで
 * 待機中（緑、細い）と読み上げ中（オレンジ、太い）を見分ける。
 */
final class ReadingMark extends Drawable {
    static final int SIZE_DP = 40;
    /** 外側から、白い縁、輪、白いすき間、顔。すき間は輪が太いときも1dp残す。 */
    private static final float EDGE_DP = 1f;
    private static final float WAIT_RING_DP = 3f;
    private static final float READ_RING_DP = 5f;
    private static final float GAP_DP = 1f;
    private static final int WAIT_COLOR = 0xFF2E9E3B;
    private static final int READ_COLOR = 0xFFF08C14;

    private final float density;
    private final Paint white = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Drawable face;
    private boolean reading;

    ReadingMark(float density, Drawable face) {
        this.density = density;
        this.face = face;
        white.setColor(0xFFFFFFFF);
        ring.setStyle(Paint.Style.STROKE);
    }

    void setFace(Drawable face) {
        this.face = face;
        onBoundsChange(getBounds());
        invalidateSelf();
    }

    /** 読み上げのたびに何度も呼ばれるので、変わったときだけ描き直す。 */
    void setReading(boolean reading) {
        if (this.reading == reading) return;
        this.reading = reading;
        invalidateSelf();
    }

    @Override
    protected void onBoundsChange(Rect b) {
        int inset = Math.round((EDGE_DP + READ_RING_DP + GAP_DP) * density);
        face.setBounds(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        float x = b.exactCenterX();
        float y = b.exactCenterY();
        float radius = Math.min(b.width(), b.height()) / 2f;
        canvas.drawCircle(x, y, radius, white);
        float width = (reading ? READ_RING_DP : WAIT_RING_DP) * density;
        ring.setColor(reading ? READ_COLOR : WAIT_COLOR);
        ring.setStrokeWidth(width);
        canvas.drawCircle(x, y, radius - EDGE_DP * density - width / 2, ring);
        face.draw(canvas);
    }

    @Override
    public void setAlpha(int alpha) { }

    @Override
    public void setColorFilter(ColorFilter filter) { }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
