package vn.readit;

import android.content.Context;

/** Compile-only stand-in for the jsoup-based importer. */
final class Importer {
    static void migrateLegacy(Library library, Context context) { }
    static Library.ChapterRow addNextChapter(Library library, Library.BookRow book) throws java.io.IOException {
        return null;
    }
}
