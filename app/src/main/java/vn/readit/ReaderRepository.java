package vn.readit;

import static vn.readit.Strings.tr;
import static vn.readit.Strings.trCount;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Single gateway between screens and on-device storage. Every SQLite or file operation a screen
 * needs runs on the Activity's shared IO executor and its result is posted back only while the
 * Activity is alive. Screens never call {@link Library} or read chapter/model files directly.
 */
final class ReaderRepository {
    interface Load<T> { T load(Library library) throws Exception; }
    interface Result<T> { void onResult(T value); }
    interface Failure { void onFailure(Throwable error); }

    static final class LibraryState {
        List<Library.BookRow> books = Collections.emptyList();
        Library.BookRow recent;
        List<Library.ChapterRow> recentChapters = Collections.emptyList();
        Library.ResumeRow recentResume;
        Library.ChapterRow savedChapter;
        Library.ChapterRow recentChapter;
        long position, total;
    }

    static final class BookState {
        Library.BookRow book;
        List<Library.ChapterRow> chapters = Collections.emptyList();
        Library.ResumeRow resume;
        Library.ChapterRow current;
        Map<Long, Library.ChapterCount> counts = Collections.emptyMap();
        long openChapterId;
        long headerDuration, headerPosition, activePosition;
    }

    static final class PassageStates {
        long revision;
        Map<Integer, String> translations = Collections.emptyMap();
        Map<Integer, String> errors = Collections.emptyMap();
        Map<Integer, Boolean> sameLanguage = Collections.emptyMap();
    }

    static final class DownloadsData {
        List<Library.JobRow> active = Collections.emptyList();
        List<Library.BookRow> allBooks = Collections.emptyList();
        List<Library.BookRow> offline = Collections.emptyList();
    }

    static final class OfflineMeta {
        String level, text;
        long duration, size;
        int audioCount, translationCount;
    }

    static final class DownloadsMetadata {
        final Map<Long, OfflineMeta> offline = new HashMap<>();
        long used, total, free;
    }

    static final class SettingsSummary {
        JSONObject settings;
        int glossaryCount, pronunciationCount, bookmarkCount;
        String sampleText = "";
        String narrationLanguage = Language.VI;
        String targetLanguage = Language.VI;
        String languageSummary = "";
        String profileSummary = "";
        String activeModelName = tr(R.string.not_installed);
    }

    static final class SheetBundle {
        Library.BookRow book;
        JSONObject settings = new JSONObject();
        String sampleText = "";
        int glossaryCount, pronunciationCount, bookmarkCount, nameCount;
        List<Library.Entry> glossary = Collections.emptyList();
        List<Library.Entry> ownPronunciations = Collections.emptyList();
        List<Library.Entry> globalPronunciations = Collections.emptyList();
        List<String> chapterNames = Collections.emptyList();
        String profilePreview = "";
        String readingPreview = "";
        String narrationLanguage = Language.VI;
        String activeModelName = tr(R.string.not_installed);
        List<Library.BookRow> books = Collections.emptyList();
        Map<Long, Long> bookSizes = new HashMap<>();
        Library.UsageRow usage;
        int cachedRequests;
        double budget, spent;
        boolean openEnded;
        int leftChapters;
        int levelIndex, scopeIndex;
        boolean planSame;
        boolean planOpenEnded;
        String planEstimate = "";
        boolean[] planScopeEnabled = new boolean[5];
    }

    static final class StorageStats {
        long used, total, free;
    }

    private final Reader host;
    private final Library library;

    ReaderRepository(Reader host, Library library) {
        this.host = host;
        this.library = library;
    }

    Library library() { return library; }

    private <T> void run(String name, Load<T> task, Result<T> result, Failure failure) {
        host.io(() -> {
            T value = null;
            Throwable error = null;
            try {
                value = task.load(library);
            } catch (Throwable t) {
                error = t;
            }
            final T finalValue = value;
            final Throwable finalError = error;
            host.post(() -> {
                if (finalError != null) {
                    if (failure != null) failure.onFailure(finalError);
                    else android.util.Log.e("ReadIt", "Repository " + name + " failed", finalError);
                } else if (result != null) {
                    result.onResult(finalValue);
                }
            });
        });
    }

