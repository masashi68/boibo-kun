package android.view.accessibility;
import android.graphics.Rect;
import java.util.*;
public class AccessibilityNodeInfo {
    public String text="", desc="", pkg="", className="android.widget.TextView", viewId="";
    public Rect bounds=new Rect();
    public List<AccessibilityNodeInfo> children=new ArrayList<>();
    public boolean visible=true, editable=false, password=false;
    public CharSequence getText(){return text;}
    public CharSequence getContentDescription(){return desc;}
    public CharSequence getPackageName(){return pkg;}
    public CharSequence getClassName(){return className;}
    public String getViewIdResourceName(){return viewId;}
    public boolean isVisibleToUser(){return visible;}
    public boolean isEditable(){return editable;}
    public boolean isPassword(){return password;}
    public boolean showingHint=false;
    public boolean isShowingHintText(){return showingHint;}
    public void getBoundsInScreen(Rect r){ r.left=bounds.left;r.top=bounds.top;r.right=bounds.right;r.bottom=bounds.bottom; }
    public int getChildCount(){return children.size();}
    public AccessibilityNodeInfo getChild(int i){return children.get(i);}
    public int getTextSelectionStart(){return -1;}
    public int getTextSelectionEnd(){return -1;}
    public void recycle() {}
}
