package vn.readit;

import static vn.readit.Strings.tr;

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
        String text = String.format(Strings.locale(), "%.2f", value);
        while (text.endsWith("0")) text = text.substring(0, text.length() - 1);
        return text + "×";
    }

    static String speedText(float value) {
        return speed(value);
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
        return tr(R.string.plain_text);
    }

    static String spanText(long millis) {
        long minutes = millis <= 0 ? 0 : Math.max(1, Math.round(millis / 60000.0));
        if (minutes < 60) return tr(R.string.minutes, minutes);
        long hours = minutes / 60;
        long rest = minutes % 60;
        return rest == 0 ? tr(R.string.hours, hours) : tr(R.string.hours_minutes, hours, rest);
    }

    static int toDp(int px, float density) {
        return Math.round(px / Math.max(1f, density));
    }

    static String languageName(String code) {
        if (code == null) return tr(R.string.language_auto);
        switch (code) {
            case Language.EN: return tr(R.string.language_en);
            case Language.JA: return tr(R.string.language_ja);
            case Language.ZH: return tr(R.string.language_zh);
            case Language.KO: return tr(R.string.language_ko);
            case Language.VI: return tr(R.string.language_vi);
            default: return tr(R.string.language_auto);
        }
    }

    static String modeName(String mode, String targetLang) {
        String chosen = Reading.mode(mode);
        if (Reading.ORIGINAL.equals(chosen)) return tr(R.string.mode_original);
        if (Reading.BILINGUAL.equals(chosen)) return tr(R.string.mode_bilingual);
        return languageName(targetLang);
    }

    static String registerName(String register) {
        if ("formal".equals(register)) return tr(R.string.register_formal);
        if ("casual".equals(register)) return tr(R.string.register_casual);
        if ("lyrical".equals(register)) return tr(R.string.register_lyrical);
        return tr(R.string.register_natural);
    }

    static String packKind(String kind) {
        if ("engine".equals(kind)) return tr(R.string.kind_engine);
        if ("voice".equals(kind)) return tr(R.string.kind_voice);
        if ("codec".equals(kind)) return tr(R.string.kind_codec);
        return kind == null ? "" : kind;
    }

    /**
     * Voice packs describe a voice in Vietnamese as "gender · region · style". Known parts are shown
     * in the app language; other text is kept as the pack wrote it.
     */
    static String voiceDescription(String description) {
        String[] parts = description.split(" · ");
        if (parts.length != 3) return description;
        switch (parts[0]) {
            case "Nam": parts[0] = tr(R.string.voice_male); break;
            case "Nữ": parts[0] = tr(R.string.voice_female); break;
        }
        switch (parts[1]) {
            case "Bắc": parts[1] = tr(R.string.voice_north); break;
            case "Trung": parts[1] = tr(R.string.voice_central); break;
            case "Nam": parts[1] = tr(R.string.voice_south); break;
        }
        switch (parts[2]) {
            case "Giọng đọc tự nhiên": parts[2] = tr(R.string.voice_natural); break;
            case "Phong cách tự nhiên": parts[2] = tr(R.string.voice_style_natural); break;
            case "Phong cách tin tức": parts[2] = tr(R.string.voice_style_news); break;
            case "Phong cách kể chuyện": parts[2] = tr(R.string.voice_style_storytelling); break;
            case "Phong cách đọc truyện": parts[2] = tr(R.string.voice_style_reading); break;
        }
        return String.join(" · ", parts);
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
            case 1: return tr(R.string.theme_black);
            case 2: return tr(R.string.theme_light);
            case 3: return tr(R.string.theme_paper);
            default: return tr(R.string.theme_dark);
        }
    }

    static String targetLanguageLabel(String code) {
        return languageName(code == null || Language.AUTO.equals(code) ? Language.VI : code);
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
