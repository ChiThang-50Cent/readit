package vn.readit;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;

/**
 * Pure-Java settings patch merge used by {@link Library#updateSettings}. Keeps unrelated and
 * concurrently written keys, merges nested objects (such as {@code style}), and refuses to
 * replace damaged JSON with defaults.
 */
final class SettingsMerge {
    private SettingsMerge() {}

    static JSONObject parse(String raw, String fallback) throws JSONException {
        if (raw == null || raw.trim().isEmpty()) return new JSONObject(fallback);
        return new JSONObject(raw);
    }

    /** Applies only the keys present in {@code changes} to {@code base} (deep for objects). */
    static JSONObject merge(JSONObject base, JSONObject changes) throws JSONException {
        JSONObject result = new JSONObject(base.toString());
        Iterator<String> keys = changes.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            Object next = changes.get(key);
            Object current = result.opt(key);
            if (next instanceof JSONObject && current instanceof JSONObject) {
                result.put(key, merge((JSONObject) current, (JSONObject) next));
            } else {
                result.put(key, next);
            }
        }
        return result;
    }

    static String merge(String currentJson, String fallback, JSONObject changes) throws JSONException {
        return merge(parse(currentJson, fallback), changes).toString();
    }
}
