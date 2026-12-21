package vn.readit;

import java.util.Locale;

/** Screen-independent display strings and small formatting helpers shared by screens. */
final class ReaderFormat {
    private ReaderFormat() {}

    static String shortTitle(String title) {
        if (title == null) return "";
        int separator = title.lastIndexOf(" · ");
        if (separator > 0 && separator + 3 < title.length()) return title.substring(separator + 3).trim();
        if (title.startsWith("Slime Reader")) {
            int dash = title.indexOf("Volume");
            if (dash > 0) return title.substring(dash).trim();
        }
        return title;
    }

    static String shortBookTitle(Library.BookRow book) {
        return book == null ? "" : shortTitle(book.title);
    }

    static String speed(float value) {
        if (Math.abs(value - Math.rint(value)) < 0.001f) return String.format(Locale.ROOT, "%.0f×", value);
        String text = String.format(Locale.ROOT, "%.2f", value);
        while (text.endsWith("0")) text = text.substring(0, text.length() - 1);
        if (text.endsWith(".")) text = text.substring(0, text.length() - 1);
        return text.replace('.', ',') + "×";
    }

    static String speedText(float value) {
        return speed(value).replace('.', ',');
    }

    static String chapterDisplay(String chapter) {
        if (chapter == null) return "";
        String stripped = chapter.replaceFirst(
                "(?i)^\\s*(?:chapter|chap\\.?|ch\\.?|chương)\\s*(?:\\d+(?:\\.\\d+)?|[ivxlcdm]+)"
                        + "\\s*[:.\\-–—]\\s*", "");
        stripped = stripped.replaceFirst("^\\s*\\d+(?:\\.\\d+)?[.)]\\s+", "");
        return stripped.trim();
    }

    static String chapterShort(String chapter) {
        String display = chapterDisplay(chapter);
        int colon = display.lastIndexOf(": ");
        if (colon > 0 && colon + 2 < display.length()) return display.substring(colon + 2).trim();
        return display;
    }

    static String partOfChapter(String chapter) {
        if (chapter == null || chapter.isEmpty()) return "";
        int colon = chapter.indexOf(':');
        if (colon > 0) return chapter.substring(0, colon).trim();
        int space = chapter.indexOf(' ');
        return space > 0 ? chapter.substring(0, space) : chapter;
    }

    static String bookAuthorLine(Library.BookRow book) {
        if (book == null) return "";
        String author = book.author == null ? "" : book.author.trim();
        if (!author.isEmpty()) return author;
        String title = book.title == null ? "" : book.title;
        int separator = title.lastIndexOf(" · ");
        if (separator > 0) return title.substring(0, separator).trim();
        if ("epub".equals(book.kind)) return "EPUB";
        if ("web".equals(book.kind)) return "Web";
        if ("html".equals(book.kind)) return "HTML";
        return "Văn bản";
    }

    static String spanText(long millis) {
        long minutes = millis <= 0 ? 0 : Math.max(1, Math.round(millis / 60000.0));
        if (minutes < 60) return minutes + " phút";
        long hours = minutes / 60;
        long rest = minutes % 60;
        return rest == 0 ? hours + " giờ" : hours + " giờ " + rest + " phút";
    }

    static int toDp(int px, float density) {
        return Math.round(px / Math.max(1f, density));
    }

    static String viLanguage(String code) {
        if (code == null) return "Tự nhận diện";
        switch (code) {
            case Language.EN: return "Tiếng Anh";
            case Language.JA: return "Tiếng Nhật";
            case Language.ZH: return "Tiếng Trung";
            case Language.KO: return "Tiếng Hàn";
            case Language.VI: return "Tiếng Việt";
            default: return "Tự nhận diện";
        }
    }

    static String viModeName(String mode, String targetLang) {
        String chosen = Reading.mode(mode);
        if (Reading.ORIGINAL.equals(chosen)) return "Gốc";
        if (Reading.BILINGUAL.equals(chosen)) return "Song ngữ";
        return viLanguage(targetLang);
    }

    static String viRegister(String register) {
        if ("formal".equals(register)) return "Trang trọng";
        if ("casual".equals(register)) return "Đời thường";
        if ("lyrical".equals(register)) return "Trữ tình";
        return "Tự nhiên";
    }

    static String viPackKind(String kind) {
        if ("engine".equals(kind)) return "Bộ máy";
        if ("voice".equals(kind)) return "Gói giọng";
        if ("codec".equals(kind)) return "Bộ giải mã";
        return kind == null ? "" : kind;
    }

    static String breakable(String value) {
        if (value == null) return "";
        StringBuilder out = new StringBuilder(value.length() + 12);
        int run = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            out.append(c);
            if (Character.isWhitespace(c) || c == '-' || c == '_' || c == '@' || c == '.' || c == '/') {
                run = 0;
            } else if (++run >= 12) {
                out.append('\u200B');
                run = 0;
            }
        }
        return out.toString();
    }

    static String themeLabel(int theme) {
        switch (theme) {
            case 1: return "Đen tuyền";
            case 2: return "Sáng";
            case 3: return "Giấy";
            default: return "Đêm";
        }
    }

    static String targetLanguageLabel(String code) {
        if (Language.EN.equals(code)) return "Tiếng Anh";
        if (Language.JA.equals(code)) return "Tiếng Nhật";
        if (Language.ZH.equals(code)) return "Tiếng Trung";
        if (Language.KO.equals(code)) return "Tiếng Hàn";
        return "Tiếng Việt";
    }

    static String titleCase(String value) {
        if (value == null || value.isEmpty()) return "";
        return Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }

    /** Model pack part of a voice ID ({@code pack/preset}). */
    static String packOf(String voiceId) {
        if (voiceId == null) return "";
        int slash = voiceId.indexOf('/');
        return slash < 0 ? voiceId : voiceId.substring(0, slash);
    }

    static String scopeValue(int position) {
        if (position == 4) return "whole";
        int[] counts = {1, 3, 5, 10};
        return "next:" + counts[Math.max(0, Math.min(3, position))];
    }
}
