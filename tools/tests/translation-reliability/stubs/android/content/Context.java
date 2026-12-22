package android.content;

import java.util.HashMap;
import java.util.Map;

/** Minimal desktop stand-in for the Android context fields Translator reads. */
public class Context {
    private final Map<String, SharedPreferences> prefs = new HashMap<>();

    public Context getApplicationContext() {
        return this;
    }

    public SharedPreferences getSharedPreferences(String name, int mode) {
        return prefs.computeIfAbsent(name, key -> new Prefs());
    }

    private static final class Prefs implements SharedPreferences {
        private final Map<String, String> values = new HashMap<>();

        @Override public String getString(String key, String fallback) {
            return values.containsKey(key) ? values.get(key) : fallback;
        }

        @Override public boolean getBoolean(String key, boolean fallback) {
            return values.containsKey(key) ? Boolean.parseBoolean(values.get(key)) : fallback;
        }

        @Override public Editor edit() {
            return new Editor() {
                @Override public Editor putString(String key, String value) {
                    values.put(key, value);
                    return this;
                }

                @Override public Editor putBoolean(String key, boolean value) {
                    return putString(key, Boolean.toString(value));
                }

                @Override public void apply() {}
            };
        }
    }
}
