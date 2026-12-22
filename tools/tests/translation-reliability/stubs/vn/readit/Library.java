package vn.readit;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** In-memory persistence stand-in mirroring Library's translation state transition contract. */
final class Library {
    static final class BookRow {
        long id;
    }

    static final class ChapterRow {
        long id;
        String sourceRevision, title, text;
    }

    static final class Translation {
        long revision;
        String state, text, errorCode;
        long updated;
    }

    static final class Entry {
        final String source, target;

        Entry(String source, String target) {
            this.source = source;
            this.target = target;
        }
    }

    private final Map<String, Translation> rows = new LinkedHashMap<>();
    private final Map<Long, String> texts = new LinkedHashMap<>();
    private final List<Long> invalidatedAudio = new ArrayList<>();
    private final Map<Long, ChapterRow> previous = new LinkedHashMap<>();
    private long nextRevision = 1;
    /** Current glossary of the book; {@link #seed} and {@link #stored} use it too. */
    long glossaryRevision;
    int usageRecords;
    /** Input, output and thinking tokens of every request. */
    final List<int[]> usage = new ArrayList<>();

    void chapterText(ChapterRow chapter, String text) {
        chapter.text = text;
        texts.put(chapter.id, text);
    }

    void text(ChapterRow chapter, String text) {
        texts.put(chapter.id, text);
    }

    String chapterText(ChapterRow chapter) throws IOException {
        String text = texts.get(chapter.id);
        if (text == null) throw new IOException("missing chapter text");
        return text;
    }

    void previousChapter(ChapterRow chapter, ChapterRow before) {
        previous.put(chapter.id, before);
    }

    ChapterRow previousChapter(ChapterRow chapter) {
        return previous.get(chapter.id);
    }

    JSONObject settings(BookRow book) {
        try {
            return new JSONObject().put("targetLang", "vi").put("sourceLang", "en");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    long glossaryRevision(long bookId) {
        return glossaryRevision;
    }

    List<Entry> glossary(long bookId) {
        return new ArrayList<>();
    }

    synchronized Translation translation(long chapterId, int passageIndex, String sourceRevision, String model,
                                         int promptVersion, long styleRevision, long glossaryRevision) {
        Translation stored = rows.get(key(chapterId, passageIndex, glossaryRevision));
        if (stored == null) return null;
        Translation copy = new Translation();
        copy.revision = stored.revision;
        copy.state = stored.state;
        copy.text = stored.text;
        copy.errorCode = stored.errorCode;
        copy.updated = stored.updated;
        return copy;
    }

    synchronized Translation latestTranslation(long chapterId, int passageIndex, String sourceRevision,
                                               String model, int promptVersion) {
        Translation latest = null;
        for (Map.Entry<String, Translation> row : rows.entrySet()) {
            Translation stored = row.getValue();
            if (row.getKey().startsWith(chapterId + ":" + passageIndex + ":") && stored.text != null
                    && !"pending".equals(stored.state) && (latest == null || stored.updated >= latest.updated))
                latest = stored;
        }
        return latest;
    }

    synchronized long beginTranslation(long chapterId, int passageIndex, String sourceRevision, String model,
                                       int promptVersion, long styleRevision, long glossaryRevision) {
        String key = key(chapterId, passageIndex, glossaryRevision);
        Translation stored = rows.get(key);
        if (stored != null) {
            stored.state = "pending";
            stored.errorCode = null;
            stored.updated = System.currentTimeMillis();
            return stored.revision;
        }
        Translation created = new Translation();
        created.revision = nextRevision++;
        created.state = "pending";
        created.updated = System.currentTimeMillis();
        rows.put(key, created);
        return created.revision;
    }

    synchronized long completeTranslation(long chapterId, int passageIndex, String sourceRevision, String model,
                                          int promptVersion, long styleRevision, long glossaryRevision,
                                          long expectedRevision, String text) {
        Translation stored = rows.get(key(chapterId, passageIndex, glossaryRevision));
        if (stored == null || stored.revision != expectedRevision || !"pending".equals(stored.state)) return -1;
        stored.revision = nextRevision++;
        stored.state = "done";
        stored.text = text;
        stored.errorCode = null;
        stored.updated = System.currentTimeMillis();
        return stored.revision;
    }

    synchronized boolean failTranslation(long chapterId, int passageIndex, String sourceRevision, String model,
                                         int promptVersion, long styleRevision, long glossaryRevision,
                                         long expectedRevision, String errorCode) {
        Translation stored = rows.get(key(chapterId, passageIndex, glossaryRevision));
        if (stored == null || stored.revision != expectedRevision || !"pending".equals(stored.state)) return false;
        stored.state = "failed";
        stored.errorCode = ErrorCodes.normalize(errorCode);
        stored.updated = System.currentTimeMillis();
        return true;
    }

    synchronized void restoreTranslation(long chapterId, int passageIndex, String sourceRevision, String model,
                                         int promptVersion, long styleRevision, long glossaryRevision,
                                         long expectedRevision, Translation previous) {
        String key = key(chapterId, passageIndex, glossaryRevision);
        Translation stored = rows.get(key);
        if (stored == null || stored.revision != expectedRevision || !"pending".equals(stored.state)) return;
        if (previous == null) {
            rows.remove(key);
            return;
        }
        stored.state = previous.state;
        stored.errorCode = previous.errorCode;
        stored.updated = previous.updated;
        stored.text = previous.text;
    }

    synchronized Translation manualEdit(long chapterId, int passageIndex, String sourceRevision, String model,
                                        int promptVersion, long styleRevision, long glossaryRevision, String text) {
        Translation stored = rows.get(key(chapterId, passageIndex, glossaryRevision));
        if (stored == null) {
            stored = new Translation();
            rows.put(key(chapterId, passageIndex, glossaryRevision), stored);
        }
        stored.revision = nextRevision++;
        stored.state = "done";
        stored.text = text;
        stored.errorCode = null;
        stored.updated = System.currentTimeMillis();
        Translation copy = new Translation();
        copy.revision = stored.revision;
        copy.state = stored.state;
        copy.text = stored.text;
        copy.errorCode = stored.errorCode;
        copy.updated = stored.updated;
        return copy;
    }

    synchronized void invalidateAudio(long chapterId, int passageIndex, long translationRevision) {
        invalidatedAudio.add(translationRevision);
    }

    synchronized int invalidatedAudioCount() {
        return invalidatedAudio.size();
    }

    synchronized java.util.List<Long> invalidatedAudioRevisions() {
        return new ArrayList<>(invalidatedAudio);
    }

    void recordUsage(long chapterId, String kind, int input, int output, int thinking, int cached, double cost) {
        usageRecords++;
        usage.add(new int[]{input, output, thinking});
    }

    long monthStart(int monthsAgo) {
        return 0;
    }

    double spendSince(long since) {
        return 0;
    }

    synchronized Translation stored(long chapterId, int passageIndex) {
        return rows.get(key(chapterId, passageIndex, glossaryRevision));
    }

    synchronized void seed(long chapterId, int passageIndex, String state, String text, String errorCode) {
        Translation row = new Translation();
        row.revision = nextRevision++;
        row.state = state;
        row.text = text;
        row.errorCode = errorCode;
        row.updated = System.currentTimeMillis();
        rows.put(key(chapterId, passageIndex, glossaryRevision), row);
    }

    private static String key(long chapterId, int passageIndex, long glossaryRevision) {
        return chapterId + ":" + passageIndex + ":" + glossaryRevision;
    }
}
