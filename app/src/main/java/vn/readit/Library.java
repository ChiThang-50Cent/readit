package vn.readit;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Single owner of the on-device SQLite schema (WAL, migrations through PRAGMA user_version)
 * and of the chapter text files. All mutations are synchronous and safe to call from a worker.
 */
final class Library {
    static final int SCHEMA_VERSION = 4;
    static final String DEFAULT_SETTINGS =
            "{\"voiceId\":\"\",\"music\":[],\"musicVolume\":0.25,\"musicLoop\":true,\"mode\":\"vietnamese\","
                    + "\"speed\":1.0,\"sourceLang\":\"auto\",\"targetLang\":\"vi\","
                    + "\"style\":{\"register\":\"natural\",\"pronouns\":\"auto\",\"note\":\"\",\"names\":\"keep\"}}";

    static final class BookRow {
        long id;
        String title, author, cover, source, kind, settings, nextUrl;
        long created, lastOpened;
    }

    static final class ChapterRow {
        long id, bookId;
        int index;
        String title, sourceUrl, sourceRevision, state, textFile;
    }

    static final class Translation {
        long revision;
        String state, text;
        /** Safe error code for failed attempts; null for done/pending/legacy ambiguous. */
        String errorCode;
        long updated;
    }

    static final class AudioRow {
        long chapterId;
        int passageIndex, sentenceIndex;
        long translationRevision, pronunciationRevision;
        String modelId, voiceId, file;
        int durationMs;
    }

    static final class ResumeRow {
        long bookId, chapterId;
        int passageIndex, sentenceIndex;
        long msOffset;
    }

    static final class Bookmark {
        long id, bookId, chapterId;
        int passageIndex, sentenceIndex, charOffset;
        String note;
        long created;
    }

    static final class Entry {
        final String source, target;
        Entry(String source, String target) { this.source = source; this.target = target; }
    }

    static final class UsageRow {
        long at, chapterId;
        String kind, model;
        int inputTokens, outputTokens, thinkingTokens, cachedTokens;
        double cost;
    }

    static final class JobRow {
        long id, bookId, created, updated;
        String level, scope, state, detail;
        int progress, total;
        boolean wifiOnly, chargingOnly;
    }

