package vn.readit;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.StandardOpenOption;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure-Java pronunciation fallbacks for words that are missing from the bundled
 * Vietnamese dictionary: SEA-G2P English G2P and Vietnamese words written with
 * diacritics.
 *
 * <p>This class deliberately has no Android dependency so it can be exercised by
 * a desktop JVM test. It never changes the displayed spelling: it only returns
 * the phoneme sequence that the TTS front-end should speak.</p>
 */
public final class NameSound {
    private static final String EN_MAGIC = "EG2P";
    private static final int EN_VERSION = 1;
    private static final int EN_HEADER_BYTES = 16;
    private static final int JUNK_COST = 4;
    private static final String VI_ACCENTS =
            "àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêếềểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđ";
    private static final String VOWELS =
            "aeiouyàáảãạăằắẳẵặâầấẩẫậèéẻẽẹêếềểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵ";
    private static final String VI_LETTERS =
            "àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêếềểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđ"
                    + "ÀÁẢÃẠĂẮẰẲẴẶÂẤẦẨẪẬÈÉẺẼẸÊẾỀỂỄỆÌÍỈĨỊÒÓỎÕỌÔỐỒỔỖỘƠỚỜỞỠỢÙÚỦŨỤƯỨỪỬỮỰỲÝỶỸỴĐ";
    private static final Map<Character, String> IRREDUCIBLE = Map.ofEntries(
            Map.entry('ß', "ss"), Map.entry('ẞ', "SS"),
            Map.entry('ø', "o"), Map.entry('Ø', "O"),
            Map.entry('ǿ', "o"), Map.entry('Ǿ', "O"),
            Map.entry('æ', "ae"), Map.entry('Æ', "AE"),
            Map.entry('œ', "oe"), Map.entry('Œ', "OE"),
            Map.entry('ł', "l"), Map.entry('Ł', "L"),
            Map.entry('þ', "th"), Map.entry('Þ', "TH"),
            Map.entry('ð', "d"), Map.entry('Ð', "D"),
            Map.entry('ħ', "h"), Map.entry('Ħ', "H"),
            Map.entry('ŧ', "t"), Map.entry('Ŧ', "T"),
            Map.entry('ı', "i"), Map.entry('ĸ', "k"),
            Map.entry('ŋ', "ng"), Map.entry('Ŋ', "NG"),
            Map.entry('ĳ', "ij"), Map.entry('Ĳ', "IJ"),
            Map.entry('ŀ', "l"), Map.entry('Ŀ', "L"),
            Map.entry('ŉ', "n"), Map.entry('ſ', "s"));
    private static volatile EnglishTable englishTable;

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

    static synchronized void loadEnglishFile(File file) throws IOException {
        englishTable = EnglishTable.open(file);
    }

    static boolean hasEnglishTable() {
        return englishTable != null;
    }

    /**
     * Pronounce a word that is absent from the Vietnamese dictionary.
     *
     * @param lower lowercased token (dictionary keys are lowercase)
     * @param entries dictionary used for Vietnamese syllables and letter names
     * @return a phoneme string, or "" when the token has no pronounceable content
     */
    public static String pronounce(String lower, Map<String, String> entries) {
        String word = foldForeignLetters(lower);
        if (isVietnamese(word)) return vietnamese(word, entries);
        EnglishTable table = englishTable;
        if (table == null) throw new IllegalStateException("English phoneme table is not loaded");
        String english = table.lookup(word);
        if (english != null) return english;
        String segmented = segmentOov(word, table);
        if (segmented != null) return segmented;
        return charFallback(word, table);
    }

    // ---------------------------------------------------------------- Vietnamese

