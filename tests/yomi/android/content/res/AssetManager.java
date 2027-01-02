package android.content.res;
import java.io.*;
public class AssetManager {
    /** リポジトリの app/src/main/assets。 */
    public static File root;
    public InputStream open(String path) throws IOException {
        return new FileInputStream(new File(root, path));
    }
}
