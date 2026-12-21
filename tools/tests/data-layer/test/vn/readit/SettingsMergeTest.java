package vn.readit;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Desktop regression for the settings patch merge used by Library.updateSettings. */
public final class SettingsMergeTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void equals(Object expected, Object actual, String label) {
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(label + ": expected [" + expected + "] got [" + actual + "]");
    }

    public static void main(String[] args) throws Exception {
        String base = "{\"voiceId\":\"\",\"speed\":1.0,\"mode\":\"vietnamese\","
                + "\"style\":{\"register\":\"natural\",\"pronouns\":\"auto\",\"note\":\"\",\"names\":\"keep\"},"
                + "\"music\":[\"a\"]}";
        JSONObject patch = new JSONObject()
                .put("voiceId", "voice-2")
                .put("style", new JSONObject().put("register", "formal"));
        JSONObject merged = new JSONObject(SettingsMerge.merge(base, "{}", patch));
        equals("voice-2", merged.optString("voiceId"), "patched key");
        equals("vietnamese", merged.optString("mode"), "unrelated key preserved");
        equals(1.0, merged.optDouble("speed"), "numeric key preserved");
        equals(1, ((JSONArray) merged.opt("music")).length(), "array preserved");
        JSONObject style = merged.optJSONObject("style");
        equals("formal", style.optString("register"), "nested style patched");
        equals("auto", style.optString("pronouns"), "nested style sibling preserved");
        equals("keep", style.optString("names"), "nested style sibling preserved");

        // Two concurrent writers each read the latest row and patch only their own key.
        String afterVoice = SettingsMerge.merge(base, "{}", new JSONObject().put("voiceId", "v1"));
        String afterSpeed = SettingsMerge.merge(afterVoice, "{}", new JSONObject().put("speed", 1.25));
        JSONObject both = new JSONObject(afterSpeed);
        equals("v1", both.optString("voiceId"), "voice survives later speed update");
        equals(1.25, both.optDouble("speed"), "speed applied on latest row");

        // Arrays and scalar values replace, nested objects merge.
        JSONObject replace = new JSONObject().put("music", new JSONArray().put("b"))
                .put("style", new JSONObject().put("note", "short lines"));
        JSONObject replaced = new JSONObject(SettingsMerge.merge(base, "{}", replace));
        equals(1, ((JSONArray) replaced.opt("music")).length(), "array replaced");
        equals("b", ((JSONArray) replaced.opt("music")).opt(0), "array new value");
        equals("short lines", replaced.optJSONObject("style").optString("note"), "deep style patch");

        // A missing/empty row falls back to defaults, but damaged JSON is never replaced.
        JSONObject fromEmpty = new JSONObject(SettingsMerge.merge("", "{\"speed\":2.0}", new JSONObject().put("mode", "original")));
        equals(2.0, fromEmpty.optDouble("speed"), "fallback used for empty row");
        equals("original", fromEmpty.optString("mode"), "patch applied over fallback");
        boolean threw = false;
        try {
            SettingsMerge.merge("{broken", "{}", new JSONObject().put("voiceId", "v"));
        } catch (JSONException expected) {
            threw = true;
        }
        check(threw, "damaged settings must throw instead of being overwritten");
        System.out.println("SettingsMergeTest: ALL PASS");
    }
}
