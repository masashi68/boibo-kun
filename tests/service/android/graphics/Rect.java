package android.graphics;
import java.util.Objects;
public class Rect {
    public int left,top,right,bottom;
    public Rect() {}
    public Rect(int l,int t,int r,int b){left=l;top=t;right=r;bottom=b;}
    public int width(){return right-left;} public int height(){return bottom-top;}
    public boolean setIntersect(Rect a,Rect b){
        left=Math.max(a.left,b.left); top=Math.max(a.top,b.top);
        right=Math.min(a.right,b.right); bottom=Math.min(a.bottom,b.bottom);
        return left<right && top<bottom; }
    public boolean equals(Object o){ if(!(o instanceof Rect))return false; Rect r=(Rect)o;
        return left==r.left&&top==r.top&&right==r.right&&bottom==r.bottom; }
    public int hashCode(){ return Objects.hash(left,top,right,bottom); }
}
