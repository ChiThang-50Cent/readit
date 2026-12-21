package vn.readit;

import java.util.List;

/** Desktop regression for Turbo's sentence splitter, chunk caps and UTF-16 surrogate safety. */
public final class TurboTextTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        List<Turbo.Chunk> chunks = Turbo.chunkText(
                "The first sentence is long. The second sentence is also long.", 40);
        check(chunks.size() == 2, "expected two sentence chunks, got " + chunks.size());
        check(chunks.get(0).text.endsWith(".") && chunks.get(0).text.startsWith("The first"),
                "first sentence chunk: " + chunks.get(0).text);
        check(chunks.get(1).text.startsWith("The second") && chunks.get(1).text.endsWith("long."),
                "second sentence chunk: " + chunks.get(1).text);
        check("sentence".equals(chunks.get(0).gap), "sentence gap: " + chunks.get(0).gap);
        check("".equals(chunks.get(1).gap), "last chunk has no trailing gap");

        List<Turbo.Chunk> paragraphs = Turbo.chunkText(
                "The first paragraph is comfortably long.\n\n"
                        + "The second paragraph is also comfortably long.");
        check(paragraphs.size() == 2 && "para".equals(paragraphs.get(0).gap),
                "paragraph gap preserved: " + paragraphs);

        check(Turbo.safeCut("a\uD83D\uDE00b", 2) == 1, "cut backs off before a surrogate pair");
        check(Turbo.safeCut("\uD83D\uDE00\uD83D\uDE00", 3) == 2, "cut lands after a surrogate pair");
        check(Turbo.safeCut("abcdef", 3) == 3, "ordinary cut unchanged");

        String emoji = "\uD83D\uDE00".repeat(180); // 360 chars, no spaces
        for (Turbo.Chunk chunk : Turbo.chunkText(emoji, 100)) {
            check(!hasUnpairedSurrogate(chunk.text), "chunk split a surrogate pair: " + chunk.text);
            check(!chunk.text.isEmpty(), "chunk must not be empty");
        }

        String paragraph = "\uD83D\uDE00".repeat(400); // 800 chars, above MAX_PASSAGE
        List<String> units = Passages.units(paragraph);
        check(units.size() == 2, "long paragraph split into two units, got " + units.size());
        for (String unit : units) {
            check(!hasUnpairedSurrogate(unit), "passage split a surrogate pair");
        }
        check(String.join("", units).equals(paragraph), "surrogate-safe split preserves every code point");

        System.out.println("TurboTextTest: ALL PASS");
    }

    private static boolean hasUnpairedSurrogate(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(i + 1))) return true;
                i++;
            } else if (Character.isLowSurrogate(c)) {
                return true;
            }
        }
        return false;
    }
}
