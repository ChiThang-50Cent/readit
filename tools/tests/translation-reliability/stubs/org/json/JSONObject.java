package org.json;

import java.util.LinkedHashMap;
import java.util.Map;

/** Tiny test-only JSONObject covering the calls made by Translator and its prompt helpers. */
public class JSONObject {
    private final Map<String, Object> values = new LinkedHashMap<>();

    public JSONObject put(String key, Object value) {
        values.put(key, value);
        return this;
    }

    public JSONObject put(String key, int value) {
        values.put(key, value);
        return this;
    }

    public JSONObject optJSONObject(String key) {
        Object value = values.get(key);
        return value instanceof JSONObject ? (JSONObject) value : null;
    }

    public String optString(String key, String fallback) {
        Object value = values.get(key);
        return value == null ? fallback : String.valueOf(value);
    }

    @Override public String toString() {
        return values.toString();
    }
}
