package vn.readit;

import android.util.JsonReader;
import android.util.JsonToken;
import android.util.JsonWriter;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Streaming JSON codec for the versioned ReadIt backup format. A v2 archive stores the manifest
 * (version, global pronunciation, book entry names) in library.json and each book in its own zip
 * entry, so neither export nor import has to hold the whole library in memory. Version 1 backups
 * (a single library.json with the books inline) are read through the same streaming codec.
 */
final class BackupFormat {
    static final int VERSION = 2;
    static final String MANIFEST_ENTRY = "library.json";
    /** Per-value bound for streamed entries and imported chapter text; legacy entry is not capped. */
    static final int MAX_STRING_CHARS = 8 * 1024 * 1024;

    static final class BookHeader {
        String uid = "", title = "", author = "", cover = "", coverEntry = "", source = "", kind = "";
        String settings = "", nextUrl = "";
        boolean settingsPresent;
        int chapterCount;
        String firstChapterHash = "";
        long created, lastOpened;
    }

    static final class ChapterData {
        int index;
        String title, sourceUrl, sourceRevision, text;
    }

    static final class TranslationData {
        int chapterIndex, passageIndex, promptVersion;
        long styleRevision, glossaryRevision, revision, updated;
        String sourceRevision, model, state, text, errorCode;
    }

    static final class BookmarkData {
        int chapterIndex, passageIndex, sentenceIndex, charOffset;
        String note;
        long created;
    }

    static final class EntryData {
        String source, target;
        EntryData() {}
        EntryData(String source, String target) { this.source = source; this.target = target; }
    }

    static final class ResumeData {
        int chapterIndex, passageIndex, sentenceIndex;
        long msOffset;
    }

    @FunctionalInterface interface ItemConsumer<T> {
        void accept(T item) throws IOException;
    }

    @FunctionalInterface interface Items<T> {
        void forEach(ItemConsumer<T> consumer) throws IOException;
    }

    static final class BookData {
        String uid, title, author, cover, coverEntry, source, kind, settings, nextUrl;
        long created, lastOpened;
        Items<ChapterData> chapters = consumer -> {};
        Items<TranslationData> translations = consumer -> {};
        Items<BookmarkData> bookmarks = consumer -> {};
        Items<EntryData> glossary = consumer -> {};
        Items<EntryData> pronunciation = consumer -> {};
        ResumeData resume;
    }

    interface Sink {
        void beginBook(BookHeader header) throws IOException;
        void chapter(ChapterData chapter) throws IOException;
        void translation(TranslationData translation) throws IOException;
        void bookmark(BookmarkData bookmark) throws IOException;
        void glossary(EntryData entry) throws IOException;
        void pronunciation(EntryData entry) throws IOException;
        void resume(ResumeData resume) throws IOException;
        void endBook() throws IOException;
        void abortBook();
    }

    interface GlobalSink {
        void pronunciation(EntryData entry) throws IOException;
    }

    static final class Manifest {
        int version;
        long exported;
        final List<String> bookEntries = new ArrayList<>();
    }

    private BackupFormat() {}

    // ----------------------------------------------------------------------- writing

    static void writeManifest(JsonWriter writer, long exported, List<EntryData> global,
                              List<String> bookEntries) throws IOException {
        writer.beginObject();
        writer.name("version").value(VERSION);
        writer.name("exported").value(exported);
        writer.name("globalPronunciation");
        writer.beginArray();
        for (EntryData entry : global) writeEntry(writer, entry, "Phát âm dùng chung");
        writer.endArray();
        writer.name("books");
        writer.beginArray();
        for (String entry : bookEntries) {
            if (entry != null && entry.length() > MAX_STRING_CHARS)
                throw new IOException("Backup manifest book entry exceeds " + MAX_STRING_CHARS + " characters.");
            writer.value(entry);
        }
        writer.endArray();
        writer.endObject();
    }