    <T> void read(String name, Load<T> task, Result<T> result) {
        run(name, task, result, null);
    }

    <T> void read(String name, Load<T> task, Result<T> result, Failure failure) {
        run(name, task, result, failure);
    }

    <T> void write(String name, Load<T> task, Result<T> result, Failure failure) {
        run(name, task, result, failure);
    }

    void write(String name, Load<Void> task, Failure failure) {
        run(name, task, null, failure);
    }

    // ---------------------------------------------------------------- typed queries

    void books(Result<List<Library.BookRow>> result) {
        read("books", Library::books, result);
    }

    void bookCount(Result<Integer> result) {
        read("bookCount", lib -> lib.books().size(), result);
    }

    void libraryState(Result<LibraryState> result) {
        libraryState(result, null);
    }

    void libraryState(Result<LibraryState> result, Failure failure) {
        read("libraryState", lib -> {
            LibraryState state = new LibraryState();
            state.books = lib.books();
            if (state.books.isEmpty()) return state;
            state.recent = state.books.get(0);
            state.recentChapters = lib.chapters(state.recent.id);
            state.recentResume = lib.resume(state.recent.id);
            state.savedChapter = resumeChapter(state.recentChapters, state.recentResume);
            state.recentChapter = state.savedChapter != null ? state.savedChapter
                    : (state.recentChapters.isEmpty() ? null : state.recentChapters.get(0));
            if (state.savedChapter != null && state.recentResume != null) {
                state.position = safePosition(lib, state.savedChapter, state.recentResume);
            }
            state.total = state.recentChapter == null ? 0 : Durations.chapter(lib, state.recentChapter);
            return state;
        }, result, failure);
    }

    void bookState(long bookId, Result<BookState> result) {
        bookState(bookId, result, null);
    }

    void bookState(long bookId, Result<BookState> result, Failure failure) {
        read("bookState", lib -> {
            BookState state = new BookState();
            state.book = lib.book(bookId);
            if (state.book == null) return state;
            state.chapters = lib.chapters(bookId);
            state.resume = lib.resume(bookId);
            state.counts = lib.chapterCounts(bookId);
            state.current = resumeChapter(state.chapters, state.resume);
            if (state.current == null && !state.chapters.isEmpty()) state.current = state.chapters.get(0);
            state.openChapterId = state.resume == null ? 0 : state.resume.chapterId;
            if (state.current != null) {
                state.headerDuration = Durations.chapter(lib, state.current);
                if (state.resume != null && state.resume.chapterId == state.current.id) {
                    state.headerPosition = safePosition(lib, state.current, state.resume);
                }
            }
            if (state.resume != null) {
                Library.ChapterRow active = chapterById(state.chapters, state.resume.chapterId);
                if (active != null) state.activePosition = safePosition(lib, active, state.resume);
            }
            return state;
        }, result, failure);
    }

    void bookDurations(List<Library.ChapterRow> chapters, Result<Map<Long, Long>> result) {
        read("bookDurations", lib -> {
            Map<Long, Long> durations = new HashMap<>();
            for (Library.ChapterRow chapter : chapters) durations.put(chapter.id, Durations.chapter(lib, chapter));
            return durations;
        }, result);
    }

    void chapterList(long bookId, Result<List<Library.ChapterRow>> result) {
        read("chapterList", lib -> lib.chapters(bookId), result);
    }

    void nextUrl(long bookId, Result<String> result) {
        read("nextUrl", lib -> lib.nextUrl(bookId), result);
    }

    void bookmarks(long bookId, Result<List<Library.Bookmark>> result) {
        read("bookmarks", lib -> lib.bookmarks(bookId), result);
    }

    void bookmarksForDialog(Library.BookRow book, Result<Map<Long, Object>> result) {
        read("bookmarksDialog", lib -> {
            Map<Long, Object> data = new HashMap<>();
            List<Library.Bookmark> bookmarks = lib.bookmarks(book.id);
            Map<Long, Library.ChapterRow> chapters = new HashMap<>();
            for (Library.Bookmark bookmark : bookmarks) {
                if (!chapters.containsKey(bookmark.chapterId)) chapters.put(bookmark.chapterId, lib.chapter(bookmark.chapterId));
            }
            data.put(0L, bookmarks);
            data.put(1L, chapters);
            return data;
        }, result);
    }

