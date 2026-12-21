package vn.readit;

import java.util.Arrays;
import java.util.List;

/** Desktop regression for chapter-number detection and single-pass chapter labels. */
public final class ChaptersTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void equals(Object expected, Object actual, String label) {
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(label + ": expected [" + expected + "] got [" + actual + "]");
    }

    public static void main(String[] args) {
        check(Chapters.isRomanNumeral("IV"), "IV is Roman");
        check(Chapters.isRomanNumeral("ix"), "lowercase ix is Roman");
        check(Chapters.isRomanNumeral("MCMXCIV"), "MCMXCIV is Roman");
        check(!Chapters.isRomanNumeral("ILD"), "ILD is not Roman");
        check(!Chapters.isRomanNumeral("Civil"), "Civil is not Roman");
        check(!Chapters.isRomanNumeral("Child"), "Child is not Roman");
        check(!Chapters.isRomanNumeral(""), "empty is not Roman");
        check(!Chapters.isRomanNumeral(null), "null is not Roman");

        equals(null, Chapters.explicitNumber("Child"), "Child is not a chapter number");
        equals(null, Chapters.explicitNumber("Chapter Civil War"), "Chapter Civil War is not a number");
        equals("12", Chapters.explicitNumber("Chapter 12"), "Chapter 12");
        equals("4.5", Chapters.explicitNumber("Ch. 4.5: Interlude"), "Ch. 4.5");
        equals("IV", Chapters.explicitNumber("Chapter IV - Return"), "Chapter IV");
        equals("IX", Chapters.explicitNumber("Chapter IX"), "Chapter IX");
        equals("7", Chapters.explicitNumber("Chương 7"), "Chương 7");
        equals("3", Chapters.explicitNumber("3. The End"), "numbered title");
        equals("5", Chapters.explicitNumber("Chapter5"), "Chapter5");

        equals("01", Chapters.number("Child", 1), "ordinal for Child");
        equals("02", Chapters.number("Chapter Civil War", 2), "ordinal for Chapter Civil War");
        equals("IV", Chapters.number("Chapter IV", 9), "authored Roman number wins");
        equals("", Chapters.number("Prologue", 1), "section has no number");
        equals("04.5", Chapters.pad("4.5"), "decimal padding");

        List<Library.ChapterRow> rows = Arrays.asList(
                new Library.ChapterRow(10, 0, "Prologue"),
                new Library.ChapterRow(11, 1, "Child"),
                new Library.ChapterRow(12, 2, "Chapter Civil War"),
                new Library.ChapterRow(13, 3, "Chapter IX: Home"));
        List<String> labels = Chapters.listLabels(rows);
        equals(4, labels.size(), "label count");
        equals("Prologue", labels.get(0), "prologue label");
        equals("01  Child", labels.get(1), "Child label");
        equals("02  Chapter Civil War", labels.get(2), "Chapter Civil War label");
        equals("IX  Home", labels.get(3), "authored chapter label");
        for (int i = 0; i < rows.size(); i++)
            equals(labels.get(i), Chapters.listLabel(rows, rows.get(i)), "single-row label matches " + i);
        System.out.println("ChaptersTest: ALL PASS");
    }
}
