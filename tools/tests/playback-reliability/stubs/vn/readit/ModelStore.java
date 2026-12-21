package vn.readit;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

/** Compile-only stand-in for the ONNX model store. */
final class ModelStore {
    static final class Pack {
        String id = "", version = "", engine = "turbo";
    }

    Pack enginePack(String voiceId) { return new Pack(); }
    boolean isOpen(Engine engine) { return false; }
    Engine openLeased(String voiceId) throws IOException { throw new IOException("unused"); }
    void release(Engine engine) { }
    void closeIfIdle(Engine engine) { }
    void awaitIdle(long timeoutMs) throws InterruptedException { }
    List<Voice> voices() { return Collections.emptyList(); }
    void importLegacyNano() { }
    void setVoicesInvalidatedListener(Runnable listener) { }
}
