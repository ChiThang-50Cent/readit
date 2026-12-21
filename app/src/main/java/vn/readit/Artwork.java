package vn.readit;

import android.content.Context;
import android.graphics.BitmapFactory;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/**
 * Source artwork cache. Covers come from an imported EPUB or from the book's source page;
 * interior hero art likewise. Nothing is bundled in the APK and all files stay in private storage.
 */
final class Artwork {
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final int MAX_SIDE = 4096;

    private Artwork() {}

    static File cover(Context context, Library.BookRow book) {
        if (book == null || book.cover == null || book.cover.isEmpty()) return null;
        File file = new File(context.getFilesDir(), book.cover);
        return file.isFile() ? file : null;
    }

    static File hero(Context context, Library.BookRow book) {
        if (book == null) return null;
        File file = new File(new File(context.getFilesDir(), "artwork"), book.id + ".img");
        if (file.isFile() && file.length() > 0) return file;
        return cover(context, book);
    }

    /**
     * Fetches cover and hero art for a web book that has none yet. The source URL is the only
     * network input; failures are silent so a book still opens with the fallback artwork.
     */
    static boolean fetch(Context context, Library library, Library.BookRow book) throws IOException {
        if (book == null) return false;
        String source = book.source == null ? "" : book.source;
        if ("legacy".equals(source) && book.title != null) {
            // The legacy prototype book was migrated without its source URL; its actual
            // Slime Reader volume is recoverable from the title it was imported with.
            java.util.regex.Matcher volume = java.util.regex.Pattern
                    .compile("(?i)(?:slime reader\\s*·?\\s*)?volume\\s*(\\d+)").matcher(book.title);
            if (volume.find()) source = "https://tensurafan.github.io/read/v" + volume.group(1);
        }
        if (!Book.isHttpsUrl(source)) return false;
        String[] urls = Book.artwork(source);
        if (urls == null) return false;
        boolean changed = false;
        if ((book.cover == null || book.cover.isEmpty()) && urls[0] != null) {
            File target = new File(new File(context.getFilesDir(), "covers"), book.id + ".img");
            boolean cover = download(urls[0], target);
            if (cover) {
                library.updateBookDetails(book.id, book.title, book.author, "covers/" + book.id + ".img");
                book.cover = "covers/" + book.id + ".img";
                changed = true;
            }
        }
        File hero = new File(new File(context.getFilesDir(), "artwork"), book.id + ".img");
        if (urls[1] != null && !hero.isFile() && !urls[1].equals(urls[0])) {
            if (download(urls[1], hero)) changed = true;
        } else if (urls[1] != null && !hero.isFile() && urls[1].equals(urls[0])) {
            File cover = cover(context, book);
            if (cover != null && cover.isFile()) {
                copy(cover, hero);
                changed = true;
            }
        }
        return changed;
    }

    /** Downloads one image into the cache. Returns true only when a decodable image was stored. */
    static boolean download(String url, File target) {
        if (url == null || url.isEmpty()) return false;
        File directory = target.getParentFile();
        if (directory == null || (!directory.isDirectory() && !directory.mkdirs())) return false;
        File temporary = new File(directory, target.getName() + ".part");
        HttpURLConnection connection = null;
        try {
            String current = Book.requirePublicHttps(url);
            for (int hop = 0; hop <= 8; hop++) {
                connection = (HttpURLConnection) new URL(current).openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(30000);
                connection.setRequestProperty("User-Agent", "Mozilla/5.0 (compatible; ReadIt/1.0)");
                connection.setRequestProperty("Accept", "image/avif,image/webp,image/jpeg,image/png,*/*");
                int status = connection.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    connection.disconnect();
                    connection = null;
                    if (location == null || location.trim().isEmpty() || hop == 8) return false;
                    current = Book.resolvePublicHttps(current, location);
                    continue;
                }
                if (status < 200 || status >= 300) return false;
                String type = connection.getContentType();
                String lowerType = type == null ? "" : type.toLowerCase(java.util.Locale.ROOT);
                if (!lowerType.isEmpty() && !lowerType.startsWith("image/")
                        && !lowerType.startsWith("application/octet-stream")) return false;
                long declared = connection.getContentLengthLong();
                if (declared > MAX_BYTES) return false;
                try (InputStream in = new BufferedInputStream(connection.getInputStream());
                     FileOutputStream out = new FileOutputStream(temporary)) {
                    byte[] buffer = new byte[16384];
                    long total = 0;
                    for (int read; (read = in.read(buffer)) >= 0; ) {
                        total += read;
                        if (total > MAX_BYTES) return false;
                        out.write(buffer, 0, read);
                    }
                }
                break;
            }
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(temporary.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false;
            if (Math.max(bounds.outWidth, bounds.outHeight) > MAX_SIDE) {
                // Too large to decode repeatedly; skip rather than risking an OOM in the hero.
                temporary.delete();
                return false;
            }
            try {
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomic) {
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        } finally {
            if (connection != null) connection.disconnect();
            if (temporary.exists()) temporary.delete();
        }
    }

    private static void copy(File from, File to) {
        try {
            File directory = to.getParentFile();
            if (directory != null && !directory.isDirectory() && !directory.mkdirs()) return;
            Files.copy(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) {
            // A missing hero simply falls back to the cover.
        }
    }
}