    void addBookmark(long bookId, long chapterId, int passage, int sentence, int offset, String note,
                     Result<Long> result) {
        read("addBookmark", lib -> lib.addBookmark(bookId, chapterId, passage, sentence, offset, note), result);
    }

    void deleteBookmark(long id, Result<Boolean> result) {
        read("deleteBookmark", lib -> {
            lib.deleteBookmark(id);
            return true;
        }, result);
    }

    void updateBookmarkNote(long id, String note, Result<Boolean> result) {
        read("updateBookmarkNote", lib -> {
            lib.updateBookmarkNote(id, note);
            return true;
        }, result);
    }

    void passageStates(Translator translator, Library.BookRow book, Library.ChapterRow chapter,
                       List<String> passages, Result<PassageStates> result) {
        passageStates(translator, book, chapter, passages, result, null);
    }

    void passageStates(Translator translator, Library.BookRow book, Library.ChapterRow chapter,
                       List<String> passages, Result<PassageStates> result, Failure failure) {
        read("passageStates", lib -> {
            PassageStates states = new PassageStates();
            String rawRevision = lib.meta("translation_revision");
            try {
                states.revision = rawRevision == null ? 0 : Long.parseLong(rawRevision);
            } catch (NumberFormatException e) {
                states.revision = -1;
            }
            if (translator == null || book == null || chapter == null || passages == null) return states;
            Map<Integer, String> translations = new HashMap<>();
            Map<Integer, String> errors = new HashMap<>();
            Map<Integer, Boolean> same = new HashMap<>();
            for (int i = 0; i < passages.size(); i++) {
                try {
                    boolean sameLanguage = translator.sameLanguage(book, chapter, i);
                    same.put(i, sameLanguage);
                    if (sameLanguage) continue;
                    Library.Translation row = translator.state(book, chapter, i);
                    if (row == null) continue;
                    String text = row.text;
                    String state = row.state == null ? "" : row.state;
                    if (text != null && ("done".equals(state) || "failed".equals(state)
                            || "ambiguous".equals(state))) {
                        translations.put(i, text);
                    }
                    String error = ErrorCodes.translation(row);
                    if (error != null) errors.put(i, error);
                } catch (RuntimeException ignored) {
                    // One damaged row must not hide the rest of the chapter.
                }
            }
            states.translations = translations;
            states.errors = errors;
            states.sameLanguage = same;
            return states;
        }, result, failure);
    }

    void translationRevision(Result<Long> result) {
        read("translationRevision", lib -> {
            String value = lib.meta("translation_revision");
            if (value == null) return 0L;
            try {
                return Long.parseLong(value);
            } catch (NumberFormatException e) {
                return -1L;
            }
        }, result);
    }

    void downloadsCounts(Library.BookRow book, Result<int[]> result) {
        read("downloadCounts", lib -> new int[]{(int) lib.audioCount(book.id), (int) lib.translationCount(book.id)}, result);
    }

    void settings(Library.BookRow book, Result<JSONObject> result) {
        read("settings", lib -> lib.settings(book), result);
    }

    void settingsSummary(Library.BookRow book, Result<SettingsSummary> result) {
        settingsSummary(book, null, null, null, "", result);
    }

    void settingsSummary(Library.BookRow book, Library.ChapterRow preferredChapter, ModelStore models,
                         String mode, String voiceId, Result<SettingsSummary> result) {
        settingsSummary(book, preferredChapter, models, mode, voiceId, result, null);
    }

