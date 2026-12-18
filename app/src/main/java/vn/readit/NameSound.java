package vn.readit;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure-Java pronunciation fallbacks for words that are missing from the bundled
 * Vietnamese dictionary: Japanese romaji, English-like names and Vietnamese
 * words written with diacritics.
 *
 * <p>This class deliberately has no Android dependency so it can be exercised by
 * a desktop JVM test. It never changes the displayed spelling: it only returns
 * the phoneme sequence that the TTS front-end should speak.</p>
 */
public final class NameSound {
    private NameSound() {}

    /** A true initialism such as TTS, AI or DNA: 2..6 ASCII uppercase letters only. */
    public static boolean isInitialism(String token) {
        int length = token.length();
        if (length < 2 || length > 6) return false;
        for (int i = 0; i < length; i++) {
            char c = token.charAt(i);
            if (c < 'A' || c > 'Z') return false;
        }
        return true;
    }

    /** Spell a token with the dictionary's letter-name phonemes. */
    public static String spellLetters(String lower, Map<String, String> entries) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lower.length(); ) {
            int cp = lower.codePointAt(i);
            String letter = new String(Character.toChars(cp));
            String phone = letterPhone(letter, entries);
            if (phone != null) {
                if (out.length() > 0) out.append(' ');
                out.append(phone);
            }
            i += Character.charCount(cp);
        }
        return out.toString();
    }

    /**
     * Pronounce a word that is absent from the dictionary.
     *
     * @param lower lowercased token (dictionary keys are lowercase)
     * @param entries dictionary used for Vietnamese syllables and letter names
     * @return a phoneme string, or "" when the token has no pronounceable content
     */
    public static String pronounce(String lower, Map<String, String> entries) {
        if (isVietnamese(lower)) return vietnamese(lower, entries);
        String japanese = japanese(lower);
        if (japanese != null) return japanese;
        String english = english(lower);
        if (english != null && !english.isEmpty()) return english;
        return spellLetters(lower, entries);
    }

    // ---------------------------------------------------------------- Vietnamese

    /** Any non-ASCII Latin letter (Vietnamese diacritics included) is treated as Vietnamese. */
    private static boolean isVietnamese(String word) {
        for (int i = 0; i < word.length(); ) {
            int cp = word.codePointAt(i);
            if ((cp >= 0x00C0 && cp <= 0x024F) || (cp >= 0x1E00 && cp <= 0x1EFF)) return true;
            i += Character.charCount(cp);
        }
        return false;
    }

    /**
     * Split into known dictionary syllables (longest prefix first). When no full
     * split exists, fall back to conservative Vietnamese letter names instead of
     * English G2P so diacritics never produce English sounds.
     */
    private static String vietnamese(String lower, Map<String, String> entries) {
        int length = lower.length();
        String[] best = new String[length + 1];
        best[0] = "";
        for (int start = 0; start < length; start++) {
            if (best[start] == null) continue;
            for (int end = length; end > start; end--) {
                String phone = entries.get(lower.substring(start, end));
                if (phone != null && !phone.isEmpty()) {
                    best[end] = best[start].isEmpty() ? phone : best[start] + ' ' + phone;
                    break;
                }
            }
        }
        if (best[length] != null && !best[length].isEmpty()) return best[length];
        return spellLetters(lower, entries);
    }

    private static String letterPhone(String letter, Map<String, String> entries) {
        String phone = entries.get(letter);
        if (phone != null) return phone;
        // Tone-marked letters that are not dictionary keys: use the base letter name.
        String base = Normalizer.normalize(letter, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
        phone = entries.get(base);
        if (phone != null) return phone;
        if (letter.equals("đ")) return "ɗ";
        return null;
    }

    // ------------------------------------------------------------------ Japanese

    /** Japanese onsets, longest first so sh/ch/ts/ky/... win over single letters. */
    private static final String[][] JP_ONSETS = {
            {"sh", "ʃ"}, {"ch", "tʃ"}, {"ts", "ts"}, {"ky", "kj"}, {"gy", "ɡj"},
            {"ny", "nj"}, {"hy", "hj"}, {"by", "bj"}, {"py", "pj"}, {"my", "mj"},
            {"ry", "ɾj"},
            {"k", "k"}, {"s", "s"}, {"t", "t"}, {"n", "n"}, {"h", "h"}, {"m", "m"},
            {"y", "j"}, {"r", "ɾ"}, {"w", "w"}, {"g", "ɡ"}, {"z", "z"}, {"d", "d"},
            {"b", "b"}, {"p", "p"}, {"j", "dʒ"}, {"f", "f"}
    };

    private static boolean isJpVowel(char c) {
        return c == 'a' || c == 'i' || c == 'u' || c == 'e' || c == 'o';
    }

    /** ou/oo/uu/aa/ii/ei and repeated vowels are long vowels, not a new mora. */
    private static boolean isJpLong(char previous, char current) {
        return current == previous
                || previous == 'o' && current == 'u'
                || previous == 'e' && current == 'i';
    }

    private static void emitJpVowel(StringBuilder out, char vowel, boolean stress) {
        if (stress) out.append('ˈ');
        switch (vowel) {
            case 'a': out.append('a'); break;
            case 'i': out.append('i'); break;
            case 'u': out.append('u'); break;
            case 'e': out.append('e'); break;
            default: out.append('ɔ'); break;
        }
    }

    /**
     * Parse the whole token as Japanese romaji. Returns null when any character
     * cannot be consumed, which keeps ordinary English/Vietnamese words out.
     */
    private static String japanese(String word) {
        int length = word.length();
        if (length == 0) return null;
        StringBuilder out = new StringBuilder();
        int position = 0;
        int morae = 0;
        boolean hasVowel = false;
        char previousVowel = 0;
        while (position < length) {
            char c = word.charAt(position);
            if (isJpVowel(c)) {
                if (previousVowel != 0 && isJpLong(previousVowel, c)) {
                    out.append('ː');
                    previousVowel = c;
                    position++;
                    continue;
                }
                emitJpVowel(out, c, !hasVowel);
                hasVowel = true;
                morae++;
                previousVowel = c;
                position++;
                continue;
            }
            String phone = null;
            int onsetLength = 0;
            for (String[] onset : JP_ONSETS) {
                if (word.startsWith(onset[0], position)) {
                    phone = onset[1];
                    onsetLength = onset[0].length();
                    break;
                }
            }
            if (phone == null) return null;
            int next = position + onsetLength;
            // Moraic n: a lone n before a consonant or at the end of the token.
            if (onsetLength == 1 && phone.equals("n")
                    && (next >= length || !isJpVowel(word.charAt(next)))) {
                out.append('n');
                morae++;
                previousVowel = 0;
                position = next;
                continue;
            }
            boolean geminate = false;
            if (onsetLength == 1 && next < length && word.charAt(next) == c) {
                geminate = true;
                next++;
            }
            if (next >= length || !isJpVowel(word.charAt(next))) return null;
            out.append(phone);
            if (geminate) out.append('ː');
            char vowel = word.charAt(next);
            emitJpVowel(out, vowel, !hasVowel);
            hasVowel = true;
            morae++;
            previousVowel = vowel;
            position = next + 1;
        }
        if (!hasVowel || morae == 0) return null;
        return out.toString();
    }

    // ------------------------------------------------------------------- English

    /** Common English graphemes, longest first (tion before th, ck before c...). */
    private static final String[][] EN_DIGRAPHS = {
            {"tion", "ʃən"},
            {"ck", "k"}, {"sh", "ʃ"}, {"ch", "tʃ"}, {"th", "θ"}, {"ph", "f"},
            {"wh", "w"}, {"qu", "kw"}, {"ng", "ŋ"},
            {"ee", "iː"}, {"ea", "iː"}, {"oo", "uː"}, {"ou", "aʊ"}, {"ow", "aʊ"},
            {"ai", "eɪ"}, {"ay", "eɪ"}, {"oa", "oʊ"}, {"oi", "ɔɪ"}, {"oy", "ɔɪ"},
            {"au", "ɔː"}, {"aw", "ɔː"}, {"ie", "iː"}, {"ei", "eɪ"}, {"ue", "uː"},
            {"ew", "uː"},
            {"ar", "ɑːɹ"}, {"er", "ɚ"}, {"ir", "ɜːɹ"}, {"or", "ɔːɹ"}, {"ur", "ɜːɹ"}
    };

    private static boolean isEnVowel(char c) {
        return c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u';
    }

    private static boolean isVowelPhone(String phone) {
        if (phone.isEmpty()) return false;
        switch (phone.charAt(0)) {
            case 'a': case 'e': case 'i': case 'o': case 'u':
            case 'æ': case 'ɑ': case 'ɔ': case 'ə': case 'ɛ': case 'ɜ':
            case 'ɪ': case 'ʊ': case 'ʌ': case 'ɚ':
                return true;
            default:
                return false;
        }
    }

    private static String shortVowel(char c) {
        switch (c) {
            case 'a': return "æ";
            case 'e': return "ɛ";
            case 'i': return "ɪ";
            case 'o': return "ɔ";
            case 'u': return "ʌ";
            default: return "ɪ";
        }
    }

    private static String longVowel(char c) {
        switch (c) {
            case 'a': return "eɪ";
            case 'e': return "iː";
            case 'i': return "aɪ";
            case 'o': return "oʊ";
            case 'u': return "uː";
            default: return "aɪ";
        }
    }

    private static String finalVowel(char c) {
        switch (c) {
            case 'a': return "ə";
            case 'e': return "iː";
            case 'i': return "i";
            case 'o': return "oʊ";
            case 'u': return "uː";
            default: return "i";
        }
    }

    private static String consonant(char c) {
        switch (c) {
            case 'b': return "b";
            case 'c': return "k";
            case 'd': return "d";
            case 'f': return "f";
            case 'g': return "ɡ";
            case 'h': return "h";
            case 'j': return "dʒ";
            case 'k': return "k";
            case 'l': return "l";
            case 'm': return "m";
            case 'n': return "n";
            case 'p': return "p";
            case 'q': return "k";
            case 'r': return "ɹ";
            case 's': return "s";
            case 't': return "t";
            case 'v': return "v";
            case 'w': return "w";
            case 'x': return "ks";
            case 'z': return "z";
            default: return "";
        }
    }

    /**
     * Rule-based English grapheme-to-phoneme. Enough for names such as Veldora
     * (vɛldɔːɹə) without pretending to be a full English lexicon.
     */
    private static String english(String word) {
        int length = word.length();
        if (length == 0) return null;
        for (int i = 0; i < length; i++) {
            char c = word.charAt(i);
            if (c < 'a' || c > 'z') return null;
        }
        boolean finalE = length >= 4 && word.charAt(length - 1) == 'e'
                && isEnVowel(word.charAt(length - 3))
                && !isEnVowel(word.charAt(length - 2));
        int end = finalE ? length - 1 : length;
        List<String> phones = new ArrayList<>();
        int position = 0;
        while (position < end) {
            String digraph = null;
            int digraphLength = 0;
            for (String[] entry : EN_DIGRAPHS) {
                if (position + entry[0].length() <= end && word.startsWith(entry[0], position)) {
                    digraph = entry[1];
                    digraphLength = entry[0].length();
                    break;
                }
            }
            if (digraph != null) {
                phones.add(digraph);
                position += digraphLength;
                continue;
            }
            char c = word.charAt(position);
            char next = position + 1 < end ? word.charAt(position + 1) : 0;
            if (c == 'y') {
                if (position == 0) phones.add("j");
                else if (position == end - 1) phones.add("i");
                else phones.add("ɪ");
                position++;
                continue;
            }
            if (isEnVowel(c)) {
                if (finalE && position == end - 2) phones.add(longVowel(c));
                else if (position == end - 1) phones.add(finalVowel(c));
                else phones.add(shortVowel(c));
                position++;
                continue;
            }
            if (c == 'k' && position == 0 && next == 'n') {
                position++;
                continue;
            }
            if (c == 'b' && position == end - 1 && position > 0 && word.charAt(position - 1) == 'm') {
                position++;
                continue;
            }
            if (c == 'c' || c == 'g') {
                boolean soft = next == 'e' || next == 'i' || next == 'y';
                if (c == 'c') phones.add(soft ? "s" : "k");
                else phones.add(soft ? "dʒ" : "ɡ");
                position++;
                continue;
            }
            String phone = consonant(c);
            if (!phone.isEmpty()) phones.add(phone);
            // Collapse doubled consonants (ll, ss, tt...): speak them once.
            if (next == c) position += 2;
            else position++;
        }
        StringBuilder out = new StringBuilder();
        boolean stressed = false;
        for (String phone : phones) {
            if (!stressed && isVowelPhone(phone)) {
                out.append('ˈ');
                stressed = true;
            }
            out.append(phone);
        }
        return out.toString();
    }
}
