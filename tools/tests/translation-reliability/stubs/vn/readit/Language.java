package vn.readit;

import org.json.JSONObject;

/** Minimal test-only Language used by the Translator harness. */
final class Language {
    static final String AUTO = "auto", EN = "en", JA = "ja", ZH = "zh", KO = "ko", VI = "vi";

    private Language() {}

    static String label(String code) {
        if (code == null) return "Auto";
        switch (code) {
            case EN: return "English";
            case JA: return "Japanese";
            case ZH: return "Chinese";
            case KO: return "Korean";
            case VI: return "Vietnamese";
            default: return "Auto";
        }
    }

    static String target(JSONObject settings) {
        String value = settings == null ? "" : settings.optString("targetLang", VI);
        return EN.equals(value) || JA.equals(value) || ZH.equals(value) || KO.equals(value) || VI.equals(value)
                ? value : VI;
    }

    static String source(JSONObject settings, String sample) {
        String value = settings == null ? "" : settings.optString("sourceLang", EN);
        return AUTO.equals(value) || value.isEmpty() ? EN : value;
    }

    static boolean same(String source, String target) {
        return source != null && source.equals(target);
    }

    static String translationModel(String base, String target) {
        return VI.equals(target) ? base : base + "@" + target;
    }
}
