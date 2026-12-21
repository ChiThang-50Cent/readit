package vn.readit;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Builds a real amplitude envelope from cached narration WAVs for the current chapter. */
final class Waveform {
    private static final Map<String, float[]> CACHE = new LinkedHashMap<>(4, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, float[]> eldest) {
            return size() > 6;
        }
    };
    /** Downsampled peaks per stored WAV file (one row per sentence), so ticks only decode new audio. */
    private static final Map<String, short[]> SAMPLE_CACHE = new LinkedHashMap<>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, short[]> eldest) {
            return size() > 256;
        }
    };

    private Waveform() {}

    static float[] load(Library library, Library.ChapterRow chapter, int bars) {
        if (library == null || chapter == null || bars <= 0) return new float[0];
        int count = library.chapterAudioCount(chapter.id);
        String key = chapter.id + ":" + count + ":" + bars;
        float[] cached;
        synchronized (CACHE) { cached = CACHE.get(key); }
        if (cached != null) return cached;
        List<Library.AudioRow> rows = library.chapterAudio(chapter.id);
        if (rows.isEmpty()) {
            synchronized (CACHE) { CACHE.put(key, new float[0]); }
            return new float[0];
        }
        List<String> passages = java.util.Collections.emptyList();
        try {
            passages = Passages.split(library.chapterText(chapter));
        } catch (Exception ignored) {
            // Fall back to a single timeline span.
        }
        float[] levels = new float[bars];
        Map<Integer, List<Library.AudioRow>> grouped = new LinkedHashMap<>();
        for (Library.AudioRow row : rows) {
            grouped.computeIfAbsent(row.passageIndex, ignored -> new ArrayList<>()).add(row);
        }
        float peak = 0f;
        for (Map.Entry<Integer, List<Library.AudioRow>> entry : grouped.entrySet()) {
            int[] bounds = passageBarSpan(passages, entry.getKey(), bars);
            int offset = bounds[0];
            int span = bounds[1] - offset;
            if (span <= 0) continue;
            List<Short> samples = new ArrayList<>();
            for (Library.AudioRow row : entry.getValue()) {
                File file = library.audioFile(row.file);
                if (!file.isFile() || file.length() > 8 * 1024 * 1024) continue;
                short[] peaks = rowPeaks(file);
                if (peaks == null) continue;
                for (short value : peaks) samples.add(value);
            }
            if (samples.isEmpty()) continue;
            for (int i = 0; i < span; i++) {
                int from = i * samples.size() / span;
                int to = Math.max(from + 1, (i + 1) * samples.size() / span);
                float max = 0f;
                for (int s = from; s < to && s < samples.size(); s++)
                    max = Math.max(max, Math.abs(samples.get(s)) / 32768f);
                levels[offset + i] = max;
                peak = Math.max(peak, max);
            }
        }
        if (peak > 0.001f) {
            for (int i = 0; i < levels.length; i++) levels[i] = Math.min(1f, levels[i] / peak);
        }
        synchronized (CACHE) { CACHE.put(key, levels); }
        return levels;
    }

    private static short[] rowPeaks(File file) {
        String key = file.getAbsolutePath() + ":" + file.length() + ":" + file.lastModified();
        synchronized (SAMPLE_CACHE) {
            short[] cached = SAMPLE_CACHE.get(key);
            if (cached != null) return cached;
        }
        try {
            Wav.Info info = Wav.read(file);
            short[] peaks = new short[(info.samples.length + 26) / 27];
            for (int i = 0, j = 0; i < info.samples.length; i += 27, j++) peaks[j] = info.samples[i];
            synchronized (SAMPLE_CACHE) { SAMPLE_CACHE.put(key, peaks); }
            return peaks;
        } catch (Exception ignored) {
            // A corrupt or half-written WAV is skipped for the drawing only.
            return null;
        }
    }

    static int[] passageBarSpan(List<String> passages, int passageIndex, int bars) {
        if (bars <= 0) return new int[]{0, 0};
        if (passages == null || passages.isEmpty()) return new int[]{0, bars};
        int index = Math.max(0, Math.min(passages.size() - 1, passageIndex));
        long total = 0, start = 0, duration = 0;
        for (int i = 0; i < passages.size(); i++) {
            long weight = Math.max(700, passages.get(i).length() * 55L);
            if (i < index) start += weight;
            else if (i == index) duration = weight;
            total += weight;
        }
        if (total <= 0) total = 1;
        int offset = (int) Math.round(start * (double) bars / total);
        int end = (int) Math.round((start + duration) * (double) bars / total);
        offset = Math.max(0, Math.min(bars - 1, offset));
        end = Math.max(offset + 1, Math.min(bars, end));
        return new int[]{offset, end};
    }
}