    static void writeBook(JsonWriter writer, BookData book) throws IOException {
        String bookLabel = "Sách \"" + nonNull(book.title) + "\"";
        writer.beginObject();
        writeString(writer, "uid", book.uid, bookLabel);
        writeString(writer, "title", book.title, bookLabel);
        writeString(writer, "author", book.author, bookLabel);
        writeString(writer, "cover", book.cover, bookLabel);
        writeString(writer, "coverEntry", book.coverEntry, bookLabel);
        writeString(writer, "source", book.source, bookLabel);
        writeString(writer, "kind", book.kind, bookLabel);
        writer.name("created").value(book.created);
        writer.name("lastOpened").value(book.lastOpened);
        writeString(writer, "nextUrl", book.nextUrl, bookLabel);
        writer.name("settings");
        writeSettings(writer, book.settings, bookLabel);
        writer.name("chapters");
        writer.beginArray();
        book.chapters.forEach(chapter -> writeChapter(writer, chapter, bookLabel));
        writer.endArray();
        writer.name("translations");
        writer.beginArray();
        book.translations.forEach(translation -> writeTranslation(writer, translation, bookLabel));
        writer.endArray();
        writer.name("bookmarks");
        writer.beginArray();
        book.bookmarks.forEach(bookmark -> writeBookmark(writer, bookmark, bookLabel));
        writer.endArray();
        writer.name("glossary");
        writer.beginArray();
        book.glossary.forEach(entry -> writeEntry(writer, entry, bookLabel + ", thuật ngữ"));
        writer.endArray();
        writer.name("pronunciation");
        writer.beginArray();
        book.pronunciation.forEach(entry -> writeEntry(writer, entry, bookLabel + ", phát âm tên riêng"));
        writer.endArray();
        if (book.resume != null) {
            writer.name("resume");
            writeResume(writer, book.resume);
        }
        writer.endObject();
    }

    private static void writeChapter(JsonWriter writer, ChapterData chapter, String bookLabel) throws IOException {
        String chapterLabel = bookLabel + ", chương \"" + nonNull(chapter.title) + "\" (" + chapter.index + ")";
        writer.beginObject();
        writer.name("index").value(chapter.index);
        writeString(writer, "title", chapter.title, chapterLabel);
        writeString(writer, "sourceUrl", chapter.sourceUrl, chapterLabel);
        writeString(writer, "sourceRevision", chapter.sourceRevision, chapterLabel);
        writeString(writer, "text", chapter.text, chapterLabel);
        writer.endObject();
    }

    private static void writeTranslation(JsonWriter writer, TranslationData translation, String bookLabel)
            throws IOException {
        String translationLabel = bookLabel + ", bản dịch chương " + translation.chapterIndex
                + ", đoạn " + translation.passageIndex;
        writer.beginObject();
        writer.name("chapterIndex").value(translation.chapterIndex);
        writer.name("passageIndex").value(translation.passageIndex);
        writeString(writer, "sourceRevision", translation.sourceRevision, translationLabel);
        writeString(writer, "model", translation.model, translationLabel);
        writer.name("promptVersion").value(translation.promptVersion);
        writer.name("styleRevision").value(translation.styleRevision);
        writer.name("glossaryRevision").value(translation.glossaryRevision);
        writer.name("revision").value(translation.revision);
        writeString(writer, "state", translation.state, translationLabel);
        writeString(writer, "text", translation.text, translationLabel);
        writer.name("updated").value(translation.updated);
        if (translation.errorCode == null) {
            writer.name("errorCode");
            writer.nullValue();
        } else {
            writeString(writer, "errorCode", translation.errorCode, translationLabel);
        }
        writer.endObject();
    }

    private static void writeBookmark(JsonWriter writer, BookmarkData bookmark, String bookLabel)
            throws IOException {
        String bookmarkLabel = bookLabel + ", bookmark in chapter " + bookmark.chapterIndex;
        writer.beginObject();
        writer.name("chapterIndex").value(bookmark.chapterIndex);
        writer.name("passageIndex").value(bookmark.passageIndex);
        writer.name("sentenceIndex").value(bookmark.sentenceIndex);
        writer.name("charOffset").value(bookmark.charOffset);
        writeString(writer, "note", bookmark.note, bookmarkLabel);
        writer.name("created").value(bookmark.created);
        writer.endObject();
    }

