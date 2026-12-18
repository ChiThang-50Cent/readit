package vn.readit;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Opt-in pronunciation spelling, before the Vietnamese engine alone; never edits reader text. */
final class Pronunciation {
    private static final Pattern PARTS = Pattern.compile("[\\p{L}\\p{M}\\p{N}\\p{Pc}&&[^ʼ]]+|[\\p{Zs}\\t]+|(?s:.)");
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{M}\\p{N}\\p{Pc}]");
    private static final Pattern SPACES = Pattern.compile("[\\p{Zs}\\t]+");
    private static final int MAX_ENTRY = 256;
    private final Map<String, List<Rule>> first = new HashMap<>();

    private static final class Part {
        final int start, end;
        final String value;
        Part(Matcher m) {
            start = m.start();
            end = m.end();
            value = canonicalPart(m.group());
        }
    }

    private static final class Rule {
        final List<Part> parts;
        final String spoken;
        Rule(String source, String spoken) {
            parts = parts(source);
            this.spoken = spoken;
        }
    }

    Pronunciation(Map<String, String> merged) {
        for (Map.Entry<String, String> entry : merged.entrySet()) {
            String key = canonicalSource(entry.getKey());
            String value = canonicalTarget(entry.getValue());
            if (key == null || value == null) continue;
            Rule rule = new Rule(key, value);
            first.computeIfAbsent(rule.parts.get(0).value, ignored -> new ArrayList<>()).add(rule);
        }
        for (List<Rule> alternatives : first.values()) {
            alternatives.sort(Comparator.comparingInt((Rule r) -> r.parts.size()).reversed());
        }
    }

    private static boolean valid(String input) {
        return input != null && input.length() <= MAX_ENTRY && input.codePoints().noneMatch(c ->
                Character.isISOControl(c) || Character.getType(c) == Character.FORMAT
                || Character.getType(c) == Character.LINE_SEPARATOR
                || Character.getType(c) == Character.PARAGRAPH_SEPARATOR
                || Character.getType(c) == Character.SURROGATE);
    }

    static String canonicalSource(String raw) {
        if (!valid(raw)) return null;
        String key = SPACES.matcher(Normalizer.normalize(raw, Normalizer.Form.NFC)
                .replace('’', '\'').replace('ʼ', '\'')).replaceAll(" ").trim();
        return WORD.matcher(key).find() ? key : null;
    }

    static String canonicalTarget(String raw) {
        if (!valid(raw)) return null;
        String value = SPACES.matcher(Normalizer.normalize(raw, Normalizer.Form.NFC)).replaceAll(" ").trim();
        return WORD.matcher(value).find() ? value : null;
    }

    private static String canonicalPart(String raw) {
        if (SPACES.matcher(raw).matches()) return " ";
        return Normalizer.normalize(raw, Normalizer.Form.NFC).replace('’', '\'').replace('ʼ', '\'');
    }

    private static List<Part> parts(String text) {
        List<Part> result = new ArrayList<>();
        Matcher m = PARTS.matcher(text);
        while (m.find()) result.add(new Part(m));
        return result;
    }

    private static boolean word(int cp) {
        if (apostrophe(cp)) return false;
        int type = Character.getType(cp);
        return Character.isLetterOrDigit(cp) || type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK || type == Character.ENCLOSING_MARK
                || type == Character.CONNECTOR_PUNCTUATION || type == Character.LETTER_NUMBER
                || type == Character.OTHER_NUMBER;
    }

    private static boolean apostrophe(int cp) {
        return cp == '\'' || cp == '’' || cp == 'ʼ';
    }

    private static boolean joiner(int cp) {
        return apostrophe(cp) || cp == '-' || cp == '‐' || cp == '‑' || Character.getType(cp) == Character.FORMAT;
    }

    private static boolean leftBoundary(String text, int start) {
        if (start == 0) return true;
        int cp = text.codePointBefore(start);
        int before = start - Character.charCount(cp);
        return !word(cp) && (!joiner(cp) || before == 0 || !word(text.codePointBefore(before)));
    }

    private static boolean rightBoundary(String text, int end) {
        if (end == text.length()) return true;
        int c = text.codePointAt(end);
        if (word(c)) return false;
        int next = end + Character.charCount(c);
        if (!joiner(c) || next == text.length() || !word(text.codePointAt(next))) return true;
        // Leave the original suffix in the spoken string: Guy’s -> Gai’s, not Guyle.
        return apostrophe(c) && (text.charAt(next) == 's' || text.charAt(next) == 'S')
                && (next + 1 == text.length() || !word(text.codePointAt(next + 1)));
    }

    String apply(String text) {
        if (text == null || text.isEmpty() || first.isEmpty()) return text;
        List<Part> words = parts(text);
        StringBuilder out = null;
        int cursor = 0;
        for (int i = 0; i < words.size(); i++) {
            Part head = words.get(i);
            List<Rule> choices = first.get(head.value);
            if (choices == null || !leftBoundary(text, head.start)) continue;
            for (Rule r : choices) {
                int count = r.parts.size();
                if (i + count > words.size()) continue;
                int end = words.get(i + count - 1).end;
                if (!rightBoundary(text, end)) continue;
                boolean match = true;
                for (int j = 1; j < count; j++) {
                    if (!r.parts.get(j).value.equals(words.get(i + j).value)) {
                        match = false;
                        break;
                    }
                }
                if (!match) continue;
                if (out == null) out = new StringBuilder(text.length());
                out.append(text, cursor, head.start).append(r.spoken);
                cursor = end;
                i += count - 1;
                break;
            }
        }
        return out == null ? text : out.append(text, cursor, text.length()).toString();
    }
}
