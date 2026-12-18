import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;

import vn.readit.Phonemes;

/**
 * Desktop JVM test for the phoneme fallbacks. Run from the repository root:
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
 */
public final class PhonemeTest {
    private static final String DICTIONARY = "app/src/main/assets/g2p.tsv.gz";

    public static void main(String[] args) throws Exception {
        String path = args.length > 0 ? args[0] : DICTIONARY;
        File file = new File(path);
        check(file.isFile(), "dictionary not found: " + file.getAbsolutePath());
        try (InputStream in = new FileInputStream(file)) {
            Phonemes.load(in);
        }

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

        // Yuuki: romaji, not Y-U-U-K-I letter names.
        check(yuuki.contains("j"), "Yuuki should start with the /j/ phoneme: " + yuuki);
        check(yuuki.contains("uː") || yuuki.contains("u"), "Yuuki needs a /u/ sound: " + yuuki);
        check(!yuuki.contains("kˈaː"), "Yuuki must not use the letter-name /k/: " + yuuki);
        check(!yuuki.equals("ˈi ˈu ˈu kˈaː ˈi"), "Yuuki is still spelled letter by letter");
        check(yuuki.length() <= 8, "Yuuki should be compact phonemes, got: " + yuuki);

        // Rimuru / Shion: multi-syllable phonemic output, not letter names.
        check(vowelCount(rimuru) >= 2, "Rimuru should have multiple vowels: " + rimuru);
        check(rimuru.contains("m"), "Rimuru should contain /m/: " + rimuru);
        check(rimuru.contains("ɾ") || rimuru.contains("ɹ"), "Rimuru should contain r: " + rimuru);
        check(!rimuru.contains("ˈɛʐəː2"), "Rimuru must not use letter-name r: " + rimuru);
        check(vowelCount(shion) >= 2, "Shion should have multiple vowels: " + shion);
        check(shion.contains("ʃ"), "Shion should start with /ʃ/: " + shion);
        check(shion.contains("ɔ"), "Shion should contain /ɔ/: " + shion);
        check(!shion.contains("ˈɛɜs"), "Shion must not use letter-name s: " + shion);

        // True initialisms still spell their letters.
        check(tts.contains("tˈe"), "TTS should spell T: " + tts);
        check(tts.contains("ˈɛɜs"), "TTS should spell S: " + tts);
        check(ai.contains("ˈaː") && ai.contains("ˈi"), "AI should spell A and I: " + ai);
        check(!ai.contains("eɪ"), "AI must not be read as the English diphthong: " + ai);

        // Mixed sentence: Vietnamese dictionary word survives, names are pronounced.
        check(mixed.contains("vˌaː2"), "và must keep its dictionary phonemes: " + mixed);
        check(mixed.contains("jˈuːki"), "Yuuki should keep its name pronunciation: " + mixed);
        check(mixed.contains("f") && mixed.contains("ɛ"), "Feldway should be pronounced: " + mixed);
        check(!mixed.contains("ˈɛɜp"), "Feldway must not spell the letter F: " + mixed);

        // Punctuation and numbers must not regress.
        check(punctuation.endsWith("!"), "Trailing ! was lost: " + punctuation);
        check(punctuation.indexOf('!') == punctuation.length() - 1,
                "Punctuation must stay after the phonemes: " + punctuation);
        check(number.equals("hˈaːj mˈyəj"), "20 should read 'hai mươi': " + number);
        check(!number.matches(".*[0-9].*"), "Digits should be spoken, not kept: " + number);

        // Case must not change pronunciation (only initialism classification uses case).
        check(yuuki.equals(Phonemes.convert("yuuki")),
                "Yuuki/yuuki differ: " + yuuki + " vs " + Phonemes.convert("yuuki"));
        check(rimuru.equals(Phonemes.convert("rimuru")),
                "Rimuru/rimuru differ: " + rimuru + " vs " + Phonemes.convert("rimuru"));
        check(Phonemes.convert("Và").equals(Phonemes.convert("và")),
                "Dictionary lookup must be case-insensitive");

        // English rule keeps Veldora as v + ɛ + l + d + ɔː + ɹ + ə.
        check(veldora.startsWith("v"), "Veldora should start with /v/: " + veldora);
        check(veldora.contains("ɛ") && veldora.contains("l") && veldora.contains("d"),
                "Veldora should be phonemic: " + veldora);
        check(veldora.contains("ɔː") && veldora.contains("ɹ") && veldora.endsWith("ə"),
                "Veldora should follow the English rules: " + veldora);
        check(!veldora.contains("vˈe"), "Veldora must not spell letter names: " + veldora);

        System.out.println("All phoneme tests passed.");
    }

    private static int vowelCount(String phonemes) {
        int count = 0;
        for (int i = 0; i < phonemes.length(); i++) {
            switch (phonemes.charAt(i)) {
                case 'a': case 'e': case 'i': case 'o': case 'u':
                case 'æ': case 'ɑ': case 'ɔ': case 'ə': case 'ɛ': case 'ɜ':
                case 'ɪ': case 'ʊ': case 'ʌ': case 'ɚ':
                    count++;
                    break;
                default:
                    break;
            }
        }
        return count;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
