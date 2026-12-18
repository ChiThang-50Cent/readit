package vn.readit;

import android.content.Context;
import android.media.AudioFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/**
 * On-device Android text-to-speech for languages other than Vietnamese. Vietnamese always uses
 * the installed VieNeu narrator; this class never phonemizes Vietnamese and never falls back to
 * an online provider.
 *
 * <p>Only a voice that is already installed and marked offline is selected with
 * {@link TextToSpeech#getVoices()} / {@link TextToSpeech#setVoice}, then verified. Audio is
 * captured in memory through {@link UtteranceProgressListener#onBeginSynthesis} and
 * {@link UtteranceProgressListener#onAudioAvailable}. Live narration never creates a temporary
 * audio file: on API 30+ synthesis targets a {@code /dev/null} file descriptor, on API 29 it
 * targets {@code /dev/null} through the legacy File API, and a muted {@code speak()} call is the
 * last-resort in-memory fallback. The result is mixed to mono and resampled to 24 kHz so the live
 * stream and the audio cache share one format.
 */
final class SystemNarrator implements Engine {
    static final int SAMPLE_RATE = 24000;
    private static final int INIT_TIMEOUT_MS = 15_000;
    private static final long WAIT_SLICE_MS = 50;
    private static final int MAX_CAPTURE_BYTES = 8 * 1024 * 1024;
    private static final float SILENCE = 0.006f;
    private static final int MODE_DESCRIPTOR = 0, MODE_NULL_FILE = 1, MODE_SPEAK_MUTED = 2;

    private final String language;
    private final TextToSpeech tts;
    private final android.speech.tts.Voice selectedVoice;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Object synthLock = new Object();
    private final Object shutdownLock = new Object();
    private boolean shutDown;

    SystemNarrator(Context context, String language) throws IOException {
        Context app = context.getApplicationContext();
        this.language = language;
        CountDownLatch ready = new CountDownLatch(1);
        AtomicReference<String> failure = new AtomicReference<>();
        TextToSpeech[] holder = new TextToSpeech[1];
        try {
            holder[0] = new TextToSpeech(app, status -> {
                if (status != TextToSpeech.SUCCESS)
                    failure.compareAndSet(null, "Android text-to-speech is not available on this device.");
                ready.countDown();
            });
        } catch (RuntimeException e) {
            throw new IOException("Android text-to-speech could not start.", e);
        }
        tts = holder[0];
        boolean readyToUse = false;
        try {
            try {
                if (!ready.await(INIT_TIMEOUT_MS, TimeUnit.MILLISECONDS))
                    throw new IOException("Android text-to-speech did not start. Open Android Settings → "
                            + "Text-to-speech and try again.");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Android text-to-speech was interrupted.", e);
            }
            if (failure.get() != null)
                throw new IOException(failure.get() + " Install a text-to-speech engine in Android Settings.");
            selectedVoice = chooseOfflineVoice(Language.locale(language));
            readyToUse = true;
        } finally {
            if (!readyToUse) shutdownQuietly();
        }
    }

