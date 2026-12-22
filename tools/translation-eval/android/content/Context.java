package android.content;

import java.util.HashMap;
import java.util.Map;

public class Context {
    private final Map<String, SharedPreferences> prefs = new HashMap<>();

    public Context getApplicationContext() { return this; }

    public SharedPreferences getSharedPreferences(String name, int mode) {
        return prefs.computeIfAbsent(name, key -> new SharedPreferences());
    }
}