    private final Context context;
    private final SQLiteDatabase db;
    private final File filesDir;
    private final LinkedHashMap<String, String> textCache = new LinkedHashMap<>(4, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > 6;
        }
    };

    Library(Context context) {
        this.context = context.getApplicationContext();
        this.filesDir = this.context.getFilesDir();
        db = SQLiteDatabase.openOrCreateDatabase(new File(filesDir, "readit.db"), null);
        db.enableWriteAheadLogging();
        migrate();
        cleanupOrphanAudio();
        db.execSQL("UPDATE translations SET state='ambiguous' WHERE state='pending'");
        db.execSQL("UPDATE jobs SET state='queued' WHERE state='running'");
    }

    private void migrate() {
        int version = 0;
        try (Cursor cursor = db.rawQuery("PRAGMA user_version", null)) {
            if (cursor.moveToFirst()) version = cursor.getInt(0);
        }
        if (version >= SCHEMA_VERSION) return;
        boolean clearLegacyAudio = version < 3;
        db.beginTransaction();
        try {
            if (version < 1) {
                db.execSQL("CREATE TABLE books(id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL,"
                        + " author TEXT, cover TEXT, source TEXT, kind TEXT NOT NULL, created INTEGER NOT NULL,"
                        + " last_opened INTEGER NOT NULL, settings TEXT NOT NULL DEFAULT '{}')");
                db.execSQL("CREATE TABLE chapters(id INTEGER PRIMARY KEY AUTOINCREMENT, book_id INTEGER NOT NULL,"
                        + " idx INTEGER NOT NULL, title TEXT NOT NULL, source_url TEXT, source_revision TEXT NOT NULL,"
                        + " state TEXT NOT NULL, text_file TEXT NOT NULL, UNIQUE(book_id, idx))");
                db.execSQL("CREATE TABLE translations(chapter_id INTEGER NOT NULL, passage_index INTEGER NOT NULL,"
                        + " source_revision TEXT NOT NULL, model TEXT NOT NULL, prompt_version INTEGER NOT NULL,"
                        + " style_revision INTEGER NOT NULL, glossary_revision INTEGER NOT NULL, revision INTEGER NOT NULL,"
                        + " state TEXT NOT NULL, text TEXT, updated INTEGER NOT NULL,"
                        + " PRIMARY KEY(chapter_id, passage_index, source_revision, model, prompt_version,"
                        + " style_revision, glossary_revision))");
                db.execSQL("CREATE TABLE audio(chapter_id INTEGER NOT NULL, passage_index INTEGER NOT NULL,"
                        + " sentence_index INTEGER NOT NULL, translation_revision INTEGER NOT NULL,"
                        + " pronunciation_revision INTEGER NOT NULL, model_id TEXT NOT NULL, voice_id TEXT NOT NULL,"
                        + " file TEXT NOT NULL, duration_ms INTEGER NOT NULL, created INTEGER NOT NULL,"
                        + " PRIMARY KEY(chapter_id, passage_index, sentence_index, translation_revision,"
                        + " pronunciation_revision, model_id, voice_id))");
                db.execSQL("CREATE TABLE glossary(book_id INTEGER NOT NULL, source TEXT NOT NULL,"
                        + " target TEXT NOT NULL, PRIMARY KEY(book_id, source))");
                db.execSQL("CREATE TABLE pronunciation(book_id INTEGER NOT NULL, source TEXT NOT NULL,"
                        + " target TEXT NOT NULL, PRIMARY KEY(book_id, source))");
                db.execSQL("CREATE TABLE bookmarks(id INTEGER PRIMARY KEY AUTOINCREMENT, book_id INTEGER NOT NULL,"
                        + " chapter_id INTEGER NOT NULL, passage_index INTEGER NOT NULL, sentence_index INTEGER NOT NULL,"
                        + " char_offset INTEGER NOT NULL, note TEXT, created INTEGER NOT NULL)");
                db.execSQL("CREATE TABLE resume(book_id INTEGER PRIMARY KEY, chapter_id INTEGER NOT NULL,"
                        + " passage_index INTEGER NOT NULL, sentence_index INTEGER NOT NULL,"
                        + " ms_offset INTEGER NOT NULL, updated INTEGER NOT NULL)");
                db.execSQL("CREATE TABLE usage_log(id INTEGER PRIMARY KEY AUTOINCREMENT, at INTEGER NOT NULL,"
                        + " chapter_id INTEGER, kind TEXT NOT NULL, model TEXT NOT NULL, input_tokens INTEGER NOT NULL,"
                        + " output_tokens INTEGER NOT NULL, thinking_tokens INTEGER NOT NULL,"
                        + " cached_tokens INTEGER NOT NULL, cost REAL NOT NULL)");
                db.execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT NOT NULL)");
                db.execSQL("CREATE TABLE jobs(id INTEGER PRIMARY KEY AUTOINCREMENT, book_id INTEGER, level TEXT NOT NULL,"
                        + " scope TEXT NOT NULL, state TEXT NOT NULL, progress INTEGER NOT NULL DEFAULT 0,"
                        + " total INTEGER NOT NULL DEFAULT 0, detail TEXT, created INTEGER NOT NULL,"
                        + " updated INTEGER NOT NULL, wifi_only INTEGER NOT NULL DEFAULT 1,"
                        + " charging_only INTEGER NOT NULL DEFAULT 0)");
                db.execSQL("CREATE INDEX chapters_book ON chapters(book_id, idx)");
                db.execSQL("CREATE INDEX translations_chapter ON translations(chapter_id, passage_index)");
                db.execSQL("CREATE INDEX audio_chapter ON audio(chapter_id, passage_index)");
                db.execSQL("CREATE INDEX usage_at ON usage_log(at)");
                db.execSQL("CREATE INDEX bookmarks_book ON bookmarks(book_id)");
            }
            if (version < 2) {
                db.execSQL("ALTER TABLE translations ADD COLUMN error_code TEXT");
            }
            if (version < 3) {
                db.delete("audio", null, null);
            }
            if (version < 4) {
                db.execSQL("ALTER TABLE books ADD COLUMN next_url TEXT NOT NULL DEFAULT ''");
                migrateNextUrl();
            }
            db.execSQL("PRAGMA user_version=" + SCHEMA_VERSION);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        if (clearLegacyAudio) deleteTree(new File(filesDir, "audio"));
    }

    /** Moves the old settings.nextUrl field into its own column without rewriting damaged JSON. */
    private void migrateNextUrl() {
        List<Long> ids = new ArrayList<>();
        List<String> rows = new ArrayList<>();
        try (Cursor cursor = db.rawQuery("SELECT id,settings FROM books", null)) {
            while (cursor.moveToNext()) {
                ids.add(cursor.getLong(0));
                rows.add(cursor.getString(1));
            }
        }
        for (int i = 0; i < ids.size(); i++) {
            String raw = rows.get(i);
            if (raw == null || raw.trim().isEmpty()) continue;
            JSONObject parsed;
            try {
                parsed = new JSONObject(raw);
            } catch (JSONException damaged) {
                Log.e("ReadIt", "Keeping damaged settings for book " + ids.get(i), damaged);
                continue;
            }
            String next = parsed.optString("nextUrl", "");
            if (!parsed.has("nextUrl")) continue;
            parsed.remove("nextUrl");
            ContentValues values = new ContentValues();
            values.put("next_url", next == null ? "" : next);
            values.put("settings", parsed.toString());
            db.update("books", values, "id=?", new String[]{Long.toString(ids.get(i))});
        }
    }

    // ------------------------------------------------------------------- metadata

    Context context() { return context; }

    String meta(String key) {
        try (Cursor cursor = db.rawQuery("SELECT value FROM meta WHERE key=?", new String[]{key})) {
            return cursor.moveToFirst() ? cursor.getString(0) : null;
        }
    }

    void setMeta(String key, String value) {
        ContentValues values = new ContentValues();
        values.put("key", key);
        values.put("value", value);
        db.insertWithOnConflict("meta", null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    // ---------------------------------------------------------------------- books

    BookRow addBook(String title, String author, String cover, String source, String kind) {
        long now = System.currentTimeMillis();
        ContentValues values = new ContentValues();
        values.put("title", title == null || title.trim().isEmpty() ? "Untitled" : title.trim());
        values.put("author", author == null ? "" : author);
        values.put("cover", cover);
        values.put("source", source);
        values.put("kind", kind);
        values.put("created", now);
        values.put("last_opened", now);
        values.put("settings", defaultSettings());
        values.put("next_url", "");
        long id = db.insertOrThrow("books", null, values);
        return book(id);
    }

    /** Settings for a new book, seeded from the language defaults in Settings. */
    String defaultSettings() {
        try {
            JSONObject settings = new JSONObject(DEFAULT_SETTINGS);
            android.content.SharedPreferences prefs = context.getSharedPreferences("settings", 0);
            settings.put("sourceLang", validSource(prefs.getString("defaultSourceLang", Language.AUTO)));
            settings.put("targetLang", validTarget(prefs.getString("defaultTargetLang", Language.VI)));
            return settings.toString();
        } catch (JSONException e) {
            return DEFAULT_SETTINGS;
        }
    }

    private static String validSource(String value) {
        for (String source : Language.SOURCES) if (source.equals(value)) return value;
        return Language.AUTO;
    }

    private static String validTarget(String value) {
        for (String target : Language.TARGETS) if (target.equals(value)) return value;
        return Language.VI;
    }

    BookRow book(long id) {
        try (Cursor cursor = db.rawQuery("SELECT id,title,author,cover,source,kind,created,last_opened,settings,next_url"
                + " FROM books WHERE id=?", new String[]{Long.toString(id)})) {
            return cursor.moveToFirst() ? readBook(cursor) : null;
        }
    }

    private static BookRow readBook(Cursor cursor) {
        BookRow row = new BookRow();
        row.id = cursor.getLong(0);
        row.title = cursor.getString(1);
        row.author = cursor.getString(2);
        row.cover = cursor.getString(3);
        row.source = cursor.getString(4);
        row.kind = cursor.getString(5);
        row.created = cursor.getLong(6);
        row.lastOpened = cursor.getLong(7);
        row.settings = cursor.getString(8);
        row.nextUrl = cursor.isNull(9) ? "" : cursor.getString(9);
        return row;
    }

    List<BookRow> books() {
        List<BookRow> result = new ArrayList<>();
        try (Cursor cursor = db.rawQuery("SELECT id,title,author,cover,source,kind,created,last_opened,settings,next_url"
                + " FROM books ORDER BY last_opened DESC", null)) {
            while (cursor.moveToNext()) result.add(readBook(cursor));
        }
        return result;
    }

    void touchBook(long id) {
        ContentValues values = new ContentValues();
        values.put("last_opened", System.currentTimeMillis());
        db.update("books", values, "id=?", new String[]{Long.toString(id)});
    }

    private String settingsRaw(long bookId) {
        try (Cursor cursor = db.rawQuery("SELECT settings FROM books WHERE id=?",
                new String[]{Long.toString(bookId)})) {
            return cursor.moveToFirst() ? cursor.getString(0) : null;
        }
    }

    JSONObject settings(BookRow book) {
        String raw = book == null ? null : settingsRaw(book.id);
        if (raw == null && book != null) raw = book.settings;
        try {
            return SettingsMerge.parse(raw, DEFAULT_SETTINGS);
        } catch (JSONException e) {
            Log.e("ReadIt", "Keeping damaged settings for book " + (book == null ? 0 : book.id), e);
            try {
                return new JSONObject(DEFAULT_SETTINGS);
            } catch (JSONException impossible) {
                throw new AssertionError(impossible);
            }
        }
    }

    /** Applies only the supplied keys to the latest stored settings under a lock. */
    synchronized void updateSettings(long bookId, JSONObject changes) throws JSONException {
        String current = settingsRaw(bookId);
        if (current == null) throw new JSONException("Book not found.");
        String merged = SettingsMerge.merge(current, DEFAULT_SETTINGS, changes);
        ContentValues values = new ContentValues();
        values.put("settings", merged);
        db.update("books", values, "id=?", new String[]{Long.toString(bookId)});
    }

    synchronized void updateSetting(long bookId, String key, Object value) throws JSONException {
        JSONObject changes = new JSONObject();
        changes.put(key, value);
        updateSettings(bookId, changes);
    }

    String nextUrl(long bookId) {
        try (Cursor cursor = db.rawQuery("SELECT next_url FROM books WHERE id=?",
                new String[]{Long.toString(bookId)})) {
            if (!cursor.moveToFirst() || cursor.isNull(0)) return "";
            String value = cursor.getString(0);
            return value == null ? "" : value;
        }
    }

    void setNextUrl(long bookId, String url) {
        ContentValues values = new ContentValues();
        values.put("next_url", url == null ? "" : url);
        db.update("books", values, "id=?", new String[]{Long.toString(bookId)});
    }

    void updateBookDetails(long id, String title, String author, String cover) {
        ContentValues values = new ContentValues();
        values.put("title", title);
        values.put("author", author);
        values.put("cover", cover);
        db.update("books", values, "id=?", new String[]{Long.toString(id)});
    }

    synchronized void deleteBook(long id) {
        List<ChapterRow> chapters = chapters(id);
        db.beginTransaction();
        try {
            for (ChapterRow chapter : chapters) {
                db.delete("translations", "chapter_id=?", new String[]{Long.toString(chapter.id)});
                db.delete("audio", "chapter_id=?", new String[]{Long.toString(chapter.id)});
            }
            db.delete("chapters", "book_id=?", new String[]{Long.toString(id)});
            db.delete("bookmarks", "book_id=?", new String[]{Long.toString(id)});
            db.delete("resume", "book_id=?", new String[]{Long.toString(id)});
            db.delete("glossary", "book_id=?", new String[]{Long.toString(id)});
            db.delete("pronunciation", "book_id=?", new String[]{Long.toString(id)});
            db.delete("jobs", "book_id=?", new String[]{Long.toString(id)});
            db.delete("books", "id=?", new String[]{Long.toString(id)});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        deleteTree(new File(new File(filesDir, "books"), Long.toString(id)));
        for (ChapterRow chapter : chapters) {
            deleteTree(new File(new File(filesDir, "audio"), Long.toString(chapter.id)));
            Durations.invalidate(chapter.id);
        }
        File cover = new File(new File(filesDir, "covers"), id + ".img");
        if (cover.isFile() && !cover.delete()) cover.deleteOnExit();
        File artwork = new File(new File(filesDir, "artwork"), id + ".img");
        if (artwork.isFile() && !artwork.delete()) artwork.deleteOnExit();
        synchronized (textCache) { textCache.clear(); }
    }

    /** Removes audio directories left behind by older deletes or an interrupted import. */
    private void cleanupOrphanAudio() {
        File root = new File(filesDir, "audio");
        File[] children = root.listFiles();
        if (children == null) return;
        Set<String> chapters = new HashSet<>();
        try (Cursor cursor = db.rawQuery("SELECT id FROM chapters", null)) {
            while (cursor.moveToNext()) chapters.add(cursor.getString(0));
        }
        for (File child : children) {
            if (!child.isDirectory() || !child.getName().matches("[0-9]+")) continue;
            if (!chapters.contains(child.getName())) deleteTree(child);
        }
    }

    // ------------------------------------------------------------------- chapters

    synchronized ChapterRow addChapter(long bookId, int index, String title, String sourceUrl, String text)
            throws IOException {
        String normalized = Passages.normalize(text);
        if (normalized.isEmpty()) throw new IOException("This chapter has no text.");
        String revision = Passages.sha256(normalized);
        long now = System.currentTimeMillis();
        if (book(bookId) == null) throw new IOException("The book was deleted.");
        db.beginTransaction();
        long id;
        try {
            ContentValues values = new ContentValues();
            values.put("book_id", bookId);
            values.put("idx", index);
            values.put("title", title == null || title.trim().isEmpty() ? "Chapter " + (index + 1) : title.trim());
            values.put("source_url", sourceUrl);
            values.put("source_revision", revision);
            values.put("state", "downloaded");
            values.put("text_file", "");
            id = db.insertOrThrow("chapters", null, values);
            File directory = new File(new File(filesDir, "books"), Long.toString(bookId));
            if (!directory.mkdirs() && !directory.isDirectory()) throw new IOException("Cannot create book storage");
            File target = new File(directory, id + ".txt");
            File temporary = new File(directory, id + ".txt.tmp");
            try (FileOutputStream out = new FileOutputStream(temporary)) {
                out.write(normalized.getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            try {
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomic) {
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            } finally {
                temporary.delete();
            }
            values.clear();
            values.put("text_file", "books/" + bookId + "/" + id + ".txt");
            db.update("chapters", values, "id=?", new String[]{Long.toString(id)});
            db.setTransactionSuccessful();
        } catch (IOException | RuntimeException e) {
            throw e;
        } finally {
            db.endTransaction();
        }
        synchronized (textCache) { textCache.remove(Long.toString(id)); }
        return chapter(id);
    }

    ChapterRow chapter(long id) {
        try (Cursor cursor = db.rawQuery("SELECT id,book_id,idx,title,source_url,source_revision,state,text_file"
                + " FROM chapters WHERE id=?", new String[]{Long.toString(id)})) {
            return cursor.moveToFirst() ? readChapter(cursor) : null;
        }
    }

    private static ChapterRow readChapter(Cursor cursor) {
        ChapterRow row = new ChapterRow();
        row.id = cursor.getLong(0);
        row.bookId = cursor.getLong(1);
        row.index = cursor.getInt(2);
        row.title = cursor.getString(3);
        row.sourceUrl = cursor.getString(4);
        row.sourceRevision = cursor.getString(5);
        row.state = cursor.getString(6);
        row.textFile = cursor.getString(7);
        return row;
    }

    List<ChapterRow> chapters(long bookId) {
        List<ChapterRow> result = new ArrayList<>();
        try (Cursor cursor = db.rawQuery("SELECT id,book_id,idx,title,source_url,source_revision,state,text_file"
                + " FROM chapters WHERE book_id=? ORDER BY idx", new String[]{Long.toString(bookId)})) {
            while (cursor.moveToNext()) result.add(readChapter(cursor));
        }
        return result;
    }

    String chapterText(ChapterRow chapter) throws IOException {
        String key = Long.toString(chapter.id);
        synchronized (textCache) {
            String cached = textCache.get(key);
            if (cached != null) return cached;
        }
        File file = new File(filesDir, chapter.textFile);
        if (!file.isFile()) throw new IOException("Chapter text is missing. Import the book again.");
        String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        synchronized (textCache) { textCache.put(key, text); }
        return text;
    }

    List<String> passages(ChapterRow chapter) throws IOException {
        return Passages.split(chapterText(chapter));
    }

    void setChapterState(long chapterId, String state) {
        ContentValues values = new ContentValues();
        values.put("state", state);
        db.update("chapters", values, "id=?", new String[]{Long.toString(chapterId)});
    }

    // ---------------------------------------------------------------- translations

    long nextRevision() {
        synchronized (this) {
            long current;
            try {
                current = Long.parseLong(meta("translation_revision") == null ? "0" : meta("translation_revision"));
            } catch (NumberFormatException e) {
                current = 0;
            }
            setMeta("translation_revision", Long.toString(current + 1));
            return current + 1;
        }
    }

    Translation translation(long chapterId, int passageIndex, String sourceRevision, String model,
                            int promptVersion, long styleRevision, long glossaryRevision) {
        try (Cursor cursor = db.rawQuery("SELECT revision,state,text,updated,error_code FROM translations"
                        + " WHERE chapter_id=? AND passage_index=? AND source_revision=? AND model=?"
                        + " AND prompt_version=? AND style_revision=? AND glossary_revision=?",
                new String[]{Long.toString(chapterId), Integer.toString(passageIndex), sourceRevision, model,
                        Integer.toString(promptVersion), Long.toString(styleRevision), Long.toString(glossaryRevision)})) {
            if (!cursor.moveToFirst()) return null;
            Translation translation = new Translation();
            translation.revision = cursor.getLong(0);
            translation.state = cursor.getString(1);
            translation.text = cursor.isNull(2) ? null : cursor.getString(2);
            translation.updated = cursor.getLong(3);
            translation.errorCode = cursor.isNull(4) ? null : cursor.getString(4);
            return translation;
        }
    }

    /**
     * Marks one identity pending for a single attempt. An existing row keeps its revision and
     * any previous text (manual/done fallback) until the attempt either succeeds (new
     * revision) or fails (error code + fallback text), so offline/cancelled attempts never
     * destroy text the user already has.
     */
    synchronized long beginTranslation(long chapterId, int passageIndex, String sourceRevision, String model,
                                       int promptVersion, long styleRevision, long glossaryRevision) {
        if (chapter(chapterId) == null) return -1;
        Translation existing = translation(chapterId, passageIndex, sourceRevision, model, promptVersion,
                styleRevision, glossaryRevision);
        ContentValues values = new ContentValues();
        values.put("state", "pending");
        values.putNull("error_code");
        values.put("updated", System.currentTimeMillis());
        String where = "chapter_id=? AND passage_index=? AND source_revision=? AND model=? AND prompt_version=?"
                + " AND style_revision=? AND glossary_revision=?";
        String[] args = {Long.toString(chapterId), Integer.toString(passageIndex), sourceRevision, model,
                Integer.toString(promptVersion), Long.toString(styleRevision), Long.toString(glossaryRevision)};
        if (existing != null) {
            values.put("revision", existing.revision);
            if (existing.text == null) values.putNull("text"); else values.put("text", existing.text);
            db.update("translations", values, where, args);
            return existing.revision;
        }
        long revision = nextRevision();
        values.put("chapter_id", chapterId);
        values.put("passage_index", passageIndex);
        values.put("source_revision", sourceRevision);
        values.put("model", model);
        values.put("prompt_version", promptVersion);
        values.put("style_revision", styleRevision);
        values.put("glossary_revision", glossaryRevision);
        values.put("revision", revision);
        values.putNull("text");
        db.insertWithOnConflict("translations", null, values, SQLiteDatabase.CONFLICT_REPLACE);
        return revision;
    }

    /** Kept for compatibility; does not change revision. New code uses complete/failTranslation. */
    void finishTranslation(long chapterId, int passageIndex, String sourceRevision, String model,
                           int promptVersion, long styleRevision, long glossaryRevision,
                           String state, String text) {
        finishTranslation(chapterId, passageIndex, sourceRevision, model, promptVersion, styleRevision,
                glossaryRevision, state, text, "failed".equals(state) ? ErrorCodes.E999 : null);
    }

    synchronized void finishTranslation(long chapterId, int passageIndex, String sourceRevision, String model,
                                        int promptVersion, long styleRevision, long glossaryRevision,
                                        String state, String text, String errorCode) {
        ContentValues values = new ContentValues();
        values.put("state", state);
        if (text == null) values.putNull("text"); else values.put("text", text);
        if (errorCode == null) values.putNull("error_code"); else values.put("error_code", errorCode);
        values.put("updated", System.currentTimeMillis());
        db.update("translations", values,
                "chapter_id=? AND passage_index=? AND source_revision=? AND model=? AND prompt_version=?"
                        + " AND style_revision=? AND glossary_revision=?",
                new String[]{Long.toString(chapterId), Integer.toString(passageIndex), sourceRevision, model,
                        Integer.toString(promptVersion), Long.toString(styleRevision), Long.toString(glossaryRevision)});
    }

    /**
     * Completes a pending attempt with a new revision. Text/revision are only installed if the
     * row is still the pending attempt this request started; a race with a manual edit keeps
     * the newer edit and returns -1.
     */
    synchronized long completeTranslation(long chapterId, int passageIndex, String sourceRevision, String model,
                                          int promptVersion, long styleRevision, long glossaryRevision,
                                          long expectedRevision, String text) {
        long revision = nextRevision();
        ContentValues values = new ContentValues();
        values.put("revision", revision);
        values.put("state", "done");
        values.put("text", text);
        values.putNull("error_code");
        values.put("updated", System.currentTimeMillis());
        int updated = db.update("translations", values, translationWherePending(expectedRevision),
                translationArgs(chapterId, passageIndex, sourceRevision, model, promptVersion,
                        styleRevision, glossaryRevision, expectedRevision));
        return updated == 1 ? revision : -1;
    }

    /** Persists a safe error while keeping any earlier text, revision and failure fallback. */
    synchronized boolean failTranslation(long chapterId, int passageIndex, String sourceRevision, String model,
                                         int promptVersion, long styleRevision, long glossaryRevision,
                                         long expectedRevision, String errorCode) {
        ContentValues values = new ContentValues();
        values.put("state", "failed");
        values.put("error_code", ErrorCodes.normalize(errorCode));
        values.put("updated", System.currentTimeMillis());
        int updated = db.update("translations", values, translationWherePending(expectedRevision),
                translationArgs(chapterId, passageIndex, sourceRevision, model, promptVersion,
                        styleRevision, glossaryRevision, expectedRevision));
        return updated == 1;
    }

    /** Restores the row after a cancelled attempt (delete a new pending row, restore a retry). */
    synchronized void restoreTranslation(long chapterId, int passageIndex, String sourceRevision, String model,
                                         int promptVersion, long styleRevision, long glossaryRevision,
                                         long expectedRevision, Translation previous) {
        String where = translationWherePending(expectedRevision);
        String[] args = translationArgs(chapterId, passageIndex, sourceRevision, model, promptVersion,
                styleRevision, glossaryRevision, expectedRevision);
        if (previous == null) {
            db.delete("translations", where, args);
            return;
        }
        ContentValues values = new ContentValues();
        values.put("state", previous.state);
        if (previous.errorCode == null) values.putNull("error_code");
        else values.put("error_code", previous.errorCode);
        values.put("updated", previous.updated);
        db.update("translations", values, where, args);
    }

    private static String translationWherePending(long expectedRevision) {
        return "chapter_id=? AND passage_index=? AND source_revision=? AND model=? AND prompt_version=?"
                + " AND style_revision=? AND glossary_revision=? AND revision=? AND state='pending'";
    }

    private static String[] translationArgs(long chapterId, int passageIndex, String sourceRevision, String model,
                                            int promptVersion, long styleRevision, long glossaryRevision,
                                            long expectedRevision) {
        return new String[]{Long.toString(chapterId), Integer.toString(passageIndex), sourceRevision, model,
                Integer.toString(promptVersion), Long.toString(styleRevision), Long.toString(glossaryRevision),
                Long.toString(expectedRevision)};
    }

    synchronized Translation manualEdit(long chapterId, int passageIndex, String sourceRevision, String model,
                                        int promptVersion, long styleRevision, long glossaryRevision, String text) {
        Translation existing = translation(chapterId, passageIndex, sourceRevision, model, promptVersion,
                styleRevision, glossaryRevision);
        long revision = nextRevision();
        ContentValues values = new ContentValues();
        values.put("revision", revision);
        values.put("state", "done");
        values.put("text", text);
        values.putNull("error_code");
        values.put("updated", System.currentTimeMillis());
        String identity = "chapter_id=? AND passage_index=? AND source_revision=? AND model=? AND prompt_version=?"
                + " AND style_revision=? AND glossary_revision=?";
        String[] args = {Long.toString(chapterId), Integer.toString(passageIndex), sourceRevision, model,
                Integer.toString(promptVersion), Long.toString(styleRevision), Long.toString(glossaryRevision)};
        boolean updated = false;
        if (existing != null) {
            updated = db.update("translations", values, identity + " AND revision=?",
                    append(args, Long.toString(existing.revision))) == 1;
            if (!updated) {
                Translation latest = translation(chapterId, passageIndex, sourceRevision, model, promptVersion,
                        styleRevision, glossaryRevision);
                if (latest != null) {
                    updated = db.update("translations", values, identity + " AND revision=?",
                            append(args, Long.toString(latest.revision))) == 1;
                }
            }
        }
        if (!updated) {
            values.put("chapter_id", chapterId);
            values.put("passage_index", passageIndex);
            values.put("source_revision", sourceRevision);
            values.put("model", model);
            values.put("prompt_version", promptVersion);
            values.put("style_revision", styleRevision);
            values.put("glossary_revision", glossaryRevision);
            db.insertWithOnConflict("translations", null, values, SQLiteDatabase.CONFLICT_REPLACE);
        }
        Translation translation = new Translation();
        translation.revision = revision;
        translation.state = "done";
        translation.text = text;
        translation.errorCode = null;
        translation.updated = System.currentTimeMillis();
        return translation;
    }

    private static String[] append(String[] args, String value) {
        String[] extended = new String[args.length + 1];
        System.arraycopy(args, 0, extended, 0, args.length);
        extended[args.length] = value;
        return extended;
    }

    void deleteTranslation(long chapterId, int passageIndex) {
        db.delete("translations", "chapter_id=? AND passage_index=?",
                new String[]{Long.toString(chapterId), Integer.toString(passageIndex)});
    }

    /** Deletes only one language/profile identity; other languages keep their rows. */
    void deleteTranslation(long chapterId, int passageIndex, String model, int promptVersion,
                           long styleRevision, long glossaryRevision) {
        db.delete("translations",
                "chapter_id=? AND passage_index=? AND model=? AND prompt_version=?"
                        + " AND style_revision=? AND glossary_revision=?",
                new String[]{Long.toString(chapterId), Integer.toString(passageIndex), model,
                        Integer.toString(promptVersion), Long.toString(styleRevision), Long.toString(glossaryRevision)});
    }

    // ------------------------------------------------------------------------ audio

    File audioFile(String relative) {
        return new File(filesDir, relative);
    }

    AudioRow audio(long chapterId, int passageIndex, int sentenceIndex, long translationRevision,
                   long pronunciationRevision, String modelId, String voiceId) {
        try (Cursor cursor = db.rawQuery("SELECT chapter_id,passage_index,sentence_index,translation_revision,"
                        + " pronunciation_revision,model_id,voice_id,file,duration_ms FROM audio"
                        + " WHERE chapter_id=? AND passage_index=? AND sentence_index=? AND translation_revision=?"
                        + " AND pronunciation_revision=? AND model_id=? AND voice_id=?",
                new String[]{Long.toString(chapterId), Integer.toString(passageIndex), Integer.toString(sentenceIndex),
                        Long.toString(translationRevision), Long.toString(pronunciationRevision), modelId, voiceId})) {
            return cursor.moveToFirst() ? readAudio(cursor) : null;
        }
    }

    private static AudioRow readAudio(Cursor cursor) {
        AudioRow row = new AudioRow();
        row.chapterId = cursor.getLong(0);
        row.passageIndex = cursor.getInt(1);
        row.sentenceIndex = cursor.getInt(2);
        row.translationRevision = cursor.getLong(3);
        row.pronunciationRevision = cursor.getLong(4);
        row.modelId = cursor.getString(5);
        row.voiceId = cursor.getString(6);
        row.file = cursor.getString(7);
        row.durationMs = cursor.getInt(8);
        return row;
    }

    /** Cached audio rows for a chapter in narration order (used to draw real waveforms). */
    List<AudioRow> chapterAudio(long chapterId) {
        List<AudioRow> rows = new ArrayList<>();
        try (Cursor cursor = db.rawQuery("SELECT chapter_id,passage_index,sentence_index,translation_revision,"
                + "pronunciation_revision,model_id,voice_id,file,duration_ms FROM audio WHERE chapter_id=?"
                + " ORDER BY passage_index,sentence_index", new String[]{Long.toString(chapterId)})) {
            while (cursor.moveToNext()) rows.add(readAudio(cursor));
        }
        return rows;
    }

    int chapterAudioCount(long chapterId) {
        try (Cursor cursor = db.rawQuery("SELECT COUNT(*) FROM audio WHERE chapter_id=?",
                new String[]{Long.toString(chapterId)})) {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        }
    }

    List<AudioRow> passageAudio(long chapterId, int passageIndex, long translationRevision,
                                long pronunciationRevision, String modelId, String voiceId) {
        List<AudioRow> result = new ArrayList<>();
        try (Cursor cursor = db.rawQuery("SELECT chapter_id,passage_index,sentence_index,translation_revision,"
                        + " pronunciation_revision,model_id,voice_id,file,duration_ms FROM audio"
                        + " WHERE chapter_id=? AND passage_index=? AND translation_revision=?"
                        + " AND pronunciation_revision=? AND model_id=? AND voice_id=? ORDER BY sentence_index",
                new String[]{Long.toString(chapterId), Integer.toString(passageIndex),
                        Long.toString(translationRevision), Long.toString(pronunciationRevision), modelId, voiceId})) {
            while (cursor.moveToNext()) result.add(readAudio(cursor));
        }
        return result;
    }

    synchronized void saveAudio(AudioRow row) {
        if (chapter(row.chapterId) == null) {
            File stale = new File(filesDir, row.file == null ? "" : row.file);
            if (stale.isFile() && !stale.delete()) stale.deleteOnExit();
            File directory = stale.getParentFile();
            File[] remaining = directory == null ? null : directory.listFiles();
            if (remaining != null && remaining.length == 0) directory.delete();
            return;
        }
        ContentValues values = new ContentValues();
        values.put("chapter_id", row.chapterId);
        values.put("passage_index", row.passageIndex);
        values.put("sentence_index", row.sentenceIndex);
        values.put("translation_revision", row.translationRevision);
        values.put("pronunciation_revision", row.pronunciationRevision);
        values.put("model_id", row.modelId);
        values.put("voice_id", row.voiceId);
        values.put("file", row.file);
        values.put("duration_ms", row.durationMs);
        values.put("created", System.currentTimeMillis());
        db.insertWithOnConflict("audio", null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    void deleteAudio(long chapterId, int passageIndex) {
        db.delete("audio", "chapter_id=? AND passage_index=?",
                new String[]{Long.toString(chapterId), Integer.toString(passageIndex)});
    }

    // --------------------------------------------------------------------- glossary

    List<Entry> glossary(long bookId) {
        List<Entry> result = new ArrayList<>();
        try (Cursor cursor = db.rawQuery("SELECT source,target FROM glossary WHERE book_id=? ORDER BY source",
                new String[]{Long.toString(bookId)})) {
            while (cursor.moveToNext()) result.add(new Entry(cursor.getString(0), cursor.getString(1)));
        }
        return result;
    }

    void setGlossary(long bookId, String source, String target) {
        if (source == null || source.trim().isEmpty()) return;
        ContentValues values = new ContentValues();
        values.put("book_id", bookId);
        values.put("source", source.trim());
        values.put("target", target == null ? "" : target.trim());
        db.insertWithOnConflict("glossary", null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    void deleteGlossary(long bookId, String source) {
        db.delete("glossary", "book_id=? AND source=?", new String[]{Long.toString(bookId), source});
    }

    long glossaryRevision(long bookId) {
        StringBuilder canonical = new StringBuilder();
        for (Entry entry : glossary(bookId)) canonical.append(entry.source).append('=').append(entry.target).append('\n');
        return Passages.revision(canonical.toString());
    }

    // ---------------------------------------------------------------- pronunciation

    /** Only the entries owned by this book (0 = global), without inherited global entries. */
    List<Entry> ownPronunciations(long bookId) {
        List<Entry> result = new ArrayList<>();
        try (Cursor cursor = db.rawQuery("SELECT source,target FROM pronunciation WHERE book_id=? ORDER BY source",
                new String[]{Long.toString(bookId)})) {
            while (cursor.moveToNext()) result.add(new Entry(cursor.getString(0), cursor.getString(1)));
        }
        return result;
    }

    /** Global entries plus this book's case-sensitive, canonically equivalent overrides. */
    List<Entry> pronunciations(long bookId) {
        List<Entry> result = new ArrayList<>();
        for (Map.Entry<String, String> entry : pronunciationEntries(bookId).entrySet())
            result.add(new Entry(entry.getKey(), entry.getValue()));
        return result;
    }

    Pronunciation pronunciation(long bookId) {
        return new Pronunciation(pronunciationEntries(bookId));
    }

    private Map<String, String> pronunciationEntries(long bookId) {
        Map<String, String> merged = new LinkedHashMap<>();
        for (long id : bookId == 0 ? new long[]{0} : new long[]{0, bookId}) {
            for (Entry entry : ownPronunciations(id)) {
                String key = Pronunciation.canonicalSource(entry.source);
                String value = Pronunciation.canonicalTarget(entry.target);
                if (key != null && value != null) merged.put(key, value);
            }
        }
        return merged;
    }

    boolean setPronunciation(long bookId, String source, String target) {
        String key = Pronunciation.canonicalSource(source);
        String value = Pronunciation.canonicalTarget(target);
        if (key == null || value == null) return false;
        db.beginTransaction();
        try {
            // Collapse legacy NFC/NFD or apostrophe-equivalent rows only in this scope.
            for (Entry entry : ownPronunciations(bookId)) {
                if (!entry.source.equals(key) && key.equals(Pronunciation.canonicalSource(entry.source)))
                    deletePronunciation(bookId, entry.source);
            }
            ContentValues values = new ContentValues();
            values.put("book_id", bookId);
            values.put("source", key);
            values.put("target", value);
            db.insertWithOnConflict("pronunciation", null, values, SQLiteDatabase.CONFLICT_REPLACE);
            db.setTransactionSuccessful();
            return true;
        } finally {
            db.endTransaction();
        }
    }

    void deletePronunciation(long bookId, String source) {
        db.delete("pronunciation", "book_id=? AND source=?", new String[]{Long.toString(bookId), source});
    }

    // -------------------------------------------------------------------- bookmarks

    long addBookmark(long bookId, long chapterId, int passageIndex, int sentenceIndex, int charOffset, String note) {
        ContentValues values = new ContentValues();
        values.put("book_id", bookId);
        values.put("chapter_id", chapterId);
        values.put("passage_index", passageIndex);
        values.put("sentence_index", sentenceIndex);
        values.put("char_offset", charOffset);
        values.put("note", note);
        values.put("created", System.currentTimeMillis());
        return db.insertOrThrow("bookmarks", null, values);
    }

    void updateBookmarkNote(long id, String note) {
        ContentValues values = new ContentValues();
        values.put("note", note);
        db.update("bookmarks", values, "id=?", new String[]{Long.toString(id)});
    }

    List<Bookmark> bookmarks(long bookId) {
        List<Bookmark> result = new ArrayList<>();
        try (Cursor cursor = db.rawQuery("SELECT id,book_id,chapter_id,passage_index,sentence_index,char_offset,note,created"
                + " FROM bookmarks WHERE book_id=? ORDER BY created DESC", new String[]{Long.toString(bookId)})) {
            while (cursor.moveToNext()) {
                Bookmark bookmark = new Bookmark();
                bookmark.id = cursor.getLong(0);
                bookmark.bookId = cursor.getLong(1);
                bookmark.chapterId = cursor.getLong(2);
                bookmark.passageIndex = cursor.getInt(3);
                bookmark.sentenceIndex = cursor.getInt(4);
                bookmark.charOffset = cursor.getInt(5);
                bookmark.note = cursor.isNull(6) ? "" : cursor.getString(6);
                bookmark.created = cursor.getLong(7);
                result.add(bookmark);
            }
        }
        return result;
    }

    void deleteBookmark(long id) {
        db.delete("bookmarks", "id=?", new String[]{Long.toString(id)});
    }

    // ----------------------------------------------------------------------- resume

    void setResume(long bookId, long chapterId, int passageIndex, int sentenceIndex, long msOffset) {
        ContentValues values = new ContentValues();
        values.put("book_id", bookId);
        values.put("chapter_id", chapterId);
        values.put("passage_index", passageIndex);
        values.put("sentence_index", sentenceIndex);
        values.put("ms_offset", msOffset);
        values.put("updated", System.currentTimeMillis());
        db.insertWithOnConflict("resume", null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    ResumeRow resume(long bookId) {
        try (Cursor cursor = db.rawQuery("SELECT book_id,chapter_id,passage_index,sentence_index,ms_offset"
                + " FROM resume WHERE book_id=?", new String[]{Long.toString(bookId)})) {
            if (!cursor.moveToFirst()) return null;
            ResumeRow row = new ResumeRow();
            row.bookId = cursor.getLong(0);
            row.chapterId = cursor.getLong(1);
            row.passageIndex = cursor.getInt(2);
            row.sentenceIndex = cursor.getInt(3);
            row.msOffset = cursor.getLong(4);
            return row;
        }
    }

    // ------------------------------------------------------------------------ usage

    void recordUsage(long chapterId, String kind, int input, int output, int thinking, int cached, double cost) {
        ContentValues values = new ContentValues();
        values.put("at", System.currentTimeMillis());
        values.put("chapter_id", chapterId);
        values.put("kind", kind);
        values.put("model", Gemini.MODEL);
        values.put("input_tokens", input);
        values.put("output_tokens", output);
        values.put("thinking_tokens", thinking);
        values.put("cached_tokens", cached);
        values.put("cost", cost);
        db.insertOrThrow("usage_log", null, values);
    }

    long monthStart(int monthsAgo) {
        Calendar calendar = Calendar.getInstance();
        calendar.add(Calendar.MONTH, -monthsAgo);
        calendar.set(Calendar.DAY_OF_MONTH, 1);
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar.getTimeInMillis();
    }

    double spendSince(long since) {
        try (Cursor cursor = db.rawQuery("SELECT COALESCE(SUM(cost),0) FROM usage_log WHERE at>=?",
                new String[]{Long.toString(since)})) {
            return cursor.moveToFirst() ? cursor.getDouble(0) : 0;
        }
    }

    UsageRow usageSince(long since) {
        UsageRow usage = new UsageRow();
        try (Cursor cursor = db.rawQuery("SELECT COUNT(*),COALESCE(SUM(input_tokens),0),COALESCE(SUM(output_tokens),0),"
                        + "COALESCE(SUM(thinking_tokens),0),COALESCE(SUM(cached_tokens),0),COALESCE(SUM(cost),0)"
                        + " FROM usage_log WHERE at>=?", new String[]{Long.toString(since)})) {
            if (cursor.moveToFirst()) {
                usage.inputTokens = cursor.getInt(1);
                usage.outputTokens = cursor.getInt(2);
                usage.thinkingTokens = cursor.getInt(3);
                usage.cachedTokens = cursor.getInt(4);
                usage.cost = cursor.getDouble(5);
            }
        }
        return usage;
    }

    int cachedRequestsSince(long since) {
        try (Cursor cursor = db.rawQuery("SELECT COUNT(*) FROM usage_log WHERE at>=? AND cached_tokens>0",
                new String[]{Long.toString(since)})) {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        }
    }

    // ------------------------------------------------------------------------- jobs

    long enqueueJob(long bookId, String level, String scope, boolean wifiOnly, boolean chargingOnly) {
        ContentValues values = new ContentValues();
        values.put("book_id", bookId);
        values.put("level", level);
        values.put("scope", scope);
        values.put("state", "queued");
        values.put("progress", 0);
        values.put("total", 0);
        values.put("detail", "");
        values.put("created", System.currentTimeMillis());
        values.put("updated", System.currentTimeMillis());
        values.put("wifi_only", wifiOnly ? 1 : 0);
        values.put("charging_only", chargingOnly ? 1 : 0);
        return db.insertOrThrow("jobs", null, values);
    }

    JobRow job(long id) {
        try (Cursor cursor = db.rawQuery("SELECT id,book_id,level,scope,state,progress,total,detail,created,updated,"
                + "wifi_only,charging_only FROM jobs WHERE id=?", new String[]{Long.toString(id)})) {
            return cursor.moveToFirst() ? readJob(cursor) : null;
        }
    }

    private static JobRow readJob(Cursor cursor) {
        JobRow row = new JobRow();
        row.id = cursor.getLong(0);
        row.bookId = cursor.getLong(1);
        row.level = cursor.getString(2);
        row.scope = cursor.getString(3);
        row.state = cursor.getString(4);
        row.progress = cursor.getInt(5);
        row.total = cursor.getInt(6);
        row.detail = cursor.getString(7);
        row.created = cursor.getLong(8);
        row.updated = cursor.getLong(9);
        row.wifiOnly = cursor.getInt(10) != 0;
        row.chargingOnly = cursor.getInt(11) != 0;
        return row;
    }

    List<JobRow> jobs() {
        List<JobRow> result = new ArrayList<>();
        try (Cursor cursor = db.rawQuery("SELECT id,book_id,level,scope,state,progress,total,detail,created,updated,"
                + "wifi_only,charging_only FROM jobs ORDER BY created DESC", null)) {
            while (cursor.moveToNext()) result.add(readJob(cursor));
        }
        return result;
    }

    void updateJob(long id, String state, int progress, int total, String detail) {
        ContentValues values = new ContentValues();
        values.put("state", state);
        values.put("progress", progress);
        values.put("total", total);
        values.put("detail", detail == null ? "" : detail);
        values.put("updated", System.currentTimeMillis());
        db.update("jobs", values, "id=?", new String[]{Long.toString(id)});
    }

    JobRow nextRunnableJob(Set<String> activeLevels) {
        for (JobRow job : jobs()) {
            if (job.state.equals("running") || job.state.equals("queued")) {
                if (activeLevels.contains(job.level)) continue;
                return job;
            }
        }
        return null;
    }

    void deleteJob(long id) {
        db.delete("jobs", "id=?", new String[]{Long.toString(id)});
    }

    // ------------------------------------------------------------------------ sizes

    long bookSize(long bookId) {
        long total = 0;
        for (ChapterRow chapter : chapters(bookId)) {
            File text = new File(filesDir, chapter.textFile);
            if (text.isFile()) total += text.length();
            total += audioSize(chapter.id);
        }
        File cover = new File(new File(filesDir, "covers"), bookId + ".img");
        if (cover.isFile()) total += cover.length();
        File artwork = new File(new File(filesDir, "artwork"), bookId + ".img");
        if (artwork.isFile()) total += artwork.length();
        return total;
    }

    private long audioSize(long chapterId) {
        long total = 0;
        try (Cursor cursor = db.rawQuery("SELECT file FROM audio WHERE chapter_id=?",
                new String[]{Long.toString(chapterId)})) {
            while (cursor.moveToNext()) {
                File file = new File(filesDir, cursor.getString(0));
                if (file.isFile()) total += file.length();
            }
        }
        return total;
    }

    long chapterTranslationCount(long chapterId) {
        try (Cursor cursor = db.rawQuery("SELECT COUNT(*) FROM translations WHERE chapter_id=? AND state='done'",
                new String[]{Long.toString(chapterId)})) {
            return cursor.moveToFirst() ? cursor.getLong(0) : 0;
        }
    }

    long translationCount(long bookId) {
        try (Cursor cursor = db.rawQuery("SELECT COUNT(*) FROM translations t JOIN chapters c ON c.id=t.chapter_id"
                + " WHERE c.book_id=? AND t.state='done'", new String[]{Long.toString(bookId)})) {
            return cursor.moveToFirst() ? cursor.getLong(0) : 0;
        }
    }

    long audioCount(long bookId) {
        try (Cursor cursor = db.rawQuery("SELECT COUNT(*) FROM audio a JOIN chapters c ON c.id=a.chapter_id"
                + " WHERE c.book_id=?", new String[]{Long.toString(bookId)})) {
            return cursor.moveToFirst() ? cursor.getLong(0) : 0;
        }
    }

    Set<String> existingAudioKeys(long chapterId, int passageIndex) {
        Set<String> keys = new HashSet<>();
        try (Cursor cursor = db.rawQuery("SELECT sentence_index,translation_revision,pronunciation_revision,model_id,voice_id"
                        + " FROM audio WHERE chapter_id=? AND passage_index=?",
                new String[]{Long.toString(chapterId), Integer.toString(passageIndex)})) {
            while (cursor.moveToNext())
                keys.add(cursor.getInt(0) + ":" + cursor.getLong(1) + ":" + cursor.getLong(2)
                        + ":" + cursor.getString(3) + ":" + cursor.getString(4));
        }
        return keys;
    }

    private static void deleteTree(File file) {
        if (!file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        if (!file.delete()) file.deleteOnExit();
    }

    /** Frees a book's narration audio; text, translations and bookmarks stay. */
    void deleteBookAudio(long bookId) {
        for (ChapterRow chapter : chapters(bookId)) deleteChapterAudio(chapter.id, false);
    }

    /** Frees a book's translations (including edits) and the narration made from them. */
    void deleteBookTranslations(long bookId) {
        for (ChapterRow chapter : chapters(bookId)) {
            deleteChapterAudio(chapter.id, true);
            db.delete("translations", "chapter_id=?", new String[]{Long.toString(chapter.id)});
        }
    }

    private void deleteChapterAudio(long chapterId, boolean translatedOnly) {
        String where = translatedOnly ? "chapter_id=? AND translation_revision>0" : "chapter_id=?";
        String[] args = {Long.toString(chapterId)};
        try (Cursor cursor = db.rawQuery("SELECT file FROM audio WHERE " + where, args)) {
            while (cursor.moveToNext()) {
                File file = new File(filesDir, cursor.getString(0));
                if (file.isFile() && !file.delete()) file.deleteOnExit();
            }
        }
        db.delete("audio", where, args);
        File directory = new File(new File(filesDir, "audio"), Long.toString(chapterId));
        File[] remaining = directory.listFiles();
        if (remaining != null && remaining.length == 0) directory.delete();
    }

    /** Retranslation / edits invalidate cached audio for one passage. */
    void invalidateAudio(long chapterId, int passageIndex) {
        try (Cursor cursor = db.rawQuery("SELECT file FROM audio WHERE chapter_id=? AND passage_index=?",
                new String[]{Long.toString(chapterId), Integer.toString(passageIndex)})) {
            while (cursor.moveToNext()) {
                File file = new File(filesDir, cursor.getString(0));
                if (file.isFile() && !file.delete()) file.deleteOnExit();
            }
        }
        deleteAudio(chapterId, passageIndex);
        File directory = new File(new File(filesDir, "audio"), Long.toString(chapterId));
        File[] remaining = directory.listFiles();
        if (remaining != null && remaining.length == 0) directory.delete();
    }

    /** Removes cached audio for one translation revision, keeping every other language. */
    void invalidateAudio(long chapterId, int passageIndex, long translationRevision) {
        try (Cursor cursor = db.rawQuery("SELECT file FROM audio WHERE chapter_id=? AND passage_index=?"
                        + " AND translation_revision=?",
                new String[]{Long.toString(chapterId), Integer.toString(passageIndex),
                        Long.toString(translationRevision)})) {
            while (cursor.moveToNext()) {
                File file = new File(filesDir, cursor.getString(0));
                if (file.isFile() && !file.delete()) file.deleteOnExit();
            }
        }
        db.delete("audio", "chapter_id=? AND passage_index=? AND translation_revision=?",
                new String[]{Long.toString(chapterId), Integer.toString(passageIndex),
                        Long.toString(translationRevision)});
        File directory = new File(new File(filesDir, "audio"), Long.toString(chapterId));
        File[] remaining = directory.listFiles();
        if (remaining != null && remaining.length == 0) directory.delete();
    }

    List<UsageRow> usageHistory(long since) {
        List<UsageRow> result = new ArrayList<>();
        try (Cursor cursor = db.rawQuery("SELECT at,chapter_id,kind,model,input_tokens,output_tokens,thinking_tokens,"
                        + "cached_tokens,cost FROM usage_log WHERE at>=? ORDER BY at DESC",
                new String[]{Long.toString(since)})) {
            while (cursor.moveToNext()) {
                UsageRow row = new UsageRow();
                row.at = cursor.getLong(0);
                row.chapterId = cursor.getLong(1);
                row.kind = cursor.getString(2);
                row.model = cursor.getString(3);
                row.inputTokens = cursor.getInt(4);
                row.outputTokens = cursor.getInt(5);
                row.thinkingTokens = cursor.getInt(6);
                row.cachedTokens = cursor.getInt(7);
                row.cost = cursor.getDouble(8);
                result.add(row);
            }
        }
        return result;
    }

    String exportJson() throws JSONException {
        JSONObject root = new JSONObject();
        JSONArray books = new JSONArray();
        for (BookRow book : books()) {
            JSONObject item = new JSONObject();
            item.put("title", book.title);
            item.put("author", book.author);
            item.put("cover", book.cover);
            item.put("source", book.source);
            item.put("kind", book.kind);
            item.put("created", book.created);
            item.put("lastOpened", book.lastOpened);
            item.put("settings", settings(book));
            JSONArray chapters = new JSONArray();
            for (ChapterRow chapter : chapters(book.id)) {
                JSONObject entry = new JSONObject();
                entry.put("index", chapter.index);
                entry.put("title", chapter.title);
                entry.put("sourceUrl", chapter.sourceUrl);
                entry.put("sourceRevision", chapter.sourceRevision);
                try {
                    entry.put("text", chapterText(chapter));
                } catch (IOException e) {
                    continue;
                }
                chapters.put(entry);
            }
            item.put("chapters", chapters);
            JSONArray translations = new JSONArray();
            for (ChapterRow chapter : chapters(book.id)) {
                try (Cursor cursor = db.rawQuery("SELECT passage_index,source_revision,model,prompt_version,"
                                + "style_revision,glossary_revision,revision,state,text,updated FROM translations"
                                + " WHERE chapter_id=? AND state='done'", new String[]{Long.toString(chapter.id)})) {
                    while (cursor.moveToNext()) {
                        JSONObject entry = new JSONObject();
                        entry.put("chapterIndex", chapter.index);
                        entry.put("passageIndex", cursor.getInt(0));
                        entry.put("sourceRevision", cursor.getString(1));
                        entry.put("model", cursor.getString(2));
                        entry.put("promptVersion", cursor.getInt(3));
                        entry.put("styleRevision", cursor.getLong(4));
                        entry.put("glossaryRevision", cursor.getLong(5));
                        entry.put("revision", cursor.getLong(6));
                        entry.put("state", cursor.getString(7));
                        entry.put("text", cursor.getString(8));
                        entry.put("updated", cursor.getLong(9));
                        translations.put(entry);
                    }
                }
            }
            item.put("translations", translations);
            JSONArray marks = new JSONArray();
            for (Bookmark bookmark : bookmarks(book.id)) {
                JSONObject entry = new JSONObject();
                for (ChapterRow chapter : chapters(book.id))
                    if (chapter.id == bookmark.chapterId) entry.put("chapterIndex", chapter.index);
                entry.put("passageIndex", bookmark.passageIndex);
                entry.put("sentenceIndex", bookmark.sentenceIndex);
                entry.put("charOffset", bookmark.charOffset);
                entry.put("note", bookmark.note);
                entry.put("created", bookmark.created);
                marks.put(entry);
            }
            item.put("bookmarks", marks);
            JSONArray glossaryEntries = new JSONArray();
            for (Entry entry : glossary(book.id)) {
                JSONObject value = new JSONObject();
                value.put("source", entry.source);
                value.put("target", entry.target);
                glossaryEntries.put(value);
            }
            item.put("glossary", glossaryEntries);
            JSONArray pronunciations = new JSONArray();
            for (Entry entry : ownPronunciations(book.id)) {
                JSONObject value = new JSONObject();
                value.put("source", entry.source);
                value.put("target", entry.target);
                pronunciations.put(value);
            }
            item.put("pronunciation", pronunciations);
            ResumeRow resume = resume(book.id);
            if (resume != null) {
                JSONObject value = new JSONObject();
                for (ChapterRow chapter : chapters(book.id))
                    if (chapter.id == resume.chapterId) value.put("chapterIndex", chapter.index);
                value.put("passageIndex", resume.passageIndex);
                value.put("sentenceIndex", resume.sentenceIndex);
                value.put("msOffset", resume.msOffset);
                item.put("resume", value);
            }
            books.put(item);
        }
        JSONArray global = new JSONArray();
        for (Entry entry : ownPronunciations(0)) {
            JSONObject value = new JSONObject();
            value.put("source", entry.source);
            value.put("target", entry.target);
            global.put(value);
        }
        root.put("version", 1);
        root.put("exported", System.currentTimeMillis());
        root.put("globalPronunciation", global);
        root.put("books", books);
        return root.toString();
    }

    /** Keep the newer revision when both sides contain a translation. */
    int importJson(JSONObject root, File chapterDir) throws IOException, JSONException {
        int imported = 0;
        JSONArray globalPronunciation = root.optJSONArray("globalPronunciation");
        if (globalPronunciation != null) for (int i = 0; i < globalPronunciation.length(); i++) {
            JSONObject entry = globalPronunciation.getJSONObject(i);
            setPronunciation(0, entry.optString("source"), entry.optString("target"));
        }
        JSONArray books = root.getJSONArray("books");
        for (int i = 0; i < books.length(); i++) {
            JSONObject item = books.getJSONObject(i);
            BookRow existing = null;
            for (BookRow candidate : books())
                if (candidate.title.equals(item.optString("title")) && candidate.kind.equals(item.optString("kind"))) {
                    existing = candidate;
                    break;
                }
            BookRow book = existing != null ? existing
                    : addBook(item.optString("title"), item.optString("author"), null, item.optString("source"),
                    item.optString("kind"));
            if (existing != null && item.optLong("lastOpened", 0) > book.lastOpened) {
                ContentValues values = new ContentValues();
                values.put("last_opened", item.optLong("lastOpened", book.lastOpened));
                values.put("settings", item.optJSONObject("settings") == null ? book.settings
                        : item.getJSONObject("settings").toString());
                db.update("books", values, "id=?", new String[]{Long.toString(book.id)});
            }
            JSONArray chapters = item.optJSONArray("chapters");
            if (chapters != null) for (int c = 0; c < chapters.length(); c++) {
                JSONObject entry = chapters.getJSONObject(c);
                int index = entry.getInt("index");
                ChapterRow chapter = null;
                for (ChapterRow candidate : chapters(book.id)) if (candidate.index == index) chapter = candidate;
                if (chapter == null) chapter = addChapter(book.id, index, entry.optString("title"),
                        entry.optString("sourceUrl"), entry.getString("text"));
            }
            JSONArray translations = item.optJSONArray("translations");
            if (translations != null) for (int t = 0; t < translations.length(); t++) {
                JSONObject entry = translations.getJSONObject(t);
                ChapterRow chapter = null;
                for (ChapterRow candidate : chapters(book.id))
                    if (candidate.index == entry.optInt("chapterIndex")) chapter = candidate;
                if (chapter == null) continue;
                Translation current = translation(chapter.id, entry.getInt("passageIndex"),
                        entry.getString("sourceRevision"), entry.getString("model"), entry.getInt("promptVersion"),
                        entry.getLong("styleRevision"), entry.getLong("glossaryRevision"));
                if (current != null && current.revision >= entry.getLong("revision")) continue;
                manualEdit(chapter.id, entry.getInt("passageIndex"), entry.getString("sourceRevision"),
                        entry.getString("model"), entry.getInt("promptVersion"), entry.getLong("styleRevision"),
                        entry.getLong("glossaryRevision"), entry.getString("text"));
                imported++;
            }
            JSONArray marks = item.optJSONArray("bookmarks");
            if (marks != null) for (int m = 0; m < marks.length(); m++) {
                JSONObject entry = marks.getJSONObject(m);
                ChapterRow chapter = null;
                for (ChapterRow candidate : chapters(book.id))
                    if (candidate.index == entry.optInt("chapterIndex")) chapter = candidate;
                if (chapter == null) continue;
                addBookmark(book.id, chapter.id, entry.optInt("passageIndex"), entry.optInt("sentenceIndex"),
                        entry.optInt("charOffset"), entry.optString("note", ""));
            }
            JSONArray glossary = item.optJSONArray("glossary");
            if (glossary != null) for (int g = 0; g < glossary.length(); g++) {
                JSONObject entry = glossary.getJSONObject(g);
                setGlossary(book.id, entry.optString("source"), entry.optString("target"));
            }
            JSONArray pronunciation = item.optJSONArray("pronunciation");
            if (pronunciation != null) for (int p = 0; p < pronunciation.length(); p++) {
                JSONObject entry = pronunciation.getJSONObject(p);
                setPronunciation(book.id, entry.optString("source"), entry.optString("target"));
            }
            JSONObject resume = item.optJSONObject("resume");
            if (resume != null) {
                ChapterRow chapter = null;
                for (ChapterRow candidate : chapters(book.id))
                    if (candidate.index == resume.optInt("chapterIndex")) chapter = candidate;
                if (chapter != null)
                    setResume(book.id, chapter.id, resume.optInt("passageIndex"),
                            resume.optInt("sentenceIndex"), resume.optLong("msOffset"));
            }
        }
        return imported;
    }
}
