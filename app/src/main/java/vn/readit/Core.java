package vn.readit;

import android.content.Context;

/** Process-wide services shared by playback, downloads and the UI. */
final class Core {
    private static Core instance;

    final Library library;
    final Gemini gemini;
    final Translator translator;
    final ModelStore models;
    final AudioStore audio;
    volatile boolean narrating;

    private Core(Context context) {
        Context app = context.getApplicationContext();
        library = new Library(app);
        gemini = new Gemini(app);
        translator = new Translator(app, library, gemini);
        models = new ModelStore(app);
        audio = new AudioStore(app, library);
    }

    static synchronized Core get(Context context) {
        if (instance == null) instance = new Core(context);
        return instance;
    }
}