    void settingsSummary(Library.BookRow book, Library.ChapterRow preferredChapter, ModelStore models,
                         String mode, String voiceId, Result<SettingsSummary> result, Failure failure) {
        read("settingsSummary", lib -> {
            SettingsSummary summary = new SettingsSummary();
            try {
                if (models == null || voiceId == null || voiceId.isEmpty()) {
                    summary.activeModelName = tr(R.string.not_installed);
                } else {
                    ModelStore.Pack pack = models.enginePack(voiceId);
                    summary.activeModelName = pack == null || pack.name == null || pack.name.isEmpty()
                            ? tr(R.string.not_installed) : pack.name;
                }
            } catch (Exception e) {
                summary.activeModelName = tr(R.string.not_installed);
            }
            if (book == null) return summary;
            summary.settings = lib.settings(book);
            summary.glossaryCount = lib.glossary(book.id).size();
            summary.pronunciationCount = lib.pronunciations(book.id).size();
            summary.bookmarkCount = lib.bookmarks(book.id).size();
            String sample = "";
            try {
                Library.ChapterRow chapter = preferredChapter != null && preferredChapter.bookId == book.id
                        ? preferredChapter : null;
                if (chapter == null) {
                    List<Library.ChapterRow> chapters = lib.chapters(book.id);
                    if (!chapters.isEmpty()) chapter = chapters.get(0);
                }
                if (chapter != null) sample = lib.chapterTextPrefix(chapter, 5000);
            } catch (RuntimeException | IOException ignored) {
                sample = "";
            }
            summary.sampleText = sample;
            String target = Language.target(summary.settings);
            summary.targetLanguage = target;
            String narrationMode = mode == null || mode.isEmpty() ? "vietnamese" : mode;
            summary.narrationLanguage = Language.narration(narrationMode, summary.settings, sample);
            String configured = Language.configuredSource(summary.settings);
            String source = Language.source(summary.settings, sample);
            summary.languageSummary = (Language.AUTO.equals(configured) ? tr(R.string.common_automatic) + " · " : "")
                    + ReaderFormat.languageName(source) + " → " + ReaderFormat.languageName(target);
            JSONObject style = summary.settings.optJSONObject("style");
            String register = style == null ? "natural" : style.optString("register", "natural");
            String names = style != null && "localize".equals(style.optString("names", "keep"))
                    ? tr(R.string.names_localize) : tr(R.string.names_keep);
            summary.profileSummary = ReaderFormat.registerName(register) + " · " + names;
            return summary;
        }, result, failure);
    }

    void settingsCounts(Library.BookRow book, Result<int[]> result) {
        read("settingsCounts", lib -> new int[]{
                lib.glossary(book.id).size(), lib.pronunciations(book.id).size(), lib.bookmarks(book.id).size()}, result);
    }

    void updateSettings(long bookId, JSONObject changes, Result<JSONObject> result, Failure failure) {
        write("updateSettings", lib -> {
            lib.updateSettings(bookId, changes);
            return changes;
        }, result, failure);
    }

    void setPronunciation(long scopeId, String source, String target, Result<Boolean> result, Failure failure) {
        write("setPronunciation", lib -> lib.setPronunciation(scopeId, source, target), result, failure);
    }

    void updateSetting(long bookId, String key, Object value, Result<Object> result, Failure failure) {
        write("updateSetting", lib -> {
            lib.updateSetting(bookId, key, value);
            return value;
        }, result, failure);
    }

    void audioCount(long chapterId, Result<Integer> result) {
        read("audioCount", lib -> (int) lib.chapterAudioCount(chapterId), result);
    }

    void audioCount(long chapterId, Result<Integer> result, Failure failure) {
        read("audioCount", lib -> (int) lib.chapterAudioCount(chapterId), result, failure);
    }

    void waveform(Library.ChapterRow chapter, Result<float[]> result, Failure failure) {
        read("waveform", lib -> Waveform.load(lib, chapter, 56), result, failure);
    }

    void targetLanguage(long bookId, Result<String> result) {
        read("targetLanguage", lib -> {
            Library.BookRow book = lib.book(bookId);
            return book == null ? Language.VI : Language.target(lib.settings(book));
        }, result);
    }

    void freshBookAndSettings(Library.BookRow book, Result<Object[]> result) {
        read("freshBookAndSettings", lib -> new Object[]{lib.book(book.id), lib.settings(lib.book(book.id))}, result);
    }

    void storageStats(Result<StorageStats> result) {
        read("storageStats", lib -> {
            StorageStats stats = new StorageStats();
            for (Library.BookRow book : lib.books()) stats.used += lib.bookSize(book.id);
            try {
                android.os.StatFs fs = new android.os.StatFs(android.os.Environment.getDataDirectory().getPath());
                stats.total = fs.getBlockCountLong() * fs.getBlockSizeLong();
                stats.free = fs.getAvailableBlocksLong() * fs.getBlockSizeLong();
            } catch (IllegalArgumentException ignored) {
                stats.total = 0;
                stats.free = 0;
            }
            return stats;
        }, result);
    }

