package vn.readit;

import android.content.Context;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/** Vietnamese pronunciations from the SEA-G2P dictionary bundled with the app. */
public final class Phonemes {
    private static final Pattern TOKENS = Pattern.compile(
            "[0-9]+(?:[.,][0-9]+)*|[\\p{L}\\p{M}]+|[^\\s]");
    private static final String[] DIGITS = {
            "không", "một", "hai", "ba", "bốn", "năm", "sáu", "bảy", "tám", "chín"
    };
    private static final String[] SCALES = {"", "nghìn", "triệu", "tỷ"};
    private static volatile Map<String, String> dictionary;

    private Phonemes() {}

    /** Load once before conversion. The generated asset is independent of the model files. */
    public static synchronized void init(Context context) throws IOException {
        if (dictionary != null) return;
        load(context.getAssets().open("g2p.tsv.gz"));
    }

    /** Load the gzipped TSV dictionary from any stream (asset or desktop file). */
    public static synchronized void load(InputStream g2pGzip) throws IOException {
        Map<String, String> entries = new HashMap<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(g2pGzip), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab > 0) entries.put(line.substring(0, tab), line.substring(tab + 1));
            }
        }
        dictionary = entries;
    }

    public static String convert(String text) {
        return convert(text, java.util.Collections.emptyMap());
    }

    static String convert(String text, Map<String, String> foreignPhones) {
        Map<String, String> entries = dictionary;
        if (entries == null) throw new IllegalStateException("Call Phonemes.init(context) first");
        if (text == null || text.isEmpty()) return "";
        // Keep original case: it distinguishes initialisms (TTS) from names (Yuuki).
        String input = Normalizer.normalize(text, Normalizer.Form.NFC);
        Matcher matcher = TOKENS.matcher(input);
        StringBuilder output = new StringBuilder();
        while (matcher.find()) {
            String token = matcher.group();
            char first = token.charAt(0);
            if (first >= '0' && first <= '9') {
                appendWords(output, number(token), entries);
            } else if (Character.isLetter(first)) {
                String verified = foreignPhones.get(token);
                if (verified == null) appendWord(output, token, entries);
                else appendPhone(output, verified);
            } else if (first == '%' || first == '‰') {
                appendWords(output, first == '%' ? "phần trăm" : "phần nghìn", entries);
            } else {
                char punctuation = first == ':' || first == ';' ? ','
                        : first == '…' || first == '‥' || first == '․' ? '.' : first;
                if (punctuation == ',' || punctuation == '.' || punctuation == '!'
                        || punctuation == '?') {
                    while (output.length() > 0 && output.charAt(output.length() - 1) == ' ')
                        output.setLength(output.length() - 1);
                    if (output.length() == 0 || output.charAt(output.length() - 1) != punctuation
                            || punctuation != '.' && punctuation != ',') {
                        output.append(punctuation);
                    }
                }
            }
        }
        return output.toString();
    }

    private static void appendWords(StringBuilder output, String words, Map<String, String> entries) {
        for (String word : words.split(" ")) if (!word.isEmpty()) appendWord(output, word, entries);
    }

    private static void appendWord(StringBuilder output, String word, Map<String, String> entries) {
        String lower = word.toLowerCase(Locale.ROOT);
        // True initialisms keep their letter-name reading even if the concatenation
        // happens to be a Vietnamese word ("AI", "IT").
        if (NameSound.isInitialism(word)) {
            appendPhone(output, NameSound.spellLetters(lower, entries));
            return;
        }
        String phone = entries.get(lower);
        if (phone != null) {
            appendPhone(output, phone);
            return;
        }
        // Names and other unknown words: Japanese romaji, English G2P, or
        // Vietnamese syllables/letter names when the token carries diacritics.
        appendPhone(output, NameSound.pronounce(lower, entries));
    }

    private static void appendPhone(StringBuilder output, String phone) {
        if (phone.isEmpty()) return;
        if (output.length() > 0) output.append(' ');
        output.append(phone);
    }

    private static String number(String token) {
        // Repeated groups of three are thousands separators; otherwise the last
        // separator marks the fractional part (Vietnamese uses comma for decimals).
        String[] groups = token.split("[.,]", -1);
        boolean grouped = groups.length > 1 && groups[0].length() <= 3;
        for (int i = 1; i < groups.length; i++) grouped &= groups[i].length() == 3;
        String integer;
        String fraction = "";
        if (grouped) {
            integer = token.replace(".", "").replace(",", "");
        } else if (groups.length > 1) {
            int last = Math.max(token.lastIndexOf('.'), token.lastIndexOf(','));
            integer = token.substring(0, last).replace(".", "").replace(",", "");
            fraction = token.substring(last + 1);
        } else {
            integer = token;
        }
        StringBuilder result = new StringBuilder(integerWords(integer));
        if (!fraction.isEmpty()) {
            result.append(token.charAt(token.length() - fraction.length() - 1) == ',' ? " phẩy" : " chấm");
            for (int i = 0; i < fraction.length(); i++) result.append(' ').append(DIGITS[fraction.charAt(i) - '0']);
        }
        return result.toString();
    }

    private static String integerWords(String digits) {
        int first = 0;
        while (first + 1 < digits.length() && digits.charAt(first) == '0') first++;
        digits = digits.substring(first);
        if (digits.length() > 18) {
            StringBuilder spelled = new StringBuilder();
            for (int i = 0; i < digits.length(); i++) {
                if (i > 0) spelled.append(' ');
                spelled.append(DIGITS[digits.charAt(i) - '0']);
            }
            return spelled.toString();
        }
        StringBuilder result = new StringBuilder();
        int count = (digits.length() + 2) / 3;
        for (int group = count - 1; group >= 0; group--) {
            int end = digits.length() - group * 3;
            int start = Math.max(0, end - 3);
            int value = Integer.parseInt(digits.substring(start, end));
            if (value == 0) continue;
            if (result.length() > 0) result.append(' ');
            int hundreds = value / 100, tens = value / 10 % 10, units = value % 10;
            if (hundreds > 0 || result.length() > 0 && value < 100) {
                result.append(DIGITS[hundreds]).append(" trăm");
                if (tens == 0 && units != 0) result.append(" lẻ");
            }
            if (tens > 0) {
                if (result.length() > 0 && result.charAt(result.length() - 1) != ' ') result.append(' ');
                if (tens == 1) result.append("mười");
                else result.append(DIGITS[tens]).append(" mươi");
            }
            if (units > 0) {
                if (result.length() > 0 && result.charAt(result.length() - 1) != ' ') result.append(' ');
                result.append(units == 1 && tens > 1 ? "mốt" : units == 5 && tens > 0 ? "lăm" : DIGITS[units]);
            }
            int scale = group % 3;
            if (scale != 0) result.append(' ').append(SCALES[scale]);
            for (int i = 0; i < group / 3; i++) result.append(" tỷ");
        }
        return result.length() == 0 ? DIGITS[0] : result.toString();
    }
}
