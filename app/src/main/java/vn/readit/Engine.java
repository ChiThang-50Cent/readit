package vn.readit;

import java.io.IOException;
import java.util.List;
import java.util.function.BooleanSupplier;

interface Engine extends AutoCloseable {
    String modelId();
    int sampleRate();
    List<Voice> voices();
    float[] speak(String text, String voiceId, BooleanSupplier cancelled) throws IOException;
    default float[] speakWithPhones(String text, java.util.Map<String, String> phones, String voiceId,
                                    BooleanSupplier cancelled) throws IOException {
        return speak(text, voiceId, cancelled);
    }
    default void streamWithPhones(String text, java.util.Map<String, String> phones, String voiceId,
                                  BooleanSupplier cancelled, Output output) throws IOException {
        stream(text, voiceId, cancelled, output);
    }
    interface Output {
        void write(float[] samples, boolean last);
        int bufferedMs();
    }

    default void stream(String text, String voiceId, BooleanSupplier cancelled, Output output) throws IOException {
        output.write(speak(text, voiceId, cancelled), true);
    }
    void close();
}
