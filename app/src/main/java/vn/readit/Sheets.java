package vn.readit;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import java.io.IOException;
import android.net.Uri;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.text.Layout;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static vn.readit.Strings.tr;
import static vn.readit.Strings.trCount;

/** Sheet host and settings pages (book settings, narrator, languages, models, downloads). */
final class Sheets extends ScreenBase {
    private ReaderRepository.SheetBundle bundle;
    private int loadToken;
    static final int SAME_LANGUAGE_NOTE = R.string.sheet_same_language_note;
    static final int LANGUAGES_INFO = R.string.sheet_languages_info;
    static final int PROFILE_INFO = R.string.sheet_profile_info;
    static final int PRONUNCIATION_INFO = R.string.sheet_pronunciation_info;
    private long sampleCacheBook = -1, sampleCacheChapter = -1;
    private String sampleCacheText = "";

    Sheets(Reader host) {
        super(host);
    }

    long restoreBookId() { return restoreSheetBookId; }

    int returnTo() { return sheetReturn; }

    void setDownloadBook(long bookId) { downloadBook = bookId; }

    void clearRestoreBookId() { restoreSheetBookId = -1; restoreBookLoaded = true; }

    void setSheetBook(Library.BookRow book) { sheetBook = book; }

    boolean isRestoreBookLoaded() { return restoreBookLoaded; }

    boolean setRestoredSheetBook(long expectedId, Library.BookRow book) {
        if (restoreSheetBookId != expectedId) return false;
        sheetBook = book;
        restoreBookLoaded = true;
        return true;
    }

    static boolean isBookSheet(String id) {
        return "book".equals(id) || "languages".equals(id) || "profile".equals(id)
                || "dictionary".equals(id) || "names".equals(id) || "glossary".equals(id)
                || "narrator".equals(id) || "models".equals(id);
    }

    void saveState(android.os.Bundle out) {
        out.putLong("downloadBook", downloadBook);
        out.putInt("downloadLevel", downloadLevel);
        out.putInt("downloadScope", downloadScope);
        out.putBoolean("downloadWifi", downloadWifi);
        out.putBoolean("downloadCharging", downloadCharging);
        out.putString("sheetId", sheetId);
        out.putInt("sheetReturn", sheetReturn);
        out.putStringArrayList("sheetParents", new ArrayList<>(sheetParents));
        long savedBookId = -1;
        if (host.screen == SETTINGS_SHEET && isBookSheet(sheetId)) {
            savedBookId = restoreSheetBookId >= 0 ? restoreSheetBookId
                    : (sheetBook == null ? -1 : sheetBook.id);
        }
        out.putLong("sheetBookId", savedBookId);
    }

    void restoreState(android.os.Bundle state) {
        downloadBook = state.getLong("downloadBook", 0);
        downloadLevel = state.getInt("downloadLevel", 1);
        downloadScope = state.getInt("downloadScope", 0);
        downloadWifi = state.getBoolean("downloadWifi", true);
        downloadCharging = state.getBoolean("downloadCharging", false);
        sheetId = state.getString("sheetId", "");
        sheetReturn = state.getInt("sheetReturn", Reader.SETTINGS);
        sheetParents.clear();
        ArrayList<String> parents = state.getStringArrayList("sheetParents");
        if (parents != null) sheetParents.addAll(parents);
        restoreSheetBookId = state.getLong("sheetBookId", -1);
        restoreBookLoaded = restoreSheetBookId < 0;
        glossarySource = "";
        glossaryTarget = "";
    }

    void onDestroy() {
        if (soundDialog != null) {
            try {
                if (soundDialog.isShowing()) soundDialog.dismiss();
            } catch (IllegalArgumentException ignored) {
                // The activity window may already be gone.
            }
            soundDialog = null;
        }
    }

    String sheetId = "";

    int sheetReturn = SETTINGS;

    final ArrayList<String> sheetParents = new ArrayList<>();

    Library.BookRow sheetBook;

    long restoreSheetBookId = -1;
    boolean restoreBookLoaded = true;

    String glossarySource = "", glossaryTarget = "";

    int dictionaryScope = 1;

    int downloadLevel = 1, downloadScope = 0;

    boolean downloadWifi = true, downloadCharging = false;

    long downloadBook;

    String narratorPick, previewingVoice;

    Dialog soundDialog;


    void settingsSpeedSheet() {
        if (p() == null) return;
        float[] rates = {0.75f, 1f, 1.15f, 1.25f, 1.5f, 2f};
        LinearLayout content = Ui.column(host);
        content.setPadding(0, Ui.dp(host, 4), 0, Ui.dp(host, 4));
        final AlertDialog[] holder = new AlertDialog[1];
        for (int rowIndex = 0; rowIndex < rates.length; rowIndex += 3) {
            LinearLayout row = Ui.row(host);
            for (int column = 0; column < 3; column++) {
                int index = rowIndex + column;
                if (index >= rates.length) {
                    row.addView(Ui.spacer(host, 1), new LinearLayout.LayoutParams(0, 1, 1));
                    continue;
                }
                final float rate = rates[index];
                boolean selected = Math.abs(p().speed() - rate) < 0.005f;
                TextView chip = Ui.text(host, speedText(rate), 13, selected ? Ui.PEACH : Ui.TEXT);
                chip.setTypeface(Ui.sans(host, selected ? 700 : 560));
                chip.setGravity(Gravity.CENTER);
                chip.setMinHeight(Ui.dp(host, 48));
                chip.setPadding(Ui.dp(host, 4), Ui.dp(host, 8), Ui.dp(host, 4), Ui.dp(host, 8));
                chip.setBackground(Ui.ripple(host, selected ? Ui.SOFT : Ui.PANEL, 12));
                chip.setOnClickListener(v -> {
                    p().setSpeed(rate);
                    if (holder[0] != null) holder[0].dismiss();
                    Ui.toast(host, tr(R.string.sheet_message_narration_speed, speedText(rate)));
                });
                LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                chipParams.leftMargin = Ui.dp(host, column == 0 ? 0 : 8);
                chipParams.topMargin = Ui.dp(host, rowIndex == 0 ? 0 : 8);
                row.addView(chip, chipParams);
            }
            content.addView(row);
        }
        holder[0] = Ui.sheet(host, tr(R.string.narration_speed), content);
    }

    void openSheet(String id, int returnTo) {
        if (host.screen == SETTINGS_SHEET) sheetParents.add(sheetId);
        else {
            sheetParents.clear();
            sheetReturn = returnTo;
        }
        sheetId = id;
        restoreSheetBookId = -1;
        restoreBookLoaded = true;
        narratorPick = null;
        sheetBook = p() == null ? null : p().book();
        if ("newdownload".equals(id)) {
            downloadWifi = host.getSharedPreferences("settings", 0).getBoolean("downloadWifi", true);
            downloadCharging = host.getSharedPreferences("settings", 0).getBoolean("downloadCharging", false);
        }
        host.show(SETTINGS_SHEET);
    }

    void openBookSheet(String id, Library.BookRow book, int returnTo) {
        if (host.screen == SETTINGS_SHEET) sheetParents.add(sheetId);
        else {
            sheetParents.clear();
            sheetReturn = returnTo;
        }
        sheetId = id;
        restoreSheetBookId = -1;
        restoreBookLoaded = true;
        narratorPick = null;
        sheetBook = resolveSheetBook(book);
        if ("newdownload".equals(id)) {
            downloadWifi = host.getSharedPreferences("settings", 0).getBoolean("downloadWifi", true);
            downloadCharging = host.getSharedPreferences("settings", 0).getBoolean("downloadCharging", false);
        }
        host.show(SETTINGS_SHEET);
    }

    void sheetBack() {
        if (!sheetParents.isEmpty()) {
            sheetId = sheetParents.remove(sheetParents.size() - 1);
            host.show(SETTINGS_SHEET);
        } else {
            host.show(sheetReturn);
        }
    }

    Library.BookRow sheetBook() {
        if (restoreSheetBookId >= 0) return sheetBook;
        return resolveSheetBook(sheetBook != null ? sheetBook : (p() == null ? null : p().book()));
    }

    Library.BookRow resolveSheetBook(Library.BookRow book) {
        if (restoreSheetBookId >= 0) return book;
        if (book == null) return p() == null ? null : p().book();
        if (p() != null && p().book() != null && p().book().id == book.id) return p().book();
        return book;
    }

    void refreshSheet() {
        if (host.screen == SETTINGS_SHEET) host.show(SETTINGS_SHEET);
    }

    void build() {
        if (p() == null || repo() == null) {
            addRoot(messagePage(tr(R.string.starting)));
            return;
        }
        final boolean restoring = restoreSheetBookId >= 0;
        if (restoring && !restoreBookLoaded) {
            addRoot(messagePage(tr(R.string.loading)));
            return;
        }
        if (restoring && sheetBook == null) {
            showMissingRestoredBook();
            return;
        }
        final int token = ++loadToken;
        final String id = sheetId;
        final Playback pb = p();
        Library.BookRow target = restoring ? sheetBook : (sheetBook != null ? sheetBook : pb.book());
        long targetId = restoring ? restoreSheetBookId : (target == null ? 0 : target.id);
        if ("newdownload".equals(id) && downloadBook > 0) targetId = downloadBook;
        final boolean namesOnly = "names".equals(id) || ("dictionary".equals(id) && false);
        final long scopeId = dictionaryScope == 0 ? 0 : targetId;
        final int level = downloadLevel, scopeIndex = downloadScope;
        addRoot(messagePage(tr(R.string.loading)));
        repo().sheetBundle(targetId, id, pb.chapter(), pb.translator(), scopeId, namesOnly,
                pb.models(), pb.voiceId(), !pb.voiceList().isEmpty(), pb.mode(), level, scopeIndex,
                data -> {
                    if (!alive() || host.screen != SETTINGS_SHEET || token != loadToken
                            || !id.equals(sheetId)) return;
                    bundle = data;
                    if (restoring) {
                        if (data.book == null) {
                            sheetBook = null;
                            showMissingRestoredBook();
                            return;
                        }
                        sheetBook = data.book;
                    } else if (data.book != null) sheetBook = data.book;
                    if ("newdownload".equals(id) && data.book != null) downloadBook = data.book.id;
                    switch (id) {
                        case "languages": pageLanguages(); break;
                        case "profile": pageProfile(); break;
                        case "dictionary": pageDictionary(false); break;
                        case "names": pageDictionary(true); break;
                        case "narrator": pageNarrator(); break;
                        case "reading": pageReading(); break;
                        case "api": pageApi(); break;
                        case "budget": pageBudget(); break;
                        case "glossary": pageGlossary(); break;
                        case "downloads": pageDownloads(); break;
                        case "newdownload": pageNewDownload(); break;
                        case "models": pageModels(); break;
                        case "book": pageBook(); break;
                        default: pageLanguages(); break;
                    }
                }, failure -> {
                    if (alive() && host.screen == SETTINGS_SHEET && token == loadToken && id.equals(sheetId))
                        addRoot(messagePage(tr(R.string.sheet_label_could_not_load_data)));
                });
    }








    String downloadSummary() {
        boolean wifi = host.getSharedPreferences("settings", 0).getBoolean("downloadWifi", true);
        boolean charging = host.getSharedPreferences("settings", 0).getBoolean("downloadCharging", false);
        if (wifi && charging) return tr(R.string.sheet_label_wi_fi_while_charging);
        if (wifi) return tr(R.string.sheet_label_wi_fi_only);
        if (charging) return tr(R.string.sheet_label_any_network_while_charging);
        return tr(R.string.sheet_label_any_network);
    }


    void saveBookSetting(Library.BookRow book, String key, Object value) {
        saveBookSettings(book, null, key, value);
    }

    void saveBookStyle(Library.BookRow book, JSONObject style) {
        saveBookSettings(book, style, null, null);
    }

    void saveBookSettings(final Library.BookRow book, JSONObject style, String key, Object value) {
        final String payload;
        try {
            JSONObject changes = new JSONObject();
            if (style != null) changes.put("style", style);
            if (key != null) changes.put(key, value);
            payload = changes.toString();
        } catch (JSONException e) {
            Ui.toast(host, tr(R.string.sheet_settings_not_saved));
            return;
        }
        final long bookId = book.id;
        repo().write("saveBookSettings", lib -> {
            lib.updateSettings(bookId, new JSONObject(payload));
            Playback.reloadLiveBookSettings(bookId);
            return null;
        }, ignored -> {
            if (!alive()) return;
            Playback pb = p();
            if (pb != null && pb.book() != null && pb.book().id == bookId) {
                host.refreshTargetLanguage();
                host.invalidateReaderContent();
            }
        }, error -> Ui.toast(host, tr(R.string.sheet_settings_not_saved)));
    }

