package vn.readit;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/**
 * VieNeu v3 Turbo inference in plain Java 17: byte-level BPE text encoder, prompt build with the
 * speaker x-vector anchor and reference codes, the cached backbone/acoustic ONNX graphs, greedy
 * or sampled per-frame autoregression, and the MOSS 48 kHz codec decoder.
 *
 * <p>Call {@link Phonemes#init(android.content.Context)} before {@link #speak}. Sampling follows
 * the reference defaults (temperature 0.8, top-k 25, top-p 0.95, repetition penalty 1.2 over a
 * 64-frame window); temperature 0 makes decoding greedy, which the desktop parity harness uses.
 */
final class Turbo implements Engine {
    static final int SAMPLE_RATE = 48000;
    private static final int MAX_NEW_FRAMES = 300;
    private static final int CODEC_SAMPLES_PER_FRAME = 3840;
    private static final int AUDIO_VOCAB = 1024;
    private static final int AUDIO_PAD = 1024;
    private static final int REP_WINDOW = 64;
    private static final int HEAD_DIM = 64;
    private static final int LOCAL_HEADS = 8;
    private static final int LOCAL_HEAD_DIM = 96;
    private static final Pattern MARKUP = Pattern.compile("<\\|emotion_\\d+\\|>|</?en>");
    private static final String IPA_VOWELS = "aeiouyæɐɑɒɔəɘɛɜɤɯɵøœʉʊʌɪɨɚɝᵻᵿ";
    private static final double[] GAP_SECONDS = {0.70, 0.50, 0.30}; // para, sentence, minor

    private final OrtEnvironment env;
    private final String modelId;
    private OrtSession prefill, decodeStep, acoustic, codec;
    private OnnxTensor emptyPast;
    private final TurboBpe tokenizer;
    private final List<Voice> voices = new ArrayList<>();
    private final Map<String, Preset> presets = new LinkedHashMap<>();

    private final int nVq, hidden, layers, textVocab, styleId, tps, tpe, sgs, eosSpeech, refSlot;
    private final float[] textEmb, audioEmb, xvecW, xvecB, xvecLnW, xvecLnB;
    private final float xvecLnEps;

    // Sampling knobs; the defaults mirror onnx_runtime_lite.py. Zero temperature = greedy.
    private float temperature = 0.8f;
    private int topK = 25;
    private float topP = 0.95f;
    private float repetitionPenalty = 1.2f;

    private final float[] sampleScratch = new float[AUDIO_VOCAB];
    private final float[] sampleSorted = new float[AUDIO_VOCAB];
    private final int[] candidate = new int[AUDIO_VOCAB];
    private final float[] probability = new float[AUDIO_VOCAB];
    private boolean closed;

