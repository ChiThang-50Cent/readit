package vn.readit;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Minimal reader for the little-endian, C-order float32 arrays inside the VieNeu Turbo
 * {@code vieneu_v3_heads.npz} archive. NPY headers are parsed and validated before anything
 * is allocated; only {@code <f4}/{@code |f4} is accepted because the model ships float32 heads.
 */
final class TurboNpz {
    private static final int BUFFER = 1 << 16;
    private static final int MAX_HEADER = 1 << 20;
    // Structural cap for untrusted/corrupt headers (256 MB of float data).
    private static final long MAX_FLOATS = 64L * 1024 * 1024;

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

    private static final class Header {
        final int[] shape;
        final int count;
        final long headerBytes;

        Header(int[] shape, int count, long headerBytes) {
            this.shape = shape;
            this.count = count;
            this.headerBytes = headerBytes;
        }
    }

    private TurboNpz() {}

    /** Reads every {@code *.npy} member of the archive, keyed by name without the suffix. */
    static Map<String, Array> readAll(File file) throws IOException {
        return readAll(file, null);
    }

    /**
     * Reads only requested arrays. When {@code expected} is non-null, members not named in it
     * are skipped and each requested array's shape is checked before allocation. A null expected
     * shape still gets the structural size checks.
     */
    static Map<String, Array> readAll(File file, Map<String, int[]> expected) throws IOException {
        Map<String, Array> arrays = new LinkedHashMap<>();
        try (ZipFile zip = new ZipFile(file)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() || !name.endsWith(".npy")) continue;
                String key = name.substring(0, name.length() - 4);
                if (expected != null && !expected.containsKey(key)) continue;
                if (arrays.containsKey(key)) throw new IOException("Duplicate NPY entry: " + name);
                long size = entry.getSize();
                if (size < 0) throw new IOException("Unknown NPY entry size: " + name);
                int[] shape = expected == null ? null : expected.get(key);
                try (InputStream in = zip.getInputStream(entry)) {
                    arrays.put(key, read(in, name, size, shape));
                }
            }
        }
        return arrays;
    }

    private static Array read(InputStream in, String name, long entrySize, int[] expectedShape)
            throws IOException {
        Header header = readHeader(in, name, entrySize, expectedShape);
        float[] data = new float[header.count];
        readFloats(in, data, name);
        return new Array(header.shape, data);
    }

    /**
     * Returns the array payload as a direct little-endian ByteBuffer. An uncompressed (stored)
     * NPZ member is mapped straight from the archive; a compressed member is decompressed into a
     * direct buffer instead of a Java float array.
     */
    static ByteBuffer map(File file, String name, int[] expectedShape) throws IOException {
        String entryName = name + ".npy";
        Header header;
        try (ZipFile zip = new ZipFile(file)) {
            ZipEntry entry = zip.getEntry(entryName);
            if (entry == null) throw new IOException("Missing " + name + " in " + file.getName());
            if (entry.isDirectory()) throw new IOException("Invalid NPY entry: " + entryName);
            long size = entry.getSize();
            if (size < 0) throw new IOException("Unknown NPY entry size: " + entryName);
            try (InputStream in = zip.getInputStream(entry)) {
                header = readHeader(in, entryName, size, expectedShape);
                if (entry.getMethod() != ZipEntry.STORED) {
                    ByteBuffer direct = ByteBuffer.allocateDirect(header.count * Float.BYTES)
                            .order(ByteOrder.LITTLE_ENDIAN);
                    copyBytes(in, direct, (long) header.count * Float.BYTES, entryName);
                    return direct;
                }
            }
        }
        long dataOffset = storedDataOffset(file, entryName);
        long payloadOffset = dataOffset + header.headerBytes;
        long bytes = (long) header.count * Float.BYTES;
        try (FileChannel channel = FileChannel.open(file.toPath(), StandardOpenOption.READ)) {
            if (payloadOffset < 0 || payloadOffset + bytes > channel.size())
                throw new IOException("Invalid NPY data range: " + entryName);
            MappedByteBuffer mapped = channel.map(FileChannel.MapMode.READ_ONLY, payloadOffset, bytes);
            mapped.order(ByteOrder.LITTLE_ENDIAN);
            return mapped;
        }
    }

    private static Header readHeader(InputStream in, String name, long entrySize, int[] expectedShape)
            throws IOException {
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
        int headerStart = version == 1 ? 10 : 12;
        int headerSize;
        if (version == 1) {
            readFully(in, prefix, 0, 2, name);
            headerSize = (prefix[0] & 0xff) | (prefix[1] & 0xff) << 8;
        } else {
            headerSize = readFully(in, prefix, 0, 4, name);
        }
        if (headerSize < 0 || headerSize > MAX_HEADER) {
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
        if (expectedShape != null && !Arrays.equals(shape, expectedShape)) {
            throw new IOException("Unexpected " + name + " shape " + Arrays.toString(shape)
                    + ", expected " + Arrays.toString(expectedShape));
        }
        long count = 1;
        for (int dim : shape) {
            if (dim < 0) throw new IOException("Invalid NPY dimension in " + name);
            if (dim != 0 && count > MAX_FLOATS / dim) throw new IOException("NPY array too large: " + name);
            count *= dim;
        }
        if (count > MAX_FLOATS || count > Integer.MAX_VALUE) {
            throw new IOException("NPY array too large: " + name);
        }
        long headerTotal = (long) headerStart + headerSize;
        if (entrySize < headerTotal) throw new IOException("Truncated NPY entry: " + name);
        long payloadBytes = entrySize - headerTotal;
        long expectedBytes = count * Float.BYTES;
        if (expectedBytes > payloadBytes) {
            throw new IOException("NPY payload exceeds entry size: " + name);
        }
        if (expectedBytes != payloadBytes) {
            throw new IOException("NPY payload size mismatch: " + name);
        }
        return new Header(shape, (int) count, headerTotal);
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
        if (out.length == 0) {
            if (in.read() != -1) throw new IOException("NPY payload too long: " + name);
            return;
        }
        byte[] buffer = new byte[Math.min(BUFFER, out.length * Float.BYTES)];
        FloatBuffer floats = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
        for (int offset = 0; offset < out.length; ) {
            int count = Math.min(floats.capacity(), out.length - offset);
            readFully(in, buffer, 0, count * Float.BYTES, name);
            floats.rewind();
            floats.get(out, offset, count);
            offset += count;
        }
        if (in.read() != -1) throw new IOException("NPY payload too long: " + name);
    }

    private static void copyBytes(InputStream in, ByteBuffer direct, long bytes, String name)
            throws IOException {
        byte[] buffer = new byte[(int) Math.min(BUFFER, Math.max(1, bytes))];
        long remaining = bytes;
        while (remaining > 0) {
            int count = (int) Math.min(buffer.length, remaining);
            readFully(in, buffer, 0, count, name);
            direct.put(buffer, 0, count);
            remaining -= count;
        }
        if (in.read() != -1) throw new IOException("NPY payload too long: " + name);
        direct.rewind();
    }

    private static long storedDataOffset(File file, String entryName) throws IOException {
        try (FileChannel channel = FileChannel.open(file.toPath(), StandardOpenOption.READ)) {
            long fileSize = channel.size();
            if (fileSize < 22) throw new IOException("Invalid NPZ archive: " + file.getName());
            int tail = (int) Math.min(fileSize, 22L + 65535L);
            ByteBuffer end = readAt(channel, fileSize - tail, tail);
            int eocd = -1;
            for (int i = tail - 22; i >= 0; i--) {
                if (end.getInt(i) == 0x06054b50) {
                    eocd = i;
                    break;
                }
            }
            if (eocd < 0) throw new IOException("Invalid NPZ archive: " + file.getName());
            long cdSize = end.getInt(eocd + 12) & 0xffffffffL;
            long cdOffset = end.getInt(eocd + 16) & 0xffffffffL;
            if (cdOffset == 0xffffffffL || cdSize == 0xffffffffL || cdOffset + cdSize > fileSize)
                throw new IOException("Unsupported ZIP64 NPZ archive: " + file.getName());
            long pos = cdOffset;
            long endCd = cdOffset + cdSize;
            while (pos + 46 <= endCd) {
                ByteBuffer fixed = readAt(channel, pos, 46);
                if (fixed.getInt(0) != 0x02014b50)
                    throw new IOException("Invalid NPZ central directory: " + file.getName());
                int method = fixed.getShort(10) & 0xffff;
                long compressed = fixed.getInt(20) & 0xffffffffL;
                long uncompressed = fixed.getInt(24) & 0xffffffffL;
                int nameLen = fixed.getShort(28) & 0xffff;
                int extraLen = fixed.getShort(30) & 0xffff;
                int commentLen = fixed.getShort(32) & 0xffff;
                long localOffset = fixed.getInt(42) & 0xffffffffL;
                byte[] nameBytes = new byte[nameLen];
                readAt(channel, pos + 46, nameLen).get(nameBytes);
                if (new String(nameBytes, StandardCharsets.UTF_8).equals(entryName)) {
                    if (method != ZipEntry.STORED) throw new IOException("NPY entry is not stored: " + entryName);
                    if (compressed != uncompressed) throw new IOException("Invalid stored NPY entry: " + entryName);
                    if (localOffset < 0 || localOffset + 30 > fileSize)
                        throw new IOException("Invalid NPZ local header: " + entryName);
                    ByteBuffer local = readAt(channel, localOffset, 30);
                    if (local.getInt(0) != 0x04034b50)
                        throw new IOException("Invalid NPZ local header: " + entryName);
                    int localMethod = local.getShort(8) & 0xffff;
                    if (localMethod != ZipEntry.STORED)
                        throw new IOException("NPY entry is not stored: " + entryName);
                    int localNameLen = local.getShort(26) & 0xffff;
                    int localExtraLen = local.getShort(28) & 0xffff;
                    long dataOffset = localOffset + 30L + localNameLen + localExtraLen;
                    if (dataOffset < 0 || dataOffset + compressed > fileSize)
                        throw new IOException("Invalid NPY data range: " + entryName);
                    return dataOffset;
                }
                pos += 46L + nameLen + extraLen + commentLen;
            }
            throw new IOException("Missing " + entryName + " in " + file.getName());
        }
    }

    private static ByteBuffer readAt(FileChannel channel, long position, int length) throws IOException {
        if (position < 0 || length < 0 || position + length > channel.size())
            throw new IOException("Truncated NPZ archive");
        ByteBuffer buffer = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
        long at = position;
        while (buffer.hasRemaining()) {
            int n = channel.read(buffer, at);
            if (n < 0) throw new IOException("Truncated NPZ archive");
            at += n;
        }
        buffer.flip();
        return buffer;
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