    /** True when the word carries a Vietnamese diacritic or đ. */
    private static boolean isVietnamese(String word) {
        for (int i = 0; i < word.length(); ) {
            int cp = word.codePointAt(i);
            if (cp <= Character.MAX_VALUE && VI_ACCENTS.indexOf((char) cp) >= 0) return true;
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

    // ------------------------------------------------------------- foreign fold

    static String foldForeignLetters(String text) {
        if (isAscii(text)) return text;
        String composed = Normalizer.normalize(text, Normalizer.Form.NFC);
        StringBuilder out = new StringBuilder(composed.length());
        for (int i = 0; i < composed.length(); ) {
            int cp = composed.codePointAt(i);
            i += Character.charCount(cp);
            if (cp < 128) {
                out.appendCodePoint(cp);
                continue;
            }
            if (!Character.isAlphabetic(cp)
                    || (cp <= Character.MAX_VALUE && VI_LETTERS.indexOf((char) cp) >= 0)) {
                out.appendCodePoint(cp);
                continue;
            }
            String irreducible = cp <= Character.MAX_VALUE ? IRREDUCIBLE.get((char) cp) : null;
            if (irreducible != null) {
                out.append(irreducible);
                continue;
            }
            String decomposed = Normalizer.normalize(new String(Character.toChars(cp)),
                    Normalizer.Form.NFD);
            StringBuilder base = new StringBuilder();
            for (int j = 0; j < decomposed.length(); ) {
                int part = decomposed.codePointAt(j);
                j += Character.charCount(part);
                if (!isCombiningMark(part)) base.appendCodePoint(part);
            }
            boolean ascii = base.length() > 0;
            for (int j = 0; j < base.length(); j++) {
                char c = base.charAt(j);
                if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z')) {
                    ascii = false;
                    break;
                }
            }
            if (ascii) out.append(base);
            else out.appendCodePoint(cp);
        }
        return out.toString();
    }

    private static boolean isAscii(String text) {
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) >= 128) return false;
        return true;
    }

    private static boolean isCombiningMark(int cp) {
        return cp >= 0x0300 && cp <= 0x036F
                || cp >= 0x1AB0 && cp <= 0x1AFF
                || cp >= 0x1DC0 && cp <= 0x1DFF
                || cp >= 0x20D0 && cp <= 0x20FF
                || cp >= 0xFE20 && cp <= 0xFE2F;
    }

    // -------------------------------------------------------------- English G2P

    private static final class Path {
        final int cost;
        final int top;
        final List<Integer> lens = new ArrayList<>();
        final List<String> phones = new ArrayList<>();

        Path(int cost, int top) {
            this.cost = cost;
            this.top = top;
        }

        Path(Path base, int cost, int top) {
            this.cost = cost;
            this.top = top;
            lens.addAll(base.lens);
            phones.addAll(base.phones);
        }
    }

    private static boolean better(Path a, Path b) {
        if (a.cost != b.cost) return a.cost < b.cost;
        if (a.top != b.top) return a.top > b.top;
        int shared = Math.min(a.lens.size(), b.lens.size());
        for (int i = 1; i <= shared; i++) {
            int x = a.lens.get(a.lens.size() - i);
            int y = b.lens.get(b.lens.size() - i);
            if (x != y) return x > y;
        }
        return a.lens.size() < b.lens.size();
    }

    private static boolean hasVowelAndConsonant(String segment) {
        boolean vowel = false, consonant = false;
        for (int i = 0; i < segment.length(); ) {
            int cp = segment.codePointAt(i);
            i += Character.charCount(cp);
            int lower = Character.toLowerCase(cp);
            if (lower <= Character.MAX_VALUE && VOWELS.indexOf((char) lower) >= 0) vowel = true;
            else if (Character.isAlphabetic(cp)) consonant = true;
            if (vowel && consonant) return true;
        }
        return false;
    }

    private static String resolveEnglish(String segment, EnglishTable table) {
        return table.lookup(segment.toLowerCase(Locale.ROOT));
    }

    private static int count(String text, char needle) {
        int count = 0;
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) == needle) count++;
        return count;
    }

    private static String segmentOov(String word, EnglishTable table) {
        int[] chars = word.codePoints().toArray();
        int n = chars.length;
        Path[] dp = new Path[n + 1];
        dp[0] = new Path(0, 0);
        for (int i = 0; i < n; i++) {
            Path base = dp[i];
            if (base == null) continue;
            for (int j = i + 1; j <= n; j++) {
                String segment = new String(chars, i, j - i);
                int segLen = j - i;
                String phone = null;
                int cost = 1;
                if (hasVowelAndConsonant(segment)) {
                    String p = resolveEnglish(segment, table);
                    if (p != null) {
                        int primary = count(p, 'ˈ');
                        int total = primary + count(p, 'ˌ');
                        if (segLen <= 4 && total >= 2 || primary >= 2) cost = JUNK_COST + segLen;
                        phone = p;
                    }
                }
                if (phone == null && segLen <= 3) {
                    String spelled = charFallback(segment, table);
                    if (!spelled.trim().isEmpty()) {
                        phone = spelled;
                        cost = JUNK_COST + segLen;
                    }
                }
                if (phone == null) continue;
                Path candidate = new Path(base, base.cost + cost,
                        base.top + (table.isTopWord(segment) ? 1 : 0));
                candidate.lens.add(segLen);
                candidate.phones.add(phone);
                if (dp[j] == null || better(candidate, dp[j])) dp[j] = candidate;
            }
        }
        Path result = dp[n];
        if (result == null) return null;
        return String.join(" ", result.phones);
    }

    private static String charFallback(String content, EnglishTable table) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < content.length(); ) {
            int cp = content.codePointAt(i);
            i += Character.charCount(cp);
            String cl = new String(Character.toChars(cp)).toLowerCase(Locale.ROOT);
            String phone = table.lookup(cl);
            out.append(phone != null ? phone : cl);
        }
        return out.toString();
    }

    private static final class EnglishTable {
        final MappedByteBuffer map;
        final int entryCount;
        final int topCount;
        final int entryRecordsStart;
        final int topOffsetsStart;
        final int topRecordsStart;

        private EnglishTable(MappedByteBuffer map, int entryCount, int topCount,
                             int entryRecordsStart, int topOffsetsStart, int topRecordsStart) {
            this.map = map;
            this.entryCount = entryCount;
            this.topCount = topCount;
            this.entryRecordsStart = entryRecordsStart;
            this.topOffsetsStart = topOffsetsStart;
            this.topRecordsStart = topRecordsStart;
        }

        static EnglishTable open(File file) throws IOException {
            long fileSize = file.length();
            if (fileSize < EN_HEADER_BYTES || fileSize > Integer.MAX_VALUE)
                throw new IOException("Invalid English phoneme table.");
            MappedByteBuffer map;
            try (FileChannel channel = FileChannel.open(file.toPath(), StandardOpenOption.READ)) {
                map = channel.map(FileChannel.MapMode.READ_ONLY, 0, fileSize);
            }
            map.order(ByteOrder.LITTLE_ENDIAN);
            int size = (int) fileSize;
            byte[] magic = new byte[4];
            for (int i = 0; i < 4; i++) magic[i] = map.get(i);
            if (!EN_MAGIC.equals(new String(magic, StandardCharsets.US_ASCII)))
                throw new IOException("Invalid English phoneme table magic.");
            int version = map.getInt(4);
            if (version != EN_VERSION) throw new IOException("Unsupported English phoneme table version.");
            int entries = map.getInt(8);
            int tops = map.getInt(12);
            if (entries < 0 || tops < 0) throw new IOException("Invalid English phoneme table header.");
            long entryOffsetsEnd = EN_HEADER_BYTES + (long) (entries + 1) * 4;
            if (entryOffsetsEnd > size) throw new IOException("Truncated English phoneme table.");
            int lastEntry = map.getInt(EN_HEADER_BYTES + entries * 4);
            long topOffsets = entryOffsetsEnd + lastEntry;
            if (lastEntry < 0 || topOffsets + (long) (tops + 1) * 4 > size)
                throw new IOException("Truncated English phoneme table records.");
            long topRecords = topOffsets + (long) (tops + 1) * 4;
            int lastTop = map.getInt((int) (topOffsets + (long) tops * 4));
            if (lastTop < 0 || topRecords + lastTop > size)
                throw new IOException("Truncated English top words.");
            return new EnglishTable(map, entries, tops, (int) entryOffsetsEnd,
                    (int) topOffsets, (int) topRecords);
        }

        private int entryOffset(int index) {
            return map.getInt(EN_HEADER_BYTES + index * 4);
        }

        private int compareWord(int position, byte[] key) {
            int p = position;
            int i = 0;
            while (true) {
                int current = map.get(p) & 0xFF;
                if (current == 0) return i == key.length ? 0 : -1;
                if (i >= key.length) return 1;
                int expected = key[i] & 0xFF;
                if (current != expected) return current < expected ? -1 : 1;
                p++;
                i++;
            }
        }

        private String readPhone(int position) {
            int p = position;
            while (map.get(p) != 0) p++;
            p++;
            int start = p;
            while (map.get(p) != 0) p++;
            byte[] bytes = new byte[p - start];
            for (int i = 0; i < bytes.length; i++) bytes[i] = map.get(start + i);
            return new String(bytes, StandardCharsets.UTF_8);
        }

        String lookup(String word) {
            byte[] key = word.getBytes(StandardCharsets.UTF_8);
            int low = 0, high = entryCount - 1;
            while (low <= high) {
                int mid = (low + high) >>> 1;
                int position = entryRecordsStart + entryOffset(mid);
                int compared = compareWord(position, key);
                if (compared == 0) return readPhone(position);
                if (compared < 0) low = mid + 1;
                else high = mid - 1;
            }
            return null;
        }

        boolean isTopWord(String word) {
            if (topCount <= 0) return false;
            byte[] key = word.getBytes(StandardCharsets.UTF_8);
            int low = 0, high = topCount - 1;
            while (low <= high) {
                int mid = (low + high) >>> 1;
                int position = topRecordsStart + map.getInt(topOffsetsStart + mid * 4);
                int compared = compareWord(position, key);
                if (compared == 0) return true;
                if (compared < 0) low = mid + 1;
                else high = mid - 1;
            }
            return false;
        }
    }
}
