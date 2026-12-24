package vn.readit;

import android.app.LocaleManager;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;
import android.os.LocaleList;

import java.util.Locale;

/**
 * UI text in the app language, for screens, services and background code alike. English is the
 * default; the language of books and narration is separate, see {@link Language}.
 */
final class Strings {
    /** Follow the system language. */
    static final String SYSTEM = "";
    static final String[] CHOICES = {SYSTEM, Language.EN, Language.VI};

    private static volatile Resources resources;

    private Strings() {}

    static String tr(int id, Object... args) {
        Resources current = resources;
        return args.length == 0 ? current.getString(id) : current.getString(id, args);
    }

    /** Plural text; {@code count} is the first format argument, followed by {@code more}. */
    static String trCount(int id, int count, Object... more) {
        Object[] args = new Object[more.length + 1];
        args[0] = count;
        System.arraycopy(more, 0, args, 1, more.length);
        return resources.getQuantityString(id, count, args);
    }

    /** Locale of the current text, for decimal separators. */
    static Locale locale() {
        return resources.getConfiguration().getLocales().get(0);
    }

    static void load(Context context) {
        Configuration config = new Configuration(context.getResources().getConfiguration());
        config.setLocale(Locale.forLanguageTag(resolve(choice(context), config.getLocales())));
        resources = context.createConfigurationContext(config).getResources();
    }

    /** The first system language with a translation, unless the user picked one. */
    private static String resolve(String choice, LocaleList system) {
        if (!choice.isEmpty()) return choice;
        for (int i = 0; i < system.size(); i++) {
            String language = system.get(i).getLanguage();
            if (Language.VI.equals(language) || Language.EN.equals(language)) return language;
        }
        return Language.EN;
    }

    /** The user's choice, one of {@link #CHOICES}. */
    static String choice(Context context) {
        String saved;
        if (Build.VERSION.SDK_INT >= 33) {
            LocaleList chosen = context.getSystemService(LocaleManager.class).getApplicationLocales();
            saved = chosen.isEmpty() ? SYSTEM : chosen.get(0).getLanguage();
        } else {
            saved = context.getSharedPreferences("ui", 0).getString("language", SYSTEM);
        }
        for (String choice : CHOICES) if (choice.equals(saved)) return choice;
        return SYSTEM;
    }

    /**
     * Saves the app language. Android 13 and later stores it, also in system settings, and recreates
     * the open screens itself; returns true when the caller has to do that.
     */
    static boolean choose(Context context, String choice) {
        if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager.class)
                    .setApplicationLocales(LocaleList.forLanguageTags(choice));
            return false;
        }
        context.getSharedPreferences("ui", 0).edit().putString("language", choice).apply();
        load(context.getApplicationContext());
        return true;
    }
}
