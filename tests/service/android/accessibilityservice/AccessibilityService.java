package android.accessibilityservice;
import android.content.Context;
import android.view.accessibility.*;
import java.util.*;
public class AccessibilityService extends Context {
    public static AccessibilityNodeInfo root;
    protected void onServiceConnected() {}
    public void onAccessibilityEvent(AccessibilityEvent e) {}
    public void onInterrupt() {}
    public boolean onUnbind(android.content.Intent i){return false;}
    public void onDestroy() {}
    public AccessibilityNodeInfo getRootInActiveWindow(){return root;}
    public List<AccessibilityWindowInfo> getWindows(){return Collections.emptyList();}
}
