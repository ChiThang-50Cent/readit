package vn.readit;

/** Desktop regression for screen-independent display formatting. */
public final class ReaderFormatTest {
    private static void equals(Object expected, Object actual, String label) {
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(label + ": expected [" + expected + "] got [" + actual + "]");
    }

    public static void main(String[] args) {
        equals("Sách", ReaderFormat.shortTitle("Tác giả · Sách"), "short title strips prefix");
        equals("Volume 1", ReaderFormat.shortTitle("Slime Reader · Volume 1"), "slime title keeps volume");
        equals("", ReaderFormat.shortTitle(null), "null title");

        equals("Ch1", ReaderFormat.chapterDisplay("Chapter 1: Ch1"), "chapter display strips prefix");
        equals("Home", ReaderFormat.chapterDisplay("Chương 12.5 - Home"), "vietnamese chapter prefix");
        equals("Child", ReaderFormat.chapterDisplay("Child"), "plain title unchanged");
        equals("Ch1", ReaderFormat.chapterShort("Chapter 1: Ch1"), "chapter short after colon");
        equals("Chapter 1", ReaderFormat.partOfChapter("Chapter 1: Ch1"), "part before colon");

        Library.BookRow book = new Library.BookRow();
        book.title = "Tác giả · Sách";
        equals("Sách", ReaderFormat.shortBookTitle(book), "book short title");
        equals("", ReaderFormat.shortBookTitle(null), "null book short title");
        book.title = "Author · Title";
        equals("Author", ReaderFormat.bookAuthorLine(book), "author from title prefix");
        book.author = "Real Author";
        equals("Real Author", ReaderFormat.bookAuthorLine(book), "explicit author wins");
        book.author = "";
        book.title = "Plain";
        book.kind = "epub";
        equals("EPUB", ReaderFormat.bookAuthorLine(book), "epub byline fallback");

        equals("0 phút", ReaderFormat.spanText(0), "zero span");
        equals("1 phút", ReaderFormat.spanText(30_000), "minimum minute");
        equals("2 giờ", ReaderFormat.spanText(120 * 60_000), "whole hours");
        equals("1 giờ 30 phút", ReaderFormat.spanText(90 * 60_000), "hours and minutes");
        equals(28, ReaderFormat.toDp(84, 3f), "dp conversion");
        equals(84, ReaderFormat.toDp(84, 0f), "zero density");

        equals("Đen tuyền", ReaderFormat.themeLabel(1), "amoled theme");
        equals("Sáng", ReaderFormat.themeLabel(2), "light theme");
        equals("Giấy", ReaderFormat.themeLabel(3), "sepia theme");
        equals("Đêm", ReaderFormat.themeLabel(0), "dark theme");

        equals("Tiếng Nhật", ReaderFormat.languageName("ja"), "language label");
        equals("Tự nhận diện", ReaderFormat.languageName("auto"), "auto language");
        equals("Gốc", ReaderFormat.modeName("original", "vi"), "original mode");
        equals("Song ngữ", ReaderFormat.modeName("bilingual", "vi"), "bilingual mode");
        equals("Tiếng Anh", ReaderFormat.modeName("vietnamese", "en"), "target language mode");
        equals("Trang trọng", ReaderFormat.registerName("formal"), "register label");
        equals("Bộ máy", ReaderFormat.packKind("engine"), "pack kind");
        equals("Gói giọng", ReaderFormat.packKind("voice"), "voice pack kind");

        equals("1×", ReaderFormat.speedText(1f), "integer speed");
        equals("0,75×", ReaderFormat.speedText(0.75f), "fractional speed");
        equals("1,15×", ReaderFormat.speedText(1.15f), "two-digit speed");

        equals("Nữ · Nam · Phong cách tin tức", ReaderFormat.voiceDescription("Nữ · Nam · Phong cách tin tức"),
                "Vietnamese voice description");

        Strings.use("en");
        equals("0.75×", ReaderFormat.speedText(0.75f), "English decimal point");
        equals("1 hr 30 min", ReaderFormat.spanText(90 * 60_000), "English duration");
        equals("Bilingual", ReaderFormat.modeName("bilingual", "vi"), "English mode");
        equals("Japanese", ReaderFormat.languageName("ja"), "English language label");
        equals("Male · Southern · Storytelling style", ReaderFormat.voiceDescription("Nam · Nam · Phong cách kể chuyện"),
                "English voice description");
        equals("Male · Northern · Khác", ReaderFormat.voiceDescription("Nam · Bắc · Khác"), "unknown voice style");
        equals("Nam trầm", ReaderFormat.voiceDescription("Nam trầm"), "free-form voice description");
        equals("pack", ReaderFormat.packOf("pack/preset"), "pack prefix");
        equals("", ReaderFormat.packOf(null), "null voice pack");
        equals("next:1", ReaderFormat.scopeValue(0), "one chapter scope");
        equals("next:10", ReaderFormat.scopeValue(3), "ten chapter scope");
        equals("whole", ReaderFormat.scopeValue(4), "whole book scope");
        equals("next:10", ReaderFormat.scopeValue(99), "clamped scope");

        String broken = ReaderFormat.breakable("abcdefghijklmnop");
        if (!broken.contains("\u200B")) throw new AssertionError("long token must get a break opportunity");
        equals("", ReaderFormat.breakable(null), "null breakable");
        equals("Abc", ReaderFormat.titleCase("abc"), "title case");
        System.out.println("ReaderFormatTest: ALL PASS");
    }
}
