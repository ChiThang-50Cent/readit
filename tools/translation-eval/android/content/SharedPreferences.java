package android.content;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class SharedPreferences {
    private final Map<String, String> values = new ConcurrentHashMap<>();

    public boolean contains(String key) { return values.containsKey(key); }
    public String getString(String key, String fallback) { return values.getOrDefault(key, fallback); }
    public boolean getBoolean(String key, boolean fallback) { return fallback; }
    public Editor edit() { return new Editor(); }

    public class Editor {
        public Editor putString(String key, String value) { values.put(key, value); return this; }
        public Editor clear() { values.clear(); return this; }
        public void apply() {}
    }
}
