package android.content;
public class Intent {
    public static final int FLAG_ACTIVITY_NEW_TASK=0x10000000;
    public Intent() {}
    public Intent(String a) {}
    public Intent(Context c, Class<?> cls) {}
    public Intent addFlags(int f){ return this; }
}
