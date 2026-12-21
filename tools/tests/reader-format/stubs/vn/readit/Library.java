package vn.readit;

/** Minimal Library rows for ReaderFormat desktop tests. */
final class Library {
    static final class BookRow {
        long id;
        String title, author, cover, source, kind, settings, nextUrl, uid;
        long created, lastOpened;
    }

    static final class ChapterRow {
        long id, bookId;
        int index;
        String title, sourceUrl, sourceRevision, state, textFile;
    }
}
