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
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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
    private static final int MAX_TEXT = 8 * 1024 * 1024;
    private static final int MAX_REDIRECTS = 8;
    private static final String USER_AGENT = "Mozilla/5.0 (compatible; ReadIt/1.0)";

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
        return webFrom(url, null);
    }

    /**
     * Fetches a page-chosen next chapter. The initial URL and every redirect hop must stay
     * on the source book's site.
     */
    static Book webNext(String url, String sourceUrl) throws IOException {
        if (!allowedNextUrl(sourceUrl, url))
            throw new IOException("The next chapter link is outside this book's website.");
        return webFrom(url, hostOf(sourceUrl));
    }

    private static Book webFrom(String url, String sameSiteHost) throws IOException {
        if (!isWebUrl(url)) throw new IOException("Use an HTTPS link.");
        try {
            URI address = URI.create(url);
            if ("tensurafan.github.io".equalsIgnoreCase(address.getHost()) && address.getPath().startsWith("/read/")) {
                return slimeReader(address.getPath().split("/", 4)[2], sameSiteHost);
            }
            Page page = fetchPage(url, 20000, MAX_ENTRY, sameSiteHost);
            Document doc = page.doc;
            String actualUrl = page.url;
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
    private static Book slimeReader(String id, String sameSiteHost) throws IOException {
        String origin = "https://tensurafan.github.io";
        try {
            JSONArray volumes = new JSONArray(fetchText(origin + "/ln/volumes.json", 15000, MAX_ENTRY,
                    sameSiteHost));
            for (int i=0; i<volumes.length(); i++) {
                JSONObject entry = volumes.getJSONObject(i);
                if (!id.equals(entry.optString("id"))) continue;
                String path = entry.getString("path");
                if (!path.startsWith("/ln/")) throw new IOException("Invalid volume link.");
                Page page = fetchPage(origin + path, 25000, MAX_ENTRY, sameSiteHost);
                Document doc = page.doc;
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
                String[] images = images(doc, page.url);
                return new Book("Slime Reader · " + entry.getString("name").split(" - ")[0], text,
                        "", images[0], images[1]);
            }
            throw new IOException("This volume is not in Slime Reader.");
        } catch (JSONException e) { throw new IOException("Could not load the Slime Reader catalog.", e); }
    }

    static final class ArtworkLinks {
        final String cover, hero, siteHost;

        ArtworkLinks(String cover, String hero, String siteHost) {
            this.cover = cover;
            this.hero = hero;
            this.siteHost = siteHost;
        }
    }

    /** Resolves the source page and returns {cover, hero} image URLs without downloading the text. */
    public static String[] artwork(String url) throws IOException {
        ArtworkLinks links = artworkLinks(url);
        return new String[]{links.cover, links.hero};
    }

    /** Resolves the source page and returns its image URLs plus the page's final site host. */
    static ArtworkLinks artworkLinks(String url) throws IOException {
        if (!isWebUrl(url)) return new ArtworkLinks(null, null, null);
        try {
            URI address = URI.create(url);
            if ("tensurafan.github.io".equalsIgnoreCase(address.getHost()) && address.getPath().startsWith("/read/")) {
                String id = address.getPath().split("/", 4)[2];
                String origin = "https://tensurafan.github.io";
                JSONArray volumes = new JSONArray(fetchText(origin + "/ln/volumes.json", 15000, MAX_ENTRY,
                        null));
                for (int i = 0; i < volumes.length(); i++) {
                    JSONObject entry = volumes.getJSONObject(i);
                    if (!id.equals(entry.optString("id"))) continue;
                    String path = entry.getString("path");
                    if (!path.startsWith("/ln/")) throw new IOException("Invalid volume link.");
                    // Read just the head of the volume page: the cover and first illustration
                    // appear near the top and a full DOM parse is needlessly expensive here.
                    String html = head(origin + path, 700_000);
                    String[] images = slimeImages(html, origin + path);
                    return new ArtworkLinks(images[0], images[1], URI.create(origin + path).getHost());
                }
                return new ArtworkLinks(null, null, null);
            }
            Page page = fetchPage(url, 20000, MAX_ENTRY, null);
            String[] images = images(page.doc, page.url);
            return new ArtworkLinks(images[0], images[1], hostOf(page.url));
        } catch (JSONException | IllegalArgumentException e) {
            throw new IOException("Could not read the artwork from this link.", e);
        }
    }

    private static String head(String url, int limit) throws IOException {
        String current = requirePublicHttps(url);
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            HttpURLConnection connection = open(current, 25000);
            try {
                int status = connection.getResponseCode();
                if (isRedirect(status)) {
                    String location = connection.getHeaderField("Location");
                    if (location == null || location.trim().isEmpty())
                        throw new IOException("The website redirected to an invalid address.");
                    if (hop == MAX_REDIRECTS) throw new IOException("Too many redirects.");
                    current = resolvePublicHttps(current, location);
                    continue;
                }
                if (status != 200) throw new IOException("Could not open the link: HTTP " + status);
                try (InputStream in = connection.getInputStream()) {
                    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                    byte[] buffer = new byte[16384];
                    int total = 0;
                    for (int read; total < limit && (read = in.read(buffer, 0, Math.min(buffer.length, limit - total))) >= 0; ) {
                        total += read;
                        out.write(buffer, 0, read);
                    }
                    return new String(out.toByteArray(), StandardCharsets.UTF_8);
                }
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("Too many redirects.");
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

    /**
     * Curated public/private suffix list. A host whose suffix is missing from this list has
     * no assumed registrable domain: same-site checks then fall back to exact host / exact
     * source subdomain instead of guessing the last two labels.
     */
    private static final java.util.Set<String> KNOWN_SUFFIXES = java.util.Set.of(
            "ac.uk", "co.uk", "gov.uk", "ltd.uk", "me.uk", "net.uk", "nhs.uk", "org.uk",
            "com.au", "net.au", "org.au", "edu.au", "gov.au", "asn.au", "id.au",
            "co.nz", "net.nz", "org.nz", "govt.nz", "ac.nz",
            "co.jp", "ne.jp", "or.jp", "ac.jp", "go.jp", "ed.jp", "gr.jp", "lg.jp",
            "com.br", "net.br", "org.br", "gov.br", "edu.br",
            "co.kr", "or.kr", "re.kr", "go.kr", "ac.kr", "ne.kr",
            "com.cn", "net.cn", "org.cn", "gov.cn", "edu.cn", "ac.cn",
            "com.tw", "net.tw", "org.tw", "gov.tw", "edu.tw", "idv.tw",
            "com.hk", "net.hk", "org.hk", "gov.hk", "edu.hk", "idv.hk",
            "com.sg", "net.sg", "org.sg", "gov.sg", "edu.sg",
            "com.my", "net.my", "org.my", "gov.my", "edu.my",
            "co.id", "or.id", "ac.id", "go.id", "web.id",
            "com.ph", "net.ph", "org.ph", "gov.ph", "edu.ph",
            "co.th", "or.th", "ac.th", "go.th", "in.th",
            "com.vn", "net.vn", "org.vn", "gov.vn", "edu.vn",
            "co.in", "net.in", "org.in", "gov.in", "ac.in",
            "co.za", "org.za", "gov.za", "ac.za",
            "com.tr", "net.tr", "org.tr", "gov.tr", "edu.tr",
            "com.mx", "org.mx", "gob.mx", "edu.mx",
            "com.ar", "org.ar", "gov.ar", "edu.ar",
            "co.il", "org.il", "gov.il", "ac.il",
            "com.ua", "net.ua", "org.ua", "gov.ua",
            "com.pl", "net.pl", "org.pl", "com.es", "org.es", "nom.es", "gob.es", "edu.es",
            "com.pt", "org.pt", "gov.pt", "edu.pt", "com.co", "org.co", "gov.co", "edu.co",
            "com.pe", "org.pe", "gob.pe", "edu.pe", "com.ec", "com.ve", "com.uy", "com.py",
            "github.io", "pages.dev", "netlify.app", "vercel.app", "blogspot.com",
            "wordpress.com", "herokuapp.com", "appspot.com", "cloudfront.net",
            "azurewebsites.net", "firebaseapp.com", "web.app", "onrender.com", "fly.dev",
            "railway.app", "glitch.me", "neocities.org", "wixsite.com", "weebly.com",
            "s3.amazonaws.com", "storage.googleapis.com", "blob.core.windows.net",
            "workers.dev", "gitlab.io", "readthedocs.io", "surge.sh", "now.sh",
            "codeberg.page", "deno.dev", "pages.cloudflare.com");

    private static boolean isWebUrl(String value) {
        return isHttpsUrl(value);
    }

    static boolean isHttpsUrl(String value) {
        try {
            webUri(value);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static URI webUri(String value) throws IOException {
        if (value == null || value.trim().isEmpty()) throw new IOException("Use an HTTPS link.");
        URI uri;
        try {
            uri = new URI(value.trim());
        } catch (java.net.URISyntaxException e) {
            throw new IOException("The link is invalid.", e);
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getHost().isEmpty())
            throw new IOException("Use an HTTPS link.");
        if (uri.getRawUserInfo() != null) throw new IOException("The link is invalid.");
        return uri;
    }

    /** Validates an HTTPS URL and rejects loopback, private, link-local and non-public targets. */
    static String requirePublicHttps(String value) throws IOException {
        URI uri = webUri(value);
        if (!isPublicHost(uri.getHost())) throw new IOException("This link points to a private or local address.");
        return uri.toString();
    }

    /** Resolves a redirect or relative page link and applies the same public-HTTPS policy. */
    static String resolvePublicHttps(String base, String reference) throws IOException {
        if (reference == null || reference.trim().isEmpty()) throw new IOException("The link is invalid.");
        URI resolved;
        try {
            resolved = webUri(base).resolve(reference.trim());
        } catch (IllegalArgumentException e) {
            throw new IOException("The link is invalid.", e);
        }
        if (!"https".equalsIgnoreCase(resolved.getScheme()) || resolved.getHost() == null)
            throw new IOException("The link is invalid.");
        return requirePublicHttps(resolved.toString());
    }

    /** True when {@code nextUrl} is a public HTTPS URL in the same registrable site as the source. */
    static boolean allowedNextUrl(String sourceUrl, String nextUrl) {
        try {
            URI source = webUri(sourceUrl);
            URI next = webUri(nextUrl);
            return isPublicHost(next.getHost()) && sameSite(source.getHost(), next.getHost());
        } catch (IOException e) {
            return false;
        }
    }

    static boolean sameSite(String sourceHost, String targetHost) {
        String source = normalizeHost(sourceHost);
        String target = normalizeHost(targetHost);
        if (source == null || target == null) return false;
        if (source.equals(target)) return true;
        // The target may be a subdomain of the exact source host even when we do not know
        // the public suffix (for example an intranet or an unlisted hosting suffix).
        if (target.endsWith("." + source)) return true;
        String sourceDomain = registrableDomain(source);
        String targetDomain = registrableDomain(target);
        return sourceDomain != null && sourceDomain.equals(targetDomain);
    }

    private static String normalizeHost(String host) {
        if (host == null) return null;
        String value = host.trim().toLowerCase(Locale.ROOT);
        if (value.startsWith("[") && value.endsWith("]") && value.length() > 2)
            value = value.substring(1, value.length() - 1);
        while (value.endsWith(".")) value = value.substring(0, value.length() - 1);
        if (value.isEmpty() || value.contains("..") || value.indexOf('/') >= 0
                || value.indexOf('@') >= 0) return null;
        return value;
    }

    static String hostOf(String url) throws IOException {
        return webUri(url).getHost();
    }

    /**
     * Returns eTLD+1 only when a suffix from {@link #KNOWN_SUFFIXES} matches the host.
     * Unknown suffixes return null so {@link #sameSite} stays on the strict exact-host
     * fallback; never infer a site from the last two labels alone.
     */
    private static String registrableDomain(String host) {
        String[] parts = host.split("\\.");
        if (parts.length <= 1) return null;
        for (int i = 0; i < parts.length; i++) {
            StringBuilder suffix = new StringBuilder();
            for (int j = i; j < parts.length; j++) {
                if (j > i) suffix.append('.');
                suffix.append(parts[j]);
            }
            if (!KNOWN_SUFFIXES.contains(suffix.toString())) continue;
            // The host itself is a public suffix, or only a single TLD matched: no safe
            // registrable domain can be derived from this list.
            if (i == 0 || i >= parts.length - 1) return null;
            return parts[i - 1] + "." + suffix;
        }
        return null;
    }

    private static boolean isPublicHost(String host) throws IOException {
        String lower = host.toLowerCase(Locale.ROOT);
        if (lower.startsWith("[") && lower.endsWith("]") && lower.length() > 2)
            lower = lower.substring(1, lower.length() - 1);
        if (lower.equals("localhost") || lower.endsWith(".localhost") || lower.endsWith(".local")
                || lower.endsWith(".internal") || lower.endsWith(".home.arpa")) return false;
        // Validation resolves the name once; the HTTP stack resolves it again when opening
        // the socket, so a DNS-rebinding attacker could answer with a public address here
        // and a private one at connect time. Closing that TOCTOU gap would require pinning
        // the TCP connection to a validated InetAddress while preserving Host/SNI, which
        // plain HttpsURLConnection on Android does not expose without a custom stack/library.
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(lower);
        } catch (UnknownHostException e) {
            throw new IOException("Could not resolve the website address.", e);
        }
        if (addresses.length == 0) return false;
        for (InetAddress address : addresses) if (!isPublicAddress(address)) return false;
        return true;
    }

    private static boolean isPublicAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) return false;
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int a = bytes[0] & 0xff, b = bytes[1] & 0xff;
            return !(a == 0 || a == 10 || a == 127 || (a == 100 && b >= 64 && b <= 127)
                    || (a == 169 && b == 254) || (a == 172 && b >= 16 && b <= 31)
                    || (a == 192 && b == 168) || (a == 198 && (b == 18 || b == 19)) || a >= 224);
        }
        if (bytes.length == 16) {
            int first = bytes[0] & 0xff;
            if ((first & 0xfe) == 0xfc) return false;
            boolean prefixZero = true;
            for (int i = 0; i < 10; i++) if (bytes[i] != 0) { prefixZero = false; break; }
            if (prefixZero && ((bytes[10] == (byte) 0xff && bytes[11] == (byte) 0xff)
                    || (bytes[10] == 0 && bytes[11] == 0))) {
                try {
                    return isPublicAddress(InetAddress.getByAddress(
                            new byte[]{bytes[12], bytes[13], bytes[14], bytes[15]}));
                } catch (UnknownHostException e) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean isRedirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    private static HttpURLConnection open(String url, int timeoutMs) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(timeoutMs);
        connection.setRequestProperty("User-Agent", USER_AGENT);
        return connection;
    }

    private static final class Fetch {
        final String finalUrl, contentType;
        final byte[] bytes;

        Fetch(String finalUrl, String contentType, byte[] bytes) {
            this.finalUrl = finalUrl;
            this.contentType = contentType;
            this.bytes = bytes;
        }
    }

    private static final class Page {
        final Document doc;
        final String url;

        Page(Document doc, String url) {
            this.doc = doc;
            this.url = url;
        }
    }

    private static Fetch fetch(String url, int timeoutMs, int maxBytes, String sameSiteHost) throws IOException {
        String current = requirePublicHttps(url);
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            HttpURLConnection connection = open(current, timeoutMs);
            try {
                int status = connection.getResponseCode();
                if (isRedirect(status)) {
                    String location = connection.getHeaderField("Location");
                    if (location == null || location.trim().isEmpty())
                        throw new IOException("The website redirected to an invalid address.");
                    if (hop == MAX_REDIRECTS) throw new IOException("Too many redirects.");
                    String next = resolvePublicHttps(current, location);
                    if (sameSiteHost != null && !sameSite(sameSiteHost, hostOf(next)))
                        throw new IOException("The website redirected outside its site.");
                    current = next;
                    continue;
                }
                if (status != 200) throw new IOException("The website returned HTTP " + status);
                return new Fetch(current, connection.getContentType(),
                        readHttpLimited(connection.getInputStream(), maxBytes));
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("Too many redirects.");
    }

    private static String fetchText(String url, int timeoutMs, int maxBytes, String sameSiteHost)
            throws IOException {
        return new String(fetch(url, timeoutMs, maxBytes, sameSiteHost).bytes, StandardCharsets.UTF_8);
    }

    private static Page fetchPage(String url, int timeoutMs, int maxBytes, String sameSiteHost)
            throws IOException {
        Fetch fetched = fetch(url, timeoutMs, maxBytes, sameSiteHost);
        Document doc = Jsoup.parse(new ByteArrayInputStream(fetched.bytes),
                charset(fetched.contentType), fetched.finalUrl);
        return new Page(doc, fetched.finalUrl);
    }

    private static String charset(String contentType) {
        if (contentType == null) return null;
        for (String part : contentType.split(";")) {
            String value = part.trim();
            if (value.toLowerCase(Locale.ROOT).startsWith("charset=")) {
                String charset = value.substring(8).trim();
                if (charset.length() >= 2 && charset.startsWith("\"") && charset.endsWith("\""))
                    charset = charset.substring(1, charset.length() - 1);
                if (!charset.isEmpty() && Charset.isSupported(charset)) return charset;
            }
        }
        return null;
    }

    private static byte[] readHttpLimited(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        int total = 0;
        try (InputStream stream = in) {
            for (int read; (read = stream.read(buffer)) >= 0; ) {
                total += read;
                if (total > limit) throw new IOException("This page is too large.");
                out.write(buffer, 0, read);
            }
        }
        return out.toByteArray();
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
                if (isWebUrl(target) && !target.equals(current) && allowedNextUrl(current, target))
                    return target;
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
