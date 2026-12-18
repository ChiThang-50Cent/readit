package vn.readit;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Narration-length estimates shared by the shelf, details, reader and player. */
final class Durations {
    private static final Map<Long, Long> CACHE = new HashMap<>();
    private static final Map<Long, Long> POSITION_CACHE = new HashMap<>();

    private Durations() {}

    static long estimate(String text) {
        return Math.max(700, text == null ? 0 : text.length() * 55L);
    }

    static long chapter(Library library, Library.ChapterRow chapter) {
        if (chapter == null) return 0;
        Long cached = CACHE.get(chapter.id);
        if (cached != null) return cached;
        long total = 0;
        try {
            total = textDuration(library.chapterText(chapter));
        } catch (IOException | RuntimeException ignored) {
            total = 0;
        }
        if (total <= 0) total = 3_600_000L;
        CACHE.put(chapter.id, total);
        return total;
    }

    static long textDuration(String text) {
        long total = 0;
        for (String paragraph : Passages.paragraphs(text)) {
            for (Passages.Sentence sentence : Passages.sentences(List.of(paragraph))) {
                total += estimate(sentence.text);
            }
        }
        return total;
    }

    static long position(Library library, Library.ChapterRow chapter, Library.ResumeRow resume) {
        if (chapter == null || resume == null || resume.chapterId != chapter.id) return 0;
        String key = chapter.id + ":" + resume.passageIndex + ":" + resume.sentenceIndex + ":" + resume.msOffset;
        long hash = key.hashCode();
        Long cached = POSITION_CACHE.get(hash);
        if (cached != null) return cached;
        long position = 0;
        try {
            List<String> passages = Passages.paragraphs(library.chapterText(chapter));
            for (int i = 0; i < passages.size(); i++) {
                if (i < resume.passageIndex) {
                    for (Passages.Sentence sentence : Passages.sentences(List.of(passages.get(i))))
                        position += estimate(sentence.text);
                } else if (i == resume.passageIndex) {
                    List<Passages.Sentence> sentences = Passages.sentences(List.of(passages.get(i)));
                    for (int s = 0; s < resume.sentenceIndex && s < sentences.size(); s++)
                        position += estimate(sentences.get(s).text);
                    position += Math.max(0, resume.msOffset);
                    break;
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // Position falls back to zero.
        }
        position = Math.max(0, Math.min(chapter(library, chapter), position));
        if (POSITION_CACHE.size() > 64) POSITION_CACHE.clear();
        POSITION_CACHE.put(hash, position);
        return position;
    }

    static long remaining(Library library, Library.ChapterRow chapter, Library.ResumeRow resume) {
        long total = chapter(library, chapter);
        if (resume == null || resume.chapterId != chapter.id) return total;
        return Math.max(0, total - position(library, chapter, resume));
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