    private String profileSummary(JSONObject settings) {
        JSONObject style = settings == null ? null : settings.optJSONObject("style");
        String register = style == null ? "natural" : style.optString("register", "natural");
        String names = style != null && "localize".equals(style.optString("names", "keep"))
                ? tr(R.string.names_localize) : tr(R.string.names_keep);
        return registerName(register) + " · " + names;
    }

    void pageLanguages() {
        final String[] sourceLabels = {tr(R.string.language_auto), tr(R.string.language_en), tr(R.string.language_ja), tr(R.string.language_zh), tr(R.string.language_ko), tr(R.string.language_vi)};
        final String[] targetLabels = {tr(R.string.language_vi), tr(R.string.language_en), tr(R.string.language_ja), tr(R.string.language_zh), tr(R.string.language_ko)};
        Library.BookRow book = bundle == null ? null : bundle.book;
        if (book == null) {
            LinearLayout page = sheetPage(tr(R.string.languages), tr(LANGUAGES_INFO));
            sheetLabel(page, tr(R.string.sheet_label_default_source_language));
            String defaultSource = host.getSharedPreferences("settings", 0).getString("defaultSourceLang", Language.AUTO);
            int sourceIndex = 0;
            for (int i = 0; i < Language.SOURCES.length; i++)
                if (Language.SOURCES[i].equals(defaultSource)) sourceIndex = i;
            choices(page, sourceLabels, sourceIndex, index -> {
                host.getSharedPreferences("settings", 0).edit()
                        .putString("defaultSourceLang", Language.SOURCES[index]).apply();
                Ui.toast(host, tr(R.string.sheet_message_source_language_for_new_books, sourceLabels[index]));
                host.refreshSheet();
            });
            sheetLabel(page, tr(R.string.sheet_label_default_target_language));
            String defaultTarget = host.getSharedPreferences("settings", 0).getString("defaultTargetLang", Language.VI);
            int targetIndex = 0;
            for (int i = 0; i < Language.TARGETS.length; i++)
                if (Language.TARGETS[i].equals(defaultTarget)) targetIndex = i;
            choices(page, targetLabels, targetIndex, index -> {
                host.getSharedPreferences("settings", 0).edit()
                        .putString("defaultTargetLang", Language.TARGETS[index]).apply();
                Ui.toast(host, tr(R.string.sheet_message_new_books_will_be_translated_into, targetLabels[index]));
                host.refreshSheet();
            });
            finishSheet(page);
            return;
        }
        JSONObject settings = bundle.settings;
        String configured = Language.configuredSource(settings);
        String target = Language.target(settings);
        String detected = Language.detect(bundle.sampleText);
        LinearLayout page = sheetPage(tr(R.string.languages), tr(LANGUAGES_INFO));
        sheetNote(page, tr(R.string.this_book, book.title));
        sheetLabel(page, tr(R.string.sheet_label_source_language));
        int sourceIndex = 0;
        for (int i = 0; i < Language.SOURCES.length; i++)
            if (Language.SOURCES[i].equals(configured)) sourceIndex = i;
        choices(page, sourceLabels, sourceIndex, index -> {
            saveBookSetting(book, "sourceLang", Language.SOURCES[index]);
            Ui.toast(host, Language.AUTO.equals(Language.SOURCES[index])
                    ? tr(R.string.sheet_message_source_language_detect_automatically, languageName(detected))
                    : tr(R.string.sheet_message_source_language, languageName(Language.SOURCES[index])));
            host.refreshSheet();
        });
        if (Language.AUTO.equals(configured)) sheetNote(page, tr(R.string.sheet_message_detected, languageName(detected)));

        sheetLabel(page, tr(R.string.sheet_label_translate_to));
        int targetIndex = 0;
        for (int i = 0; i < Language.TARGETS.length; i++)
            if (Language.TARGETS[i].equals(target)) targetIndex = i;
        choices(page, targetLabels, targetIndex, index -> {
            String next = Language.TARGETS[index];
            saveBookSetting(book, "targetLang", next);
            Ui.toast(host, tr(R.string.sheet_message_translate_into, languageName(next)));
            host.refreshSheet();
        });
        if (Language.same(Language.source(settings, bundle.sampleText), target))
            sheetNote(page, tr(SAME_LANGUAGE_NOTE));

        sheetSection(page, tr(R.string.sheet_label_voice_for_this_book));
        String narrationLang = bundle.narrationLanguage;
        String chosenVoice = p().bookVoice(settings);
        String narrator = Language.VI.equals(narrationLang) ? voiceLabel(chosenVoice)
                : tr(R.string.system_voice, languageName(narrationLang));
        sheetNote(page, tr(R.string.sheet_message_narrated_by_mode, narrator, modeName(p().mode(), target)));
        settingRow(page, R.drawable.edit, tr(R.string.translation_profile), profileSummary(bundle.settings),
                v -> host.openBookSheet("profile", book, SETTINGS_SHEET));

        sheetSection(page, tr(R.string.sheet_label_defaults_for_new_books));
        sheetLabel(page, tr(R.string.sheet_label_source_language));
        String defaultSource = host.getSharedPreferences("settings", 0).getString("defaultSourceLang", Language.AUTO);
        int defaultSourceIndex = 0;
        for (int i = 0; i < Language.SOURCES.length; i++)
            if (Language.SOURCES[i].equals(defaultSource)) defaultSourceIndex = i;
        choices(page, sourceLabels, defaultSourceIndex, index -> {
            host.getSharedPreferences("settings", 0).edit()
                    .putString("defaultSourceLang", Language.SOURCES[index]).apply();
            Ui.toast(host, tr(R.string.sheet_message_source_language_for_new_books, sourceLabels[index]));
            host.refreshSheet();
        });
        sheetLabel(page, tr(R.string.sheet_label_target_language));
        String defaultTarget = host.getSharedPreferences("settings", 0).getString("defaultTargetLang", Language.VI);
        int defaultTargetIndex = 0;
        for (int i = 0; i < Language.TARGETS.length; i++)
            if (Language.TARGETS[i].equals(defaultTarget)) defaultTargetIndex = i;
        choices(page, targetLabels, defaultTargetIndex, index -> {
            host.getSharedPreferences("settings", 0).edit()
                    .putString("defaultTargetLang", Language.TARGETS[index]).apply();
            Ui.toast(host, tr(R.string.sheet_message_new_books_will_be_translated_into, targetLabels[index]));
            host.refreshSheet();
        });
        finishSheet(page);
    }

