package android.view.accessibility;
import java.util.*;
public class AccessibilityEvent {
    public static final int TYPE_VIEW_TEXT_SELECTION_CHANGED=8192;
    public static final int TYPE_WINDOW_STATE_CHANGED=32;
    public static final int TYPE_VIEW_SCROLLED=4096;
    public static final int TYPE_WINDOW_CONTENT_CHANGED=2048;
    public int type; public String pkg;
    public int getEventType(){return type;}
    public CharSequence getPackageName(){return pkg;}
    public List<CharSequence> getText(){return Collections.emptyList();}
    public int getFromIndex(){return -1;} public int getToIndex(){return -1;}
    public int getScrollY(){return -1;} public int getMaxScrollY(){return -1;}
    public int getItemCount(){return 0;}
    public AccessibilityNodeInfo getSource(){return null;}
}
