package android.content;
import android.content.res.AssetManager;
import java.io.File;
public class Context {
    public static final int MODE_PRIVATE = 0;
    /** アプリの保存領域の代わり。 */
    public static File root;
    private final SharedPreferences prefs = new SharedPreferences();
    public Context getApplicationContext() { return this; }
    public File getFilesDir() { return new File(root, "files"); }
    public File getCacheDir() { return new File(root, "cache"); }
    public AssetManager getAssets() { return new AssetManager(); }
    public SharedPreferences getSharedPreferences(String name, int mode) { return prefs; }
}
