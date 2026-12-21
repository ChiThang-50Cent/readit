package vn.readit;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.PlaybackParams;
import android.os.SystemClock;
import android.util.Log;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.concurrent.CancellationException;

/**
 * Bounded live-narration pipeline. The narrator thread produces PCM and calls
 * {@link #offer(Chunk)}; one writer thread owns a continuous {@link AudioTrack} in stream mode and
 * consumes the queue, so sentences are joined without reopening the output or sleeping between
 * them. Queueing is bounded by both seconds of audio (dynamic lookahead) and a hard byte cap.
 *
 * <p>The writer also maps the playback head back to the sentence being heard, which keeps the
 * reader highlight and the saved position tied to audible audio rather than to what was produced.
 */
final class SpeechStream {
    private static final String TAG = "ReadItLive";
    static final int MIN_LOOKAHEAD_MS = 10_000;
    static final int MAX_LOOKAHEAD_MS = 30_000;
    static final int HARD_CAP_BYTES = 12 * 1024 * 1024;
    private static final int TRACK_BUFFER_MS = 600;
    private static final int START_BUFFER_MS = 1100;
    private static final int WRITE_SLICE_MS = 90;
    private static final long NOTIFY_MS = 90;

    static final class Chunk {
        final short[] pcm;
        final int sampleRate;
        final int passageIndex;
        final int sentenceIndex;
        final int startOffsetMs;
        final long passageStartMs;
        final Reading.View view;

        Chunk(short[] pcm, int sampleRate, int passageIndex, int sentenceIndex,
              int startOffsetMs, Reading.View view) {
            this(pcm, sampleRate, passageIndex, sentenceIndex, startOffsetMs, view, startOffsetMs);
        }

        Chunk(short[] pcm, int sampleRate, int passageIndex, int sentenceIndex,
              int startOffsetMs, Reading.View view, long passageStartMs) {
            this.pcm = pcm;
            this.sampleRate = sampleRate;
            this.passageIndex = passageIndex;
            this.sentenceIndex = sentenceIndex;
            this.startOffsetMs = startOffsetMs;
            this.passageStartMs = passageStartMs;
            this.view = view;
        }

        int bytes() { return pcm.length * 2; }

        int durationMs() { return (int) ((long) pcm.length * 1000 / sampleRate); }
    }

    interface Listener {
        void onPosition(int passageIndex, int sentenceIndex, long sentenceOffsetMs, long passageMs,
                        Reading.View view);
        void onError(Exception e);
    }

    private static final class Span {
        final int passageIndex, sentenceIndex;
        final long startFrame, frames, startOffsetMs, passageStartMs;
        final Reading.View view;

        Span(Chunk chunk, long startFrame, long passageStartMs) {
            this.passageIndex = chunk.passageIndex;
            this.sentenceIndex = chunk.sentenceIndex;
            this.frames = chunk.pcm.length;
            this.startFrame = startFrame;
            this.startOffsetMs = chunk.startOffsetMs;
            this.passageStartMs = passageStartMs;
            this.view = chunk.view;
        }
    }

    private final AudioAttributes attributes;
    private final int sampleRate;
    private final Listener listener;
    private final Object lock = new Object();
    private final ArrayDeque<Chunk> queue = new ArrayDeque<>();

    private long queuedBytes, queuedMs;
    private int lookaheadMs = 12_000;
    private volatile float speed = 1f;
    private volatile float volume = 1f;
    private volatile boolean paused, ended, closed, drained, cancelled;
    private AudioTrack track;
    private Thread writer;
    private int underruns;
    private volatile long framesWritten;
    private volatile boolean audioStarted;
    private volatile boolean failed;
    private boolean startRequested;
    private int highestAudioPassage = -1;
    private int audiblePassage = -1;
    private boolean released;
    private int lastReportedUnderruns;
    private float appliedSpeed = 1f;

    SpeechStream(AudioAttributes attributes, int sampleRate, float speed, float volume, Listener listener) {
        this.attributes = attributes;
        this.sampleRate = sampleRate;
        this.speed = speed;
        this.volume = volume;
        this.listener = listener;
    }

    void start() {
        writer = new Thread(this::runWriter, "readit-audio");
        writer.setDaemon(true);
        writer.start();
    }