    private static void writeResume(JsonWriter writer, ResumeData resume) throws IOException {
        writer.beginObject();
        writer.name("chapterIndex").value(resume.chapterIndex);
        writer.name("passageIndex").value(resume.passageIndex);
        writer.name("sentenceIndex").value(resume.sentenceIndex);
        writer.name("msOffset").value(resume.msOffset);
        writer.endObject();
    }

    private static void writeEntry(JsonWriter writer, EntryData entry, String context) throws IOException {
        writer.beginObject();
        writeString(writer, "source", entry.source, context);
        writeString(writer, "target", entry.target, context);
        writer.endObject();
    }

    /** Export failure the user can act on; the message names the book and chapter in Vietnamese. */
    static final class ExportError extends IOException {
        ExportError(String message, Throwable cause) { super(message, cause); }
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }

    private static void writeString(JsonWriter writer, String name, String value, String context)
            throws IOException {
        String checked = nonNull(value);
        if (checked.length() > MAX_STRING_CHARS)
            throw new ExportError(context + ": trường \"" + name + "\" dài hơn " + MAX_STRING_CHARS
                    + " ký tự nên không thể sao lưu. Hãy rút gọn hoặc xoá mục này rồi xuất lại.", null);
        writer.name(name).value(checked);
    }

    private static void writeSettings(JsonWriter writer, String settings, String context) throws IOException {
        if (settings == null) {
            writer.nullValue();
            return;
        }
        if (settings.length() > MAX_STRING_CHARS)
            throw new ExportError(context + ": cài đặt dài hơn " + MAX_STRING_CHARS
                    + " ký tự nên không thể sao lưu.", null);
        JSONObject object;
        try {
            object = new JSONObject(settings);
        } catch (JSONException damaged) {
            // Preserve damaged settings verbatim instead of silently substituting defaults.
            writer.value(settings);
            return;
        }
        writeJsonValue(writer, object);
    }

