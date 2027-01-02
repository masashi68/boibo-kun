package android.content;
import java.util.*;
public class Context {
    public static final int MODE_PRIVATE = 0;
    private static final Map<String, SharedPreferences> PREFS = new HashMap<>();
    public Context getApplicationContext() { return this; }
    public synchronized SharedPreferences getSharedPreferences(String n, int m) {
        synchronized (PREFS) { return PREFS.computeIfAbsent(n, k -> new SharedPreferences()); }
    }
}
