package org.json;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

public class JSONObject {
    public static final Object NULL = new Object() {
        @Override public String toString() { return "null"; }
    };

    private final Map<String, Object> values = new LinkedHashMap<>();

    public JSONObject() {}

    public JSONObject(String source) throws JSONException {
        Object parsed = JsonText.parse(source);
        if (!(parsed instanceof Map)) throw new JSONException("Expected JSON object");
        Map<?, ?> map = (Map<?, ?>) parsed;
        for (Map.Entry<?, ?> entry : map.entrySet())
            values.put(String.valueOf(entry.getKey()), wrap(entry.getValue()));
    }

    private static Object wrap(Object value) {
        if (value instanceof Map) {
            JSONObject object = new JSONObject();
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet())
                object.values.put(String.valueOf(entry.getKey()), wrap(entry.getValue()));
            return object;
        }
        if (value instanceof java.util.List) {
            JSONArray array = new JSONArray();
            for (Object item : (java.util.List<?>) value) array.put(wrap(item));
            return array;
        }
        return value;
    }

    Map<String, Object> entries() { return values; }

    public JSONObject put(String key, Object value) throws JSONException {
        if (value == null) values.remove(key);
        else values.put(key, value);
        return this;
    }

    public JSONObject put(String key, boolean value) { values.put(key, value); return this; }
    public JSONObject put(String key, int value) { values.put(key, value); return this; }
    public JSONObject put(String key, long value) { values.put(key, value); return this; }
    public JSONObject put(String key, double value) { values.put(key, value); return this; }

    public Object get(String key) throws JSONException {
        if (!values.containsKey(key)) throw new JSONException("No value for " + key);
        return values.get(key);
    }

    public Object opt(String key) { return values.get(key); }

    public boolean has(String key) { return values.containsKey(key); }

    public Object remove(String key) { return values.remove(key); }

    public Iterator<String> keys() { return values.keySet().iterator(); }

    public int length() { return values.size(); }

    public String optString(String key) { return optString(key, ""); }

    public String optString(String key, String fallback) {
        Object value = values.get(key);
        if (value == null || value == NULL) return fallback;
        return String.valueOf(value);
    }

    public int optInt(String key) { return optInt(key, 0); }

    public int optInt(String key, int fallback) {
        Object value = values.get(key);
        if (value instanceof Number) return ((Number) value).intValue();
        return fallback;
    }

    public long optLong(String key) { return optLong(key, 0); }

    public long optLong(String key, long fallback) {
        Object value = values.get(key);
        if (value instanceof Number) return ((Number) value).longValue();
        return fallback;
    }

    public double optDouble(String key) { return optDouble(key, Double.NaN); }

    public double optDouble(String key, double fallback) {
        Object value = values.get(key);
        if (value instanceof Number) return ((Number) value).doubleValue();
        return fallback;
    }

    public boolean optBoolean(String key) { return optBoolean(key, false); }

    public boolean optBoolean(String key, boolean fallback) {
        Object value = values.get(key);
        if (value instanceof Boolean) return (Boolean) value;
        return fallback;
    }

    public JSONObject optJSONObject(String key) {
        Object value = values.get(key);
        return value instanceof JSONObject ? (JSONObject) value : null;
    }

    public JSONArray optJSONArray(String key) {
        Object value = values.get(key);
        return value instanceof JSONArray ? (JSONArray) value : null;
    }

    @Override public String toString() {
        return JsonText.stringify(this);
    }
}
