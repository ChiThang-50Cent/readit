package vn.readit;

import android.content.Context;

/** Compile-only stand-in; pure Playback helpers never construct services. */
final class Core {
    Library library;
    Gemini gemini;
    Translator translator;
    ModelStore models;
    AudioStore audio;
    volatile boolean narrating;

    static Core get(Context context) {
        return new Core();
    }
}