    void pageProfile() {
        Library.BookRow book = bundle == null ? null : bundle.book;
        if (book == null) {
            LinearLayout page = sheetPage(tr(R.string.translation_profile), null, null);
            sheetNote(page, tr(R.string.sheet_profile_needs_book));
            page.addView(designButton(tr(R.string.open_library), R.drawable.library, 1, v -> host.show(LIBRARY)));
            finishSheet(page);
            return;
        }
        JSONObject settings = bundle.settings;
        JSONObject style = settings.optJSONObject("style");
        if (style == null) {
            style = new JSONObject();
            try { settings.put("style", style); } catch (JSONException ignored) { }
        }
        final JSONObject savedSettings = settings;
        final JSONObject savedStyle = style;
        final EditText[] draft = new EditText[2];
        final Runnable keepDraft = () -> {
            if (draft[0] == null || draft[1] == null) return;
            try {
                String value = draft[0].getText().toString().trim();
                savedStyle.put("pronouns", value.isEmpty() ? "auto" : value);
                savedStyle.put("note", draft[1].getText().toString().trim());
                savedSettings.put("style", savedStyle);
            } catch (JSONException ignored) { }
        };
        final String[] sourceLabels = {tr(R.string.language_auto), tr(R.string.language_en), tr(R.string.language_ja), tr(R.string.language_zh), tr(R.string.language_ko), tr(R.string.language_vi)};
        final String[] targetLabels = {tr(R.string.language_vi), tr(R.string.language_en), tr(R.string.language_ja), tr(R.string.language_zh), tr(R.string.language_ko)};
        final String[] registerLabels = {tr(R.string.register_natural), tr(R.string.register_formal), tr(R.string.register_casual), tr(R.string.register_lyrical)};
        final String[] registerKeys = {"natural", "formal", "casual", "lyrical"};
        String names = style.optString("names", "keep");
        String register = style.optString("register", "natural");
        String configured = Language.configuredSource(savedSettings);
        String target = Language.target(savedSettings);
        LinearLayout page = sheetPage(tr(R.string.translation_profile), tr(PROFILE_INFO));
        sheetNote(page, tr(R.string.this_book, book.title));

        sheetSection(page, tr(R.string.languages));
        String sourceDisplay = Language.AUTO.equals(configured)
                ? tr(R.string.sheet_message_detect_automatically, languageName(Language.source(savedSettings, bundle.sampleText)))
                : languageName(configured);
        int sourceChoice = 0;
        for (int i = 0; i < Language.SOURCES.length; i++)
            if (Language.SOURCES[i].equals(configured)) sourceChoice = i;
        final int sourceSelected = sourceChoice;
        settingRow(page, R.drawable.languages, tr(R.string.sheet_label_translate_from), sourceDisplay, v -> {
            List<String> items = new ArrayList<>(Arrays.asList(sourceLabels));
            Ui.choose(host, tr(R.string.sheet_label_translate_from), items, sourceSelected, which -> {
                try { savedSettings.put("sourceLang", Language.SOURCES[which]); } catch (JSONException ignored) { }
                keepDraft.run();
                saveBookSettings(book, savedStyle, "sourceLang", Language.SOURCES[which]);
                Ui.toast(host, tr(R.string.sheet_message_source_language_2, sourceLabels[which]));
                host.refreshSheet();
            });
        });
        int targetChoice = 0;
        for (int i = 0; i < Language.TARGETS.length; i++)
            if (Language.TARGETS[i].equals(target)) targetChoice = i;
        final int targetSelected = targetChoice;
        settingRow(page, R.drawable.book_open, tr(R.string.sheet_label_translate_to), languageName(target), v -> {
            List<String> items = new ArrayList<>(Arrays.asList(targetLabels));
            Ui.choose(host, tr(R.string.sheet_label_translate_to), items, targetSelected, which -> {
                try { savedSettings.put("targetLang", Language.TARGETS[which]); } catch (JSONException ignored) { }
                keepDraft.run();
                saveBookSettings(book, savedStyle, "targetLang", Language.TARGETS[which]);
                Ui.toast(host, tr(R.string.sheet_message_translate_to, targetLabels[which]));
                host.refreshSheet();
            });
        });
        if (Language.same(Language.source(savedSettings, bundle.sampleText), target))
            sheetNote(page, tr(SAME_LANGUAGE_NOTE));
        page.addView(designButton(tr(R.string.sheet_label_languages_and_defaults), R.drawable.languages, 3,
                v -> host.openBookSheet("languages", book, SETTINGS_SHEET)));

        sheetSection(page, tr(R.string.sheet_label_writing_style));
        int registerIndex = 0;
        for (int i = 0; i < registerKeys.length; i++)
            if (registerKeys[i].equals(register)) registerIndex = i;
        segmented(page, registerLabels, registerIndex, index -> {
            try {
                savedStyle.put("register", registerKeys[index]);
                savedSettings.put("style", savedStyle);
            } catch (JSONException ignored) { }
            keepDraft.run();
            saveBookStyle(book, savedStyle);
            Ui.toast(host, tr(R.string.sheet_message_writing_style, registerLabels[index]));
            host.refreshSheet();
        });

        LinearLayout preview = Ui.column(host);
        preview.setPadding(Ui.dp(host, 16), Ui.dp(host, 14), Ui.dp(host, 16), Ui.dp(host, 14));
        preview.setBackground(Ui.background(host, Ui.PANEL, 16));
        TextView previewLabel = Ui.text(host, tr(R.string.sheet_label_preview), 12, Ui.PEACH);
        previewLabel.setTypeface(Ui.sans(host, 650));
        preview.addView(previewLabel);
        TextView previewText = Ui.serif(host, bundle.profilePreview, 15.5f, Ui.TEXT);
        previewText.setLineSpacing(0, 1.55f);
        previewText.setPadding(0, Ui.dp(host, 8), 0, 0);
        preview.addView(previewText);
        Ui.add(page, preview, 2);

        settingRow(page, R.drawable.text, tr(R.string.sheet_label_names),
                "localize".equals(names) ? tr(R.string.sheet_label_use_vietnamese_names) : tr(R.string.sheet_label_keep_as_is), v -> {
                    List<String> items = Arrays.asList(tr(R.string.sheet_label_keep_as_is), tr(R.string.sheet_label_use_vietnamese_names));
                    Ui.choose(host, tr(R.string.sheet_label_names), items, "localize".equals(names) ? 1 : 0, which -> {
                        try {
                            savedStyle.put("names", which == 0 ? "keep" : "localize");
                            savedSettings.put("style", savedStyle);
                        } catch (JSONException ignored) { }
                        keepDraft.run();
                        saveBookStyle(book, savedStyle);
                        Ui.toast(host, which == 0 ? tr(R.string.sheet_label_names_kept_as_is) : tr(R.string.sheet_label_vietnamese_names_selected));
                        host.refreshSheet();
                    });
                });

        sheetLabel(page, tr(R.string.sheet_label_forms_of_address));
        String pronounsValue = style.optString("pronouns", "auto");
        if ("auto".equalsIgnoreCase(pronounsValue)) pronounsValue = "";
        EditText pronouns = Ui.field(host, tr(R.string.sheet_label_automatic_from_context), pronounsValue);
        pronouns.setSingleLine(true);
        draft[0] = pronouns;
        page.addView(pronouns);
        sheetLabel(page, tr(R.string.sheet_label_writing_style_note));
        EditText note = Ui.field(host, tr(R.string.sheet_label_e_g_short_sentences_avoid_archaic_words), style.optString("note", ""));
        note.setMinLines(2);
        note.setGravity(Gravity.TOP | Gravity.START);
        draft[1] = note;
        page.addView(note);
        TextView status = Ui.text(host, tr(R.string.sheet_label_saves_automatically), 12, Ui.MUTED);
        status.setPadding(0, Ui.dp(host, 6), 0, 0);
        page.addView(status);
        // Text fields save shortly after typing stops, and on leaving the page.
        final String[] saved = {pronouns.getText().toString().trim() + "\n" + note.getText().toString().trim()};
        final Runnable save = () -> {
            String current = pronouns.getText().toString().trim() + "\n" + note.getText().toString().trim();
            if (current.equals(saved[0])) return;
            saved[0] = current;
            keepDraft.run();
            saveBookStyle(book, savedStyle);
            status.setText(tr(R.string.sheet_label_saved));
        };
        android.text.TextWatcher watcher = new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(android.text.Editable s) {
                host.handler.removeCallbacks(save);
                host.handler.postDelayed(save, 800);
            }
        };
        pronouns.addTextChangedListener(watcher);
        note.addTextChangedListener(watcher);
        View.OnAttachStateChangeListener detachSave = new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { }
            @Override public void onViewDetachedFromWindow(View v) {
                host.handler.removeCallbacks(save);
                save.run();
            }
        };
        pronouns.addOnAttachStateChangeListener(detachSave);
        note.addOnAttachStateChangeListener(detachSave);

        int glossaryCount = bundle.glossaryCount;
        settingRow(page, R.drawable.book_open, tr(R.string.glossary), trCount(R.plurals.entries, glossaryCount),
                v -> host.openBookSheet("glossary", book, SETTINGS_SHEET));
        finishDocked(page, designButton(tr(R.string.done), 0, 1, v -> sheetBack()));
    }

    void pageDictionary(boolean namesOnly) {
        Library.BookRow book = bundle == null ? null : bundle.book;
        long bookId = book == null ? 0 : book.id;
        if (dictionaryScope == 1 && book == null) dictionaryScope = 0;
        long scopeId = dictionaryScope == 0 ? 0 : bookId;
        LinearLayout page = sheetPage(namesOnly ? tr(R.string.name_pronunciation) : tr(R.string.sheet_label_pronunciation_dictionary), tr(PRONUNCIATION_INFO));
        if (book != null) {
            boolean automatic = bundle.settings.optBoolean(AutoForeignNames.SETTING, false);
            settingRow(page, R.drawable.mic, tr(R.string.sheet_label_automatic_foreign_name_pronunciation), automatic ? tr(R.string.on) : tr(R.string.off), v -> {
                Ui.choose(host, tr(R.string.sheet_label_automatic_foreign_name_pronunciation), Arrays.asList(tr(R.string.off), tr(R.string.on)), automatic ? 1 : 0, which -> {
                    saveBookSetting(book, AutoForeignNames.SETTING, which == 1);
                    host.refreshSheet();
                });
            });
            sheetNote(page, tr(R.string.sheet_label_experimental_this_book_turbo_voice));
        }
        String[] scopes = {tr(R.string.sheet_label_all_books), tr(R.string.sheet_label_this_book)};
        sheetLabel(page, tr(R.string.sheet_label_scope));
        choices(page, scopes, dictionaryScope, index -> {
            dictionaryScope = index;
            host.refreshSheet();
        });
        List<Library.Entry> entries = bundle.ownPronunciations;
        if (entries.isEmpty()) {
            sheetNote(page, tr(R.string.sheet_label_no_entries_yet));
        } else {
            for (Library.Entry entry : entries) {
                LinearLayout row = Ui.row(host);
                row.setMinimumHeight(Ui.dp(host, 60));
                row.setPadding(0, Ui.dp(host, 6), 0, Ui.dp(host, 6));
                LinearLayout text = Ui.column(host);
                TextView source = Ui.text(host, entry.source, 15, Ui.TEXT);
                source.setTypeface(Ui.sans(host, 700));
                source.setMaxLines(2);
                text.addView(source);
                text.addView(Ui.text(host, entry.target, 12.5f, Ui.MUTED));
                row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                row.addView(Ui.icon(host, R.drawable.play, tr(R.string.sheet_message_preview, entry.source), Ui.PEACH, 48, v -> {
                    Ui.toast(host, tr(R.string.sheet_label_preparing_preview));
                    p().previewText(entry.target, message ->
                            Ui.toast(host, message == null ? tr(R.string.sheet_label_preview_finished) : message));
                }));
                row.addView(Ui.icon(host, R.drawable.edit, tr(R.string.sheet_message_edit, entry.source), Ui.MUTED, 48,
                        v -> pronunciationForm(scopeId, entry.source, entry.target)));
                row.addView(Ui.icon(host, R.drawable.trash, tr(R.string.sheet_message_delete, entry.source), Ui.RED, 48, v -> {
                    final String delSource = entry.source, delTarget = entry.target;
                    repo().write("deletePronunciation", library -> {
                        library.deletePronunciation(scopeId, delSource);
                        return null;
                    }, failure -> Ui.toast(host, errorText(failure)));
                    p().onPronunciationChanged();
                    host.refreshSheet();
                    Ui.snackbar(host, tr(R.string.sheet_message_pronunciation_for_deleted, delSource), tr(R.string.undo), () -> {
                        repo().write("restorePronunciation", library -> {
                            library.setPronunciation(scopeId, delSource, delTarget);
                            return null;
                        }, failure -> Ui.toast(host, errorText(failure)));
                        p().onPronunciationChanged();
                        host.refreshSheet();
                    });
                }));
                page.addView(row);
                addDivider(page);
            }
        }
        if (dictionaryScope == 1 && book != null) {
            List<Library.Entry> inherited = bundle.globalPronunciations;
            if (!inherited.isEmpty()) {
                sheetLabel(page, tr(R.string.sheet_label_inherited_from_all_books));
                for (Library.Entry entry : inherited) {
                    TextView line = Ui.text(host, entry.source + "  →  " + entry.target, 13, Ui.MUTED);
                    line.setPadding(0, Ui.dp(host, 5), 0, Ui.dp(host, 5));
                    page.addView(line);
                }
            }
        }
        if (namesOnly) {
            sheetLabel(page, tr(R.string.sheet_label_names_in_this_chapter));
            List<String> names = bundle.chapterNames;
            Map<String, String> known = new HashMap<>();
            for (Library.Entry entry : bundle.globalPronunciations) known.put(entry.source, entry.target);
            for (Library.Entry entry : entries) known.put(entry.source, entry.target);
            if (names.isEmpty()) {
                sheetNote(page, tr(R.string.sheet_label_no_names_found));
            } else {
                for (String name : names) {
                    String spokenAs = known.get(Pronunciation.canonicalSource(name));
                    TextView chip = Ui.text(host, spokenAs == null ? name : "✓ " + name + "  →  " + spokenAs,
                            13, spokenAs == null ? Ui.TEXT : Ui.PEACH);
                    chip.setGravity(Gravity.CENTER_VERTICAL);
                    chip.setMinHeight(Ui.dp(host, 48));
                    chip.setPadding(Ui.dp(host, 12), Ui.dp(host, 8), Ui.dp(host, 12), Ui.dp(host, 8));
                    chip.setBackground(Ui.ripple(host, Ui.MINI, 12));
                    chip.setContentDescription(spokenAs == null ? tr(R.string.sheet_message_no_pronunciation, name)
                            : tr(R.string.sheet_message_pronounced, name, spokenAs));
                    chip.setOnClickListener(v -> pronunciationForm(scopeId, name, spokenAs == null ? "" : spokenAs));
                    LinearLayout wrap = Ui.row(host);
                    wrap.addView(chip, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT));
                    page.addView(wrap);
                }
            }
        }
        finishDocked(page, designButton(tr(R.string.sheet_label_add_pronunciation), R.drawable.add, 1, v -> pronunciationForm(scopeId, "", "")));
    }

    void pronunciationForm(long scopeId, String initialSource, String initialSpoken) {
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = Ui.column(host);
        EditText source = Ui.field(host, tr(R.string.sheet_label_name_in_book), initialSource);
        body.addView(source);
        EditText spoken = Ui.field(host, tr(R.string.sheet_label_pronounced_as_e_g_ri_mu_ru), initialSpoken);
        Ui.add(body, spoken, 8);
        LinearLayout actions = Ui.row(host);
        TextView preview = designButton(tr(R.string.sheet_label_preview_2), R.drawable.play, 0, v -> {
            String value = spoken.getText().toString().trim();
            if (value.isEmpty()) value = source.getText().toString().trim();
            if (value.isEmpty()) {
                source.setError(tr(R.string.sheet_label_enter_a_name_first));
                return;
            }
            final String text = value;
            Ui.toast(host, tr(R.string.sheet_label_preparing_preview));
            p().previewText(text, message -> Ui.toast(host, message == null ? tr(R.string.sheet_label_preview_finished) : message));
        });
        LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        actions.addView(preview, previewParams);
        TextView save = designButton(tr(R.string.save), R.drawable.check_circle, 1, v -> {
            String key = source.getText().toString().trim();
            String value = spoken.getText().toString().trim();
            if (key.isEmpty()) {
                source.setError(tr(R.string.sheet_label_enter_a_name_or_displayed_word));
                return;
            }
            if (value.isEmpty()) {
                spoken.setError(tr(R.string.sheet_label_enter_a_pronunciation));
                return;
            }
            if (Pronunciation.canonicalSource(key) == null) {
                source.setError(tr(R.string.sheet_name_invalid));
                return;
            }
            repo().setPronunciation(scopeId, key, value, saved -> {
                if (!alive()) return;
                if (!Boolean.TRUE.equals(saved)) {
                    spoken.setError(tr(R.string.sheet_pronunciation_invalid));
                    return;
                }
                if (ref[0] != null) ref[0].dismiss();
                p().onPronunciationChanged();
                host.refreshSheet();
                Ui.toast(host, tr(scopeId == 0 ? R.string.sheet_saved_pronunciation_all : R.string.sheet_saved_pronunciation_book));
            }, error -> spoken.setError(tr(R.string.sheet_label_could_not_save_pronunciation)));
        });
        LinearLayout.LayoutParams saveParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        saveParams.leftMargin = Ui.dp(host, 8);
        actions.addView(save, saveParams);
        Ui.add(body, actions, 14);
        ref[0] = Ui.formSheet(host, initialSource.isEmpty() ? tr(R.string.sheet_label_add_pronunciation) : tr(R.string.sheet_label_pronunciation), body);
    }


    void pageNarrator() {
        Library.BookRow book = bundle == null ? null : bundle.book;
        String language = book == null ? Language.VI
                : bundle.narrationLanguage;
        LinearLayout page = sheetPage(tr(R.string.sheet_label_choose_voice), null, null);
        if (Language.VI.equals(language)) {
            if (p().voiceList().isEmpty()) {
                sheetLabel(page, tr(R.string.sheet_label_no_vietnamese_voice_installed));
                sheetNote(page, tr(R.string.sheet_label_install_a_vieneu_model_to_hear_vietnamese));
                page.addView(designButton(tr(R.string.sheet_label_manage_voice_models), R.drawable.headphone, 1,
                        v -> host.openBookSheet("models", book, SETTINGS_SHEET)));
                finishSheet(page);
                return;
            }
            String activePackName = bundle.activeModelName;
            TextView heading = Ui.title(host, languageName(language), 20);
            page.addView(heading);
            TextView sub = Ui.text(host, tr(R.string.sheet_message_on_device, activePackName), 12.5f, Ui.MUTED);
            sub.setPadding(0, Ui.dp(host, 4), 0, Ui.dp(host, 10));
            page.addView(sub);
            String picked = narratorPick == null ? p().voiceId() : narratorPick;
            for (Voice voice : p().voiceList()) {
                boolean selected = voice.id.equals(picked);
                boolean inUse = voice.id.equals(p().voiceId());
                boolean previewing = voice.id.equals(previewingVoice);
                LinearLayout row = Ui.row(host);
                row.setMinimumHeight(Ui.dp(host, 64));
                row.setPadding(Ui.dp(host, 2), Ui.dp(host, 8), Ui.dp(host, 2), Ui.dp(host, 8));
                ImageView mark = new ImageView(host);
                mark.setImageResource(selected ? R.drawable.check_circle : R.drawable.mic);
                mark.setColorFilter(selected ? Ui.PEACH : Ui.MUTED);
                LinearLayout.LayoutParams markParams = new LinearLayout.LayoutParams(Ui.dp(host, 20), Ui.dp(host, 20));
                markParams.rightMargin = Ui.dp(host, 12);
                row.addView(mark, markParams);
                LinearLayout text = Ui.column(host);
                TextView name = Ui.text(host, voice.name, 15, selected ? Ui.PEACH : Ui.TEXT);
                name.setTypeface(Ui.sans(host, 700));
                name.setMaxLines(2);
                text.addView(name);
                if (voice.description != null && !voice.description.isEmpty()) {
                    TextView description = Ui.text(host, ReaderFormat.voiceDescription(voice.description), 12.5f, Ui.MUTED);
                    description.setPadding(0, Ui.dp(host, 2), 0, 0);
                    description.setLineSpacing(0, 1.15f);
                    text.addView(description);
                }
                if (previewing || inUse) {
                    TextView state = Ui.text(host, previewing ? tr(R.string.sheet_label_previewing) : tr(R.string.sheet_label_in_use), 12, Ui.PEACH);
                    state.setTypeface(Ui.sans(host, 650));
                    state.setPadding(0, Ui.dp(host, 3), 0, 0);
                    text.addView(state);
                }
                row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                row.addView(Ui.icon(host, previewing ? R.drawable.waveform : R.drawable.play,
                        previewing ? tr(R.string.sheet_message_previewing, voice.name) : tr(R.string.sheet_message_preview_2, voice.name), Ui.PEACH, 48, v -> {
                    if (previewingVoice != null) return;
                    previewingVoice = voice.id;
                    host.refreshSheet();
                    p().previewVoice(voice.id, language, message -> {
                        previewingVoice = null;
                        if ("narrator".equals(sheetId)) host.refreshSheet();
                        if (message != null) Ui.toast(host, message);
                    });
                }));
                row.setBackground(Ui.ripple(host, selected ? Ui.SOFT : Color.TRANSPARENT, 12));
                row.setSelected(selected);
                row.setOnClickListener(v -> {
                    narratorPick = voice.id;
                    host.refreshSheet();
                });
                page.addView(row);
                addDivider(page);
            }
            settingRow(page, R.drawable.headphone, tr(R.string.sheet_label_manage_models), activePackName,
                    v -> host.openBookSheet("models", book, SETTINGS_SHEET));
            boolean changed = picked != null && !picked.equals(p().voiceId());
            if (changed && !packOf(picked).equals(packOf(p().voiceId())))
                sheetNote(page, tr(R.string.sheet_voice_other_model));
            TextView use = changed
                    ? designButton(tr(R.string.sheet_message_use, voiceLabel(picked)), 0, 1, v -> {
                        p().setVoice(picked);
                        Ui.toast(host, tr(R.string.sheet_message_voice_changed_to, voiceLabel(picked)));
                        sheetBack();
                    })
                    : designButton(tr(R.string.done), 0, 1, v -> sheetBack());
            finishDocked(page, use);
            return;
        }
        sheetNote(page, tr(R.string.sheet_label_this_language_uses_an_android_voice));
        sheetLabel(page, tr(R.string.system_voice, languageName(language)));
        LinearLayout row = Ui.row(host);
        row.setMinimumHeight(Ui.dp(host, 64));
        row.setPadding(0, Ui.dp(host, 8), 0, Ui.dp(host, 8));
        ImageView icon = new ImageView(host);
        icon.setImageResource(R.drawable.mic);
        icon.setColorFilter(Ui.PEACH);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(Ui.dp(host, 22), Ui.dp(host, 22));
        iconParams.rightMargin = Ui.dp(host, 12);
        row.addView(icon, iconParams);
        LinearLayout text = Ui.column(host);
        TextView name = Ui.text(host, tr(R.string.system_voice, languageName(language)), 15, Ui.TEXT);
        name.setTypeface(Ui.sans(host, 700));
        name.setMaxLines(2);
        text.addView(name);
        text.addView(Ui.text(host, tr(R.string.sheet_message_system_voice, Language.tag(language)), 12.5f, Ui.MUTED));
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(Ui.icon(host, R.drawable.play, tr(R.string.sheet_label_preview_system_voice), Ui.PEACH, 48, v -> {
            Ui.toast(host, tr(R.string.sheet_label_preparing_preview));
            p().previewVoice("", language, message ->
                    Ui.toast(host, message == null ? tr(R.string.sheet_label_preview_finished) : message));
        }));
        page.addView(row);
        addDivider(page);
        Ui.add(page, designButton(tr(R.string.sheet_open_tts_settings), R.drawable.tune, 0, v -> openTtsSettings()), 10);
        sheetNote(page, tr(R.string.sheet_missing_voice, languageName(language)));
        Ui.add(page, designButton(tr(R.string.sheet_label_change_narration_language), R.drawable.languages, 0,
                v -> host.openBookSheet("languages", book, SETTINGS_SHEET)), 10);
        finishDocked(page, designButton(tr(R.string.done), 0, 1, v -> sheetBack()));
    }

    void openTtsSettings() {
        try {
            host.startActivity(new Intent("com.android.settings.TTS_SETTINGS"));
        } catch (RuntimeException e) {
            Ui.toast(host, tr(R.string.sheet_tts_settings_path));
        }
    }

    void typographySheet() {
        if (host.screen != READER) {
            host.openSheet("reading", READER);
            return;
        }
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = Ui.column(host);
        sheetLabel(body, tr(R.string.sheet_label_font_size));
        body.addView(fontSizeRow(17, null));
        float spacing = host.lineSpacing();
        sheetLabel(body, tr(R.string.sheet_label_line_spacing));
        body.addView(Ui.slider(host, 1.0f, 2.0f, spacing, new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) host.getSharedPreferences("ui", 0).edit().putFloat("spacing", 1.0f + progress * 0.01f).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                host.invalidateReaderContent();
            }
        }));
        sheetLabel(body, tr(R.string.sheet_label_theme));
        segmented(body, new String[]{tr(R.string.theme_dark), tr(R.string.theme_black), tr(R.string.theme_light), tr(R.string.theme_paper)}, Ui.theme(host), which -> {
            host.getSharedPreferences("ui", 0).edit().putInt("theme", which).apply();
            if (ref[0] != null) ref[0].dismiss();
            host.show(READER);
            typographySheet();
        });
        TextView more = designButton(tr(R.string.sheet_label_more_options), 0, 3, v -> {
            if (ref[0] != null) ref[0].dismiss();
            host.openSheet("reading", READER);
        });
        LinearLayout.LayoutParams moreParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        moreParams.topMargin = Ui.dp(host, 10);
        body.addView(more, moreParams);
        ref[0] = Ui.overlaySheet(host, tr(R.string.sheet_label_text_and_appearance), body);
    }

    LinearLayout fontSizeRow(int labelSize, TextView preview) {
        final float[] font = {host.readingSize()};
        TextView sizeLabel = Ui.title(host, Math.round(font[0]) + " px", labelSize);
        sizeLabel.setGravity(Gravity.CENTER);
        TextView smaller = designButton("A−", 0, 0, null);
        TextView larger = designButton("A+", 0, 0, null);
        smaller.setContentDescription(tr(R.string.sheet_label_smaller_text));
        larger.setContentDescription(tr(R.string.sheet_label_larger_text));
        View.OnClickListener resize = v -> {
            float next = Math.max(14f, Math.min(30f, Math.round(font[0]) + (v == larger ? 1f : -1f)));
            if (next == font[0]) return;
            font[0] = next;
            sizeLabel.setText(Math.round(next) + " px");
            if (preview != null) preview.setTextSize(next);
            host.getSharedPreferences("ui", 0).edit().putFloat("font", next).apply();
            host.invalidateReaderContent();
        };
        smaller.setOnClickListener(resize);
        larger.setOnClickListener(resize);
        LinearLayout row = Ui.row(host);
        row.addView(smaller, new LinearLayout.LayoutParams(Ui.dp(host, 64), Ui.dp(host, 48)));
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        labelParams.leftMargin = Ui.dp(host, 8);
        labelParams.rightMargin = Ui.dp(host, 8);
        row.addView(sizeLabel, labelParams);
        row.addView(larger, new LinearLayout.LayoutParams(Ui.dp(host, 64), Ui.dp(host, 48)));
        return row;
    }

    void pageReading() {
        int theme = Ui.theme(host);
        float font = host.readingSize();
        float spacing = host.lineSpacing();
        LinearLayout page = sheetPage(tr(R.string.sheet_label_text_and_appearance), null, null);

        LinearLayout preview = Ui.column(host);
        preview.setPadding(Ui.dp(host, 16), Ui.dp(host, 14), Ui.dp(host, 16), Ui.dp(host, 14));
        preview.setBackground(Ui.outlined(host, Ui.themeBackground(host), Ui.LINE, 16));
        TextView previewText = Ui.text(host, bundle.readingPreview, font, Ui.themeText(host));
        previewText.setTypeface(Ui.serifTypeface(host, 500));
        previewText.setLineSpacing(0, spacing);
        previewText.setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE);
        preview.addView(previewText);
        Ui.add(page, preview, 4);

        sheetLabel(page, tr(R.string.sheet_label_font_size));
        Ui.add(page, fontSizeRow(18, previewText), 4);

        sheetLabel(page, tr(R.string.sheet_label_line_spacing));
        final TextView spacingLabel = Ui.title(host,
                String.format(Strings.locale(), "%.2f", spacing), 17);
        spacingLabel.setPadding(0, 0, 0, Ui.dp(host, 2));
        page.addView(spacingLabel);
        SeekBar spacingBar = Ui.slider(host, 1.0f, 2.0f, spacing, new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float value = 1.0f + progress * 0.01f;
                spacingLabel.setText(String.format(Strings.locale(), "%.2f", value));
                previewText.setLineSpacing(0, value);
                host.getSharedPreferences("ui", 0).edit().putFloat("spacing", value).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                host.invalidateReaderContent();
            }
        });
        page.addView(spacingBar);

        sheetLabel(page, tr(R.string.sheet_label_theme));
        settingRow(page, R.drawable.moon, tr(R.string.sheet_label_theme), themeLabel(theme), v -> {
            List<String> labels = Arrays.asList(tr(R.string.theme_dark), tr(R.string.theme_black), tr(R.string.theme_light), tr(R.string.theme_paper));
            Ui.choose(host, tr(R.string.sheet_label_theme), labels, theme, which -> {
                host.getSharedPreferences("ui", 0).edit().putInt("theme", which).apply();
                host.invalidateReaderContent();
                Ui.toast(host, tr(R.string.sheet_message_theme_saved, themeLabel(which)));
                host.refreshSheet();
            });
        });
        addAutoFollowSetting(page);
        String closeLabel = sheetReturn == READER ? tr(R.string.sheet_label_view_reader) : tr(R.string.done);
        finishDocked(page, designButton(closeLabel, 0, 1, v -> sheetBack()));
    }

    void pageApi() {
        LinearLayout page = sheetPage("Gemini API", tr(R.string.sheet_api_info));
        boolean configured = p().gemini() != null && p().gemini().configured();
        sheetNote(page, configured ? tr(R.string.sheet_label_key_saved_encrypted_on_this_device) : tr(R.string.sheet_label_a_gemini_key_is_needed_to_translate));
        sheetLabel(page, tr(R.string.sheet_label_api_key));
        EditText field = Ui.field(host, tr(R.string.sheet_label_paste_gemini_api_key), "");
        field.setSingleLine(true);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setSaveEnabled(false);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        page.addView(field);
        TextView status = Ui.text(host, "", 12.5f, Ui.RED);
        page.addView(status);
        TextView save = designButton(configured ? tr(R.string.sheet_label_replace_key) : tr(R.string.sheet_label_save_key), R.drawable.key, 1, v -> {
            String value = field.getText().toString().trim();
            if (value.isEmpty()) {
                field.setError(tr(R.string.sheet_label_paste_the_key_first));
                status.setText(tr(R.string.sheet_label_no_key_entered));
                return;
            }
            final Gemini gemini = p() == null ? null : p().gemini();
            if (gemini == null) return;
            repo().write("saveApiKey", lib -> {
                gemini.save(value);
                return null;
            }, saved -> {
                if (!alive()) return;
                field.setText("");
                Ui.toast(host, tr(R.string.sheet_label_key_saved));
                host.refreshSheet();
            }, failure -> status.setText(errorText(failure)));
        });
        Ui.add(page, save, 12);
        if (configured) {
            Ui.add(page, designButton(tr(R.string.sheet_label_delete_key), R.drawable.trash, 2, v ->
                    Ui.confirm(host, tr(R.string.sheet_label_delete_gemini_key), tr(R.string.sheet_delete_key_message),
                            tr(R.string.sheet_label_delete_key), true, () -> {
                                final Gemini gemini = p() == null ? null : p().gemini();
                                if (gemini == null) return;
                                repo().write("clearApiKey", lib -> {
                                    gemini.save("");
                                    return null;
                                }, cleared -> {
                                    if (!alive()) return;
                                    Ui.toast(host, tr(R.string.sheet_label_gemini_key_deleted));
                                    host.refreshSheet();
                                }, failure -> Ui.toast(host, errorText(failure)));
                            })), 8);
        }
        finishSheet(page);
    }

    void pageBudget() {
        double budget = bundle == null ? 0 : bundle.budget;
        double spent = bundle == null ? 0 : bundle.spent;
        Library.UsageRow usage = bundle == null || bundle.usage == null ? new Library.UsageRow() : bundle.usage;
        int cached = bundle == null ? 0 : bundle.cachedRequests;
        LinearLayout page = sheetPage(tr(R.string.cost_and_budget), tr(R.string.sheet_budget_info,
                trCount(R.plurals.sheet_input_tokens, usage.inputTokens),
                trCount(R.plurals.sheet_output_tokens, usage.outputTokens),
                trCount(R.plurals.sheet_thinking_tokens, usage.thinkingTokens),
                trCount(R.plurals.sheet_cached_tokens, usage.cachedTokens),
                trCount(R.plurals.sheet_cache_hits, cached)));
        sheetSection(page, tr(R.string.sheet_label_translations_this_month));
        TextView spentLabel = Ui.title(host, budget > 0 ? Ui.money(spent) + " / " + Ui.money(budget)
                : tr(R.string.sheet_spent, Ui.money(spent)), 24);
        page.addView(spentLabel);
        sheetSection(page, tr(R.string.sheet_label_monthly_budget));
        if (!Double.isFinite(budget)) {
            sheetNote(page, tr(R.string.sheet_budget_stored_invalid));
        } else {
            sheetNote(page, tr(R.string.sheet_label_usd_per_month_0_unlimited));
        }
        EditText field = Ui.field(host, tr(R.string.sheet_label_budget_in_usd_0_unlimited), BudgetInput.format(budget));
        field.setSingleLine(true);
        // Present a decimal keypad without letting the number key listener silently strip
        // pasted characters before the full input can be validated.
        field.setRawInputType(android.text.InputType.TYPE_CLASS_NUMBER
                | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        page.addView(field);
        TextView error = Ui.text(host, "", 12.5f, Ui.RED);
        page.addView(error);
        Ui.add(page, designButton(tr(R.string.sheet_label_save_budget), R.drawable.check_circle, 1, v -> {
            try {
                double value = BudgetInput.parse(field.getText().toString());
                final Translator translator = p() == null ? null : p().translator();
                if (translator == null) return;
                repo().write("saveBudget", lib -> {
                    translator.budget(value);
                    return null;
                }, saved -> {
                    if (!alive()) return;
                    Ui.toast(host, value == 0 ? tr(R.string.sheet_label_budget_set_to_unlimited)
                            : tr(R.string.sheet_message_budget_saved, Ui.money(value)));
                    host.refreshSheet();
                }, failure -> error.setText(tr(R.string.sheet_label_could_not_save_budget)));
            } catch (NumberFormatException e) {
                field.setError(tr(R.string.sheet_label_invalid_number));
                error.setText(tr(R.string.sheet_budget_format));
            }
        }), 10);
        finishSheet(page);
    }

    void pageGlossary() {
        Library.BookRow book = bundle == null ? null : bundle.book;
        if (book == null) {
            LinearLayout page = sheetPage(tr(R.string.glossary), null, null);
            sheetNote(page, tr(R.string.sheet_glossary_needs_book));
            page.addView(designButton(tr(R.string.open_library), R.drawable.library, 1, v -> host.show(LIBRARY)));
            finishSheet(page);
            return;
        }
        LinearLayout page = sheetPage(tr(R.string.glossary), tr(R.string.sheet_glossary_info));
        sheetNote(page, tr(R.string.this_book, book.title));
        List<Library.Entry> entries = bundle.glossary;
        sheetLabel(page, trCount(R.plurals.sheet_book_terms, entries.size()));
        if (entries.isEmpty()) sheetNote(page, tr(R.string.sheet_label_no_terms_yet));
        for (Library.Entry entry : entries) {
            LinearLayout row = Ui.row(host);
            row.setMinimumHeight(Ui.dp(host, 60));
            row.setPadding(0, Ui.dp(host, 6), 0, Ui.dp(host, 6));
            LinearLayout text = Ui.column(host);
            TextView source = Ui.text(host, entry.source, 15, Ui.TEXT);
            source.setTypeface(Ui.sans(host, 700));
            source.setMaxLines(2);
            text.addView(source);
            TextView target = Ui.text(host, "→ " + entry.target, 12.5f, Ui.MUTED);
            target.setLineSpacing(0, 1.15f);
            text.addView(target);
            row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            row.addView(Ui.icon(host, R.drawable.edit, tr(R.string.sheet_message_edit, entry.source), Ui.MUTED, 48, v -> {
                glossarySource = entry.source;
                glossaryTarget = entry.target;
                host.refreshSheet();
            }));
            row.addView(Ui.icon(host, R.drawable.trash, tr(R.string.sheet_message_delete, entry.source), Ui.RED, 48, v -> {
                repo().write("deleteGlossary", library -> {
                    library.deleteGlossary(book.id, entry.source);
                    return null;
                }, failure -> Ui.toast(host, errorText(failure)));
                glossarySource = "";
                glossaryTarget = "";
                Ui.toast(host, tr(R.string.sheet_label_term_deleted));
                host.refreshSheet();
            }));
            page.addView(row);
            addDivider(page);
        }
        sheetLabel(page, tr(R.string.sheet_label_add_or_edit_term));
        EditText source = Ui.field(host, tr(R.string.sheet_label_original_term), glossarySource);
        page.addView(source);
        EditText target = Ui.field(host, tr(R.string.sheet_label_translate_as), glossaryTarget);
        page.addView(target);
        TextView error = Ui.text(host, "", 12.5f, Ui.RED);
        page.addView(error);
        Ui.add(page, designButton(tr(R.string.sheet_label_save_term), R.drawable.check_circle, 1, v -> {
            String key = source.getText().toString().trim();
            String value = target.getText().toString().trim();
            if (key.isEmpty()) { source.setError(tr(R.string.sheet_label_enter_the_original_term)); return; }
            if (value.isEmpty()) { target.setError(tr(R.string.sheet_label_enter_a_translation)); return; }
            repo().write("setGlossary", library -> {
                library.setGlossary(book.id, key, value);
                return null;
            }, failure -> Ui.toast(host, errorText(failure)));
            glossarySource = key;
            glossaryTarget = value;
            Ui.toast(host, tr(R.string.sheet_label_term_saved));
            host.refreshSheet();
        }), 10);
        finishSheet(page);
    }

    void pageDownloads() {
        boolean wifi = host.getSharedPreferences("settings", 0).getBoolean("downloadWifi", true);
        boolean charging = host.getSharedPreferences("settings", 0).getBoolean("downloadCharging", false);
        LinearLayout page = sheetPage(tr(R.string.offline_downloads), tr(R.string.sheet_downloads_info));
        sheetSection(page, tr(R.string.sheet_label_network));
        page.addView(switchRow(tr(R.string.wifi_only), wifi,
                value -> host.getSharedPreferences("settings", 0)
                        .edit().putBoolean("downloadWifi", value).apply()));
        page.addView(switchRow(tr(R.string.sheet_label_only_create_audio_while_charging), charging,
                value -> host.getSharedPreferences("settings", 0)
                        .edit().putBoolean("downloadCharging", value).apply()));
        sheetSection(page, tr(R.string.sheet_label_offline_library));
        long bytes = 0;
        if (bundle != null) for (Long size : bundle.bookSizes.values()) if (size != null) bytes += size;
        int count = bundle == null ? 0 : bundle.books.size();
        sheetNote(page, trCount(R.plurals.sheet_downloaded_books, count, Ui.size(bytes)));
        Ui.add(page, designButton(tr(R.string.sheet_label_create_download), R.drawable.download, 1,
                v -> host.openSheet("newdownload", SETTINGS_SHEET)), 6);
        Ui.add(page, designButton(tr(R.string.sheet_label_open_download_queue), R.drawable.download, 0,
                v -> host.show(DOWNLOADS)), 8);
        finishSheet(page);
    }

    void pageNewDownload() {
        List<Library.BookRow> books = bundle == null ? Collections.emptyList() : bundle.books;
        if (books.isEmpty()) {
            LinearLayout page = sheetPage(tr(R.string.sheet_label_create_download_2), null, null);
            sheetNote(page, tr(R.string.sheet_download_needs_book));
            page.addView(designButton(tr(R.string.open_library), R.drawable.library, 1, v -> host.show(LIBRARY)));
            finishSheet(page);
            return;
        }
        int start = 0;
        for (int i = 0; i < books.size(); i++) if (books.get(i).id == downloadBook) start = i;
        final int initialStart = start;
        LinearLayout page = sheetPage(tr(R.string.sheet_label_create_download_2), null, null);
        sheetLabel(page, tr(R.string.sheet_label_book));
        Spinner bookSpinner = new Spinner(host);
        List<String> names = new ArrayList<>();
        for (Library.BookRow book : books) names.add(book.title);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(host,
                android.R.layout.simple_spinner_item, names) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                TextView view = convertView instanceof TextView ? (TextView) convertView
                        : Ui.text(host, "", 15, Ui.TEXT);
                view.setText(names.get(position));
                view.setTypeface(Ui.sans(host, 560));
                view.setTextColor(Ui.TEXT);
                view.setBackgroundColor(Ui.PANEL);
                view.setMaxLines(2);
                view.setSingleLine(false);
                view.setPadding(Ui.dp(host, 14), Ui.dp(host, 10),
                        Ui.dp(host, 14), Ui.dp(host, 10));
                view.setMinHeight(Ui.dp(host, 48));
                return view;
            }
            @Override public View getDropDownView(int position, View convertView, ViewGroup parent) {
                TextView view = convertView instanceof TextView ? (TextView) convertView
                        : Ui.text(host, "", 15, Ui.TEXT);
                view.setText(names.get(position));
                view.setTypeface(Ui.sans(host, 540));
                view.setPadding(Ui.dp(host, 14), Ui.dp(host, 12),
                        Ui.dp(host, 14), Ui.dp(host, 12));
                view.setMinHeight(Ui.dp(host, 48));
                view.setBackgroundColor(Ui.PANEL);
                view.setTextColor(Ui.TEXT);
                return view;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        bookSpinner.setAdapter(adapter);
        bookSpinner.setSelection(initialStart, false);
        bookSpinner.setBackground(Ui.outlined(host, Ui.PANEL, Ui.LINE, 12));
        bookSpinner.setPadding(Ui.dp(host, 4), 0, Ui.dp(host, 4), 0);
        page.addView(bookSpinner, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        sheetLabel(page, tr(R.string.sheet_label_content));
        String[] levelLabels = {tr(R.string.sheet_label_original), tr(R.string.sheet_label_translation), tr(R.string.sheet_label_audiobook_with_audio)};
        String[] levels = {Downloads.ORIGINAL, Downloads.TRANSLATED, Downloads.AUDIOBOOK};
        final int[] chosenLevel = {downloadLevel};
        final int[] chosenScope = {bundle == null ? downloadScope : bundle.scopeIndex};
        choiceRows(page, levelLabels, chosenLevel[0], index -> {
            downloadLevel = index;
            host.refreshSheet();
        });

        JSONObject settings = bundle == null ? new JSONObject() : bundle.settings;
        sheetLabel(page, tr(R.string.sheet_label_scope));
        String[] scopeLabels = {tr(R.string.sheet_label_this_chapter), trCount(R.plurals.sheet_next_chapters, 3),
                trCount(R.plurals.sheet_next_chapters, 5), trCount(R.plurals.sheet_next_chapters, 10),
                tr(R.string.sheet_label_whole_book)};
        boolean[] scopeEnabled = bundle == null ? new boolean[]{true, true, true, true, true} : bundle.planScopeEnabled;
        choices(page, scopeLabels, chosenScope[0], scopeEnabled, index -> {
            downloadScope = index;
            host.refreshSheet();
        });

        String target = Language.target(settings);
        String source = Language.source(settings, bundle == null ? "" : bundle.sampleText);
        boolean same = Language.same(source, target);
        if (!same)
            sheetNote(page, tr(R.string.sheet_message_translate, languageName(source), languageName(target)));
        else
            sheetNote(page, tr(R.string.sheet_already_in_language, languageName(target)));

        sheetLabel(page, tr(R.string.sheet_label_network));
        final LinearLayout wifiRow = switchRow(tr(R.string.wifi_only), downloadWifi,
                value -> downloadWifi = value);
        page.addView(wifiRow);
        final LinearLayout chargingRow = switchRow(tr(R.string.sheet_label_only_create_audio_while_charging), downloadCharging,
                value -> downloadCharging = value);
        if (chosenLevel[0] == 2) {
            page.addView(chargingRow);
            sheetNote(page, tr(R.string.sheet_charging_note));
        }
        TextView estimate = Ui.text(host, "", 13, Ui.PEACH);
        estimate.setPadding(0, Ui.dp(host, 8), 0, 0);
        page.addView(estimate);
        TextView error = Ui.text(host, "", 12.5f, Ui.RED);
        page.addView(error);
        estimate.setText(bundle == null ? "" : bundle.planEstimate);
        Ui.add(page, designButton(tr(R.string.sheet_label_start_download), R.drawable.download, 1, v -> {
            Library.BookRow book = bundle == null ? null : bundle.book;
            if (book == null) return;
            String level = levels[chosenLevel[0]];
            boolean sameBook = bundle != null && bundle.planSame;
            boolean needsKey = !Downloads.ORIGINAL.equals(level) && !sameBook;
            if (needsKey && (p().gemini() == null || !p().gemini().configured())) {
                error.setText(tr(R.string.gemini_key_needed));
                return;
            }
            downloadLevel = chosenLevel[0];
            downloadScope = chosenScope[0];
            downloadWifi = switchChecked(wifiRow);
            if (chosenLevel[0] == 2) downloadCharging = switchChecked(chargingRow);
            final boolean wifi = downloadWifi, charging = downloadCharging;
            final long bookId = book.id;
            final String scope = scopeValue(chosenScope[0]);
            host.getSharedPreferences("settings", 0).edit()
                    .putBoolean("downloadWifi", downloadWifi)
                    .putBoolean("downloadCharging", downloadCharging).apply();
            repo().write("startDownload", lib -> {
                Downloads.start(host, lib, bookId, level, scope, wifi, chosenLevel[0] == 2 && charging);
                return null;
            }, started -> {
                if (!alive()) return;
                host.show(DOWNLOADS);
                Ui.toast(host, tr(R.string.queued_download));
            }, failure -> Ui.toast(host, errorText(failure)));
        }), 12);
        bookSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view,
                                                int position, long id) {
                if (position < 0 || position >= books.size()) return;
                boolean changed = downloadBook != books.get(position).id;
                downloadBook = books.get(position).id;
                // Scope limits depend on the book's remaining chapters.
                if (changed) host.refreshSheet();
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });
        finishSheet(page);
    }

    void pageModels() {
        LinearLayout page = sheetPage(tr(R.string.voice_models), tr(R.string.sheet_models_info));
        final LinearLayout body = Ui.column(host);
        page.addView(body);
        body.addView(Ui.text(host, tr(R.string.sheet_label_loading_models), 14, Ui.MUTED));
        finishSheet(page);
        final Playback bound = p();
        if (bound == null) return;
        repo().read("models", lib -> {
            ModelPageData data = new ModelPageData();
            try {
                data.installed = bound.models().installed();
            } catch (RuntimeException e) {
                data.installed = Collections.emptyList();
            }
            try {
                data.catalog = bound.models().catalog();
            } catch (IOException e) {
                data.catalog = Collections.emptyList();
                data.catalogError = ErrorCodes.message(e);
            }
            try {
                data.activePack = bound.models().enginePack(bound.voiceId());
            } catch (Exception ignored) { }
            if (data.activePack != null) {
                try { data.disk = bound.models().sizeOnDisk(data.activePack.id); } catch (Exception ignored) { }
            }
            return data;
        }, data -> {
            final List<ModelStore.Pack> result = data.installed;
            final List<ModelStore.Pack> available = data.catalog;
            final String catalogError = data.catalogError;
            final ModelStore.Pack activePack = data.activePack;
                if (host.screen != SETTINGS_SHEET || !"models".equals(sheetId)) return;
                body.removeAllViews();
                if (activePack == null) {
                    sheetNote(body, tr(R.string.sheet_label_no_vietnamese_model_is_in_use));
                } else {
                    LinearLayout heading = Ui.row(host);
                    TextView name = Ui.title(host, activePack.name, 20);
                    name.setMaxLines(2);
                    heading.addView(name, new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                    heading.addView(badge(tr(R.string.sheet_label_in_use), 0xffbcdfc9, 0xff233830));
                    body.addView(heading);
                    long disk = data.disk;
                    TextView summary = Ui.text(host, packKind(activePack.kind) + " · "
                            + Ui.size(disk > 0 ? disk : activePack.sizeBytes), 12.5f, Ui.MUTED);
                    summary.setPadding(0, Ui.dp(host, 4), 0, Ui.dp(host, 4));
                    body.addView(summary);
                    settingRow(body, R.drawable.info, tr(R.string.sheet_model_details), "", v -> modelDetails(activePack));
                    settingRow(body, R.drawable.mic, tr(R.string.sheet_label_choose_voice), voiceLabel(bound.voiceId()),
                            v -> host.openBookSheet("narrator", sheetBook(), SETTINGS_SHEET));
                }
                sheetSection(body, tr(R.string.sheet_label_installed));
                if (result.isEmpty()) {
                    sheetNote(body, tr(R.string.sheet_label_no_models_installed));
                } else {
                    for (ModelStore.Pack pack : result) {
                        boolean isActive = activePack != null && activePack.id.equals(pack.id)
                                && activePack.version.equals(pack.version);
                        LinearLayout card = Ui.column(host);
                        card.setPadding(0, Ui.dp(host, 10), 0, Ui.dp(host, 10));
                        LinearLayout titleRow = Ui.row(host);
                        TextView name = Ui.text(host, pack.name, 15, Ui.TEXT);
                        name.setTypeface(Ui.sans(host, 700));
                        name.setMaxLines(2);
                        titleRow.addView(name, new LinearLayout.LayoutParams(0,
                                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                        if (isActive) titleRow.addView(badge(tr(R.string.sheet_label_in_use), 0xffbcdfc9, 0xff233830));
                        card.addView(titleRow);
                        ModelStore.Pack update = null;
                        for (ModelStore.Pack candidate : available)
                            if (candidate.updatable && candidate.id.equals(pack.id)) update = candidate;
                        if (update != null) titleRow.addView(badge(tr(R.string.sheet_label_update_available), Ui.PEACH, Ui.SOFT));
                        TextView meta = Ui.text(host, packKind(pack.kind) + " · "
                                + Ui.size(pack.sizeBytes)
                                + (pack.thirdParty ? " · " + tr(R.string.sheet_label_third_party_pack) : ""), 12, Ui.MUTED);
                        meta.setPadding(0, Ui.dp(host, 3), 0, 0);
                        card.addView(meta);
                        card.setBackground(Ui.ripple(host, Color.TRANSPARENT, 12));
                        final ModelStore.Pack newer = update;
                        card.setOnClickListener(v -> modelMenu(pack, newer));
                        card.setContentDescription(tr(isActive
                                ? (newer != null ? R.string.sheet_model_active_update : R.string.sheet_model_active)
                                : (newer != null ? R.string.sheet_model_update : R.string.sheet_model_plain), pack.name));
                        body.addView(card);
                        addDivider(body);
                    }
                }
                List<ModelStore.Pack> installable = new ArrayList<>();
                for (ModelStore.Pack pack : available) if (!pack.installed) installable.add(pack);
                sheetSection(body, tr(R.string.sheet_label_available_to_install));
                if (catalogError != null) sheetNote(body, tr(R.string.sheet_message_could_not_load_catalog, catalogError));
                else if (installable.isEmpty()) sheetNote(body, tr(R.string.sheet_label_all_models_in_the_catalog_are_installed));
                for (ModelStore.Pack pack : installable) {
                    LinearLayout row = Ui.row(host);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(0, Ui.dp(host, 8), 0, Ui.dp(host, 8));
                    LinearLayout text = Ui.column(host);
                    TextView name = Ui.text(host, pack.name, 15, Ui.TEXT);
                    name.setTypeface(Ui.sans(host, 700));
                    name.setMaxLines(2);
                    text.addView(name);
                    TextView meta = Ui.text(host, packKind(pack.kind) + " · " + Ui.size(pack.sizeBytes),
                            12, Ui.MUTED);
                    meta.setPadding(0, Ui.dp(host, 3), 0, 0);
                    text.addView(meta);
                    row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                    TextView install = designButton(tr(R.string.sheet_label_install), R.drawable.download, 0,
                            v -> Models.install(host, bound, pack));
                    install.setContentDescription(tr(R.string.sheet_message_install, pack.name));
                    row.addView(install);
                    body.addView(row);
                    addDivider(body);
                }
                sheetSection(body, tr(R.string.sheet_label_import_manually));
                settingRow(body, R.drawable.folder, tr(R.string.sheet_label_import_model_from_zip), "", v -> {
                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                    intent.putExtra(Intent.EXTRA_MIME_TYPES,
                            new String[]{"application/zip", "application/octet-stream"});
                    host.startActivityForResult(intent, REQUEST_MODEL_ZIP);
                });
                settingRow(body, R.drawable.download, tr(R.string.sheet_label_import_from_link), "", v -> Models.addFromLink(host, p()));
            });
    }

    private static final class ModelPageData {
        List<ModelStore.Pack> installed = Collections.emptyList();
        List<ModelStore.Pack> catalog = Collections.emptyList();
        String catalogError;
        ModelStore.Pack activePack;
        long disk;
    }

    void modelMenu(ModelStore.Pack pack, ModelStore.Pack update) {
        List<Integer> items = new ArrayList<>(List.of(R.string.sheet_model_details));
        if (update != null) items.add(R.string.sheet_update);
        items.add(R.string.remove_model);
        List<String> labels = new ArrayList<>();
        for (int item : items) labels.add(tr(item));
        Ui.choose(host, pack.name, labels, which -> {
            switch (items.get(which)) {
                case R.string.sheet_model_details: modelDetails(pack); break;
                case R.string.sheet_update: Models.install(host, p(), update); break;
                default: Models.confirmRemove(host, p(), pack); break;
            }
        });
    }

    void modelDetails(final ModelStore.Pack pack) {
        final Playback pb = p();
        if (pb == null || repo() == null) return;
        repo().read("modelDetails", lib -> {
            try {
                return pb.models().sizeOnDisk(pack.id);
            } catch (Exception e) {
                return 0L;
            }
        }, disk -> {
            if (!alive()) return;
            showModelDetails(pack, disk);
        });
    }

    private void showModelDetails(ModelStore.Pack pack, long disk) {
        LinearLayout body = Ui.dialogBody(host);
        if (pack.description != null && !pack.description.isEmpty() && !pack.description.equals(pack.name))
            kvBlock(body, tr(R.string.sheet_label_description), pack.description);
        kvBlock(body, tr(R.string.sheet_model_id), pack.id);
        kvBlock(body, tr(R.string.sheet_label_version), pack.version);
        kvBlock(body, tr(R.string.sheet_label_kind), packKind(pack.kind) + " · " + pack.engine + " · " + pack.arch);
        if (pack.thirdParty) kvBlock(body, tr(R.string.sheet_label_source), tr(R.string.sheet_label_third_party_pack));
        kvBlock(body, tr(R.string.sheet_label_on_device_storage), Ui.size(disk > 0 ? disk : pack.sizeBytes));
        if ("engine".equals(pack.kind)) {
            int rate = "nano".equals(pack.engine) ? Nano.SAMPLE_RATE : Turbo.SAMPLE_RATE;
            kvBlock(body, tr(R.string.sheet_label_sample_rate), (rate / 1000) + " kHz");
        }
        if (pack.license != null && !pack.license.isEmpty()) kvBlock(body, tr(R.string.sheet_label_license), pack.license);
        if (!pack.requires.isEmpty()) kvBlock(body, tr(R.string.sheet_label_dependencies), TextUtils.join("\n", pack.requires));
        Ui.sheet(host, pack.name, body);
    }

    private void showMissingRestoredBook() {
        bundle = null;
        LinearLayout page = sheetPage(tr(R.string.book_settings), null, null);
        sheetNote(page, tr(R.string.book_missing));
        page.addView(designButton(tr(R.string.open_library), R.drawable.library, 1, v -> host.show(LIBRARY)));
        finishSheet(page);
    }

    void pageBook() {
        Library.BookRow book = bundle == null ? null : bundle.book;
        if (book == null) {
            showMissingRestoredBook();
            return;
        }
        JSONObject settings = bundle.settings;
        final String target = Language.target(settings);
        final String source = Language.source(settings, bundle.sampleText);
        final boolean same = Language.same(source, target);
        LinearLayout page = sheetPage(tr(R.string.book_settings), tr(R.string.done), host::sheetBack);
        TextView bookTitle = Ui.serif(host, book.title, 22, Ui.TEXT);
        bookTitle.setLineSpacing(0, 1.15f);
        page.addView(bookTitle);
        if (book.author != null && !book.author.trim().isEmpty()) {
            TextView author = Ui.text(host, book.author, 12.5f, Ui.MUTED);
            author.setPadding(0, Ui.dp(host, 4), 0, Ui.dp(host, 4));
            page.addView(author);
        }

        sheetSection(page, tr(R.string.languages));
        settingRow(page, R.drawable.languages, tr(R.string.languages),
                languageName(source) + " → " + languageName(target),
                v -> host.openBookSheet("languages", book, SETTINGS_SHEET));
        if (same) sheetNote(page, tr(R.string.sheet_languages_match));

        sheetSection(page, tr(R.string.voice));
        if (Language.VI.equals(target)) {
            if (p().voiceList().isEmpty()) {
                sheetNote(page, tr(R.string.sheet_label_no_vietnamese_voice_installed_2));
                settingRow(page, R.drawable.headphone, tr(R.string.sheet_label_manage_models), tr(R.string.not_installed),
                        v -> host.openBookSheet("models", book, SETTINGS_SHEET));
            } else {
                String chosen = p().bookVoice(settings);
                settingRow(page, R.drawable.mic, tr(R.string.sheet_label_choose_voice_2), voiceLabel(chosen), v -> {
                    if (p().book() != null && p().book().id == book.id)
                        host.openBookSheet("narrator", book, SETTINGS_SHEET);
                    else Ui.toast(host, tr(R.string.sheet_label_open_this_book_to_change_its_voice));
                });
                settingRow(page, R.drawable.headphone, tr(R.string.voice_models), bundle.activeModelName,
                        v -> host.openBookSheet("models", book, SETTINGS_SHEET));
            }
        } else {
            settingRow(page, R.drawable.mic, tr(R.string.voice), "Android TTS",
                    v -> host.openBookSheet("narrator", book, SETTINGS_SHEET));
        }

        sheetSection(page, tr(R.string.reading_mode));
        String[] modes = {tr(R.string.mode_original), languageName(target), tr(R.string.mode_bilingual)};
        int modeIndex = Reading.BILINGUAL.equals(settings.optString("mode", p().mode())) ? 2
                : Reading.ORIGINAL.equals(settings.optString("mode", p().mode())) ? 0 : 1;
        final int initialMode = modeIndex;
        segmented(page, modes, initialMode, index -> {
            String value = index == 0 ? Reading.ORIGINAL : index == 1 ? Reading.VIETNAMESE : Reading.BILINGUAL;
            if (p().book() != null && p().book().id == book.id) p().setMode(value);
            else saveBookSetting(book, "mode", value);
            host.invalidateReaderContent();
            host.refreshSheet();
        });
        if (same && initialMode != 0)
            sheetNote(page, tr(R.string.sheet_original_shown));

        sheetSection(page, tr(R.string.sheet_label_playback_speed));
        float speed = (float) settings.optDouble("speed", p().speed());
        final TextView speedLabel = Ui.text(host, speedText(speed), 14, Ui.PEACH);
        speedLabel.setTypeface(Ui.sans(host, 650));
        page.addView(speedLabel);
        SeekBar speedBar = Ui.slider(host, 0.5f, 2.5f, speed, new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                speedLabel.setText(speedText(0.5f + progress * 0.02f));
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                float value = 0.5f + seekBar.getProgress() * 0.02f;
                if (p().book() != null && p().book().id == book.id) p().setSpeed(value);
                else saveBookSetting(book, "speed", (double) value);
            }
        });
        page.addView(speedBar);

        sheetSection(page, tr(R.string.background_sound));
        JSONArray music = settings.optJSONArray("music");
        int tracks = music == null ? 0 : music.length();
        sheetNote(page, trCount(R.plurals.sheet_music_tracks, tracks));
        page.addView(designButton(tr(R.string.sheet_label_built_in_music), R.drawable.music_note, 0, v -> {
            List<String> values = new ArrayList<>();
            JSONArray existing = settings.optJSONArray("music");
            if (existing != null) for (int i = 0; i < existing.length(); i++) values.add(existing.optString(i));
            chooseBuiltinMusic(values, selected -> {
                JSONArray list = new JSONArray();
                for (String value : selected) list.put(value);
                final long bookId = book.id;
                repo().write("saveMusic", library -> {
                    library.updateSetting(bookId, "music", list);
                    return library.settings(library.book(bookId));
                }, fresh -> {
                    if (!alive()) return;
                    if (p() != null && p().book() != null && p().book().id == bookId)
                        p().setMusic(selected, fresh.optBoolean("musicLoop", true),
                                (float) fresh.optDouble("musicVolume", 0.25));
                    Ui.toast(host, tr(R.string.sheet_label_background_playlist_saved));
                    host.refreshSheet();
                }, failure -> Ui.toast(host, tr(R.string.sheet_settings_not_saved)));
            });
        }));
        page.addView(designButton(tr(R.string.sheet_label_add_music_from_device), R.drawable.music_note, 0, v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("audio/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            host.pendingMusicBook = book.id;
            host.startActivityForResult(intent, REQUEST_BOOK_MUSIC);
        }));
        page.addView(switchRow(tr(R.string.sheet_label_repeat_playlist), settings.optBoolean("musicLoop", true),
                value -> {
                    saveBookSetting(book, "musicLoop", value);
                    if (p().book() != null && p().book().id == book.id) p().setMusicLoop(value);
                }));

        sheetSection(page, tr(R.string.sheet_label_translation_and_pronunciation));
        settingRow(page, R.drawable.edit, tr(R.string.translation_profile), profileSummary(bundle.settings),
                v -> host.openBookSheet("profile", book, SETTINGS_SHEET));
        int glossaryCount = bundle.glossaryCount;
        settingRow(page, R.drawable.book_open, tr(R.string.glossary), trCount(R.plurals.entries, glossaryCount),
                v -> host.openBookSheet("glossary", book, SETTINGS_SHEET));
        int nameCount = bundle.nameCount;
        settingRow(page, R.drawable.mic, tr(R.string.name_pronunciation),
                nameCount == 0 ? tr(R.string.sheet_label_none_yet) : trCount(R.plurals.entries, nameCount),
                v -> host.openBookSheet("names", book, SETTINGS_SHEET));
        finishSheet(page);
    }

    void addBookMusicUris(final long bookId, List<Uri> uris) {
        if (p() == null || repo() == null) return;
        for (Uri uri : uris) host.persist(uri);
        final List<Uri> added = new ArrayList<>(uris);
        repo().write("addBookMusic", lib -> {
            Library.BookRow book = lib.book(bookId);
            if (book == null) return null;
            List<String> values = new ArrayList<>();
            JSONObject updated = lib.settings(book);
            JSONArray existing = updated.optJSONArray("music");
            if (existing != null) for (int i = 0; i < existing.length(); i++) {
                String value = existing.optString(i);
                if (BuiltinMusic.title(Uri.parse(value)) != null) values.add(value);
            }
            for (Uri uri : added) values.add(uri.toString());
            JSONArray playlist = new JSONArray();
            for (String value : values) playlist.put(value);
            lib.updateSetting(bookId, "music", playlist);
            JSONObject fresh = lib.settings(lib.book(bookId));
            return new Object[]{values, fresh};
        }, result -> {
            if (!alive() || result == null) return;
            @SuppressWarnings("unchecked")
            List<String> values = (List<String>) result[0];
            JSONObject fresh = (JSONObject) result[1];
            if (p() != null && p().book() != null && p().book().id == bookId)
                p().setMusic(values, fresh.optBoolean("musicLoop", true),
                        (float) fresh.optDouble("musicVolume", 0.25));
            Ui.toast(host, tr(R.string.sheet_label_background_playlist_saved));
            host.refreshSheet();
        }, failure -> Ui.toast(host, tr(R.string.sheet_settings_not_saved)));
    }

    void aboutDialog() {
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = Ui.dialogBody(host);
        TextView copy = Ui.text(host, tr(R.string.sheet_about_info), 14.5f, Ui.MUTED);
        copy.setLineSpacing(Ui.dp(host, 4), 1.18f);
        body.addView(copy, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView close = Ui.sheetButton(host, tr(R.string.close), 0, Ui.STYLE_PRIMARY,
                v -> { if (ref[0] != null) ref[0].dismiss(); });
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        closeParams.topMargin = Ui.dp(host, 18);
        body.addView(close, closeParams);
        ref[0] = Ui.sheet(host, tr(R.string.sheet_label_about_readit), body);
    }

    void licensesDialog() {
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = Ui.dialogBody(host);
        TextView copy = Ui.text(host, tr(R.string.sheet_licenses_info, BuiltinMusic.credits()), 14, Ui.MUTED);
        copy.setLineSpacing(Ui.dp(host, 4), 1.18f);
        body.addView(copy, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView close = Ui.sheetButton(host, tr(R.string.close), 0, Ui.STYLE_PRIMARY,
                v -> { if (ref[0] != null) ref[0].dismiss(); });
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        closeParams.topMargin = Ui.dp(host, 18);
        body.addView(close, closeParams);
        ref[0] = Ui.sheet(host, tr(R.string.sheet_label_fonts_icons_and_licenses), body);
    }

    void showSoundMix() {
        final Playback pb = p();
        if (pb == null || pb.book() == null || repo() == null) {
            Ui.toast(host, tr(R.string.sheet_label_open_a_book_to_mix_background_sound));
            return;
        }
        final Library.BookRow book = pb.book();
        repo().read("soundMix", lib -> lib.settings(book), settings -> {
            if (!alive() || p() == null || p().book() == null || p().book().id != book.id) return;
            showSoundMixDialog(settings);
        });
    }

    private void showSoundMixDialog(JSONObject settings) {
        if (p() == null || p().book() == null) {
            Ui.toast(host, tr(R.string.sheet_label_open_a_book_to_mix_background_sound));
            return;
        }
        if (soundDialog != null) soundDialog.dismiss();
        List<String> playlist = new ArrayList<>();
        JSONArray array = settings.optJSONArray("music");
        if (array != null) for (int i = 0; i < array.length(); i++) playlist.add(array.optString(i));
        float musicVolume = (float) settings.optDouble("musicVolume", 0.25);
        final boolean[] loop = {settings.optBoolean("musicLoop", true)};

        LinearLayout body = Ui.column(host);

        TextView narrationTitle = Ui.text(host, tr(R.string.voice), 16, Ui.TEXT);
        narrationTitle.setTypeface(Ui.sans(host, 760));
        narrationTitle.setPadding(0, Ui.dp(host, 8), 0, Ui.dp(host, 6));
        body.addView(narrationTitle);
        TextView narrationValue = Ui.text(host, Math.round(p().narrationVolume() * 100) + "%", 14, Ui.TEXT);
        narrationValue.setTypeface(Ui.sans(host, 750));
        narrationValue.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout narration = Ui.row(host);
        narration.setMinimumHeight(Ui.dp(host, 48));
        ImageView mic = new ImageView(host);
        mic.setImageResource(R.drawable.mic);
        mic.setColorFilter(Ui.PEACH);
        narration.addView(mic, new LinearLayout.LayoutParams(Ui.dp(host, 20), Ui.dp(host, 20)));
        SeekBar narrationSlider = Ui.slider(host, 0f, 100f, Math.round(p().narrationVolume() * 100),
                mixerVolumeListener(narrationValue, progress -> {
                    if (p() != null) p().setNarrationVolume(progress / 100f);
                }));
        narrationSlider.setContentDescription(tr(R.string.sheet_label_voice_volume));
        narrationSlider.setMinimumHeight(Ui.dp(host, 48));
        LinearLayout.LayoutParams narrationSliderParams = new LinearLayout.LayoutParams(0, Ui.dp(host, 48), 1);
        narrationSliderParams.leftMargin = Ui.dp(host, 12);
        narrationSliderParams.rightMargin = Ui.dp(host, 12);
        narration.addView(narrationSlider, narrationSliderParams);
        narration.addView(narrationValue, new LinearLayout.LayoutParams(Ui.dp(host, 46),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        body.addView(narration);

        TextView musicTitle = Ui.text(host, tr(R.string.sheet_label_background_music), 16, Ui.TEXT);
        musicTitle.setTypeface(Ui.sans(host, 760));
        musicTitle.setPadding(0, Ui.dp(host, 18), 0, Ui.dp(host, 6));
        body.addView(musicTitle);
        TextView musicValue = Ui.text(host, Math.round(musicVolume * 100) + "%", 14, Ui.TEXT);
        musicValue.setTypeface(Ui.sans(host, 750));
        musicValue.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout musicRow = Ui.row(host);
        musicRow.setMinimumHeight(Ui.dp(host, 48));
        ImageView note = new ImageView(host);
        note.setImageResource(R.drawable.music_note);
        note.setColorFilter(Ui.PEACH);
        musicRow.addView(note, new LinearLayout.LayoutParams(Ui.dp(host, 20), Ui.dp(host, 20)));
        final float[] chosenVolume = {musicVolume};
        SeekBar musicSlider = Ui.slider(host, 0f, 100f, Math.round(musicVolume * 100),
                mixerVolumeListener(musicValue, progress -> {
                    chosenVolume[0] = progress / 100f;
                    if (p() != null) p().setMusicVolume(chosenVolume[0]);
                }));
        musicSlider.setContentDescription(tr(R.string.sheet_label_background_music_volume));
        musicSlider.setMinimumHeight(Ui.dp(host, 48));
        LinearLayout.LayoutParams musicSliderParams = new LinearLayout.LayoutParams(0, Ui.dp(host, 48), 1);
        musicSliderParams.leftMargin = Ui.dp(host, 12);
        musicSliderParams.rightMargin = Ui.dp(host, 12);
        musicRow.addView(musicSlider, musicSliderParams);
        musicRow.addView(musicValue, new LinearLayout.LayoutParams(Ui.dp(host, 46),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        body.addView(musicRow);

        LinearLayout duck = Ui.row(host);
        duck.setMinimumHeight(Ui.dp(host, 56));
        duck.setPadding(0, Ui.dp(host, 8), 0, Ui.dp(host, 4));
        LinearLayout duckText = Ui.column(host);
        TextView duckTitle = Ui.text(host, tr(R.string.sheet_label_lower_music_while_narrating), 15, Ui.TEXT);
        duckTitle.setTypeface(Ui.sans(host, 720));
        duckText.addView(duckTitle);
        TextView duckSub = Ui.text(host, tr(R.string.sheet_label_keep_narration_clearer), 13, Ui.MUTED);
        duckText.addView(duckSub);
        duck.addView(duckText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        MixSwitch duckSwitch = new MixSwitch(host);
        duckSwitch.setLabel(tr(R.string.sheet_label_lower_music_while_narrating));
        duckTitle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        duckSwitch.setChecked(p().musicDucking());
        duckSwitch.listener(value -> {
            if (p() != null) p().setMusicDucking(value);
        });
        duck.addView(duckSwitch, new LinearLayout.LayoutParams(Ui.dp(host, 56), Ui.dp(host, 48)));
        body.addView(duck);
        body.addView(mixDivider());

        LinearLayout soundtrackHead = Ui.row(host);
        soundtrackHead.setGravity(Gravity.CENTER_VERTICAL);
        soundtrackHead.setPadding(0, Ui.dp(host, 4), 0, Ui.dp(host, 2));
        TextView soundtrack = Ui.text(host, tr(R.string.sheet_label_playlist), 16, Ui.TEXT);
        soundtrack.setTypeface(Ui.sans(host, 780));
        soundtrackHead.addView(soundtrack, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView importButton = Ui.text(host, tr(R.string.sheet_label_add_music), 14, Ui.PEACH);
        importButton.setTypeface(Ui.sans(host, 720));
        importButton.setGravity(Gravity.CENTER);
        importButton.setMinHeight(Ui.dp(host, 48));
        importButton.setMinWidth(Ui.dp(host, 48));
        importButton.setPadding(Ui.dp(host, 8), 0, Ui.dp(host, 4), 0);
        importButton.setBackground(Ui.ripple(host, Color.TRANSPARENT, 12));
        importButton.setFocusable(true);
        importButton.setContentDescription(tr(R.string.sheet_label_import_background_audio));
        importButton.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("audio/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            host.startActivityForResult(intent, REQUEST_MUSIC);
        });
        soundtrackHead.addView(importButton);
        body.addView(soundtrackHead);
        body.addView(designButton(tr(R.string.sheet_label_choose_built_in_music), R.drawable.music_note, 0, v ->
                chooseBuiltinMusic(playlist, values -> {
                    if (p() != null) p().setMusic(values, loop[0], chosenVolume[0]);
                    host.handler.postDelayed(host::showSoundMix, 350);
                })));

        if (playlist.isEmpty()) {
            TextView empty = Ui.text(host, tr(R.string.sheet_no_music),
                    13, Ui.MUTED);
            empty.setLineSpacing(0, 1.15f);
            empty.setPadding(0, Ui.dp(host, 8), 0, Ui.dp(host, 12));
            body.addView(empty);
        } else {
            for (int i = 0; i < playlist.size(); i++) {
                final int index = i;
                boolean activeTrack = i == p().currentMusicIndex();
                LinearLayout track = Ui.row(host);
                track.setMinimumHeight(Ui.dp(host, 60));
                track.setPadding(0, Ui.dp(host, 6), 0, Ui.dp(host, 6));
                track.setFocusable(true);
                track.setBackground(Ui.ripple(host, Color.TRANSPARENT, 10));
                ImageView icon = new ImageView(host);
                icon.setImageResource(activeTrack ? R.drawable.waveform : R.drawable.music_note);
                icon.setColorFilter(activeTrack ? Ui.PEACH : Ui.MUTED);
                track.addView(icon, new LinearLayout.LayoutParams(Ui.dp(host, 21), Ui.dp(host, 21)));
                TextView name = Ui.text(host, p().musicTrackName(i), 15, activeTrack ? Ui.PEACH : Ui.TEXT);
                name.setTypeface(Ui.sans(host, 650));
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.END);
                name.setPadding(Ui.dp(host, 12), 0, Ui.dp(host, 8), 0);
                track.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                track.addView(Ui.icon(host, R.drawable.play, tr(R.string.sheet_message_play, p().musicTrackName(i)),
                        activeTrack ? Ui.PEACH : Ui.MUTED, 48, v -> {
                            if (p() != null) p().playMusicTrack(index);
                            host.handler.postDelayed(host::showSoundMix, 300);
                        }));
                track.setContentDescription(tr(R.string.sheet_message_play_touch_and_hold_to_delete, p().musicTrackName(i)));
                track.setOnClickListener(v -> {
                    if (p() != null) p().playMusicTrack(index);
                    host.handler.postDelayed(host::showSoundMix, 300);
                });
                track.setOnLongClickListener(v -> {
                    Ui.confirm(host, tr(R.string.sheet_label_delete_track), p().musicTrackName(index), tr(R.string.delete), true, () -> {
                        List<String> remaining = new ArrayList<>(playlist);
                        remaining.remove(index);
                        p().setMusic(remaining, loop[0], chosenVolume[0]);
                        host.handler.postDelayed(host::showSoundMix, 200);
                    });
                    return true;
                });
                body.addView(track);
                body.addView(mixDivider());
            }
        }

        LinearLayout loopRow = Ui.row(host);
        loopRow.setMinimumHeight(Ui.dp(host, 56));
        loopRow.setPadding(0, Ui.dp(host, 10), 0, 0);
        TextView loopLabel = Ui.text(host, tr(R.string.sheet_label_repeat_playlist_2), 15, Ui.TEXT);
        loopRow.addView(loopLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        MixSwitch loopSwitch = new MixSwitch(host);
        loopSwitch.setLabel(tr(R.string.sheet_label_repeat_playlist_2));
        loopLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        loopSwitch.setChecked(loop[0]);
        loopSwitch.listener(value -> {
            loop[0] = value;
            if (p() != null) p().setMusic(playlist, value, chosenVolume[0]);
        });
        loopRow.addView(loopSwitch, new LinearLayout.LayoutParams(Ui.dp(host, 56), Ui.dp(host, 48)));
        body.addView(loopRow);

        soundDialog = Ui.sheet(host, tr(R.string.sheet_label_sound_mix), body);
    }

    void addMusicUris(List<Uri> uris) {
        final Playback pb = p();
        if (pb == null || pb.book() == null || repo() == null) return;
        final Library.BookRow book = pb.book();
        for (Uri uri : uris) host.persist(uri);
        final List<Uri> added = new ArrayList<>(uris);
        repo().read("musicSettings", lib -> lib.settings(book), settings -> {
            if (!alive() || p() == null || p().book() == null || p().book().id != book.id) return;
            List<String> values = new ArrayList<>();
            JSONArray array = settings.optJSONArray("music");
            if (array != null) for (int i = 0; i < array.length(); i++) values.add(array.optString(i));
            for (Uri uri : added) {
                String value = uri.toString();
                if (!values.contains(value)) values.add(value);
            }
            boolean loop = settings.optBoolean("musicLoop", true);
            float volume = (float) settings.optDouble("musicVolume", 0.25);
            p().setMusic(values, loop, volume);
            host.handler.postDelayed(() -> {
                if (alive() && soundDialog != null && soundDialog.isShowing()) host.showSoundMix();
            }, 350);
        });
    }

    void chooseBuiltinMusic(List<String> playlist, java.util.function.Consumer<List<String>> save) {
        final AlertDialog[] dialog = new AlertDialog[1];
        LinearLayout body = Ui.dialogBody(host);
        boolean[] selected = new boolean[BuiltinMusic.TRACKS.length];
        for (int i = 0; i < BuiltinMusic.TRACKS.length; i++) {
            final int index = i;
            BuiltinMusic.Track track = BuiltinMusic.TRACKS[i];
            selected[i] = playlist.contains(track.uri());
            body.addView(switchRow(track.title + " · " + track.artist, selected[i],
                    value -> selected[index] = value));
        }
        body.addView(Ui.sheetButton(host, tr(R.string.save), 0, Ui.STYLE_PRIMARY, v -> {
            List<String> values = new ArrayList<>(playlist);
            for (int i = 0; i < BuiltinMusic.TRACKS.length; i++) {
                String uri = BuiltinMusic.TRACKS[i].uri();
                if (selected[i] && !values.contains(uri)) values.add(uri);
                else if (!selected[i]) while (values.remove(uri)) { }
            }
            dialog[0].dismiss();
            save.accept(values);
        }));
        dialog[0] = Ui.sheet(host, tr(R.string.sheet_label_built_in_music), body);
    }

    static SeekBar.OnSeekBarChangeListener mixerVolumeListener(TextView label,
                                                                       java.util.function.IntConsumer commit) {
        return new SeekBar.OnSeekBarChangeListener() {
            private boolean dragging;
            private int dragStart;

            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                label.setText(Ui.percent(progress));
                // Keyboard and accessibility actions do not send a touch-stop callback.
                if (fromUser && !dragging) commit.accept(progress);
            }

            @Override public void onStartTrackingTouch(SeekBar bar) {
                dragging = true;
                dragStart = bar.getProgress();
            }

            @Override public void onStopTrackingTouch(SeekBar bar) {
                dragging = false;
                if (bar.getProgress() != dragStart) commit.accept(bar.getProgress());
            }
        };
    }
}
