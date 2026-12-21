package vn.readit;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Minimal 16-bit mono PCM WAV reader/writer used by the audio cache. */
final class Wav {
    static final class Info {
        int sampleRate;
        short[] samples;
        int durationMs() { return samples.length == 0 ? 0 : (int) Math.round(samples.length * 1000.0 / sampleRate); }
    }

    private Wav() {}

    static void write(File file, float[] samples, int sampleRate) throws IOException {
        try (FileOutputStream out = new FileOutputStream(file)) {
            int dataSize = samples.length * 2;
            ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
            header.put("RIFF".getBytes(StandardCharsets.US_ASCII));
            header.putInt(36 + dataSize);
            header.put("WAVE".getBytes(StandardCharsets.US_ASCII));
            header.put("fmt ".getBytes(StandardCharsets.US_ASCII));
            header.putInt(16);
            header.putShort((short) 1);
            header.putShort((short) 1);
            header.putInt(sampleRate);
            header.putInt(sampleRate * 2);
            header.putShort((short) 2);
            header.putShort((short) 16);
            header.put("data".getBytes(StandardCharsets.US_ASCII));
            header.putInt(dataSize);
            out.write(header.array());
            ByteBuffer pcm = ByteBuffer.allocate(65536).order(ByteOrder.LITTLE_ENDIAN);
            for (float sample : samples) {
                if (pcm.remaining() < 2) {
                    out.write(pcm.array(), 0, pcm.position());
                    pcm.clear();
                }
                float clamped = Math.max(-1f, Math.min(1f, sample));
                pcm.putShort((short) Math.round(clamped * 32767f));
            }
            out.write(pcm.array(), 0, pcm.position());
            out.flush();
            out.getFD().sync();
        }
    }

    static Info read(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            byte[] all = readAll(in, 64 * 1024 * 1024);
            return parse(all);
        }
    }

    /** Reads only the header, used to decide whether cached audio matches the live engine. */
    static int sampleRate(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            byte[] head = new byte[4096];
            int length = 0;
            for (int n; length < head.length && (n = in.read(head, length, head.length - length)) > 0; )
                length += n;
            if (length < 44 || !new String(head, 0, 4, StandardCharsets.US_ASCII).equals("RIFF")
                    || !new String(head, 8, 4, StandardCharsets.US_ASCII).equals("WAVE"))
                throw new IOException("Not a WAV file.");
            ByteBuffer buffer = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
            int position = 12;
            while (position + 8 <= length) {
                String id = new String(head, position, 4, StandardCharsets.US_ASCII);
                int size = buffer.getInt(position + 4);
                int data = position + 8;
                if (id.equals("fmt ")) {
                    if (size < 16 || data + 16 > length) throw new IOException("Corrupt WAV format.");
                    if ((buffer.getShort(data + 2) & 0xffff) != 1 || (buffer.getShort(data + 14) & 0xffff) != 16)
                        throw new IOException("Unsupported WAV format.");
                    int rate = buffer.getInt(data + 4);
                    if (rate <= 0) throw new IOException("Corrupt WAV format.");
                    return rate;
                }
                if (size < 0) throw new IOException("Corrupt WAV file.");
                position = data + size + (size & 1);
            }
            throw new IOException("WAV file has no format header.");
        }
    }

    private static Info parse(byte[] all) throws IOException {
        if (all.length < 44 || !new String(all, 0, 4, StandardCharsets.US_ASCII).equals("RIFF")
                || !new String(all, 8, 4, StandardCharsets.US_ASCII).equals("WAVE"))
            throw new IOException("Not a WAV file.");
        ByteBuffer buffer = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN);
        int position = 12, channels = 0, bits = 0, rate = 0;
        while (position + 8 <= all.length) {
            String id = new String(all, position, 4, StandardCharsets.US_ASCII);
            int size = buffer.getInt(position + 4);
            if (size < 0 || position + 8L + size > all.length) throw new IOException("Corrupt WAV file.");
            int data = position + 8;
            if (id.equals("fmt ")) {
                if (size < 16) throw new IOException("Corrupt WAV format.");
                channels = buffer.getShort(data + 2) & 0xffff;
                rate = buffer.getInt(data + 4);
                bits = buffer.getShort(data + 14) & 0xffff;
            } else if (id.equals("data")) {
                if (channels != 1 || bits != 16 || rate <= 0)
                    throw new IOException("Unsupported WAV format.");
                Info info = new Info();
                info.sampleRate = rate;
                int count = size / 2;
                short[] samples = new short[count];
                for (int i = 0; i < count; i++) samples[i] = buffer.getShort(data + i * 2);
                info.samples = samples;
                return info;
            }
            position = data + size + (size & 1);
        }
        throw new IOException("WAV file has no audio data.");
    }

    private static byte[] readAll(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[65536];
        int total = 0;
        for (int n; (n = in.read(buffer)) != -1; ) {
            total += n;
            if (total > limit) throw new IOException("Audio file is too large.");
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }
}
