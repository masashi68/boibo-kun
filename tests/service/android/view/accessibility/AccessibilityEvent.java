package android.view.accessibility;
import java.util.*;
public class AccessibilityEvent {
    public static final int TYPE_VIEW_TEXT_SELECTION_CHANGED=8192;
    public static final int TYPE_WINDOW_STATE_CHANGED=32;
    public static final int TYPE_VIEW_SCROLLED=4096;
    public static final int TYPE_WINDOW_CONTENT_CHANGED=2048;
    public int type; public String pkg;
    public int scrollY=-1; public int maxScrollY=-1;
    public int fromIndex=-1; public int toIndex=-1; public int itemCount=0;
    public int scrollDeltaY=-1; public int getScrollDeltaY(){return scrollDeltaY;}
    public int getEventType(){return type;}
    public CharSequence getPackageName(){return pkg;}
    public List<CharSequence> getText(){return Collections.emptyList();}
    public int getFromIndex(){return fromIndex;} public int getToIndex(){return toIndex;}
    public int getScrollY(){return scrollY;} public int getMaxScrollY(){return maxScrollY;}
    public int getItemCount(){return itemCount;}
    public AccessibilityNodeInfo getSource(){return null;}
}
