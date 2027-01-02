package android.content;
import java.util.*;
import java.util.concurrent.*;
public class SharedPreferences {
    final Map<String, Object> map = new ConcurrentHashMap<>();
    public boolean contains(String k) { return map.containsKey(k); }
    public int getInt(String k, int d) { return (Integer) map.getOrDefault(k, d); }
    public boolean getBoolean(String k, boolean d) { return (Boolean) map.getOrDefault(k, d); }
    public Editor edit() { return new Editor(); }
    public class Editor {
        public Editor putString(String k, String v) { map.put(k, v); return this; }
        public Editor putInt(String k, int v) { map.put(k, v); return this; }
        public Editor putLong(String k, long v) { map.put(k, v); return this; }
        public Editor putFloat(String k, float v) { map.put(k, v); return this; }
        public Editor putBoolean(String k, boolean v) { map.put(k, v); return this; }
        public void apply() { }
    }
}
