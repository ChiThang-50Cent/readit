package vn.readit;

import android.content.Context;
import android.net.Uri;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Versioned export/import of the library and translations. The Gemini key is never included. */
final class Transfer {
    private static final int MAX_ENTRY = 64 * 1024 * 1024;

    private Transfer() {}

    static void export(Context context, Library library, Uri uri) throws Exception {
        String json = library.exportJson();
        try (OutputStream out = context.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IOException("Could not create the export file.");
            ZipOutputStream zip = new ZipOutputStream(out);
            zip.putNextEntry(new ZipEntry("library.json"));
            zip.write(json.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("README.txt"));
            zip.write(("ReadIt export. Contains books, chapters, translations, bookmarks and settings. "
                    + "It never contains your Gemini API key.\nVersion 1\n").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.finish();
        }
    }

    static int importZip(Context context, Library library, Uri uri) throws Exception {
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("Could not open the archive.");
            ZipInputStream zip = new ZipInputStream(in);
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (!entry.getName().equals("library.json")) continue;
                byte[] data = read(zip);
                JSONObject root = new JSONObject(new String(data, StandardCharsets.UTF_8));
                if (root.optInt("version", 0) != 1) throw new IOException("Unsupported export version.");
                return library.importJson(root, context.getFilesDir());
            }
            throw new IOException("This archive does not contain a ReadIt library.");
        } catch (org.json.JSONException e) {
            throw new IOException("This export is damaged.", e);
        }
    }

    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[65536];
        int total = 0;
        for (int n; (n = in.read(buffer)) != -1; ) {
            total += n;
            if (total > MAX_ENTRY) throw new IOException("This export is too large.");
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }
}
