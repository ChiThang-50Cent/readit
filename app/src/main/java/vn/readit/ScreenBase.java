package vn.readit;

import static vn.readit.Strings.tr;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Layout;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.List;
import java.util.function.Consumer;

/** Shared view builders and formatting facade inherited by every Reader screen class. */
abstract class ScreenBase {
    static final int LIBRARY = Reader.LIBRARY, DOWNLOADS = Reader.DOWNLOADS, SETTINGS = Reader.SETTINGS,
            BOOK = Reader.BOOK, READER = Reader.READER, PLAYER = Reader.PLAYER,
            SETTINGS_SHEET = Reader.SETTINGS_SHEET;
    static final int DOWNLOAD_FILTER_ALL = Reader.DOWNLOAD_FILTER_ALL,
            DOWNLOAD_FILTER_ACTIVE = Reader.DOWNLOAD_FILTER_ACTIVE;
    static final int REQUEST_FILE = Reader.REQUEST_FILE, REQUEST_MODEL_ZIP = Reader.REQUEST_MODEL_ZIP,
            REQUEST_EXPORT = Reader.REQUEST_EXPORT, REQUEST_IMPORT = Reader.REQUEST_IMPORT,
            REQUEST_MUSIC = Reader.REQUEST_MUSIC, REQUEST_BOOK_MUSIC = Reader.REQUEST_BOOK_MUSIC;
    final Reader host;

    ScreenBase(Reader host) {
        this.host = host;
    }

    final Playback p() { return host.playback(); }

    final ReaderRepository repo() { return host.repository(); }

    boolean alive() { return host.alive(); }

    String errorText(Throwable error) {
        String code = ErrorCodes.code(error);
        return code + " · " + ErrorCodes.message(code);
    }

    static String shortBookTitle(Library.BookRow book) {
        return book == null ? "" : ReaderFormat.shortTitle(book.title);
    }

    static String chapterDisplay(String chapter) { return ReaderFormat.chapterDisplay(chapter); }
    static String chapterShort(String chapter) { return ReaderFormat.chapterShort(chapter); }
    static String partOfChapter(String chapter) { return ReaderFormat.partOfChapter(chapter); }
    static String bookAuthorLine(Library.BookRow book) { return ReaderFormat.bookAuthorLine(book); }
    static String spanText(long millis) { return ReaderFormat.spanText(millis); }
    int toDp(int px) { return ReaderFormat.toDp(px, host.getResources().getDisplayMetrics().density); }
    static String languageName(String code) { return ReaderFormat.languageName(code); }
    static String modeName(String mode, String targetLang) { return ReaderFormat.modeName(mode, targetLang); }
    static String registerName(String register) { return ReaderFormat.registerName(register); }
    static String packKind(String kind) { return ReaderFormat.packKind(kind); }
    static String breakable(String value) { return ReaderFormat.breakable(value); }
    static String speedText(float value) { return ReaderFormat.speedText(value); }
    static String themeLabel(int theme) { return ReaderFormat.themeLabel(theme); }
    static String targetLanguageLabel(String code) { return ReaderFormat.targetLanguageLabel(code); }
    static String packOf(String voiceId) { return ReaderFormat.packOf(voiceId); }
    static String titleCase(String value) { return ReaderFormat.titleCase(value); }
    static String scopeValue(int position) { return ReaderFormat.scopeValue(position); }

    void sheetBack() { host.sheetBack(); }

    LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
    }

    private static final String SHEET_HEADER = "sheet-header";

    View messagePage(String message) {
        LinearLayout column = Ui.column(host);
        column.setGravity(Gravity.CENTER);
        column.setPadding(Ui.dp(host, 24), Ui.dp(host, 60), Ui.dp(host, 24), Ui.dp(host, 24));
        TextView label = Ui.text(host, message, 16, Ui.MUTED);
        label.setGravity(Gravity.CENTER);
        column.addView(label);
        return column;
    }

    ScrollView pageScroll(LinearLayout page) {
        ScrollView scroll = Ui.scroll(host, page);
        scroll.setBackgroundColor(Ui.BG);
        return scroll;
    }

    /** Shows this view as the whole screen, replacing a loading or error page. */
    void addRoot(View view) {
        host.content.removeAllViews();
        host.content.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    LinearLayout readingProgress(long position, long total) {
        LinearLayout line = Ui.row(host);
        line.setMinimumHeight(Ui.dp(host, 22));
        TextView left = Ui.text(host, "", 12, Ui.MUTED);
        left.setTypeface(Ui.sans(host, 550));
        line.addView(left);
        Ui.Meter track = Ui.meter(host, 4);
        track.colors(Ui.TRACK, Ui.PEACH);
        LinearLayout.LayoutParams trackParams = new LinearLayout.LayoutParams(0, Ui.dp(host, 4), 1);
        trackParams.leftMargin = Ui.dp(host, 10);
        trackParams.rightMargin = Ui.dp(host, 10);
        line.addView(track, trackParams);
        TextView right = Ui.text(host, "", 12, Ui.MUTED);
        right.setTypeface(Ui.sans(host, 550));
        line.addView(right);
        bindReadingProgress(line, position, total);
        return line;
    }

    void bindReadingProgress(LinearLayout line, long position, long total) {
        ((TextView) line.getChildAt(0)).setText(Ui.time(position));
        ((Ui.Meter) line.getChildAt(1)).setFraction(total <= 0 ? 0f
                : Math.max(0f, Math.min(1f, position / (float) total)));
        ((TextView) line.getChildAt(2)).setText(Ui.time(total));
    }

    void compactAction(TextView button) {
        button.setTextSize(14);
        button.setGravity(Gravity.CENTER);
        button.setPadding(Ui.dp(host, 6), 0, Ui.dp(host, 6), 0);
        android.graphics.drawable.Drawable icon = button.getCompoundDrawables()[0];
        if (icon != null) {
            icon.setBounds(0, 0, Ui.dp(host, 16), Ui.dp(host, 16));
            button.setCompoundDrawables(icon, null, null, null);
        }
        button.setCompoundDrawablePadding(Ui.dp(host, 6));
        button.setSingleLine(true);
        button.setEllipsize(TextUtils.TruncateAt.END);
    }

    TextView designButton(String label, int icon, int style, View.OnClickListener click) {
        // style: 0 secondary, 1 primary, 2 danger, 3 link
        int color = style == 1 ? Ui.PEACH_INK : style == 2 ? 0xffffa9ac : style == 3 ? Ui.PEACH : Ui.TEXT;
        int background = style == 1 ? Ui.PEACH : style == 2 ? 0xff45272e
                : style == 3 ? Color.TRANSPARENT : Ui.PANEL;
        TextView button = Ui.text(host, label, 15, color);
        button.setTypeface(Ui.sans(host, 600));
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(Ui.dp(host, 48));
        button.setMinWidth(Ui.dp(host, 48));
        button.setPadding(Ui.dp(host, style == 3 ? 10 : 18), Ui.dp(host, 10),
                Ui.dp(host, style == 3 ? 10 : 18), Ui.dp(host, 10));
        button.setMaxLines(2);
        if (icon != 0) {
            button.setCompoundDrawablesWithIntrinsicBounds(icon, 0, 0, 0);
            button.setCompoundDrawableTintList(ColorStateList.valueOf(color));
            button.setCompoundDrawablePadding(Ui.dp(host, 9));
        }
        button.setBackground(Ui.ripple(host, background, style == 1 ? 16 : 12));
        button.setOnClickListener(click);
        button.setFocusable(true);
        return button;
    }

    TextView badge(String label, int textColor, int backgroundColor) {
        TextView pill = Ui.text(host, label, 12, textColor);
        pill.setTypeface(Ui.sans(host, 650));
        pill.setPadding(Ui.dp(host, 9), Ui.dp(host, 4), Ui.dp(host, 9), Ui.dp(host, 4));
        pill.setBackground(Ui.background(host, backgroundColor, 12));
        return pill;
    }

    void addDivider(LinearLayout parent) {
        View divider = new View(host);
        divider.setBackgroundColor(Ui.LINE);
        parent.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
    }

    LinearLayout switchRow(String label, boolean checked, Consumer<Boolean> listener) {
        LinearLayout row = Ui.row(host);
        row.setMinimumHeight(Ui.dp(host, 56));
        row.setPadding(0, Ui.dp(host, 8), 0, Ui.dp(host, 8));
        TextView name = Ui.text(host, label, 14, Ui.TEXT);
        name.setTypeface(Ui.sans(host, 560));
        name.setMaxLines(2);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        MixSwitch toggle = new MixSwitch(host);
        toggle.setLabel(label);
        toggle.setChecked(checked);
        if (listener != null) toggle.listener(listener);
        LinearLayout.LayoutParams toggleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        toggleParams.leftMargin = Ui.dp(host, 12);
        row.addView(toggle, toggleParams);
        row.setTag(toggle);
        row.setOnClickListener(v -> toggle.performClick());
        return row;
    }

    static boolean switchChecked(View row) {
        Object tag = row == null ? null : row.getTag();
        return tag instanceof MixSwitch && ((MixSwitch) tag).isChecked();
    }

    TextView choiceChip(String label, boolean selected) {
        TextView chip = Ui.text(host, label, 13.5f, selected ? Ui.PEACH : Ui.TEXT);
        chip.setTypeface(Ui.sans(host, selected ? 700 : 560));
        chip.setGravity(Gravity.CENTER);
        chip.setMinHeight(Ui.dp(host, 48));
        chip.setMaxLines(2);
        chip.setPadding(Ui.dp(host, 10), Ui.dp(host, 10), Ui.dp(host, 10), Ui.dp(host, 10));
        chip.setBackground(Ui.ripple(host, selected ? Ui.SOFT : Ui.PANEL, 12));
        return chip;
    }

    void choices(LinearLayout page, String[] labels, int selected, Consumer<Integer> pick) {
        choices(page, labels, selected, null, pick);
    }

    void choices(LinearLayout page, String[] labels, int selected, boolean[] enabled,
                         Consumer<Integer> pick) {
        for (int row = 0; row < labels.length; row += 2) {
            LinearLayout line = Ui.row(host);
            for (int column = 0; column < 2; column++) {
                int index = row + column;
                if (index >= labels.length) {
                    line.addView(Ui.spacer(host, 1), new LinearLayout.LayoutParams(0, 1, 1));
                    continue;
                }
                TextView chip = choiceChip(labels[index], index == selected);
                final int value = index;
                Ui.radioSemantics(chip, index == selected);
                if (enabled != null && !enabled[index]) {
                    chip.setEnabled(false);
                    chip.setAlpha(0.38f);
                } else chip.setOnClickListener(v -> pick.accept(value));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                params.leftMargin = Ui.dp(host, column == 0 ? 0 : 8);
                params.rightMargin = Ui.dp(host, column == 0 ? 8 : 0);
                params.topMargin = Ui.dp(host, row == 0 ? 0 : 8);
                line.addView(chip, params);
            }
            page.addView(line);
        }
    }

    void segmented(LinearLayout page, String[] labels, int selected, Consumer<Integer> pick) {
        LinearLayout seg = Ui.row(host);
        seg.setBackground(Ui.background(host, Ui.PANEL, 15));
        seg.setPadding(Ui.dp(host, 4), Ui.dp(host, 4), Ui.dp(host, 4), Ui.dp(host, 4));
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            TextView item = Ui.text(host, labels[i], 12, i == selected ? Ui.PEACH : Ui.TEXT);
            item.setTypeface(Ui.sans(host, i == selected ? 700 : 560));
            item.setGravity(Gravity.CENTER);
            item.setMaxLines(2);
            item.setMinHeight(Ui.dp(host, 48));
            item.setPadding(Ui.dp(host, 3), Ui.dp(host, 4), Ui.dp(host, 3), Ui.dp(host, 4));
            item.setBackground(Ui.ripple(host, i == selected ? Ui.SOFT : Color.TRANSPARENT, 12));
            Ui.radioSemantics(item, i == selected);
            item.setOnClickListener(v -> pick.accept(index));
            LinearLayout.LayoutParams itemParams = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            if (i > 0) itemParams.leftMargin = Ui.dp(host, 3);
            seg.addView(item, itemParams);
        }
        LinearLayout.LayoutParams outer = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        outer.topMargin = Ui.dp(host, 8);
        outer.bottomMargin = Ui.dp(host, 12);
        page.addView(seg, outer);
    }

    void choiceRows(LinearLayout page, String[] labels, int selected, Consumer<Integer> pick) {
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            LinearLayout row = Ui.row(host);
            row.setMinimumHeight(Ui.dp(host, 52));
            row.setPadding(Ui.dp(host, 2), Ui.dp(host, 8), Ui.dp(host, 2), Ui.dp(host, 8));
            row.addView(Ui.radio(host, i == selected), new LinearLayout.LayoutParams(Ui.dp(host, 20), Ui.dp(host, 20)));
            Ui.radioSemantics(row, i == selected);
            TextView text = Ui.text(host, labels[i], 14, i == selected ? Ui.PEACH : Ui.TEXT);
            text.setTypeface(Ui.sans(host, i == selected ? 650 : 540));
            LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            textParams.leftMargin = Ui.dp(host, 12);
            row.addView(text, textParams);
            row.setBackground(Ui.ripple(host, Color.TRANSPARENT, 12));
            row.setOnClickListener(v -> pick.accept(index));
            page.addView(row);
            addDivider(page);
        }
    }

    void kvBlock(LinearLayout page, String label, String value) {
        if (value == null || value.isEmpty()) return;
        LinearLayout block = Ui.column(host);
        block.setPadding(0, Ui.dp(host, 8), 0, Ui.dp(host, 8));
        TextView name = Ui.text(host, label, 12, Ui.MUTED);
        block.addView(name);
        TextView val = Ui.text(host, breakable(value), 13.5f, Ui.TEXT);
        val.setTypeface(Ui.sans(host, 560));
        val.setPadding(0, Ui.dp(host, 2), 0, 0);
        val.setLineSpacing(0, 1.18f);
        val.setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE);
        block.addView(val);
        page.addView(block);
    }

    void sheetNote(LinearLayout page, String text) {
        TextView note = Ui.text(host, text, 13, Ui.MUTED);
        note.setLineSpacing(0, 1.15f);
        note.setPadding(0, Ui.dp(host, 2), 0, Ui.dp(host, 10));
        page.addView(note);
    }

    void sheetLabel(LinearLayout page, String label) {
        TextView header = Ui.text(host, label, 13.5f, Ui.PEACH);
        header.setTypeface(Ui.sans(host, 760));
        header.setPadding(0, Ui.dp(host, 18), 0, Ui.dp(host, 6));
        page.addView(header);
    }

    void sheetSection(LinearLayout page, String label) {
        TextView header = Ui.text(host, label, 14.5f, Ui.PEACH);
        header.setTypeface(Ui.sans(host, 780));
        header.setLetterSpacing(0.01f);
        header.setPadding(0, Ui.dp(host, 26), 0, Ui.dp(host, 6));
        page.addView(header);
    }

    void infoSheet(String title, String text) {
        LinearLayout body = Ui.dialogBody(host);
        TextView copy = Ui.text(host, text, 14.5f, Ui.TEXT);
        copy.setLineSpacing(Ui.dp(host, 3), 1.15f);
        body.addView(copy, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.sheet(host, title, body);
    }

    void finishSheet(LinearLayout page) {
        LinearLayout root = Ui.column(host);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(0, host.insetTop, 0, 0);
        addSheetHeader(root, page);
        ScrollView scroll = Ui.scroll(host, page);
        scroll.setBackgroundColor(Ui.BG);
        // Keep the nav-bar inset on the viewport itself so the last row always rests above it.
        scroll.setPadding(0, 0, 0, host.insetBottom);
        scroll.setClipToPadding(true);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        addRoot(root);
    }

    void finishDocked(LinearLayout page, View dock) {
        LinearLayout root = Ui.column(host);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(0, host.insetTop, 0, 0);
        addSheetHeader(root, page);
        ScrollView scroll = Ui.scroll(host, page);
        scroll.setBackgroundColor(Ui.BG);
        scroll.setClipToPadding(true);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        host.pageDock = null;
        if (dock != null) {
            View line = new View(host);
            line.setBackgroundColor(Ui.LINE);
            root.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
            LinearLayout bar = Ui.column(host);
            bar.setBackgroundColor(Ui.PANEL);
            bar.setPadding(Ui.dp(host, 20), Ui.dp(host, 10),
                    Ui.dp(host, 20), host.insetBottom + Ui.dp(host, 14));
            bar.addView(dock, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            host.pageDock = bar;
        }
        addRoot(root);
    }

    void addSheetHeader(LinearLayout root, LinearLayout page) {
        View bar = page.getChildCount() > 0 ? page.getChildAt(0) : null;
        if (bar == null || !SHEET_HEADER.equals(bar.getTag())) return;
        page.removeViewAt(0);
        bar.setPadding(page.getPaddingLeft(), 0, page.getPaddingRight(), 0);
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    LinearLayout sheetPage(String title, String info) {
        return sheetPage(title, null, null, info);
    }

    LinearLayout sheetPage(String title, String action, Runnable actionClick) {
        return sheetPage(title, action, actionClick, null);
    }

    LinearLayout sheetPage(String title, String action, Runnable actionClick, String info) {
        LinearLayout page = Ui.column(host);
        page.setBackgroundColor(Ui.BG);
        page.setPadding(Ui.dp(host, 20), Ui.dp(host, 4), Ui.dp(host, 20),
                Ui.dp(host, 20));
        LinearLayout bar = Ui.row(host);
        bar.setTag(SHEET_HEADER);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Ui.BG);
        bar.setMinimumHeight(Ui.dp(host, 56));
        bar.addView(Ui.icon(host, R.drawable.arrow, tr(R.string.back), Ui.TEXT, 48, v -> sheetBack()));
        TextView heading = Ui.text(host, title, 17, Ui.TEXT);
        heading.setTypeface(Ui.sans(host, 700));
        heading.setGravity(Gravity.CENTER);
        heading.setMaxLines(2);
        heading.setPadding(Ui.dp(host, 4), 0, Ui.dp(host, 4), 0);
        bar.addView(heading, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (action != null) {
            TextView button = Ui.text(host, action, 14, Ui.PEACH);
            button.setTypeface(Ui.sans(host, 700));
            button.setGravity(Gravity.CENTER);
            button.setMinHeight(Ui.dp(host, 48));
            button.setMinWidth(Ui.dp(host, 48));
            button.setPadding(Ui.dp(host, 10), Ui.dp(host, 8), Ui.dp(host, 4), Ui.dp(host, 8));
            button.setOnClickListener(v -> actionClick.run());
            bar.addView(button);
        } else if (info != null) {
            bar.addView(Ui.icon(host, R.drawable.info, tr(R.string.common_explain), Ui.MUTED, 48, v -> infoSheet(title, info)));
        } else {
            View blank = new View(host);
            bar.addView(blank, new LinearLayout.LayoutParams(Ui.dp(host, 48), Ui.dp(host, 48)));
        }
        page.addView(bar);
        page.addView(Ui.spacer(host, 8));
        return page;
    }

    View mixDivider() {
        View divider = new View(host);
        divider.setBackgroundColor(0xff3b393f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1);
        params.topMargin = Ui.dp(host, 12);
        params.bottomMargin = Ui.dp(host, 12);
        divider.setLayoutParams(params);
        return divider;
    }

    View readerSeekControl(int seconds, boolean forward, int color, Runnable action) {
        FrameLayout layout = new FrameLayout(host);
        SeekControl control = new SeekControl(host, seconds, forward, color, v -> action.run());
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.dp(host, 40), Ui.dp(host, 40));
        lp.gravity = Gravity.CENTER;
        control.setClickable(false);
        control.setFocusable(false);
        control.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        layout.addView(control, lp);
        layout.setClickable(true);
        layout.setFocusable(true);
        layout.setBackground(Ui.rippleOval(host, Color.TRANSPARENT));
        layout.setContentDescription(tr(forward ? R.string.skip_forward : R.string.skip_back, seconds));
        layout.setOnClickListener(v -> action.run());
        layout.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(host, 48), Ui.dp(host, 48)));
        return layout;
    }

    String voiceLabel(String id) {
        Playback pb = p();
        if (pb == null) return tr(R.string.not_selected);
        String name = pb.voiceName(id);
        return name == null || name.isEmpty() ? tr(R.string.not_selected) : name;
    }

    void addAutoRetrySetting(LinearLayout page) {
        addSwitch(page, tr(R.string.common_auto_retry), "settings", "autoRetryTranslation");
        sheetNote(page, tr(R.string.common_auto_retry_note));
    }

    void addAutoFollowSetting(LinearLayout page) {
        addSwitch(page, tr(R.string.common_auto_follow), "ui", "autoFollow");
    }

    void addSwitch(LinearLayout page, String label, String store, String key) {
        android.content.SharedPreferences prefs = host.getSharedPreferences(store, 0);
        LinearLayout row = Ui.row(host);
        row.setMinimumHeight(Ui.dp(host, 56));
        row.addView(Ui.text(host, label, 14, Ui.TEXT), weight());
        MixSwitch toggle = new MixSwitch(host);
        toggle.setLabel(label);
        toggle.setChecked(prefs.getBoolean(key, true));
        toggle.listener(on -> prefs.edit().putBoolean(key, on).apply());
        row.addView(toggle);
        Ui.clickable(row, toggle::performClick);
        page.addView(row);
    }


    void settingGroup(LinearLayout page, String label) {
        TextView header = Ui.text(host, label, 13, Ui.PEACH);
        header.setTypeface(Ui.sans(host, 700));
        header.setLetterSpacing(0.01f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = Ui.dp(host, 22);
        params.bottomMargin = Ui.dp(host, 4);
        page.addView(header, params);
    }

    void settingRow(LinearLayout page, int icon, String label, String value, View.OnClickListener click) {
        LinearLayout row = Ui.row(host);
        row.setMinimumHeight(Ui.dp(host, 56));
        row.setPadding(0, Ui.dp(host, 10), 0, Ui.dp(host, 10));
        if (icon != 0) {
            ImageView image = new ImageView(host);
            image.setImageResource(icon);
            image.setColorFilter(Ui.PEACH);
            LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(Ui.dp(host, 22), Ui.dp(host, 22));
            iconParams.rightMargin = Ui.dp(host, 12);
            row.addView(image, iconParams);
        }
        TextView name = Ui.text(host, label, 15, Ui.TEXT);
        name.setTypeface(Ui.sans(host, 560));
        name.setMaxLines(2);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (value != null && !value.isEmpty()) {
            TextView val = Ui.text(host, value, 12.5f, Ui.MUTED);
            val.setGravity(Gravity.END);
            val.setMaxLines(2);
            val.setEllipsize(TextUtils.TruncateAt.END);
            val.setMaxWidth(Ui.dp(host, 124));
            LinearLayout.LayoutParams valueParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            valueParams.leftMargin = Ui.dp(host, 10);
            row.addView(val, valueParams);
        }
        ImageView chevron = new ImageView(host);
        chevron.setImageResource(R.drawable.chevron_right);
        chevron.setColorFilter(Ui.MUTED);
        LinearLayout.LayoutParams chevronParams = new LinearLayout.LayoutParams(Ui.dp(host, 16), Ui.dp(host, 16));
        chevronParams.leftMargin = Ui.dp(host, 6);
        row.addView(chevron, chevronParams);
        row.setBackground(Ui.ripple(host, Color.TRANSPARENT, 12));
        row.setOnClickListener(click);
        page.addView(row);
        addDivider(page);
    }
}
