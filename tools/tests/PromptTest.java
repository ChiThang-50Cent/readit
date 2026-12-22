package vn.readit;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Focused desktop tests for the translation prompt helpers. No Android runtime APIs, network or
 * Gemini calls are exercised. Assertions check payload preservation and isolation behavior rather
 * than prompt wording, so the instructions can be edited without churning these tests.
 */
public final class PromptTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static String repeat(char ch, int count) {
        char[] chars = new char[count];
        Arrays.fill(chars, ch);
        return new String(chars);
    }

    public static void main(String[] args) {
        check(Translator.PROMPT_VERSION == 1, "PROMPT_VERSION must stay compatible with the translation cache");

        // Actual sample payload (quotes, escaped newline, Unicode glossary/context, correction) survives verbatim.
        String sample = "[\"Mira set the kettle down harder than she meant to. \\\"You're pulling my leg,\\\" "
                + "she said.\\nHer grandmother did not look up.\",\"\\\"The ferry leaves at six,\\\" Mira said. "
                + "\\\"If we miss it, we'll have to wait till morning.\\\"\"]";
        String glossary = "Lighthouse => Hải đăng\nKestrel Row => phố Kestrel\n";
        String context = "Mira had lived with her grandmother.\nMira đã sống với bà.\n";
        String note = "Return exactly 2 strings.";
        String style = Translator.promptStyle("vi", "natural", "auto", "keep");
        String prompt = Translator.promptUserText(2, sample, "en", "vi", style, note, glossary, context);
        check(prompt.contains("<input>\n" + sample + "\n</input>"), "input JSON must be tagged verbatim");
        check(prompt.indexOf(sample) == prompt.lastIndexOf(sample), "input JSON must not be duplicated");
        check(prompt.contains(style), "style profile must be preserved");
        check(prompt.contains(glossary.trim()), "glossary payload must be preserved");
        check(prompt.contains(context.trim()), "context payload must be preserved");
        check(prompt.contains("<user_note>\n" + note + "\n</user_note>"), "user note must have its own part");
        String bare = Translator.promptUserText(1, "[\"Hello\"]", "en", "vi", "", "", "", "");
        check(bare.contains("<input>\n[\"Hello\"]\n</input>"), "bare prompt keeps input JSON");
        for (String tag : new String[]{"style", "user_note", "glossary", "context"})
            check(!bare.contains(tag), "empty part must be left out: " + tag);
        check(!bare.contains("Lighthouse") && !bare.contains("Kestrel Row")
                && !bare.contains("Return exactly 2 strings."), "empty optionals must not leak into prompt");

        // Language isolation: each target names its own language and does not pull in another target's guidance.
        for (String target : Language.TARGETS) {
            String localized = Translator.promptUserText(1, "[\"Hello.\"]", "auto", target, "", "", "", "");
            check(localized.contains(Language.label(target)), "prompt should name target " + target);
            for (String other : Language.TARGETS) {
                if (other.equals(target)) continue;
                check(!localized.contains(Language.label(other)),
                        "target " + target + " leaked guidance for " + other);
            }
        }

        // Settings isolation: supplied profile fields appear; other profiles do not inherit them.
        String baseStyle = Translator.promptStyle("vi", "natural", "auto", "keep");
        String customStyle = Translator.promptStyle("vi", "lyrical", "em for the heroine, anh for the hero",
                "localize");
        check(!baseStyle.equals(customStyle), "changing profile settings must change style prompt");
        check(customStyle.contains("em for the heroine, anh for the hero"), "custom pronouns preserved");
        check(!baseStyle.contains("em for the heroine"),
                "custom profile must not leak into another profile");
        check(!Translator.promptStyle("vi", "formal", "auto", "keep").equals(baseStyle),
                "register setting must change prompt");
        check(!Translator.promptStyle("vi", "natural", "auto", "localize").equals(baseStyle),
                "name setting must change prompt");
        String multiline = Translator.promptStyle("vi", "natural", "em for her\n  never 'cô'", "keep");
        check(multiline.contains("em for her never 'cô'"), "multiline pronouns collapsed to one line");
        String enStyle = Translator.promptStyle("en", "natural", "auto", "keep");
        check(!enStyle.contains(Language.label(Language.VI)), "Vietnamese style guidance must not leak into English");

        // Context: ordering, missing translation and truncation from the far end.
        check("".equals(Translator.promptContextText(null, null)), "null context");
        check("".equals(Translator.promptContextText(Collections.emptyList(), null)), "empty context");
        String pair = Translator.promptContextText(Arrays.asList("First source.", "Second source."),
                Arrays.asList("Nguồn thứ nhất.", null));
        check(pair.indexOf("First source.") < pair.indexOf("Second source."), "context must stay oldest-first");
        check(pair.contains("Nguồn thứ nhất."), "existing translation must be included");
        check(pair.indexOf("Second source.") == pair.lastIndexOf("Second source."),
                "missing translation must not duplicate its source");
        check(!pair.contains("null"), "missing translation must not render null text");

        String longSource = "OLDEST start. " + repeat('a', 1300) + ". The newest line.";
        String longTranslation = "CŨ NHẤT. " + repeat('b', 1300) + ". Câu mới nhất.";
        String near = Translator.promptContextText(Collections.singletonList(longSource),
                Collections.singletonList(longTranslation));
        check(near.contains("The newest line.") && near.contains("Câu mới nhất."),
                "the text right before the passage must survive truncation");
        check(!near.contains("OLDEST") && !near.contains("CŨ NHẤT"), "the far end is dropped");
        check(near.length() <= 2 * Translator.CONTEXT_CHARS + 80, "context stays bounded");
        String words = Translator.promptContextText(Collections.singletonList(
                "First sentence. " + "word ".repeat(100) + "end. " + "tail ".repeat(200)), null);
        check(words.startsWith("<source>\ntail"), "a cut context starts at a sentence: " + words.substring(0, 30));

        System.out.println("PromptTest: ALL PASS");
    }
}
