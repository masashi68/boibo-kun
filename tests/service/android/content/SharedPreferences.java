package android.content;
import java.util.*;
public class SharedPreferences {
    public interface OnSharedPreferenceChangeListener {
        void onSharedPreferenceChanged(SharedPreferences p, String key); }
    static final Map<String,SharedPreferences> ALL=new HashMap<>();
    final Map<String,Object> map=new HashMap<>();
    final List<OnSharedPreferenceChangeListener> listeners=new ArrayList<>();
    public static SharedPreferences get(String name){
        return ALL.computeIfAbsent(name,k->new SharedPreferences()); }
    public static void clearAll(){ ALL.clear(); }
    public boolean getBoolean(String k,boolean d){ Object v=map.get(k); return v instanceof Boolean?(Boolean)v:d; }
    public String getString(String k,String d){ Object v=map.get(k); return v instanceof String?(String)v:d; }
    public int getInt(String k,int d){ Object v=map.get(k); return v instanceof Integer?(Integer)v:d; }
    public long getLong(String k,long d){ Object v=map.get(k); return v instanceof Long?(Long)v:d; }
    public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l){ listeners.add(l); }
    public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l){ listeners.remove(l); }
    public Editor edit(){ return new Editor(); }
    public class Editor{
        final Map<String,Object> pending=new HashMap<>();
        public Editor putBoolean(String k,boolean v){pending.put(k,v);return this;}
        public Editor putString(String k,String v){pending.put(k,v);return this;}
        public Editor putInt(String k,int v){pending.put(k,v);return this;}
        public Editor putLong(String k,long v){pending.put(k,v);return this;}
        public void apply(){ List<String> keys=new ArrayList<>(pending.keySet());
            map.putAll(pending);
            for(String k:keys) for(OnSharedPreferenceChangeListener l:new ArrayList<>(listeners))
                l.onSharedPreferenceChanged(SharedPreferences.this,k); }
    }
}
