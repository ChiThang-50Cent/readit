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

    private static final long UNCHANGED_PRONUNCIATION = Passages.revision("");

    /** Hash the actual pronunciation spelling for only the affected sentence. No files are purged. */
    static long pronunciationKey(String original, String spoken) {
        return original.equals(spoken) ? UNCHANGED_PRONUNCIATION
                : Passages.revision("sentence-pronunciation-v2:" + spoken);
    }

    int sampleRateOf(File file) {
        try {
            return Wav.sampleRate(file);
        } catch (IOException e) {
            return Nano.SAMPLE_RATE;
        }
    }

    /**
     * Existing finalized sentence audio, if any. Live narration uses this to reuse downloaded
     * audiobook segments without ever generating a WAV itself.
     */
    Segment existing(BookRow book, ChapterRow chapter, int passageIndex, int sentenceIndex, String sentence,
                     long translationRevision, long pronunciationRevision, String voiceId, String modelId) {
        Library.AudioRow row = library.audio(chapter.id, passageIndex, sentenceIndex, translationRevision,
                pronunciationRevision, modelId, voiceId);
        if (row == null) return null;
        File file = library.audioFile(row.file);
        if (!file.isFile() || file.length() <= 44) return null;
        try {
            return new Segment(sentenceIndex, sentence, file, row.durationMs, Wav.sampleRate(file));
        } catch (IOException e) {
            return null;
        }
    }

    Segment segment(BookRow book, ChapterRow chapter, int passageIndex, int sentenceIndex, String sentence, String spoken,
                    long translationRevision, long pronunciationRevision, String voiceId, Engine engine,
                    BooleanSupplier cancelled) throws IOException {
        return segment(book, chapter, passageIndex, sentenceIndex, sentence,
                new AutoForeignNames.Spoken(spoken, java.util.Collections.emptyMap()), translationRevision,
                pronunciationRevision, voiceId, engine, cancelled);
    }

    Segment segment(BookRow book, ChapterRow chapter, int passageIndex, int sentenceIndex, String sentence,
                    AutoForeignNames.Spoken spoken, long translationRevision, long pronunciationRevision,
                    String voiceId, Engine engine, BooleanSupplier cancelled) throws IOException {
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
            Segment segment = generate(book, chapter, passageIndex, sentenceIndex, sentence, spoken, translationRevision,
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

    private Segment generate(BookRow book, ChapterRow chapter, int passageIndex, int sentenceIndex, String sentence, AutoForeignNames.Spoken spoken,
                             long translationRevision, long pronunciationRevision, String voiceId, Engine engine,
                             BooleanSupplier cancelled) throws IOException {
        if (cancelled != null && cancelled.getAsBoolean())
            throw new java.util.concurrent.CancellationException();
        float[] samples = spoken.phones().isEmpty() ? engine.speak(spoken.text(), voiceId, cancelled)
                : engine.speakWithPhones(spoken.text(), spoken.phones(), voiceId, cancelled);
        if (samples == null || samples.length == 0)
            throw new IOException("The narrator produced no audio for this sentence.");
        if (cancelled != null && cancelled.getAsBoolean())
            throw new java.util.concurrent.CancellationException();
        if (library.chapter(chapter.id) == null)
            throw new java.util.concurrent.CancellationException();
        String hash = Passages.sha256(engine.modelId() + "|" + voiceId + "|" + translationRevision + "|"
                + pronunciationRevision).substring(0, 12);
        String relative = "audio/" + chapter.id + "/" + passageIndex + "-" + sentenceIndex + "-"
                + translationRevision + "-" + pronunciationRevision + "-" + hash + ".wav";
        File target = new File(root.getParentFile(), relative);
        File directory = target.getParentFile();
        if (!directory.mkdirs() && !directory.isDirectory()) throw new IOException("Cannot create audio storage");
        File temporary = new File(directory, target.getName() + ".tmp");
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
        boolean published = false;
        try {
            try {
                Wav.write(temporary, samples, engine.sampleRate());
            } catch (java.io.FileNotFoundException removed) {
                // invalidateAudio/deleteChapterAudio may have removed the chapter directory after
                // it was created above; recreate it once and retry.
                if (!directory.mkdirs() && !directory.isDirectory()) throw removed;
                Wav.write(temporary, samples, engine.sampleRate());
            }
            // The job may have been stopped or the book deleted while the temp file was written.
            if (cancelled != null && cancelled.getAsBoolean()
                    || library.chapter(chapter.id) == null)
                throw new java.util.concurrent.CancellationException();
            try {
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomic) {
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            published = true;
            if (cancelled != null && cancelled.getAsBoolean())
                throw new java.util.concurrent.CancellationException();
            if (!library.saveAudioIfChapterExists(row))
                throw new java.util.concurrent.CancellationException();
            return new Segment(sentenceIndex, sentence, target, duration, engine.sampleRate());
        } catch (java.util.concurrent.CancellationException e) {
            if (published) deletePublished(target);
            throw e;
        } catch (IOException | RuntimeException e) {
            if (published) deletePublished(target);
            throw e;
        } finally {
            temporary.delete();
        }
    }

    // Empty chapter directories are left in place: another producer may be about to write into
    // the same directory. Directories of deleted chapters are removed by deleteBook and by the
    // startup orphan sweep in Library.
    private static void deletePublished(File target) {
        if (target.isFile() && !target.delete()) target.deleteOnExit();
    }

    /** Removes every cached sentence file for a passage. */
    void invalidate(long chapterId, int passageIndex) {
        library.invalidateAudio(chapterId, passageIndex);
    }

    /** Removes only the rows for one translation language/profile revision. */
    void invalidate(long chapterId, int passageIndex, long translationRevision) {
        library.invalidateAudio(chapterId, passageIndex, translationRevision);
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
