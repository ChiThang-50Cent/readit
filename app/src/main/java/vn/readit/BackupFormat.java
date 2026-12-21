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
        reader.beginObject();
        while (reader.hasNext()) {
            String name = reader.nextName();
            switch (name) {
                case "version":
                    manifest.version = reader.nextInt();
                    break;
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
                    if (manifest.version == 1) {
                        reader.beginArray();
                        while (reader.hasNext()) readBookObject(reader, version1Books);
                        reader.endArray();
                    } else if (manifest.version == 2) {
                        reader.beginArray();
                        while (reader.hasNext()) manifest.bookEntries.add(reader.nextString());
                        reader.endArray();
                    } else {
                        throw new IOException("Unsupported export version.");
                    }
                    break;
                default:
                    reader.skipValue();
                    break;
            }
        }
        reader.endObject();
        if (manifest.version != 1 && manifest.version != 2)
            throw new IOException("Unsupported export version.");
        return manifest;
    }

    static void readBookObject(JsonReader reader, Sink sink) throws IOException {
        if (sink == null) throw new IOException("This export is damaged.");
        BookHeader header = new BookHeader();
        boolean started = false;
        boolean ok = false;
        try {
            reader.beginObject();
            while (reader.hasNext()) {
                String name = reader.nextName();
                switch (name) {
                    case "uid": header.uid = nonNull(readString(reader)); break;
                    case "title": header.title = nonNull(readString(reader)); break;
                    case "author": header.author = nonNull(readString(reader)); break;
                    case "cover": header.cover = nonNull(readString(reader)); break;
                    case "coverEntry": header.coverEntry = nonNull(readString(reader)); break;
                    case "source": header.source = nonNull(readString(reader)); break;
                    case "kind": header.kind = nonNull(readString(reader)); break;
                    case "created": header.created = reader.nextLong(); break;
                    case "lastOpened": header.lastOpened = reader.nextLong(); break;
                    case "nextUrl": header.nextUrl = nonNull(readString(reader)); break;
                    case "settings": header.settings = readJsonObject(reader).toString(); break;
                    case "chapters":
                        if (!started) { started = true; sink.beginBook(header); }
                        reader.beginArray();
                        while (reader.hasNext()) sink.chapter(readChapterObject(reader));
                        reader.endArray();
                        break;
                    case "translations":
                        if (!started) { started = true; sink.beginBook(header); }
                        reader.beginArray();
                        while (reader.hasNext()) sink.translation(readTranslationObject(reader));
                        reader.endArray();
                        break;
                    case "bookmarks":
                        if (!started) { started = true; sink.beginBook(header); }
                        reader.beginArray();
                        while (reader.hasNext()) sink.bookmark(readBookmarkObject(reader));
                        reader.endArray();
                        break;
                    case "glossary":
                        if (!started) { started = true; sink.beginBook(header); }
                        reader.beginArray();
                        while (reader.hasNext()) sink.glossary(readEntryObject(reader));
                        reader.endArray();
                        break;
                    case "pronunciation":
                        if (!started) { started = true; sink.beginBook(header); }
                        reader.beginArray();
                        while (reader.hasNext()) sink.pronunciation(readEntryObject(reader));
                        reader.endArray();
                        break;
                    case "resume":
                        if (!started) { started = true; sink.beginBook(header); }
                        sink.resume(readResumeObject(reader));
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
            }
            sink.endBook();
            ok = true;
        } finally {
            if (!ok) sink.abortBook();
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
