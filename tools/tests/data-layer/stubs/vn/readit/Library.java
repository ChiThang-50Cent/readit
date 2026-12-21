package vn.readit;

/** Minimal Library surface needed by the pure-Java Chapters tests. */
final class Library {
    static final class ChapterRow {
        final long id;
        final int index;
        final String title;

        ChapterRow(long id, int index, String title) {
            this.id = id;
            this.index = index;
            this.title = title;
        }
    }
}
