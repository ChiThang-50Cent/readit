package vn.readit;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Desktop regression for corrupt/malicious NPZ headers and the memory-mapped array path. */
public final class TurboNpzTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static byte[] npy(int[] shape, float[] values) throws IOException {
        StringBuilder dict = new StringBuilder("{'descr': '<f4', 'fortran_order': False, 'shape': (");
        for (int i = 0; i < shape.length; i++) {
            if (i > 0) dict.append(", ");
            dict.append(shape[i]);
        }
        if (shape.length == 1) dict.append(',');
        dict.append("), }");
        byte[] header = dict.toString().getBytes(StandardCharsets.US_ASCII);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[]{(byte) 0x93, 'N', 'U', 'M', 'P', 'Y'});
        out.write(1); // major
        out.write(0); // minor
        out.write(header.length & 0xff);
        out.write((header.length >>> 8) & 0xff);
        out.write(header);
        ByteBuffer data = ByteBuffer.allocate(values.length * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        for (float value : values) data.putFloat(value);
        out.write(data.array());
        return out.toByteArray();
    }

    private static File zip(Map<String, byte[]> entries, boolean stored) throws IOException {
        File file = File.createTempFile("readit-npz-", ".npz");
        file.deleteOnExit();
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                ZipEntry item = new ZipEntry(entry.getKey());
                if (stored) {
                    CRC32 crc = new CRC32();
                    crc.update(entry.getValue());
                    item.setMethod(ZipEntry.STORED);
                    item.setSize(entry.getValue().length);
                    item.setCompressedSize(entry.getValue().length);
                    item.setCrc(crc.getValue());
                }
                zip.putNextEntry(item);
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return file;
    }

    private static void expectIOException(File file, Map<String, int[]> expected, String label) {
        try {
            TurboNpz.readAll(file, expected);
            throw new AssertionError(label + ": expected IOException");
        } catch (IOException expectedFailure) {
            System.out.println("PASS " + label + ": " + expectedFailure.getMessage());
        }
    }

    public static void main(String[] args) throws Exception {
        readsOnlyRequestedArraysAndSkipsHugeOthers();
        rejectsOversizedShape();
        rejectsPayloadLargerThanEntry();
        mapsStoredArray();
        mapsCompressedArray();
        System.out.println("TurboNpzTest: ALL PASS");
    }

    private static void readsOnlyRequestedArraysAndSkipsHugeOthers() throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("ok.npy", npy(new int[]{2, 3}, new float[]{1, 2, 3, 4, 5, 6}));
        entries.put("huge.npy", npy(new int[]{2000000, 2000000}, new float[0]));
        File file = zip(entries, false);
        try {
            Map<String, int[]> expected = new HashMap<>();
            expected.put("ok", new int[]{2, 3});
            Map<String, TurboNpz.Array> arrays = TurboNpz.readAll(file, expected);
            check(arrays.size() == 1, "only requested array read");
            TurboNpz.Array ok = arrays.get("ok");
            check(ok != null && ok.data.length == 6 && ok.data[5] == 6f, "requested array data");
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }

    private static void rejectsOversizedShape() throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("bad.npy", npy(new int[]{2000000000, 2000000000}, new float[0]));
        File file = zip(entries, false);
        try {
            expectIOException(file, null, "oversized shape");
            expectIOException(file, Map.of("bad", new int[]{2000000000, 2000000000}), "oversized expected shape");
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }

    private static void rejectsPayloadLargerThanEntry() throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("short.npy", npy(new int[]{16, 1024, 768}, new float[]{1, 2}));
        File file = zip(entries, false);
        try {
            expectIOException(file, null, "count*4 > entry size");
            expectIOException(file, Map.of("short", new int[]{16, 1024, 768}),
                    "count*4 > entry size with expected shape");
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }

    private static void mapsStoredArray() throws Exception {
        checkMapped(true);
    }

    private static void mapsCompressedArray() throws Exception {
        checkMapped(false);
    }

    private static void checkMapped(boolean stored) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("emb.npy", npy(new int[]{2, 2}, new float[]{1.5f, -2f, 3.25f, 4f}));
        File file = zip(entries, stored);
        try {
            ByteBuffer mapped = TurboNpz.map(file, "emb", new int[]{2, 2});
            check(mapped.limit() == 16, "mapped byte length");
            check(mapped.order() == ByteOrder.LITTLE_ENDIAN, "mapped byte order");
            check(mapped.getFloat(0) == 1.5f && mapped.getFloat(4) == -2f
                    && mapped.getFloat(8) == 3.25f && mapped.getFloat(12) == 4f,
                    "mapped float values (" + (stored ? "stored" : "deflated") + ")");
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }
}
