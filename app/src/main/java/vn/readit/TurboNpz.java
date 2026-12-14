package vn.readit;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Minimal reader for the little-endian, C-order float32 arrays inside the VieNeu Turbo
 * {@code vieneu_v3_heads.npz} archive. NPY headers are parsed so the caller can validate
 * shapes; only {@code <f4}/{@code |f4} (and the equivalent {@code <f8} scalars) are accepted
 * because the model ships float32 heads.
 */
final class TurboNpz {
    private static final int BUFFER = 1 << 16;

    static final class Array {
        final int[] shape;
        final float[] data;

        Array(int[] shape, float[] data) {
            this.shape = shape;
            this.data = data;
        }

        int size() {
            return data.length;
        }
    }

    private TurboNpz() {}

    /** Reads every {@code *.npy} member of the archive, keyed by name without the suffix. */
    static Map<String, Array> readAll(File file) throws IOException {
        Map<String, Array> arrays = new LinkedHashMap<>();
        try (ZipFile zip = new ZipFile(file)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() || !name.endsWith(".npy")) continue;
                try (InputStream in = zip.getInputStream(entry)) {
                    arrays.put(name.substring(0, name.length() - 4), read(in, name));
                }
            }
        }
        return arrays;
    }

    private static Array read(InputStream in, String name) throws IOException {
        byte[] prefix = new byte[12];
        int have = 0;
        while (have < 6) {
            int n = in.read(prefix, have, 6 - have);
            if (n < 0) throw new IOException("Truncated NPY header: " + name);
            have += n;
        }
        if ((prefix[0] & 0xff) != 0x93 || prefix[1] != 'N' || prefix[2] != 'U'
                || prefix[3] != 'M' || prefix[4] != 'P' || prefix[5] != 'Y') {
            throw new IOException("Invalid NPY magic in " + name);
        }
        int version = readFully(in, prefix, 0, 2, name);
        if (version != 1 && version != 2 && version != 3) {
            throw new IOException("Unsupported NPY version " + version + " in " + name);
        }
        int headerOffset = version == 1 ? 10 : 12;
        int headerSize;
        if (version == 1) {
            readFully(in, prefix, 0, 2, name);
            headerSize = (prefix[0] & 0xff) | (prefix[1] & 0xff) << 8;
        } else {
            headerSize = readFully(in, prefix, 0, 4, name);
        }
        if (headerSize < 0 || headerSize > 1 << 20) {
            throw new IOException("Invalid NPY header length in " + name);
        }
        byte[] headerBytes = new byte[headerSize];
        readFully(in, headerBytes, 0, headerSize, name);
        String header = new String(headerBytes, StandardCharsets.US_ASCII);
        if (!(header.contains("'<f4'") || header.contains("'|f4'"))) {
            throw new IOException("Expected little-endian float32 in " + name + ": " + header);
        }
        if (!header.contains("'fortran_order': False")) {
            throw new IOException("Expected C-order array in " + name);
        }
        int[] shape = parseShape(header, name);
        long count = 1;
        for (int dim : shape) {
            if (dim < 0) throw new IOException("Invalid NPY dimension in " + name);
            count *= dim;
            if (count > Integer.MAX_VALUE / 4) throw new IOException("NPY array too large: " + name);
        }
        float[] data = new float[(int) count];
        readFloats(in, data, name);
        return new Array(shape, data);
    }

    private static int[] parseShape(String header, String name) throws IOException {
        int key = header.indexOf("'shape'");
        int open = key < 0 ? -1 : header.indexOf('(', key);
        int close = open < 0 ? -1 : header.indexOf(')', open);
        if (open < 0 || close < 0) throw new IOException("Invalid NPY shape in " + name);
        String body = header.substring(open + 1, close).trim();
        List<Integer> dims = new ArrayList<>();
        if (!body.isEmpty()) {
            for (String part : body.split(",")) {
                String dim = part.trim();
                if (dim.isEmpty()) continue;
                try {
                    dims.add(Integer.parseInt(dim));
                } catch (NumberFormatException e) {
                    throw new IOException("Invalid NPY dimension in " + name, e);
                }
            }
        }
        int[] shape = new int[dims.size()];
        for (int i = 0; i < shape.length; i++) shape[i] = dims.get(i);
        return shape;
    }

    /** Streams the payload, decoding little-endian float32 without a full byte-array copy. */
    private static void readFloats(InputStream in, float[] out, String name) throws IOException {
        byte[] buffer = new byte[BUFFER];
        byte[] carry = new byte[4];
        int carryLen = 0;
        int index = 0;
        for (int n; (n = in.read(buffer)) != -1; ) {
            int offset = 0;
            if (carryLen > 0) {
                int take = Math.min(4 - carryLen, n);
                System.arraycopy(buffer, 0, carry, carryLen, take);
                carryLen += take;
                offset += take;
                if (carryLen == 4) {
                    if (index >= out.length) throw new IOException("NPY payload too long: " + name);
                    out[index++] = floatAt(carry, 0);
                    carryLen = 0;
                }
            }
            for (; offset + 4 <= n; offset += 4) {
                if (index >= out.length) throw new IOException("NPY payload too long: " + name);
                out[index++] = floatAt(buffer, offset);
            }
            if (offset < n) {
                carryLen = n - offset;
                System.arraycopy(buffer, offset, carry, 0, carryLen);
            }
        }
        if (index != out.length || carryLen != 0) throw new IOException("NPY payload size mismatch: " + name);
    }

    private static float floatAt(byte[] bytes, int offset) {
        int bits = (bytes[offset] & 0xff)
                | (bytes[offset + 1] & 0xff) << 8
                | (bytes[offset + 2] & 0xff) << 16
                | (bytes[offset + 3] & 0xff) << 24;
        return Float.intBitsToFloat(bits);
    }

    private static int readFully(InputStream in, byte[] buffer, int offset, int length, String name)
            throws IOException {
        int total = 0;
        while (total < length) {
            int n = in.read(buffer, offset + total, length - total);
            if (n < 0) throw new IOException("Truncated NPY in " + name);
            total += n;
        }
        return length == 4
                ? (buffer[offset] & 0xff) | (buffer[offset + 1] & 0xff) << 8
                | (buffer[offset + 2] & 0xff) << 16 | (buffer[offset + 3] & 0xff) << 24
                : length == 2
                ? (buffer[offset] & 0xff) | (buffer[offset + 1] & 0xff) << 8
                : (buffer[offset] & 0xff);
    }
}
