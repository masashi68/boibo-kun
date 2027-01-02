package android.content;
import java.io.File;
public class Context {
    public static final int MODE_PRIVATE = 0;
    private final SharedPreferences prefs = new SharedPreferences();
    public SharedPreferences getSharedPreferences(String n, int m) { return prefs; }
    public File getFilesDir() { return new File("files"); }
}
