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
    private static final Set<String> NAME_STOPWORDS = new HashSet<>(java.util.Arrays.asList(
            "the", "and", "but", "for", "with", "from", "that", "this", "these", "those", "then", "than",
            "when", "where", "why", "how", "what", "who", "whom", "his", "her", "hers", "him", "she", "they",
            "them", "their", "there", "here", "have", "has", "had", "was", "were", "are", "will", "would",
            "could", "should", "after", "before", "about", "into", "onto", "over", "under", "again", "still",
            "even", "only", "also", "just", "some", "such", "very", "much", "many", "more", "most", "other",
            "another", "chapter", "volume", "prologue", "epilogue", "afterword", "interlude", "part",
            "yes", "not", "now", "one", "two", "three", "first", "last", "next", "back", "down", "out", "off",
            "however", "therefore", "moreover", "meanwhile", "instead", "perhaps", "maybe", "indeed", "still",
            "you", "your", "yours", "we", "our", "ours", "us", "i", "it", "its", "he", "him", "she", "her",
            "they", "them", "their", "theirs", "who", "whom", "whose", "which", "what", "whatever", "whoever",
            "king", "queen", "lord", "lady", "demon", "hero", "heroine", "prince", "princess", "sir", "madam",
            "mr", "mrs", "ms", "miss", "doctor", "captain", "general", "master", "god", "goddess", "saint",
            "oh", "ah", "well", "so", "as", "at", "by", "in", "on", "of", "to", "up", "for", "and", "but",
            "or", "nor", "if", "while", "because", "though", "although", "since", "until", "unless", "yet",
            "ever", "never", "always", "sometimes", "often", "soon", "later", "today", "tomorrow", "yesterday",
            "everyone", "everybody", "someone", "somebody", "anyone", "anybody", "nobody", "nothing", "something",
            "anything", "everything", "here", "there", "where", "everywhere", "somewhere", "anywhere", "nowhere"));

    private static final java.util.regex.Pattern NAME = java.util.regex.Pattern.compile("\\b[\\p{Lu}][\\p{Ll}'’\\-]{2,}\\b");

    /** Capitalised names that appear mid-sentence, ranked by frequency (up to 40). */
    static List<String> chapterNames(String text) {
        if (text == null || text.isEmpty()) return new ArrayList<>();
        if (text.length() > 200_000) text = text.substring(0, 200_000);
        java.util.regex.Matcher matcher = NAME.matcher(text);
        java.util.Map<String, Integer> counts = new java.util.LinkedHashMap<>();
        java.util.Map<String, Integer> midSentence = new java.util.LinkedHashMap<>();
        while (matcher.find()) {
            String value = matcher.group().replaceAll("['’]s$", "")
                    .replaceAll("-(sama|san|kun|chan|dono|senpai|sensei)$", "");
            if (value.length() < 3) continue;
            if (value.indexOf('\'') >= 0 || value.indexOf('’') >= 0) continue;
            if (NAME_STOPWORDS.contains(value.toLowerCase(java.util.Locale.ROOT))) continue;
            counts.put(value, counts.getOrDefault(value, 0) + 1);
            int previous = matcher.start() - 1;
            while (previous >= 0 && Character.isWhitespace(text.charAt(previous))) previous--;
            boolean mid = previous >= 0 && (Character.isLetterOrDigit(text.charAt(previous))
                    || text.charAt(previous) == ',' || text.charAt(previous) == '-'
                    || text.charAt(previous) == '’');
            if (mid) midSentence.put(value, midSentence.getOrDefault(value, 0) + 1);
        }
        List<java.util.Map.Entry<String, Integer>> ranked = new ArrayList<>();
        for (java.util.Map.Entry<String, Integer> entry : counts.entrySet())
            if (midSentence.containsKey(entry.getKey())) ranked.add(entry);
        ranked.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        List<String> result = new ArrayList<>();
        for (java.util.Map.Entry<String, Integer> entry : ranked) {
            result.add(entry.getKey());
            if (result.size() >= 40) break;
        }
        return result;
    }

}
