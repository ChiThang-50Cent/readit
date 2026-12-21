package vn.readit;

import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Narration-length estimates shared by the shelf, details, reader and player. */
final class Durations {
    private static final Map<String, Long> CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<String, Long> POSITION_CACHE =
            Collections.synchronizedMap(new LinkedHashMap<String, Long>(16, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
                    return size() > 64;
                }
            });

    private Durations() {}

    /** Drops cached durations for a deleted or changed chapter. */
    static void invalidate(long chapterId) {
        String prefix = chapterId + ":";
        for (String key : CACHE.keySet())
            if (key.startsWith(prefix)) CACHE.remove(key);
        synchronized (POSITION_CACHE) {
            POSITION_CACHE.keySet().removeIf(key -> key.startsWith(prefix));
        }
    }

    static long estimate(String text) {
        return Math.max(700, text == null ? 0 : text.length() * 55L);
    }

    static long chapter(Library library, Library.ChapterRow chapter) {
        if (chapter == null) return 0;
        String key = chapterKey(chapter);
        Long cached = CACHE.get(key);
        if (cached != null) return cached;
        long total = 0;
        try {
            total = textDuration(library.chapterText(chapter));
        } catch (IOException | RuntimeException ignored) {
            total = 0;
        }
        if (total <= 0) total = 3_600_000L;
        CACHE.put(key, total);
        return total;
    }

    private static String chapterKey(Library.ChapterRow chapter) {
        return chapter.id + ":" + (chapter.sourceRevision == null ? "" : chapter.sourceRevision);
    }

    /** Chapter timeline: one estimate per passage, the same clock Playback shows while playing. */
    static long textDuration(String text) {
        long total = 0;
        for (String passage : Passages.split(text)) total += estimate(passage);
        return total;
    }

    private static List<Passages.Sentence> passagesSentences(String passage) {
        return Passages.sentences(Passages.paragraphs(passage));
    }

    static long positionInChapter(String text, int passageIndex, int sentenceIndex, long msOffset) {
        long position = 0;
        List<String> passages = Passages.split(text);
        for (int i = 0; i < passages.size(); i++) {
            if (i < passageIndex) {
                position += estimate(passages.get(i));
            } else if (i == passageIndex) {
                List<Passages.Sentence> sentences = passagesSentences(passages.get(i));
                for (int s = 0; s < sentenceIndex && s < sentences.size(); s++)
                    position += estimate(sentences.get(s).text);
                position += Math.max(0, msOffset);
                break;
            }
        }
        return position;
    }

    static long position(Library library, Library.ChapterRow chapter, Library.ResumeRow resume) {
        if (chapter == null || resume == null || resume.chapterId != chapter.id) return 0;
        String key = chapterKey(chapter) + ":" + resume.passageIndex + ":" + resume.sentenceIndex + ":"
                + resume.msOffset;
        Long cached = POSITION_CACHE.get(key);
        if (cached != null) return cached;
        long position = 0;
        try {
            position = positionInChapter(library.chapterText(chapter), resume.passageIndex,
                    resume.sentenceIndex, resume.msOffset);
        } catch (IOException | RuntimeException ignored) {
            // Position falls back to zero.
        }
        position = Math.max(0, Math.min(chapter(library, chapter), position));
        POSITION_CACHE.put(key, position);
        return position;
    }

    static long bookTotal(Library library, long bookId) {
        long total = 0;
        for (Library.ChapterRow chapter : library.chapters(bookId)) total += chapter(library, chapter);
        return total;
    }

    static float bookProgress(Library library, Library.BookRow book) {
        if (book == null) return 0;
        List<Library.ChapterRow> chapters = library.chapters(book.id);
        if (chapters.isEmpty()) return 0;
        Library.ResumeRow resume = library.resume(book.id);
        if (resume == null) return 0;
        long total = 0;
        long read = 0;
        for (Library.ChapterRow chapter : chapters) {
            long duration = chapter(library, chapter);
            total += duration;
            if (chapter.id == resume.chapterId) {
                read += position(library, chapter, resume);
            } else if (chapter.index < indexOf(chapters, resume.chapterId)) {
                read += duration;
            }
        }
        return total <= 0 ? 0 : Math.max(0f, Math.min(1f, read / (float) total));
    }

    private static int indexOf(List<Library.ChapterRow> chapters, long chapterId) {
        for (Library.ChapterRow chapter : chapters) if (chapter.id == chapterId) return chapter.index;
        return -1;
    }

    static String left(long millis) {
        long minutes = Math.max(1, Math.round(millis / 60000.0));
        if (minutes < 60) return minutes + " min left";
        long hours = minutes / 60;
        long rest = minutes % 60;
        return hours + " hr " + rest + " min left";
    }
}
