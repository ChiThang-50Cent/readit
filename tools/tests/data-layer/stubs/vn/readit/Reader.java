package vn.readit;

/** Mirrors Reader.chapterDisplay without pulling Android Activity dependencies into tests. */
final class Reader {
    static String chapterDisplay(String chapter) {
        if (chapter == null) return "";
        String stripped = chapter.replaceFirst(
                "(?i)^\\s*(?:chapter|chap\\.?|ch\\.?|chương)\\s*(?:\\d+(?:\\.\\d+)?|[ivxlcdm]+)"
                        + "\\s*[:.\\-–—]\\s*", "");
        stripped = stripped.replaceFirst("^\\s*\\d+(?:\\.\\d+)?[.)]\\s+", "");
        return stripped.trim();
    }
}
