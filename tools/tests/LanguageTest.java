package vn.readit;

public final class LanguageTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        check(Language.EN.equals(Language.detect("The lantern flickered once, then steadied.")), "English");
        check(Language.VI.equals(Language.detect("Ngọn đèn khẽ chao, rồi lại yên.")), "Vietnamese");
        check(Language.JA.equals(Language.detect("ユウキとリムルが街へ歩いた。")), "Japanese");
        check(Language.ZH.equals(Language.detect("尤奇和利姆鲁走进了城市。")), "Chinese");
        check(Language.KO.equals(Language.detect("유키와 리무루가 도시로 걸어갔다.")), "Korean");
        check(Language.VI.equals(Language.detect("Trọng Hiếu và Hải Đăng")), "Vietnamese names");
        check(Language.VI.equals(Language.detect("Tiếng Việt có rất nhiều dấu thanh.")),
                "Vietnamese sentence");
        check(Language.EN.equals(Language.detect("café")), "cafe accent is not Vietnamese");
        check(Language.EN.equals(Language.detect("résumé")), "resume accents are not Vietnamese");
        check(Language.EN.equals(Language.detect("The café served a résumé.")),
                "English with French loanwords stays English");
        check(Language.JA.equals(Language.detect("Feldway は ユウキ と歩いた。")), "Japanese mixed");
        check("vi-VN".equals(Language.tag("vi")), "vi tag");
        check("en-US".equals(Language.tag("en")), "en tag");
        check("ja-JP".equals(Language.tag("ja")), "ja tag");
        check("zh-CN".equals(Language.tag("zh")), "zh tag");
        check("ko-KR".equals(Language.tag("ko")), "ko tag");
        check("gemini".equals(Language.translationModel("gemini", "vi")), "vi identity unchanged");
        check("gemini@ja".equals(Language.translationModel("gemini", "ja")), "ja identity isolated");
        check(Language.systemModel(Language.systemModelId("en")), "system model");
        check("system:ko".equals(Language.systemVoiceId("ko")), "system voice");
        check(Language.same("vi", "vi"), "same language");
        check(!Language.same("en", "vi"), "different language");
        System.out.println("All language tests passed.");
    }
}
