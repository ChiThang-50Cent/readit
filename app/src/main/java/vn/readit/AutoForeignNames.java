package vn.readit;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.HashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Conservative, opt-in experimental pronunciation for the actual Vietnamese passage being spoken. */
final class AutoForeignNames {
    static final String SETTING = "autoForeignNames";
    private static final String NAME = "[\\p{Lu}][\\p{L}\\p{M}]{2,23}";
    private static final String QUOTES_OPEN = "[“\"‘']?";
    private static final String QUOTES_CLOSE = "[”\"’']?";
    private static final Pattern CUE = Pattern.compile(
            "^(?:(?i:Tên)(?: nhân vật)?[\\s:]+)?" + QUOTES_OPEN + "(" + NAME + ")" + QUOTES_CLOSE
                    + "\\s+(?:(?:được\\s+)?đọc\\s+theo\\s+tiếng|là\\s+tên\\s+tiếng)\\s+(Anh|Pháp)\\s*[.!?]?$");
    private static final Pattern LETTERS = Pattern.compile("[\\p{L}\\p{M}]+");
    private static final Pattern LATIN_NAME = Pattern.compile("[A-ZÀ-ÖØ-Þ][A-Za-zÀ-ÖØ-öø-ÿ]{2,23}");
    private static final Set<String> FRENCH_NASALS = Set.of("an", "am", "en", "em", "in", "im", "on", "om",
            "un", "um");
    private static final Set<String> FRENCH_REJECT = Set.of("ill", "ch", "ph", "gn", "qu", "oi", "ou", "au",
            "eu", "ai", "ei", "ui", "oy", "ay", "ey");

    interface EnglishLookup { String phones(String name); }

    record Spoken(String text, Map<String, String> phones) {
        long key(String displayed) {
            if (phones.isEmpty()) return AudioStore.pronunciationKey(displayed, text);
            StringBuilder id = new StringBuilder("auto-foreign-names-v1:").append(text).append('\0');
            for (var item : new java.util.TreeMap<>(phones).entrySet())
                id.append(item.getKey()).append('=').append(item.getValue()).append('\0');
            return Passages.revision(id.toString());
        }
    }

    private AutoForeignNames() {}

    // Only the waveform/phoneme path proven on this engine pack is enabled.
    static boolean supported(String modelId) {
        return modelId != null && modelId.startsWith("vieneu-turbo-trong-hieu@");
    }

    static List<Spoken> prepare(Reading.View view, Pronunciation manual, boolean enabled,
                                EnglishLookup english) {
        List<Spoken> result = new ArrayList<>(view.sentences.size());
        Map<String, String> language = enabled ? new HashMap<>() : null;
        Map<String, String> resolved = enabled ? new HashMap<>() : null;
        for (Passages.Sentence sentence : view.sentences) {
            String text = sentence.text;
            String spoken = manual == null ? text : manual.apply(text);
            if (!enabled) {
                result.add(new Spoken(spoken, Map.of()));
                continue;
            }
            String nfc = Normalizer.normalize(text, Normalizer.Form.NFC);
            Matcher cue = CUE.matcher(nfc.trim());
            if (cue.matches() && name(cue.group(1))) {
                language.merge(cue.group(1), cue.group(2), (before, after) -> before.equals(after) ? before : "");
            }
            // apply() returns the original reference only if no manual rule matched.
            // In particular, an explicit spelling -> identical spelling still overrides auto.
            if (spoken != text || language.isEmpty()) {
                result.add(new Spoken(spoken, Map.of()));
                continue;
            }
            // Phonemes converts letter runs. If a name is repeated or part of a hyphenated or
            // apostrophe-joined word anywhere in this sentence, do not use a token-wide override.
            Map<String, Integer> occurrences = new HashMap<>();
            Set<String> unsafe = new HashSet<>();
            Matcher words = LETTERS.matcher(nfc);
            while (words.find()) {
                String token = words.group();
                if (!language.containsKey(token)) continue;
                occurrences.merge(token, 1, Integer::sum);
                if (invalidBoundary(nfc, words.start() - 1) || invalidBoundary(nfc, words.end()))
                    unsafe.add(token);
            }
            Map<String, String> additions = new LinkedHashMap<>();
            for (var occurrence : occurrences.entrySet()) {
                String token = occurrence.getKey();
                if (occurrence.getValue() != 1 || unsafe.contains(token)) continue;
                String lang = language.get(token);
                if (lang == null || lang.isEmpty()) continue;
                String phone = resolved.computeIfAbsent(lang + '\0' + token, unused -> {
                    String found = "Pháp".equals(lang) ? french(token) : english.phones(token);
                    return found == null ? "" : found;
                });
                if (!phone.isEmpty()) additions.put(token, phone);
            }
            result.add(new Spoken(spoken, Map.copyOf(additions)));
        }
        return result;
    }

    private static boolean invalidBoundary(String text, int index) {
        if (index < 0 || index >= text.length()) return false;
        char c = text.charAt(index);
        return c == '-' || c == '‐' || c == '‑' || c == '–' || c == '’' || c == 'ʼ'
                || c == '\'' || c == '_' || Character.isDigit(c) || Character.getType(c) == Character.FORMAT;
    }

    private static boolean name(String name) {
        return LATIN_NAME.matcher(name).matches() && !name.equals(name.toUpperCase(Locale.ROOT));
    }

    /** Very small original French rule set. Abstain outside predictable syllables and known phones. */
    static String french(String name) {
        if (!name(name)) return null;
        String lower = name.toLowerCase(Locale.ROOT);
        // Retain the existing reading for r, nasal vowels, ambiguous clusters, unfamiliar vowels,
        // and spellings with uncertain sounded final consonants. This is deliberately not French G2P in general.
        if (!(lower.endsWith("e") || lower.endsWith("a") || lower.endsWith("i")
                || lower.endsWith("é") || lower.endsWith("o"))) return null;
        for (String cluster : FRENCH_REJECT) if (lower.contains(cluster)) return null;
        String input = lower.endsWith("e") ? lower.substring(0, lower.length() - 1) : lower;
        if (input.isEmpty()) return null;
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            char next = i + 1 < input.length() ? input.charAt(i + 1) : 0;
            char previous = i == 0 ? 0 : input.charAt(i - 1);
            if (i > 0 && (c == 'm' || c == 'n')
                    && FRENCH_NASALS.contains("" + previous + c)
                    && (next == 0 && !lower.endsWith("e") || next != 0 && "aéièêo".indexOf(next) < 0))
                return null;
            if ("aéièêo".indexOf(c) >= 0 && next != 0 && "aéièêo".indexOf(next) >= 0) return null;
            if (c == next && "lmtpnfd".indexOf(c) >= 0) i++;
            switch (c) {
                case 'a': case 'i': case 'o': case 'b': case 'd': case 'f': case 'l':
                case 'm': case 'n': case 'p': case 't': case 'v': case 'z': out.append(c); break;
                case 'é': out.append('e'); break;
                case 'è': case 'ê': out.append('ɛ'); break;
                case 's':
                    out.append("aéièêo".indexOf(previous) >= 0 && "aéièêo".indexOf(next) >= 0 ? 'z' : 's');
                    break;
                default: return null;
            }
        }
        return out.toString();
    }
}
