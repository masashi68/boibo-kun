package android.view;
import android.content.Context;
import android.graphics.drawable.Drawable;
public class View {
    public interface OnClickListener{ void onClick(View v); }
    public interface OnTouchListener{ boolean onTouch(View v,MotionEvent e); }
    public View(Context c) {}
    public void setOnClickListener(OnClickListener l) {}
    public void setOnTouchListener(OnTouchListener l) {}
    public void setBackground(Drawable d) {}
    public void setContentDescription(CharSequence s) {}
}
