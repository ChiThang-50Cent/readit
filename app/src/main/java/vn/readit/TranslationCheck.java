package vn.readit;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Local checks on a well-formed Vietnamese reply whose text may still be damaged. Pure, no network. */
final class TranslationCheck {
    /** A lone odd word is usually a sound effect or a loan word, so a passage needs several to be rejected. */
    private static final int GARBLED_WORDS = 3;
    private static final Pattern WORD = Pattern.compile("\\p{L}+");
    private static final Pattern TONES = Pattern.compile("[\\u0300\\u0301\\u0303\\u0309\\u0323]");
    /** "Hừm", "Ừm" and stretched sounds such as "Áaaa". */
    private static final Pattern SOUND = Pattern.compile("[hmu]?[ưu]m+|.*(.)\\1\\1.*");
    /** Every Vietnamese syllable without its tone: optional onset, then a rime. */
    private static final Pattern SYLLABLE = Pattern.compile(
            "(?:ngh|ng|nh|gh|gi|kh|ph|th|tr|ch|qu|[bcdđghklmnprstvx])?(?:"
                    + "a|ac|ach|ai|am|an|ang|anh|ao|ap|at|au|ay|ăc|ăm|ăn|ăng|ăp|ăt|âc|âm|ân|âng|âp|ât|âu|ây"
                    + "|e|ec|em|en|eng|eo|ep|et|ê|êch|êm|ên|êng|ênh|êp|êt|êu"
                    + "|i|ia|ich|iêc|iêm|iên|iêng|iêp|iêt|iêu|im|in|inh|ip|it|iu"
                    + "|o|oa|oac|oach|oai|oam|oan|oang|oanh|oao|oap|oat|oay|oăc|oăm|oăn|oăng|oăp|oăt"
                    + "|oc|oe|oem|oen|oeo|oet|oi|om|on|ong|ooc|oong|op|ot|ô|ôc|ôi|ôm|ôn|ông|ôp|ôt"
                    + "|ơ|ơi|ơm|ơn|ơng|ơp|ơt|u|ua|uân|uâng|uât|uây|uc|uê|uêch|uênh|ui|um|un|ung"
                    + "|uôc|uôi|uôm|uôn|uông|uôt|uơ|up|ut|uy|uya|uych|uyên|uyêt|uyn|uynh|uyp|uyt|uyu"
                    + "|ư|ưa|ưc|ưi|ưng|ươc|ươi|ươm|ươn|ương|ươp|ươt|ươu|ưt|ưu"
                    + "|y|ych|yêm|yên|yêng|yêt|yêu|ynh|yt)");

    private TranslationCheck() {}

    /** True when several accented words of a translation cannot be Vietnamese ("mấy ngưối còn lại dỳ"). */
    static boolean garbled(String source, String translation) {
        String known = null;
        int bad = 0;
        Matcher words = WORD.matcher(Normalizer.normalize(translation, Normalizer.Form.NFC));
        while (words.find()) {
            String word = words.group().toLowerCase(Locale.ROOT);
            if (word.length() == 1 || ascii(word)) continue;
            String plain = Normalizer.normalize(TONES.matcher(
                    Normalizer.normalize(word, Normalizer.Form.NFD)).replaceAll(""), Normalizer.Form.NFC);
            if (SYLLABLE.matcher(plain).matches() || SOUND.matcher(plain).matches()) continue;
            // Names and foreign words copied from the source are not damage.
            if (known == null) known = Normalizer.normalize(source, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
            if (known.contains(word)) continue;
            if (++bad >= GARBLED_WORDS) return true;
        }
        return false;
    }

    /**
     * Puts back the quotation marks when a source paragraph is one whole spoken line and its
     * translation has none, or single ones. Mixed speech and narration is left alone: the boundary is unknown.
     */
    static String restoreQuotes(String source, String translation) {
        int last = source.length() - 1;
        if (last < 2) return translation;
        char open = source.charAt(0), close = source.charAt(last);
        if (!(open == '“' && close == '”') && !(open == '"' && close == '"')) return translation;
        for (int i = 1; i < last; i++) if (quote(source.charAt(i))) return translation;
        for (int i = 0; i < translation.length(); i++) if (quote(translation.charAt(i))) return translation;
        char first = translation.charAt(0);
        if (first == '-' || first == '–' || first == '—') return translation;
        int end = translation.length() - 1;
        if (end > 1 && single(first) && single(translation.charAt(end))) {
            boolean whole = true;
            for (int i = 1; i < end && whole; i++) whole = !single(translation.charAt(i));
            if (whole) return open + translation.substring(1, end) + close;
        }
        return open + translation + close;
    }

    private static boolean quote(char c) {
        return c == '"' || c == '“' || c == '”' || c == '„' || c == '«' || c == '»' || c == '「' || c == '」';
    }

    private static boolean single(char c) {
        return c == '\'' || c == '‘' || c == '’';
    }

    private static boolean ascii(String word) {
        for (int i = 0; i < word.length(); i++) if (word.charAt(i) > 127) return false;
        return true;
    }
}
