package vn.readit;

import java.io.IOException;
import java.util.List;
import java.util.function.BooleanSupplier;

interface Engine extends AutoCloseable {
    String modelId();
    int sampleRate();
    List<Voice> voices();
    float[] speak(String text, String voiceId, BooleanSupplier cancelled) throws IOException;
    void close();
}