    /**
     * Picks an installed, non-network voice matching the requested language, applies it with
     * {@link TextToSpeech#setVoice} and verifies that the engine accepted exactly that voice.
     */
    private android.speech.tts.Voice chooseOfflineVoice(Locale target) throws IOException {
        Set<android.speech.tts.Voice> all = null;
        // Some engines publish their voice list asynchronously just after init.
        for (int attempt = 0; attempt < 6; attempt++) {
            try {
                all = tts.getVoices();
            } catch (RuntimeException e) {
                all = null;
            }
            if (all != null && !all.isEmpty()) break;
            if (attempt == 5) break;
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (all == null || all.isEmpty()) throw new IOException(missingMessage(language));
        List<android.speech.tts.Voice> candidates = new ArrayList<>();
        for (android.speech.tts.Voice voice : all) {
            if (voice == null || !isUsable(voice, target)) continue;
            candidates.add(voice);
        }
        if (candidates.isEmpty()) throw new IOException(missingMessage(language));
        candidates.sort((a, b) -> {
            int byRegion = Boolean.compare(!regionMatches(a, target), !regionMatches(b, target));
            if (byRegion != 0) return byRegion;
            int byQuality = Integer.compare(b.getQuality(), a.getQuality());
            if (byQuality != 0) return byQuality;
            int byLatency = Integer.compare(a.getLatency(), b.getLatency());
            if (byLatency != 0) return byLatency;
            String aName = a.getName() == null ? "" : a.getName();
            String bName = b.getName() == null ? "" : b.getName();
            return aName.compareToIgnoreCase(bName);
        });
        // setVoice is authoritative. setLanguage first gives engines that only expose a default
        // voice a matching language before the explicit voice is applied.
        try {
            tts.setLanguage(target);
        } catch (RuntimeException ignored) {
            // The explicit setVoice below is verified independently.
        }
        for (android.speech.tts.Voice candidate : candidates) {
            int status;
            try {
                status = tts.setVoice(candidate);
            } catch (RuntimeException ignored) {
                continue;
            }
            if (status != TextToSpeech.SUCCESS) continue;
            android.speech.tts.Voice actual;
            try {
                actual = tts.getVoice();
            } catch (RuntimeException ignored) {
                continue;
            }
            if (actual == null || !sameVoice(actual, candidate) || !isUsable(actual, target)) continue;
            int available;
            try {
                Locale actualLocale = actual.getLocale();
                available = tts.isLanguageAvailable(actualLocale == null ? target : actualLocale);
            } catch (RuntimeException ignored) {
                continue;
            }
            if (available < TextToSpeech.LANG_AVAILABLE) continue;
            return actual;
        }
        throw new IOException(missingMessage(language));
    }

    private static boolean isUsable(android.speech.tts.Voice voice, Locale target) {
        Locale locale = voice.getLocale();
        if (locale == null || target.getLanguage() == null
                || !target.getLanguage().equals(locale.getLanguage())) return false;
        if (voice.isNetworkConnectionRequired()) return false;
        Set<String> features = voice.getFeatures();
        return features == null || !features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED);
    }

    private static boolean regionMatches(android.speech.tts.Voice voice, Locale target) {
        Locale locale = voice.getLocale();
        return locale != null && target.getCountry().equals(locale.getCountry())
                && target.getVariant().equals(locale.getVariant());
    }

    private static boolean sameVoice(android.speech.tts.Voice a, android.speech.tts.Voice b) {
        if (a.equals(b)) return true;
        return a.getName() != null && a.getName().equals(b.getName())
                && a.getLocale() != null && a.getLocale().equals(b.getLocale());
    }

    static String missingMessage(String language) {
        return "No installed offline " + Language.label(language) + " voice is available for Android "
                + "text-to-speech. Install a " + Language.label(language) + " voice in Android Settings → "
                + "Text-to-speech, then try again.";
    }

    @Override public String modelId() {
        return Language.systemModelId(language);
    }

    @Override public int sampleRate() {
        return SAMPLE_RATE;
    }

    @Override public List<Voice> voices() {
        return Collections.singletonList(new Voice(Language.systemVoiceId(language),
                "Android TTS · " + Language.label(language),
                "Installed offline voice · " + selectedVoice.getName(), modelId()));
    }

    String language() {
        return language;
    }