    void downloadsData(int filter, Result<DownloadsData> result) {
        downloadsData(filter, result, null);
    }

    void downloadsData(int filter, Result<DownloadsData> result, Failure failure) {
        read("downloadsData", lib -> {
            List<Library.JobRow> jobs = lib.jobs();
            List<Library.JobRow> active = RepositoryLogic.activeJobs(jobs);
            Set<Long> busyBooks = RepositoryLogic.busyBooks(jobs);
            List<Library.BookRow> allBooks = lib.books();
            List<Library.BookRow> offline = RepositoryLogic.offlineBooks(filter, allBooks, busyBooks);
            DownloadsData data = new DownloadsData();
            data.active = active;
            data.allBooks = allBooks;
            data.offline = offline;
            return data;
        }, result, failure);
    }

    void downloadsMetadata(List<Library.BookRow> offline, List<Library.BookRow> allBooks,
                           Result<DownloadsMetadata> result) {
        downloadsMetadata(offline, allBooks, result, null);
    }

    void downloadsMetadata(List<Library.BookRow> offline, List<Library.BookRow> allBooks,
                           Result<DownloadsMetadata> result, Failure failure) {
        read("downloadsMetadata", lib -> {
            DownloadsMetadata meta = new DownloadsMetadata();
            for (Library.BookRow book : offline) {
                OfflineMeta item = new OfflineMeta();
                int audio = (int) lib.audioCount(book.id);
                int translations = (int) lib.translationCount(book.id);
                List<Library.ChapterRow> chapters;
                try {
                    chapters = lib.chapters(book.id);
                } catch (RuntimeException e) {
                    chapters = Collections.emptyList();
                }
                item.audioCount = audio;
                item.translationCount = translations;
                item.level = tr(audio > 0 ? R.string.level_audiobook : translations > 0 ? R.string.level_translated : R.string.level_original);
                long duration = 0;
                for (Library.ChapterRow chapter : chapters) duration += Durations.chapter(lib, chapter);
                item.duration = duration;
                long size = 0;
                try {
                    size = lib.bookSize(book.id);
                } catch (RuntimeException ignored) {
                    // A broken book entry should not block the storage summary.
                }
                item.size = size;
                item.text = item.level + " · " + Ui.size(size) + " · " + trCount(R.plurals.chapters, chapters.size());
                meta.offline.put(book.id, item);
            }
            long used = 0;
            for (Library.BookRow book : allBooks) {
                try {
                    used += lib.bookSize(book.id);
                } catch (RuntimeException ignored) {
                    // Ignore one damaged book's size.
                }
            }
            meta.used = used;
            try {
                android.os.StatFs fs = new android.os.StatFs(android.os.Environment.getDataDirectory().getPath());
                meta.total = fs.getBlockCountLong() * fs.getBlockSizeLong();
                meta.free = fs.getAvailableBlocksLong() * fs.getBlockSizeLong();
            } catch (IllegalArgumentException ignored) {
                meta.total = 0;
                meta.free = 0;
            }
            return meta;
        }, result, failure);
    }

    void book(long bookId, Result<Library.BookRow> result) {
        read("book", lib -> lib.book(bookId), result);
    }

    void sheetBundle(long bookId, String sheetId, Library.ChapterRow preferredChapter, Translator translator,
                     long scopeId, boolean namesOnly, ModelStore models, String voiceId, boolean hasVoices,
                     String mode, int levelIndex, int scopeIndex, Result<SheetBundle> result) {
        sheetBundle(bookId, sheetId, preferredChapter, translator, scopeId, namesOnly, models, voiceId,
                hasVoices, mode, levelIndex, scopeIndex, result, null);
    }

