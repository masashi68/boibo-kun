package android.system;
public class Os {
    public static String tmpdir;
    public static void setenv(String name, String value, boolean overwrite) {
        if (name.equals("TMPDIR")) tmpdir = value;
    }
}
