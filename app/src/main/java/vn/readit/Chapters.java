package vn.readit;

import java.util.List;
import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Chapter numbering that keeps authored numbers and leaves front/back matter unnumbered. */
final class Chapters {
    private static final Pattern CHAPTER = Pattern.compile(
            "(?i)^\\s*(?:(?:chapter|chương|chap)\\.?\\s*|ch\\.?\\s*)"
                    + "([0-9]+(?:\\.[0-9]+)?|[ivxlcdm]+)\\b");
    private static final Pattern NUMBERED = Pattern.compile("^\\s*([0-9]+(?:\\.[0-9]+)?)[.)]\\s+");
    private static final Pattern SECTION = Pattern.compile(
            "(?i)^\\s*(?:prologue|epilogue|afterword|foreword|preface|introduction|interlude|"
                    + "intermission|side\\s*story|extra|bonus|appendix|coda|notes?|acknowledg\\w*|"
                    + "about\\s+the\\s+author|illustrations?|title\\s+page|cover|table\\s+of\\s+contents|"
                    + "cast|dramatis\\s+personae|glossary|timeline|omake|"
                    + "part\\s+(?:\\d+(?:\\.\\d+)?|[ivxlcdm]+|one|two|three|four|five|six|seven|eight|nine|ten)\\b|"
                    + "book\\s+(?:\\d+(?:\\.\\d+)?|[ivxlcdm]+)\\b|"
                    + "volume\\s+(?:\\d+(?:\\.\\d+)?|[ivxlcdm]+)\\b|"
                    + "section\\s+(?:\\d+(?:\\.\\d+)?|[ivxlcdm]+)\\b)\\b");

    private Chapters() {}

    static boolean isSection(String title) {
        return title != null && SECTION.matcher(title).find();
    }

    /** Returns the authored number (padded to two digits) or the chapter-like ordinal. */
    static String number(String title, int ordinal) {
        if (isSection(title)) return "";
        String explicit = explicitNumber(title);
        if (explicit != null) return pad(explicit);
        return ordinal > 0 ? String.format(Locale.ROOT, "%02d", ordinal) : "";
    }

    static String explicitNumber(String title) {
        if (title == null) return null;
        Matcher matcher = CHAPTER.matcher(title);
        if (matcher.find()) {
            String value = matcher.group(1);
            if (Character.isDigit(value.charAt(0)) || isRomanNumeral(value)) return value;
        }
        matcher = NUMBERED.matcher(title);
        return matcher.find() ? matcher.group(1) : null;
    }

    /** Strict Roman numeral syntax, so words like "Child" or "Civil" are never chapter numbers. */
    static boolean isRomanNumeral(String value) {
        if (value == null || value.isEmpty()) return false;
        String upper = value.toUpperCase(Locale.ROOT);
        return upper.matches("M{0,3}(CM|CD|D?C{0,3})(XC|XL|L?X{0,3})(IX|IV|V?I{0,3})");
    }

    static String pad(String number) {
        if (number == null || number.isEmpty()) return "";
        if (number.matches("[ivxlcdmIVXLCDM]+")) return number.toUpperCase(Locale.ROOT);
        int dot = number.indexOf('.');
        String whole = dot < 0 ? number : number.substring(0, dot);
        if (whole.length() == 1) whole = "0" + whole;
        return dot < 0 ? whole : whole + number.substring(dot);
    }

    /** "01  The First Showdown", "Prologue: Feldway", "Afterword". */
    static String listLabel(List<Library.ChapterRow> chapters, Library.ChapterRow chapter) {
        int ordinal = 0;
        for (Library.ChapterRow item : chapters) {
            if (!isSection(item.title)) ordinal++;
            if (item.id == chapter.id) break;
        }
        return label(chapter, ordinal);
    }

    /** Computes every chapter label in one pass instead of rescanning the list per row. */
    static List<String> listLabels(List<Library.ChapterRow> chapters) {
        List<String> labels = new ArrayList<>(chapters.size());
        int ordinal = 0;
        for (Library.ChapterRow chapter : chapters) {
            if (!isSection(chapter.title)) ordinal++;
            labels.add(label(chapter, ordinal));
        }
        return labels;
    }

    private static String label(Library.ChapterRow chapter, int ordinal) {
        String number = number(chapter.title, ordinal);
        String title = Reader.chapterDisplay(chapter.title);
        return number.isEmpty() ? title : number + "  " + title;
    }
}
