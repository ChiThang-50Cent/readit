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

import java.util.Locale;

/** App settings screen with book-specific entries. */
final class SettingsScreen extends ScreenBase {
    SettingsScreen(Reader host) {
        super(host);
    }

    private ReaderRepository.SettingsSummary summary;

    void build() {
        if (p() == null || repo() == null) {
            addRoot(messagePage("Đang khởi động…"));
            return;
        }
        final Playback pb = p();
        final Library.BookRow book = pb.book();
        final Library.ChapterRow chapter = pb.chapter();
        final int token = ++loadToken;
        addRoot(messagePage("Đang tải cài đặt…"));
        repo().settingsSummary(book, chapter, pb.models(), pb.mode(), pb.voiceId(), data -> {
            if (!alive() || host.screen != SETTINGS || token != loadToken) return;
            summary = data;
            render(data);
        }, failure -> {
            if (alive() && host.screen == SETTINGS && token == loadToken)
                addRoot(messagePage("Không thể tải cài đặt."));
        });
    }

    private int loadToken;

    private void render(ReaderRepository.SettingsSummary summary) {
        Library.BookRow book = p() == null ? null : p().book();
        LinearLayout page = Ui.column(host);
        page.setBackgroundColor(Ui.BG);
        page.setPadding(host.insetLeft + Ui.dp(host, 20), host.insetTop + Ui.dp(host, 12),
                host.insetRight + Ui.dp(host, 20), host.insetBottom + Ui.dp(host, 28));
        addRoot(Ui.scroll(host, page));
        TextView title = Ui.text(host, "Cài đặt", 30, Ui.TEXT);
        title.setTypeface(Ui.sans(host, 800));
        title.setLetterSpacing(-0.04f);
        page.addView(title);
        page.addView(Ui.spacer(host, 6));

        String narrationLanguage = summary.narrationLanguage;
        String targetLanguage = summary.targetLanguage;
        String voiceValue = !Language.VI.equals(narrationLanguage) ? "Android TTS" : voiceLabel(p().voiceId());

        // Book-specific settings sit in their own card so they are not mistaken for app defaults.
        if (p().book() != null) {
            settingGroup(page, "Sách đang đọc");
            LinearLayout card = Ui.column(host);
            card.setBackground(Ui.background(host, Ui.PANEL, 16));
            card.setPadding(Ui.dp(host, 14), Ui.dp(host, 4), Ui.dp(host, 14), Ui.dp(host, 4));
            TextView bookTitle = Ui.sans(host, shortBookTitle(p().book()), 15, Ui.TEXT, 720);
            bookTitle.setSingleLine(true);
            bookTitle.setEllipsize(TextUtils.TruncateAt.END);
            bookTitle.setPadding(0, Ui.dp(host, 10), 0, Ui.dp(host, 2));
            card.addView(bookTitle);
            String languageValue = summary.languageSummary;
            settingRow(card, R.drawable.languages, "Ngôn ngữ", languageValue, v -> host.openSheet("languages", SETTINGS));
            settingRow(card, R.drawable.book_open, "Chế độ đọc", viModeName(p().mode(), targetLanguage),
                    v -> host.modeDialog());
            settingRow(card, R.drawable.edit, "Hồ sơ dịch", summary.profileSummary, v -> host.openSheet("profile", SETTINGS));
            settingRow(card, R.drawable.book_open, "Thuật ngữ", summary.glossaryCount + " mục",
                    v -> host.openSheet("glossary", SETTINGS));
            int pronunciations = summary.pronunciationCount;
            settingRow(card, R.drawable.mic, "Phát âm", pronunciations == 0 ? "Không có" : pronunciations + " mục",
                    v -> host.openSheet("dictionary", SETTINGS));
            int bookmarks = summary.bookmarkCount;
            settingRow(card, R.drawable.bookmark_outline, "Dấu trang và ghi chú",
                    bookmarks == 0 ? "Chưa có" : bookmarks + " mục", v -> host.bookmarksForBook());
            settingRow(card, R.drawable.tune, "Tất cả cài đặt sách", "",
                    v -> host.openBookSheet("book", p().book(), SETTINGS));
            page.addView(card);
        }

        settingGroup(page, "Nghe sách");
        settingRow(page, R.drawable.mic, "Giọng đọc", voiceValue, v -> host.openSheet("narrator", SETTINGS));
        settingRow(page, R.drawable.headphone, "Model giọng đọc", summary.activeModelName,
                v -> host.openSheet("models", SETTINGS));
        settingRow(page, R.drawable.gauge, "Tốc độ", speedText(p().speed()), v -> host.settingsSpeedSheet());
        String musicValue = "Tắt";
        if (p().musicTrackCount() > 0) {
            musicValue = p().musicTrackName(p().currentMusicIndex());
            if (musicValue == null || musicValue.isEmpty())
                musicValue = p().musicTrackCount() == 1 ? "1 bản nhạc" : p().musicTrackCount() + " bản nhạc";
        }
        settingRow(page, R.drawable.music_note, "Âm thanh nền", musicValue, v -> host.showSoundMix());

        settingGroup(page, "Đọc");
        settingRow(page, R.drawable.text, "Chữ và giao diện", Math.round(host.readingSize()) + " px",
                v -> host.openSheet("reading", SETTINGS));
        addAutoRetrySetting(page);

        settingGroup(page, "Dữ liệu");
        settingRow(page, R.drawable.key, "Gemini API",
                p().gemini() != null && p().gemini().configured() ? "Đã kết nối" : "Chưa đặt",
                v -> host.openSheet("api", SETTINGS));
        settingRow(page, R.drawable.chart, "Chi phí và hạn mức", "", v -> host.openSheet("budget", SETTINGS));
        settingRow(page, R.drawable.download, "Tải ngoại tuyến", host.downloadSummary(),
                v -> host.openSheet("downloads", SETTINGS));
        settingRow(page, R.drawable.folder, "Bộ nhớ và sao lưu", "", v -> {
            if (repo() == null) return;
            repo().storageStats(stats -> {
                if (!alive() || host.screen != SETTINGS) return;
                host.storageSheet(stats.used, stats.total, stats.free);
            });
        });

        settingGroup(page, "Giới thiệu");
        settingRow(page, R.drawable.book, "Về ReadIt", "1.0", v -> host.aboutDialog());
        settingRow(page, R.drawable.text, "Phông chữ, biểu tượng & giấy phép", "", v -> host.licensesDialog());
        page.addView(Ui.spacer(host, 16));
    }
}
