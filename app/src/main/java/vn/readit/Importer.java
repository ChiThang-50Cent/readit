package vn.readit;

import android.content.Context;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.util.Xml;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeTraversor;
import org.jsoup.select.NodeVisitor;
import org.json.JSONException;
import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Imports books (web, EPUB, TXT, HTML) into the lib and migrates the prototype book. */
final class Importer {
    interface Progress {
        void update(int done, int total, String detail);
    }

    static final class Result {
        final Library.BookRow book;
        final int chapters;

        Result(Library.BookRow book, int chapters) {
            this.book = book;
            this.chapters = chapters;
        }
    }

    private static final int MAX_FILE = 32 * 1024 * 1024;
    private static final int MAX_ENTRY = 8 * 1024 * 1024;
    private static final int MAX_HTML = 8 * 1024 * 1024;
    private static final int MAX_ARCHIVE = 128 * 1024 * 1024;
    private static final int MAX_COVER = 16 * 1024 * 1024;
    private static final int MAX_ENTRIES = 2048;
    private static final int MAX_TEXT = BackupFormat.MAX_STRING_CHARS;
    private static final Pattern HEADING = Pattern.compile(
            "(?im)^(?:(?:chapter|chương|part|phần)[ \\t]+(?:\\d+(?:\\.\\d+)?|[ivxlcdm]+)|prologue|epilogue|afterword"
                    + "|mở đầu|ngoại truyện)(?:[ \\t]*[:.–—-][^\\n]{0,96})?$");

    private Importer() {}

    // ------------------------------------------------------------------- web pages

    static Result url(Library lib, String url, Progress progress, java.util.function.BooleanSupplier cancelled)
            throws IOException {
        check(cancelled);
        if (progress != null) progress.update(0, 0, Strings.tr(R.string.downloading_page));
        Book page = Book.web(url);
        String normalized = Passages.normalize(page.text);
        if (normalized.isEmpty()) throw new IOException("No readable text found on this page.");
        for (Library.BookRow existing : lib.books()) {
            if (existing.kind.equals("web") && url.equals(existing.source)) {
                return new Result(existing, lib.chapters(existing.id).size());
            }
        }
        List<Slice> slices = split(normalized, page.title);
        final Library.BookRow[] created = new Library.BookRow[1];
        final int[] added = {0};
        try {
            lib.inTransaction(() -> {
                if (slices.size() > 1) {
                    created[0] = lib.addBook(page.title, "", null, url, "web");
                    for (int i = 0; i < slices.size(); i++) {
                        check(cancelled);
                        Slice slice = slices.get(i);
                        lib.addChapter(created[0].id, i, slice.title, i == 0 ? url : null, slice.text);
                        added[0]++;
                        if (progress != null) progress.update(i + 1, slices.size(), slice.title);
                    }
                } else {
                    String title = page.title == null || page.title.trim().isEmpty() ? "Web chapter" : page.title;
                    created[0] = lib.addBook(title, "", null, url, "web");
                    lib.addChapter(created[0].id, 0, title, url, normalized);
                    added[0] = 1;
                    if (progress != null) progress.update(1, 1, title);
                }
                lib.setNextUrl(created[0].id, page.next == null ? "" : page.next);
            });
        } catch (IOException | RuntimeException e) {
            if (created[0] != null) lib.deleteBook(created[0].id);
            throw e;
        }
        Library.BookRow book = created[0];
        try {
            Artwork.fetch(lib.context(), lib, book);
        } catch (IOException | RuntimeException ignored) {
            // The book still opens with the generated fallback cover.
        }
        return new Result(book, added[0]);
    }

    /** Fetches the book's nextUrl into a new chapter of the same book. */
    static Library.ChapterRow addNextChapter(Library lib, Library.BookRow book) throws IOException {
        java.util.List<Library.ChapterRow> chapters = lib.chapters(book.id);
        String next = lib.nextUrl(book.id);
        if (next.isEmpty()) return null;
        Book page = Book.webNext(next, book.source);
        String normalized = Passages.normalize(page.text);
        if (normalized.isEmpty()) throw new IOException("The next page has no readable text.");
        Library.ChapterRow chapter = lib.addChapter(book.id, chapters.size(), page.title, next, normalized);
        lib.setNextUrl(book.id, page.next == null ? "" : page.next);
        return chapter;
    }

    static Result link(Library lib, String url) throws IOException {
        return url(lib, url, null, () -> false);
    }