    @Override public float[] speak(String text, String voiceId, BooleanSupplier cancelled) throws IOException {
        if (voiceId != null && !voiceId.isEmpty()
                && !Language.systemVoiceId(language).equals(voiceId))
            throw new IOException("Voice not installed: " + voiceId);
        if (text == null) text = "";
        if (text.trim().isEmpty()) return new float[0];
        if (closed.get()) throw new IOException("The system voice was closed.");
        throwIfCancelled(cancelled);
        if (text.length() > TextToSpeech.getMaxSpeechInputLength())
            throw new IOException("This text is too long for the installed Android text-to-speech voice.");
        synchronized (synthLock) {
            if (closed.get()) throw new IOException("The system voice was closed.");
            throwIfCancelled(cancelled);
            ensureSelectedVoice();
            IOException first = null;
            // Preferred path: synthesize to /dev/null while collecting raw PCM in memory.
            try {
                Capture capture = capture(text, cancelled,
                        Build.VERSION.SDK_INT >= 30 ? MODE_DESCRIPTOR : MODE_NULL_FILE);
                if (capture.samples.length > 0) return capture.samples;
            } catch (CancellationException e) {
                throw e;
            } catch (IOException e) {
                first = e;
            }
            if (closed.get()) throw new CancellationException();
            throwIfCancelled(cancelled);
            // Last-resort fallback for engines that reject /dev/null. Volume 0 keeps the call
            // inaudible; onAudioAvailable still supplies the PCM for the live stream.
            try {
                Capture fallback = capture(text, cancelled, MODE_SPEAK_MUTED);
                if (fallback.samples.length > 0) return fallback.samples;
                throw new IOException("The installed " + Language.label(language)
                        + " voice produced no audio. Try another voice in Android Settings.");
            } catch (CancellationException e) {
                throw e;
            } catch (IOException e) {
                if (first != null && first.getMessage() != null)
                    throw new IOException(first.getMessage(), e);
                throw e;
            }
        }
    }

    /** Verifies that the engine is still using the installed offline voice chosen at startup. */
    private void ensureSelectedVoice() throws IOException {
        try {
            android.speech.tts.Voice current = tts.getVoice();
            if (current != null && sameVoice(current, selectedVoice)
                    && isUsable(current, Language.locale(language))) return;
            if (tts.setVoice(selectedVoice) != TextToSpeech.SUCCESS)
                throw new IOException(missingMessage(language));
            android.speech.tts.Voice applied = tts.getVoice();
            if (applied == null || !sameVoice(applied, selectedVoice)
                    || !isUsable(applied, Language.locale(language)))
                throw new IOException(missingMessage(language));
        } catch (RuntimeException e) {
            throw new IOException(missingMessage(language), e);
        }
    }

