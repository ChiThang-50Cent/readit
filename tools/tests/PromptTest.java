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
        String context = "SOURCE: Mira had lived with her grandmother.\nTRANSLATION: Mira đã sống với bà.\n";
        String correction = "Return exactly 2 strings.";
        String style = Translator.promptStyle("vi", "natural", "auto", "keep", "");
        String prompt = Translator.promptUserText(2, sample, "en", "vi", style, glossary, context, correction);
        check(prompt.endsWith(sample), "input JSON must be appended verbatim at the end");
        check(prompt.indexOf(sample) == prompt.lastIndexOf(sample), "input JSON must not be duplicated");
        check(prompt.contains(style), "style profile must be preserved");
        check(prompt.contains(glossary.trim()), "glossary payload must be preserved");
        check(prompt.contains(context.trim()), "context payload must be preserved");
        check(prompt.contains(correction), "correction payload must be preserved");
        String bare = Translator.promptUserText(1, "[\"Hello\"]", "en", "vi", "", "", "", "");
        check(bare.endsWith("[\"Hello\"]"), "bare prompt keeps input JSON");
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
        String baseStyle = Translator.promptStyle("vi", "natural", "auto", "keep", "");
        String customStyle = Translator.promptStyle("vi", "lyrical", "em for the heroine, anh for the hero",
                "localize", "Keep the narrator gentle.");
        check(!baseStyle.equals(customStyle), "changing profile settings must change style prompt");
        check(customStyle.contains("em for the heroine, anh for the hero"), "custom pronouns preserved");
        check(customStyle.contains("Keep the narrator gentle"), "style note preserved");
        check(!baseStyle.contains("em for the heroine") && !baseStyle.contains("Keep the narrator gentle"),
                "custom profile must not leak into another profile");
        check(!Translator.promptStyle("vi", "formal", "auto", "keep", "").equals(baseStyle),
                "register setting must change prompt");
        check(!Translator.promptStyle("vi", "natural", "auto", "localize", "").equals(baseStyle),
                "name setting must change prompt");
        String multiline = Translator.promptStyle("vi", "natural", "em for her\n  never 'cô'", "keep",
                "Keep it\n  gentle.\n");
        check(multiline.contains("em for her") && multiline.contains("never 'cô'")
                && multiline.contains("Keep it") && multiline.contains("gentle."),
                "multiline profile text preserved");
        check(multiline.indexOf('\n') < 0, "profile text collapsed to one line");
        String enStyle = Translator.promptStyle("en", "natural", "auto", "keep", "");
        check(!enStyle.contains(Language.label(Language.VI)), "Vietnamese style guidance must not leak into English");

        // Context: ordering, missing translation, truncation and nearest-first budget.
        check("".equals(Translator.promptContextText(null, null)), "null context");
        check("".equals(Translator.promptContextText(Collections.emptyList(), null)), "empty context");
        String pair = Translator.promptContextText(Arrays.asList("First source.", "Second source."),
                Arrays.asList("Nguồn thứ nhất.", null));
        check(pair.indexOf("First source.") < pair.indexOf("Second source."), "context must stay oldest-first");
        check(pair.contains("Nguồn thứ nhất."), "existing translation must be included");
        check(pair.indexOf("Second source.") == pair.lastIndexOf("Second source."),
                "missing translation must not duplicate its source");
        check(!pair.contains("null"), "missing translation must not render null text");

        String longSource = "  " + repeat('a', 600) + " \n ";
        String boundedSource = Translator.promptContextText(Collections.singletonList(longSource), null);
        check(boundedSource.contains(repeat('a', 500) + "…") && !boundedSource.contains(repeat('a', 501)),
                "long context source must truncate at 500 chars with ellipsis");
        String boundedTranslation = Translator.promptContextText(Collections.singletonList("Source."),
                Collections.singletonList(repeat('b', 600)));
        check(boundedTranslation.contains(repeat('b', 500) + "…")
                && !boundedTranslation.contains(repeat('b', 501)),
                "long context translation must truncate at 500 chars with ellipsis");

        List<String> sources = Arrays.asList(
                "OLDEST " + repeat('a', 480),
                "OLDER " + repeat('b', 480),
                "NEWER " + repeat('c', 480),
                "NEWEST " + repeat('d', 480));
        List<String> translations = Arrays.asList(
                repeat('w', 500), repeat('x', 500), repeat('y', 500), repeat('z', 500));
        String near = Translator.promptContextText(sources, translations);
        check(near.contains("NEWEST") && near.contains("NEWER")
                && !near.contains("OLDEST") && !near.contains("OLDER"),
                "nearest passages must win when the context budget is tight");
        check(near.indexOf("NEWER") < near.indexOf("NEWEST"), "kept context must stay oldest-first");
        check(near.length() <= 2400, "context budget must stay within 2400 chars");

        System.out.println("PromptTest: ALL PASS");
    }
}