    void sheetBundle(long bookId, String sheetId, Library.ChapterRow preferredChapter, Translator translator,
                     long scopeId, boolean namesOnly, ModelStore models, String voiceId, boolean hasVoices,
                     String mode, int levelIndex, int scopeIndex, Result<SheetBundle> result, Failure failure) {
        read("sheetBundle", lib -> {
            SheetBundle data = new SheetBundle();
            boolean wantsBooks = "downloads".equals(sheetId) || "newdownload".equals(sheetId);
            if (wantsBooks) {
                data.books = lib.books();
                Map<Long, Long> sizes = new HashMap<>();
                for (Library.BookRow row : data.books) {
                    long size = 0;
                    try { size = lib.bookSize(row.id); } catch (RuntimeException ignored) { }
                    sizes.put(row.id, size);
                }
                data.bookSizes = sizes;
            }
            Library.BookRow book = bookId > 0 ? lib.book(bookId) : null;
            if ("newdownload".equals(sheetId) && book == null && !data.books.isEmpty()) {
                book = data.books.get(0);
            }
            data.book = book;
            if (book == null) {
                data.readingPreview = tr(R.string.common_import_preview);
                data.profilePreview = tr(R.string.common_no_book_preview);
                return data;
            }
            data.settings = lib.settings(book);
            Library.ChapterRow chapter = preferredChapter != null && preferredChapter.bookId == book.id
                    ? preferredChapter : null;
            try {
                if (chapter == null) {
                    List<Library.ChapterRow> chapters = lib.chapters(book.id);
                    if (!chapters.isEmpty()) chapter = chapters.get(0);
                }
                if (chapter != null) data.sampleText = lib.chapterTextPrefix(chapter, 5000);
            } catch (RuntimeException | IOException ignored) {
                data.sampleText = "";
            }
            String cleanSample = data.sampleText.replaceAll("\\s+", " ").trim();
            data.readingPreview = cleanSample.isEmpty() ? tr(R.string.common_no_content_preview)
                    : previewExcerpt(cleanSample, 170, 80);
            String previewText = null;
            if (chapter != null) {
                try {
                    if (translator != null) {
                        String cached = translator.existing(book, chapter, 0);
                        if (cached != null && !cached.trim().isEmpty()) previewText = cached;
                    }
                } catch (RuntimeException ignored) { }
                if (previewText == null) {
                    try { previewText = lib.chapterText(chapter); } catch (Exception ignored) { }
                }
            }
            if (previewText == null || previewText.trim().isEmpty()) {
                data.profilePreview = tr(R.string.common_no_content_preview);
            } else {
                data.profilePreview = previewExcerpt(previewText, 190, 90);
            }
            data.glossary = lib.glossary(book.id);
            data.glossaryCount = data.glossary.size();
            data.ownPronunciations = lib.ownPronunciations(scopeId);
            data.globalPronunciations = lib.ownPronunciations(0);
            data.pronunciationCount = lib.pronunciations(book.id).size();
            data.bookmarkCount = lib.bookmarks(book.id).size();
            data.nameCount = lib.ownPronunciations(book.id).size();
            data.narrationLanguage = Language.narration(mode == null || mode.isEmpty() ? "vietnamese" : mode,
                    data.settings, data.sampleText);
            try {
                if (models == null || voiceId == null || voiceId.isEmpty())
                    data.activeModelName = hasVoices ? tr(R.string.not_selected) : tr(R.string.not_installed);
                else {
                    ModelStore.Pack pack = models.enginePack(voiceId);
                    data.activeModelName = pack == null || pack.name == null || pack.name.isEmpty()
                            ? (hasVoices ? tr(R.string.not_selected) : tr(R.string.not_installed)) : pack.name;
                }
            } catch (Exception e) {
                data.activeModelName = hasVoices ? tr(R.string.not_selected) : tr(R.string.not_installed);
            }
            if (namesOnly) {
                String text = "";
                try {
                    if (chapter != null) text = lib.chapterText(chapter);
                } catch (Exception ignored) { }
                data.chapterNames = RepositoryLogic.chapterNames(text);
            }
            if ("budget".equals(sheetId)) {
                long month = lib.monthStart(0);
                data.usage = lib.usageSince(month);
                data.cachedRequests = lib.cachedRequestsSince(month);
                data.budget = translator == null ? 0 : translator.budget();
                data.spent = translator == null ? 0 : translator.spentThisMonth();
            }
            if ("newdownload".equals(sheetId)) {
                data.levelIndex = levelIndex;
                data.scopeIndex = scopeIndex;
                String target = Language.target(data.settings);
                String source = Language.source(data.settings, data.sampleText);
                data.planSame = Language.same(source, target);
                data.openEnded = !lib.nextUrl(book.id).isEmpty();
                data.leftChapters = Downloads.targetChapters(lib, book, "next:100000").size();
                int[] scopeCounts = {1, 3, 5, 10};
                for (int i = 0; i < data.planScopeEnabled.length; i++)
                    data.planScopeEnabled[i] = i == 0 || i == 4 || data.openEnded
                            || scopeCounts[i - 1] <= data.leftChapters;
                int chosenScopeIndex = Math.max(0, Math.min(4, scopeIndex));
                if (!data.planScopeEnabled[chosenScopeIndex]) chosenScopeIndex = 4;
                data.scopeIndex = chosenScopeIndex;
                int[] levels = {0, 1, 2};
                String[] levelNames = {Downloads.ORIGINAL, Downloads.TRANSLATED, Downloads.AUDIOBOOK};
                int chosenLevel = levels[Math.max(0, Math.min(2, levelIndex))];
                String level = levelNames[chosenLevel];
                String scope = ReaderFormat.scopeValue(chosenScopeIndex);
                double cost = Downloads.estimate(translator, lib, book, level, scope);
                String audioSize = "";
                String audioDuration = "";
                if (Downloads.AUDIOBOOK.equals(level)) {
                    long ms = 0;
                    for (Library.ChapterRow row : Downloads.targetChapters(lib, book, scope))
                        ms += Durations.chapter(lib, row);
                    long bytesPerSecond = 48_000L;
                    try {
                        ModelStore.Pack pack = models == null ? null : models.enginePack(voiceId);
                        bytesPerSecond = pack != null && "turbo".equals(pack.engine) ? 96_000L : 48_000L;
                    } catch (Exception ignored) { }
                    audioSize = Ui.size(ms / 1000 * bytesPerSecond);
                    audioDuration = ReaderFormat.spanText(ms);
                }
                if (Downloads.ORIGINAL.equals(level)) data.planEstimate = tr(R.string.common_estimate_free);
                else if (data.planSame) data.planEstimate = Downloads.AUDIOBOOK.equals(level)
                        ? tr(R.string.common_estimate_same_audio, audioSize, audioDuration)
                        : tr(R.string.common_estimate_same);
                else data.planEstimate = Downloads.AUDIOBOOK.equals(level)
                        ? tr(R.string.common_estimate_cost_audio, Ui.money(cost), audioSize, audioDuration)
                        : tr(R.string.common_estimate_cost, Ui.money(cost));
            }
            return data;
        }, result, failure);
    }