    /**
     * Runs one synthesis request and collects its raw PCM. No file other than {@code /dev/null}
     * is ever opened. The listener is installed before the request and cleared after its terminal
     * callback, and every callback is filtered by this request's unique utterance id so concurrent
     * engine events cannot corrupt the capture.
     */
    private Capture capture(String text, BooleanSupplier cancelled, int mode) throws IOException {
        final String id = "readit-" + System.nanoTime() + "-" + (int) (Math.random() * 1_000_000);
        final Recorder recorder = new Recorder(id, language);
        UtteranceProgressListener listener = new UtteranceProgressListener() {
            @Override public void onStart(String utteranceId) { }

            @Override public void onBeginSynthesis(String utteranceId, int sampleRateInHz,
                                                   int audioFormat, int channelCount) {
                recorder.begin(utteranceId, sampleRateInHz, audioFormat, channelCount);
            }

            @Override public void onAudioAvailable(String utteranceId, byte[] audio) {
                recorder.audio(utteranceId, audio);
            }

            @Override public void onDone(String utteranceId) {
                recorder.done(utteranceId, false);
            }

            @Override public void onStop(String utteranceId, boolean interrupted) {
                recorder.done(utteranceId, true);
            }

            @Override public void onError(String utteranceId) {
                recorder.error(utteranceId, 0);
            }

            @Override public void onError(String utteranceId, int errorCode) {
                recorder.error(utteranceId, errorCode);
            }
        };
        try {
            if (tts.setOnUtteranceProgressListener(listener) != TextToSpeech.SUCCESS)
                throw new IOException("The Android text-to-speech engine did not accept a listener.");
        } catch (RuntimeException e) {
            throw new IOException("The Android text-to-speech engine is unavailable.", e);
        }

        Bundle params = new Bundle();
        ParcelFileDescriptor descriptor = null;
        int status;
        try {
            if (mode == MODE_SPEAK_MUTED) {
                params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 0f);
                status = tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, id);
            } else if (mode == MODE_DESCRIPTOR) {
                descriptor = ParcelFileDescriptor.open(new File("/dev/null"),
                        ParcelFileDescriptor.MODE_WRITE_ONLY);
                status = Api30.synthesize(tts, text, params, descriptor, id);
            } else {
                status = tts.synthesizeToFile(text, params, new File("/dev/null"), id);
            }
        } catch (IOException e) {
            closeQuietly(descriptor);
            throw new IOException("Cannot open the Android text-to-speech output.", e);
        } catch (RuntimeException e) {
            closeQuietly(descriptor);
            throw new IOException("The installed " + Language.label(language)
                    + " voice is busy or unavailable. Try again.", e);
        }
        if (status != TextToSpeech.SUCCESS) {
            closeQuietly(descriptor);
            throw new IOException("The installed " + Language.label(language)
                    + " voice is busy or unavailable. Try again, or install another voice in "
                    + "Android Settings.");
        }

        long budget = Math.max(15_000L, Math.min(60_000L, 5_000L + text.length() * 180L));
        long deadline = System.currentTimeMillis() + budget;
        try {
            while (!recorder.finished.await(WAIT_SLICE_MS, TimeUnit.MILLISECONDS)) {
                if (closed.get()) {
                    stop();
                    throw new CancellationException();
                }
                if (isCancelled(cancelled)) {
                    stop();
                    throw new CancellationException();
                }
                if (System.currentTimeMillis() > deadline) {
                    stop();
                    throw new IOException("The " + Language.label(language) + " voice timed out.");
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            stop();
            throw new IOException("System narration was interrupted.", e);
        } finally {
            closeQuietly(descriptor);
            try {
                tts.setOnUtteranceProgressListener(null);
            } catch (RuntimeException ignored) {
                // The engine is tearing down; there is nothing left to clear.
            }
        }

        if (closed.get()) throw new CancellationException();
        if (isCancelled(cancelled)) {
            stop();
            throw new CancellationException();
        }
        String problem = recorder.problem;
        if (problem != null) throw new IOException(problem);
        if (recorder.stopped) throw new IOException("The " + Language.label(language)
                + " voice stopped before it produced audio. Try again.");
        if (recorder.overflow)
            throw new IOException("The " + Language.label(language)
                    + " voice produced too much audio for one sentence.");
        byte[] raw = recorder.bytes();
        if (raw.length == 0) return new Capture(new float[0]);
        float[] mono = decode(raw, recorder.encoding, recorder.channels);
        return new Capture(finish(mono, recorder.sampleRate));
    }

    private void stop() {
        try {
            tts.stop();
        } catch (RuntimeException ignored) {
            // The engine may already be shutting down.
        }
    }

    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        shutdownQuietly();
    }

    private void shutdownQuietly() {
        synchronized (shutdownLock) {
            if (shutDown) return;
            shutDown = true;
        }
        stop();
        try {
            tts.shutdown();
        } catch (RuntimeException ignored) {
            // Already shut down.
        }
    }

    private static void closeQuietly(ParcelFileDescriptor descriptor) {
        if (descriptor == null) return;
        try {
            descriptor.close();
        } catch (IOException ignored) {
            // Nothing else to release.
        }
    }

    private static float[] decode(byte[] raw, int encoding, int channels) {
        int offset = wavDataOffset(raw);
        int bytesPerSample = bytesPerSample(encoding);
        int channelCount = Math.max(1, Math.min(8, channels));
        int frameBytes = bytesPerSample * channelCount;
        if (raw.length - offset < frameBytes) return new float[0];
        int frames = (raw.length - offset) / frameBytes;
        float[] mono = new float[frames];
        for (int frame = 0; frame < frames; frame++) {
            int at = offset + frame * frameBytes;
            float sum = 0f;
            for (int channel = 0; channel < channelCount; channel++)
                sum += sample(raw, at + channel * bytesPerSample, encoding);
            mono[frame] = sum / channelCount;
        }
        return mono;
    }

    private static int bytesPerSample(int encoding) {
        switch (encoding) {
            case AudioFormat.ENCODING_PCM_8BIT: return 1;
            case AudioFormat.ENCODING_PCM_24BIT_PACKED: return 3;
            case AudioFormat.ENCODING_PCM_32BIT:
            case AudioFormat.ENCODING_PCM_FLOAT: return 4;
            default: return 2;
        }
    }

    private static float sample(byte[] raw, int at, int encoding) {
        switch (encoding) {
            case AudioFormat.ENCODING_PCM_8BIT:
                return ((raw[at] & 0xff) - 128) / 128f;
            case AudioFormat.ENCODING_PCM_FLOAT:
                return Float.intBitsToFloat(littleEndianInt(raw, at));
            case AudioFormat.ENCODING_PCM_24BIT_PACKED: {
                int value = (raw[at] & 0xff) | ((raw[at + 1] & 0xff) << 8)
                        | ((raw[at + 2] & 0xff) << 16);
                if ((value & 0x800000) != 0) value |= 0xff000000;
                return value / 8388608f;
            }
            case AudioFormat.ENCODING_PCM_32BIT:
                return littleEndianInt(raw, at) / 2147483648f;
            default:
                return (short) ((raw[at] & 0xff) | ((raw[at + 1] & 0xff) << 8)) / 32768f;
        }
    }

    private static int littleEndianInt(byte[] raw, int at) {
        return (raw[at] & 0xff) | ((raw[at + 1] & 0xff) << 8)
                | ((raw[at + 2] & 0xff) << 16) | ((raw[at + 3] & 0xff) << 24);
    }

    /** Skips a WAV container if an engine unexpectedly returns one; raw PCM returns 0. */
    private static int wavDataOffset(byte[] raw) {
        if (raw.length < 12 || raw[0] != 'R' || raw[1] != 'I' || raw[2] != 'F' || raw[3] != 'F'
                || raw[8] != 'W' || raw[9] != 'A' || raw[10] != 'V' || raw[11] != 'E') return 0;
        int at = 12;
        while (at + 8 <= raw.length) {
            if (raw[at] == 'd' && raw[at + 1] == 'a' && raw[at + 2] == 't' && raw[at + 3] == 'a')
                return Math.min(raw.length, at + 8);
            long size = littleEndianInt(raw, at + 4) & 0xffffffffL;
            long next = at + 8L + size + (size & 1L);
            if (next <= at || next > raw.length) break;
            at = (int) next;
        }
        return raw.length;
    }

    private static float[] finish(float[] mono, int rate) {
        int sampleRate = rate > 0 ? rate : SAMPLE_RATE;
        int first = 0;
        while (first < mono.length && Math.abs(mono[first]) < SILENCE) first++;
        int last = mono.length;
        while (last > first && Math.abs(mono[last - 1]) < SILENCE) last--;
        if (last - first < 64) return new float[0];
        first = Math.max(0, first - sampleRate / 100);
        last = Math.min(mono.length, last + sampleRate / 100);
        int length = sampleRate == SAMPLE_RATE ? last - first
                : Math.max(1, (int) Math.round((last - first) * (double) SAMPLE_RATE / sampleRate));
        float[] out = new float[length];
        if (sampleRate == SAMPLE_RATE) {
            for (int i = 0; i < length; i++) out[i] = clamp(mono[first + i]);
            return out;
        }
        double step = (last - first - 1) / (double) Math.max(1, length - 1);
        for (int i = 0; i < length; i++) {
            double at = first + i * step;
            int index = (int) Math.floor(at);
            double fraction = at - index;
            float a = clamp(mono[Math.min(mono.length - 1, index)]);
            float b = clamp(mono[Math.min(mono.length - 1, index + 1)]);
            out[i] = (float) (a + (b - a) * fraction);
        }
        return out;
    }

    private static float clamp(float value) {
        return Math.max(-1f, Math.min(1f, value));
    }

    private static boolean isCancelled(BooleanSupplier cancelled) {
        return cancelled != null && cancelled.getAsBoolean();
    }

    private static void throwIfCancelled(BooleanSupplier cancelled) {
        if (isCancelled(cancelled)) throw new CancellationException();
    }

    /** Keeps the API 30 declaration off the API 29 verification path. */
    private static final class Api30 {
        static int synthesize(TextToSpeech tts, String text, Bundle params,
                              ParcelFileDescriptor descriptor, String utteranceId) {
            return tts.synthesizeToFile(text, params, descriptor, utteranceId);
        }
    }

    private static final class Capture {
        final float[] samples;

        Capture(float[] samples) {
            this.samples = samples;
        }
    }

    /** State shared with the binder callbacks for exactly one utterance. */
    private static final class Recorder {
        final String id;
        final String language;
        final CountDownLatch finished = new CountDownLatch(1);
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        volatile int sampleRate = SAMPLE_RATE;
        volatile int encoding = AudioFormat.ENCODING_PCM_16BIT;
        volatile int channels = 1;
        volatile String problem;
        volatile boolean overflow;
        volatile boolean stopped;

        Recorder(String id, String language) {
            this.id = id;
            this.language = language;
        }

        synchronized void begin(String utteranceId, int rate, int format, int channelCount) {
            if (!id.equals(utteranceId)) return;
            if (rate > 0) sampleRate = rate;
            encoding = format;
            if (channelCount > 0) channels = Math.min(8, channelCount);
        }

        void audio(String utteranceId, byte[] audio) {
            if (!id.equals(utteranceId)) return;
            if (audio == null || audio.length == 0) return;
            synchronized (this) {
                if (overflow) return;
                if (buffer.size() + audio.length > MAX_CAPTURE_BYTES) {
                    overflow = true;
                    return;
                }
                buffer.write(audio, 0, audio.length);
            }
        }

        void done(String utteranceId, boolean wasStopped) {
            if (!id.equals(utteranceId)) return;
            if (wasStopped) stopped = true;
            finished.countDown();
        }

        void error(String utteranceId, int code) {
            if (!id.equals(utteranceId)) return;
            if (problem == null) problem = errorMessage(code);
            finished.countDown();
        }

        synchronized byte[] bytes() {
            return buffer.toByteArray();
        }

        private String errorMessage(int code) {
            String label = Language.label(language);
            switch (code) {
                case TextToSpeech.ERROR_NETWORK:
                case TextToSpeech.ERROR_NETWORK_TIMEOUT:
                    return "The Android voice tried to use the network, but offline narration never "
                            + "does. Install an offline " + label + " voice in Android Settings.";
                case TextToSpeech.ERROR_NOT_INSTALLED_YET:
                case TextToSpeech.ERROR_SERVICE:
                    return "The installed " + label + " voice is not ready. Open Android Settings → "
                            + "Text-to-speech and try again.";
                case TextToSpeech.ERROR_OUTPUT:
                    return "The installed " + label + " voice could not produce audio.";
                case TextToSpeech.ERROR_SYNTHESIS:
                case TextToSpeech.ERROR_INVALID_REQUEST:
                case 0:
                    return "The installed " + label + " voice could not read this text.";
                default:
                    return "The installed " + label + " voice failed (" + code
                            + "). Try another voice in Android Settings.";
            }
        }
    }
}
