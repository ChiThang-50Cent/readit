package vn.readit;

import android.content.Context;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.database.Cursor;
import android.util.Xml;

import org.jsoup.Jsoup;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeTraversor;
import org.jsoup.select.NodeVisitor;
import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** A single imported story, or one web chapter and its optional successor. */
public final class Book {
    public final String title;
    public final String text;
    public final String next;
    /** Absolute URL of the source cover image, or null. Never bundled in the APK. */
    public final String coverUrl;
    /** Absolute URL of an interior illustration used for the immersive hero, or null. */
    public final String heroUrl;
    final List<Integer> chapterOffsets = new ArrayList<>();
    final List<String> chapters = new ArrayList<>();
    private static final java.util.regex.Pattern HEADING = java.util.regex.Pattern.compile(
            "(?im)^(?:(?:chapter|chương|part|phần)[ \\t]+(?:\\d+(?:\\.\\d+)?|[ivxlcdm]+)|prologue|epilogue|afterword|mở đầu|ngoại truyện)(?:[ \\t]*[:.–—-][^\\n]{0,96})?$");

    private static final int MAX_FILE = 32 * 1024 * 1024;
    private static final int MAX_ENTRY = 8 * 1024 * 1024;
    private static final int MAX_HTML = 8 * 1024 * 1024;
    private static final int MAX_ARCHIVE = 128 * 1024 * 1024;
    private static final int MAX_ENTRIES = 2048;
    private static final int MAX_TEXT = BackupFormat.MAX_STRING_CHARS;

    Book(String title, String text, String next) {
        this(title, text, next, null, null);
    }

    Book(String title, String text, String next, String coverUrl, String heroUrl) {
        this.title = title;
        this.text = text;
        this.next = next;
        this.coverUrl = coverUrl;
        this.heroUrl = heroUrl;
        java.util.regex.Matcher headings = HEADING.matcher(text);
        while (headings.find()) {
            chapterOffsets.add(headings.start());
            chapters.add(headings.group());
        }
    }

    int endOfPassage(int from) {
        int i = java.util.Collections.binarySearch(chapterOffsets, from);
        int following = i >= 0 ? i + 1 : -i - 1;
        int end = Playback.end(text, from, 650);
        return following == chapterOffsets.size() ? end : Math.min(end, chapterOffsets.get(following));
    }
    public static Book text(String text) {
        if (text == null || text.trim().isEmpty()) {
            throw new IllegalArgumentException("Paste some text to start reading.");
        }
        if (text.length() > MAX_TEXT) {
            throw new IllegalArgumentException("This book is too long. Try a shorter section.");
        }
        return new Book("Pasted text", text.trim(), "");
    }

    /** Fetches one page only. Call again with next to load another chapter. */
    public static Book web(String url) throws IOException {
        if (!isWebUrl(url)) throw new IOException("Use an HTTP or HTTPS link.");
        try {
            URI address = URI.create(url);
            if ("tensurafan.github.io".equalsIgnoreCase(address.getHost()) && address.getPath().startsWith("/read/")) {
                return slimeReader(address.getPath().split("/", 4)[2]);
            }
            Document doc = Jsoup.connect(url).userAgent("Mozilla/5.0 (compatible; ReadIt/1.0)")
                    .timeout(20000).maxBodySize(MAX_ENTRY).followRedirects(true).get();
            String actualUrl = doc.location();
            if (!isWebUrl(actualUrl)) throw new IOException("The website redirected to an invalid address.");
            String next = findNext(doc, actualUrl);
            String title = documentTitle(doc);
            Element content = readableContent(doc);
            String body = plainText(content);
            if (body.isEmpty()) throw new IOException("No readable text found. Try pasting the chapter instead.");
            String[] images = images(doc, actualUrl);
            return new Book(title, body, next, images[0], images[1]);
        } catch (IllegalArgumentException e) {
            throw new IOException("Check the link and try again.", e);
        } catch (IOException e) {
            throw new IOException("Could not open the link: " + e.getMessage(), e);
        }
    }

