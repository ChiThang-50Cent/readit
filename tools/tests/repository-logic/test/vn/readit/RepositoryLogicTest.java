package vn.readit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Desktop regression for the repository's selection and signature helpers. */
public final class RepositoryLogicTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void equals(Object expected, Object actual, String label) {
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(label + ": expected [" + expected + "] got [" + actual + "]");
    }

    public static void main(String[] args) {
        Library.ChapterRow first = chapter(10, 1, "Prologue");
        Library.ChapterRow second = chapter(11, 2, "One");
        List<Library.ChapterRow> chapters = Arrays.asList(first, second);
        equals(first, RepositoryLogic.chapterById(chapters, 10), "chapter by id");
        check(RepositoryLogic.chapterById(chapters, 99) == null, "missing chapter");
        check(RepositoryLogic.chapterById(null, 10) == null, "null chapters");

        Library.ResumeRow resume = new Library.ResumeRow();
        resume.chapterId = 11;
        equals(second, RepositoryLogic.resumeChapter(chapters, resume), "resume chapter");
        check(RepositoryLogic.resumeChapter(chapters, null) == null, "null resume");
        resume.chapterId = 42;
        check(RepositoryLogic.resumeChapter(chapters, resume) == null, "missing resume chapter");

        Library.JobRow done = job(1, 5, "done");
        Library.JobRow queued = job(2, 5, "queued");
        Library.JobRow running = job(3, 6, "running");
        List<Library.JobRow> jobs = Arrays.asList(done, queued, running);
        List<Library.JobRow> active = RepositoryLogic.activeJobs(jobs);
        check(active.size() == 2 && active.get(0).id == 2 && active.get(1).id == 3, "active jobs exclude done");
        check(RepositoryLogic.activeJobs(null).isEmpty(), "null jobs");

        List<Library.BookRow> books = Arrays.asList(book(5, "A"), book(6, "B"), book(7, "C"));
        List<Library.BookRow> offline = RepositoryLogic.offlineBooks(0, books, RepositoryLogic.busyBooks(jobs));
        String firstSignature = RepositoryLogic.downloadsSignature(0, active, offline);
        String same = RepositoryLogic.downloadsSignature(0,
                RepositoryLogic.activeJobs(jobs),
                RepositoryLogic.offlineBooks(0, books, RepositoryLogic.busyBooks(jobs)));
        equals(firstSignature, same, "signature is stable");
        check(!RepositoryLogic.downloadsSignature(1, active, books).equals(firstSignature),
                "filter changes signature");
        check(!RepositoryLogic.downloadsSignature(0, active, books.subList(0, 2)).equals(firstSignature),
                "offline list changes signature");
        Library.JobRow finished = job(2, 5, "done");
        List<Library.JobRow> changed = Arrays.asList(done, finished, running);
        check(!RepositoryLogic.downloadsSignature(0, RepositoryLogic.activeJobs(changed), books)
                .equals(firstSignature), "job state changes signature");

        List<Library.BookRow> available = RepositoryLogic.offlineBooks(0, books, RepositoryLogic.busyBooks(jobs));
        check(available.size() == 1 && available.get(0).id == 7, "busy books are not offline");
        check(RepositoryLogic.offlineBooks(1, books, RepositoryLogic.busyBooks(jobs)).isEmpty(),
                "active filter has no offline list");
        check(RepositoryLogic.activeJobs(new ArrayList<>()).isEmpty(), "empty jobs");

        equals("ngắn", RepositoryLogic.previewExcerpt("  ngắn  ", 170, 80), "short excerpt collapses whitespace");
        String longText = "Một câu rất dài " + "x".repeat(100);
        String excerpt = RepositoryLogic.previewExcerpt(longText, 20, 8);
        check(excerpt.endsWith("…"), "long excerpt ends with ellipsis");
        int content = excerpt.length() - 1;
        check(content <= 20 && content > 8, "long excerpt cut near limit: " + excerpt);
        String glued = "y".repeat(100);
        equals("y".repeat(20) + "…", RepositoryLogic.previewExcerpt(glued, 20, 8), "hard cut without spaces");
        equals("", RepositoryLogic.previewExcerpt(null, 20, 8), "null excerpt");

        List<String> names = RepositoryLogic.chapterNames("Alice met Bob. Bob smiled at Alice.");
        check(names.contains("Alice") && names.contains("Bob"), "mid-sentence names are extracted");
        check(RepositoryLogic.chapterNames("").isEmpty(), "empty text has no names");
        check(RepositoryLogic.chapterNames(null).isEmpty(), "null text has no names");

        System.out.println("RepositoryLogicTest: ALL PASS");
    }

    private static Library.ChapterRow chapter(long id, int index, String title) {
        Library.ChapterRow row = new Library.ChapterRow();
        row.id = id;
        row.index = index;
        row.title = title;
        return row;
    }

    private static Library.JobRow job(long id, long bookId, String state) {
        Library.JobRow row = new Library.JobRow();
        row.id = id;
        row.bookId = bookId;
        row.state = state;
        return row;
    }

    private static Library.BookRow book(long id, String title) {
        Library.BookRow row = new Library.BookRow();
        row.id = id;
        row.title = title;
        return row;
    }
}