    private static void writeJsonValue(JsonWriter writer, Object value) throws IOException {
        if (value == null || value == JSONObject.NULL) {
            writer.nullValue();
        } else if (value instanceof JSONObject) {
            writer.beginObject();
            Iterator<String> keys = ((JSONObject) value).keys();
            while (keys.hasNext()) {
                String key = keys.next();
                writer.name(key);
                writeJsonValue(writer, ((JSONObject) value).opt(key));
            }
            writer.endObject();
        } else if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            writer.beginArray();
            for (int i = 0; i < array.length(); i++) writeJsonValue(writer, array.opt(i));
            writer.endArray();
        } else if (value instanceof Boolean) {
            writer.value((Boolean) value);
        } else if (value instanceof Number) {
            Number number = (Number) value;
            if (value instanceof Long || value instanceof Integer || value instanceof Short || value instanceof Byte)
                writer.value(number.longValue());
            else writer.value(number.doubleValue());
        } else if (value instanceof String) {
            writer.value((String) value);
        } else {
            writer.value(value.toString());
        }
    }

    // ----------------------------------------------------------------------- reading

    static Manifest readManifest(JsonReader reader, GlobalSink global, Sink version1Books) throws IOException {
        return readManifest(reader, global, version1Books, null);
    }

    static Manifest readManifest(JsonReader reader, GlobalSink global, Sink version1Books, File tempDir)
            throws IOException {
        Manifest manifest = new Manifest();
        manifest.version = -1;
        int inferredVersion = -1;
        reader.beginObject();
        while (reader.hasNext()) {
            String name = reader.nextName();
            switch (name) {
                case "version": {
                    int version = reader.nextInt();
                    if (version != 1 && version != 2) throw new IOException("Unsupported export version.");
                    if (manifest.version != -1 && manifest.version != version)
                        throw new IOException("This export is damaged.");
                    if (inferredVersion != -1 && inferredVersion != version)
                        throw new IOException("This export is damaged.");
                    manifest.version = version;
                    break;
                }
                case "exported":
                    manifest.exported = reader.nextLong();
                    break;
                case "globalPronunciation":
                    reader.beginArray();
                    while (reader.hasNext()) {
                        EntryData entry = readEntryObject(reader);
                        if (global != null) global.pronunciation(entry);
                    }
                    reader.endArray();
                    break;
                case "books":
                    reader.beginArray();
                    if (reader.hasNext()) {
                        JsonToken first = reader.peek();
                        int kind;
                        if (first == JsonToken.BEGIN_OBJECT) kind = 1;
                        else if (first == JsonToken.STRING) kind = 2;
                        else throw new IOException("This export is damaged.");
                        if (manifest.version != -1 && manifest.version != kind)
                            throw new IOException("Unsupported export version.");
                        if (inferredVersion != -1 && inferredVersion != kind)
                            throw new IOException("This export is damaged.");
                        inferredVersion = kind;
                        do {
                            if (kind == 1) readBookObject(reader, version1Books, tempDir, null);
                            else manifest.bookEntries.add(boundedString(reader));
                        } while (reader.hasNext());
                    }
                    reader.endArray();
                    break;
                default:
                    reader.skipValue();
                    break;
            }
        }
        reader.endObject();
        if (manifest.version == -1) manifest.version = inferredVersion;
        if (manifest.version != 1 && manifest.version != 2)
            throw new IOException("Unsupported export version.");
        if (inferredVersion != -1 && inferredVersion != manifest.version)
            throw new IOException("This export is damaged.");
        return manifest;
    }

    private static final int HEADER_UID = 1;
    private static final int HEADER_TITLE = 1 << 1;
    private static final int HEADER_AUTHOR = 1 << 2;
    private static final int HEADER_COVER = 1 << 3;
    private static final int HEADER_COVER_ENTRY = 1 << 4;
    private static final int HEADER_SOURCE = 1 << 5;
    private static final int HEADER_KIND = 1 << 6;
    private static final int HEADER_CREATED = 1 << 7;
    private static final int HEADER_LAST_OPENED = 1 << 8;
    private static final int HEADER_NEXT_URL = 1 << 9;
    private static final int HEADER_SETTINGS = 1 << 10;
    private static final int ALL_HEADER_FIELDS = (1 << 11) - 1;

    /** Staging counters exposed for desktop tests to prove reordered books do not buffer collections. */
    static final class StagingStats {
        int peakBufferedItems;
        long stagedItems;
        int spooledFiles;
        int openSpoolFiles;
    }

    private static final int K_CHAPTERS = 0, K_TRANSLATIONS = 1, K_BOOKMARKS = 2,
            K_GLOSSARY = 3, K_PRONUNCIATION = 4, K_RESUME = 5;

    /** Spills out-of-order collection entries to temp files one item at a time (bounded memory). */
    private static final class Spool implements Closeable {
        private final File tempDir;
        private final StagingStats stats;
        private final File[] files = new File[6];
        private final JsonWriter[] writers = new JsonWriter[6];

        Spool(File tempDir, StagingStats stats) {
            this.tempDir = tempDir;
            this.stats = stats;
        }

        private JsonWriter writer(int kind) throws IOException {
            if (writers[kind] == null) {
                File file = tempDir == null
                        ? File.createTempFile("readit-backup-", ".json")
                        : File.createTempFile("readit-backup-", ".json", tempDir);
                files[kind] = file;
                if (stats != null) {
                    stats.spooledFiles++;
                    stats.openSpoolFiles++;
                }
                JsonWriter writer = new JsonWriter(
                        new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8));
                writers[kind] = writer;
                writer.beginArray();
            }
            return writers[kind];
        }

        private void staged() {
            if (stats == null) return;
            stats.stagedItems++;
            if (stats.peakBufferedItems < 1) stats.peakBufferedItems = 1;
        }

        void addChapter(ChapterData chapter) throws IOException {
            writeChapter(writer(K_CHAPTERS), chapter, "Staged chapter");
            staged();
        }

        void addTranslation(TranslationData translation) throws IOException {
            writeTranslation(writer(K_TRANSLATIONS), translation, "Staged translation");
            staged();
        }

        void addBookmark(BookmarkData bookmark) throws IOException {
            writeBookmark(writer(K_BOOKMARKS), bookmark, "Staged bookmark");
            staged();
        }

        void addGlossary(EntryData entry) throws IOException {
            writeEntry(writer(K_GLOSSARY), entry, "Staged glossary");
            staged();
        }

        void addPronunciation(EntryData entry) throws IOException {
            writeEntry(writer(K_PRONUNCIATION), entry, "Staged pronunciation");
            staged();
        }

        void addResume(ResumeData resume) throws IOException {
            writeResume(writer(K_RESUME), resume);
            staged();
        }

        private void finish() throws IOException {
            for (int i = 0; i < writers.length; i++) {
                if (writers[i] != null) {
                    writers[i].endArray();
                    writers[i].flush();
                    writers[i].close();
                    writers[i] = null;
                }
            }
        }

        void replay(Sink sink) throws IOException {
            finish();
            replayKind(K_CHAPTERS, sink);
            replayKind(K_TRANSLATIONS, sink);
            replayKind(K_BOOKMARKS, sink);
            replayKind(K_GLOSSARY, sink);
            replayKind(K_PRONUNCIATION, sink);
            replayKind(K_RESUME, sink);
        }

        private void replayKind(int kind, Sink sink) throws IOException {
            File file = files[kind];
            if (file == null) return;
            try (InputStreamReader source = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
                JsonReader reader = new JsonReader(source);
                reader.beginArray();
                while (reader.hasNext()) {
                    switch (kind) {
                        case K_CHAPTERS: sink.chapter(readChapterObject(reader)); break;
                        case K_TRANSLATIONS: sink.translation(readTranslationObject(reader)); break;
                        case K_BOOKMARKS: sink.bookmark(readBookmarkObject(reader)); break;
                        case K_GLOSSARY: sink.glossary(readEntryObject(reader)); break;
                        case K_PRONUNCIATION: sink.pronunciation(readEntryObject(reader)); break;
                        case K_RESUME: sink.resume(readResumeObject(reader)); break;
                        default: reader.skipValue(); break;
                    }
                }
                reader.endArray();
            } finally {
                deleteFile(kind);
            }
        }

        private void deleteFile(int kind) {
            File file = files[kind];
            if (file == null) return;
            files[kind] = null;
            writers[kind] = null;
            if (file.exists() && !file.delete()) file.deleteOnExit();
            if (stats != null) stats.openSpoolFiles--;
        }

        @Override public void close() {
            for (int i = 0; i < writers.length; i++) {
                if (writers[i] != null) {
                    try {
                        writers[i].close();
                    } catch (IOException ignored) {
                        // The temporary file is discarded below.
                    }
                    writers[i] = null;
                }
            }
            for (int i = 0; i < files.length; i++) deleteFile(i);
        }
    }

    /**
     * Reads one book object independently of JSON member order. Header fields are buffered in the
     * bounded {@link BookHeader}; out-of-order collections are spilled to temp files one item at a
     * time and replayed after the object ends in dependency order (chapters before translations,
     * bookmarks and resume). Canonical-order books stream straight to the sink.
     */
    static void readBookObject(JsonReader reader, Sink sink) throws IOException {
        readBookObject(reader, sink, null, null);
    }

    static void readBookObject(JsonReader reader, Sink sink, File tempDir, StagingStats stats) throws IOException {
        if (sink == null) throw new IOException("This export is damaged.");
        BookHeader header = new BookHeader();
        header.chapterCount = 0;
        header.firstChapterHash = BackupMerge.firstChapterHash("");
        int seenHeader = 0;
        boolean started = false;
        boolean buffering = false;
        boolean ok = false;
        Spool spool = null;
        try {
            reader.beginObject();
            while (reader.hasNext()) {
                String name = reader.nextName();
                switch (name) {
                    case "uid":
                        header.uid = nonNull(readString(reader));
                        seenHeader |= HEADER_UID;
                        break;
                    case "title":
                        header.title = nonNull(readString(reader));
                        seenHeader |= HEADER_TITLE;
                        break;
                    case "author":
                        header.author = nonNull(readString(reader));
                        seenHeader |= HEADER_AUTHOR;
                        break;
                    case "cover":
                        header.cover = nonNull(readString(reader));
                        seenHeader |= HEADER_COVER;
                        break;
                    case "coverEntry":
                        header.coverEntry = nonNull(readString(reader));
                        seenHeader |= HEADER_COVER_ENTRY;
                        break;
                    case "source":
                        header.source = nonNull(readString(reader));
                        seenHeader |= HEADER_SOURCE;
                        break;
                    case "kind":
                        header.kind = nonNull(readString(reader));
                        seenHeader |= HEADER_KIND;
                        break;
                    case "created":
                        header.created = reader.nextLong();
                        seenHeader |= HEADER_CREATED;
                        break;
                    case "lastOpened":
                        header.lastOpened = reader.nextLong();
                        seenHeader |= HEADER_LAST_OPENED;
                        break;
                    case "nextUrl":
                        header.nextUrl = nonNull(readString(reader));
                        seenHeader |= HEADER_NEXT_URL;
                        break;
                    case "settings":
                        if (reader.peek() == JsonToken.STRING || reader.peek() == JsonToken.NULL)
                            header.settings = nonNull(readString(reader));
                        else
                            header.settings = readJsonObject(reader).toString();
                        header.settingsPresent = true;
                        seenHeader |= HEADER_SETTINGS;
                        break;
                    case "chapters":
                    case "translations":
                    case "bookmarks":
                    case "glossary":
                    case "pronunciation":
                    case "resume":
                        if (!started && !buffering) {
                            if ((seenHeader & ALL_HEADER_FIELDS) == ALL_HEADER_FIELDS
                                    && header.uid != null && !header.uid.isEmpty()
                                    && "chapters".equals(name)) {
                                started = true;
                                sink.beginBook(header);
                            } else {
                                buffering = true;
                                spool = new Spool(tempDir, stats);
                            }
                        }
                        if (!started) {
                            if ("chapters".equals(name)) {
                                reader.beginArray();
                                while (reader.hasNext()) {
                                    ChapterData chapter = readChapterObject(reader);
                                    if (header.chapterCount == 0)
                                        header.firstChapterHash = BackupMerge.firstChapterHash(chapter.text);
                                    header.chapterCount++;
                                    spool.addChapter(chapter);
                                }
                                reader.endArray();
                            } else if ("translations".equals(name)) {
                                reader.beginArray();
                                while (reader.hasNext()) spool.addTranslation(readTranslationObject(reader));
                                reader.endArray();
                            } else if ("bookmarks".equals(name)) {
                                reader.beginArray();
                                while (reader.hasNext()) spool.addBookmark(readBookmarkObject(reader));
                                reader.endArray();
                            } else if ("glossary".equals(name)) {
                                reader.beginArray();
                                while (reader.hasNext()) spool.addGlossary(readEntryObject(reader));
                                reader.endArray();
                            } else if ("pronunciation".equals(name)) {
                                reader.beginArray();
                                while (reader.hasNext()) spool.addPronunciation(readEntryObject(reader));
                                reader.endArray();
                            } else {
                                spool.addResume(readResumeObject(reader));
                            }
                        } else {
                            readCollection(name, reader, sink);
                        }
                        break;
                    default:
                        reader.skipValue();
                        break;
                }
            }
            reader.endObject();
            if (!started) {
                started = true;
                sink.beginBook(header);
                if (spool != null) spool.replay(sink);
            }
            sink.endBook();
            ok = true;
        } finally {
            if (spool != null) spool.close();
            if (!ok) sink.abortBook();
        }
    }

    private static void readCollection(String name, JsonReader reader, Sink sink) throws IOException {
        switch (name) {
            case "chapters":
                reader.beginArray();
                while (reader.hasNext()) sink.chapter(readChapterObject(reader));
                reader.endArray();
                break;
            case "translations":
                reader.beginArray();
                while (reader.hasNext()) sink.translation(readTranslationObject(reader));
                reader.endArray();
                break;
            case "bookmarks":
                reader.beginArray();
                while (reader.hasNext()) sink.bookmark(readBookmarkObject(reader));
                reader.endArray();
                break;
            case "glossary":
                reader.beginArray();
                while (reader.hasNext()) sink.glossary(readEntryObject(reader));
                reader.endArray();
                break;
            case "pronunciation":
                reader.beginArray();
                while (reader.hasNext()) sink.pronunciation(readEntryObject(reader));
                reader.endArray();
                break;
            case "resume":
                sink.resume(readResumeObject(reader));
                break;
            default:
                reader.skipValue();
                break;
        }
    }

    private static ChapterData readChapterObject(JsonReader reader) throws IOException {
        ChapterData chapter = new ChapterData();
        reader.beginObject();
        while (reader.hasNext()) {
            switch (reader.nextName()) {
                case "index": chapter.index = reader.nextInt(); break;
                case "title": chapter.title = readString(reader); break;
                case "sourceUrl": chapter.sourceUrl = readString(reader); break;
                case "sourceRevision": chapter.sourceRevision = readString(reader); break;
                case "text": chapter.text = readString(reader); break;
                default: reader.skipValue(); break;
            }
        }
        reader.endObject();
        return chapter;
    }

    private static TranslationData readTranslationObject(JsonReader reader) throws IOException {
        TranslationData translation = new TranslationData();
        translation.state = "done";
        reader.beginObject();
        while (reader.hasNext()) {
            switch (reader.nextName()) {
                case "chapterIndex": translation.chapterIndex = reader.nextInt(); break;
                case "passageIndex": translation.passageIndex = reader.nextInt(); break;
                case "sourceRevision": translation.sourceRevision = readString(reader); break;
                case "model": translation.model = readString(reader); break;
                case "promptVersion": translation.promptVersion = reader.nextInt(); break;
                case "styleRevision": translation.styleRevision = reader.nextLong(); break;
                case "glossaryRevision": translation.glossaryRevision = reader.nextLong(); break;
                case "revision": translation.revision = reader.nextLong(); break;
                case "state": translation.state = nonNull(readString(reader)); break;
                case "text": translation.text = readString(reader); break;
                case "updated": translation.updated = reader.nextLong(); break;
                case "errorCode": translation.errorCode = readString(reader); break;
                default: reader.skipValue(); break;
            }
        }
        reader.endObject();
        return translation;
    }

    private static BookmarkData readBookmarkObject(JsonReader reader) throws IOException {
        BookmarkData bookmark = new BookmarkData();
        reader.beginObject();
        while (reader.hasNext()) {
            switch (reader.nextName()) {
                case "chapterIndex": bookmark.chapterIndex = reader.nextInt(); break;
                case "passageIndex": bookmark.passageIndex = reader.nextInt(); break;
                case "sentenceIndex": bookmark.sentenceIndex = reader.nextInt(); break;
                case "charOffset": bookmark.charOffset = reader.nextInt(); break;
                case "note": bookmark.note = readString(reader); break;
                case "created": bookmark.created = reader.nextLong(); break;
                default: reader.skipValue(); break;
            }
        }
        reader.endObject();
        return bookmark;
    }

    private static EntryData readEntryObject(JsonReader reader) throws IOException {
        EntryData entry = new EntryData();
        reader.beginObject();
        while (reader.hasNext()) {
            switch (reader.nextName()) {
                case "source": entry.source = readString(reader); break;
                case "target": entry.target = readString(reader); break;
                default: reader.skipValue(); break;
            }
        }
        reader.endObject();
        return entry;
    }

    private static ResumeData readResumeObject(JsonReader reader) throws IOException {
        ResumeData resume = new ResumeData();
        reader.beginObject();
        while (reader.hasNext()) {
            switch (reader.nextName()) {
                case "chapterIndex": resume.chapterIndex = reader.nextInt(); break;
                case "passageIndex": resume.passageIndex = reader.nextInt(); break;
                case "sentenceIndex": resume.sentenceIndex = reader.nextInt(); break;
                case "msOffset": resume.msOffset = reader.nextLong(); break;
                default: reader.skipValue(); break;
            }
        }
        reader.endObject();
        return resume;
    }

    private static String readString(JsonReader reader) throws IOException {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull();
            return null;
        }
        return boundedString(reader);
    }

    private static String boundedString(JsonReader reader) throws IOException {
        String value = reader.nextString();
        if (value.length() > MAX_STRING_CHARS)
            throw new IOException("A backup text value is too large.");
        return value;
    }

    static Reader limitedReader(Reader in) {
        return new LimitedReader(in, MAX_STRING_CHARS);
    }

    /**
     * Filters JSON text before JsonReader allocates a string token, bounding one JSON string at a
     * time while tracking quotes and backslash escapes (including the length of unicode escapes).
     */
    static final class LimitedReader extends Reader {
        private final Reader in;
        private final int limit;
        private boolean inString;
        private int stringLength;
        private int escapeState;
        private int unicodeDigits;

        LimitedReader(Reader in, int limit) {
            this.in = in;
            this.limit = limit;
        }

        @Override public int read() throws IOException {
            char[] one = new char[1];
            int n = read(one, 0, 1);
            return n == -1 ? -1 : one[0];
        }

        @Override public int read(char[] buffer, int offset, int length) throws IOException {
            int n = in.read(buffer, offset, length);
            for (int i = 0; i < n; i++) accept(buffer[offset + i]);
            return n;
        }

        private void accept(char ch) throws IOException {
            if (!inString) {
                if (ch == '"') {
                    inString = true;
                    stringLength = 0;
                    escapeState = 0;
                    unicodeDigits = 0;
                }
                return;
            }
            if (escapeState == 1) {
                if (ch == 'u') {
                    escapeState = 2;
                    unicodeDigits = 0;
                } else {
                    escapeState = 0;
                    count();
                }
                return;
            }
            if (escapeState == 2) {
                boolean hex = (ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f') || (ch >= 'A' && ch <= 'F');
                if (!hex) throw new IOException("Malformed JSON string escape.");
                if (++unicodeDigits == 4) {
                    escapeState = 0;
                    count();
                }
                return;
            }
            if (ch == '\\') {
                escapeState = 1;
            } else if (ch == '"') {
                inString = false;
            } else {
                count();
            }
        }

        private void count() throws IOException {
            if (++stringLength > limit) throw new IOException("A backup text value is too large.");
        }

        @Override public boolean ready() throws IOException {
            return in.ready();
        }

        @Override public void close() throws IOException {
            in.close();
        }
    }

    private static JSONObject readJsonObject(JsonReader reader) throws IOException {
        JSONObject object = new JSONObject();
        reader.beginObject();
        while (reader.hasNext()) {
            String name = reader.nextName();
            try {
                object.put(name, readJsonValue(reader));
            } catch (JSONException e) {
                throw new IOException("This export is damaged.", e);
            }
        }
        reader.endObject();
        return object;
    }

    private static Object readJsonValue(JsonReader reader) throws IOException {
        JsonToken token = reader.peek();
        switch (token) {
            case BEGIN_OBJECT:
                return readJsonObject(reader);
            case BEGIN_ARRAY: {
                JSONArray array = new JSONArray();
                reader.beginArray();
                while (reader.hasNext()) {
                    array.put(readJsonValue(reader));
                }
                reader.endArray();
                return array;
            }
            case STRING:
                return boundedString(reader);
            case NUMBER: {
                double value = reader.nextDouble();
                if (value == Math.rint(value) && !Double.isInfinite(value)
                        && value >= Long.MIN_VALUE && value <= Long.MAX_VALUE) return (long) value;
                return value;
            }
            case BOOLEAN:
                return reader.nextBoolean();
            case NULL:
                reader.nextNull();
                return JSONObject.NULL;
            default:
                throw new IOException("This export is damaged.");
        }
    }
}
