package vn.readit;

import android.util.JsonReader;
import android.util.JsonWriter;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Files;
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
        final List<String> events = new ArrayList<>();

        @Override public void beginBook(BackupFormat.BookHeader header) { this.header = header; begin++; events.add("begin"); }
        @Override public void chapter(BackupFormat.ChapterData chapter) { chapters.add(chapter); events.add("chapter"); }
        @Override public void translation(BackupFormat.TranslationData translation) { translations.add(translation); events.add("translation"); }
        @Override public void bookmark(BackupFormat.BookmarkData bookmark) { bookmarks.add(bookmark); events.add("bookmark"); }
        @Override public void glossary(BackupFormat.EntryData entry) { glossary.add(entry); events.add("glossary"); }
        @Override public void pronunciation(BackupFormat.EntryData entry) { pronunciation.add(entry); events.add("pronunciation"); }
        @Override public void resume(BackupFormat.ResumeData resume) { this.resume = resume; events.add("resume"); }
        @Override public void endBook() { end++; events.add("end"); }
        @Override public void abortBook() { aborted++; events.add("abort"); }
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
        check(sink.header.settingsPresent, "standard settings present");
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

        // Reordered new-format book: translations before chapters, header fields after collections.
        String reorderedNew = "{"
                + "\"translations\":["
                + "{\"chapterIndex\":1,\"passageIndex\":0,\"sourceRevision\":\"rev-2\",\"model\":\"gemini\","
                + "\"promptVersion\":1,\"styleRevision\":7,\"glossaryRevision\":9,\"revision\":12,"
                + "\"state\":\"failed\",\"text\":\"Bản cũ\",\"updated\":3500,\"errorCode\":\"E105\"},"
                + "{\"chapterIndex\":0,\"passageIndex\":0,\"sourceRevision\":\"rev-1\",\"model\":\"gemini\","
                + "\"promptVersion\":1,\"styleRevision\":7,\"glossaryRevision\":9,\"revision\":11,"
                + "\"state\":\"done\",\"text\":\"Dòng một.\",\"updated\":3000,\"errorCode\":null}],"
                + "\"resume\":{\"chapterIndex\":1,\"passageIndex\":0,\"sentenceIndex\":0,\"msOffset\":500},"
                + "\"bookmarks\":[{\"chapterIndex\":0,\"passageIndex\":2,\"sentenceIndex\":1,"
                + "\"charOffset\":42,\"note\":\"note\",\"created\":4000}],"
                + "\"chapters\":["
                + "{\"text\":\"Line one.\\nLine two.\",\"index\":0,\"title\":\"Chapter 1\","
                + "\"sourceUrl\":\"https://example.test/1\",\"sourceRevision\":\"rev-1\"},"
                + "{\"index\":1,\"sourceRevision\":\"rev-2\",\"title\":\"Chapter 2\","
                + "\"sourceUrl\":\"\",\"text\":\"More text.\"}],"
                + "\"glossary\":[{\"target\":\"Đèn\",\"source\":\"Lantern\"}],"
                + "\"pronunciation\":[{\"source\":\"Mira\",\"target\":\"Mi-ra\"}],"
                + "\"settings\":{\"voiceId\":\"v1\",\"speed\":1.25,\"style\":{\"register\":\"formal\"}},"
                + "\"title\":\"Lantern \\\"Light\\\"\",\"uid\":\"uid-1\",\"author\":\"Tác giả\","
                + "\"cover\":\"covers/1.img\",\"coverEntry\":\"covers/0.img\","
                + "\"source\":\"https://example.test/story\",\"kind\":\"web\","
                + "\"created\":1000,\"lastOpened\":2000,\"nextUrl\":\"https://example.test/next\"}";
        RecordingSink reorderedSink = new RecordingSink();
        BackupFormat.readBookObject(new JsonReader(new StringReader(reorderedNew)), reorderedSink);
        equals(1, reorderedSink.begin, "reordered beginBook once");
        equals(1, reorderedSink.end, "reordered endBook once");
        equals(0, reorderedSink.aborted, "reordered no abort");
        equals("uid-1", reorderedSink.header.uid, "reordered uid after collections");
        equals("Lantern \"Light\"", reorderedSink.header.title, "reordered title after collections");
        equals("covers/0.img", reorderedSink.header.coverEntry, "reordered coverEntry after collections");
        equals("https://example.test/next", reorderedSink.header.nextUrl, "reordered nextUrl after collections");
        equals(1000L, reorderedSink.header.created, "reordered created after collections");
        equals(2000L, reorderedSink.header.lastOpened, "reordered lastOpened after collections");
        equals("v1", new JSONObject(reorderedSink.header.settings).optString("voiceId"),
                "reordered settings parsed");
        equals(2, reorderedSink.chapters.size(), "reordered chapter count");
        equals(2, reorderedSink.translations.size(), "reordered translation count");
        equals("failed", reorderedSink.translations.get(0).state, "reordered failed translation preserved");
        equals("done", reorderedSink.translations.get(1).state, "reordered done translation preserved");
        equals("Chapter 2", reorderedSink.chapters.get(1).title, "reordered chapter member fields");
        equals(500L, reorderedSink.resume.msOffset, "reordered resume");
        equals("Lantern", reorderedSink.glossary.get(0).source, "reordered glossary");
        equals("Mi-ra", reorderedSink.pronunciation.get(0).target, "reordered pronunciation");
        equals(List.of("begin", "chapter", "chapter", "translation", "translation", "bookmark",
                "glossary", "pronunciation", "resume", "end"), reorderedSink.events,
                "reordered collections applied canonically after header");

        // Version anywhere at top level: v2 manifest with version last.
        String reorderedManifest = "{\"books\":[\"books/0.json\",\"books/1.json\"],\"exported\":99,"
                + "\"globalPronunciation\":[{\"source\":\"G\",\"target\":\"H\"}],\"version\":2}";
        List<BackupFormat.EntryData> reorderedGlobal = new ArrayList<>();
        BackupFormat.Manifest reorderedParsed = BackupFormat.readManifest(
                new JsonReader(new StringReader(reorderedManifest)),
                entry -> reorderedGlobal.add(entry), null);
        equals(2, reorderedParsed.version, "manifest version last");
        equals(2, reorderedParsed.bookEntries.size(), "manifest entries before version");
        equals("books/0.json", reorderedParsed.bookEntries.get(0), "manifest first entry");
        equals("G", reorderedGlobal.get(0).source, "manifest global before version");

        // Reordered legacy root: version last, books first, and reordered book members.
        String reorderedLegacy = "{\"books\":[{"
                + "\"translations\":[{\"chapterIndex\":0,\"passageIndex\":0,\"sourceRevision\":\"r\","
                + "\"model\":\"gemini\",\"promptVersion\":1,\"styleRevision\":0,\"glossaryRevision\":0,"
                + "\"revision\":1,\"state\":\"done\",\"text\":\"T\",\"updated\":5}],"
                + "\"chapters\":[{\"index\":0,\"title\":\"C\",\"sourceUrl\":\"\",\"sourceRevision\":\"r\","
                + "\"text\":\"T\"}],"
                + "\"resume\":{\"chapterIndex\":0,\"passageIndex\":0,\"sentenceIndex\":0,\"msOffset\":0},"
                + "\"title\":\"Old\",\"author\":\"\",\"cover\":\"\",\"source\":\"\",\"kind\":\"text\","
                + "\"created\":1,\"lastOpened\":2,"
                + "\"settings\":{\"voiceId\":\"v\",\"nextUrl\":\"https://old/next\"}"
                + "}],\"globalPronunciation\":[{\"source\":\"A\",\"target\":\"B\"}],\"exported\":123,"
                + "\"version\":1}";
        List<BackupFormat.EntryData> reorderedLegacyGlobal = new ArrayList<>();
        RecordingSink reorderedLegacySink = new RecordingSink();
        BackupFormat.Manifest reorderedLegacyManifest = BackupFormat.readManifest(
                new JsonReader(new StringReader(reorderedLegacy)),
                entry -> reorderedLegacyGlobal.add(entry), reorderedLegacySink);
        equals(1, reorderedLegacyManifest.version, "legacy version last");
        equals(1, reorderedLegacyGlobal.size(), "legacy global processed");
        equals(1, reorderedLegacySink.begin, "legacy reordered begin once");
        equals(1, reorderedLegacySink.end, "legacy reordered end once");
        equals("Old", reorderedLegacySink.header.title, "legacy header after collections");
        check(reorderedLegacySink.header.settings.contains("nextUrl"), "legacy settings after collections");
        equals(1, reorderedLegacySink.header.chapterCount, "legacy chapter count fingerprinted");
        equals(BackupMerge.firstChapterHash("T"), reorderedLegacySink.header.firstChapterHash,
                "legacy first chapter hash fingerprinted");
        equals(1, reorderedLegacySink.chapters.size(), "legacy chapter before translation");
        equals(1, reorderedLegacySink.translations.size(), "legacy translation before chapters");
        equals(0, reorderedLegacySink.translations.get(0).chapterIndex, "legacy translation key");
        equals(List.of("begin", "chapter", "translation", "resume", "end"), reorderedLegacySink.events,
                "legacy reordered collections applied canonically");

        // Export rejects a chapter larger than the import limit and names the book and chapter.
        final String tooLong = "x".repeat(BackupFormat.MAX_STRING_CHARS + 1);
        BackupFormat.BookData bigBook = new BackupFormat.BookData();
        bigBook.uid = "uid-big";
        bigBook.title = "Big Book";
        bigBook.chapters = consumer -> {
            BackupFormat.ChapterData chapter = new BackupFormat.ChapterData();
            chapter.index = 0;
            chapter.title = "Huge Chapter";
            chapter.text = tooLong;
            consumer.accept(chapter);
        };
        boolean exportRejected = false;
        try {
            BackupFormat.writeBook(new JsonWriter(new StringWriter()), bigBook);
        } catch (IOException expected) {
            exportRejected = expected.getMessage() != null
                    && expected.getMessage().contains("Big Book")
                    && expected.getMessage().contains("Huge Chapter");
        }
        check(exportRejected, "oversized chapter export must fail naming book and chapter");

        // A single oversized JSON string is rejected by the filtering Reader before the full
        // synthetic input (much larger than the limit) is ever consumed or materialized.
        final String hugePrefix = "{\"uid\":\"u\",\"title\":\"Huge\",\"chapters\":[{\"index\":0,"
                + "\"title\":\"C\",\"text\":\"";
        final String hugeSuffix = "\"}]}";
        final long hugeStringChars = (long) BackupFormat.MAX_STRING_CHARS * 3;
        final long hugeTotal = hugePrefix.length() + hugeStringChars + hugeSuffix.length();
        final long[] produced = {0};
        Reader huge = new Reader() {
            private long position;

            @Override public int read(char[] buffer, int offset, int length) {
                if (position >= hugeTotal) return -1;
                int count = (int) Math.min(length, hugeTotal - position);
                for (int i = 0; i < count; i++) {
                    long at = position + i;
                    char ch;
                    if (at < hugePrefix.length()) ch = hugePrefix.charAt((int) at);
                    else if (at < hugePrefix.length() + hugeStringChars) ch = 'a';
                    else ch = hugeSuffix.charAt((int) (at - hugePrefix.length() - hugeStringChars));
                    buffer[offset + i] = ch;
                }
                position += count;
                produced[0] += count;
                return count;
            }

            @Override public void close() { }
        };
        boolean limitedFailed = false;
        try {
            BackupFormat.readBookObject(new JsonReader(BackupFormat.limitedReader(huge)), new RecordingSink());
        } catch (IOException expected) {
            limitedFailed = expected.getMessage() != null && expected.getMessage().contains("too large");
        }
        check(limitedFailed, "oversized JSON string must fail with IOException");
        check(produced[0] < hugeTotal, "filtering reader must stop before consuming the full input");
        check(produced[0] <= (long) BackupFormat.MAX_STRING_CHARS + 65536L,
                "filtering reader must enforce the limit before the full string is read: " + produced[0]);

        // Damaged settings survive the backup verbatim instead of being replaced with defaults.
        BackupFormat.BookData damaged = sampleBook();
        damaged.settings = "{broken settings";
        StringWriter damagedRaw = new StringWriter();
        JsonWriter damagedWriter = new JsonWriter(damagedRaw);
        BackupFormat.writeBook(damagedWriter, damaged);
        damagedWriter.flush();
        String damagedJson = damagedRaw.toString();
        check(damagedJson.contains("\"settings\":\"{broken settings\""),
                "damaged settings must be exported verbatim as a JSON string");
        RecordingSink damagedSink = new RecordingSink();
        BackupFormat.readBookObject(new JsonReader(new StringReader(damagedJson)), damagedSink);
        equals("{broken settings", damagedSink.header.settings, "damaged settings preserved on read");
        check(damagedSink.header.settingsPresent, "damaged settings marked present");

        // Reordered book with many chapters: collection items are staged on disk one at a time.
        int many = 300;
        StringBuilder manyJson = new StringBuilder();
        manyJson.append("{\"translations\":[{\"chapterIndex\":0,\"passageIndex\":0,")
                .append("\"sourceRevision\":\"r\",\"model\":\"gemini\",\"promptVersion\":1,")
                .append("\"styleRevision\":0,\"glossaryRevision\":0,\"revision\":1,\"state\":\"done\",")
                .append("\"text\":\"T\",\"updated\":5}],\"chapters\":[");
        for (int i = 0; i < many; i++) {
            if (i > 0) manyJson.append(',');
            manyJson.append("{\"index\":").append(i)
                    .append(",\"title\":\"C").append(i)
                    .append("\",\"text\":\"Text ").append(i).append("\"}");
        }
        manyJson.append("],\"title\":\"Many\",\"author\":\"\",\"cover\":\"\",\"source\":\"\",")
                .append("\"kind\":\"text\",\"created\":1,\"lastOpened\":2,\"settings\":{}}");
        File spoolDir = Files.createTempDirectory("readit-spool-test").toFile();
        try {
            BackupFormat.StagingStats stats = new BackupFormat.StagingStats();
            RecordingSink manySink = new RecordingSink();
            BackupFormat.readBookObject(new JsonReader(new StringReader(manyJson.toString())),
                    manySink, spoolDir, stats);
            equals(1, manySink.begin, "many-chapter begin once");
            equals(1, manySink.end, "many-chapter end once");
            equals(0, manySink.aborted, "many-chapter no abort");
            equals("Many", manySink.header.title, "header field after many collections");
            equals(many, manySink.chapters.size(), "all many chapters replayed");
            equals("C0", manySink.chapters.get(0).title, "first staged chapter");
            equals("C" + (many - 1), manySink.chapters.get(many - 1).title, "last staged chapter");
            equals(many, manySink.header.chapterCount, "staging header chapter count");
            equals(BackupMerge.firstChapterHash("Text 0"), manySink.header.firstChapterHash,
                    "staging header first chapter fingerprint");
            equals(1, manySink.translations.size(), "translation replayed after chapters");
            check(stats.stagedItems == many + 1L, "staged items counted via staging API: " + stats.stagedItems);
            check(stats.spooledFiles == 2, "two collection spool files expected: " + stats.spooledFiles);
            check(stats.openSpoolFiles == 0, "spool files cleaned up: " + stats.openSpoolFiles);
            check(stats.peakBufferedItems <= 1, "at most one collection item buffered in memory: "
                    + stats.peakBufferedItems);
            File[] leftovers = spoolDir.listFiles();
            check(leftovers != null && leftovers.length == 0, "spool temp directory left clean");
        } finally {
            File[] leftovers = spoolDir.listFiles();
            if (leftovers != null) for (File file : leftovers) file.delete();
            spoolDir.delete();
        }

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
