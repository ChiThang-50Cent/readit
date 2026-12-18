package vn.readit;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.GZIPInputStream;

/** Lazy, packed explicit-name lookup from the permissively licensed CMU dictionary. */
final class EnglishNamePhones {
    private static volatile Packed data;
    private static volatile boolean unavailable;

    private EnglishNamePhones() {}

    static String lookup(Context context, String spelling) {
        if (!spelling.matches("[A-Za-z]{3,24}")) return null;
        Packed dictionary = data;
        if (dictionary == null && !unavailable) dictionary = load(context);
        return dictionary == null ? null : dictionary.get(spelling.toLowerCase(Locale.ROOT));
    }

    private static synchronized Packed load(Context context) {
        if (data != null || unavailable) return data;
        try (var compressed = context.getAssets().open("cmudict-vieneu.tsv.gz");
             var in = new GZIPInputStream(compressed);
             var out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16 * 1024];
            int count;
            while ((count = in.read(buf)) != -1) {
                out.write(buf, 0, count);
                if (out.size() > 4 * 1024 * 1024) throw new IOException("English dictionary too large");
            }
            data = new Packed(new String(out.toByteArray(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            unavailable = true;
        }
        return data;
    }

    static final class Packed {
        final String text;
        final int[] lines;
        Packed(String text) {
            this.text = text;
            int n = 0;
            for (int i = 0; i < text.length(); i++) if (text.charAt(i) == '\n') n++;
            lines = new int[n + 1];
            for (int i = 0, k = 0; i < text.length(); i++) if (text.charAt(i) == '\n') lines[++k] = i + 1;
        }
        String get(String key) {
            int lo = 0, hi = lines.length - 2;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                int a = lines[mid], b = text.indexOf('\t', a);
                if (b < 0 || b >= lines[mid + 1]) return null;
                int size = b - a;
                int compared = 0;
                for (int j = 0; j < Math.min(size, key.length()); j++) {
                    compared = text.charAt(a + j) - key.charAt(j);
                    if (compared != 0) break;
                }
                if (compared == 0) compared = size - key.length();
                if (compared == 0) return text.substring(b + 1, lines[mid + 1] - 1);
                if (compared < 0) lo = mid + 1; else hi = mid - 1;
            }
            return null;
        }
    }
}
