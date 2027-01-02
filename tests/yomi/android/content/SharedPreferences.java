package android.content;
import java.util.*;
public class SharedPreferences {
    private final Map<String, Boolean> values = new HashMap<>();
    public boolean getBoolean(String key, boolean other) {
        return values.getOrDefault(key, other);
    }
    public Editor edit() { return new Editor(); }
    public class Editor {
        public Editor putBoolean(String key, boolean v) { values.put(key, v); return this; }
        public void apply() { }
    }
}
