package vn.readit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Deterministic source text model. Paragraphs are grouped into passages of at most
 * {@link #MAX_PASSAGE} characters without crossing a paragraph boundary, unless a single
 * paragraph is longer than that (then it is split at a word boundary).
 */
final class Passages {
    static final int MAX_PASSAGE = 650;

    static final class Sentence {
        final String text;
        final int paragraph;
        /** Offsets in the joined passage string (paragraphs separated by a blank line). */
        final int start, end;

        Sentence(String text, int paragraph, int start, int end) {
            this.text = text;
            this.paragraph = paragraph;
            this.start = start;
            this.end = end;
        }
    }

    private Passages() {}

    /** Normalizes line endings and whitespace, and separates paragraphs with a blank line. */
    static String normalize(String raw) {
        if (raw == null) return "";
        String value = raw.replace("\r\n", "\n").replace('\r', '\n').replace('\u00a0', ' ');
        StringBuilder out = new StringBuilder(value.length());
        for (String line : value.split("\n", -1)) {
            String trimmed = trimSpace(line);
            if (trimmed.isEmpty()) continue;
            if (out.length() > 0) out.append("\n\n");
            out.append(trimmed);
        }
        return out.toString();
    }

    private static String trimSpace(String line) {
        int start = 0, end = line.length();
        while (start < end && Character.isWhitespace(line.charAt(start))) start++;
        while (end > start && Character.isWhitespace(line.charAt(end - 1))) end--;
        return line.substring(start, end);
    }

    /** Paragraph units; a paragraph longer than MAX_PASSAGE is split into pieces. */
    static List<String> units(String text) {
        String normalized = normalize(text);
        List<String> units = new ArrayList<>();
        if (normalized.isEmpty()) return units;
        for (String paragraph : normalized.split("\n\n")) {
            if (paragraph.length() <= MAX_PASSAGE) {
                units.add(paragraph);
                continue;
            }
            int start = 0;
            while (start < paragraph.length()) {
                int end = Math.min(start + MAX_PASSAGE, paragraph.length());
                if (end < paragraph.length()) {
                    int split = paragraph.lastIndexOf(' ', end);
                    if (split > start) {
                        end = split;
                    } else if (Character.isHighSurrogate(paragraph.charAt(end - 1))
                            && Character.isLowSurrogate(paragraph.charAt(end))) {
                        end--;
                    }
                }
                String part = trimSpace(paragraph.substring(start, end));
                if (!part.isEmpty()) units.add(part);
                start = end;
                while (start < paragraph.length() && Character.isWhitespace(paragraph.charAt(start))) start++;
            }
        }
        return units;
    }

    /** Grouped passages in reading order. */
    static List<String> split(String text) {
        List<String> units = units(text);
        List<String> passages = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String unit : units) {
            if (current.length() == 0) {
                current.append(unit);
            } else if (current.length() + 2 + unit.length() <= MAX_PASSAGE) {
                current.append("\n\n").append(unit);
            } else {
                passages.add(current.toString());
                current.setLength(0);
                current.append(unit);
            }
        }
        if (current.length() > 0) passages.add(current.toString());
        return Collections.unmodifiableList(passages);
    }

    /** Paragraphs of one passage: what translation is aligned against. */
    static List<String> paragraphs(String passage) {
        List<String> result = new ArrayList<>();
        for (String paragraph : passage.split("\n\n")) {
            String trimmed = trimSpace(paragraph);
            if (!trimmed.isEmpty()) result.add(trimmed);
        }
        return result;
    }

    /**
     * Splits one translated paragraph into sentences. Each sentence remembers which source
     * paragraph it came from; no English-to-Vietnamese sentence mapping is invented.
     */
    static List<Sentence> sentences(List<String> translatedParagraphs) {
        List<Sentence> result = new ArrayList<>();
        int base = 0;
        for (int paragraph = 0; paragraph < translatedParagraphs.size(); paragraph++) {
            String value = translatedParagraphs.get(paragraph);
            if (value == null) { base += 2; continue; }
            int start = 0;
            for (int i = 0; i < value.length(); i++) {
                if (!isTerminator(value.charAt(i))) continue;
                // One boundary per run: "...", "?!", "!”" and "?\")" end a sentence only once.
                int end = i;
                boolean wide = false, dot = true;
                while (end < value.length() && (isTerminator(value.charAt(end)) || isClosing(value.charAt(end)))) {
                    char c = value.charAt(end);
                    wide |= c == '。' || c == '！' || c == '？' || c == '；';
                    if (isTerminator(c) && c != '.') dot = false;
                    end++;
                }
                i = end - 1;
                if (end < value.length() && !wide) {
                    // "3.5", "v.v.", "Hả...thật" and "?!" glued to text are not boundaries.
                    if (!Character.isWhitespace(value.charAt(end))) continue;
                    int next = end;
                    while (next < value.length() && Character.isWhitespace(value.charAt(next))) next++;
                    // "Anh ấy... đi rồi", "“Thật sao?” cô hỏi": a lowercase word continues the sentence.
                    if (next < value.length() && Character.isLowerCase(value.charAt(next))) continue;
                    if (dot && end - i == 1 && abbreviation(value, i)) continue;
                }
                String raw = value.substring(start, end);
                String sentence = trimSpace(raw);
                if (!sentence.isEmpty()) {
                    int leading = raw.indexOf(sentence);
                    result.add(new Sentence(sentence, paragraph, base + start + leading,
                            base + start + leading + sentence.length()));
                }
                start = end;
            }
            String tail = trimSpace(start < value.length() ? value.substring(start) : "");
            if (!tail.isEmpty()) {
                int leading = value.indexOf(tail, start);
                result.add(new Sentence(tail, paragraph, base + leading, base + leading + tail.length()));
            }
            base += value.length() + 2;
        }
        return result;
    }

    private static final java.util.Set<String> ABBREVIATIONS = java.util.Set.of(
            "Mr", "Mrs", "Ms", "Dr", "Prof", "Sr", "Jr", "St", "Mt", "Lt", "Capt", "Col", "Gen", "Sgt",
            "Rev", "vs", "TP", "Tp", "ThS", "TS", "PGS", "GS", "BS", "KS");

    private static boolean isTerminator(char c) {
        return c == '.' || c == '!' || c == '?' || c == '…' || c == '。' || c == '！' || c == '？' || c == '；';
    }

    private static boolean isClosing(char c) {
        return c == '"' || c == '\'' || c == '”' || c == '’' || c == ')' || c == ']'
                || c == '」' || c == '』' || c == '】' || c == '》';
    }

    /** True when the single '.' at {@code dot} ends a known title or place abbreviation ("Mr.", "TP."). */
    private static boolean abbreviation(String value, int dot) {
        int from = dot;
        while (from > 0 && Character.isLetter(value.charAt(from - 1))) from--;
        return from < dot && ABBREVIATIONS.contains(value.substring(from, dot));
    }

    static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) hex.append(String.format(Locale.ROOT, "%02x", b & 255));
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    /** Stable 63-bit revision derived from a canonical string. */
    static long revision(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            long result = 0;
            for (int i = 0; i < 8; i++) result = (result << 8) | (digest[i] & 255L);
            return result & 0x7fffffffffffffffL;
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }
}
