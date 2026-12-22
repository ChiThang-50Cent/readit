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
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Sheet host and settings pages (book settings, narrator, languages, models, downloads). */
final class Sheets extends ScreenBase {
    private ReaderRepository.SheetBundle bundle;
    private int loadToken;
    static final String SAME_LANGUAGE_NOTE = "Trùng ngôn ngữ gốc nên không dịch.";
    static final String LANGUAGES_INFO = "Đổi ngôn ngữ dịch không xóa bản dịch và âm thanh cũ; chuyển "
            + "về là dùng lại được. Ngôn ngữ mới chỉ được dịch khi bạn mở hoặc tải chương.\n\n"
            + "Tự nhận diện dựa vào chữ viết của sách.\n\n"
            + "Mặc định chỉ áp dụng cho sách nhập sau này; mỗi sách giữ ngôn ngữ riêng.";
    static final String PROFILE_INFO = "Hồ sơ chỉ áp dụng cho đoạn dịch mới; bản dịch đã lưu giữ nguyên. "
            + "Muốn đổi một đoạn đã dịch, chọn “Dịch lại đoạn này” khi đọc.\n\n"
            + "Tên riêng: mặc định giữ nguyên. Thuật ngữ luôn được ưu tiên hơn lựa chọn này.\n\n"
            + "Xưng hô: để trống thì tự chọn theo ngữ cảnh. Ví dụ: “em” cho nữ chính, “anh” cho nam chính.";
    static final String PRONUNCIATION_INFO = "Chỉ đổi cách đọc, chữ trong sách giữ nguyên.\n\n"
            + "Viết cách đọc bằng âm tiết tiếng Việt, ví dụ “Gai”. Tên phải khớp đúng chữ hoa/thường và trọn "
            + "cụm. Chỉ áp dụng cho giọng tiếng Việt.\n\n"
            + "Mục của sách được ưu tiên hơn mục dùng chung. Chỉ những câu có tên đã đổi mới cần tạo lại âm thanh.\n\n"
            + "Tự đọc tên nước ngoài (thử nghiệm): chỉ cho sách này và giọng Turbo, khi đoạn văn cho biết rõ "
            + "tên đọc theo tiếng Anh hoặc Pháp. Không chắc thì giữ cách đọc cũ; mục bạn tự thêm luôn được ưu tiên.";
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
                    Ui.toast(host, "Tốc độ đọc: " + speedText(rate));
                });
                LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                chipParams.leftMargin = Ui.dp(host, column == 0 ? 0 : 8);
                chipParams.topMargin = Ui.dp(host, rowIndex == 0 ? 0 : 8);
                row.addView(chip, chipParams);
            }
            content.addView(row);
        }
        holder[0] = Ui.sheet(host, "Tốc độ đọc", content);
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
            addRoot(messagePage("Đang khởi động…"));
            return;
        }
        final boolean restoring = restoreSheetBookId >= 0;
        if (restoring && !restoreBookLoaded) {
            addRoot(messagePage("Đang tải…"));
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
        addRoot(messagePage("Đang tải…"));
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
                        addRoot(messagePage("Không thể tải dữ liệu."));
                });
    }








    String downloadSummary() {
        boolean wifi = host.getSharedPreferences("settings", 0).getBoolean("downloadWifi", true);
        boolean charging = host.getSharedPreferences("settings", 0).getBoolean("downloadCharging", false);
        if (wifi && charging) return "Wi-Fi · khi sạc";
        if (wifi) return "Chỉ Wi-Fi";
        if (charging) return "Mọi mạng · khi sạc";
        return "Mọi mạng";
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
            Ui.toast(host, "Không thể lưu cài đặt: dữ liệu cài đặt bị lỗi.");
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
        }, error -> Ui.toast(host, "Không thể lưu cài đặt: dữ liệu cài đặt bị lỗi."));
    }

    private String profileSummary(JSONObject settings) {
        JSONObject style = settings == null ? null : settings.optJSONObject("style");
        String register = style == null ? "natural" : style.optString("register", "natural");
        String names = style != null && "localize".equals(style.optString("names", "keep"))
                ? "Việt hóa tên" : "Giữ tên";
        return viRegister(register) + " · " + names;
    }

    void pageLanguages() {
        final String[] sourceLabels = {"Tự nhận diện", "Tiếng Anh", "Tiếng Nhật", "Tiếng Trung", "Tiếng Hàn", "Tiếng Việt"};
        final String[] targetLabels = {"Tiếng Việt", "Tiếng Anh", "Tiếng Nhật", "Tiếng Trung", "Tiếng Hàn"};
        Library.BookRow book = bundle == null ? null : bundle.book;
        if (book == null) {
            LinearLayout page = sheetPage("Ngôn ngữ", LANGUAGES_INFO);
            sheetLabel(page, "Ngôn ngữ gốc mặc định");
            String defaultSource = host.getSharedPreferences("settings", 0).getString("defaultSourceLang", Language.AUTO);
            int sourceIndex = 0;
            for (int i = 0; i < Language.SOURCES.length; i++)
                if (Language.SOURCES[i].equals(defaultSource)) sourceIndex = i;
            choices(page, sourceLabels, sourceIndex, index -> {
                host.getSharedPreferences("settings", 0).edit()
                        .putString("defaultSourceLang", Language.SOURCES[index]).apply();
                Ui.toast(host, "Ngôn ngữ gốc cho sách mới: " + sourceLabels[index] + ".");
                host.refreshSheet();
            });
            sheetLabel(page, "Ngôn ngữ dịch mặc định");
            String defaultTarget = host.getSharedPreferences("settings", 0).getString("defaultTargetLang", Language.VI);
            int targetIndex = 0;
            for (int i = 0; i < Language.TARGETS.length; i++)
                if (Language.TARGETS[i].equals(defaultTarget)) targetIndex = i;
            choices(page, targetLabels, targetIndex, index -> {
                host.getSharedPreferences("settings", 0).edit()
                        .putString("defaultTargetLang", Language.TARGETS[index]).apply();
                Ui.toast(host, "Sách mới sẽ dịch sang " + targetLabels[index] + ".");
                host.refreshSheet();
            });
            finishSheet(page);
            return;
        }
        JSONObject settings = bundle.settings;
        String configured = Language.configuredSource(settings);
        String target = Language.target(settings);
        String detected = Language.detect(bundle.sampleText);
        LinearLayout page = sheetPage("Ngôn ngữ", LANGUAGES_INFO);
        sheetNote(page, "Sách này · " + book.title);
        sheetLabel(page, "Ngôn ngữ gốc");
        int sourceIndex = 0;
        for (int i = 0; i < Language.SOURCES.length; i++)
            if (Language.SOURCES[i].equals(configured)) sourceIndex = i;
        choices(page, sourceLabels, sourceIndex, index -> {
            saveBookSetting(book, "sourceLang", Language.SOURCES[index]);
            Ui.toast(host, Language.AUTO.equals(Language.SOURCES[index])
                    ? "Ngôn ngữ gốc: Tự nhận diện (" + viLanguage(detected) + ")."
                    : "Ngôn ngữ gốc: " + viLanguage(Language.SOURCES[index]) + ".");
            host.refreshSheet();
        });
        if (Language.AUTO.equals(configured)) sheetNote(page, "Nhận diện được: " + viLanguage(detected) + ".");

        sheetLabel(page, "Dịch sang");
        int targetIndex = 0;
        for (int i = 0; i < Language.TARGETS.length; i++)
            if (Language.TARGETS[i].equals(target)) targetIndex = i;
        choices(page, targetLabels, targetIndex, index -> {
            String next = Language.TARGETS[index];
            saveBookSetting(book, "targetLang", next);
            Ui.toast(host, "Dịch sang " + viLanguage(next) + ".");
            host.refreshSheet();
        });
        if (Language.same(Language.source(settings, bundle.sampleText), target))
            sheetNote(page, SAME_LANGUAGE_NOTE);

        sheetSection(page, "Giọng đọc cho sách này");
        String narrationLang = bundle.narrationLanguage;
        String chosenVoice = p().bookVoice(settings);
        String narrator = Language.VI.equals(narrationLang) ? voiceLabel(chosenVoice)
                : "Android TTS · " + viLanguage(narrationLang);
        sheetNote(page, "Đọc bằng " + narrator + " · chế độ " + viModeName(p().mode(), target) + ".");
        settingRow(page, R.drawable.edit, "Hồ sơ dịch", profileSummary(bundle.settings),
                v -> host.openBookSheet("profile", book, SETTINGS_SHEET));

        sheetSection(page, "Mặc định cho sách mới");
        sheetLabel(page, "Ngôn ngữ gốc");
        String defaultSource = host.getSharedPreferences("settings", 0).getString("defaultSourceLang", Language.AUTO);
        int defaultSourceIndex = 0;
        for (int i = 0; i < Language.SOURCES.length; i++)
            if (Language.SOURCES[i].equals(defaultSource)) defaultSourceIndex = i;
        choices(page, sourceLabels, defaultSourceIndex, index -> {
            host.getSharedPreferences("settings", 0).edit()
                    .putString("defaultSourceLang", Language.SOURCES[index]).apply();
            Ui.toast(host, "Ngôn ngữ gốc cho sách mới: " + sourceLabels[index] + ".");
            host.refreshSheet();
        });
        sheetLabel(page, "Ngôn ngữ dịch");
        String defaultTarget = host.getSharedPreferences("settings", 0).getString("defaultTargetLang", Language.VI);
        int defaultTargetIndex = 0;
        for (int i = 0; i < Language.TARGETS.length; i++)
            if (Language.TARGETS[i].equals(defaultTarget)) defaultTargetIndex = i;
        choices(page, targetLabels, defaultTargetIndex, index -> {
            host.getSharedPreferences("settings", 0).edit()
                    .putString("defaultTargetLang", Language.TARGETS[index]).apply();
            Ui.toast(host, "Sách mới sẽ dịch sang " + targetLabels[index] + ".");
            host.refreshSheet();
        });
        finishSheet(page);
    }

    void pageProfile() {
        Library.BookRow book = bundle == null ? null : bundle.book;
        if (book == null) {
            LinearLayout page = sheetPage("Hồ sơ dịch", null, null);
            sheetNote(page, "Cần nhập sách trước khi chỉnh hồ sơ dịch.");
            page.addView(designButton("Về thư viện", R.drawable.library, 1, v -> host.show(LIBRARY)));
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
        final String[] sourceLabels = {"Tự nhận diện", "Tiếng Anh", "Tiếng Nhật", "Tiếng Trung", "Tiếng Hàn", "Tiếng Việt"};
        final String[] targetLabels = {"Tiếng Việt", "Tiếng Anh", "Tiếng Nhật", "Tiếng Trung", "Tiếng Hàn"};
        final String[] registerLabels = {"Tự nhiên", "Trang trọng", "Đời thường", "Trữ tình"};
        final String[] registerKeys = {"natural", "formal", "casual", "lyrical"};
        String names = style.optString("names", "keep");
        String register = style.optString("register", "natural");
        String configured = Language.configuredSource(savedSettings);
        String target = Language.target(savedSettings);
        LinearLayout page = sheetPage("Hồ sơ dịch", PROFILE_INFO);
        sheetNote(page, "Sách này · " + book.title);

        sheetSection(page, "Ngôn ngữ");
        String sourceDisplay = Language.AUTO.equals(configured)
                ? "Tự nhận diện (" + viLanguage(Language.source(savedSettings, bundle.sampleText)) + ")"
                : viLanguage(configured);
        int sourceChoice = 0;
        for (int i = 0; i < Language.SOURCES.length; i++)
            if (Language.SOURCES[i].equals(configured)) sourceChoice = i;
        final int sourceSelected = sourceChoice;
        settingRow(page, R.drawable.languages, "Dịch từ", sourceDisplay, v -> {
            List<String> items = new ArrayList<>(Arrays.asList(sourceLabels));
            Ui.choose(host, "Dịch từ", items, sourceSelected, which -> {
                try { savedSettings.put("sourceLang", Language.SOURCES[which]); } catch (JSONException ignored) { }
                keepDraft.run();
                saveBookSettings(book, savedStyle, "sourceLang", Language.SOURCES[which]);
                Ui.toast(host, "Ngôn ngữ gốc: " + sourceLabels[which] + ".");
                host.refreshSheet();
            });
        });
        int targetChoice = 0;
        for (int i = 0; i < Language.TARGETS.length; i++)
            if (Language.TARGETS[i].equals(target)) targetChoice = i;
        final int targetSelected = targetChoice;
        settingRow(page, R.drawable.book_open, "Dịch sang", viLanguage(target), v -> {
            List<String> items = new ArrayList<>(Arrays.asList(targetLabels));
            Ui.choose(host, "Dịch sang", items, targetSelected, which -> {
                try { savedSettings.put("targetLang", Language.TARGETS[which]); } catch (JSONException ignored) { }
                keepDraft.run();
                saveBookSettings(book, savedStyle, "targetLang", Language.TARGETS[which]);
                Ui.toast(host, "Dịch sang: " + targetLabels[which] + ".");
                host.refreshSheet();
            });
        });
        if (Language.same(Language.source(savedSettings, bundle.sampleText), target))
            sheetNote(page, SAME_LANGUAGE_NOTE);
        page.addView(designButton("Ngôn ngữ và mặc định", R.drawable.languages, 3,
                v -> host.openBookSheet("languages", book, SETTINGS_SHEET)));

        sheetSection(page, "Văn phong");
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
            Ui.toast(host, "Văn phong: " + registerLabels[index] + ".");
            host.refreshSheet();
        });

        LinearLayout preview = Ui.column(host);
        preview.setPadding(Ui.dp(host, 16), Ui.dp(host, 14), Ui.dp(host, 16), Ui.dp(host, 14));
        preview.setBackground(Ui.background(host, Ui.PANEL, 16));
        TextView previewLabel = Ui.text(host, "Bản xem trước", 12, Ui.PEACH);
        previewLabel.setTypeface(Ui.sans(host, 650));
        preview.addView(previewLabel);
        TextView previewText = Ui.serif(host, bundle.profilePreview, 15.5f, Ui.TEXT);
        previewText.setLineSpacing(0, 1.55f);
        previewText.setPadding(0, Ui.dp(host, 8), 0, 0);
        preview.addView(previewText);
        Ui.add(page, preview, 2);

        settingRow(page, R.drawable.text, "Tên riêng",
                "localize".equals(names) ? "Việt hóa" : "Giữ nguyên", v -> {
                    List<String> items = Arrays.asList("Giữ nguyên", "Việt hóa");
                    Ui.choose(host, "Tên riêng", items, "localize".equals(names) ? 1 : 0, which -> {
                        try {
                            savedStyle.put("names", which == 0 ? "keep" : "localize");
                            savedSettings.put("style", savedStyle);
                        } catch (JSONException ignored) { }
                        keepDraft.run();
                        saveBookStyle(book, savedStyle);
                        Ui.toast(host, which == 0 ? "Giữ nguyên tên riêng." : "Việt hóa tên riêng.");
                        host.refreshSheet();
                    });
                });

        sheetLabel(page, "Xưng hô");
        String pronounsValue = style.optString("pronouns", "auto");
        if ("auto".equalsIgnoreCase(pronounsValue)) pronounsValue = "";
        EditText pronouns = Ui.field(host, "Tự động theo ngữ cảnh", pronounsValue);
        pronouns.setSingleLine(true);
        draft[0] = pronouns;
        page.addView(pronouns);
        sheetLabel(page, "Ghi chú văn phong");
        EditText note = Ui.field(host, "VD: câu ngắn, tránh từ cổ", style.optString("note", ""));
        note.setMinLines(2);
        note.setGravity(Gravity.TOP | Gravity.START);
        draft[1] = note;
        page.addView(note);
        TextView status = Ui.text(host, "Tự động lưu.", 12, Ui.MUTED);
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
            status.setText("Đã lưu.");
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
        settingRow(page, R.drawable.book_open, "Thuật ngữ", glossaryCount + " mục",
                v -> host.openBookSheet("glossary", book, SETTINGS_SHEET));
        finishDocked(page, designButton("Xong", 0, 1, v -> sheetBack()));
    }

    void pageDictionary(boolean namesOnly) {
        Library.BookRow book = bundle == null ? null : bundle.book;
        long bookId = book == null ? 0 : book.id;
        if (dictionaryScope == 1 && book == null) dictionaryScope = 0;
        long scopeId = dictionaryScope == 0 ? 0 : bookId;
        LinearLayout page = sheetPage(namesOnly ? "Phát âm tên riêng" : "Từ điển phát âm", PRONUNCIATION_INFO);
        if (book != null) {
            boolean automatic = bundle.settings.optBoolean(AutoForeignNames.SETTING, false);
            settingRow(page, R.drawable.mic, "Tự đọc tên nước ngoài", automatic ? "Bật" : "Tắt", v -> {
                Ui.choose(host, "Tự đọc tên nước ngoài", Arrays.asList("Tắt", "Bật"), automatic ? 1 : 0, which -> {
                    saveBookSetting(book, AutoForeignNames.SETTING, which == 1);
                    host.refreshSheet();
                });
            });
            sheetNote(page, "Thử nghiệm · sách này, giọng Turbo.");
        }
        String[] scopes = {"Mọi sách", "Sách này"};
        sheetLabel(page, "Phạm vi");
        choices(page, scopes, dictionaryScope, index -> {
            dictionaryScope = index;
            host.refreshSheet();
        });
        List<Library.Entry> entries = bundle.ownPronunciations;
        if (entries.isEmpty()) {
            sheetNote(page, "Chưa có mục nào.");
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
                row.addView(Ui.icon(host, R.drawable.play, "Nghe thử " + entry.source, Ui.PEACH, 48, v -> {
                    Ui.toast(host, "Đang chuẩn bị nghe thử…");
                    p().previewText(entry.target, message ->
                            Ui.toast(host, message == null ? "Đã nghe thử xong." : message));
                }));
                row.addView(Ui.icon(host, R.drawable.edit, "Sửa " + entry.source, Ui.MUTED, 48,
                        v -> pronunciationForm(scopeId, entry.source, entry.target)));
                row.addView(Ui.icon(host, R.drawable.trash, "Xóa " + entry.source, Ui.RED, 48, v -> {
                    final String delSource = entry.source, delTarget = entry.target;
                    repo().write("deletePronunciation", library -> {
                        library.deletePronunciation(scopeId, delSource);
                        return null;
                    }, failure -> Ui.toast(host, errorText(failure)));
                    p().onPronunciationChanged();
                    host.refreshSheet();
                    Ui.snackbar(host, "Đã xóa cách đọc " + delSource + ".", "Hoàn tác", () -> {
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
                sheetLabel(page, "Kế thừa từ Mọi sách");
                for (Library.Entry entry : inherited) {
                    TextView line = Ui.text(host, entry.source + "  →  " + entry.target, 13, Ui.MUTED);
                    line.setPadding(0, Ui.dp(host, 5), 0, Ui.dp(host, 5));
                    page.addView(line);
                }
            }
        }
        if (namesOnly) {
            sheetLabel(page, "Tên trong chương này");
            List<String> names = bundle.chapterNames;
            Map<String, String> known = new HashMap<>();
            for (Library.Entry entry : bundle.globalPronunciations) known.put(entry.source, entry.target);
            for (Library.Entry entry : entries) known.put(entry.source, entry.target);
            if (names.isEmpty()) {
                sheetNote(page, "Không tìm thấy tên nào.");
            } else {
                for (String name : names) {
                    String spokenAs = known.get(Pronunciation.canonicalSource(name));
                    TextView chip = Ui.text(host, spokenAs == null ? name : "✓ " + name + "  →  " + spokenAs,
                            13, spokenAs == null ? Ui.TEXT : Ui.PEACH);
                    chip.setGravity(Gravity.CENTER_VERTICAL);
                    chip.setMinHeight(Ui.dp(host, 48));
                    chip.setPadding(Ui.dp(host, 12), Ui.dp(host, 8), Ui.dp(host, 12), Ui.dp(host, 8));
                    chip.setBackground(Ui.ripple(host, Ui.MINI, 12));
                    chip.setContentDescription(spokenAs == null ? name + ", chưa có cách đọc"
                            : name + ", đọc là " + spokenAs);
                    chip.setOnClickListener(v -> pronunciationForm(scopeId, name, spokenAs == null ? "" : spokenAs));
                    LinearLayout wrap = Ui.row(host);
                    wrap.addView(chip, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT));
                    page.addView(wrap);
                }
            }
        }
        finishDocked(page, designButton("Thêm cách đọc", R.drawable.add, 1, v -> pronunciationForm(scopeId, "", "")));
    }

    void pronunciationForm(long scopeId, String initialSource, String initialSpoken) {
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = Ui.column(host);
        EditText source = Ui.field(host, "Tên trong sách", initialSource);
        body.addView(source);
        EditText spoken = Ui.field(host, "Đọc là (VD: Ri-mu-ru)", initialSpoken);
        Ui.add(body, spoken, 8);
        LinearLayout actions = Ui.row(host);
        TextView preview = designButton("Nghe thử", R.drawable.play, 0, v -> {
            String value = spoken.getText().toString().trim();
            if (value.isEmpty()) value = source.getText().toString().trim();
            if (value.isEmpty()) {
                source.setError("Nhập tên trước");
                return;
            }
            final String text = value;
            Ui.toast(host, "Đang chuẩn bị nghe thử…");
            p().previewText(text, message -> Ui.toast(host, message == null ? "Đã nghe thử xong." : message));
        });
        LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        actions.addView(preview, previewParams);
        TextView save = designButton("Lưu", R.drawable.check_circle, 1, v -> {
            String key = source.getText().toString().trim();
            String value = spoken.getText().toString().trim();
            if (key.isEmpty()) {
                source.setError("Nhập tên hoặc từ hiển thị.");
                return;
            }
            if (value.isEmpty()) {
                spoken.setError("Nhập cách đọc.");
                return;
            }
            if (Pronunciation.canonicalSource(key) == null) {
                source.setError("Nhập một từ hoặc cụm hợp lệ (tối đa 256 ký tự).");
                return;
            }
            repo().setPronunciation(scopeId, key, value, saved -> {
                if (!alive()) return;
                if (!Boolean.TRUE.equals(saved)) {
                    spoken.setError("Nhập cách đọc hợp lệ (tối đa 256 ký tự).");
                    return;
                }
                if (ref[0] != null) ref[0].dismiss();
                p().onPronunciationChanged();
                host.refreshSheet();
                Ui.toast(host, "Đã lưu cách đọc" + (scopeId == 0 ? " cho mọi sách." : " cho sách này."));
            }, error -> spoken.setError("Không thể lưu cách đọc."));
        });
        LinearLayout.LayoutParams saveParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        saveParams.leftMargin = Ui.dp(host, 8);
        actions.addView(save, saveParams);
        Ui.add(body, actions, 14);
        ref[0] = Ui.formSheet(host, initialSource.isEmpty() ? "Thêm cách đọc" : "Cách đọc", body);
    }


    void pageNarrator() {
        Library.BookRow book = bundle == null ? null : bundle.book;
        String language = book == null ? Language.VI
                : bundle.narrationLanguage;
        LinearLayout page = sheetPage("Chọn giọng", null, null);
        if (Language.VI.equals(language)) {
            if (p().voiceList().isEmpty()) {
                sheetLabel(page, "Chưa cài giọng tiếng Việt");
                sheetNote(page, "Cài model VieNeu để nghe tiếng Việt.");
                page.addView(designButton("Quản lý model giọng đọc", R.drawable.headphone, 1,
                        v -> host.openBookSheet("models", book, SETTINGS_SHEET)));
                finishSheet(page);
                return;
            }
            String activePackName = bundle.activeModelName;
            TextView heading = Ui.title(host, viLanguage(language), 20);
            page.addView(heading);
            TextView sub = Ui.text(host, activePackName + " · Trên thiết bị", 12.5f, Ui.MUTED);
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
                    TextView description = Ui.text(host, voice.description, 12.5f, Ui.MUTED);
                    description.setPadding(0, Ui.dp(host, 2), 0, 0);
                    description.setLineSpacing(0, 1.15f);
                    text.addView(description);
                }
                if (previewing || inUse) {
                    TextView state = Ui.text(host, previewing ? "Đang nghe thử…" : "Đang dùng", 12, Ui.PEACH);
                    state.setTypeface(Ui.sans(host, 650));
                    state.setPadding(0, Ui.dp(host, 3), 0, 0);
                    text.addView(state);
                }
                row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                row.addView(Ui.icon(host, previewing ? R.drawable.waveform : R.drawable.play,
                        previewing ? "Đang nghe thử " + voice.name : "Nghe thử " + voice.name, Ui.PEACH, 48, v -> {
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
            settingRow(page, R.drawable.headphone, "Quản lý model", activePackName,
                    v -> host.openBookSheet("models", book, SETTINGS_SHEET));
            boolean changed = picked != null && !picked.equals(p().voiceId());
            if (changed && !packOf(picked).equals(packOf(p().voiceId())))
                sheetNote(page, "Giọng này thuộc model khác. Lần phát tới sẽ nạp model mới, mất vài giây.");
            TextView use = changed
                    ? designButton("Dùng giọng " + voiceLabel(picked), 0, 1, v -> {
                        p().setVoice(picked);
                        Ui.toast(host, "Đã đổi sang giọng " + voiceLabel(picked) + ".");
                        sheetBack();
                    })
                    : designButton("Xong", 0, 1, v -> sheetBack());
            finishDocked(page, use);
            return;
        }
        sheetNote(page, "Ngôn ngữ này dùng giọng đọc của Android.");
        sheetLabel(page, "Android TTS · " + viLanguage(language));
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
        TextView name = Ui.text(host, "Android TTS · " + viLanguage(language), 15, Ui.TEXT);
        name.setTypeface(Ui.sans(host, 700));
        name.setMaxLines(2);
        text.addView(name);
        text.addView(Ui.text(host, "Giọng hệ thống · " + Language.tag(language), 12.5f, Ui.MUTED));
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(Ui.icon(host, R.drawable.play, "Nghe thử giọng hệ thống", Ui.PEACH, 48, v -> {
            Ui.toast(host, "Đang chuẩn bị nghe thử…");
            p().previewVoice("", language, message ->
                    Ui.toast(host, message == null ? "Đã nghe thử xong." : message));
        }));
        page.addView(row);
        addDivider(page);
        Ui.add(page, designButton("Mở cài đặt đọc văn bản Android", R.drawable.tune, 0, v -> openTtsSettings()), 10);
        sheetNote(page, "Thiếu giọng " + viLanguage(language) + "? Cài ở đây.");
        Ui.add(page, designButton("Đổi ngôn ngữ đọc", R.drawable.languages, 0,
                v -> host.openBookSheet("languages", book, SETTINGS_SHEET)), 10);
        finishDocked(page, designButton("Xong", 0, 1, v -> sheetBack()));
    }

    void openTtsSettings() {
        try {
            host.startActivity(new Intent("com.android.settings.TTS_SETTINGS"));
        } catch (RuntimeException e) {
            Ui.toast(host, "Mở Cài đặt Android → Quản lý chung → Đọc văn bản (Text-to-speech).");
        }
    }

    void typographySheet() {
        if (host.screen != READER) {
            host.openSheet("reading", READER);
            return;
        }
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = Ui.column(host);
        sheetLabel(body, "Cỡ chữ");
        body.addView(fontSizeRow(17, null));
        float spacing = host.lineSpacing();
        sheetLabel(body, "Giãn dòng");
        body.addView(Ui.slider(host, 1.0f, 2.0f, spacing, new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) host.getSharedPreferences("ui", 0).edit().putFloat("spacing", 1.0f + progress * 0.01f).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                host.invalidateReaderContent();
            }
        }));
        sheetLabel(body, "Giao diện");
        segmented(body, new String[]{"Đêm", "Đen tuyền", "Sáng", "Giấy"}, Ui.theme(host), which -> {
            host.getSharedPreferences("ui", 0).edit().putInt("theme", which).apply();
            if (ref[0] != null) ref[0].dismiss();
            host.show(READER);
            typographySheet();
        });
        TextView more = designButton("Tùy chọn khác", 0, 3, v -> {
            if (ref[0] != null) ref[0].dismiss();
            host.openSheet("reading", READER);
        });
        LinearLayout.LayoutParams moreParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        moreParams.topMargin = Ui.dp(host, 10);
        body.addView(more, moreParams);
        ref[0] = Ui.overlaySheet(host, "Chữ & giao diện", body);
    }

    LinearLayout fontSizeRow(int labelSize, TextView preview) {
        final float[] font = {host.readingSize()};
        TextView sizeLabel = Ui.title(host, Math.round(font[0]) + " px", labelSize);
        sizeLabel.setGravity(Gravity.CENTER);
        TextView smaller = designButton("A−", 0, 0, null);
        TextView larger = designButton("A+", 0, 0, null);
        smaller.setContentDescription("Chữ nhỏ hơn");
        larger.setContentDescription("Chữ lớn hơn");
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
        LinearLayout page = sheetPage("Chữ & giao diện", null, null);

        LinearLayout preview = Ui.column(host);
        preview.setPadding(Ui.dp(host, 16), Ui.dp(host, 14), Ui.dp(host, 16), Ui.dp(host, 14));
        preview.setBackground(Ui.outlined(host, Ui.themeBackground(host), Ui.LINE, 16));
        TextView previewText = Ui.text(host, bundle.readingPreview, font, Ui.themeText(host));
        previewText.setTypeface(Ui.serifTypeface(host, 500));
        previewText.setLineSpacing(0, spacing);
        previewText.setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE);
        preview.addView(previewText);
        Ui.add(page, preview, 4);

        sheetLabel(page, "Cỡ chữ");
        Ui.add(page, fontSizeRow(18, previewText), 4);

        sheetLabel(page, "Giãn dòng");
        final TextView spacingLabel = Ui.title(host,
                String.format(Locale.ROOT, "%.2f", spacing).replace('.', ','), 17);
        spacingLabel.setPadding(0, 0, 0, Ui.dp(host, 2));
        page.addView(spacingLabel);
        SeekBar spacingBar = Ui.slider(host, 1.0f, 2.0f, spacing, new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float value = 1.0f + progress * 0.01f;
                spacingLabel.setText(String.format(Locale.ROOT, "%.2f", value).replace('.', ','));
                previewText.setLineSpacing(0, value);
                host.getSharedPreferences("ui", 0).edit().putFloat("spacing", value).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                host.invalidateReaderContent();
            }
        });
        page.addView(spacingBar);

        sheetLabel(page, "Giao diện");
        settingRow(page, R.drawable.moon, "Giao diện", themeLabel(theme), v -> {
            List<String> labels = Arrays.asList("Đêm", "Đen tuyền", "Sáng", "Giấy");
            Ui.choose(host, "Giao diện", labels, theme, which -> {
                host.getSharedPreferences("ui", 0).edit().putInt("theme", which).apply();
                host.invalidateReaderContent();
                Ui.toast(host, "Đã lưu giao diện " + themeLabel(which) + ".");
                host.refreshSheet();
            });
        });
        addAutoFollowSetting(page);
        String closeLabel = sheetReturn == READER ? "Xem trang đọc" : "Xong";
        finishDocked(page, designButton(closeLabel, 0, 1, v -> sheetBack()));
    }

    void pageApi() {
        LinearLayout page = sheetPage("Gemini API", "Khóa được mã hóa bằng Android Keystore, chỉ lưu trên máy này: "
                + "không vào bản sao lưu, không ghi ra log, ReadIt không đọc khóa từ tệp.\n\n"
                + "Chỉ dùng model gemini-3.5-flash-lite. Chi phí tính theo số token do Gemini trả về.");
        boolean configured = p().gemini() != null && p().gemini().configured();
        sheetNote(page, configured ? "Đã lưu khóa · mã hóa trên máy." : "Cần khóa Gemini để dịch.");
        sheetLabel(page, "Khóa API");
        EditText field = Ui.field(host, "Dán khóa Gemini API", "");
        field.setSingleLine(true);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setSaveEnabled(false);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        page.addView(field);
        TextView status = Ui.text(host, "", 12.5f, Ui.RED);
        page.addView(status);
        TextView save = designButton(configured ? "Thay khóa" : "Lưu khóa", R.drawable.key, 1, v -> {
            String value = field.getText().toString().trim();
            if (value.isEmpty()) {
                field.setError("Hãy dán khóa trước.");
                status.setText("Chưa nhập khóa.");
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
                Ui.toast(host, "Đã lưu khóa.");
                host.refreshSheet();
            }, failure -> status.setText(errorText(failure)));
        });
        Ui.add(page, save, 12);
        if (configured) {
            Ui.add(page, designButton("Xóa khóa", R.drawable.trash, 2, v ->
                    Ui.confirm(host, "Xóa khóa Gemini?", "Dịch sẽ dừng cho đến khi bạn thêm khóa mới.",
                            "Xóa khóa", () -> {
                                final Gemini gemini = p() == null ? null : p().gemini();
                                if (gemini == null) return;
                                repo().write("clearApiKey", lib -> {
                                    gemini.save("");
                                    return null;
                                }, cleared -> {
                                    if (!alive()) return;
                                    Ui.toast(host, "Đã xóa khóa Gemini.");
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
        LinearLayout page = sheetPage("Chi phí và hạn mức", "Giá Gemini 3.5 Flash-Lite: $0,30 mỗi triệu token "
                + "đầu vào, $2,50 mỗi triệu token đầu ra (gồm token suy nghĩ).\n\n"
                + "Mỗi đoạn được giữ chỗ chi phí trước khi gửi, nên ứng dụng dừng trước khi vượt hạn mức. "
                + "Hạn mức 0 là không giới hạn.\n\n"
                + "Tháng này: " + usage.inputTokens + " token đầu vào · " + usage.outputTokens + " token đầu ra · "
                + usage.thinkingTokens + " token suy nghĩ · " + usage.cachedTokens + " token bộ nhớ đệm · "
                + cached + " yêu cầu trúng bộ nhớ đệm.");
        sheetSection(page, "Lượt dịch trong tháng");
        TextView spentLabel = Ui.title(host, Ui.money(spent)
                + (budget > 0 ? " / " + Ui.money(budget) : " đã chi"), 24);
        page.addView(spentLabel);
        sheetSection(page, "Hạn mức hằng tháng");
        if (!Double.isFinite(budget)) {
            sheetNote(page, "Hạn mức đã lưu không hợp lệ. Dịch tạm dừng cho đến khi bạn đặt lại.");
        } else {
            sheetNote(page, "USD mỗi tháng · 0 = không giới hạn.");
        }
        EditText field = Ui.field(host, "Hạn mức USD (0 = không giới hạn)", BudgetInput.format(budget));
        field.setSingleLine(true);
        // Present a decimal keypad without letting the number key listener silently strip
        // pasted characters before the full input can be validated.
        field.setRawInputType(android.text.InputType.TYPE_CLASS_NUMBER
                | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        page.addView(field);
        TextView error = Ui.text(host, "", 12.5f, Ui.RED);
        page.addView(error);
        Ui.add(page, designButton("Lưu hạn mức", R.drawable.check_circle, 1, v -> {
            try {
                double value = BudgetInput.parse(field.getText().toString());
                final Translator translator = p() == null ? null : p().translator();
                if (translator == null) return;
                repo().write("saveBudget", lib -> {
                    translator.budget(value);
                    return null;
                }, saved -> {
                    if (!alive()) return;
                    Ui.toast(host, value == 0 ? "Đặt hạn mức thành không giới hạn."
                            : "Đã lưu hạn mức: " + Ui.money(value) + ".");
                    host.refreshSheet();
                }, failure -> error.setText("Không thể lưu hạn mức."));
            } catch (NumberFormatException e) {
                field.setError("Số không hợp lệ.");
                error.setText("Nhập số từ 0 đến 1000000, tối đa 2 số lẻ, ví dụ 1,50.");
            }
        }), 10);
        finishSheet(page);
    }

    void pageGlossary() {
        Library.BookRow book = bundle == null ? null : bundle.book;
        if (book == null) {
            LinearLayout page = sheetPage("Thuật ngữ", null, null);
            sheetNote(page, "Cần nhập sách trước khi thêm thuật ngữ.");
            page.addView(designButton("Về thư viện", R.drawable.library, 1, v -> host.show(LIBRARY)));
            finishSheet(page);
            return;
        }
        LinearLayout page = sheetPage("Thuật ngữ", "Thuật ngữ được gửi kèm Gemini mỗi lần dịch và ưu tiên hơn "
                + "lựa chọn Tên riêng trong Hồ sơ dịch.\n\nChỉ áp dụng cho đoạn dịch mới; bản dịch đã lưu giữ nguyên. "
                + "Muốn đổi một đoạn đã dịch, chọn “Dịch lại đoạn này” khi đọc.");
        sheetNote(page, "Sách này · " + book.title);
        List<Library.Entry> entries = bundle.glossary;
        sheetLabel(page, "Thuật ngữ của sách · " + entries.size() + " mục");
        if (entries.isEmpty()) sheetNote(page, "Chưa có thuật ngữ nào.");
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
            row.addView(Ui.icon(host, R.drawable.edit, "Sửa " + entry.source, Ui.MUTED, 48, v -> {
                glossarySource = entry.source;
                glossaryTarget = entry.target;
                host.refreshSheet();
            }));
            row.addView(Ui.icon(host, R.drawable.trash, "Xóa " + entry.source, Ui.RED, 48, v -> {
                repo().write("deleteGlossary", library -> {
                    library.deleteGlossary(book.id, entry.source);
                    return null;
                }, failure -> Ui.toast(host, errorText(failure)));
                glossarySource = "";
                glossaryTarget = "";
                Ui.toast(host, "Đã xóa thuật ngữ.");
                host.refreshSheet();
            }));
            page.addView(row);
            addDivider(page);
        }
        sheetLabel(page, "Thêm hoặc sửa thuật ngữ");
        EditText source = Ui.field(host, "Từ gốc", glossarySource);
        page.addView(source);
        EditText target = Ui.field(host, "Dịch thành", glossaryTarget);
        page.addView(target);
        TextView error = Ui.text(host, "", 12.5f, Ui.RED);
        page.addView(error);
        Ui.add(page, designButton("Lưu thuật ngữ", R.drawable.check_circle, 1, v -> {
            String key = source.getText().toString().trim();
            String value = target.getText().toString().trim();
            if (key.isEmpty()) { source.setError("Nhập thuật ngữ gốc."); return; }
            if (value.isEmpty()) { target.setError("Nhập cách dịch."); return; }
            repo().write("setGlossary", library -> {
                library.setGlossary(book.id, key, value);
                return null;
            }, failure -> Ui.toast(host, errorText(failure)));
            glossarySource = key;
            glossaryTarget = value;
            Ui.toast(host, "Đã lưu thuật ngữ.");
            host.refreshSheet();
        }), 10);
        finishSheet(page);
    }

    void pageDownloads() {
        boolean wifi = host.getSharedPreferences("settings", 0).getBoolean("downloadWifi", true);
        boolean charging = host.getSharedPreferences("settings", 0).getBoolean("downloadCharging", false);
        LinearLayout page = sheetPage("Tải ngoại tuyến", "Tải chạy nền. Mặc định chỉ tải văn bản; âm thanh chỉ "
                + "được tạo khi bạn chọn Sách nói.\n\nNội dung đã có trên máy sẽ không bị tải lại.");
        sheetSection(page, "Mạng");
        page.addView(switchRow("Chỉ dùng Wi-Fi", wifi,
                value -> host.getSharedPreferences("settings", 0)
                        .edit().putBoolean("downloadWifi", value).apply()));
        page.addView(switchRow("Chỉ tạo âm thanh khi đang sạc", charging,
                value -> host.getSharedPreferences("settings", 0)
                        .edit().putBoolean("downloadCharging", value).apply()));
        sheetSection(page, "Thư viện ngoại tuyến");
        long bytes = 0;
        if (bundle != null) for (Long size : bundle.bookSizes.values()) if (size != null) bytes += size;
        int count = bundle == null ? 0 : bundle.books.size();
        sheetNote(page, "Đã lưu " + Ui.size(bytes) + " · " + count + " sách");
        Ui.add(page, designButton("Tạo bản tải mới", R.drawable.download, 1,
                v -> host.openSheet("newdownload", SETTINGS_SHEET)), 6);
        Ui.add(page, designButton("Mở hàng đợi tải xuống", R.drawable.download, 0,
                v -> host.show(DOWNLOADS)), 8);
        finishSheet(page);
    }

    void pageNewDownload() {
        List<Library.BookRow> books = bundle == null ? Collections.emptyList() : bundle.books;
        if (books.isEmpty()) {
            LinearLayout page = sheetPage("Tạo bản tải", null, null);
            sheetNote(page, "Chưa có sách để tải. Hãy nhập sách trước.");
            page.addView(designButton("Về thư viện", R.drawable.library, 1, v -> host.show(LIBRARY)));
            finishSheet(page);
            return;
        }
        int start = 0;
        for (int i = 0; i < books.size(); i++) if (books.get(i).id == downloadBook) start = i;
        final int initialStart = start;
        LinearLayout page = sheetPage("Tạo bản tải", null, null);
        sheetLabel(page, "Sách");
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

        sheetLabel(page, "Nội dung");
        String[] levelLabels = {"Gốc", "Bản dịch", "Sách nói (kèm âm thanh)"};
        String[] levels = {Downloads.ORIGINAL, Downloads.TRANSLATED, Downloads.AUDIOBOOK};
        final int[] chosenLevel = {downloadLevel};
        final int[] chosenScope = {bundle == null ? downloadScope : bundle.scopeIndex};
        choiceRows(page, levelLabels, chosenLevel[0], index -> {
            downloadLevel = index;
            host.refreshSheet();
        });

        JSONObject settings = bundle == null ? new JSONObject() : bundle.settings;
        sheetLabel(page, "Phạm vi");
        String[] scopeLabels = {"Chương này", "3 chương kế tiếp", "5 chương kế tiếp", "10 chương kế tiếp", "Cả tập"};
        boolean[] scopeEnabled = bundle == null ? new boolean[]{true, true, true, true, true} : bundle.planScopeEnabled;
        choices(page, scopeLabels, chosenScope[0], scopeEnabled, index -> {
            downloadScope = index;
            host.refreshSheet();
        });

        String target = Language.target(settings);
        String source = Language.source(settings, bundle == null ? "" : bundle.sampleText);
        boolean same = Language.same(source, target);
        if (!same)
            sheetNote(page, "Dịch " + viLanguage(source) + " → " + viLanguage(target) + ".");
        else
            sheetNote(page, "Sách đã ở " + viLanguage(target) + ", không cần dịch.");

        sheetLabel(page, "Mạng");
        final LinearLayout wifiRow = switchRow("Chỉ dùng Wi-Fi", downloadWifi,
                value -> downloadWifi = value);
        page.addView(wifiRow);
        final LinearLayout chargingRow = switchRow("Chỉ tạo âm thanh khi đang sạc", downloadCharging,
                value -> downloadCharging = value);
        if (chosenLevel[0] == 2) {
            page.addView(chargingRow);
            sheetNote(page, "Tạo âm thanh tốn pin. Bật để chỉ chạy khi cắm sạc.");
        }
        TextView estimate = Ui.text(host, "", 13, Ui.PEACH);
        estimate.setPadding(0, Ui.dp(host, 8), 0, 0);
        page.addView(estimate);
        TextView error = Ui.text(host, "", 12.5f, Ui.RED);
        page.addView(error);
        estimate.setText(bundle == null ? "" : bundle.planEstimate);
        Ui.add(page, designButton("Bắt đầu tải", R.drawable.download, 1, v -> {
            Library.BookRow book = bundle == null ? null : bundle.book;
            if (book == null) return;
            String level = levels[chosenLevel[0]];
            boolean sameBook = bundle != null && bundle.planSame;
            boolean needsKey = !Downloads.ORIGINAL.equals(level) && !sameBook;
            if (needsKey && (p().gemini() == null || !p().gemini().configured())) {
                error.setText("Cần khóa Gemini: Cài đặt → Gemini API.");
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
                Ui.toast(host, "Đã thêm vào hàng đợi tải.");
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
        LinearLayout page = sheetPage("Model giọng đọc", "Tiếng Việt đọc bằng model VieNeu chạy ngay trên máy. "
                + "Ngôn ngữ khác dùng giọng đọc của Android.\n\nModel chỉ tải một lần; chạm vào model đã cài để "
                + "cập nhật hoặc gỡ. Gói ZIP được kiểm tra manifest và SHA-256 trước khi cài.");
        final LinearLayout body = Ui.column(host);
        page.addView(body);
        body.addView(Ui.text(host, "Đang tải model…", 14, Ui.MUTED));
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
                data.catalogError = e.getMessage();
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
                    sheetNote(body, "Chưa có model tiếng Việt đang dùng.");
                } else {
                    LinearLayout heading = Ui.row(host);
                    TextView name = Ui.title(host, activePack.name, 20);
                    name.setMaxLines(2);
                    heading.addView(name, new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                    heading.addView(badge("Đang dùng", 0xffbcdfc9, 0xff233830));
                    body.addView(heading);
                    long disk = data.disk;
                    TextView summary = Ui.text(host, viPackKind(activePack.kind) + " · "
                            + Ui.size(disk > 0 ? disk : activePack.sizeBytes), 12.5f, Ui.MUTED);
                    summary.setPadding(0, Ui.dp(host, 4), 0, Ui.dp(host, 4));
                    body.addView(summary);
                    settingRow(body, R.drawable.info, "Chi tiết kỹ thuật", "", v -> modelDetails(activePack));
                    settingRow(body, R.drawable.mic, "Chọn giọng", voiceLabel(bound.voiceId()),
                            v -> host.openBookSheet("narrator", sheetBook(), SETTINGS_SHEET));
                }
                sheetSection(body, "Đã cài");
                if (result.isEmpty()) {
                    sheetNote(body, "Chưa cài model nào.");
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
                        if (isActive) titleRow.addView(badge("Đang dùng", 0xffbcdfc9, 0xff233830));
                        card.addView(titleRow);
                        ModelStore.Pack update = null;
                        for (ModelStore.Pack candidate : available)
                            if (candidate.updatable && candidate.id.equals(pack.id)) update = candidate;
                        if (update != null) titleRow.addView(badge("Có bản cập nhật", Ui.PEACH, Ui.SOFT));
                        TextView meta = Ui.text(host, viPackKind(pack.kind) + " · "
                                + Ui.size(pack.sizeBytes)
                                + (pack.thirdParty ? " · Gói bên thứ ba" : ""), 12, Ui.MUTED);
                        meta.setPadding(0, Ui.dp(host, 3), 0, 0);
                        card.addView(meta);
                        card.setBackground(Ui.ripple(host, Color.TRANSPARENT, 12));
                        final ModelStore.Pack newer = update;
                        card.setOnClickListener(v -> modelMenu(pack, newer));
                        card.setContentDescription(pack.name + (isActive ? ", đang dùng" : "")
                                + (newer != null ? ", có bản cập nhật" : "") + ". Chạm để xem tùy chọn.");
                        body.addView(card);
                        addDivider(body);
                    }
                }
                List<ModelStore.Pack> installable = new ArrayList<>();
                for (ModelStore.Pack pack : available) if (!pack.installed) installable.add(pack);
                sheetSection(body, "Có thể cài thêm");
                if (catalogError != null) sheetNote(body, "Không tải được danh mục: " + catalogError);
                else if (installable.isEmpty()) sheetNote(body, "Đã cài mọi model trong danh mục.");
                for (ModelStore.Pack pack : installable) {
                    LinearLayout row = Ui.row(host);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(0, Ui.dp(host, 8), 0, Ui.dp(host, 8));
                    LinearLayout text = Ui.column(host);
                    TextView name = Ui.text(host, pack.name, 15, Ui.TEXT);
                    name.setTypeface(Ui.sans(host, 700));
                    name.setMaxLines(2);
                    text.addView(name);
                    TextView meta = Ui.text(host, viPackKind(pack.kind) + " · " + Ui.size(pack.sizeBytes),
                            12, Ui.MUTED);
                    meta.setPadding(0, Ui.dp(host, 3), 0, 0);
                    text.addView(meta);
                    row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                    TextView install = designButton("Cài", R.drawable.download, 0,
                            v -> Models.install(host, bound, pack));
                    install.setContentDescription("Cài " + pack.name);
                    row.addView(install);
                    body.addView(row);
                    addDivider(body);
                }
                sheetSection(body, "Nhập thủ công");
                settingRow(body, R.drawable.folder, "Nhập model từ ZIP", "", v -> {
                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                    intent.putExtra(Intent.EXTRA_MIME_TYPES,
                            new String[]{"application/zip", "application/octet-stream"});
                    host.startActivityForResult(intent, REQUEST_MODEL_ZIP);
                });
                settingRow(body, R.drawable.download, "Nhập từ liên kết", "", v -> Models.addFromLink(host, p()));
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
        List<String> items = new ArrayList<>(List.of("Chi tiết kỹ thuật"));
        if (update != null) items.add("Cập nhật");
        items.add("Gỡ model");
        Ui.choose(host, pack.name, items, which -> {
            switch (items.get(which)) {
                case "Chi tiết kỹ thuật": modelDetails(pack); break;
                case "Cập nhật": Models.install(host, p(), update); break;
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
            kvBlock(body, "Mô tả", pack.description);
        kvBlock(body, "ID", pack.id);
        kvBlock(body, "Phiên bản", pack.version);
        kvBlock(body, "Loại", viPackKind(pack.kind) + " · " + pack.engine + " · " + pack.arch);
        if (pack.thirdParty) kvBlock(body, "Nguồn", "Gói bên thứ ba");
        kvBlock(body, "Dung lượng trên máy", Ui.size(disk > 0 ? disk : pack.sizeBytes));
        if ("engine".equals(pack.kind)) {
            int rate = "nano".equals(pack.engine) ? Nano.SAMPLE_RATE : Turbo.SAMPLE_RATE;
            kvBlock(body, "Tần số mẫu", (rate / 1000) + " kHz");
        }
        if (pack.license != null && !pack.license.isEmpty()) kvBlock(body, "Giấy phép", pack.license);
        if (!pack.requires.isEmpty()) kvBlock(body, "Phụ thuộc", TextUtils.join("\n", pack.requires));
        Ui.sheet(host, pack.name, body);
    }

    private void showMissingRestoredBook() {
        bundle = null;
        LinearLayout page = sheetPage("Cài đặt sách", null, null);
        sheetNote(page, "Sách này không còn trong thư viện.");
        page.addView(designButton("Về thư viện", R.drawable.library, 1, v -> host.show(LIBRARY)));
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
        LinearLayout page = sheetPage("Cài đặt sách", "Xong", host::sheetBack);
        TextView bookTitle = Ui.serif(host, book.title, 22, Ui.TEXT);
        bookTitle.setLineSpacing(0, 1.15f);
        page.addView(bookTitle);
        if (book.author != null && !book.author.trim().isEmpty()) {
            TextView author = Ui.text(host, book.author, 12.5f, Ui.MUTED);
            author.setPadding(0, Ui.dp(host, 4), 0, Ui.dp(host, 4));
            page.addView(author);
        }

        sheetSection(page, "Ngôn ngữ");
        settingRow(page, R.drawable.languages, "Ngôn ngữ",
                viLanguage(source) + " → " + viLanguage(target),
                v -> host.openBookSheet("languages", book, SETTINGS_SHEET));
        if (same) sheetNote(page, "Ngôn ngữ gốc và ngôn ngữ dịch trùng nhau · bỏ qua bản dịch");

        sheetSection(page, "Giọng đọc");
        if (Language.VI.equals(target)) {
            if (p().voiceList().isEmpty()) {
                sheetNote(page, "Chưa cài giọng tiếng Việt.");
                settingRow(page, R.drawable.headphone, "Quản lý model", "Chưa cài",
                        v -> host.openBookSheet("models", book, SETTINGS_SHEET));
            } else {
                String chosen = p().bookVoice(settings);
                settingRow(page, R.drawable.mic, "Chọn giọng đọc", voiceLabel(chosen), v -> {
                    if (p().book() != null && p().book().id == book.id)
                        host.openBookSheet("narrator", book, SETTINGS_SHEET);
                    else Ui.toast(host, "Mở sách này để đổi giọng đọc.");
                });
                settingRow(page, R.drawable.headphone, "Model giọng đọc", bundle.activeModelName,
                        v -> host.openBookSheet("models", book, SETTINGS_SHEET));
            }
        } else {
            settingRow(page, R.drawable.mic, "Giọng đọc", "Android TTS",
                    v -> host.openBookSheet("narrator", book, SETTINGS_SHEET));
        }

        sheetSection(page, "Chế độ đọc");
        String[] modes = {"Gốc", viLanguage(target), "Song ngữ"};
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
            sheetNote(page, "Trùng ngôn ngữ gốc nên hiển thị bản gốc.");

        sheetSection(page, "Tốc độ phát");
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

        sheetSection(page, "Âm thanh nền");
        JSONArray music = settings.optJSONArray("music");
        int tracks = music == null ? 0 : music.length();
        sheetNote(page, tracks + " bản nhạc cho sách này.");
        page.addView(designButton("Nhạc có sẵn", R.drawable.music_note, 0, v -> {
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
                    Ui.toast(host, "Đã lưu danh sách nhạc nền.");
                    host.refreshSheet();
                }, failure -> Ui.toast(host, "Không thể lưu cài đặt: dữ liệu cài đặt bị lỗi."));
            });
        }));
        page.addView(designButton("Thêm nhạc từ máy", R.drawable.music_note, 0, v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("audio/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            host.pendingMusicBook = book.id;
            host.startActivityForResult(intent, REQUEST_BOOK_MUSIC);
        }));
        page.addView(switchRow("Lặp lại danh sách", settings.optBoolean("musicLoop", true),
                value -> {
                    saveBookSetting(book, "musicLoop", value);
                    if (p().book() != null && p().book().id == book.id) p().setMusicLoop(value);
                }));

        sheetSection(page, "Dịch & phát âm");
        settingRow(page, R.drawable.edit, "Hồ sơ dịch", profileSummary(bundle.settings),
                v -> host.openBookSheet("profile", book, SETTINGS_SHEET));
        int glossaryCount = bundle.glossaryCount;
        settingRow(page, R.drawable.book_open, "Thuật ngữ", glossaryCount + " mục",
                v -> host.openBookSheet("glossary", book, SETTINGS_SHEET));
        int nameCount = bundle.nameCount;
        settingRow(page, R.drawable.mic, "Phát âm tên riêng",
                nameCount == 0 ? "Chưa có" : nameCount + " mục",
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
            Ui.toast(host, "Đã lưu danh sách nhạc nền.");
            host.refreshSheet();
        }, failure -> Ui.toast(host, "Không thể lưu cài đặt: dữ liệu cài đặt bị lỗi."));
    }

    void aboutDialog() {
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = Ui.dialogBody(host);
        TextView copy = Ui.text(host, "ReadIt 1.0 · After Dark\n"
                + "Dịch bằng Gemini với khóa của bạn, đọc bằng VieNeu ngay trên máy.\n\n"
                + "Gemini là nhãn hiệu của Google. VieNeu-TTS được cấp phép theo Apache-2.0.", 14.5f, Ui.MUTED);
        copy.setLineSpacing(Ui.dp(host, 4), 1.18f);
        body.addView(copy, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView close = Ui.sheetButton(host, "Đóng", 0, Ui.STYLE_PRIMARY,
                v -> { if (ref[0] != null) ref[0].dismiss(); });
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        closeParams.topMargin = Ui.dp(host, 18);
        body.addView(close, closeParams);
        ref[0] = Ui.sheet(host, "Về ReadIt", body);
    }

    void licensesDialog() {
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = Ui.dialogBody(host);
        TextView copy = Ui.text(host, "Be Vietnam Pro và Lora được cấp phép theo SIL Open Font License 1.1.\n\n"
                + "Bộ biểu tượng nét mảnh theo Lucide (Giấy phép ISC).\n\n"
                + "Thông báo đầy đủ nằm trong fonts/NOTICE.txt và fonts/OFL-*.txt trong ứng dụng.\n\n"
                + BuiltinMusic.credits() + "\n"
                + "Ảnh bìa và minh họa nội dung thuộc bản quyền của các chủ sở hữu tương ứng. Chúng chỉ được "
                + "tải về cho sách bạn nhập và lưu trong bộ nhớ riêng của ứng dụng.", 14, Ui.MUTED);
        copy.setLineSpacing(Ui.dp(host, 4), 1.18f);
        body.addView(copy, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView close = Ui.sheetButton(host, "Đóng", 0, Ui.STYLE_PRIMARY,
                v -> { if (ref[0] != null) ref[0].dismiss(); });
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        closeParams.topMargin = Ui.dp(host, 18);
        body.addView(close, closeParams);
        ref[0] = Ui.sheet(host, "Phông chữ, biểu tượng & giấy phép", body);
    }

    void showSoundMix() {
        final Playback pb = p();
        if (pb == null || pb.book() == null || repo() == null) {
            Ui.toast(host, "Mở một cuốn sách để trộn âm thanh nền.");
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
            Ui.toast(host, "Mở một cuốn sách để trộn âm thanh nền.");
            return;
        }
        if (soundDialog != null) soundDialog.dismiss();
        List<String> playlist = new ArrayList<>();
        JSONArray array = settings.optJSONArray("music");
        if (array != null) for (int i = 0; i < array.length(); i++) playlist.add(array.optString(i));
        float musicVolume = (float) settings.optDouble("musicVolume", 0.25);
        final boolean[] loop = {settings.optBoolean("musicLoop", true)};

        LinearLayout body = Ui.column(host);

        TextView narrationTitle = Ui.text(host, "Giọng đọc", 16, Ui.TEXT);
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
        narrationSlider.setContentDescription("Âm lượng giọng đọc");
        narrationSlider.setMinimumHeight(Ui.dp(host, 48));
        LinearLayout.LayoutParams narrationSliderParams = new LinearLayout.LayoutParams(0, Ui.dp(host, 48), 1);
        narrationSliderParams.leftMargin = Ui.dp(host, 12);
        narrationSliderParams.rightMargin = Ui.dp(host, 12);
        narration.addView(narrationSlider, narrationSliderParams);
        narration.addView(narrationValue, new LinearLayout.LayoutParams(Ui.dp(host, 46),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        body.addView(narration);

        TextView musicTitle = Ui.text(host, "Nhạc nền", 16, Ui.TEXT);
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
        musicSlider.setContentDescription("Âm lượng nhạc nền");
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
        TextView duckTitle = Ui.text(host, "Giảm nhạc khi đọc", 15, Ui.TEXT);
        duckTitle.setTypeface(Ui.sans(host, 720));
        duckText.addView(duckTitle);
        TextView duckSub = Ui.text(host, "Giữ giọng kể rõ hơn", 13, Ui.MUTED);
        duckText.addView(duckSub);
        duck.addView(duckText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        MixSwitch duckSwitch = new MixSwitch(host);
        duckSwitch.setLabel("Giảm nhạc khi đọc");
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
        TextView soundtrack = Ui.text(host, "Danh sách nhạc", 16, Ui.TEXT);
        soundtrack.setTypeface(Ui.sans(host, 780));
        soundtrackHead.addView(soundtrack, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView importButton = Ui.text(host, "Thêm nhạc", 14, Ui.PEACH);
        importButton.setTypeface(Ui.sans(host, 720));
        importButton.setGravity(Gravity.CENTER);
        importButton.setMinHeight(Ui.dp(host, 48));
        importButton.setMinWidth(Ui.dp(host, 48));
        importButton.setPadding(Ui.dp(host, 8), 0, Ui.dp(host, 4), 0);
        importButton.setBackground(Ui.ripple(host, Color.TRANSPARENT, 12));
        importButton.setFocusable(true);
        importButton.setContentDescription("Nhập tệp âm thanh nền");
        importButton.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("audio/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            host.startActivityForResult(intent, REQUEST_MUSIC);
        });
        soundtrackHead.addView(importButton);
        body.addView(soundtrackHead);
        body.addView(designButton("Chọn nhạc có sẵn", R.drawable.music_note, 0, v ->
                chooseBuiltinMusic(playlist, values -> {
                    if (p() != null) p().setMusic(values, loop[0], chosenVolume[0]);
                    host.handler.postDelayed(host::showSoundMix, 350);
                })));

        if (playlist.isEmpty()) {
            TextView empty = Ui.text(host, "Chưa có nhạc nền. Nhập tệp âm thanh để phát cùng giọng kể.",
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
                track.addView(Ui.icon(host, R.drawable.play, "Phát " + p().musicTrackName(i),
                        activeTrack ? Ui.PEACH : Ui.MUTED, 48, v -> {
                            if (p() != null) p().playMusicTrack(index);
                            host.handler.postDelayed(host::showSoundMix, 300);
                        }));
                track.setContentDescription("Phát " + p().musicTrackName(i) + ", nhấn giữ để xóa");
                track.setOnClickListener(v -> {
                    if (p() != null) p().playMusicTrack(index);
                    host.handler.postDelayed(host::showSoundMix, 300);
                });
                track.setOnLongClickListener(v -> {
                    Ui.confirm(host, "Xóa bản nhạc?", p().musicTrackName(index), "Xóa", () -> {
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
        TextView loopLabel = Ui.text(host, "Lặp danh sách nhạc", 15, Ui.TEXT);
        loopRow.addView(loopLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        MixSwitch loopSwitch = new MixSwitch(host);
        loopSwitch.setLabel("Lặp danh sách nhạc");
        loopLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        loopSwitch.setChecked(loop[0]);
        loopSwitch.listener(value -> {
            loop[0] = value;
            if (p() != null) p().setMusic(playlist, value, chosenVolume[0]);
        });
        loopRow.addView(loopSwitch, new LinearLayout.LayoutParams(Ui.dp(host, 56), Ui.dp(host, 48)));
        body.addView(loopRow);

        soundDialog = Ui.sheet(host, "Trộn âm thanh", body);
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
        body.addView(Ui.sheetButton(host, "Lưu", 0, Ui.STYLE_PRIMARY, v -> {
            List<String> values = new ArrayList<>(playlist);
            for (int i = 0; i < BuiltinMusic.TRACKS.length; i++) {
                String uri = BuiltinMusic.TRACKS[i].uri();
                if (selected[i] && !values.contains(uri)) values.add(uri);
                else if (!selected[i]) while (values.remove(uri)) { }
            }
            dialog[0].dismiss();
            save.accept(values);
        }));
        dialog[0] = Ui.sheet(host, "Nhạc có sẵn", body);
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
