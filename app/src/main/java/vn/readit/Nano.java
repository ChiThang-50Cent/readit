package vn.readit;

import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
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
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/** Preset-voice VieNeu v3 Nano CPU inference. Call Phonemes.init(context) before speak. */
public final class Nano implements Engine {
    public static final int SAMPLE_RATE = 24000;
    private static final int STEPS = 8;
    private static final float CFG = 3.0f;
    private final OrtEnvironment env;
    private OrtSession text, duration, vector, decoder;
    private final JSONObject vocab, emotions;
    private final Map<String, Preset> presets = new HashMap<>();
    private final List<Voice> voices = new ArrayList<>();
    private final String modelId;
    private final int bos, eos, pad, channels;
    private final double fps;
    private final float[] nullSpeaker, nullStyle;
    private final int styleRows, styleCols;
    private OnnxTensor nullContext, nullMask, nullSpeakerTensor, nullStyleTensor;
    private final Random random = new Random();
    private boolean closed;

    private static final class Preset {
        final float[] speaker, style;

        Preset(float[] speaker, float[] style) {
            this.speaker = speaker;
            this.style = style;
        }
    }

    public Nano(File dir, String modelId, Map<String, File> voiceFiles) {
        this.modelId = modelId;
        try {
            JSONObject config = json(new File(dir, "config.json"));
            vocab = config.getJSONObject("vocab");
            emotions = config.optJSONObject("emotion_tags");
            bos = config.getInt("bos_id");
            eos = config.getInt("eos_id");
            pad = config.getInt("pad_id");
            fps = config.optDouble("flow_fps", 24000.0 / 256 / 6);
            channels = config.optInt("latent_dim", 24) * config.optInt("group", 6);
            Map<String, TurboNpz.Array> constants = readConstants(new File(dir, "constants.npz"));
            TurboNpz.Array speakerConst = required(constants, "null_spk");
            TurboNpz.Array styleConst = required(constants, "null_style");
            if (speakerConst.shape.length != 1 || styleConst.shape.length != 2) {
                throw new IOException("Unexpected null conditioning shapes in constants.npz");
            }
            nullSpeaker = speakerConst.data;
            nullStyle = styleConst.data;
            styleRows = styleConst.shape[0];
            styleCols = styleConst.shape[1];
            String engineId = modelId.indexOf('@') > 0 ? modelId.substring(0, modelId.indexOf('@')) : modelId;
            for (Map.Entry<String, File> pack : voiceFiles.entrySet()) {
                JSONObject entries = json(pack.getValue()).getJSONObject("presets");
                Iterator<String> keys = entries.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    String id = pack.getKey() + "/" + key;
                    JSONObject preset = entries.getJSONObject(key);
                    float[] speaker = vector(preset.getJSONArray("speaker_emb"), nullSpeaker.length);
                    JSONArray rows = preset.getJSONArray("style");
                    if (rows.length() != styleRows) throw new JSONException("Invalid style row count");
                    float[] style = new float[styleRows * styleCols];
                    for (int i = 0; i < styleRows; i++) {
                        float[] row = vector(rows.getJSONArray(i), styleCols);
                        System.arraycopy(row, 0, style, i * styleCols, styleCols);
                    }
                    presets.put(id, new Preset(speaker, style));
                    voices.add(new Voice(id, key, preset.optString("description", ""), engineId));
                }
            }
            env = OrtEnvironment.getEnvironment();
            try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
                options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
                options.setInterOpNumThreads(1);
                options.setIntraOpNumThreads(Math.min(8, Math.max(1, Runtime.getRuntime().availableProcessors() / 2)));
                options.addConfigEntry("session.intra_op.allow_spinning", "0");
                text = env.createSession(new File(dir, "text_encoder.onnx").getAbsolutePath(), options);
                duration = env.createSession(new File(dir, "duration_predictor.onnx").getAbsolutePath(), options);
                vector = env.createSession(new File(dir, "vector_estimator.onnx").getAbsolutePath(), options);
                decoder = env.createSession(new File(dir, "codec_decoder.onnx").getAbsolutePath(), options);
                nullStyleTensor = floats(nullStyle, 1, styleRows, styleCols);
                nullSpeakerTensor = floats(nullSpeaker, 1, nullSpeaker.length);
                nullMask = mask(new long[]{bos, eos});
                try (OnnxTensor ids = longs(new long[]{bos, eos}, 1, 2);
                     OrtSession.Result result = text.run(inputs("ids", ids, "style", nullStyleTensor))) {
                    OnnxTensor output = (OnnxTensor) result.get(0);
                    long[] shape = output.getInfo().getShape();
                    FloatBuffer data = output.getFloatBuffer();
                    nullContext = OnnxTensor.createTensor(env, data, shape);
                }
            } catch (Exception e) {
                close();
                throw e;
            }
        } catch (Exception e) {
            throw new IllegalStateException("Cannot initialize VieNeu v3 Nano", e);
        }
    }

    @Override public String modelId() { return modelId; }
    @Override public int sampleRate() { return SAMPLE_RATE; }
    @Override public List<Voice> voices() { return Collections.unmodifiableList(voices); }

    @Override public synchronized float[] speak(String text, String voiceId, BooleanSupplier cancelled) throws IOException {
        if (closed) throw new IllegalStateException("Nano is closed");
        Preset preset = presets.get(voiceId);
        if (preset == null) throw new IOException("Voice not installed: " + voiceId);
        if (text == null || text.trim().isEmpty()) return new float[0];
        List<float[]> chunks = new ArrayList<>();
        int total = 0;
        for (Turbo.Chunk chunk : Turbo.chunkText(text, 140)) {
            if (cancelled.getAsBoolean()) throw new CancellationException();
            float[] audio = synthesize(Phonemes.convert(chunk.text), preset, cancelled);
            chunks.add(audio);
            total += audio.length;
        }
        float[] audio = new float[total];
        int offset = 0;
        for (float[] chunk : chunks) {
            System.arraycopy(chunk, 0, audio, offset, chunk.length);
            offset += chunk.length;
        }
        return audio;
    }

    private float[] synthesize(String phonemes, Preset preset, BooleanSupplier cancelled) throws IOException {
        try {
            float[] spk = preset.speaker;
            float[] style = preset.style;
            long[] encoded = encode(phonemes);
            try (OnnxTensor ids = longs(encoded, 1, encoded.length);
                 OnnxTensor mask = mask(encoded);
                 OnnxTensor speaker = floats(spk, 1, spk.length);
                 OnnxTensor styleTensor = floats(style, 1, styleRows, styleCols);
                 OrtSession.Result textResult = text.run(inputs("ids", ids, "style", styleTensor))) {
                OnnxTensor context = (OnnxTensor) textResult.get(0);
                double seconds;
                try (OrtSession.Result durResult = duration.run(inputs("ctx", context, "ctx_mask", mask, "spk", speaker))) {
                    seconds = Math.min(Math.exp(((OnnxTensor) durResult.get(0)).getFloatBuffer().get()), 15.0);
                }
                int frames = Math.max(2, (int) Math.rint(seconds * fps));
                FloatBuffer x = directFloats(channels * frames);
                for (int i = 0; i < x.capacity(); i++) x.put(i, (float) random.nextGaussian());
                FloatBuffer time = directFloats(1);
                try (OnnxTensor xTensor = OnnxTensor.createTensor(env, x, new long[]{1, channels, frames});
                     OnnxTensor tTensor = OnnxTensor.createTensor(env, time, new long[]{1})) {
                    for (int step = 0; step < STEPS; step++) {
                        if (cancelled.getAsBoolean()) throw new CancellationException();
                        // Upstream's fast preset: 8 Euler steps with sway=-1.
                        double u = (double) step / STEPS, next = (double) (step + 1) / STEPS;
                        double t = 1 - Math.cos(Math.PI * u / 2);
                        float dt = (float) (Math.cos(Math.PI * u / 2) - Math.cos(Math.PI * next / 2));
                        time.put(0, (float) t);
                        try (OrtSession.Result conditioned = vector.run(inputs("x", xTensor, "t", tTensor,
                                     "ctx", context, "ctx_mask", mask, "spk", speaker, "style", styleTensor));
                             OrtSession.Result unconditioned = vector.run(inputs("x", xTensor, "t", tTensor,
                                     "ctx", nullContext, "ctx_mask", nullMask, "spk", nullSpeakerTensor, "style", nullStyleTensor))) {
                            FloatBuffer v = ((OnnxTensor) conditioned.get(0)).getFloatBuffer();
                            FloatBuffer vu = ((OnnxTensor) unconditioned.get(0)).getFloatBuffer();
                            for (int i = 0; i < x.capacity(); i++) {
                                float a = v.get(), b = vu.get();
                                x.put(i, x.get(i) + dt * (b + CFG * (a - b)));
                            }
                        }
                    }
                    try (OrtSession.Result result = decoder.run(inputs("x", xTensor))) {
                        FloatBuffer samples = ((OnnxTensor) result.get(0)).getFloatBuffer();
                        float[] audio = new float[samples.remaining()];
                        samples.get(audio);
                        for (int i = 0; i < audio.length; i++) audio[i] = Math.max(-1, Math.min(1, audio[i]));
                        return trimAndFade(audio);
                    }
                }
            }
        } catch (JSONException | OrtException e) {
            throw new IOException("Nano synthesis failed", e);
        }
    }

    private long[] encode(String phones) throws JSONException {
        if (emotions != null) {
            Iterator<String> keys = emotions.keys();
            while (keys.hasNext()) {
                String tag = keys.next();
                phones = phones.replace(tag, emotions.getString(tag));
            }
        }
        long[] ids = new long[phones.codePointCount(0, phones.length()) + 2];
        int count = 0;
        ids[count++] = bos;
        for (int i = 0; i < phones.length();) {
            int cp = phones.codePointAt(i);
            String ch = new String(Character.toChars(cp));
            if (vocab.has(ch)) ids[count++] = vocab.getInt(ch);
            else android.util.Log.w("Nano", "Dropping out-of-vocabulary phoneme: " + ch);
            i += Character.charCount(cp);
        }
        ids[count++] = eos;
        return Arrays.copyOf(ids, count);
    }

    private static Map<String, OnnxTensor> inputs(Object... pairs) {
        Map<String, OnnxTensor> values = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], (OnnxTensor) pairs[i + 1]);
        return values;
    }

    private OnnxTensor mask(long[] ids) throws OrtException {
        ByteBuffer data = ByteBuffer.allocateDirect(ids.length);
        for (long id : ids) data.put((byte) (id == pad ? 0 : 1));
        data.rewind();
        return OnnxTensor.createTensor(env, data, new long[]{1, ids.length}, OnnxJavaType.BOOL);
    }

    private OnnxTensor longs(long[] values, long... shape) throws OrtException {
        LongBuffer buffer = ByteBuffer.allocateDirect(values.length * Long.BYTES).order(ByteOrder.nativeOrder()).asLongBuffer();
        buffer.put(values).rewind();
        return OnnxTensor.createTensor(env, buffer, shape);
    }

    private OnnxTensor floats(float[] values, long... shape) throws OrtException {
        FloatBuffer buffer = directFloats(values.length);
        buffer.put(values).rewind();
        return OnnxTensor.createTensor(env, buffer, shape);
    }

    private static FloatBuffer directFloats(int count) {
        return ByteBuffer.allocateDirect(count * Float.BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer();
    }

    private static float[] vector(JSONArray array, int size) throws JSONException {
        if (array.length() != size) throw new JSONException("Invalid conditioning vector size");
        float[] values = new float[size];
        for (int i = 0; i < size; i++) values[i] = (float) array.getDouble(i);
        return values;
    }

    private static float[] trimAndFade(float[] wav) {
        int win = 240, count = wav.length / win, first = -1, last = -1;
        double threshold = Math.pow(10, -45.0 / 20);
        for (int i = 0; i < count; i++) {
            double sum = 0;
            for (int j = 0; j < win; j++) sum += Math.abs(wav[i * win + j]);
            if (sum / win > threshold) { if (first < 0) first = i; last = i; }
        }
        int lead = first < 0 ? wav.length : first * win;
        int tail = first < 0 ? 0 : wav.length - (last + 1) * win;
        int start = Math.max(0, lead - 1920), end = wav.length - Math.max(0, tail - 1920);
        if (end < start) return new float[0];
        float[] out = Arrays.copyOfRange(wav, start, end);
        int fade = Math.min(360, out.length / 2);
        for (int i = 0; i < fade; i++) {
            float gain = fade == 1 ? 0 : (float) (0.5 - 0.5 * Math.cos(Math.PI * i / (fade - 1)));
            out[i] *= gain;
            out[out.length - 1 - i] *= gain;
        }
        return out;
    }

    private static JSONObject json(File file) throws IOException, JSONException {
        try (InputStream in = new FileInputStream(file)) {
            return new JSONObject(new String(readAll(in), StandardCharsets.UTF_8));
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) != -1;) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static TurboNpz.Array required(Map<String, TurboNpz.Array> arrays, String key) throws IOException {
        TurboNpz.Array value = arrays.get(key);
        if (value == null) throw new IOException("Missing " + key + " in constants.npz");
        return value;
    }

    private static Map<String, TurboNpz.Array> readConstants(File file) throws IOException {
        Map<String, int[]> expected = new HashMap<>();
        expected.put("null_spk", null);
        expected.put("null_style", null);
        return TurboNpz.readAll(file, expected);
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        if (nullContext != null) nullContext.close();
        if (nullMask != null) nullMask.close();
        if (nullSpeakerTensor != null) nullSpeakerTensor.close();
        if (nullStyleTensor != null) nullStyleTensor.close();
        try {
            if (decoder != null) decoder.close();
            if (vector != null) vector.close();
            if (duration != null) duration.close();
            if (text != null) text.close();
        } catch (OrtException e) {
            throw new IllegalStateException("Cannot close Nano sessions", e);
        }
    }
}
