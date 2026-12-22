package vn.readit;

import java.util.ArrayList;
import java.util.List;

/** Minimal data rows for RepositoryLogic desktop tests. */
final class Library {
    static final class BookRow {
        long id;
        String title;
    }

    static final class ChapterRow {
        long id, bookId;
        int index;
        String title;
    }

    static final class JobRow {
        long id, bookId;
        String level, scope, state, detail;
        int progress, total;
        boolean wifiOnly, chargingOnly;
    }

    static final class ResumeRow {
        long bookId, chapterId;
        int passageIndex, sentenceIndex;
        long msOffset;
    }
}
