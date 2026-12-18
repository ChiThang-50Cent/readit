package vn.readit;

import java.io.FileInputStream;
import java.util.Map;

public final class PronunciationTest {
    private static void eq(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + " but was " + actual);
    }

    public static void main(String[] args) throws Exception {
        try (var in = new FileInputStream("app/src/main/assets/g2p.tsv.gz");
             var en = new FileInputStream("app/src/main/assets/g2p-en.bin.gz")) {
            Phonemes.load(in, en);
        }
        Pronunciation book = new Pronunciation(Map.of("Guy", "Gai", "Guy Crimson", "Gai Crim-sân",
                "Gai", "Không", "Yūki", "Yu-ki", "O’Neil", "Ô-nin", "Guyane", "Gia-an"));
        eq("Gai, a guy, Guyle, GUY, Gai’s, Gai's, Gaiʼs.",
                book.apply("Guy, a guy, Guyle, GUY, Guy’s, Guy's, Guyʼs."));
        eq("Gai Crim-sân tới Gai Crim-sân’s; Gai\nCrimson; Guy-Lin; O'Guy.",
                book.apply("Guy Crimson tới Guy\u00a0Crimson’s; Guy\nCrimson; Guy-Lin; O'Guy."));
        eq("Yu-ki Yu-ki yūki; Ô-nin Ô-nin; Gia-an; Gu\u200by; Guy\u200dane",
                book.apply("Yu\u0304ki Yūki yūki; O’Neil O'Neil; Guyane; Gu\u200by; Guy\u200dane"));
        eq("Gai", book.apply("Guy")); // no cascaded Gai -> Không
        eq("Không", book.apply("Gai")); // but a literal Gai occurrence still uses its own rule
        eq("Yūki", Pronunciation.canonicalSource(" Yu\u0304ki "));
        if (Pronunciation.canonicalSource("G\u202Euy") != null
                || Pronunciation.canonicalTarget("Ga\u0000i") != null
                || Pronunciation.canonicalTarget("     ") != null) throw new AssertionError("unsafe input accepted");
        eq(Phonemes.convert("Gai"), Phonemes.convert(book.apply("Guy")));
        eq(Phonemes.convert("a guy; Guyle; GUY"), Phonemes.convert(book.apply("a guy; Guyle; GUY")));
        eq(Phonemes.convert("Gai’s Ari"), Phonemes.convert(book.apply("Guy’s Ari")));
        eq(Phonemes.convert("Gai's Ari"), Phonemes.convert(book.apply("Guy's Ari")));
        eq(Phonemes.convert("Gai Crim-sân"), Phonemes.convert(book.apply("Guy Crimson")));
        eq(Phonemes.convert("Yu-ki; Mộc; Marseille"), Phonemes.convert(book.apply("Yūki; Mộc; Marseille")));
        for (String s : new String[]{"Guy", "a guy", "Guyle", "Guy’s", "Guy Crimson", "Yūki", "Marseille"})
            System.out.println(s + ": " + Phonemes.convert(s) + " -> " + Phonemes.convert(book.apply(s)));
    }
}