    Turbo(File modelDir, File codecDir, String modelId, Map<String, File> voiceFiles) throws IOException {
        this.modelId = modelId;
        String engineId = modelId.indexOf('@') > 0 ? modelId.substring(0, modelId.indexOf('@')) : modelId;
        try {
            JSONObject config = json(require(modelDir, "config.json"));
            nVq = config.getInt("n_vq");
            hidden = config.getInt("hidden_size");
            layers = config.getInt("num_hidden_layers");
            textVocab = config.getInt("text_vocab_size");
            styleId = config.optInt("default_style_token_id", 16);
            tps = config.getInt("text_prompt_start_token_id");
            tpe = config.getInt("text_prompt_end_token_id");
            sgs = config.getInt("speech_generation_start_token_id");
            eosSpeech = config.getInt("speech_generation_end_token_id");
            refSlot = config.getInt("audio_ref_slot_token_id");
            int speakerDim = config.optInt("speaker_embedding_dim", 192);
            if (nVq != 16 || hidden != 768 || layers != 12) {
                throw new IOException("Unsupported Turbo config: n_vq=" + nVq + " hidden=" + hidden
                        + " layers=" + layers);
            }
            int audioPad = config.optInt("audio_pad_token_id", AUDIO_PAD);
            if (audioPad != AUDIO_PAD) throw new IOException("Unsupported audio pad id " + audioPad);

            tokenizer = TurboBpe.load(require(modelDir, "tokenizer.json"));
            Map<String, TurboNpz.Array> heads = TurboNpz.readAll(require(modelDir, "vieneu_v3_heads.npz"));
            textEmb = array(heads, "text_emb", textVocab, hidden);
            audioEmb = array(heads, "audio_emb", nVq, AUDIO_VOCAB, hidden);
            xvecW = array(heads, "xvec_w", hidden, speakerDim);
            xvecB = array(heads, "xvec_b", hidden);
            xvecLnW = array(heads, "xvec_ln_w", hidden);
            xvecLnB = array(heads, "xvec_ln_b", hidden);
            TurboNpz.Array eps = heads.get("xvec_ln_eps");
            if (eps == null || eps.size() != 1) throw new IOException("Missing xvec_ln_eps in heads.npz");
            xvecLnEps = eps.data[0];

            if (voiceFiles != null) {
                for (Map.Entry<String, File> pack : voiceFiles.entrySet()) {
                    loadVoices(pack.getKey(), pack.getValue(), engineId);
                }
            }
            if (presets.isEmpty()) throw new IOException("No Turbo voices installed");

            require(modelDir, "vieneu_prefill.onnx");
            require(modelDir, "vieneu_decode_step.onnx");
            require(modelDir, "vieneu_acoustic_cached.onnx");
            require(modelDir, "vieneu_backbone_shared.data");
            require(codecDir, "moss_audio_tokenizer_decode_full.onnx");
            require(codecDir, "moss_audio_tokenizer_decode_shared.data");

            env = OrtEnvironment.getEnvironment();
            int threads = Math.min(2, Math.max(1, Runtime.getRuntime().availableProcessors() / 2));
            try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
                options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
                options.setInterOpNumThreads(1);
                options.setIntraOpNumThreads(threads);
                options.addConfigEntry("session.intra_op.allow_spinning", "0");
                prefill = env.createSession(require(modelDir, "vieneu_prefill.onnx").getAbsolutePath(), options);
                decodeStep = env.createSession(require(modelDir, "vieneu_decode_step.onnx").getAbsolutePath(), options);
                acoustic = env.createSession(require(modelDir, "vieneu_acoustic_cached.onnx").getAbsolutePath(), options);
                codec = env.createSession(new File(codecDir, "moss_audio_tokenizer_decode_full.onnx").getAbsolutePath(), options);
                emptyPast = OnnxTensor.createTensor(env, directFloats(0), new long[]{1, LOCAL_HEADS, 0, LOCAL_HEAD_DIM});
            } catch (OrtException e) {
                close();
                throw new IOException("Cannot create Turbo ONNX sessions", e);
            }
        } catch (JSONException e) {
            throw new IOException("Invalid Turbo model metadata", e);
        } catch (RuntimeException e) {
            close();
            throw e;
        }
    }

    @Override public String modelId() { return modelId; }
    @Override public int sampleRate() { return SAMPLE_RATE; }
    @Override public List<Voice> voices() { return Collections.unmodifiableList(voices); }

    @Override public synchronized float[] speak(String text, String voiceId, BooleanSupplier cancelled) throws IOException {
        if (closed) throw new IllegalStateException("Turbo is closed");
        Preset preset = presets.get(voiceId);
        if (preset == null) throw new IOException("Voice not installed: " + voiceId);
        if (text == null || text.trim().isEmpty()) return new float[0];

        List<Chunk> chunks = chunkText(text);
        List<float[]> waves = new ArrayList<>();
        List<String> gaps = new ArrayList<>();
        for (Chunk chunk : chunks) {
            if (cancelled.getAsBoolean()) throw new CancellationException();
            String phonemes = Phonemes.convert(chunk.text);
            if (!hasLetter(phonemes)) continue;
            int[][] frames = generate(phonemes, preset, cancelled);
            if (frames.length == 0) continue;
            waves.add(decode(frames));
            gaps.add(chunk.gap);
        }
        if (waves.isEmpty()) return new float[0];
        float[] audio = join(waves, gaps);
        return trimAndFade(audio);
    }

    // ------------------------------------------------------------------ chunking

    private static final class Chunk {
        final String text;
        final String gap; // pause type after this chunk: para / sentence / minor

        Chunk(String text, String gap) {
            this.text = text;
            this.gap = gap;
        }
    }

    /** Splits plain Vietnamese text into <=256-char chunks at sentence/clause boundaries. */
    private static List<Chunk> chunkText(String text) {
        List<String> chunks = new ArrayList<>();
        List<Integer> paragraphOf = new ArrayList<>();
        String[] paragraphs = text.split("\\r\\n|\\n|\\r");
        for (int p = 0; p < paragraphs.length; p++) {
            String paragraph = paragraphs[p].trim();
            if (paragraph.isEmpty()) continue;
            for (String chunk : packSentences(splitSentences(paragraph))) {
                chunks.add(terminal(chunk));
                paragraphOf.add(p);
            }
        }
        if (chunks.isEmpty()) return Collections.emptyList();

        // Merge chunks shorter than 20 characters into a neighbour: a 1-2 word chunk makes the
        // autoregressive model miss the stop token. Prefer a non-paragraph boundary, then the
        // shorter side, then the right neighbour (same policy as normalize_to_chunks_v3_with_gaps).
        while (chunks.size() > 1) {
            int shortest = -1;
            for (int i = 0; i < chunks.size(); i++) {
                if (chunks.get(i).length() < 20
                        && (shortest < 0 || chunks.get(i).length() < chunks.get(shortest).length())) {
                    shortest = i;
                }
            }
            if (shortest < 0) break;
            boolean hasRight = shortest < chunks.size() - 1;
            boolean hasLeft = shortest > 0;
            boolean paraRight = hasRight && !paragraphOf.get(shortest).equals(paragraphOf.get(shortest + 1));
            boolean paraLeft = hasLeft && !paragraphOf.get(shortest - 1).equals(paragraphOf.get(shortest));
            boolean right;
            if (!hasLeft) right = true;
            else if (!hasRight) right = false;
            else if (paraRight != paraLeft) right = !paraRight;
            else right = chunks.get(shortest + 1).length() <= chunks.get(shortest - 1).length();
            if (right) {
                chunks.set(shortest, chunks.get(shortest) + " " + chunks.remove(shortest + 1));
                paragraphOf.remove(shortest + 1);
            } else {
                chunks.set(shortest - 1, chunks.get(shortest - 1) + " " + chunks.remove(shortest));
                paragraphOf.remove(shortest);
            }
        }

        List<Chunk> result = new ArrayList<>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) {
            String gap = "";
            if (i + 1 < chunks.size()) {
                if (!paragraphOf.get(i).equals(paragraphOf.get(i + 1))) gap = "para";
                else gap = endsSentence(chunks.get(i)) ? "sentence" : "minor";
            }
            result.add(new Chunk(chunks.get(i), gap));
        }
        return result;
    }

    private static List<String> splitSentences(String paragraph) {
        List<String> sentences = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < paragraph.length(); i++) {
            char c = paragraph.charAt(i);
            if (c != '.' && c != '!' && c != '?' && c != '…') continue;
            if (c == '.' && i > 0 && i + 1 < paragraph.length()
                    && Character.isDigit(paragraph.charAt(i - 1)) && Character.isDigit(paragraph.charAt(i + 1))) {
                continue; // decimal separator / grouped number
            }
            int end = i + 1;
            while (end < paragraph.length() && isSentenceClose(paragraph.charAt(end))) end++;
            if (end < paragraph.length() && !Character.isWhitespace(paragraph.charAt(end))) continue;
            String sentence = paragraph.substring(start, end).trim();
            if (!sentence.isEmpty()) sentences.add(sentence);
            while (end < paragraph.length() && Character.isWhitespace(paragraph.charAt(end))) end++;
            start = end;
            i = end - 1;
        }
        if (start < paragraph.length()) {
            String tail = paragraph.substring(start).trim();
            if (!tail.isEmpty()) sentences.add(tail);
        }
        return sentences;
    }

    private static boolean isSentenceClose(char c) {
        return c == '.' || c == '!' || c == '?' || c == '…' || c == '”' || c == '’' || c == '"'
                || c == ')' || c == ']' || c == '»' || c == '」';
    }

    private static List<String> packSentences(List<String> sentences) {
        List<String> chunks = new ArrayList<>();
        StringBuilder buffer = new StringBuilder();
        for (String sentence : sentences) {
            String s = sentence.trim();
            if (s.isEmpty()) continue;
            if (s.length() > 256) {
                if (buffer.length() > 0) {
                    chunks.add(buffer.toString());
                    buffer.setLength(0);
                }
                for (String part : splitMinor(s)) {
                    part = part.trim();
                    if (part.isEmpty()) continue;
                    if (fits(buffer.length(), part.length())) {
                        append(buffer, part);
                    } else {
                        if (buffer.length() > 0) {
                            chunks.add(buffer.toString());
                            buffer.setLength(0);
                        }
                        if (part.length() > 256) {
                            List<String> pieces = splitWords(part);
                            for (int i = 0; i < pieces.size() - 1; i++) chunks.add(pieces.get(i));
                            buffer.append(pieces.get(pieces.size() - 1));
                        } else {
                            buffer.append(part);
                        }
                    }
                }
            } else {
                if (buffer.length() > 0 && !fits(buffer.length(), s.length())) {
                    chunks.add(buffer.toString());
                    buffer.setLength(0);
                }
                append(buffer, s);
            }
        }
        if (buffer.length() > 0) chunks.add(buffer.toString());
        return chunks;
    }

    private static boolean fits(int current, int addition) {
        int total = current == 0 ? addition : current + 1 + addition;
        return total <= 256;
    }

    private static void append(StringBuilder buffer, String text) {
        if (buffer.length() > 0) buffer.append(' ');
        buffer.append(text);
    }

    /** Splits a long sentence at minor punctuation (, ; : - – —), keeping the punctuation. */
    private static List<String> splitMinor(String sentence) {
        List<String> parts = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < sentence.length(); i++) {
            char c = sentence.charAt(i);
            if ((c == ',' || c == ';' || c == ':' || c == '-' || c == '–' || c == '—')
                    && i + 1 < sentence.length() && Character.isWhitespace(sentence.charAt(i + 1))) {
                String part = sentence.substring(start, i + 1).trim();
                if (!part.isEmpty()) parts.add(part);
                start = i + 1;
            }
        }
        String tail = sentence.substring(start).trim();
        if (!tail.isEmpty()) parts.add(tail);
        return parts.isEmpty() ? Collections.singletonList(sentence) : parts;
    }

    /** Last-resort split of an over-long piece at word boundaries, <=256 chars. */
    private static List<String> splitWords(String text) {
        List<String> pieces = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String word : text.split("\\s+")) {
            if (word.isEmpty()) continue;
            while (word.length() > 256) {
                if (current.length() > 0) {
                    pieces.add(current.toString());
                    current.setLength(0);
                }
                pieces.add(word.substring(0, 256));
                word = word.substring(256);
            }
            if (current.length() == 0) current.append(word);
            else if (current.length() + 1 + word.length() <= 256) current.append(' ').append(word);
            else {
                pieces.add(current.toString());
                current.setLength(0);
                current.append(word);
            }
        }
        if (current.length() > 0) pieces.add(current.toString());
        return pieces.isEmpty() ? Collections.singletonList(text) : pieces;
    }

    private static String terminal(String chunk) {
        if (endsSentence(chunk)) return chunk;
        int end = chunk.length();
        while (end > 0 && ",;:-–—".indexOf(chunk.charAt(end - 1)) >= 0) end--;
        String base = chunk.substring(0, end).trim();
        return (base.isEmpty() ? chunk : base) + ".";
    }

    private static boolean endsSentence(String chunk) {
        for (int i = chunk.length() - 1; i >= 0; i--) {
            char c = chunk.charAt(i);
            if (Character.isWhitespace(c)) continue;
            if (c == '.' || c == '!' || c == '?' || c == '…') return true;
            if (isSentenceClose(c)) continue;
            return false;
        }
        return false;
    }

    // ------------------------------------------------------------------ prompt + generation

    /** Builds the (T, 768) embedding matrix for text rows followed by reference-code rows. */
    private float[] promptEmbeds(String phonemes, Preset preset) {
        int[] phones = tokenizer.encode(phonemes);
        int textRows = phones.length + 3;
        int refRows = preset.codes.length;
        int rows = textRows + refRows;
        float[] embeds = new float[rows * hidden];
        int row = 0;
        row = textRow(embeds, row, preset.anchor, styleId);
        row = textRow(embeds, row, preset.anchor, tps);
        for (int id : phones) row = textRow(embeds, row, preset.anchor, id);
        row = textRow(embeds, row, preset.anchor, tpe);
        for (int r = 0; r < refRows; r++) {
            int base = row * hidden;
            System.arraycopy(textEmb, refSlot * hidden, embeds, base, hidden);
            int[] codes = preset.codes[r];
            for (int ch = 0; ch < nVq; ch++) {
                int offset = (ch * AUDIO_VOCAB + codes[ch]) * hidden;
                for (int i = 0; i < hidden; i++) embeds[base + i] += audioEmb[offset + i];
            }
            for (int i = 0; i < hidden; i++) embeds[base + i] += preset.anchor[i];
            row++;
        }
        return embeds;
    }

    private int textRow(float[] embeds, int row, float[] anchor, int tokenId) {
        int base = row * hidden;
        System.arraycopy(textEmb, tokenId * hidden, embeds, base, hidden);
        for (int i = 0; i < hidden; i++) embeds[base + i] += anchor[i];
        return row + 1;
    }

    /** Builds the prompt then generates the 16-code frames for one phoneme string. */
    private int[][] generate(String phonemes, Preset preset, BooleanSupplier cancelled) throws IOException {
        return generate(promptEmbeds(phonemes, preset), phonemes, preset, cancelled);
    }

    /** Generates the 16-code frames from a ready-made (T, 768) prompt embedding matrix. */
    private int[][] generate(float[] embeds, String phonemes, Preset preset, BooleanSupplier cancelled)
            throws IOException {
        int rows = embeds.length / hidden;
        int cap = Math.min(MAX_NEW_FRAMES, maxExpectedFrames(phonemes));
        int[][] frames = new int[cap][];
        int made = 0;
        RepHistory history = repetitionPenalty != 1f ? new RepHistory(REP_WINDOW, nVq) : null;
        float[] h = new float[hidden];
        float[] pair = new float[2 * hidden];
        float[] single = new float[hidden];
        // The ORT result owns the KV caches; keep it alive and feed its tensors straight back.
        // This avoids copying ~24 MB of caches per frame at long prompts.
        OrtSession.Result past = null;
        try {
            try (OnnxTensor input = tensor(embeds, 1, rows, hidden)) {
                past = run(prefill, Collections.singletonMap("inputs_embeds", input));
            }
            float[] all = floats(past.get(0));
            System.arraycopy(all, (rows - 1) * hidden, h, 0, hidden);

            for (int t = 0; t < cap; t++) {
                if (cancelled.getAsBoolean()) throw new CancellationException();
                int[] codes = new int[nVq];

                // ---- acoustic frame: slot 0 -> EOS head, slot 1 -> code 0, then 15 cached steps
                float[] slot0;
                OrtSession.Result acousticPast = null;
                try {
                    System.arraycopy(h, 0, pair, 0, hidden);
                    System.arraycopy(textEmb, sgs * hidden, pair, hidden, hidden);
                    try (OnnxTensor token = tensor(pair, 1, 2, hidden);
                         OnnxTensor positions = longs(new long[]{0, 1}, 1, 2)) {
                        acousticPast = run(acoustic, feed("token_emb", token, "position_ids", positions,
                                "past_k_0", emptyPast, "past_v_0", emptyPast));
                    }
                    float[] out = floats(acousticPast.get(0));
                    slot0 = Arrays.copyOf(out, hidden);
                    codes[0] = sample(0, Arrays.copyOfRange(out, hidden, 2 * hidden), history);
                    for (int ch = 1; ch < nVq; ch++) {
                        if (cancelled.getAsBoolean()) throw new CancellationException();
                        System.arraycopy(audioEmb, ((ch - 1) * AUDIO_VOCAB + codes[ch - 1]) * hidden,
                                single, 0, hidden);
                        OrtSession.Result next;
                        try (OnnxTensor token = tensor(single, 1, 1, hidden);
                             OnnxTensor positions = longs(new long[]{ch + 1}, 1, 1)) {
                            next = run(acoustic, feed("token_emb", token, "position_ids", positions,
                                    "past_k_0", acousticPast.get(1), "past_v_0", acousticPast.get(2)));
                        }
                        acousticPast.close();
                        acousticPast = next;
                        codes[ch] = sample(ch, floats(acousticPast.get(0)), history);
                    }
                } finally {
                    if (acousticPast != null) acousticPast.close();
                }
                frames[made++] = codes;
                if (eos(slot0)) break;

                // ---- backbone step: embed [sgs, code_0..code_15] at absolute position rows+t
                System.arraycopy(textEmb, sgs * hidden, single, 0, hidden);
                for (int ch = 0; ch < nVq; ch++) {
                    int offset = (ch * AUDIO_VOCAB + codes[ch]) * hidden;
                    for (int i = 0; i < hidden; i++) single[i] += audioEmb[offset + i];
                }
                for (int i = 0; i < hidden; i++) single[i] += preset.anchor[i];
                Map<String, OnnxTensor> feed = new HashMap<>();
                OrtSession.Result next;
                try (OnnxTensor token = tensor(single, 1, 1, hidden);
                     OnnxTensor positions = longs(new long[]{rows + t}, 1, 1)) {
                    feed.put("inputs_embeds", token);
                    feed.put("position_ids", positions);
                    for (int i = 0; i < layers; i++) {
                        feed.put("past_k_" + i, (OnnxTensor) past.get(1 + i));
                        feed.put("past_v_" + i, (OnnxTensor) past.get(1 + layers + i));
                    }
                    next = run(decodeStep, feed);
                }
                float[] out = floats(next.get(0));
                System.arraycopy(out, 0, h, 0, hidden);
                OrtSession.Result previous = past;
                past = next;
                previous.close();
            }
        } catch (OrtException e) {
            throw new IOException("Turbo generation failed", e);
        } finally {
            if (past != null) past.close();
        }
        return Arrays.copyOf(frames, made);
    }

    /** text head: argmax(slot0 · text_embᵀ) == speech_generation_end? */
    private boolean eos(float[] slot0) {
        int best = 0;
        float bestValue = Float.NEGATIVE_INFINITY;
        for (int v = 0; v < textVocab; v++) {
            int offset = v * hidden;
            float sum = 0f;
            for (int i = 0; i < hidden; i++) sum += slot0[i] * textEmb[offset + i];
            if (sum > bestValue) {
                bestValue = sum;
                best = v;
            }
        }
        return best == eosSpeech;
    }

    // ------------------------------------------------------------------ sampling

    private int sample(int channel, float[] vector, RepHistory history) {
        int base = channel * AUDIO_VOCAB * hidden;
        float[] logits = sampleScratch;
        for (int v = 0; v < AUDIO_VOCAB; v++) {
            int offset = base + v * hidden;
            float sum = 0f;
            for (int i = 0; i < hidden; i++) sum += vector[i] * audioEmb[offset + i];
            logits[v] = sum;
        }
        if (history != null) history.penalize(channel, logits, repetitionPenalty);
        if (!(temperature > 0f)) {
            int code = argmax(logits, AUDIO_VOCAB);
            if (history != null) history.add(channel, code);
            return code;
        }

        float scale = 1f / temperature;
        for (int v = 0; v < AUDIO_VOCAB; v++) logits[v] *= scale;
        int k = topK > 0 && topK < AUDIO_VOCAB ? topK : AUDIO_VOCAB;
        float[] scratch = sampleSorted;
        System.arraycopy(logits, 0, scratch, 0, AUDIO_VOCAB);
        for (int i = 0; i < k; i++) {
            int best = 0;
            float value = scratch[0];
            for (int v = 1; v < AUDIO_VOCAB; v++) {
                if (scratch[v] > value) {
                    value = scratch[v];
                    best = v;
                }
            }
            candidate[i] = best;
            probability[i] = value;
            scratch[best] = Float.NEGATIVE_INFINITY;
        }
        float max = probability[0], sum = 0f;
        for (int i = 0; i < k; i++) {
            probability[i] = (float) Math.exp(probability[i] - max);
            sum += probability[i];
        }
        for (int i = 0; i < k; i++) probability[i] /= sum;
        if (topP < 1f) {
            float prefix = 0f;
            for (int i = 0; i < k; i++) {
                float p = probability[i];
                if (prefix >= topP) probability[i] = 0f;
                prefix += p;
            }
            sum = 0f;
            for (int i = 0; i < k; i++) sum += probability[i];
            if (sum <= 0f) {
                if (history != null) history.add(channel, candidate[0]);
                return candidate[0];
            }
            for (int i = 0; i < k; i++) probability[i] /= sum;
        }
        double draw = ThreadLocalRandom.current().nextDouble();
        float cumulative = 0f;
        int chosen = candidate[k - 1];
        for (int i = 0; i < k; i++) {
            cumulative += probability[i];
            if (draw < cumulative) {
                chosen = candidate[i];
                break;
            }
        }
        if (history != null) history.add(channel, chosen);
        return chosen;
    }

    private static int argmax(float[] values, int count) {
        int best = 0;
        float value = values[0];
        for (int i = 1; i < count; i++) {
            if (values[i] > value) {
                value = values[i];
                best = i;
            }
        }
        return best;
    }

    /** Per-channel sliding-window repetition history (unique codes in the window get penalised). */
    private static final class RepHistory {
        private final int window;
        private final int[] ring;
        private final int[] count;
        private final int[] position;
        private final int[] size;

        RepHistory(int window, int channels) {
            this.window = window;
            ring = new int[channels * window];
            count = new int[channels * AUDIO_VOCAB];
            position = new int[channels];
            size = new int[channels];
        }

        void add(int channel, int code) {
            int p = position[channel];
            int base = channel * window;
            if (size[channel] == window) {
                int old = ring[base + p];
                if (count[channel * AUDIO_VOCAB + old] > 0) count[channel * AUDIO_VOCAB + old]--;
            } else {
                size[channel]++;
            }
            ring[base + p] = code;
            count[channel * AUDIO_VOCAB + code]++;
            position[channel] = (p + 1) % window;
        }

        void penalize(int channel, float[] logits, float penalty) {
            if (size[channel] == 0) return;
            int base = channel * AUDIO_VOCAB;
            for (int code = 0; code < AUDIO_VOCAB; code++) {
                if (count[base + code] == 0) continue;
                float value = logits[code];
                logits[code] = value < 0f ? value * penalty : value / penalty;
            }
        }
    }

    // ------------------------------------------------------------------ frame cap

    private static int maxExpectedFrames(String phonemes) {
        String stripped = MARKUP.matcher(phonemes).replaceAll("");
        int effective = stripped.length();
        int cap = 24 + (int) Math.ceil(2.0 * effective);
        if (phonemes.contains("<|emotion_") && !hasLetter(stripped)) return Math.min(cap, 13);
        if (!phonemes.contains("<|emotion_")) {
            int syllables = Math.max(1, syllableCount(phonemes));
            if (syllables <= 4 && effective <= 24 * syllables) {
                cap = Math.min(cap, 13 + 5 * (syllables - 1));
            }
        }
        return cap;
    }

    private static int syllableCount(String phonemes) {
        String stripped = MARKUP.matcher(phonemes).replaceAll("");
        int total = 0;
        for (String token : stripped.split("\\s+")) {
            if (token.isEmpty()) continue;
            int groups = 0;
            boolean inVowel = false, consonantSeen = true, letter = false;
            for (int i = 0; i < token.length(); i++) {
                char c = token.charAt(i);
                if (Character.isLetter(c)) letter = true;
                if (IPA_VOWELS.indexOf(c) >= 0) {
                    if (!inVowel && consonantSeen) groups++;
                    inVowel = true;
                    consonantSeen = false;
                } else if (c == 'ː' || c == 'ˈ' || c == 'ˌ' || Character.isDigit(c)) {
                    if ((c == 'ˈ' || c == 'ˌ') && groups > 0) {
                        inVowel = false;
                        consonantSeen = true;
                    } else {
                        inVowel = false;
                    }
                } else {
                    inVowel = false;
                    consonantSeen = true;
                }
            }
            if (letter) total += Math.max(1, groups);
        }
        return total;
    }

    // ------------------------------------------------------------------ codec

    /** Decodes frames (T×16 codes) to mono float PCM at 48 kHz (2-channel codec output averaged). */
    private float[] decode(int[][] frames) throws IOException {
        int count = frames.length;
        int[] codes = new int[count * nVq];
        for (int t = 0; t < count; t++) System.arraycopy(frames[t], 0, codes, t * nVq, nVq);
        try (OnnxTensor input = ints(codes, 1, count, nVq);
             OnnxTensor lengths = ints(new int[]{count}, 1);
             OrtSession.Result result = run(codec, feed("audio_codes", input, "audio_code_lengths", lengths))) {
            FloatBuffer audio = ((OnnxTensor) result.get(0)).getFloatBuffer();
            int stride = CODEC_SAMPLES_PER_FRAME * count;
            int samples = Math.min(ints(result.get(1))[0], stride);
            float[] mono = new float[samples];
            for (int i = 0; i < samples; i++) mono[i] = 0.5f * (audio.get(i) + audio.get(stride + i));
            return mono;
        } catch (OrtException e) {
            throw new IOException("Turbo codec decode failed", e);
        }
    }

    // ------------------------------------------------------------------ joining + edges

    private static float[] join(List<float[]> waves, List<String> gaps) {
        int size = waves.size();
        int[] pads = new int[size];
        long total = 0;
        for (int i = 0; i < size; i++) total += waves.get(i).length;
        for (int i = 1; i < size; i++) {
            double seconds = GAP_SECONDS[gapIndex(i - 1 < gaps.size() ? gaps.get(i - 1) : "sentence")];
            int[] previous = edges(waves.get(i - 1));
            int tail = previous[0] == waves.get(i - 1).length ? waves.get(i - 1).length : previous[1];
            int lead = edges(waves.get(i))[0];
            pads[i] = Math.max(0, (int) Math.round(seconds * SAMPLE_RATE) - tail - lead);
            total += pads[i];
        }
        float[] out = new float[(int) total];
        int offset = 0;
        for (int i = 0; i < size; i++) {
            if (pads[i] > 0) offset += pads[i];
            float[] wave = waves.get(i);
            System.arraycopy(wave, 0, out, offset, wave.length);
            offset += wave.length;
        }
        for (int i = 0; i < out.length; i++) out[i] = Math.max(-1f, Math.min(1f, out[i]));
        return out;
    }

    private static int gapIndex(String gap) {
        if ("para".equals(gap)) return 0;
        if ("minor".equals(gap)) return 2;
        return 1;
    }

    /** {lead, tail} sample counts of silence (mean|x| per 10 ms window below -45 dB). */
    private static int[] edges(float[] wave) {
        int win = SAMPLE_RATE / 100;
        int windows = wave.length / win;
        if (windows == 0) return new int[]{wave.length, 0};
        double threshold = Math.pow(10, -45.0 / 20);
        int first = -1, last = -1;
        for (int w = 0; w < windows; w++) {
            double sum = 0;
            for (int i = 0; i < win; i++) sum += Math.abs(wave[w * win + i]);
            if (sum / win > threshold) {
                if (first < 0) first = w;
                last = w;
            }
        }
        if (first < 0) return new int[]{wave.length, 0};
        return new int[]{first * win, wave.length - (last + 1) * win};
    }

    /** Keeps ~80 ms of edge silence, cuts the rest, applies a 15 ms cosine fade, clamps. */
    private static float[] trimAndFade(float[] wave) {
        if (wave.length == 0) return wave;
        int[] edge = edges(wave);
        int keep = SAMPLE_RATE * 80 / 1000;
        int start = Math.max(0, edge[0] - keep);
        int end = wave.length - Math.max(0, edge[1] - keep);
        if (end <= start) return new float[0];
        float[] out = Arrays.copyOfRange(wave, start, end);
        int fade = Math.min(SAMPLE_RATE * 15 / 1000, out.length / 2);
        for (int i = 0; i < fade; i++) {
            float gain = fade == 1 ? 0f : (float) (0.5 - 0.5 * Math.cos(Math.PI * i / (fade - 1)));
            out[i] *= gain;
            out[out.length - 1 - i] *= gain;
        }
        return out;
    }

    // ------------------------------------------------------------------ voices

    private void loadVoices(String packId, File file, String engineId) throws IOException, JSONException {
        JSONObject root = json(file);
        JSONObject entries = root.optJSONObject("presets");
        if (entries == null) entries = root.optJSONObject("voices");
        if (entries == null) throw new IOException("Voice file has no presets: " + file);
        for (java.util.Iterator<String> keys = entries.keys(); keys.hasNext(); ) {
            String key = keys.next();
            JSONObject entry = entries.getJSONObject(key);
            JSONArray speaker = entry.getJSONArray("speaker_emb");
            float[] vector = new float[speaker.length()];
            for (int i = 0; i < vector.length; i++) vector[i] = (float) speaker.getDouble(i);
            if (vector.length != xvecW.length / hidden) {
                throw new IOException("Voice " + key + " has a " + vector.length + "-d speaker_emb");
            }
            JSONArray codeRows = entry.optJSONArray("codes");
            List<int[]> codes = new ArrayList<>();
            for (int r = 0; codeRows != null && r < codeRows.length(); r++) {
                JSONArray codeRow = codeRows.getJSONArray(r);
                if (codeRow.length() != nVq) throw new IOException("Voice " + key + " has a bad code row");
                int[] values = new int[nVq];
                for (int c = 0; c < nVq; c++) {
                    values[c] = codeRow.getInt(c);
                    if (values[c] < 0 || values[c] >= AUDIO_VOCAB) {
                        throw new IOException("Voice " + key + " has an out-of-range code");
                    }
                }
                codes.add(values);
            }
            // Drop the encoder pad frame the preset export leaves behind (codebook 0 == 455).
            if (!codes.isEmpty() && codes.get(codes.size() - 1)[0] == 455) codes.remove(codes.size() - 1);
            String id = packId + "/" + key;
            presets.put(id, new Preset(anchor(vector), codes.toArray(new int[0][])));
            voices.add(new Voice(id, key, entry.optString("description", ""), engineId));
        }
    }

    /**
     * 192-d x-vector → 768-d anchor: Linear + LayerNorm(eps 1e-5), mirroring xvec_proj.
     *
     * <p>The 192-term dot products accumulate in double and are rounded once, which is closer to
     * the reference BLAS result (max 2.4e-7) than naive float accumulation (max 9.5e-7). The
     * LayerNorm reduction likewise accumulates in double, then applies the float32 affine steps in
     * the same order as numpy. A residual last-bit difference is unavoidable: the reference value
     * comes from platform BLAS, so it is not a fixed target across machines.
     */
    private float[] anchor(float[] speaker) {
        int dim = speaker.length;
        float[] value = new float[hidden];
        for (int h = 0; h < hidden; h++) {
            int offset = h * dim;
            double sum = 0;
            for (int j = 0; j < dim; j++) sum += (double) speaker[j] * (double) xvecW[offset + j];
            value[h] = (float) (sum + xvecB[h]);
        }
        double sum = 0;
        for (float v : value) sum += v;
        float mean = (float) (sum / hidden);
        double squares = 0;
        for (float v : value) {
            double d = v - mean;
            squares += d * d;
        }
        float variance = (float) (squares / hidden);
        float scale = (float) Math.sqrt((double) variance + xvecLnEps);
        float inverse = 1f / scale;
        float[] out = new float[hidden];
        for (int h = 0; h < hidden; h++) {
            out[h] = ((value[h] - mean) * inverse) * xvecLnW[h] + xvecLnB[h];
        }
        return out;
    }

    private static final class Preset {
        final float[] anchor;
        final int[][] codes;

        Preset(float[] anchor, int[][] codes) {
            this.anchor = anchor;
            this.codes = codes;
        }
    }

    // ------------------------------------------------------------------ ONNX helpers

    private static Map<String, OnnxTensor> feed(Object... pairs) {
        Map<String, OnnxTensor> map = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) map.put((String) pairs[i], (OnnxTensor) pairs[i + 1]);
        return map;
    }

    private static OrtSession.Result run(OrtSession session, Map<String, OnnxTensor> input)
            throws OrtException {
        return session.run(input);
    }

    private OnnxTensor tensor(float[] values, long... shape) throws OrtException {
        FloatBuffer buffer = directFloats(values.length);
        buffer.put(values).rewind();
        return OnnxTensor.createTensor(env, buffer, shape);
    }

    /** Like {@link #tensor} but derives one dimension from the data length when it is -1. */
    private OnnxTensor tensor(float[] values, long a, long b, long c, long d) throws OrtException {
        long[] shape = {a, b, c < 0 ? values.length / (b * d) : c, d};
        return tensor(values, shape);
    }

    private OnnxTensor longs(long[] values, long... shape) throws OrtException {
        LongBuffer buffer = ByteBuffer.allocateDirect(values.length * Long.BYTES)
                .order(ByteOrder.nativeOrder()).asLongBuffer();
        buffer.put(values).rewind();
        return OnnxTensor.createTensor(env, buffer, shape);
    }

    private OnnxTensor ints(int[] values, long... shape) throws OrtException {
        IntBuffer buffer = ByteBuffer.allocateDirect(values.length * Integer.BYTES)
                .order(ByteOrder.nativeOrder()).asIntBuffer();
        buffer.put(values).rewind();
        return OnnxTensor.createTensor(env, buffer, shape);
    }

    private static FloatBuffer directFloats(int count) {
        return ByteBuffer.allocateDirect(count * Float.BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer();
    }

    private static float[] floats(OnnxValue value) {
        FloatBuffer buffer = ((OnnxTensor) value).getFloatBuffer();
        float[] data = new float[buffer.remaining()];
        buffer.get(data);
        return data;
    }

    private static int[] ints(OnnxValue value) {
        IntBuffer buffer = ((OnnxTensor) value).getIntBuffer();
        int[] data = new int[buffer.remaining()];
        buffer.get(data);
        return data;
    }

    private static float[] array(Map<String, TurboNpz.Array> arrays, String name, int... shape)
            throws IOException {
        TurboNpz.Array array = arrays.get(name);
        if (array == null) throw new IOException("Missing " + name + " in vieneu_v3_heads.npz");
        if (!Arrays.equals(array.shape, shape)) {
            throw new IOException("Unexpected " + name + " shape " + Arrays.toString(array.shape)
                    + ", expected " + Arrays.toString(shape));
        }
        return array.data;
    }

    private static File require(File dir, String name) throws IOException {
        File file = new File(dir, name);
        if (!file.isFile()) throw new IOException("Missing Turbo model file: " + file.getAbsolutePath());
        return file;
    }

    private static JSONObject json(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) != -1; ) out.write(buffer, 0, n);
            return new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
        } catch (JSONException e) {
            throw new IOException("Invalid JSON: " + file, e);
        }
    }

    private static boolean hasLetter(String text) {
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (Character.isLetter(cp)) return true;
            i += Character.charCount(cp);
        }
        return false;
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        try {
            if (emptyPast != null) emptyPast.close();
            if (codec != null) codec.close();
            if (acoustic != null) acoustic.close();
            if (decodeStep != null) decodeStep.close();
            if (prefill != null) prefill.close();
        } catch (OrtException e) {
            throw new IllegalStateException("Cannot close Turbo sessions", e);
        }
    }
}
