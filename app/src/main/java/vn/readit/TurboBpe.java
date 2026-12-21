package vn.readit;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * GPT-2 byte-level BPE tokenizer for the VieNeu v3 Turbo text vocabulary
 * ({@code tokenizer.json}: 44 specials + 375 byte-level symbols, 119 merges).
 *
 * <p>Pipeline: NFC normalize → extract added (special) tokens literally, longest match first →
 * pre-tokenize with the GPT-2 split regex (Split/Isolated: both matched and unmatched runs are
 * separate BPE words) → map UTF-8 bytes through the GPT-2 byte→unicode table → merge by rank →
 * look the symbols up in the vocabulary. A per-code-point table is NOT correct: the vocabulary
 * contains merged space+letter tokens such as {@code "Ġc"}, so merges must run.
 *
 * <p>Not thread-safe by itself; {@link Turbo#speak} serializes calls.
 */
final class TurboBpe {
    /** The pre-tokenizer regex from tokenizer.json (Rust regex semantics). */
    private static final Pattern SPLIT = Pattern.compile(
            "(?iu:'s|'t|'re|'ve|'m|'ll|'d)|[^\\r\\n\\p{L}\\p{N}]?\\p{L}+|\\p{N}"
                    + "| ?[^\\s\\p{L}\\p{N}]+[\\r\\n]*|\\s*[\\r\\n]+|\\s+(?!\\S)|\\s+",
            Pattern.UNICODE_CASE);

    private static final int SYMBOLS = 256 + 119;

    private final Map<String, Integer> vocab = new HashMap<>();
    private final String[] specialText;
    private final int[] specialId;

    /** symbol id -> vocabulary id; ids 0..255 are raw bytes, 256+ are merge products. */
    private final int[] symbolVocab = new int[SYMBOLS];
    private final int[] mergeProduct = new int[119];
    private final int[] mergeRank = new int[SYMBOLS * SYMBOLS];
    private final int[] codeUnits = new int[4096];

    private TurboBpe(JSONObject root, int vocabSize) throws JSONException, IOException {
        JSONObject model = root.getJSONObject("model");
        JSONObject vocabJson = model.getJSONObject("vocab");
        for (java.util.Iterator<String> it = vocabJson.keys(); it.hasNext(); ) {
            String token = it.next();
            int id = vocabJson.getInt(token);
            if (id < 0 || (vocabSize > 0 && id >= vocabSize)) {
                throw new IOException("Tokenizer token \"" + token + "\" has id " + id
                        + " outside vocabulary " + vocabSize);
            }
            vocab.put(token, id);
        }

        // Byte-level alphabet: every distinct byte becomes one symbol/character.
        Map<String, Integer> symbolIds = new HashMap<>();
        boolean[] direct = new boolean[256];
        for (int b = 33; b <= 126; b++) direct[b] = true;
        for (int b = 161; b <= 172; b++) direct[b] = true;
        for (int b = 174; b <= 255; b++) direct[b] = true;
        int extra = 0;
        for (int b = 0; b < 256; b++) {
            char c = direct[b] ? (char) b : (char) (256 + extra++);
            symbolIds.put(String.valueOf(c), b);
        }

        JSONArray merges = model.getJSONArray("merges");
        if (merges.length() != 119) {
            throw new IOException("Unsupported tokenizer: expected 119 merges, found " + merges.length());
        }
        Arrays.fill(mergeRank, -1);
        for (int rank = 0; rank < merges.length(); rank++) {
            JSONArray pair = merges.getJSONArray(rank);
            String a = pair.getString(0);
            String b = pair.getString(1);
            registerMerge(symbolIds, mergeRank, mergeProduct, rank, a, b);
        }
        for (Map.Entry<String, Integer> entry : symbolIds.entrySet()) {
            Integer id = vocab.get(entry.getKey());
            if (id == null) throw new IOException("Byte-level symbol missing from vocabulary: " + entry.getKey());
            symbolVocab[entry.getValue()] = id;
        }

        JSONArray added = root.getJSONArray("added_tokens");
        List<String> texts = new ArrayList<>();
        List<Integer> ids = new ArrayList<>();
        for (int i = 0; i < added.length(); i++) {
            JSONObject token = added.getJSONObject(i);
            texts.add(token.getString("content"));
            int id = token.getInt("id");
            if (id < 0 || (vocabSize > 0 && id >= vocabSize)) {
                throw new IOException("Added token id " + id + " is outside vocabulary " + vocabSize);
            }
            ids.add(id);
        }
        // Longest match first, so a shorter special can never shadow a longer prefix.
        Integer[] order = new Integer[texts.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        Arrays.sort(order, (x, y) -> texts.get(y).length() - texts.get(x).length());
        specialText = new String[order.length];
        specialId = new int[order.length];
        for (int i = 0; i < order.length; i++) {
            specialText[i] = texts.get(order[i]);
            specialId[i] = ids.get(order[i]);
        }
    }

    static TurboBpe load(File file) throws IOException {
        return load(file, -1);
    }

    /** Registers one merge, rejecting duplicate pairs or products that would alias token ids. */
    static void registerMerge(Map<String, Integer> symbolIds, int[] mergeRank, int[] mergeProduct,
                              int rank, String a, String b) throws IOException {
        Integer left = symbolIds.get(a);
        Integer right = symbolIds.get(b);
        if (left == null || right == null || left < 0 || left >= SYMBOLS || right < 0 || right >= SYMBOLS) {
            throw new IOException("Merge operand is not a known byte-level symbol: " + a + " + " + b);
        }
        if (mergeRank[left * SYMBOLS + right] >= 0) {
            throw new IOException("Duplicate merge pair: " + a + " + " + b);
        }
        String product = a + b;
        if (symbolIds.containsKey(product)) {
            throw new IOException("Duplicate merge product: " + product);
        }
        int productId = 256 + rank;
        symbolIds.put(product, productId);
        mergeProduct[rank] = productId;
        mergeRank[left * SYMBOLS + right] = rank;
    }

    static TurboBpe load(File file, int vocabSize) throws IOException {
        try {
            JSONObject root = new JSONObject(readString(file));
            return new TurboBpe(root, vocabSize);
        } catch (JSONException e) {
            throw new IOException("Invalid tokenizer.json", e);
        }
    }

    /** Encodes text into vocabulary ids using the tokenizer's byte-level BPE. */
    synchronized int[] encode(String text) {
        String normalized = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFC);
        IntList out = new IntList(normalized.length() + 8);
        StringBuilder plain = new StringBuilder(normalized.length());
        for (int i = 0; i < normalized.length(); ) {
            int id = -1;
            if (normalized.charAt(i) == '<') {
                for (int s = 0; s < specialText.length; s++) {
                    if (normalized.startsWith(specialText[s], i)) {
                        id = specialId[s];
                        i += specialText[s].length();
                        break;
                    }
                }
            }
            if (id >= 0) {
                encodePlain(plain, out);
                plain.setLength(0);
                out.add(id);
            } else {
                int cp = normalized.codePointAt(i);
                plain.appendCodePoint(cp);
                i += Character.charCount(cp);
            }
        }
        encodePlain(plain, out);
        return out.toArray();
    }

    private void encodePlain(CharSequence text, IntList out) {
        if (text.length() == 0) return;
        Matcher matcher = SPLIT.matcher(text);
        int last = 0;
        while (matcher.find()) {
            if (matcher.start() > last) encodeWord(text.subSequence(last, matcher.start()), out);
            encodeWord(text.subSequence(matcher.start(), matcher.end()), out);
            last = matcher.end();
        }
        if (last < text.length()) encodeWord(text.subSequence(last, text.length()), out);
    }

    private void encodeWord(CharSequence word, IntList out) {
        byte[] bytes = word.toString().getBytes(StandardCharsets.UTF_8);
        if (codeUnits.length < bytes.length) throw new IllegalStateException("BPE word too long");
        int length = bytes.length;
        for (int i = 0; i < length; i++) codeUnits[i] = bytes[i] & 0xff;
        length = merge(codeUnits, length);
        for (int i = 0; i < length; i++) out.add(symbolVocab[codeUnits[i]]);
    }

    /** Greedy rank-ordered BPE: pick the lowest-rank adjacent pair, merge every occurrence. */
    private int merge(int[] symbols, int length) {
        while (length > 1) {
            int bestRank = Integer.MAX_VALUE;
            int best = -1;
            for (int i = 1; i < length; i++) {
                int rank = mergeRank[symbols[i - 1] * SYMBOLS + symbols[i]];
                if (rank >= 0 && rank < bestRank) {
                    bestRank = rank;
                    best = i;
                }
            }
            if (best < 0) break;
            int a = symbols[best - 1];
            int b = symbols[best];
            int product = mergeProduct[bestRank];
            int write = 0;
            for (int i = 0; i < length; i++) {
                if (i + 1 < length && symbols[i] == a && symbols[i + 1] == b) {
                    symbols[write++] = product;
                    i++;
                } else {
                    symbols[write++] = symbols[i];
                }
            }
            length = write;
        }
        return length;
    }

    private static final class IntList {
        private int[] values;
        private int size;

        IntList(int capacity) {
            values = new int[Math.max(8, capacity)];
        }

        void add(int value) {
            if (size == values.length) values = Arrays.copyOf(values, size * 2);
            values[size++] = value;
        }

        int[] toArray() {
            return Arrays.copyOf(values, size);
        }
    }

    private static String readString(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) != -1; ) out.write(buffer, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