    /** Blocks while the queue is full or playback is paused. Null/empty PCM is ignored. */
    void offer(Chunk chunk) {
        synchronized (lock) {
            if (closed) throw new CancellationException();
            if (chunk == null || chunk.pcm == null || chunk.pcm.length == 0) return;
            while (!closed) {
                boolean pausedNow = paused;
                boolean overTime = queuedMs > 0 && queuedMs >= lookaheadMs;
                boolean overBytes = queuedBytes > 0 && queuedBytes + chunk.bytes() > HARD_CAP_BYTES;
                if (!pausedNow && !overTime && !overBytes) break;
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new CancellationException();
                }
            }
            if (closed) throw new CancellationException();
            queue.addLast(chunk);
            queuedBytes += chunk.bytes();
            queuedMs += chunk.durationMs();
            if (chunk.passageIndex > highestAudioPassage) highestAudioPassage = chunk.passageIndex;
            lock.notifyAll();
        }
    }

    /**
     * Opens the startup prebuffer early. Called by the producer once it needs to wait for playback
     * progress: waiting for {@link #START_BUFFER_MS} of queued audio while the producer itself is
     * gated on that same progress would deadlock for short passages.
     */
    void allowEarlyStart() {
        synchronized (lock) {
            startRequested = true;
            lock.notifyAll();
        }
    }

    /** True once the writer may leave its startup prebuffer wait. */
    boolean startupReady() {
        synchronized (lock) {
            return audioStarted || ended || startRequested || queuedMs >= START_BUFFER_MS;
        }
    }

    /** True when a non-empty chunk has been offered for this passage or a later one. */
    boolean hasAudioFor(int passageIndex) {
        synchronized (lock) {
            return passageIndex <= highestAudioPassage;
        }
    }

    void markEnded() {
        synchronized (lock) {
            ended = true;
            lock.notifyAll();
        }
    }

    /** Producer-side wait: true when every queued sample has actually been heard. */
    boolean awaitDrained() {
        synchronized (lock) {
            while (!cancelled && !drained) {
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            return !cancelled && !failed && drained;
        }
    }

    void pause() {
        synchronized (lock) {
            paused = true;
            AudioTrack current = track;
            if (current != null) {
                try {
                    current.pause();
                } catch (IllegalStateException ignored) {
                    // The writer is already tearing the track down.
                }
            }
            lock.notifyAll();
        }
    }

    void resume() {
        synchronized (lock) {
            paused = false;
            AudioTrack current = track;
            if (current != null && !closed && (audioStarted || framesWritten > 0)) {
                try {
                    applySpeedLocked(current, speed);
                    current.play();
                    audioStarted = true;
                } catch (RuntimeException ignored) {
                    // The writer will start playback once the track is ready.
                }
            }
            lock.notifyAll();
        }
    }

    void setSpeed(float value) {
        if (!Float.isFinite(value) || value <= 0f) return;
        synchronized (lock) {
            speed = value;
            AudioTrack current = track;
            if (current != null && !paused && !closed) {
                try {
                    applySpeedLocked(current, value);
                } catch (RuntimeException ignored) {
                    // Some devices reject an immediate change; the writer retries when it plays.
                }
            }
            lock.notifyAll();
        }
    }

    void setVolume(float value) {
        if (!Float.isFinite(value)) return;
        float clamped = Math.max(0f, Math.min(1f, value));
        synchronized (lock) {
            volume = clamped;
            AudioTrack current = track;
            if (current != null && !closed) {
                try {
                    current.setVolume(clamped);
                } catch (RuntimeException ignored) {
                    // The writer applies the stored volume when it creates the track.
                }
            }
        }
    }

    private void applySpeedLocked(AudioTrack current, float value) {
        if (Math.abs(value - appliedSpeed) <= 0.001f) return;
        current.setPlaybackParams(new PlaybackParams().setSpeed(value));
        appliedSpeed = value;
    }

    int bufferedMs() {
        synchronized (lock) {
            return (int) queuedMs;
        }
    }

    // Between sentences only: never park a decoder holding the engine lock.
    void awaitRefill(long reserveMs, boolean warm) {
        synchronized (lock) {
            while (!closed && (paused || (audioStarted &&
                    queuedMs > (reserveMs + (warm ? 2000 : 5000)) * speed))) {
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new CancellationException();
                }
            }
            if (closed) throw new CancellationException();
        }
    }

    void setLookaheadMs(int value) {
        synchronized (lock) {
            lookaheadMs = Math.max(MIN_LOOKAHEAD_MS, Math.min(MAX_LOOKAHEAD_MS, value));
            lock.notifyAll();
        }
    }

    void awaitPassage(int passage) {
        synchronized (lock) {
            while (!closed && audiblePassage < passage) {
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new CancellationException();
                }
            }
            if (closed) throw new CancellationException();
        }
    }

    boolean isClosed() {
        synchronized (lock) {
            return closed;
        }
    }

    int underruns() {
        synchronized (lock) {
            return underruns;
        }
    }

    /** True once every written content frame has played or the playback head stalled. */
    static boolean audioDrained(long head, long framesWritten, long idleMs) {
        return head >= framesWritten || idleMs > 2000;
    }

    /** Stops and releases the track. Safe to call from the UI thread; waits briefly for the writer. */
    void close() {
        Thread currentWriter;
        synchronized (lock) {
            if (closed) return;
            closed = true;
            cancelled = true;
            paused = false;
            AudioTrack current = track;
            if (current != null) {
                try {
                    current.pause();
                    current.flush();
                } catch (IllegalStateException ignored) {
                    // Already stopped.
                }
            }
            currentWriter = writer;
            lock.notifyAll();
        }
        if (currentWriter != null && currentWriter != Thread.currentThread()) {
            try {
                currentWriter.join(800);
                if (currentWriter.isAlive()) {
                    currentWriter.interrupt();
                    currentWriter.join(300);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        synchronized (lock) {
            queue.clear();
            queuedBytes = 0;
            queuedMs = 0;
            drained = true;
            AudioTrack current = track;
            track = null;
            if (current != null && !released) {
                released = true;
                releaseTrack(current);
            }
            lock.notifyAll();
        }
    }

    private void runWriter() {
        AudioTrack created = null;
        try {
            int minimum = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            int bytes = Math.max(minimum > 0 ? minimum * 2 : 0, sampleRate * 2 * TRACK_BUFFER_MS / 1000);
            bytes = Math.max(4096, (bytes / 2) * 2);
            created = new AudioTrack.Builder().setAudioAttributes(attributes)
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_POWER_SAVING)
                    .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(bytes).build();
            if (android.os.Build.VERSION.SDK_INT >= 31)
                created.setStartThresholdInFrames(Math.min(created.getBufferSizeInFrames(), sampleRate / 20));
            float initialSpeed = speed;
            float initialVolume = volume;
            created.setVolume(initialVolume);
            if (Math.abs(initialSpeed - 1f) > 0.001f)
                created.setPlaybackParams(new PlaybackParams().setSpeed(initialSpeed));
            synchronized (lock) {
                if (closed) return;
                appliedSpeed = initialSpeed;
                track = created;
                created.setVolume(volume);
                applySpeedLocked(created, speed);
            }
            Log.i(TAG, "audio track ready rate=" + sampleRate + " bufferMs="
                    + (bytes / 2 * 1000 / sampleRate));

            ArrayDeque<Span> spans = new ArrayDeque<>();
            Chunk current = null;
            int offset = 0;
            int passageSpan = Integer.MIN_VALUE;
            long passageAccumMs = 0;
            long lastNotify = 0;
            int lastSentence = -1, lastPassage = -1;
            int slice = Math.max(256, sampleRate * WRITE_SLICE_MS / 1000);
            short[] guard = new short[Math.max(512, sampleRate / 10)];
            long lastHead = -1, lastProgressAt = SystemClock.elapsedRealtime();
            boolean wasFinishing = false;

            while (true) {
                boolean finishing;
                boolean finishNow = false;
                boolean wokeWhileWaiting = false;
                synchronized (lock) {
                    while (!closed && (paused
                            || (current == null && queue.isEmpty() && spans.isEmpty() && !ended)
                            || (current == null && spans.isEmpty() && !ended && !startupReady()))) {
                        wokeWhileWaiting = true;
                        lock.wait();
                    }
                    if (closed) break;
                    if (current == null) {
                        current = queue.pollFirst();
                        if (current != null) {
                            queuedBytes -= current.bytes();
                            queuedMs -= current.durationMs();
                            lock.notifyAll();
                            offset = 0;
                            if (passageSpan != current.passageIndex) {
                                passageSpan = current.passageIndex;
                                passageAccumMs = current.passageStartMs;
                            }
                            spans.addLast(new Span(current, framesWritten, passageAccumMs));
                            passageAccumMs += current.durationMs();
                        }
                    }
                    finishing = current == null && ended;
                }
                if (closed) break;
                if (wokeWhileWaiting) {
                    lastProgressAt = SystemClock.elapsedRealtime();
                    lastHead = head(created);
                }
                if (finishing && !wasFinishing) {
                    lastProgressAt = SystemClock.elapsedRealtime();
                    lastHead = head(created);
                }
                wasFinishing = finishing;

                if (finishing) {
                    long head = head(created);
                    long now = SystemClock.elapsedRealtime();
                    if (head != lastHead) {
                        lastHead = head;
                        lastProgressAt = now;
                    }
                    if (audioDrained(head, framesWritten, now - lastProgressAt)) {
                        try {
                            created.pause();
                        } catch (IllegalStateException ignored) {
                            // Already stopped.
                        }
                        finishNow = true;
                    } else {
                        // Keep the sink fed with silent guard frames while the final content plays.
                        // Without this the track starves after the last sample while we wait for
                        // the head to catch up, producing one trailing underrun right before close. The guard is never
                        // counted in framesWritten, so the stream still ends at the last content frame.
                        int fed = created.write(guard, 0, Math.min(guard.length, slice),
                                AudioTrack.WRITE_BLOCKING);
                        if (fed < 0) {
                            if (!isClosed()) throw new IOException("AudioTrack write failed: " + fed);
                            break;
                        } else if (fed == 0) {
                            if (isClosed()) break;
                            synchronized (lock) {
                                if (!closed && !paused) lock.wait(5);
                            }
                        }
                    }
                } else if (current != null) {
                    int want = Math.min(current.pcm.length - offset, slice);
                    if (want > 0) {
                        int wrote = created.write(current.pcm, offset, want, AudioTrack.WRITE_BLOCKING);
                        if (wrote > 0) {
                            offset += wrote;
                            framesWritten += wrote;
                            if (offset >= current.pcm.length) current = null;
                            if (!audioStarted) {
                                synchronized (lock) {
                                    if (closed) throw new CancellationException();
                                    if (!paused && !audioStarted) {
                                        try {
                                            applySpeedLocked(created, speed);
                                        } catch (RuntimeException ignored) {
                                            // Keep the initial speed if this device rejects the change.
                                        }
                                        created.play();
                                        audioStarted = true;
                                    }
                                }
                            }
                        } else if (wrote < 0) {
                            if (!isClosed()) throw new IOException("AudioTrack write failed: " + wrote);
                            break;
                        } else if (isClosed()) {
                            break;
                        } else {
                            // A zero-length return while the track is still open: wait briefly so a
                            // sticky state cannot spin, and let close/pause wake us.
                            synchronized (lock) {
                                if (!closed && !paused) lock.wait(5);
                            }
                        }
                    }
                } else {
                    // The buffered tail is still playing while the producer prepares the next chunk.
                    synchronized (lock) {
                        if (!closed && !paused && current == null && queue.isEmpty() && !ended)
                            lock.wait(15);
                    }
                }

                int nowUnderruns = created.getUnderrunCount();
                if (nowUnderruns > lastReportedUnderruns) {
                    lastReportedUnderruns = nowUnderruns;
                    underruns = nowUnderruns;
                    Span span = spans.peekFirst();
                    if (!paused) Log.w(TAG, "underrun #" + nowUnderruns + " at passage="
                            + (span == null ? "?" : span.passageIndex) + " sentence="
                            + (span == null ? "?" : span.sentenceIndex));
                }

                long head = head(created);
                Span completed = null;
                while (!spans.isEmpty() && head >= spans.peekFirst().startFrame + spans.peekFirst().frames)
                    completed = spans.removeFirst();
                Span span = spans.isEmpty() ? completed : spans.peekFirst();
                if (span != null) {
                    long elapsed = Math.min(span.frames, Math.max(0, head - span.startFrame));
                    long sentenceMs = span.startOffsetMs + elapsed * 1000 / sampleRate;
                    long passageMs = span.passageStartMs + elapsed * 1000 / sampleRate;
                    long now = SystemClock.elapsedRealtime();
                    if (completed != null || span.sentenceIndex != lastSentence
                            || span.passageIndex != lastPassage || now - lastNotify >= NOTIFY_MS) {
                        lastSentence = span.sentenceIndex;
                        lastPassage = span.passageIndex;
                        lastNotify = now;
                        listener.onPosition(span.passageIndex, span.sentenceIndex, sentenceMs, passageMs,
                                span.view);
                        if (span.passageIndex != audiblePassage) {
                            synchronized (lock) {
                                audiblePassage = span.passageIndex;
                                lock.notifyAll();
                            }
                        }
                    }
                }
                if (finishNow) {
                    synchronized (lock) {
                        drained = true;
                        lock.notifyAll();
                    }
                    break;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            boolean report;
            synchronized (lock) {
                report = !closed;
                failed = true;
            }
            if (report) listener.onError(new IOException("Cannot play narration audio.", e));
        } finally {
            synchronized (lock) {
                track = null;
                closed = true;
                drained = true;
                queue.clear();
                queuedBytes = 0;
                queuedMs = 0;
                if (!released) {
                    released = true;
                    if (created != null) {
                        try {
                            int finalCount = created.getUnderrunCount();
                            if (finalCount > lastReportedUnderruns) {
                                lastReportedUnderruns = finalCount;
                                underruns = finalCount;
                                Log.w(TAG, "underrun #" + finalCount + " before close");
                            }
                        } catch (RuntimeException ignored) {
                            // The track may already be dead; keep the last observed count.
                        }
                        releaseTrack(created);
                    }
                }
                lock.notifyAll();
            }
            Log.i(TAG, "stream closed frames=" + framesWritten + " underruns=" + underruns);
        }
    }

    private static void releaseTrack(AudioTrack track) {
        try {
            track.pause();
            track.flush();
        } catch (IllegalStateException ignored) {
            // Already stopped.
        }
        track.release();
    }

    private static long head(AudioTrack track) {
        return Integer.toUnsignedLong(track.getPlaybackHeadPosition());
    }
}