    // Slime Reader serves a 404 JavaScript shell. Its public catalog maps each route to a volume template.
    private static Book slimeReader(String id) throws IOException {
        String origin = "https://tensurafan.github.io";
        try {
            JSONArray volumes = new JSONArray(Jsoup.connect(origin + "/ln/volumes.json")
                    .timeout(15000).ignoreContentType(true).execute().body());
            for (int i=0; i<volumes.length(); i++) {
                JSONObject entry = volumes.getJSONObject(i);
                if (!id.equals(entry.optString("id"))) continue;
                String path = entry.getString("path");
                if (!path.startsWith("/ln/")) throw new IOException("Invalid volume link.");
                Document doc = Jsoup.connect(origin + path).timeout(25000).maxBodySize(MAX_ENTRY).get();
                for (Element term : doc.select("span[data-term]")) {
                    String name = term.attr("data-term");
                    if (term.text().contains(".toLowerCase()")) name = name.toLowerCase(Locale.ROOT);
                    else if (term.text().contains("capitalCase") && !name.isEmpty())
                        name = Character.toUpperCase(name.charAt(0)) + name.substring(1);
                    term.text(name);
                }
                Element start = doc.selectFirst("h1.ch-number");
                if (start == null) throw new IOException("No chapters found in this volume.");
                for (Element e : start.previousElementSiblings()) e.remove();
                doc.select(".scenebreak, .pagebreak, .footnote, .ornament-hard, .ornament-soft").remove();
                for (Element h : doc.select("h1.ch-number")) {
                    Element name = h.nextElementSibling();
                    if (name != null && name.hasClass("ch-name")) {
                        h.text(h.text() + ": " + name.text());
                        name.remove();
                    }
                }
                String text = plainText(doc.body());
                if (text.isEmpty() || text.contains("{:this.app."))
                    throw new IOException("Could not read this Slime Reader volume.");
                String[] images = images(doc, origin + path);
                return new Book("Slime Reader · " + entry.getString("name").split(" - ")[0], text,
                        "", images[0], images[1]);
            }
            throw new IOException("This volume is not in Slime Reader.");
        } catch (JSONException e) { throw new IOException("Could not load the Slime Reader catalog.", e); }
    }
    /** Resolves the source page and returns {cover, hero} image URLs without downloading the text. */
    public static String[] artwork(String url) throws IOException {
        if (!isWebUrl(url)) return new String[]{null, null};
        try {
            URI address = URI.create(url);
            if ("tensurafan.github.io".equalsIgnoreCase(address.getHost()) && address.getPath().startsWith("/read/")) {
                String id = address.getPath().split("/", 4)[2];
                String origin = "https://tensurafan.github.io";
                JSONArray volumes = new JSONArray(Jsoup.connect(origin + "/ln/volumes.json")
                        .timeout(15000).ignoreContentType(true).execute().body());
                for (int i = 0; i < volumes.length(); i++) {
                    JSONObject entry = volumes.getJSONObject(i);
                    if (!id.equals(entry.optString("id"))) continue;
                    String path = entry.getString("path");
                    if (!path.startsWith("/ln/")) throw new IOException("Invalid volume link.");
                    // Read just the head of the volume page: the cover and first illustration
                    // appear near the top and a full DOM parse is needlessly expensive here.
                    String html = head(origin + path, 700_000);
                    return slimeImages(html, origin + path);
                }
                return new String[]{null, null};
            }
            Document doc = Jsoup.connect(url).userAgent("Mozilla/5.0 (compatible; ReadIt/1.0)")
                    .timeout(20000).maxBodySize(MAX_ENTRY).followRedirects(true).get();
            return images(doc, doc.location());
        } catch (JSONException | IllegalArgumentException e) {
            throw new IOException("Could not read the artwork from this link.", e);
        }
    }

