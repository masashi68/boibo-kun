package android.view;
public class WindowManager {
    public static class LayoutParams {
        public static final int TYPE_ACCESSIBILITY_OVERLAY=2032;
        public static final int FLAG_NOT_FOCUSABLE=8;
        public static final int WRAP_CONTENT=-2;
        public int width,height,type,flags,format,gravity,x,y;
        public LayoutParams(int w,int h,int t,int f,int fmt){
            width=w;height=h;type=t;flags=f;format=fmt; }
    }
    public void addView(View v,LayoutParams p) {}
    public void updateViewLayout(View v,LayoutParams p) {}
    public void removeView(View v) {}
}
