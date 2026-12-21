package vn.readit;

import android.content.Context;
import android.net.Uri;
import android.util.JsonReader;
import android.util.JsonWriter;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Versioned streaming export/import of the library and translations. The Gemini key is never included. */
final class Transfer {
    /** Maximum uncompressed bytes in (and written to) one v2 per-book entry, in both directions. */
    static final int MAX_ENTRY = 256 * 1024 * 1024;
    static final int MAX_COVER = 16 * 1024 * 1024;

    private Transfer() {}

    static void export(Context context, Library library, Uri uri) throws Exception {
        try (OutputStream out = context.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IOException("Could not create the export file.");
            ZipOutputStream zip = new ZipOutputStream(out);
            EntryLimitOutputStream limited = new EntryLimitOutputStream(zip, MAX_ENTRY);
            List<Library.BookRow> books = library.books();
            List<String> entries = new ArrayList<>();
            for (int i = 0; i < books.size(); i++) entries.add("books/" + i + ".json");

            zip.putNextEntry(new ZipEntry(BackupFormat.MANIFEST_ENTRY));
            limited.nextEntry();
            JsonWriter manifestWriter = new JsonWriter(new OutputStreamWriter(limited, StandardCharsets.UTF_8));
            BackupFormat.writeManifest(manifestWriter, System.currentTimeMillis(),
                    library.exportGlobalPronunciation(), entries);
            manifestWriter.flush();
            zip.closeEntry();

            File filesDir = context.getFilesDir();
            File root = filesDir.getCanonicalFile();
            for (int i = 0; i < books.size(); i++) {
                Library.BookRow book = books.get(i);
                BackupFormat.BookData data = library.exportBook(book);
                File coverFile = null;
                if (book.cover != null && !book.cover.isEmpty()) {
                    File candidate = new File(filesDir, book.cover).getCanonicalFile();
                    if (candidate.getPath().startsWith(root.getPath() + File.separator)
                            && candidate.isFile() && candidate.length() > 0) coverFile = candidate;
                }
                String coverEntry = coverFile == null ? "" : "covers/" + i + ".img";
                data.coverEntry = coverEntry;

                zip.putNextEntry(new ZipEntry(entries.get(i)));
                limited.nextEntry();
                JsonWriter writer = new JsonWriter(new OutputStreamWriter(limited, StandardCharsets.UTF_8));
                BackupFormat.writeBook(writer, data);
                writer.flush();
                zip.closeEntry();

                if (coverFile != null) {
                    if (coverFile.length() > MAX_COVER)
                        throw new IOException("A cover image is too large to include in the backup.");
                    zip.putNextEntry(new ZipEntry(coverEntry));
                    limited.nextEntry();
                    try (InputStream in = new FileInputStream(coverFile)) {
                        byte[] buffer = new byte[16384];
                        int total = 0;
                        for (int n; (n = in.read(buffer)) != -1; ) {
                            total += n;
                            if (total > MAX_COVER) throw new IOException("A cover image is too large.");
                            limited.write(buffer, 0, n);
                        }
                    }
                    zip.closeEntry();
                }
            }

            zip.putNextEntry(new ZipEntry("README.txt"));
            limited.nextEntry();
            String readme = "ReadIt export. Contains books, chapters, translations, bookmarks and settings. "
                    + "It never contains your Gemini API key.\nVersion " + BackupFormat.VERSION + "\n";
            limited.write(readme.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.finish();
        }
    }

    static int importZip(Context context, Library library, Uri uri) throws Exception {
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("Could not open the archive.");
            Library.BackupImport session = library.beginBackupImport();
            BackupFormat.Manifest manifest = null;
            boolean manifestSeen = false;
            int booksRead = 0;
            File tempDir = context.getCacheDir();
            if (tempDir == null || !tempDir.isDirectory()) tempDir = context.getFilesDir();
            final File spoolDir = tempDir;
            try (ZipInputStream zip = new ZipInputStream(in)) {
                try {
                    for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                        String name = entry.getName();
                        if (entry.isDirectory()) {
                            zip.closeEntry();
                            continue;
                        }
                        if (name.equals(BackupFormat.MANIFEST_ENTRY)) {
                            // The legacy single-file manifest is streamed with per-item limits so a
                            // library larger than MAX_ENTRY can still be imported.
                            JsonReader reader = new JsonReader(BackupFormat.limitedReader(
                                    new InputStreamReader(zip, StandardCharsets.UTF_8)));
                            manifest = BackupFormat.readManifest(reader,
                                    item -> library.setPronunciation(0, item.source, item.target), session,
                                    spoolDir);
                            manifestSeen = true;
                            if (manifest.version == 1) {
                                zip.closeEntry();
                                return session.importedTranslations();
                            }
                        } else if (manifest != null && manifest.version == 2 && name.startsWith("books/")
                                && manifest.bookEntries.contains(name)) {
                            BoundedInputStream bounded = new BoundedInputStream(zip, MAX_ENTRY);
                            JsonReader reader = new JsonReader(BackupFormat.limitedReader(
                                    new InputStreamReader(bounded, StandardCharsets.UTF_8)));
                            BackupFormat.readBookObject(reader, session, spoolDir, null);
                            booksRead++;
                        } else if (manifest != null && manifest.version == 2 && session.wantsCover(name)) {
                            BoundedInputStream bounded = new BoundedInputStream(zip, MAX_COVER);
                            byte[] data = readLimited(bounded, MAX_COVER);
                            session.saveCover(name, data);
                        }
                        zip.closeEntry();
                    }
                } catch (Exception e) {
                    session.abortBook();
                    throw e;
                }
            }
            if (!manifestSeen || manifest == null)
                throw new IOException("This archive does not contain a ReadIt library.");
            if (manifest.version == 2 && booksRead != manifest.bookEntries.size())
                throw new IOException("This export is damaged: a book entry is missing.");
            return session.importedTranslations();
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("This export is damaged.", e);
        }
    }

    private static byte[] readLimited(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[65536];
        int total = 0;
        for (int n; (n = in.read(buffer)) != -1; ) {
            total += n;
            if (total > limit) throw new IOException("This export entry is too large.");
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    private static final class BoundedInputStream extends FilterInputStream {
        private final long limit;
        private long count;

        BoundedInputStream(InputStream in, long limit) {
            super(in);
            this.limit = limit;
        }

        @Override public int read() throws IOException {
            int value = super.read();
            if (value != -1) {
                count++;
                if (count > limit) throw new IOException("This export entry is too large.");
            }
            return value;
        }

        @Override public int read(byte[] buffer, int offset, int length) throws IOException {
            int n = super.read(buffer, offset, length);
            if (n > 0) {
                count += n;
                if (count > limit) throw new IOException("This export entry is too large.");
            }
            return n;
        }
    }

    private static final class EntryLimitOutputStream extends FilterOutputStream {
        private final long limit;
        private long count;

        EntryLimitOutputStream(OutputStream out, long limit) {
            super(out);
            this.limit = limit;
        }

        void nextEntry() {
            count = 0;
        }

        private void add(long bytes) throws IOException {
            count += bytes;
            if (count > limit) throw new IOException("A backup entry exceeds the maximum allowed size.");
        }

        @Override public void write(int value) throws IOException {
            add(1);
            out.write(value);
        }

        @Override public void write(byte[] buffer, int offset, int length) throws IOException {
            add(length);
            out.write(buffer, offset, length);
        }
    }
}
