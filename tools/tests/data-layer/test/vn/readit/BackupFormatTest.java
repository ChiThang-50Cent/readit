package vn.readit;

import android.util.JsonReader;
import android.util.JsonWriter;
import org.json.JSONObject;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

/** Desktop regression for the streaming backup JSON codec (write -> read round trip). */
public final class BackupFormatTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void equals(Object expected, Object actual, String label) {
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(label + ": expected [" + expected + "] got [" + actual + "]");
    }

    private static final class RecordingSink implements BackupFormat.Sink {
        BackupFormat.BookHeader header;
        final List<BackupFormat.ChapterData> chapters = new ArrayList<>();
        final List<BackupFormat.TranslationData> translations = new ArrayList<>();
        final List<BackupFormat.BookmarkData> bookmarks = new ArrayList<>();
        final List<BackupFormat.EntryData> glossary = new ArrayList<>();
        final List<BackupFormat.EntryData> pronunciation = new ArrayList<>();
        BackupFormat.ResumeData resume;
        int begin, end, aborted;

        @Override public void beginBook(BackupFormat.BookHeader header) { this.header = header; begin++; }
        @Override public void chapter(BackupFormat.ChapterData chapter) { chapters.add(chapter); }
        @Override public void translation(BackupFormat.TranslationData translation) { translations.add(translation); }
        @Override public void bookmark(BackupFormat.BookmarkData bookmark) { bookmarks.add(bookmark); }
        @Override public void glossary(BackupFormat.EntryData entry) { glossary.add(entry); }
        @Override public void pronunciation(BackupFormat.EntryData entry) { pronunciation.add(entry); }
        @Override public void resume(BackupFormat.ResumeData resume) { this.resume = resume; }
        @Override public void endBook() { end++; }
        @Override public void abortBook() { aborted++; }
    }

    private static BackupFormat.BookData sampleBook() {
        BackupFormat.BookData book = new BackupFormat.BookData();
        book.uid = "uid-1";
        book.title = "Lantern \"Light\"";
        book.author = "Tác giả";
        book.cover = "covers/1.img";
        book.coverEntry = "covers/0.img";
        book.source = "https://example.test/story";
        book.kind = "web";
        book.created = 1000L;
        book.lastOpened = 2000L;
        book.nextUrl = "https://example.test/next";
        book.settings = "{\"voiceId\":\"v1\",\"speed\":1.25,\"style\":{\"register\":\"formal\"}}";
        book.chapters = consumer -> {
            BackupFormat.ChapterData first = new BackupFormat.ChapterData();
            first.index = 0;
            first.title = "Chapter 1";
            first.sourceUrl = "https://example.test/1";
            first.sourceRevision = "rev-1";
            first.text = "Line one.\nLine two.";
            consumer.accept(first);
            BackupFormat.ChapterData second = new BackupFormat.ChapterData();
            second.index = 1;
            second.title = "Chapter 2";
            second.sourceUrl = "";
            second.sourceRevision = "rev-2";
            second.text = "More text.";
            consumer.accept(second);
        };
        book.translations = consumer -> {
            BackupFormat.TranslationData done = new BackupFormat.TranslationData();
            done.chapterIndex = 0;
            done.passageIndex = 0;
            done.sourceRevision = "rev-1";
            done.model = "gemini";
            done.promptVersion = 1;
            done.styleRevision = 7L;
            done.glossaryRevision = 9L;
            done.revision = 11L;
            done.state = "done";
            done.text = "Dòng một.\nDòng hai.";
            done.updated = 3000L;
            consumer.accept(done);
            BackupFormat.TranslationData failed = new BackupFormat.TranslationData();
            failed.chapterIndex = 1;
            failed.passageIndex = 0;
            failed.sourceRevision = "rev-2";
            failed.model = "gemini";
            failed.promptVersion = 1;
            failed.styleRevision = 7L;
            failed.glossaryRevision = 9L;
            failed.revision = 12L;
            failed.state = "failed";
            failed.text = "Bản cũ";
            failed.updated = 3500L;
            failed.errorCode = "E105";
            consumer.accept(failed);
        };
        book.bookmarks = consumer -> {
            BackupFormat.BookmarkData bookmark = new BackupFormat.BookmarkData();
            bookmark.chapterIndex = 0;
            bookmark.passageIndex = 2;
            bookmark.sentenceIndex = 1;
            bookmark.charOffset = 42;
            bookmark.note = "note";
            bookmark.created = 4000L;
            consumer.accept(bookmark);
        };
        book.glossary = consumer -> consumer.accept(new BackupFormat.EntryData("Lantern", "Đèn"));
        book.pronunciation = consumer -> consumer.accept(new BackupFormat.EntryData("Mira", "Mi-ra"));
        BackupFormat.ResumeData resume = new BackupFormat.ResumeData();
        resume.chapterIndex = 1;
        resume.passageIndex = 0;
        resume.sentenceIndex = 0;
        resume.msOffset = 500L;
        book.resume = resume;
        return book;
    }

    public static void main(String[] args) throws Exception {
        BackupFormat.BookData book = sampleBook();
        StringWriter raw = new StringWriter();
        JsonWriter writer = new JsonWriter(raw);
        BackupFormat.writeBook(writer, book);
        writer.flush();
        String json = raw.toString();

        RecordingSink sink = new RecordingSink();
        BackupFormat.readBookObject(new JsonReader(new StringReader(json)), sink);
        equals(1, sink.begin, "beginBook once");
        equals(1, sink.end, "endBook once");
        equals(0, sink.aborted, "no abort on valid book");
        equals("uid-1", sink.header.uid, "uid");
        equals("Lantern \"Light\"", sink.header.title, "escaped title");
        equals("covers/0.img", sink.header.coverEntry, "cover entry");
        equals("https://example.test/next", sink.header.nextUrl, "nextUrl");
        equals(1000L, sink.header.created, "created");
        equals(2000L, sink.header.lastOpened, "lastOpened");
        JSONObject settings = new JSONObject(sink.header.settings);
        equals("v1", settings.optString("voiceId"), "settings round trip");
        equals("formal", settings.optJSONObject("style").optString("register"), "nested settings round trip");
        equals(2, sink.chapters.size(), "chapter count");
        equals("Line one.\nLine two.", sink.chapters.get(0).text, "chapter text escapes");
        equals("Chapter 2", sink.chapters.get(1).title, "chapter title");
        equals(2, sink.translations.size(), "translation count");
        equals("done", sink.translations.get(0).state, "done state");
        equals("Dòng một.\nDòng hai.", sink.translations.get(0).text, "translation text");
        equals(3000L, sink.translations.get(0).updated, "translation updated");
        equals("failed", sink.translations.get(1).state, "failed state preserved");
        equals("Bản cũ", sink.translations.get(1).text, "failed fallback text preserved");
        equals("E105", sink.translations.get(1).errorCode, "error code preserved");
        equals(1, sink.bookmarks.size(), "bookmark count");
        equals(4000L, sink.bookmarks.get(0).created, "bookmark created");
        equals("Lantern", sink.glossary.get(0).source, "glossary");
        equals("Mi-ra", sink.pronunciation.get(0).target, "pronunciation");
        equals(500L, sink.resume.msOffset, "resume offset");

        // A malformed item after beginBook aborts the per-book import.
        RecordingSink broken = new RecordingSink();
        boolean failed = false;
        try {
            String bad = json.replaceFirst("\"chapters\":\\[", "\"chapters\":5,\"ignored\":[");
            BackupFormat.readBookObject(new JsonReader(new StringReader(bad)), broken);
        } catch (IOException expected) {
            failed = true;
        }
        check(failed, "malformed chapters array must fail");
        equals(1, broken.aborted, "failed book calls abortBook");

        // An unreadable chapter source fails the export instead of silently dropping it.
        BackupFormat.BookData unreadable = sampleBook();
        unreadable.chapters = consumer -> {
            throw new IOException("Cannot export chapter");
        };
        boolean exportFailed = false;
        try {
            BackupFormat.writeBook(new JsonWriter(new StringWriter()), unreadable);
        } catch (IOException expected) {
            exportFailed = true;
        }
        check(exportFailed, "chapter read failure must abort export");

        // v1 manifest with inline books still parses through the same streaming codec.
        String legacy = "{\"version\":1,\"exported\":123,\"globalPronunciation\":[{\"source\":\"A\",\"target\":\"B\"}],"
                + "\"books\":[{\"title\":\"Old\",\"author\":\"\",\"cover\":\"\",\"source\":\"\",\"kind\":\"text\","
                + "\"created\":1,\"lastOpened\":2,\"settings\":{\"voiceId\":\"v\",\"nextUrl\":\"https://old/next\"},"
                + "\"chapters\":[{\"index\":0,\"title\":\"C\",\"sourceUrl\":\"\",\"sourceRevision\":\"r\",\"text\":\"T\"}],"
                + "\"translations\":[],\"bookmarks\":[]}]}";
        List<BackupFormat.EntryData> global = new ArrayList<>();
        RecordingSink legacySink = new RecordingSink();
        BackupFormat.Manifest manifest = BackupFormat.readManifest(new JsonReader(new StringReader(legacy)),
                entry -> global.add(entry), legacySink);
        equals(1, manifest.version, "legacy version");
        equals(1, global.size(), "legacy global pronunciation");
        equals("Old", legacySink.header.title, "legacy book title");
        check(legacySink.header.settings.contains("nextUrl"), "legacy nextUrl remains in settings for sink migration");
        equals(1, legacySink.end, "legacy book committed");

        // v2 manifest round trip lists book entries.
        StringWriter manifestRaw = new StringWriter();
        JsonWriter manifestWriter = new JsonWriter(manifestRaw);
        BackupFormat.writeManifest(manifestWriter, 99L, List.of(new BackupFormat.EntryData("G", "H")),
                List.of("books/0.json", "books/1.json"));
        manifestWriter.flush();
        List<BackupFormat.EntryData> manifestGlobal = new ArrayList<>();
        BackupFormat.Manifest parsed = BackupFormat.readManifest(
                new JsonReader(new StringReader(manifestRaw.toString())),
                entry -> manifestGlobal.add(entry), null);
        equals(2, parsed.version, "manifest version");
        equals(2, parsed.bookEntries.size(), "manifest entry count");
        equals("books/1.json", parsed.bookEntries.get(1), "manifest entry name");
        equals("G", manifestGlobal.get(0).source, "manifest global");
        System.out.println("BackupFormatTest: ALL PASS");
    }
}
