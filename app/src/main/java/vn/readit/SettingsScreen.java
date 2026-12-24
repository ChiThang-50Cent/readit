package vn.readit;

import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Arrays;
import java.util.Locale;

import static vn.readit.Strings.tr;
import static vn.readit.Strings.trCount;

/** App settings screen with book-specific entries. */
final class SettingsScreen extends ScreenBase {
    SettingsScreen(Reader host) {
        super(host);
    }

    private ReaderRepository.SettingsSummary summary;

    void build() {
        if (p() == null || repo() == null) {
            addRoot(messagePage(tr(R.string.starting)));
            return;
        }
        final Playback pb = p();
        final Library.BookRow book = pb.book();
        final Library.ChapterRow chapter = pb.chapter();
        final int token = ++loadToken;
        addRoot(messagePage(tr(R.string.settings_loading)));
        repo().settingsSummary(book, chapter, pb.models(), pb.mode(), pb.voiceId(), data -> {
            if (!alive() || host.screen != SETTINGS || token != loadToken) return;
            summary = data;
            render(data);
        }, failure -> {
            if (alive() && host.screen == SETTINGS && token == loadToken)
                addRoot(messagePage(tr(R.string.settings_load_failed)));
        });
    }

    private int loadToken;

    private void render(ReaderRepository.SettingsSummary summary) {
        Library.BookRow book = p() == null ? null : p().book();
        LinearLayout page = Ui.column(host);
        page.setBackgroundColor(Ui.BG);
        page.setPadding(Ui.dp(host, 20), host.insetTop + Ui.dp(host, 12),
                Ui.dp(host, 20), host.insetBottom + Ui.dp(host, 28));
        addRoot(Ui.scroll(host, page));
        TextView title = Ui.text(host, tr(R.string.settings), 30, Ui.TEXT);
        title.setTypeface(Ui.sans(host, 800));
        title.setLetterSpacing(-0.04f);
        page.addView(title);
        page.addView(Ui.spacer(host, 6));

        String narrationLanguage = summary.narrationLanguage;
        String targetLanguage = summary.targetLanguage;
        String voiceValue = !Language.VI.equals(narrationLanguage) ? "Android TTS" : voiceLabel(p().voiceId());

        // Book-specific settings sit in their own card so they are not mistaken for app defaults.
        if (p().book() != null) {
            settingGroup(page, tr(R.string.settings_current_book));
            LinearLayout card = Ui.column(host);
            card.setBackground(Ui.background(host, Ui.PANEL, 16));
            card.setPadding(Ui.dp(host, 14), Ui.dp(host, 4), Ui.dp(host, 14), Ui.dp(host, 4));
            TextView bookTitle = Ui.sans(host, shortBookTitle(p().book()), 15, Ui.TEXT, 720);
            bookTitle.setSingleLine(true);
            bookTitle.setEllipsize(TextUtils.TruncateAt.END);
            bookTitle.setPadding(0, Ui.dp(host, 10), 0, Ui.dp(host, 2));
            card.addView(bookTitle);
            String languageValue = summary.languageSummary;
            settingRow(card, R.drawable.languages, tr(R.string.languages), languageValue, v -> host.openSheet("languages", SETTINGS));
            settingRow(card, R.drawable.book_open, tr(R.string.reading_mode), modeName(p().mode(), targetLanguage),
                    v -> host.modeDialog());
            settingRow(card, R.drawable.edit, tr(R.string.translation_profile), summary.profileSummary, v -> host.openSheet("profile", SETTINGS));
            settingRow(card, R.drawable.book_open, tr(R.string.glossary), trCount(R.plurals.entries, summary.glossaryCount),
                    v -> host.openSheet("glossary", SETTINGS));
            int pronunciations = summary.pronunciationCount;
            settingRow(card, R.drawable.mic, tr(R.string.settings_pronunciation), pronunciations == 0 ? tr(R.string.settings_none) : trCount(R.plurals.entries, pronunciations),
                    v -> host.openSheet("dictionary", SETTINGS));
            int bookmarks = summary.bookmarkCount;
            settingRow(card, R.drawable.bookmark_outline, tr(R.string.bookmarks_and_notes),
                    bookmarks == 0 ? tr(R.string.settings_not_yet) : trCount(R.plurals.entries, bookmarks), v -> host.bookmarksForBook());
            settingRow(card, R.drawable.tune, tr(R.string.settings_all_book), "",
                    v -> host.openBookSheet("book", p().book(), SETTINGS));
            page.addView(card);
        }

        settingGroup(page, tr(R.string.settings_listening));
        settingRow(page, R.drawable.mic, tr(R.string.voice), voiceValue, v -> host.openSheet("narrator", SETTINGS));
        settingRow(page, R.drawable.headphone, tr(R.string.voice_models), summary.activeModelName,
                v -> host.openSheet("models", SETTINGS));
        settingRow(page, R.drawable.gauge, tr(R.string.settings_speed), speedText(p().speed()), v -> host.settingsSpeedSheet());
        String musicValue = tr(R.string.off);
        if (p().musicTrackCount() > 0) {
            musicValue = p().musicTrackName(p().currentMusicIndex());
            if (musicValue == null || musicValue.isEmpty())
                musicValue = trCount(R.plurals.settings_music_tracks, p().musicTrackCount());
        }
        settingRow(page, R.drawable.music_note, tr(R.string.background_sound), musicValue, v -> host.showSoundMix());

        settingGroup(page, tr(R.string.settings_reading));
        settingRow(page, R.drawable.text, tr(R.string.text_and_appearance), Math.round(host.readingSize()) + " px",
                v -> host.openSheet("reading", SETTINGS));
        int[] languageIds = {R.string.app_language_system, R.string.app_language_en, R.string.app_language_vi};
        int selectedLanguage = Arrays.asList(Strings.CHOICES).indexOf(Strings.choice(host));
        String[] languageLabels = new String[languageIds.length];
        for (int i = 0; i < languageIds.length; i++) languageLabels[i] = tr(languageIds[i]);
        settingRow(page, R.drawable.languages, tr(R.string.app_language), languageLabels[selectedLanguage],
                v -> Ui.choose(host, tr(R.string.app_language), Arrays.asList(languageLabels), selectedLanguage, which -> {
                    if (which != selectedLanguage && Strings.choose(host, Strings.CHOICES[which])) {
                        p().languageChanged();
                        host.recreate();
                    }
                }));
        addAutoRetrySetting(page);

        settingGroup(page, tr(R.string.settings_data));
        settingRow(page, R.drawable.key, "Gemini API",
                p().gemini() != null && p().gemini().configured() ? tr(R.string.settings_connected) : tr(R.string.settings_unset),
                v -> host.openSheet("api", SETTINGS));
        settingRow(page, R.drawable.chart, tr(R.string.cost_and_budget), "", v -> host.openSheet("budget", SETTINGS));
        settingRow(page, R.drawable.download, tr(R.string.offline_downloads), host.downloadSummary(),
                v -> host.openSheet("downloads", SETTINGS));
        settingRow(page, R.drawable.folder, tr(R.string.storage_and_backup), "", v -> {
            if (repo() == null) return;
            repo().storageStats(stats -> {
                if (!alive() || host.screen != SETTINGS) return;
                host.storageSheet(stats.used, stats.total, stats.free);
            });
        });

        settingGroup(page, tr(R.string.settings_about));
        settingRow(page, R.drawable.book, tr(R.string.settings_about_readit), "1.3", v -> host.aboutDialog());
        settingRow(page, R.drawable.text, tr(R.string.settings_licenses), "", v -> host.licensesDialog());
        page.addView(Ui.spacer(host, 16));
    }
}
