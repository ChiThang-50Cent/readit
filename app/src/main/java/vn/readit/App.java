package vn.readit;

import android.app.Application;
import android.content.res.Configuration;

/** Loads UI text before any screen or service starts, and again when the system language changes. */
public final class App extends Application {
    @Override public void onCreate() {
        super.onCreate();
        Strings.load(this);
    }

    @Override public void onConfigurationChanged(Configuration config) {
        // Before super: registered callbacks such as Playback read the new text.
        Strings.load(this);
        super.onConfigurationChanged(config);
    }
}