    private static String head(String url, int limit) throws IOException {
        java.net.HttpURLConnection connection = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(25000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (compatible; ReadIt/1.0)");
        try (java.io.InputStream in = connection.getInputStream()) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[16384];
            int total = 0;
            for (int read; (read = in.read(buffer)) >= 0 && total < limit; ) {
                total += read;
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            connection.disconnect();
        }
    }

    private static String[] slimeImages(String html, String base) {
        String cover = null, hero = null;
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("(?:src|data-src)=\"([^\"]*(?:illustrations|title_cards)/[^\"]+)\"")
                .matcher(html);
        while (matcher.find()) {
            String raw = matcher.group(1);
            String resolved;
            try {
                resolved = new URI(base).resolve(raw.replace(" ", "%20")).toString();
            } catch (RuntimeException | java.net.URISyntaxException e) {
                continue;
            }
            String lower = resolved.toLowerCase(Locale.ROOT);
            if (cover == null && lower.contains("cover")) cover = resolved;
            else if (hero == null && lower.contains("insert")) hero = resolved;
            if (cover != null && hero != null) break;
        }
        if (cover == null && hero != null) { cover = hero; hero = null; }
        if (hero == null) hero = cover;
        return new String[]{cover, hero};
    }

    /** Reads og:image and the first interior illustration from an already loaded page. */
    static String[] images(Document doc, String base) {
        String cover = null, hero = null;
        for (Element meta : doc.select("meta[property=og:image], meta[name=twitter:image], link[rel=image_src]")) {
            String value = meta.hasAttr("content") ? meta.attr("content") : meta.attr("href");
            if (value == null || value.trim().isEmpty()) continue;
            try {
                cover = URI.create(base).resolve(value.trim()).toString();
            } catch (RuntimeException ignored) {
                // Try the next candidate.
            }
            if (cover != null && !cover.isEmpty()) break;
        }
        for (Element image : doc.select("img.full, article img, main img, #content img")) {
            String src = image.absUrl("src");
            if (src.isEmpty()) continue;
            String lower = src.toLowerCase(Locale.ROOT);
            if (lower.startsWith("data:")) continue;
            if (cover == null && (lower.contains("cover") || lower.contains("poster"))) cover = src;
            else if (hero == null && !lower.contains("cover")) hero = src;
        }
        if (cover == null && hero != null) {
            cover = hero;
            hero = null;
        }
        if (hero == null) hero = cover;
        return new String[]{cover, hero};
    }

    public static Book file(Context c, Uri uri) throws IOException {
        if (c == null || uri == null) throw new IOException("Could not open the file.");
        String name = fileName(c, uri);
        String lower = name.toLowerCase(Locale.ROOT);
        String mime = c.getContentResolver().getType(uri);
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("Could not open the file.");
            if (lower.endsWith(".epub") || "application/epub+zip".equals(mime)) {
                File cacheDir = c.getCacheDir();
                if (cacheDir == null || !cacheDir.isDirectory()) cacheDir = c.getFilesDir();
                return epub(in, name, cacheDir);
            }
            if (lower.endsWith(".pdf") || "application/pdf".equals(mime)) {
                throw new IOException("PDF is not supported. Choose a TXT, HTML or EPUB file.");
            }
            if (lower.endsWith(".html") || lower.endsWith(".htm")
                    || "text/html".equals(mime) || "application/xhtml+xml".equals(mime)) {
                byte[] data = readLimited(in, MAX_HTML);
                Document doc = Jsoup.parse(new ByteArrayInputStream(data), null, "");
                String value = plainText(readableContent(doc));
                if (value.isEmpty()) throw new IOException("No readable text in this HTML file.");
                String title = documentTitle(doc);
                return new Book(title.equals("Untitled") ? withoutExtension(name) : title, value, "");
            }
            if (lower.endsWith(".txt") || (mime != null && mime.startsWith("text/plain"))) {
                String value = readText(in, MAX_TEXT).trim();
                if (value.isEmpty()) throw new IOException("This file is empty.");
                return new Book(withoutExtension(name), value, "");
            }
            throw new IOException("Choose a TXT, HTML or EPUB file.");
        } catch (SecurityException e) {
            throw new IOException("ReadIt does not have access to this file.", e);
        } catch (IOException e) {
            throw new IOException("Could not read file: " + e.getMessage(), e);
        }
    }