    static Result pasted(Library lib, String title, String text) throws IOException {
        String normalized = Passages.normalize(text);
        if (normalized.isEmpty()) throw new IOException("Paste some text to start reading.");
        if (normalized.length() > MAX_TEXT) throw new IOException("This book is too long. Try a shorter section.");
        List<Slice> slices = split(normalized, title);
        final Library.BookRow[] created = new Library.BookRow[1];
        try {
            lib.inTransaction(() -> {
                created[0] = lib.addBook(title, "", null, null, "text");
                for (int i = 0; i < slices.size(); i++)
                    lib.addChapter(created[0].id, i, slices.get(i).title, null, slices.get(i).text);
            });
        } catch (IOException | RuntimeException e) {
            if (created[0] != null) lib.deleteBook(created[0].id);
            throw e;
        }
        return new Result(created[0], slices.size());
    }

    // ------------------------------------------------------------------------ files

    static Result file(Library lib, Context context, Uri uri, Progress progress) throws IOException {
        if (uri == null) throw new IOException("Could not open the file.");
        String name = fileName(context, uri);
        String lower = name.toLowerCase(Locale.ROOT);
        String mime = context.getContentResolver().getType(uri);
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("Could not open the file.");
            if (lower.endsWith(".epub") || "application/epub+zip".equals(mime))
                return epub(lib, context, in, name, progress);
            if (lower.endsWith(".pdf") || "application/pdf".equals(mime))
                throw new IOException("PDF is not supported. Choose a TXT, HTML or EPUB file.");
            if (lower.endsWith(".html") || lower.endsWith(".htm")
                    || "text/html".equals(mime) || "application/xhtml+xml".equals(mime)) {
                byte[] data = readLimited(in, MAX_HTML);
                Document doc = Jsoup.parse(new ByteArrayInputStream(data), null, "");
                String title = documentTitle(doc);
                String text = readableText(doc);
                if (text.isEmpty()) throw new IOException("No readable text in this HTML file.");
                return addTextBook(lib, title.equals("Untitled") ? withoutExtension(name) : title,
                        text, name, "html", progress);
            }
            if (lower.endsWith(".txt") || (mime != null && mime.startsWith("text/plain"))) {
                String value = readText(in, MAX_TEXT).trim();
                if (value.isEmpty()) throw new IOException("This file is empty.");
                return addTextBook(lib, withoutExtension(name), value, name, "text", progress);
            }
            throw new IOException("Choose a TXT, HTML or EPUB file.");
        } catch (SecurityException e) {
            throw new IOException("ReadIt does not have access to this file.", e);
        }
    }

    private static Result addTextBook(Library lib, String title, String text, String source, String kind,
                                      Progress progress) throws IOException {
        String normalized = Passages.normalize(text);
        if (normalized.length() > MAX_TEXT) throw new IOException("This book is too long. Try a shorter section.");
        List<Slice> slices = split(normalized, title);
        final Library.BookRow[] created = new Library.BookRow[1];
        try {
            lib.inTransaction(() -> {
                created[0] = lib.addBook(title, "", null, source, kind);
                for (int i = 0; i < slices.size(); i++) {
                    if (progress != null) progress.update(i, slices.size(), slices.get(i).title);
                    lib.addChapter(created[0].id, i, slices.get(i).title, null, slices.get(i).text);
                }
            });
        } catch (IOException | RuntimeException e) {
            if (created[0] != null) lib.deleteBook(created[0].id);
            throw e;
        }
        return new Result(created[0], slices.size());
    }

    private static String fileName(Context context, Uri uri) {
        try (android.database.Cursor cursor = context.getContentResolver()
                .query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getString(0);
        } catch (RuntimeException ignored) {
            // Some providers do not expose display names.
        }
        String name = uri.getLastPathSegment();
        return name == null || name.isEmpty() ? "Untitled" : name;
    }

    private static String withoutExtension(String name) {
        int dot = name.lastIndexOf('.');
        String title = dot > 0 ? name.substring(0, dot) : name;
        return title.isEmpty() ? "Untitled" : title;
    }

    private static String readText(InputStream in, int limit) throws IOException {
        BufferedInputStream buffered = new BufferedInputStream(in);
        buffered.mark(4);
        int b0 = buffered.read(), b1 = buffered.read(), b2 = buffered.read();
        buffered.reset();
        int skip = 0;
        Charset charset = StandardCharsets.UTF_8;
        if (b0 == 0xef && b1 == 0xbb && b2 == 0xbf) skip = 3;
        else if (b0 == 0xff && b1 == 0xfe) { charset = StandardCharsets.UTF_16LE; skip = 2; }
        else if (b0 == 0xfe && b1 == 0xff) { charset = StandardCharsets.UTF_16BE; skip = 2; }
        for (int i = 0; i < skip; i++) buffered.read();
        StringBuilder out = new StringBuilder();
        char[] buffer = new char[8192];
        try (Reader reader = new InputStreamReader(buffered, charset)) {
            for (int n; (n = reader.read(buffer)) != -1; ) {
                if (out.length() + n > limit) throw new IOException("This book is too long. Try a shorter section.");
                out.append(buffer, 0, n);
            }
        }
        return out.toString();
    }

    // ------------------------------------------------------------------------- EPUB

    private static Result epub(Library lib, Context context, InputStream source, String name, Progress progress)
            throws IOException {
        File cacheDir = context.getCacheDir();
        if (cacheDir == null || !cacheDir.isDirectory()) cacheDir = context.getFilesDir();
        File temporary = File.createTempFile("readit-epub-", ".zip", cacheDir);
        try {
            copyLimited(source, temporary, MAX_ARCHIVE);
            try (ZipFile zip = new ZipFile(temporary)) {
                if (zip.size() > MAX_ENTRIES) throw new IOException("Too many files in this EPUB.");
                ZipEntry containerEntry = zip.getEntry("META-INF/container.xml");
                if (containerEntry == null) throw new IOException("Missing EPUB container.");
                byte[] container = readZipEntry(zip, containerEntry, MAX_ENTRY);
                try {
                    XmlPullParser parser = xml(container);
                    String packagePath = null;
                    for (int event = parser.getEventType(); event != XmlPullParser.END_DOCUMENT;
                         event = parser.next()) {
                        if (event == XmlPullParser.DOCDECL)
                            throw new IOException("XML entity declarations are not allowed in EPUB.");
                        if (event == XmlPullParser.START_TAG && "rootfile".equals(parser.getName())) {
                            packagePath = parser.getAttributeValue(null, "full-path");
                            if (packagePath != null) break;
                        }
                    }
                    ZipEntry opfEntry = packagePath == null ? null : zip.getEntry(packagePath);
                    if (opfEntry == null || opfEntry.isDirectory()) throw new IOException("Missing EPUB package.");
                    parser = xml(readZipEntry(zip, opfEntry, MAX_ENTRY));
                    Map<String, String> manifest = new HashMap<>();
                    Map<String, String> mediaTypes = new HashMap<>();
                    Map<String, String> properties = new HashMap<>();
                    List<String> spine = new ArrayList<>();
                    String title = "", author = "", coverId = null;
                    for (int event = parser.getEventType(); event != XmlPullParser.END_DOCUMENT;
                         event = parser.next()) {
                        if (event == XmlPullParser.DOCDECL)
                            throw new IOException("XML entity declarations are not allowed in EPUB.");
                        if (event != XmlPullParser.START_TAG) continue;
                        String tag = parser.getName();
                        if ("title".equals(tag) && title.isEmpty()) title = parser.nextText().trim();
                        else if ("creator".equals(tag) && author.isEmpty()) author = parser.nextText().trim();
                        else if ("meta".equals(tag)) {
                            if ("cover".equals(parser.getAttributeValue(null, "name")))
                                coverId = parser.getAttributeValue(null, "content");
                        } else if ("item".equals(tag)) {
                            String id = parser.getAttributeValue(null, "id");
                            String href = parser.getAttributeValue(null, "href");
                            if (id != null && href != null) {
                                manifest.put(id, href);
                                mediaTypes.put(id, parser.getAttributeValue(null, "media-type"));
                                properties.put(id, parser.getAttributeValue(null, "properties"));
                            }
                        } else if ("itemref".equals(tag)) {
                            String idref = parser.getAttributeValue(null, "idref");
                            if (idref != null) spine.add(idref);
                        }
                    }
                    String coverPath = null;
                    for (Map.Entry<String, String> entry : manifest.entrySet()) {
                        String id = entry.getKey();
                        String prop = properties.get(id);
                        if ((coverId != null && coverId.equals(id))
                                || (prop != null && (" " + prop + " ").contains(" cover-image "))) {
                            coverPath = resolve(packagePath, entry.getValue());
                            break;
                        }
                    }
                    byte[] cover = null;
                    if (coverPath != null) {
                        ZipEntry coverEntry = zip.getEntry(coverPath);
                        if (coverEntry != null && !coverEntry.isDirectory()) {
                            try {
                                cover = readZipEntry(zip, coverEntry, MAX_COVER);
                            } catch (IOException ignored) {
                                // A cover is optional; illustrations never fail the import.
                            }
                        }
                    }
                    List<Slice> slices = new ArrayList<>();
                    int totalText = 0;
                    for (String id : spine) {
                        String href = manifest.get(id);
                        if (href == null) continue;
                        String type = mediaTypes.get(id);
                        if (type != null && !type.contains("html") && !type.contains("xml")) continue;
                        String path = resolve(packagePath, href);
                        ZipEntry chapterEntry = zip.getEntry(path);
                        if (chapterEntry == null || chapterEntry.isDirectory()) continue;
                        byte[] chapter = readZipEntry(zip, chapterEntry, MAX_ENTRY);
                        totalText += chapter.length;
                        if (totalText > MAX_FILE) throw new IOException("This EPUB is too large.");
                        Document doc = Jsoup.parse(new ByteArrayInputStream(chapter), null, "");
                        String text = Passages.normalize(readableText(doc));
                        if (text.isEmpty()) continue;
                        String chapterTitle = headingTitle(doc);
                        if (chapterTitle.isEmpty()) chapterTitle = "Chapter " + (slices.size() + 1);
                        slices.add(new Slice(chapterTitle, text));
                    }
                    if (slices.isEmpty()) throw new IOException("No readable text in this EPUB.");
                    final Library.BookRow[] created = new Library.BookRow[1];
                    final String bookTitle = title.isEmpty() ? withoutExtension(name) : title;
                    final String bookAuthor = author;
                    final byte[] coverData = cover;
                    try {
                        lib.inTransaction(() -> {
                            created[0] = lib.addBook(bookTitle, bookAuthor,
                                    null, name, "epub");
                            if (coverData != null && coverData.length > 0)
                                saveCover(lib, context, created[0], coverData);
                            for (int i = 0; i < slices.size(); i++) {
                                if (progress != null) progress.update(i, slices.size(), slices.get(i).title);
                                lib.addChapter(created[0].id, i, slices.get(i).title, null, slices.get(i).text);
                            }
                        });
                    } catch (IOException | RuntimeException e) {
                        if (created[0] != null) lib.deleteBook(created[0].id);
                        throw e;
                    }
                    return new Result(created[0], slices.size());
                } catch (org.xmlpull.v1.XmlPullParserException | IllegalArgumentException e) {
                    throw new IOException("Invalid EPUB structure.", e);
                }
            }
        } finally {
            temporary.delete();
        }
    }

    private static void copyLimited(InputStream in, File target, int limit) throws IOException {
        byte[] buffer = new byte[16384];
        int total = 0;
        try (FileOutputStream out = new FileOutputStream(target)) {
            for (int n; (n = in.read(buffer)) != -1; ) {
                total += n;
                if (total > limit) throw new IOException("This EPUB is too large.");
                out.write(buffer, 0, n);
            }
        }
    }

    private static byte[] readZipEntry(ZipFile zip, ZipEntry entry, int limit) throws IOException {
        long declared = entry.getSize();
        if (declared > limit) throw new IOException("This file is too large.");
        try (InputStream in = zip.getInputStream(entry)) {
            return readLimited(in, limit);
        }
    }

    private static void saveCover(Library lib, Context context, Library.BookRow book, byte[] data) {
        try {
            File directory = new File(context.getFilesDir(), "covers");
            if (!directory.mkdirs() && !directory.isDirectory()) return;
            File target = new File(directory, book.id + ".img");
            File temporary = new File(directory, book.id + ".img.tmp");
            try (FileOutputStream out = new FileOutputStream(temporary)) {
                out.write(data);
            }
            Files.move(temporary.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            lib.updateBookDetails(book.id, book.title, book.author, "covers/" + book.id + ".img");
            book.cover = "covers/" + book.id + ".img";
        } catch (IOException ignored) {
            // A cover is optional.
        }
    }

    private static XmlPullParser xml(byte[] data) throws org.xmlpull.v1.XmlPullParserException {
        String xml = new String(data, StandardCharsets.UTF_8);
        if (xml.contains("<!DOCTYPE") || xml.contains("<!ENTITY"))
            throw new org.xmlpull.v1.XmlPullParserException("XML entity declarations are not allowed in EPUB.");
        XmlPullParser parser = Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true);
        parser.setInput(new ByteArrayInputStream(data), null);
        return parser;
    }

    private static String resolve(String packagePath, String href) throws IOException {
        try {
            URI base = new URI(null, null, "/" + packagePath, null);
            URI resolved = base.resolve(new URI(href)).normalize();
            if (resolved.isAbsolute() || resolved.getRawAuthority() != null || resolved.getPath() == null
                    || !resolved.getPath().startsWith("/")) throw new IOException("Invalid EPUB path.");
            String path = resolved.getPath().substring(1);
            if (path.equals("..") || path.startsWith("../")) throw new IOException("Invalid EPUB path.");
            return path;
        } catch (java.net.URISyntaxException e) {
            throw new IOException("Invalid EPUB path.", e);
        }
    }

    // ------------------------------------------------------------------------ text

    private static final class Slice {
        final String title, text;

        Slice(String title, String text) {
            this.title = title;
            this.text = text;
        }
    }

    /** Splits normalized text into chapters at heading lines, keeping front matter. */
    private static List<Slice> split(String normalized, String fallbackTitle) {
        List<Slice> result = new ArrayList<>();
        Matcher matcher = HEADING.matcher(normalized);
        List<int[]> boundaries = new ArrayList<>();
        List<String> titles = new ArrayList<>();
        while (matcher.find()) {
            boundaries.add(new int[]{matcher.start(), matcher.end()});
            titles.add(matcher.group().trim());
        }
        if (boundaries.isEmpty()) {
            result.add(new Slice(nonEmpty(fallbackTitle), normalized));
            return result;
        }
        int first = boundaries.get(0)[0];
        if (first > 0) {
            String front = normalized.substring(0, first).trim();
            if (!front.isEmpty()) result.add(new Slice("Front matter", front));
        }
        for (int i = 0; i < boundaries.size(); i++) {
            int start = boundaries.get(i)[1];
            int end = i + 1 < boundaries.size() ? boundaries.get(i + 1)[0] : normalized.length();
            String body = normalized.substring(start, end).trim();
            if (body.isEmpty()) continue;
            result.add(new Slice(titles.get(i), body));
        }
        if (result.isEmpty()) result.add(new Slice(nonEmpty(fallbackTitle), normalized));
        return result;
    }

    private static String nonEmpty(String value) {
        return value == null || value.trim().isEmpty() ? "Untitled" : value.trim();
    }

    private static byte[] readLimited(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        for (int n; (n = in.read(buffer)) != -1; ) {
            total += n;
            if (total > limit) throw new IOException("This file is too large.");
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    private static String documentTitle(Document doc) {
        Element h1 = doc.selectFirst("h1");
        if (h1 != null && !h1.text().trim().isEmpty()) return h1.text().trim();
        String title = doc.title().trim();
        return title.isEmpty() ? "Untitled" : title;
    }

    private static String headingTitle(Document doc) {
        for (String selector : new String[]{"h1", "h2", "h3", "title"}) {
            Element element = doc.selectFirst(selector);
            if (element != null && !element.text().trim().isEmpty()) return element.text().trim();
        }
        return "";
    }

    private static String readableText(Document doc) {
        Element root = doc.selectFirst(".chapter-content, #chapter-content, #chapter-inner, .chapter-inner,"
                + " [itemprop=articleBody], article, main, [role=main]");
        if (root == null) root = doc.body();
        if (root == null) root = doc;
        root = root.clone();
        root.select("script, style, noscript, nav, header, footer, aside, form, button, .advertisement, .ads,"
                + " .chapter-nav, .chapter-navigation, .pagination, .comments, #comments").remove();
        return plainText(root);
    }

    private static String plainText(Element root) {
        StringBuilder out = new StringBuilder();
        NodeTraversor.traverse(new NodeVisitor() {
            private void newline() {
                if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') out.append('\n');
            }

            @Override public void head(Node node, int depth) {
                if (node instanceof Element) {
                    Element element = (Element) node;
                    if (element.isBlock() || element.normalName().equals("br")) newline();
                } else if (node instanceof TextNode) {
                    String text = ((TextNode) node).getWholeText();
                    for (int i = 0; i < text.length(); i++) {
                        char ch = text.charAt(i);
                        if (Character.isWhitespace(ch) || ch == '\u00a0') {
                            if (out.length() > 0 && out.charAt(out.length() - 1) != ' '
                                    && out.charAt(out.length() - 1) != '\n') out.append(' ');
                        } else {
                            out.append(ch);
                        }
                    }
                }
            }

            @Override public void tail(Node node, int depth) {
                if (node instanceof Element && ((Element) node).isBlock()) newline();
            }
        }, root);
        return out.toString().trim();
    }

    private static void check(java.util.function.BooleanSupplier cancelled) {
        if (cancelled != null && cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException();
    }

    // ------------------------------------------------------------- legacy migration

    /** Migrates the prototype's files/current book and playback position once. */
    static void migrateLegacy(Library lib, Context context) {
        if (lib.meta("legacy_book_migrated") != null) return;
        File legacy = new File(context.getFilesDir(), "current");
        if (!legacy.isFile()) {
            lib.setMeta("legacy_book_migrated", "none");
            return;
        }
        Library.BookRow book = null;
        try (DataInputStream in = new DataInputStream(new FileInputStream(legacy))) {
            String title = in.readUTF();
            String next = in.readUTF();
            byte[] data = new byte[in.readInt()];
            in.readFully(data);
            String text = new String(data, StandardCharsets.UTF_8);
            if (text.trim().isEmpty()) {
                lib.setMeta("legacy_book_migrated", "empty");
                return;
            }
            int oldOffset = context.getSharedPreferences("reader", 0).getInt("offset", 0);
            String normalized = Passages.normalize(text);
            List<Slice> slices = split(normalized, title);
            final Library.BookRow[] created = new Library.BookRow[1];
            try {
                lib.inTransaction(() -> {
                    created[0] = lib.addBook(title, "", null, "legacy", "text");
                    for (int i = 0; i < slices.size(); i++)
                        lib.addChapter(created[0].id, i, slices.get(i).title, null, slices.get(i).text);
                });
            } catch (IOException | RuntimeException e) {
                if (created[0] != null) lib.deleteBook(created[0].id);
                throw e;
            }
            book = created[0];
            String voice = context.getSharedPreferences("reader", 0).getString("voice", "");
            lib.updateSetting(book.id, "voiceId", voice);
            lib.updateSetting(book.id, "speed",
                    (double) context.getSharedPreferences("reader", 0).getFloat("speed", 1f));
            boolean english = context.getSharedPreferences("reader", 0).getBoolean("english", true);
            lib.updateSetting(book.id, "mode", english ? "vietnamese" : "original");
            lib.setNextUrl(book.id, next);
            // Approximate the old character offset inside the nearest chapter and passage.
            int clamped = Math.max(0, Math.min(oldOffset, text.length()));
            String before = Passages.normalize(text.substring(0, clamped));
            int bestChapter = 0, bestPassage = 0;
            int consumed = 0;
            for (int i = 0; i < slices.size(); i++) {
                String chapter = Passages.normalize(slices.get(i).text);
                if (before.length() <= consumed + chapter.length()) {
                    bestChapter = i;
                    int local = Math.max(0, before.length() - consumed);
                    int cursor = 0;
                    List<String> passages = Passages.split(chapter);
                    for (int p = 0; p < passages.size(); p++) {
                        if (cursor + passages.get(p).length() >= local) { bestPassage = p; break; }
                        cursor += passages.get(p).length() + 2;
                    }
                    break;
                }
                consumed += chapter.length() + 2;
                bestChapter = i;
            }
            List<Library.ChapterRow> chapters = lib.chapters(book.id);
            if (!chapters.isEmpty()) {
                Library.ChapterRow chapter = chapters.get(Math.min(bestChapter, chapters.size() - 1));
                lib.setResume(book.id, chapter.id, bestPassage, 0, 0);
            }
            lib.setMeta("legacy_book_migrated", Long.toString(book.id));
            // Keep the prototype file as a backup; the prototype reader may still be installed.
            File backup = new File(legacy.getParentFile(), "current.migrated");
            if (!backup.exists()) {
                try {
                    Files.copy(legacy.toPath(), backup.toPath());
                } catch (IOException ignored) {
                    // The lib copy is already durable.
                }
            }
        } catch (IOException | JSONException e) {
            if (book != null) lib.deleteBook(book.id);
            lib.setMeta("legacy_book_migrated", "failed");
        }
    }
}
