package vn.readit;

import org.json.JSONObject;

import java.util.Locale;

/** Source and target languages for reading, translation and narration. */
final class Language {
    static final String AUTO = "auto", EN = "en", JA = "ja", ZH = "zh", KO = "ko", VI = "vi";
    static final String[] SOURCES = {AUTO, EN, JA, ZH, KO, VI};
    static final String[] TARGETS = {VI, EN, JA, ZH, KO};

    private Language() {}

    static String label(String code) {
        if (code == null) return "Auto";
        switch (code.toLowerCase(Locale.ROOT)) {
            case EN: return "English";
            case JA: return "Japanese";
            case ZH: return "Chinese";
            case KO: return "Korean";
            case VI: return "Vietnamese";
            default: return "Auto";
        }
    }

    /** Short label used in tabs where the language is obvious from context. */
    static String shortLabel(String code) {
        if (VI.equals(code)) return "Vietnamese";
        return label(code);
    }

    static String tag(String code) {
        switch (code) {
            case JA: return "ja-JP";
            case ZH: return "zh-CN";
            case KO: return "ko-KR";
            case VI: return "vi-VN";
            default: return "en-US";
        }
    }

    static Locale locale(String code) {
        return Locale.forLanguageTag(tag(code));
    }

    static String target(JSONObject settings) {
        String value = settings == null ? "" : settings.optString("targetLang", VI);
        for (String target : TARGETS) if (target.equals(value)) return target;
        return VI;
    }

    /** Configured source code, or Auto. */
    static String configuredSource(JSONObject settings) {
        String value = settings == null ? "" : settings.optString("sourceLang", AUTO);
        for (String source : SOURCES) if (source.equals(value)) return value;
        return AUTO;
    }

    /** Actual source language, detecting when the book is set to Auto. */
    static String source(JSONObject settings, String sample) {
        String configured = configuredSource(settings);
        return AUTO.equals(configured) ? detect(sample) : configured;
    }

    static boolean same(String source, String target) {
        return source != null && source.equals(target);
    }

    /**
     * Script-based detection. Latin text with Vietnamese diacritics is Vietnamese; Japanese kana
     * wins over Han; Han alone is Chinese; Hangul is Korean; plain Latin is English.
     */
    static String detect(String text) {
        if (text == null || text.isEmpty()) return EN;
        int kana = 0, han = 0, hangul = 0, vietnamese = 0, latin = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if ((cp >= 0x3040 && cp <= 0x30ff) || (cp >= 0x31f0 && cp <= 0x31ff)) kana++;
            else if (cp >= 0xac00 && cp <= 0xd7af) hangul++;
            else if (cp >= 0x4e00 && cp <= 0x9fff) han++;
            else if (cp < 0x80) {
                if (Character.isLetter(cp)) latin++;
            } else if (cp >= 0x00c0 && cp <= 0x1eff) {
                if (isVietnamese(cp)) vietnamese++;
                else if (Character.isLetter(cp)) latin++;
            }
        }
        if (kana > 0) return JA;
        if (hangul > 0) return KO;
        if (han > 0 && kana == 0) return ZH;
        if (vietnamese >= 2 || vietnamese * 20 > Math.max(1, latin)) return VI;
        return EN;
    }

    private static boolean isVietnamese(int cp) {
        if (cp == 0x0110 || cp == 0x0111 || cp == 0x01a0 || cp == 0x01a1
                || cp == 0x01af || cp == 0x01b0) return true;
        if (cp >= 0x1ea0 && cp <= 0x1ef9) return true;
        switch (cp) {
            case 0x00e0: case 0x00e1: case 0x00e2: case 0x00e3: case 0x00e7:
            case 0x00e8: case 0x00e9: case 0x00ea: case 0x00ec: case 0x00ed:
            case 0x00f2: case 0x00f3: case 0x00f4: case 0x00f5: case 0x00f9:
            case 0x00fa: case 0x00fd:
            case 0x0103: case 0x0129: case 0x0169: case 0x01a3: case 0x01a5:
            case 0x01b4: case 0x01b6: case 0x01ce: case 0x01d0: case 0x01d2:
            case 0x01d4: case 0x01d6: case 0x01d8: case 0x01da: case 0x01dc:
                return true;
            default:
                return false;
        }
    }

    /** Language used by narration for the current reading mode. */
    static String narration(String mode, JSONObject settings, String sample) {
        if (Reading.ORIGINAL.equals(mode)) return source(settings, sample);
        return target(settings);
    }

    /** Translation identity carries the target language without a schema change. */
    static String translationModel(String base, String target) {
        return VI.equals(target) ? base : base + "@" + target;
    }

    static String systemVoiceId(String code) {
        return "system:" + code;
    }

    static String systemModelId(String code) {
        return "android-tts:" + code;
    }

    static boolean systemModel(String modelId) {
        return modelId != null && modelId.startsWith("android-tts:");
    }

    static String targetName(JSONObject settings) {
        return label(target(settings));
    }

    static String sample(String code) {
        switch (code == null ? "" : code) {
            case JA: return "ユウキとリムルが街へ歩いた。";
            case ZH: return "尤奇和利姆鲁走进了城市。";
            case KO: return "유키와 리무루가 도시로 걸어갔다.";
            case EN: return "Yuuki and Rimuru walked into the city.";
            default: return "Yuuki và Rimuru bước vào thành phố.";
        }
    }
}