    private static String fileName(Context c, Uri uri) {
        try (Cursor cursor = c.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getString(0);
        } catch (RuntimeException ignored) {
            // Some document providers do not expose display names.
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

    private static Book epub(InputStream source, String name, File cacheDir) throws IOException {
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
                    List<String> spine = new ArrayList<>();
                    String title = "";
                    for (int event = parser.getEventType(); event != XmlPullParser.END_DOCUMENT;
                         event = parser.next()) {
                        if (event == XmlPullParser.DOCDECL)
                            throw new IOException("XML entity declarations are not allowed in EPUB.");
                        if (event != XmlPullParser.START_TAG) continue;
                        String tag = parser.getName();
                        if ("title".equals(tag) && title.isEmpty()) title = parser.nextText().trim();
                        else if ("item".equals(tag)) {
                            String id = parser.getAttributeValue(null, "id");
                            String href = parser.getAttributeValue(null, "href");
                            if (id != null && href != null) manifest.put(id, href);
                        } else if ("itemref".equals(tag)) {
                            String idref = parser.getAttributeValue(null, "idref");
                            if (idref != null) spine.add(idref);
                        }
                    }
                    StringBuilder body = new StringBuilder();
                    int totalText = 0;
                    for (String id : spine) {
                        String href = manifest.get(id);
                        if (href == null) throw new IOException("Invalid EPUB chapter list.");
                        String path = resolveEpubPath(packagePath, href);
                        ZipEntry chapterEntry = zip.getEntry(path);
                        if (chapterEntry == null || chapterEntry.isDirectory())
                            throw new IOException("Missing EPUB chapter: " + path);
                        byte[] chapter = readZipEntry(zip, chapterEntry, MAX_ENTRY);
                        totalText += chapter.length;
                        if (totalText > MAX_FILE) throw new IOException("This book is too long. Try a shorter section.");
                        Document doc = Jsoup.parse(new ByteArrayInputStream(chapter), null, "");
                        String part = plainText(readableContent(doc));
                        if (!part.isEmpty()) {
                            if (body.length() + part.length() + 2 > MAX_TEXT)
                                throw new IOException("This book is too long. Try a shorter section.");
                            if (body.length() != 0) body.append("\n\n");
                            body.append(part);
                        }
                    }
                    if (body.length() == 0) throw new IOException("No readable text in this EPUB.");
                    return new Book(title.isEmpty() ? withoutExtension(name) : title, body.toString(), "");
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

    private static XmlPullParser xml(byte[] data) throws org.xmlpull.v1.XmlPullParserException {
        String xml = new String(data, StandardCharsets.UTF_8);
        if (xml.contains("<!DOCTYPE") || xml.contains("<!ENTITY"))
            throw new org.xmlpull.v1.XmlPullParserException("XML entity declarations are not allowed in EPUB.");
        XmlPullParser parser = Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true);
        parser.setInput(new ByteArrayInputStream(data), null);
        return parser;
    }

    private static String resolveEpubPath(String packagePath, String href) throws IOException {
        try {
            URI base = new URI(null, null, "/" + packagePath, null);
            URI resolved = base.resolve(new URI(href)).normalize();
            if (resolved.isAbsolute() || resolved.getRawAuthority() != null || resolved.getPath() == null || !resolved.getPath().startsWith("/")) {
                throw new IOException("Invalid EPUB chapter path.");
            }
            String path = resolved.getPath().substring(1);
            if (path.equals("..") || path.startsWith("../")) throw new IOException("Invalid EPUB chapter path.");
            return path;
        } catch (java.net.URISyntaxException e) {
            throw new IOException("Invalid EPUB chapter path.", e);
        }
    }

    private static byte[] readLimited(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n, total = 0;
        while ((n = in.read(buffer)) != -1) {
            total += n;
            if (total > limit) throw new IOException("This file is too large.");
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    private static boolean isWebUrl(String value) {
        if (value == null) return false;
        try {
            URI uri = new URI(value);
            return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())) && uri.getHost() != null;
        } catch (java.net.URISyntaxException e) {
            return false;
        }
    }

    private static String findNext(Document doc, String current) {
        for (Element link : doc.select("a[href], link[href]")) {
            String rel = link.attr("rel").toLowerCase(Locale.ROOT);
            String label = (link.text() + " " + link.attr("aria-label") + " " + link.attr("title")).trim().toLowerCase(Locale.ROOT);
            boolean next = (" " + rel + " ").contains(" next ")
                    || label.matches(".*\\bnext\\s+(chapter|chap|episode|part|page)\\b.*")
                    || label.matches("^(next|next\\s*[›»→>]+|[›»→>]+\\s*next)$");
            if (next) {
                String target = link.absUrl("href");
                if (isWebUrl(target) && !target.equals(current)) return target;
            }
        }
        return "";
    }

    private static String documentTitle(Document doc) {
        Element h1 = doc.selectFirst("h1");
        if (h1 != null && !h1.text().trim().isEmpty()) return h1.text().trim();
        String title = doc.title().trim();
        return title.isEmpty() ? "Untitled" : title;
    }

    private static Element readableContent(Document doc) {
        Element root = doc.selectFirst(".chapter-content, #chapter-content, #chapter-inner, .chapter-inner, [itemprop=articleBody], article, main, [role=main]");
        if (root == null) root = doc.body();
        if (root == null) root = doc;
        root = root.clone();
        root.select("script, style, noscript, nav, header, footer, aside, form, button, .advertisement, .ads, .chapter-nav, .chapter-navigation, .pagination, .comments, #comments").remove();
        return root;
    }

    private static String plainText(Element root) throws IOException {
        StringBuilder out = new StringBuilder();
        NodeTraversor.traverse(new NodeVisitor() {
            private void newline() {
                if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') out.append('\n');
            }
            @Override public void head(Node node, int depth) {
                if (node instanceof Element) {
                    Element e = (Element) node;
                    if (e.isBlock() || e.normalName().equals("br")) newline();
                } else if (node instanceof TextNode) {
                    String s = ((TextNode) node).getWholeText();
                    for (int i = 0; i < s.length(); i++) {
                        char ch = s.charAt(i);
                        if (Character.isWhitespace(ch) || ch == '\u00a0') {
                            if (out.length() > 0 && out.charAt(out.length() - 1) != ' ' && out.charAt(out.length() - 1) != '\n') out.append(' ');
                        } else out.append(ch);
                    }
                }
            }
            @Override public void tail(Node node, int depth) {
                if (node instanceof Element && ((Element) node).isBlock()) newline();
            }
        }, root);
        if (out.length() > MAX_TEXT) throw new IOException("This book is too long. Try a shorter section.");
        return out.toString().trim();
    }
}
