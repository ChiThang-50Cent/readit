package vn.readit;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Pure data-selection helpers used by the repository; desktop-testable without Android. */
final class RepositoryLogic {
    private RepositoryLogic() {}

    static Library.ChapterRow chapterById(List<Library.ChapterRow> chapters, long id) {
        if (chapters == null) return null;
        for (Library.ChapterRow chapter : chapters) if (chapter.id == id) return chapter;
        return null;
    }

    static Library.ChapterRow resumeChapter(List<Library.ChapterRow> chapters, Library.ResumeRow resume) {
        return resume == null ? null : chapterById(chapters, resume.chapterId);
    }

    static List<Library.JobRow> activeJobs(List<Library.JobRow> jobs) {
        List<Library.JobRow> active = new ArrayList<>();
        if (jobs != null) for (Library.JobRow job : jobs) if (!"done".equals(job.state)) active.add(job);
        return active;
    }

    static Set<Long> busyBooks(List<Library.JobRow> jobs) {
        Set<Long> busy = new HashSet<>();
        if (jobs != null) for (Library.JobRow job : jobs) if (!"done".equals(job.state)) busy.add(job.bookId);
        return busy;
    }

    static List<Library.BookRow> offlineBooks(int filter, List<Library.BookRow> allBooks, Set<Long> busyBooks) {
        List<Library.BookRow> offline = new ArrayList<>();
        if (filter == 0 && allBooks != null) {
            for (Library.BookRow book : allBooks) if (!busyBooks.contains(book.id)) offline.add(book);
        }
        return offline;
    }

    static String downloadsSignature(int filter, List<Library.JobRow> active, List<Library.BookRow> offline) {
        StringBuilder signature = new StringBuilder();
        signature.append(filter).append('|');
        if (active != null) for (Library.JobRow job : active)
            signature.append(job.id).append(':').append(job.state).append(',');
        signature.append('|');
        if (offline != null) for (Library.BookRow book : offline) signature.append(book.id).append(',');
        signature.append('|').append(active == null || active.isEmpty()).append('|')
                .append(offline == null || offline.isEmpty());
        return signature.toString();
    }

    /** Trim a long preview at a word boundary, with a hard cut for text without spaces. */
    static String previewExcerpt(String text, int limit, int fallbackCut) {
        if (text == null) return "";
        String clean = text.replaceAll("\\s+", " ").trim();
        if (clean.length() <= limit) return clean;
        int cut = clean.lastIndexOf(' ', limit);
        return clean.substring(0, cut > fallbackCut ? cut : limit) + "…";
    }
}
