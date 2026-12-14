package vn.readit;

import android.content.Context;

import vn.readit.Library.BookRow;
import vn.readit.Library.ChapterRow;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.function.BooleanSupplier;

/**
 * Sentence-level audio cache. Files are finalized under {@code filesDir/audio/} with a
 * temporary write + atomic rename, and only then committed to the database.
 */
final class AudioStore {
    static final class Segment {
        final int sentenceIndex;
        final String text;
        final File file;
        final int durationMs;
        final int sampleRate;

        Segment(int sentenceIndex, String text, File file, int durationMs, int sampleRate) {
            this.sentenceIndex = sentenceIndex;
            this.text = text;
            this.file = file;
            this.durationMs = durationMs;
            this.sampleRate = sampleRate;
        }
    }

    private final Library library;
    private final File root;
    private final Map<String, CompletableFuture<Segment>> inFlight = new ConcurrentHashMap<>();

    AudioStore(Context context, Library library) {
        this.library = library;
        this.root = new File(context.getFilesDir(), "audio");
    }

    /** Existing segments for a passage if every sentence is already cached, else empty. */
    List<Segment> cachedSegments(BookRow book, ChapterRow chapter, int passageIndex, List<String> sentences,
                                 long translationRevision, long pronunciationRevision, String voiceId, String modelId) {
        List<String> texts = sentences == null ? Collections.emptyList() : sentences;
        List<Library.AudioRow> rows = library.passageAudio(chapter.id, passageIndex, translationRevision,
                pronunciationRevision, modelId, voiceId);
        if (rows.size() != texts.size()) return Collections.emptyList();
        List<Segment> result = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            Library.AudioRow row = rows.get(i);
            if (row.sentenceIndex != i) return Collections.emptyList();
            File file = library.audioFile(row.file);
            if (!file.isFile() || file.length() == 0) return Collections.emptyList();
            result.add(new Segment(i, texts.get(i), file, row.durationMs, sampleRateOf(file)));
        }
        return result;
    }

    int sampleRateOf(File file) {
        try {
            Wav.Info info = Wav.read(file);
            return info.sampleRate;
        } catch (IOException e) {
            return Nano.SAMPLE_RATE;
        }
    }

    Segment segment(BookRow book, ChapterRow chapter, int passageIndex, int sentenceIndex, String sentence,
                    long translationRevision, long pronunciationRevision, String voiceId, Engine engine,
                    BooleanSupplier cancelled) throws IOException {
        String key = chapter.id + ":" + passageIndex + ":" + sentenceIndex + ":" + translationRevision + ":"
                + pronunciationRevision + ":" + engine.modelId() + ":" + voiceId;
        Library.AudioRow row = library.audio(chapter.id, passageIndex, sentenceIndex, translationRevision,
                pronunciationRevision, engine.modelId(), voiceId);
        if (row != null) {
            File file = library.audioFile(row.file);
            if (file.isFile() && file.length() > 0)
                return new Segment(sentenceIndex, sentence, file, row.durationMs, sampleRateOf(file));
        }
        CompletableFuture<Segment> future = new CompletableFuture<>();
        CompletableFuture<Segment> running = inFlight.putIfAbsent(key, future);
        if (running != null) {
            try {
                return running.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Audio preparation was interrupted.", e);
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof IOException) throw (IOException) cause;
                throw new IOException("Audio preparation failed.", cause);
            }
        }
        try {
            Segment segment = generate(book, chapter, passageIndex, sentenceIndex, sentence, translationRevision,
                    pronunciationRevision, voiceId, engine, cancelled);
            future.complete(segment);
            return segment;
        } catch (Throwable e) {
            future.completeExceptionally(e);
            if (e instanceof IOException) throw (IOException) e;
            if (e instanceof RuntimeException) throw (RuntimeException) e;
            throw new IOException("Audio preparation failed.", e);
        } finally {
            inFlight.remove(key, future);
        }
    }

    private Segment generate(BookRow book, ChapterRow chapter, int passageIndex, int sentenceIndex, String sentence,
                             long translationRevision, long pronunciationRevision, String voiceId, Engine engine,
                             BooleanSupplier cancelled) throws IOException {
        if (cancelled != null && cancelled.getAsBoolean())
            throw new java.util.concurrent.CancellationException();
        String spoken = applyPronunciation(sentence, library.pronunciations(book.id));
        float[] samples = engine.speak(spoken, voiceId, cancelled);
        if (samples == null || samples.length == 0)
            throw new IOException("The narrator produced no audio for this sentence.");
        String hash = Passages.sha256(engine.modelId() + "|" + voiceId + "|" + translationRevision + "|"
                + pronunciationRevision).substring(0, 12);
        String relative = "audio/" + chapter.id + "/" + passageIndex + "-" + sentenceIndex + "-"
                + translationRevision + "-" + pronunciationRevision + "-" + hash + ".wav";
        File target = new File(root.getParentFile(), relative);
        File directory = target.getParentFile();
        if (!directory.mkdirs() && !directory.isDirectory()) throw new IOException("Cannot create audio storage");
        File temporary = new File(directory, target.getName() + ".tmp");
        try {
            Wav.write(temporary, samples, engine.sampleRate());
            try {
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomic) {
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            temporary.delete();
        }
        int duration = (int) Math.round(samples.length * 1000.0 / engine.sampleRate());
        Library.AudioRow row = new Library.AudioRow();
        row.chapterId = chapter.id;
        row.passageIndex = passageIndex;
        row.sentenceIndex = sentenceIndex;
        row.translationRevision = translationRevision;
        row.pronunciationRevision = pronunciationRevision;
        row.modelId = engine.modelId();
        row.voiceId = voiceId;
        row.file = relative;
        row.durationMs = duration;
        library.saveAudio(row);
        return new Segment(sentenceIndex, sentence, target, duration, engine.sampleRate());
    }

    static String applyPronunciation(String text, List<Library.Entry> entries) {
        if (entries.isEmpty()) return text;
        List<Library.Entry> sorted = new ArrayList<>(entries);
        sorted.sort(Comparator.comparingInt((Library.Entry entry) -> entry.source.length()).reversed());
        String result = text;
        for (Library.Entry entry : sorted) {
            if (entry.source.isEmpty() || entry.target.isEmpty()) continue;
            result = result.replace(entry.source, entry.target);
        }
        return result;
    }

    /** Removes every cached sentence file for a passage. */
    void invalidate(long chapterId, int passageIndex) {
        library.invalidateAudio(chapterId, passageIndex);
    }

    long sizeOfChapter(long chapterId) {
        File directory = new File(root, Long.toString(chapterId));
        return directorySize(directory);
    }

    private static long directorySize(File file) {
        if (!file.isDirectory()) return file.length();
        File[] children = file.listFiles();
        if (children == null) return 0;
        long total = 0;
        for (File child : children) total += directorySize(child);
        return total;
    }

    static String formatSize(long bytes) {
        if (bytes >= 1024L * 1024 * 1024) return String.format(Locale.ROOT, "%.1f GB", bytes / 1073741824.0);
        if (bytes >= 1024L * 1024) return String.format(Locale.ROOT, "%.0f MB", bytes / 1048576.0);
        return String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0);
    }
}
