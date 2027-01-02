package android.content;
import java.io.File;
import java.util.*;
public class Context {
    public static final int MODE_PRIVATE = 0;
    private final Map<String, SharedPreferences> prefs = new HashMap<>();
    public Context getApplicationContext() { return this; }
    public synchronized SharedPreferences getSharedPreferences(String n, int m) {
        return prefs.computeIfAbsent(n, k -> new SharedPreferences());
    }
    public File getFilesDir() { return new File("files"); }
    public android.content.res.AssetManager getAssets() { throw new IllegalStateException(); }
    public android.content.pm.ApplicationInfo getApplicationInfo() { throw new IllegalStateException(); }
}
