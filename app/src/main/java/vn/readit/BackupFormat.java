package vn.readit;

import android.util.JsonReader;
import android.util.JsonToken;
import android.util.JsonWriter;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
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

    static final class BookHeader {
        String uid = "", title = "", author = "", cover = "", coverEntry = "", source = "", kind = "";
        String settings = "", nextUrl = "";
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
        for (EntryData entry : global) writeEntry(writer, entry);
        writer.endArray();
        writer.name("books");
        writer.beginArray();
        for (String entry : bookEntries) writer.value(entry);
        writer.endArray();
        writer.endObject();
    }

    static void writeBook(JsonWriter writer, BookData book) throws IOException {
        writer.beginObject();
        writer.name("uid").value(nonNull(book.uid));
        writer.name("title").value(nonNull(book.title));
        writer.name("author").value(nonNull(book.author));
        writer.name("cover").value(nonNull(book.cover));
        writer.name("coverEntry").value(nonNull(book.coverEntry));
        writer.name("source").value(nonNull(book.source));
        writer.name("kind").value(nonNull(book.kind));
        writer.name("created").value(book.created);
        writer.name("lastOpened").value(book.lastOpened);
        writer.name("nextUrl").value(nonNull(book.nextUrl));
        writer.name("settings");
        writeSettings(writer, book.settings);
        writer.name("chapters");
        writer.beginArray();
        book.chapters.forEach(chapter -> {
            writer.beginObject();
            writer.name("index").value(chapter.index);
            writer.name("title").value(nonNull(chapter.title));
            writer.name("sourceUrl").value(nonNull(chapter.sourceUrl));
            writer.name("sourceRevision").value(nonNull(chapter.sourceRevision));
            writer.name("text").value(nonNull(chapter.text));
            writer.endObject();
        });
        writer.endArray();
        writer.name("translations");
        writer.beginArray();
        book.translations.forEach(translation -> {
            writer.beginObject();
            writer.name("chapterIndex").value(translation.chapterIndex);
            writer.name("passageIndex").value(translation.passageIndex);
            writer.name("sourceRevision").value(nonNull(translation.sourceRevision));
            writer.name("model").value(nonNull(translation.model));
            writer.name("promptVersion").value(translation.promptVersion);
            writer.name("styleRevision").value(translation.styleRevision);
            writer.name("glossaryRevision").value(translation.glossaryRevision);
            writer.name("revision").value(translation.revision);
            writer.name("state").value(nonNull(translation.state));
            writer.name("text").value(nonNull(translation.text));
            writer.name("updated").value(translation.updated);
            writer.name("errorCode");
            if (translation.errorCode == null) writer.nullValue();
            else writer.value(translation.errorCode);
            writer.endObject();
        });
        writer.endArray();
        writer.name("bookmarks");
        writer.beginArray();
        book.bookmarks.forEach(bookmark -> {
            writer.beginObject();
            writer.name("chapterIndex").value(bookmark.chapterIndex);
            writer.name("passageIndex").value(bookmark.passageIndex);
            writer.name("sentenceIndex").value(bookmark.sentenceIndex);
            writer.name("charOffset").value(bookmark.charOffset);
            writer.name("note").value(nonNull(bookmark.note));
            writer.name("created").value(bookmark.created);
            writer.endObject();
        });
        writer.endArray();
        writer.name("glossary");
        writer.beginArray();
        book.glossary.forEach(entry -> writeEntry(writer, entry));
        writer.endArray();
        writer.name("pronunciation");
        writer.beginArray();
        book.pronunciation.forEach(entry -> writeEntry(writer, entry));
        writer.endArray();
        if (book.resume != null) {
            writer.name("resume");
            writer.beginObject();
            writer.name("chapterIndex").value(book.resume.chapterIndex);
            writer.name("passageIndex").value(book.resume.passageIndex);
            writer.name("sentenceIndex").value(book.resume.sentenceIndex);
            writer.name("msOffset").value(book.resume.msOffset);
            writer.endObject();
        }
        writer.endObject();
    }

    private static void writeEntry(JsonWriter writer, EntryData entry) throws IOException {
        writer.beginObject();
        writer.name("source").value(nonNull(entry.source));
        writer.name("target").value(nonNull(entry.target));
        writer.endObject();
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }

    private static void writeSettings(JsonWriter writer, String settings) throws IOException {
        JSONObject object;
        try {
            object = new JSONObject(settings == null || settings.trim().isEmpty() ? "{}" : settings);
        } catch (JSONException damaged) {
            object = new JSONObject();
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
                            if (kind == 1) readBookObject(reader, version1Books);
                            else manifest.bookEntries.add(reader.nextString());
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

    /**
     * Reads one book object independently of JSON member order. Header fields are buffered in the
     * bounded {@link BookHeader}; collections are staged per book and applied after the object ends
     * in canonical order (chapters before translations/bookmarks/resume), unless the object is in
     * the canonical streaming order, in which case chapters and the remaining collections stream
     * straight to the sink.
     */
    static void readBookObject(JsonReader reader, Sink sink) throws IOException {
        if (sink == null) throw new IOException("This export is damaged.");
        BookHeader header = new BookHeader();
        int seenHeader = 0;
        boolean started = false;
        boolean buffering = false;
        boolean ok = false;
        List<ChapterData> chapters = null;
        List<TranslationData> translations = null;
        List<BookmarkData> bookmarks = null;
        List<EntryData> glossary = null;
        List<EntryData> pronunciation = null;
        ResumeData resume = null;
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
                        header.settings = readJsonObject(reader).toString();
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
                                    && "chapters".equals(name)) {
                                started = true;
                                sink.beginBook(header);
                            } else {
                                buffering = true;
                            }
                        }
                        if (!started) {
                            if ("chapters".equals(name)) {
                                if (chapters == null) chapters = new ArrayList<>();
                                reader.beginArray();
                                while (reader.hasNext()) chapters.add(readChapterObject(reader));
                                reader.endArray();
                            } else if ("translations".equals(name)) {
                                if (translations == null) translations = new ArrayList<>();
                                reader.beginArray();
                                while (reader.hasNext()) translations.add(readTranslationObject(reader));
                                reader.endArray();
                            } else if ("bookmarks".equals(name)) {
                                if (bookmarks == null) bookmarks = new ArrayList<>();
                                reader.beginArray();
                                while (reader.hasNext()) bookmarks.add(readBookmarkObject(reader));
                                reader.endArray();
                            } else if ("glossary".equals(name)) {
                                if (glossary == null) glossary = new ArrayList<>();
                                reader.beginArray();
                                while (reader.hasNext()) glossary.add(readEntryObject(reader));
                                reader.endArray();
                            } else if ("pronunciation".equals(name)) {
                                if (pronunciation == null) pronunciation = new ArrayList<>();
                                reader.beginArray();
                                while (reader.hasNext()) pronunciation.add(readEntryObject(reader));
                                reader.endArray();
                            } else {
                                resume = readResumeObject(reader);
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
                if (chapters != null)
                    for (ChapterData chapter : chapters) sink.chapter(chapter);
                if (translations != null)
                    for (TranslationData translation : translations) sink.translation(translation);
                if (bookmarks != null)
                    for (BookmarkData bookmark : bookmarks) sink.bookmark(bookmark);
                if (glossary != null)
                    for (EntryData entry : glossary) sink.glossary(entry);
                if (pronunciation != null)
                    for (EntryData entry : pronunciation) sink.pronunciation(entry);
                if (resume != null) sink.resume(resume);
            }
            sink.endBook();
            ok = true;
        } finally {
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
        return reader.nextString();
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
                return reader.nextString();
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