    // -------------------------------------------------------------- pure helpers

    static Library.ChapterRow chapterById(List<Library.ChapterRow> chapters, long id) {
        return RepositoryLogic.chapterById(chapters, id);
    }

    static Library.ChapterRow resumeChapter(List<Library.ChapterRow> chapters, Library.ResumeRow resume) {
        return RepositoryLogic.resumeChapter(chapters, resume);
    }

    static long safePosition(Library lib, Library.ChapterRow chapter, Library.ResumeRow resume) {
        if (lib == null || chapter == null || resume == null || resume.chapterId != chapter.id) return 0;
        try {
            long position = Durations.positionInChapter(lib.chapterText(chapter), resume.passageIndex,
                    resume.sentenceIndex, resume.msOffset);
            return Math.max(0, Math.min(Durations.chapter(lib, chapter), position));
        } catch (IOException | RuntimeException ignored) {
            return 0;
        }
    }

    static List<Library.JobRow> activeJobs(List<Library.JobRow> jobs) {
        return RepositoryLogic.activeJobs(jobs);
    }

    static Set<Long> busyBooks(List<Library.JobRow> jobs) {
        return RepositoryLogic.busyBooks(jobs);
    }

    static List<Library.BookRow> offlineBooks(int filter, List<Library.BookRow> allBooks, Set<Long> busyBooks) {
        return RepositoryLogic.offlineBooks(filter, allBooks, busyBooks);
    }

    static String downloadsSignature(int filter, List<Library.JobRow> active, List<Library.BookRow> offline) {
        return RepositoryLogic.downloadsSignature(filter, active, offline);
    }

    static String previewExcerpt(String text, int limit, int fallbackCut) {
        return RepositoryLogic.previewExcerpt(text, limit, fallbackCut);
    }
}
