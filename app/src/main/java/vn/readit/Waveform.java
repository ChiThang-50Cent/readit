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

    private Waveform() {}

    static float[] load(Library library, Library.ChapterRow chapter, int bars) {
        if (library == null || chapter == null || bars <= 0) return new float[0];
        int count = library.chapterAudioCount(chapter.id);
        String key = chapter.id + ":" + count + ":" + bars;
        float[] cached = CACHE.get(key);
        if (cached != null) return cached;
        List<Library.AudioRow> rows = library.chapterAudio(chapter.id);
        if (rows.isEmpty()) {
            CACHE.put(key, new float[0]);
            return new float[0];
        }
        int passages = 0;
        try {
            passages = Passages.paragraphs(library.chapterText(chapter)).size();
        } catch (Exception ignored) {
            // Fall back to a single timeline span.
        }
        if (passages <= 0) passages = 1;
        float[] levels = new float[bars];
        Map<Integer, List<Library.AudioRow>> grouped = new LinkedHashMap<>();
        for (Library.AudioRow row : rows) {
            grouped.computeIfAbsent(row.passageIndex, ignored -> new ArrayList<>()).add(row);
        }
        float peak = 0f;
        int width = Math.max(1, bars / passages);
        for (Map.Entry<Integer, List<Library.AudioRow>> entry : grouped.entrySet()) {
            int offset = Math.min(bars - 1, Math.max(0, entry.getKey()) * bars / passages);
            int span = Math.min(width, bars - offset);
            if (span <= 0) continue;
            List<Short> samples = new ArrayList<>();
            for (Library.AudioRow row : entry.getValue()) {
                File file = library.audioFile(row.file);
                if (!file.isFile() || file.length() > 8 * 1024 * 1024) continue;
                try {
                    Wav.Info info = Wav.read(file);
                    for (int i = 0; i < info.samples.length; i += 27)
                        samples.add(info.samples[i]);
                } catch (Exception ignored) {
                    // A corrupt or half-written WAV is skipped for the drawing only.
                }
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
        CACHE.put(key, levels);
        return levels;
    }
}
