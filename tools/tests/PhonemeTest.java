import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import vn.readit.Phonemes;

/**
 * Desktop JVM test for sea-g2p-compatible phoneme fallbacks. Run from the repository root:
 *
 * <pre>
 * mkdir -p /tmp/readit-tests
 * javac -encoding UTF-8 -source 17 -target 17 -proc:none -d /tmp/readit-tests \
 *     -cp "$HOME/Android/Sdk/platforms/android-36/android.jar" \
 *     app/src/main/java/vn/readit/Phonemes.java \
 *     app/src/main/java/vn/readit/NameSound.java \
 *     tools/tests/PhonemeTest.java
 * java -cp "/tmp/readit-tests:$HOME/Android/Sdk/platforms/android-36/android.jar" PhonemeTest
 * </pre>
 *
 * Golden TSV files were generated with the pinned sea-g2p 0.11.0 Python reference:
 * <pre>
 * /tmp/sea011/bin/python - &lt;&lt;'PY'
 * from sea_g2p import SEAPipeline
 * p = SEAPipeline(lang="vi")
 * for word in open("/tmp/readit-names/names.txt").read().split():
 *     print(f"{word}\t{p.run(word)}")
 * PY
 * </pre>
 * The OOV TSV was generated the same way from its first column.
 */
public final class PhonemeTest {
    private static final String DICTIONARY = "app/src/main/assets/g2p.tsv.gz";
    private static final String ENGLISH = "app/src/main/assets/g2p-en.bin.gz";
    private static final String GOLDEN_NAMES = "tools/tests/data/sea-g2p-0.11.0-names.tsv";
    private static final String GOLDEN_OOV = "tools/tests/data/sea-g2p-0.11.0-oov.tsv";

    public static void main(String[] args) throws Exception {
        String path = args.length > 0 ? args[0] : DICTIONARY;
        String englishPath = args.length > 1 ? args[1] : ENGLISH;
        File file = new File(path);
        check(file.isFile(), "dictionary not found: " + file.getAbsolutePath());
        File english = new File(englishPath);
        check(english.isFile(), "English table not found: " + english.getAbsolutePath());
        try (InputStream in = new FileInputStream(file);
             InputStream en = new FileInputStream(english)) {
            Phonemes.load(in, en);
        }

        checkGolden(GOLDEN_NAMES, "names");
        checkGolden(GOLDEN_OOV, "OOV");

        String yuuki = Phonemes.convert("Yuuki");
        String rimuru = Phonemes.convert("Rimuru");
        String shion = Phonemes.convert("Shion");
        String veldora = Phonemes.convert("Veldora");
        String tts = Phonemes.convert("TTS");
        String ai = Phonemes.convert("AI");
        String mixed = Phonemes.convert("Feldway và Yuuki");
        String punctuation = Phonemes.convert("Yuuki!");
        String number = Phonemes.convert("20");

        System.out.println("Yuuki      = " + yuuki);
        System.out.println("Rimuru     = " + rimuru);
        System.out.println("Shion      = " + shion);
        System.out.println("Veldora    = " + veldora);
        System.out.println("TTS        = " + tts);
        System.out.println("AI         = " + ai);
        System.out.println("Mixed      = " + mixed);
        System.out.println("Punctuation= " + punctuation);
        System.out.println("20         = " + number);

        // SEA-G2P English readings for names (previously romaji / hand-written rules).
        check("juːˈuːki".equals(yuuki), "Yuuki should match sea-g2p: " + yuuki);
        check("ɹˈi mjˈʊɹɹuː".equals(rimuru), "Rimuru should match sea-g2p: " + rimuru);
        check("ʃən".equals(shion), "Shion should match sea-g2p: " + shion);
        check("vˈɛl dˈɔːɹə".equals(veldora), "Veldora should match sea-g2p: " + veldora);
        check(Phonemes.convert("Mjöllmile").equals("ˈɛm dʒˈɑːl mˈaɪl"),
                "Mjöllmile should fold foreign letters and match sea-g2p");
        check(Phonemes.convert("Mjöllmile").equals(Phonemes.convert("Mjollmile")),
                "Foreign-letter fold should match the ASCII spelling");

        // True initialisms still spell their letters.
        check(tts.contains("tˈe"), "TTS should spell T: " + tts);
        check(tts.contains("ˈɛɜs"), "TTS should spell S: " + tts);
        check(ai.contains("ˈaː") && ai.contains("ˈi"), "AI should spell A and I: " + ai);
        check(!ai.contains("eɪ"), "AI must not be read as the English diphthong: " + ai);

        // Mixed sentence: Vietnamese dictionary word survives, names use sea-g2p.
        check(mixed.contains("vˌaː2"), "và must keep its dictionary phonemes: " + mixed);
        check(mixed.contains("juːˈuːki"), "Yuuki should match sea-g2p in a sentence: " + mixed);
        check(mixed.contains("fˈɛld wˈeɪ"), "Feldway should match sea-g2p: " + mixed);

        // Punctuation and numbers must not regress.
        check(punctuation.equals(yuuki + "!"), "Trailing ! was lost or moved: " + punctuation);
        check(number.equals("hˈaːj mˈyəj"), "20 should read 'hai mươi': " + number);
        check(!number.matches(".*[0-9].*"), "Digits should be spoken, not kept: " + number);

        // Case must not change pronunciation (only initialism classification uses case).
        check(yuuki.equals(Phonemes.convert("yuuki")),
                "Yuuki/yuuki differ: " + yuuki + " vs " + Phonemes.convert("yuuki"));
        check(rimuru.equals(Phonemes.convert("rimuru")),
                "Rimuru/rimuru differ: " + rimuru + " vs " + Phonemes.convert("rimuru"));
        check(Phonemes.convert("Và").equals(Phonemes.convert("và")),
                "Dictionary lookup must be case-insensitive");

        System.out.println("All phoneme tests passed.");
    }

    private static void checkGolden(String path, String label) throws Exception {
        File file = new File(path);
        check(file.isFile(), label + " golden file not found: " + file.getAbsolutePath());
        int total = 0, matched = 0;
        StringBuilder failures = new StringBuilder();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            int lineNo = 0;
            while ((line = in.readLine()) != null) {
                lineNo++;
                if (line.isEmpty()) continue;
                int tab = line.indexOf('\t');
                check(tab > 0, label + " line " + lineNo + " is malformed");
                String word = line.substring(0, tab);
                String expected = line.substring(tab + 1);
                String actual = Phonemes.convert(word);
                total++;
                if (expected.equals(actual)) matched++;
                else if (failures.length() < 2000)
                    failures.append("\n  ").append(word).append(" expected [").append(expected)
                            .append("] got [").append(actual).append(']');
            }
        }
        System.out.println("Golden " + label + ": " + matched + "/" + total);
        check(total > 0, label + " golden file is empty");
        check(matched == total, label + " golden mismatches:" + failures);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
