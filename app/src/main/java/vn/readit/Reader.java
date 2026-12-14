package vn.readit;

import android.app.AlertDialog;
import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.BackgroundColorSpan;
import android.text.style.ClickableSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** The whole app shell: Library, Book, Reader, Player, Downloads and Settings. */
public final class Reader extends Activity {
    static final int REQUEST_FILE = 1;
    static final int REQUEST_MODEL_ZIP = 2;
    static final int REQUEST_EXPORT = 3;
    static final int REQUEST_IMPORT = 4;
    static final int REQUEST_MUSIC = 5;

    private static final int LIBRARY = 0, DOWNLOADS = 1, SETTINGS = 2, BOOK = 3, READER = 4, PLAYER = 5;

    private Playback player;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private FrameLayout content;
    private LinearLayout shell, mini, nav;
    private TextView miniTitle, miniSub;
    private ImageButton miniPlay;
    private int screen = LIBRARY;
    private long screenBook;
    private long downloadBook;
    private int libraryCount = -1;
    private boolean immersive, pendingPlay;

    private ScrollView readerScroll;
    private TextView readerChapter, readerText, readerStatus, readerVoice, readerPosition;
    private ImageButton readerPlay, readerPrev, readerNext;
    private ProgressBar readerProgress;
    private int lastSentence = -1, lastPassage = -1;
    private String lastText;
    private float downX, downY;
    private long downAt;
    private boolean moved;

    private TextView playerTitle, playerChapter, playerStatus, playerText, playerSpeed, playerSleep, playerVoice;
    private ImageButton playerPlay;
    private ProgressBar playerProgress;

    private LinearLayout downloadsJobs;
    private Consumer<Uri> pendingUri;
    private Consumer<List<Uri>> pendingMusic;
    private final Runnable downloadsTicker = new Runnable() {
        @Override public void run() {
            if (screen != DOWNLOADS || player == null) return;
            refreshDownloads();
            handler.postDelayed(this, 1500);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.PANEL);
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        shell = Ui.column(this);
        shell.setBackgroundColor(Ui.BG);
        shell.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        content = new FrameLayout(this);
        shell.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        mini = buildMini();
        shell.addView(mini);
        nav = buildNav();
        shell.addView(nav);
        setContentView(shell);
        bindService(new Intent(this, Playback.class), connection, BIND_AUTO_CREATE);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 9);
        }
        receive(getIntent());
    }

    private final android.content.ServiceConnection connection = new android.content.ServiceConnection() {
        @Override public void onServiceConnected(android.content.ComponentName name, android.os.IBinder binder) {
            player = ((Playback.Binding) binder).get();
            player.listener = Reader.this::onPlayerChanged;
            player.refreshVoices();
            show(screen == PLAYER ? PLAYER : LIBRARY);
        }
        @Override public void onServiceDisconnected(android.content.ComponentName name) { player = null; }
    };

    private Library library() { return player == null ? null : player.library; }

    private void onPlayerChanged() {
        updateMini();
        if (screen == READER && readerText == null && player != null && player.book != null) {
            show(READER);
            return;
        }
        if (screen == PLAYER && playerTitle == null && player != null && player.book != null) {
            show(PLAYER);
            return;
        }
        if (screen == READER) updateReader();
        else if (screen == PLAYER) updatePlayer();
        else if (screen == LIBRARY && player != null && player.library != null) {
            int count = player.library.books().size();
            if (libraryCount >= 0 && count != libraryCount) show(LIBRARY);
        }
        else if (screen == BOOK) {
            // The chapter list does not change during playback; only the resume marker moves.
        }
        if (pendingPlay && player != null && player.book != null && !player.loading) {
            pendingPlay = false;
            player.play();
        }
    }

    // ------------------------------------------------------------------- navigation

    private void show(int target) {
        if (player == null) return;
        if (screen == DOWNLOADS) handler.removeCallbacks(downloadsTicker);
        if (screen == READER) applyImmersive(false);
        screen = target;
        content.removeAllViews();
        switch (target) {
            case LIBRARY: buildLibrary(); break;
            case DOWNLOADS: buildDownloads(); break;
            case SETTINGS: buildSettings(); break;
            case BOOK: buildBook(); break;
            case READER: buildReader(); updateReader(); break;
            case PLAYER: buildPlayer(); updatePlayer(); break;
            default: buildLibrary();
        }
        updateNav();
        updateMini();
    }

    private void updateNav() {
        for (int i = 0; i < nav.getChildCount(); i++) {
            View child = nav.getChildAt(i);
            if (!(child instanceof LinearLayout)) continue;
            LinearLayout item = (LinearLayout) child;
            int selected = i;
            boolean active = (screen == LIBRARY && selected == 0) || (screen == DOWNLOADS && selected == 1)
                    || (screen == SETTINGS && selected == 2) || (screen == BOOK && selected == 0)
                    || (screen == READER && selected == 0) || (screen == PLAYER && selected == 0);
            int color = active ? Ui.GOLD : Ui.MUTED;
            for (int c = 0; c < item.getChildCount(); c++) {
                View label = item.getChildAt(c);
                if (label instanceof TextView) ((TextView) label).setTextColor(color);
                if (label instanceof ImageView) ((ImageView) label).setColorFilter(color);
            }
        }
    }

    private LinearLayout buildNav() {
        LinearLayout bar = Ui.row(this);
        bar.setBackgroundColor(Ui.PANEL);
        bar.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 6));
        bar.addView(navItem("Library", R.drawable.library, () -> show(LIBRARY)), weight());
        bar.addView(navItem("Downloads", R.drawable.download, () -> show(DOWNLOADS)), weight());
        bar.addView(navItem("Settings", R.drawable.tune, () -> show(SETTINGS)), weight());
        return bar;
    }

    private LinearLayout navItem(String label, int icon, Runnable click) {
        LinearLayout item = Ui.column(this);
        item.setGravity(Gravity.CENTER);
        item.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 6));
        item.setMinimumHeight(Ui.dp(this, 60));
        ImageView image = new ImageView(this);
        image.setImageResource(icon);
        image.setColorFilter(Ui.MUTED);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        item.addView(image, new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24)));
        TextView text = Ui.text(this, label, 12, Ui.MUTED);
        text.setGravity(Gravity.CENTER);
        text.setPadding(0, Ui.dp(this, 4), 0, 0);
        item.addView(text);
        item.setContentDescription(label);
        item.setBackground(Ui.ripple(this, Color.TRANSPARENT, 16));
        item.setOnClickListener(v -> click.run());
        return item;
    }

    private LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
    }

    private LinearLayout buildMini() {
        LinearLayout bar = Ui.row(this);
        bar.setBackgroundColor(Ui.PANEL2);
        bar.setPadding(Ui.dp(this, 12), Ui.dp(this, 7), Ui.dp(this, 8), Ui.dp(this, 7));
        bar.setVisibility(View.GONE);
        View art = new View(this);
        art.setBackground(Ui.background(this, Ui.GOLD, 8));
        bar.addView(art, new LinearLayout.LayoutParams(Ui.dp(this, 38), Ui.dp(this, 38)));
        LinearLayout info = Ui.column(this);
        info.setPadding(Ui.dp(this, 10), 0, 0, 0);
        miniTitle = Ui.text(this, "", 14, Ui.TEXT);
        miniTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        miniSub = Ui.text(this, "", 11, Ui.MUTED);
        info.addView(miniTitle);
        info.addView(miniSub);
        bar.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        miniPlay = Ui.icon(this, R.drawable.play, "Play", Ui.GOLD, 40, v -> {
            if (player != null) player.toggle();
        });
        bar.addView(miniPlay);
        bar.setOnClickListener(v -> show(PLAYER));
        return bar;
    }

    private void updateMini() {
        if (mini == null) return;
        if (player == null || player.book == null) {
            mini.setVisibility(View.GONE);
            return;
        }
        mini.setVisibility(View.VISIBLE);
        miniTitle.setText(player.book.title);
        miniSub.setText(player.chapter == null ? "" : player.chapter.title);
        int icon = player.playing && !player.paused ? R.drawable.pause : R.drawable.play;
        miniPlay.setImageResource(icon);
        miniPlay.setContentDescription(player.playing && !player.paused ? "Pause" : "Play");
    }

    // --------------------------------------------------------------------- library

    private LinearLayout page() {
        LinearLayout column = Ui.column(this);
        column.setPadding(Ui.dp(this, 20), Ui.dp(this, 16), Ui.dp(this, 20), Ui.dp(this, 28));
        return column;
    }

    private void setPage(LinearLayout column) {
        content.addView(Ui.scroll(this, column), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void buildLibrary() {
        Library lib = library();
        if (lib == null) {
            setPage(messagePage("Starting…"));
            return;
        }
        LinearLayout column = page();
        setPage(column);
        LinearLayout header = Ui.row(this);
        LinearLayout titles = Ui.column(this);
        TextView brand = Ui.title(this, "ReadIt", 30);
        brand.setTypeface(Typeface.create("serif", Typeface.BOLD));
        titles.addView(brand);
        titles.addView(Ui.text(this, "English stories, Vietnamese narration", 13, Ui.MUTED));
        header.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        header.addView(Ui.button(this, "Import", R.drawable.add, true, v -> importMenu()));
        column.addView(header);

        List<Library.BookRow> books = lib.books();
        libraryCount = books.size();
        if (books.isEmpty()) {
            LinearLayout empty = Ui.column(this);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, Ui.dp(this, 80), 0, Ui.dp(this, 40));
            empty.addView(Ui.text(this, "Your library is empty", 20, Ui.TEXT));
            empty.addView(Ui.text(this, "Import a web link, EPUB, TXT or HTML file.", 14, Ui.MUTED));
            empty.addView(Ui.button(this, "Import a story", R.drawable.add, true, v -> importMenu()));
            column.addView(empty);
            return;
        }
        Library.BookRow recent = books.get(0);
        Library.ResumeRow resume = lib.resume(recent.id);
        List<Library.ChapterRow> recentChapters = lib.chapters(recent.id);
        LinearLayout continueCard = Ui.row(this);
        continueCard.setBackground(Ui.background(this, Ui.PANEL, 18));
        continueCard.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14));
        continueCard.addView(Ui.cover(this, recent, 64, 92, 10));
        LinearLayout continueInfo = Ui.column(this);
        continueInfo.setPadding(Ui.dp(this, 14), 0, 0, 0);
        continueInfo.addView(Ui.text(this, "Continue reading", 13, Ui.GOLD));
        continueInfo.addView(Ui.title(this, recent.title, 17));
        String chapterName = "Start";
        if (resume != null) for (Library.ChapterRow chapter : recentChapters)
            if (chapter.id == resume.chapterId) chapterName = chapter.title;
        continueInfo.addView(Ui.text(this, chapterName, 12, Ui.MUTED));
        continueCard.addView(continueInfo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        continueCard.addView(Ui.button(this, "Read", R.drawable.play, true,
                v -> read(recent.id, resume == null ? 0 : resume.chapterId)));
        Ui.add(column, continueCard, 18);

        TextView section = Ui.title(this, "Library", 20);
        Ui.add(column, section, 28);
        Ui.add(column, Ui.text(this, books.size() + (books.size() == 1 ? " book" : " books"), 13, Ui.MUTED), 4);
        LinearLayout grid = Ui.column(this);
        for (int i = 0; i < books.size(); i += 2) {
            LinearLayout row = Ui.row(this);
            row.setGravity(Gravity.TOP);
            row.addView(bookCard(books.get(i)), new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (i + 1 < books.size()) {
                LinearLayout spacer = Ui.column(this);
                spacer.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 14), 1));
                row.addView(spacer, new LinearLayout.LayoutParams(Ui.dp(this, 14), 1));
                row.addView(bookCard(books.get(i + 1)), new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            } else {
                row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
            }
            Ui.add(grid, row, 16);
        }
        column.addView(grid);
    }

    private View bookCard(Library.BookRow book) {
        LinearLayout card = Ui.column(this);
        Library lib = library();
        List<Library.ChapterRow> chapters = lib == null ? Collections.emptyList() : lib.chapters(book.id);
        Library.ResumeRow resume = lib == null ? null : lib.resume(book.id);
        View cover = Ui.cover(this, book, 150, 210, 14);
        LinearLayout coverWrap = Ui.column(this);
        coverWrap.addView(cover);
        card.addView(coverWrap);
        TextView title = Ui.title(this, book.title, 15);
        title.setMaxLines(2);
        card.addView(title);
        String meta = chapters.size() + (chapters.size() == 1 ? " chapter" : " chapters");
        if (resume != null) {
            int index = 1;
            for (Library.ChapterRow chapter : chapters) if (chapter.id == resume.chapterId) index = chapter.index + 1;
            meta += " · chapter " + index;
        }
        card.addView(Ui.text(this, meta, 11, Ui.MUTED));
        card.setOnClickListener(v -> {
            screenBook = book.id;
            show(BOOK);
        });
        card.setOnLongClickListener(v -> {
            Ui.confirm(this, "Remove " + book.title + "?",
                    "Chapters, translations, audio and notes for this book are deleted.", "Remove", () -> {
                        try {
                            lib.deleteBook(book.id);
                            if (player != null && player.book != null && player.book.id == book.id) player.closeBook();
                            show(LIBRARY);
                        } catch (RuntimeException e) {
                            Ui.toast(this, "Could not remove this book.");
                        }
                    });
            return true;
        });
        return card;
    }

    // ------------------------------------------------------------------------ book

    private void buildBook() {
        Library lib = library();
        Library.BookRow book = lib == null ? null : lib.book(screenBook);
        if (book == null) {
            setPage(messagePage("This book is no longer available."));
            return;
        }
        LinearLayout column = page();
        setPage(column);
        column.addView(topBar(book.title, () -> show(LIBRARY), null));
        LinearLayout header = Ui.row(this);
        header.setGravity(Gravity.TOP);
        header.addView(Ui.cover(this, book, 110, 155, 12));
        LinearLayout info = Ui.column(this);
        info.setPadding(Ui.dp(this, 16), 0, 0, 0);
        info.addView(Ui.title(this, book.title, 22));
        if (book.author != null && !book.author.isEmpty()) info.addView(Ui.text(this, book.author, 13, Ui.MUTED));
        info.addView(Ui.text(this, kindLabel(book) + " · " + Ui.size(lib.bookSize(book.id)), 12, Ui.MUTED));
        info.addView(Ui.text(this, lib.chapters(book.id).size() + " chapters · "
                + lib.translationCount(book.id) + " translated · " + lib.audioCount(book.id) + " audio segments",
                12, Ui.MUTED));
        header.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Ui.add(column, header, 8);

        Library.ResumeRow resume = lib.resume(book.id);
        LinearLayout actions = Ui.row(this);
        String readLabel = resume == null ? "Start reading" : "Continue";
        actions.addView(Ui.button(this, readLabel, R.drawable.play, true,
                v -> read(book.id, resume == null ? 0 : resume.chapterId)), weight());
        actions.addView(Ui.button(this, "Download", R.drawable.download, false, v -> {
            downloadBook = book.id;
            show(DOWNLOADS);
        }), weight());
        Ui.add(column, actions, 16);
        LinearLayout actions2 = Ui.row(this);
        actions2.addView(Ui.button(this, "Bookmarks", R.drawable.bookmark, false,
                v -> bookmarksDialog(book)), weight());
        actions2.addView(Ui.button(this, "Glossary", R.drawable.text, false,
                v -> glossaryDialog(book)), weight());
        Ui.add(column, actions2, 8);
        LinearLayout actions3 = Ui.row(this);
        actions3.addView(Ui.button(this, "Book settings", R.drawable.tune, false,
                v -> bookSettingsDialog(book)), weight());
        actions3.addView(Ui.button(this, "Delete", R.drawable.trash, false, v -> Ui.confirm(this,
                "Delete " + book.title + "?", "This removes the book, its translations and audio.", "Delete", () -> {
                    lib.deleteBook(book.id);
                    if (player.book != null && player.book.id == book.id) player.closeBook();
                    show(LIBRARY);
                })), weight());
        Ui.add(column, actions3, 8);

        JSONObject settings = lib.settings(book);
        String next = settings.optString("nextUrl", "");
        if (!next.isEmpty()) {
            Ui.add(column, Ui.button(this, "Fetch next chapter", R.drawable.download, false, v -> {
                AlertDialog progress = Ui.progress(this, "Fetching", "Downloading the next chapter…");
                new Thread(() -> {
                    try {
                        Library.ChapterRow chapter = Importer.addNextChapter(lib, book);
                        handler.post(() -> {
                            progress.dismiss();
                            if (chapter == null) Ui.toast(this, "There is no next chapter.");
                            show(BOOK);
                        });
                    } catch (Exception e) {
                        handler.post(() -> {
                            progress.dismiss();
                            Ui.toast(this, e.getMessage());
                        });
                    }
                }, "fetch-next").start();
            }), 12);
        }

        Ui.section(column, "Chapters");
        List<Library.ChapterRow> chapters = lib.chapters(book.id);
        for (Library.ChapterRow chapter : chapters) {
            LinearLayout row = Ui.row(this);
            row.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
            LinearLayout text = Ui.column(this);
            text.addView(Ui.text(this, chapter.title, 15, Ui.TEXT));
            String meta = chapter.index + 1 + " · " + (chapter.sourceRevision == null ? "" : chapter.sourceRevision.substring(0, 8));
            text.addView(Ui.text(this, meta, 11, Ui.MUTED));
            row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (lib.translationCount(book.id) > 0) row.addView(Ui.pill(this, "VI", Ui.SKY, null));
            row.setOnClickListener(v -> read(book.id, chapter.id));
            column.addView(row);
            View divider = new View(this);
            divider.setBackgroundColor(Ui.LINE);
            column.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        }
    }

    private String kindLabel(Library.BookRow book) {
        if ("web".equals(book.kind)) return "Web";
        if ("epub".equals(book.kind)) return "EPUB";
        if ("html".equals(book.kind)) return "HTML";
        return "Text";
    }

    private void read(long bookId, long chapterId) {
        if (player == null) return;
        screenBook = bookId;
        boolean changed = player.book == null || player.book.id != bookId
                || (chapterId != 0 && (player.chapter == null || player.chapter.id != chapterId));
        if (changed) player.openBook(bookId, chapterId);
        show(READER);
    }

    // ---------------------------------------------------------------------- reader

    private LinearLayout topBar(String title, Runnable back, Runnable menu) {
        LinearLayout bar = Ui.row(this);
        if (back != null) bar.addView(Ui.icon(this, R.drawable.arrow, "Back", Ui.TEXT, 44, v -> back.run()));
        TextView label = Ui.text(this, title, 15, Ui.TEXT);
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER);
        bar.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (menu != null) bar.addView(Ui.icon(this, R.drawable.tune, "More", Ui.TEXT, 44, v -> menu.run()));
        else bar.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        return bar;
    }

    private void buildReader() {
        if (player == null || player.book == null) {
            setPage(messagePage("Opening book…"));
            return;
        }
        int theme = Ui.theme(this);
        int background = themeBackground(theme);
        int ink = themeText(theme);
        content.setBackgroundColor(background);
        LinearLayout page = Ui.column(this);
        page.setBackgroundColor(background);
        page.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), 0);
        content.addView(page, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout bar = topBar(player.chapterTitle(), () -> show(BOOK), () -> readerMenu());
        bar.addView(Ui.icon(this, R.drawable.toc, "Chapters", ink, 40, v -> chapterList()), 1);
        tint(bar, ink);
        page.addView(bar);
        readerScroll = new ScrollView(this);
        readerScroll.setFillViewport(true);
        readerScroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = Ui.column(this);
        body.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 60));
        readerScroll.addView(body);
        page.addView(readerScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        readerChapter = Ui.serif(this, "", 26, ink);
        readerChapter.setTypeface(Typeface.create("serif", Typeface.BOLD));
        body.addView(readerChapter);
        TextView modeLabel = Ui.text(this, "", 12, theme == Ui.THEME_LIGHT ? 0xff8a5a12
                : theme == Ui.THEME_SEPIA ? 0xff7a4b18 : Ui.SKY);
        modeLabel.setId(android.R.id.text1);
        body.addView(modeLabel);
        readerText = Ui.serif(this, "", readingSize(), ink);
        readerText.setLineSpacing(0, lineSpacing());
        readerText.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        readerText.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
        readerText.setLongClickable(true);
        readerText.setOnTouchListener(this::readingTouch);
        readerText.setOnLongClickListener(v -> {
            passageMenu();
            return true;
        });
        body.addView(readerText);
        readerStatus = Ui.text(this, "", 13, Ui.GOLD);
        readerStatus.setGravity(Gravity.CENTER);
        readerStatus.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        page.addView(readerStatus);

        LinearLayout dock = Ui.column(this);
        dock.setBackgroundColor(background);
        dock.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 8));
        LinearLayout info = Ui.row(this);
        readerVoice = Ui.button(this, "", R.drawable.headphone, false, v -> voiceDialog());
        readerVoice.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        readerVoice.setSingleLine(true);
        readerVoice.setEllipsize(android.text.TextUtils.TruncateAt.END);
        readerVoice.setTextColor(ink);
        readerVoice.setBackground(Ui.background(this, theme == Ui.THEME_LIGHT ? 0xffe9dfcb
                : theme == Ui.THEME_SEPIA ? 0xffe4d3af : Ui.PANEL, 20));
        info.addView(readerVoice, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        readerPosition = Ui.text(this, "", 12, theme == Ui.THEME_LIGHT || theme == Ui.THEME_SEPIA
                ? 0xff6b5c46 : Ui.MUTED);
        info.addView(readerPosition);
        dock.addView(info);
        readerProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        readerProgress.setMax(1000);
        readerProgress.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.GOLD));
        readerProgress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(
                theme == Ui.THEME_LIGHT || theme == Ui.THEME_SEPIA ? 0xffcbbfa8 : Ui.LINE));
        dock.addView(dockLine(readerProgress));
        LinearLayout controls = Ui.row(this);
        controls.setGravity(Gravity.CENTER);
        TextView playerButton = Ui.button(this, "Player", R.drawable.headphone, false, v -> show(PLAYER));
        playerButton.setTextColor(ink);
        playerButton.setBackground(Ui.background(this, theme == Ui.THEME_LIGHT ? 0xffe9dfcb
                : theme == Ui.THEME_SEPIA ? 0xffe4d3af : Ui.PANEL, 20));
        controls.addView(playerButton, new LinearLayout.LayoutParams(Ui.dp(this, 92), Ui.dp(this, 48)));
        controls.addView(Ui.flexibleSpace(this));
        readerPrev = Ui.icon(this, R.drawable.previous, "Previous sentence", ink, 44,
                v -> player.previousSentence());
        controls.addView(readerPrev);
        readerPlay = Ui.icon(this, R.drawable.play, "Play", Ui.GOLD, 58, v -> player.toggle());
        controls.addView(readerPlay);
        readerNext = Ui.icon(this, R.drawable.next, "Next sentence", ink, 44, v -> player.nextSentence());
        controls.addView(readerNext);
        controls.addView(Ui.flexibleSpace(this));
        TextView speed = Ui.button(this, Ui.speed(player.speed), 0, false, v -> speedDialog());
        speed.setTextColor(ink);
        speed.setBackground(Ui.background(this, theme == Ui.THEME_LIGHT ? 0xffe9dfcb
                : theme == Ui.THEME_SEPIA ? 0xffe4d3af : Ui.PANEL, 20));
        speed.setId(android.R.id.text2);
        controls.addView(speed, new LinearLayout.LayoutParams(Ui.dp(this, 70), Ui.dp(this, 48)));
        dock.addView(controls);
        page.addView(dock);
    }

    private LinearLayout dockLine(View view) {
        LinearLayout line = Ui.column(this);
        line.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 2));
        line.addView(view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 4)));
        return line;
    }

    private boolean readingTouch(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                downAt = System.currentTimeMillis();
                moved = false;
                return false;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(event.getX() - downX) > Ui.dp(this, 8)
                        || Math.abs(event.getY() - downY) > Ui.dp(this, 8)) moved = true;
                return false;
            case MotionEvent.ACTION_UP:
                if (!moved && System.currentTimeMillis() - downAt < 500) sentenceAt(view, event.getX(), event.getY());
                return false;
            default:
                return false;
        }
    }

    private void sentenceAt(View view, float x, float y) {
        if (player == null || player.view == null) return;
        TextView text = (TextView) view;
        android.text.Layout layout = text.getLayout();
        if (layout == null) return;
        int line = layout.getLineForVertical((int) Math.max(0, y - text.getTotalPaddingTop()));
        int offset = layout.getOffsetForHorizontal(line, Math.max(0, x - text.getTotalPaddingLeft()));
        for (int i = 0; i < player.view.sentences.size(); i++) {
            Passages.Sentence sentence = player.view.sentences.get(i);
            if (offset >= sentence.start && offset <= sentence.end) {
                player.seekTo(player.passageIndex, i, 0);
                player.play();
                return;
            }
        }
    }

    private void updateReader() {
        if (readerText == null || player == null) return;
        if (player.book == null) {
            readerStatus.setText("Opening book…");
            return;
        }
        int theme = Ui.theme(this);
        int ink = themeText(theme);
        readerText.setTextColor(ink);
        readerChapter.setTextColor(ink);
        readerChapter.setText(player.chapterTitle());
        long stamp = player.book.id * 31 + player.passageIndex * 17L + player.sentenceIndex;
        Reading.View view = player.view;
        if (view != null) {
            String label;
            if (view.translated) label = player.mode.equals(Reading.BILINGUAL) ? "Bilingual" : "Vietnamese";
            else if (player.mode.equals(Reading.VIETNAMESE))
                label = "Original · translation appears when you play";
            else label = "Original";
            TextView mode = findViewById(android.R.id.text1);
            if (mode != null) mode.setText(label);
            SpannableString span = new SpannableString(view.text);
            int start = -1, end = -1;
            if (player.sentenceIndex >= 0 && player.sentenceIndex < view.sentences.size()) {
                Passages.Sentence sentence = view.sentences.get(player.sentenceIndex);
                start = Math.max(0, Math.min(span.length(), sentence.start));
                end = Math.max(start, Math.min(span.length(), sentence.end));
            }
            if (start >= 0 && end > start) {
                span.setSpan(new BackgroundColorSpan(theme == Ui.THEME_LIGHT || theme == Ui.THEME_SEPIA
                        ? 0x55e0b25a : 0x55ffcf9a), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                span.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            boolean textChanged = lastText == null || !lastText.equals(view.text);
            readerText.setText(span);
            lastText = view.text;
            if (textChanged || lastPassage != player.passageIndex) {
                lastPassage = player.passageIndex;
                lastSentence = -1;
                readerScroll.scrollTo(0, 0);
            }
            if (start >= 0 && (lastSentence != player.sentenceIndex || player.playing)) {
                lastSentence = player.sentenceIndex;
                final int offset = start;
                readerText.post(() -> scrollToOffset(offset));
            }
        }
        boolean active = player.playing && !player.paused;
        readerPlay.setImageResource(active ? R.drawable.pause : R.drawable.play);
        readerPlay.setContentDescription(active ? "Pause" : "Play");
        readerVoice.setText(player.voiceName(player.voiceId));
        readerStatus.setText(player.status);
        readerStatus.setTextColor(theme == Ui.THEME_LIGHT || theme == Ui.THEME_SEPIA ? 0xff8a5a12 : Ui.GOLD);
        readerStatus.setVisibility(player.status.isEmpty() ? View.GONE : View.VISIBLE);
        int progress = (int) Math.round(player.chapterProgress() * 1000);
        readerProgress.setProgress(progress);
        int chapter = player.chapterIndex + 1;
        readerPosition.setText(chapter + "/" + Math.max(1, player.chapters.size()) + " · " + (progress / 10) + "%");
        TextView speed = findViewById(android.R.id.text2);
        if (speed != null) speed.setText(Ui.speed(player.speed));
        readerPrev.setAlpha(player.passageIndex > 0 || player.sentenceIndex > 0 ? 1f : 0.35f);
        readerNext.setAlpha(1f);
        // Avoid rebuilding the page on every tick; the stamp variable keeps the compiler honest.
        if (stamp == Long.MIN_VALUE) lastSentence = -1;
    }

    private void tint(View view, int color) {
        if (view instanceof TextView) ((TextView) view).setTextColor(color);
        else if (view instanceof ImageButton) ((ImageButton) view).setColorFilter(color);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) tint(group.getChildAt(i), color);
        }
    }

    private void scrollToOffset(int offset) {
        if (readerText == null || readerScroll == null) return;
        android.text.Layout layout = readerText.getLayout();
        if (layout == null || offset > readerText.length()) return;
        int line = layout.getLineForOffset(offset);
        int y = readerText.getTop() + layout.getLineTop(line);
        int height = readerScroll.getHeight();
        if (y < readerScroll.getScrollY() || y + Ui.dp(this, 140) > readerScroll.getScrollY() + height) {
            readerScroll.smoothScrollTo(0, Math.max(0, y - Ui.dp(this, 60)));
        }
    }

    private int themeBackground(int theme) {
        switch (theme) {
            case Ui.THEME_AMOLED: return 0xff000000;
            case Ui.THEME_LIGHT: return 0xfff7f2e7;
            case Ui.THEME_SEPIA: return 0xfff0e2c6;
            default: return Ui.BG;
        }
    }

    private int themeText(int theme) {
        return theme == Ui.THEME_LIGHT || theme == Ui.THEME_SEPIA ? 0xff201d18 : 0xfff2f0fa;
    }

    private float readingSize() {
        return getSharedPreferences("ui", 0).getFloat("font", 20f);
    }

    private float lineSpacing() {
        return getSharedPreferences("ui", 0).getFloat("spacing", 1.25f);
    }

    // ------------------------------------------------------------------ reader menu

    private void readerMenu() {
        if (player == null) return;
        List<String> items = new ArrayList<>();
        items.add("Chapters");
        items.add("Reading preferences");
        items.add("Translation mode");
        items.add("Bookmarks and notes");
        items.add("Book settings");
        items.add("Translation for this passage");
        items.add("Sleep timer");
        items.add("Immersive mode");
        Ui.choose(this, "Reader", items, which -> {
            switch (which) {
                case 0: chapterList(); break;
                case 1: readingPreferences(); break;
                case 2: modeDialog(); break;
                case 3: bookmarksDialog(player.book); break;
                case 4: bookSettingsDialog(player.book); break;
                case 5: passageMenu(); break;
                case 6: sleepDialog(); break;
                case 7: applyImmersive(!immersive); break;
            }
        });
    }

    private void modeDialog() {
        List<String> items = List.of("Original", "Vietnamese", "Bilingual");
        Ui.choose(this, "Translation mode", items, which -> {
            player.setMode(which == 0 ? Reading.ORIGINAL : which == 1 ? Reading.VIETNAMESE : Reading.BILINGUAL);
            show(READER);
        });
    }

    private void readingPreferences() {
        if (player == null) return;
        int theme = Ui.theme(this);
        float font = readingSize();
        float spacing = lineSpacing();
        LinearLayout body = Ui.dialogBody(this);
        Ui.section(body, "Theme");
        LinearLayout themes = Ui.row(this);
        String[] names = {"Dark", "AMOLED", "Light", "Sepia"};
        for (int i = 0; i < names.length; i++) {
            final int value = i;
            TextView button = Ui.button(this, names[i], 0, theme == i, v -> {
                getSharedPreferences("ui", 0).edit().putInt("theme", value).apply();
                show(READER);
                Ui.toast(this, "Theme saved.");
            });
            themes.addView(button, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        body.addView(themes);
        Ui.section(body, "Font size");
        TextView fontLabel = Ui.text(this, Math.round(font) + " pt", 13, Ui.MUTED);
        body.addView(fontLabel);
        SeekBar fontBar = Ui.slider(this, 14, 30, font, new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float value = 14 + progress * 0.16f;
                fontLabel.setText(Math.round(value) + " pt");
                getSharedPreferences("ui", 0).edit().putFloat("font", value).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) { show(READER); }
        });
        body.addView(fontBar);
        Ui.section(body, "Line spacing");
        SeekBar spacingBar = Ui.slider(this, 1.0f, 2.0f, spacing, new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                getSharedPreferences("ui", 0).edit().putFloat("spacing", 1.0f + progress * 0.01f).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) { show(READER); }
        });
        body.addView(spacingBar);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Reading preferences")
                .setView(Ui.scroll(this, body)).setPositiveButton("Done", (d, w) -> show(READER)).create();
        dialog.show();
    }

    private void passageMenu() {
        if (player == null || player.book == null) return;
        List<String> items = List.of("Retranslate this passage", "Edit translation",
                "Regenerate this passage's audio", "Add bookmark", "Add a note", "Copy passage text",
                "Translation mode");
        Ui.choose(this, "This passage", items, which -> {
            switch (which) {
                case 0: player.retranslateCurrent(); break;
                case 1: editTranslation(); break;
                case 2: player.regenerateCurrentAudio(); break;
                case 3: addBookmark(false); break;
                case 4: addBookmark(true); break;
                case 5: copyPassage(); break;
                case 6: modeDialog(); break;
            }
        });
    }

    private void editTranslation() {
        if (player == null) return;
        String current = player.currentTranslation();
        if (current == null) current = "";
        Ui.prompt(this, "Edit translation", "Vietnamese text for this passage", current, true, false, value -> {
            if (value.isEmpty()) {
                Ui.toast(this, "Translation cannot be empty.");
                return;
            }
            player.editCurrentTranslation(value);
            updateReader();
        });
    }

    private void addBookmark(boolean withNote) {
        if (player == null || player.book == null || player.chapter == null) return;
        Runnable add = () -> {
            int offset = 0;
            if (player.view != null && player.sentenceIndex >= 0
                    && player.sentenceIndex < player.view.sentences.size())
                offset = player.view.sentences.get(player.sentenceIndex).start;
            String note = "";
            long id = player.library.addBookmark(player.book.id, player.chapter.id, player.passageIndex,
                    player.sentenceIndex, offset, note);
            Ui.toast(this, "Bookmark added.");
            if (withNote) noteBookmark(id);
        };
        if (withNote) {
            Ui.prompt(this, "Add a note", "Note", "", true, false, value -> {
                int offset = 0;
                if (player.view != null && player.sentenceIndex >= 0
                        && player.sentenceIndex < player.view.sentences.size())
                    offset = player.view.sentences.get(player.sentenceIndex).start;
                player.library.addBookmark(player.book.id, player.chapter.id, player.passageIndex,
                        player.sentenceIndex, offset, value);
                Ui.toast(this, "Note saved.");
            });
        } else add.run();
    }

    private void noteBookmark(long id) {
        Ui.prompt(this, "Note", "Write a note for this bookmark", "", true, false,
                value -> player.library.updateBookmarkNote(id, value));
    }

    private void copyPassage() {
        String text = player.view == null ? "" : player.view.text;
        android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
        clipboard.setPrimaryClip(ClipData.newPlainText("Passage", text));
        Ui.toast(this, "Passage copied.");
    }

    private void chapterList() {
        if (player == null || player.book == null) return;
        List<Library.ChapterRow> chapters = player.library.chapters(player.book.id);
        List<String> names = new ArrayList<>();
        for (Library.ChapterRow chapter : chapters) names.add(Ui.chapterLabel(chapter));
        Ui.choose(this, "Chapters", names, which -> {
            player.openChapter(chapters.get(which).id, 0, 0, 0);
            show(READER);
        });
    }

    private void voiceDialog() {
        if (player == null) return;
        List<String> names = new ArrayList<>();
        for (Voice voice : player.voiceList) names.add(voice.name);
        if (names.isEmpty()) {
            Models.show(this, player);
            return;
        }
        Ui.choose(this, "Narrator", names, which -> {
            player.setVoice(player.voiceList.get(which).id);
            updateReader();
        });
    }

    private void speedDialog() {
        if (player == null) return;
        LinearLayout body = Ui.dialogBody(this);
        TextView label = Ui.text(this, Ui.speed(player.speed), 20, Ui.GOLD);
        label.setGravity(Gravity.CENTER);
        body.addView(label);
        SeekBar bar = Ui.slider(this, 0.5f, 2.5f, player.speed, new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float value = 0.5f + progress * 0.02f;
                label.setText(Ui.speed(value));
                player.setSpeed(Math.round(value * 20) / 20f);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        body.addView(bar);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Playback speed")
                .setView(body).setPositiveButton("Done", null).create();
        dialog.show();
    }

    // ---------------------------------------------------------------------- player

    private void buildPlayer() {
        if (player == null || player.book == null) {
            setPage(messagePage("Nothing is playing."));
            return;
        }
        LinearLayout column = Ui.column(this);
        column.setPadding(Ui.dp(this, 20), Ui.dp(this, 10), Ui.dp(this, 20), Ui.dp(this, 24));
        setPage(column);
        column.addView(topBar("Now playing", () -> show(READER), () -> readerMenu()));
        playerTitle = Ui.title(this, "", 24);
        playerChapter = Ui.text(this, "", 13, Ui.MUTED);
        playerStatus = Ui.text(this, "", 13, Ui.GOLD);
        playerStatus.setGravity(Gravity.CENTER);
        column.addView(playerTitle);
        column.addView(playerChapter);
        column.addView(playerStatus);
        FrameLayout art = new FrameLayout(this);
        art.setBackground(Ui.background(this, Ui.PANEL2, 18));
        View cover = Ui.cover(this, player.book, 150, 210, 14);
        FrameLayout.LayoutParams coverParams = new FrameLayout.LayoutParams(Ui.dp(this, 150), Ui.dp(this, 210));
        coverParams.gravity = Gravity.CENTER;
        art.addView(cover, coverParams);
        LinearLayout.LayoutParams artParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 240));
        artParams.topMargin = Ui.dp(this, 14);
        column.addView(art, artParams);
        playerText = Ui.serif(this, "", 16, Ui.TEXT);
        playerText.setMaxLines(4);
        playerText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        playerText.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        Ui.add(column, playerText, 12);
        playerProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        playerProgress.setMax(1000);
        playerProgress.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.GOLD));
        playerProgress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Ui.LINE));
        column.addView(playerProgress);

        LinearLayout controls = Ui.row(this);
        controls.setGravity(Gravity.CENTER);
        controls.addView(Ui.flexibleSpace(this));
        controls.addView(Ui.icon(this, R.drawable.previous, "Previous sentence", Ui.TEXT, 52,
                v -> player.previousSentence()));
        playerPlay = Ui.icon(this, R.drawable.play, "Play", Ui.GOLD, 74, v -> player.toggle());
        controls.addView(playerPlay);
        controls.addView(Ui.icon(this, R.drawable.next, "Next sentence", Ui.TEXT, 52, v -> player.nextSentence()));
        controls.addView(Ui.flexibleSpace(this));
        Ui.add(column, controls, 8);
        LinearLayout seekRow = Ui.row(this);
        for (String[] seek : new String[][]{{"-30", "-30"}, {"-10", "-10"}, {"+10", "10"}, {"+30", "30"}}) {
            int seconds = Integer.parseInt(seek[1]);
            TextView jump = Ui.button(this, seek[0], 0, false, v -> player.skipSeconds(seconds));
            jump.setSingleLine(true);
            jump.setTextSize(13);
            seekRow.addView(jump, weight());
        }
        Ui.add(column, seekRow, 2);
        LinearLayout chapters = Ui.row(this);
        chapters.addView(Ui.button(this, "Previous chapter", 0, false, v -> player.previousChapter()), weight());
        chapters.addView(Ui.button(this, "Next chapter", 0, false, v -> player.nextChapter()), weight());
        Ui.add(column, chapters, 6);

        LinearLayout speedRow = Ui.row(this);
        playerSpeed = Ui.text(this, "", 14, Ui.TEXT);
        speedRow.addView(playerSpeed, new LinearLayout.LayoutParams(Ui.dp(this, 54), ViewGroup.LayoutParams.WRAP_CONTENT));
        SeekBar speedBar = Ui.slider(this, 0.5f, 2.5f, player.speed, new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                player.setSpeed(0.5f + progress * 0.02f);
                playerSpeed.setText(Ui.speed(player.speed));
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        speedRow.addView(speedBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Ui.add(column, speedRow, 10);
        LinearLayout tools = Ui.row(this);
        playerSleep = Ui.button(this, "Sleep timer", R.drawable.timer, false, v -> sleepDialog());
        tools.addView(playerSleep, weight());
        playerVoice = Ui.button(this, "Narrator", R.drawable.headphone, false, v -> voiceDialog());
        tools.addView(playerVoice, weight());
        Ui.add(column, tools, 4);
        Ui.add(column, Ui.button(this, "Background music", R.drawable.music, false, v -> musicDialog()), 4);
        Ui.add(column, Ui.text(this, "Lock-screen and Bluetooth controls use the system media session.",
                12, Ui.MUTED), 8);
    }

    private void updatePlayer() {
        if (playerTitle == null || player == null || player.book == null) return;
        playerTitle.setText(player.book.title);
        playerChapter.setText(player.chapterTitle());
        playerStatus.setText(player.status);
        playerStatus.setVisibility(player.status.isEmpty() ? View.GONE : View.VISIBLE);
        Reading.View view = player.view;
        if (view != null) {
            String text = view.text;
            if (player.sentenceIndex >= 0 && player.sentenceIndex < view.sentences.size()) {
                Passages.Sentence sentence = view.sentences.get(player.sentenceIndex);
                int start = Math.max(0, Math.min(text.length(), sentence.start - 120));
                int end = Math.min(text.length(), sentence.end + 200);
                playerText.setText(text.substring(start, end));
            } else playerText.setText(text);
        }
        boolean active = player.playing && !player.paused;
        playerPlay.setImageResource(active ? R.drawable.pause : R.drawable.play);
        playerPlay.setContentDescription(active ? "Pause" : "Play");
        playerProgress.setProgress((int) Math.round(player.chapterProgress() * 1000));
        playerSpeed.setText(Ui.speed(player.speed));
        playerSleep.setText(player.sleepAtChapterEnd() ? "Sleep: chapter end"
                : player.sleepMinutes() > 0 ? "Sleep: " + player.sleepMinutes() + " min" : "Sleep timer");
        playerVoice.setText(player.voiceName(player.voiceId));
    }

    private void sleepDialog() {
        List<String> items = List.of("Off", "5 minutes", "10 minutes", "15 minutes", "30 minutes",
                "45 minutes", "60 minutes", "End of chapter");
        Ui.choose(this, "Sleep timer", items, which -> {
            if (which == 0) player.setSleepTimer(0);
            else if (which == 7) player.setSleepAtChapterEnd(true);
            else player.setSleepTimer(new int[]{0, 5, 10, 15, 30, 45, 60}[which]);
            updatePlayer();
            Ui.toast(this, "Sleep timer set.");
        });
    }

    private void musicDialog() {
        if (player == null || player.book == null) return;
        JSONObject settings = player.library.settings(player.book);
        List<String> playlist = new ArrayList<>();
        JSONArray array = settings.optJSONArray("music");
        if (array != null) for (int i = 0; i < array.length(); i++) playlist.add(array.optString(i));
        LinearLayout body = Ui.dialogBody(this);
        TextView summary = Ui.text(this, playlist.size() + " track" + (playlist.size() == 1 ? "" : "s")
                + " selected", 14, Ui.MUTED);
        body.addView(summary);
        TextView choose = Ui.button(this, "Choose music files", R.drawable.folder, false, v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("audio/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            pendingMusic = uris -> {
                List<String> values = new ArrayList<>();
                for (Uri uri : uris) {
                    persist(uri);
                    values.add(uri.toString());
                }
                player.setMusic(values, settings.optBoolean("musicLoop", true),
                        (float) settings.optDouble("musicVolume", 0.25));
                summary.setText(values.size() + " track" + (values.size() == 1 ? "" : "s") + " selected");
                Ui.toast(this, values.size() + " track(s) selected.");
            };
            startActivityForResult(intent, REQUEST_MUSIC);
        });
        Ui.add(body, choose, 10);
        Switch loop = new Switch(this);
        loop.setText("Loop playlist");
        loop.setTextColor(Ui.TEXT);
        loop.setChecked(settings.optBoolean("musicLoop", true));
        loop.setOnCheckedChangeListener((button, checked) -> player.setMusic(playlist, checked,
                (float) settings.optDouble("musicVolume", 0.25)));
        body.addView(loop);
        TextView volumeLabel = Ui.text(this, "Music volume " + Math.round(settings.optDouble("musicVolume", 0.25) * 100) + "%",
                13, Ui.MUTED);
        body.addView(volumeLabel);
        SeekBar volume = Ui.slider(this, 0, 1, (float) settings.optDouble("musicVolume", 0.25),
                new SeekBar.OnSeekBarChangeListener() {
                    @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                        volumeLabel.setText("Music volume " + progress + "%");
                    }
                    @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                    @Override public void onStopTrackingTouch(SeekBar seekBar) {
                        player.setMusic(playlist, loop.isChecked(), seekBar.getProgress() / 100f);
                    }
                });
        body.addView(volume);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Background music")
                .setView(Ui.scroll(this, body)).setPositiveButton("Done", null).create();
        dialog.show();
    }

    // ------------------------------------------------------------------- downloads

    private void buildDownloads() {
        Library lib = library();
        if (lib == null) {
            setPage(messagePage("Starting…"));
            return;
        }
        LinearLayout column = page();
        setPage(column);
        LinearLayout header = Ui.row(this);
        header.addView(Ui.title(this, "Downloads", 28), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        header.addView(Ui.button(this, "New download", R.drawable.download, true, v -> newDownload(null)));
        column.addView(header);
        column.addView(Ui.text(this, "Translations and audio are stored on this device so the API is "
                + "never called twice for the same passage.", 13, Ui.MUTED));
        LinearLayout storage = Ui.row(this);
        long used = 0;
        for (Library.BookRow book : lib.books()) used += lib.bookSize(book.id);
        storage.setBackground(Ui.background(this, Ui.PANEL, 14));
        storage.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
        storage.addView(Ui.text(this, "Library storage", 14, Ui.TEXT), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        storage.addView(Ui.text(this, Ui.size(used), 14, Ui.GOLD));
        Ui.add(column, storage, 16);
        downloadsJobs = Ui.column(this);
        Ui.add(column, downloadsJobs, 8);
        refreshDownloads();
        handler.removeCallbacks(downloadsTicker);
        handler.postDelayed(downloadsTicker, 1500);
        if (downloadBook != 0) {
            long selected = downloadBook;
            downloadBook = 0;
            handler.post(() -> newDownload(selected));
        }
    }

    private void refreshDownloads() {
        if (downloadsJobs == null || player == null) return;
        Library lib = player.library;
        downloadsJobs.removeAllViews();
        List<Library.JobRow> jobs = lib.jobs();
        if (jobs.isEmpty()) {
            downloadsJobs.addView(Ui.text(this, "No downloads yet. Start one to read offline.", 14, Ui.MUTED));
            return;
        }
        for (Library.JobRow job : jobs) {
            Library.BookRow book = lib.book(job.bookId);
            LinearLayout card = Ui.column(this);
            card.setBackground(Ui.background(this, Ui.PANEL, 14));
            card.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
            LinearLayout top = Ui.row(this);
            top.addView(Ui.title(this, book == null ? "Deleted book" : book.title, 15),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            top.addView(Ui.pill(this, Downloads.levelLabel(job.level) + " · " + Downloads.scopeLabel(job.scope),
                    Ui.SKY, null));
            card.addView(top);
            TextView state = Ui.text(this, job.state + (job.detail == null || job.detail.isEmpty()
                    ? "" : " · " + job.detail), 12, "failed".equals(job.state) ? Ui.RED : Ui.MUTED);
            card.addView(state);
            ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(1000);
            bar.setProgress(job.total == 0 ? 0 : (int) (job.progress * 1000L / job.total));
            bar.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.GOLD));
            bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Ui.LINE));
            card.addView(bar);
            card.addView(Ui.text(this, job.total == 0 ? "" : job.progress + " / " + job.total, 11, Ui.MUTED));
            LinearLayout actions = Ui.row(this);
            if (job.state.equals("queued") || job.state.equals("running")) {
                actions.addView(Ui.button(this, "Pause", 0, false, v -> {
                    Downloads.pause(this, lib, job.id);
                    refreshDownloads();
                }), weight());
            } else if (job.state.equals("paused")) {
                actions.addView(Ui.button(this, "Resume", 0, true, v -> {
                    Downloads.resume(this, lib, job.id);
                    Downloads.schedule(this, lib);
                    refreshDownloads();
                }), weight());
            }
            if (!job.state.equals("done")) {
                actions.addView(Ui.button(this, "Cancel", 0, false, v -> Ui.confirm(this, "Cancel download?",
                        "Downloaded content is kept.", "Cancel download", () -> {
                            Downloads.cancel(this, lib, job.id);
                            refreshDownloads();
                        })), weight());
            } else {
                actions.addView(Ui.button(this, "Remove", 0, false, v -> {
                    lib.deleteJob(job.id);
                    refreshDownloads();
                }), weight());
            }
            card.addView(actions);
            Ui.add(downloadsJobs, card, 10);
        }
    }

    private void newDownload(Long preselect) {
        if (player == null) return;
        Library lib = player.library;
        List<Library.BookRow> books = lib.books();
        libraryCount = books.size();
        if (books.isEmpty()) {
            Ui.toast(this, "Import a book first.");
            return;
        }
        LinearLayout body = Ui.dialogBody(this);
        body.addView(Ui.text(this, "Book", 12, Ui.MUTED));
        Spinner bookSpinner = new Spinner(this);
        List<String> names = new ArrayList<>();
        for (Library.BookRow book : books) names.add(book.title);
        bookSpinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names));
        int selected = 0;
        if (preselect != null) for (int i = 0; i < books.size(); i++) if (books.get(i).id == preselect) selected = i;
        bookSpinner.setSelection(selected);
        body.addView(bookSpinner);
        body.addView(Ui.text(this, "Level", 12, Ui.MUTED));
        Spinner level = new Spinner(this);
        level.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Original (text only)", "Translated (Vietnamese)", "Audiobook (translated + audio)"}));
        body.addView(level);
        body.addView(Ui.text(this, "Scope", 12, Ui.MUTED));
        Spinner scope = new Spinner(this);
        scope.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Next 1 chapter", "Next 3 chapters", "Next 5 chapters", "Next 10 chapters", "Whole volume"}));
        body.addView(scope);
        CheckBox wifi = new CheckBox(this);
        wifi.setText("Wi-Fi only");
        wifi.setTextColor(Ui.TEXT);
        wifi.setChecked(true);
        body.addView(wifi);
        CheckBox charging = new CheckBox(this);
        charging.setText("Synthesize only while charging");
        charging.setTextColor(Ui.TEXT);
        charging.setChecked(true);
        body.addView(charging);
        TextView estimate = Ui.text(this, "", 13, Ui.GOLD);
        body.addView(estimate);
        Runnable update = () -> {
            int index = level.getSelectedItemPosition();
            charging.setChecked(index == 2);
            String scopeValue = scopeValue(scope.getSelectedItemPosition());
            String[] levels = {Downloads.ORIGINAL, Downloads.TRANSLATED, Downloads.AUDIOBOOK};
            Library.BookRow book = books.get(bookSpinner.getSelectedItemPosition());
            double cost = Downloads.estimate(player.translator, lib, book, levels[level.getSelectedItemPosition()],
                    scopeValue);
            estimate.setText(levels[level.getSelectedItemPosition()].equals(Downloads.ORIGINAL)
                    ? "Original chapters use no API calls." : "Estimated Gemini cost: " + Ui.money(cost));
        };
        android.widget.AdapterView.OnItemSelectedListener listener = new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                update.run();
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        };
        level.setOnItemSelectedListener(listener);
        scope.setOnItemSelectedListener(listener);
        bookSpinner.setOnItemSelectedListener(listener);
        update.run();
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("New download")
                .setView(Ui.scroll(this, body)).setPositiveButton("Start", null)
                .setNegativeButton("Cancel", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            Library.BookRow book = books.get(bookSpinner.getSelectedItemPosition());
            String[] levels = {Downloads.ORIGINAL, Downloads.TRANSLATED, Downloads.AUDIOBOOK};
            String scopeValue = scopeValue(scope.getSelectedItemPosition());
            if (player.gemini == null || (levels[level.getSelectedItemPosition()].equals(Downloads.ORIGINAL)
                    ? false : !player.gemini.configured())) {
                Ui.toast(this, "Add a Gemini API key in Settings first.");
                return;
            }
            Downloads.start(this, lib, book.id, levels[level.getSelectedItemPosition()], scopeValue,
                    wifi.isChecked(), charging.isChecked());
            dialog.dismiss();
            refreshDownloads();
            Ui.toast(this, "Download queued. It runs when the network constraints are met.");
        }));
        dialog.show();
    }

    private static String scopeValue(int position) {
        if (position == 4) return Downloads.WHOLE;
        int[] counts = {1, 3, 5, 10};
        return "next:" + counts[Math.max(0, Math.min(3, position))];
    }

    // -------------------------------------------------------------------- settings

    private void buildSettings() {
        if (player == null) {
            setPage(messagePage("Starting…"));
            return;
        }
        Library lib = player.library;
        LinearLayout column = page();
        setPage(column);
        column.addView(Ui.title(this, "Settings", 28));

        Ui.section(column, "Translation");
        EditText key = Ui.field(this, player.gemini.configured() ? "Saved · paste a new key to replace"
                : "Paste your Gemini API key", "");
        key.setSingleLine(true);
        key.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setSaveEnabled(false);
        key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        column.addView(key);
        LinearLayout keyActions = Ui.row(this);
        keyActions.addView(Ui.button(this, "Save key", 0, true, v -> {
            String value = key.getText().toString().trim();
            if (value.isEmpty()) {
                Ui.toast(this, "Paste a key first.");
                return;
            }
            try {
                player.gemini.save(value);
                key.setText("");
                Ui.toast(this, "Key saved. It is encrypted on this device.");
            } catch (Exception e) {
                Ui.toast(this, "Could not save this key.");
            }
        }), weight());
        if (player.gemini.configured()) keyActions.addView(Ui.button(this, "Remove key", 0, false,
                v -> Ui.confirm(this, "Remove Gemini key?", "Translation stops until you add a key again.",
                        "Remove", () -> {
                            try {
                                player.gemini.save("");
                                show(SETTINGS);
                            } catch (Exception e) {
                                Ui.toast(this, "Could not remove the key.");
                            }
                        })), weight());
        column.addView(keyActions);
        column.addView(Ui.text(this, "Translation sends one passage at a time to Gemini 3.5 Flash-Lite. "
                + "Your key is encrypted with Android Keystore and never exported.", 12, Ui.MUTED));

        Ui.section(column, "Monthly budget");
        double budget = player.translator.budget();
        EditText budgetField = Ui.field(this, "0 = unlimited", budget == 0 ? "0" : String.format(Locale.ROOT, "%.2f", budget));
        budgetField.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        column.addView(budgetField);
        column.addView(Ui.button(this, "Save budget", 0, false, v -> {
            try {
                player.translator.budget(Double.parseDouble(budgetField.getText().toString().trim()));
                Ui.toast(this, "Budget saved.");
            } catch (NumberFormatException e) {
                budgetField.setError("Enter a number, or 0 for unlimited.");
            }
        }));
        double spent = player.translator.spentThisMonth();
        Library.UsageRow usage = lib.usageSince(lib.monthStart(0));
        int cached = lib.cachedRequestsSince(lib.monthStart(0));
        column.addView(Ui.text(this, "Spent this month: " + Ui.money(spent) + (budget > 0 ? " of " + Ui.money(budget) : "")
                + "\nTokens: " + usage.inputTokens + " in / " + usage.outputTokens + " out (incl. " + usage.thinkingTokens
                + " thinking) · " + usage.cachedTokens + " cached tokens · " + cached + " cache-hit requests",
                13, Ui.MUTED));

        Ui.section(column, "Narration");
        Ui.valueRow(column, "Installed voices", player.voiceList.size() + "",
                v -> Models.show(this, player));
        Ui.valueRow(column, "Current narrator", player.voiceName(player.voiceId), v -> voiceDialog());
        Ui.valueRow(column, "Narration models", "Manage", v -> Models.show(this, player));

        Ui.section(column, "Pronunciation dictionary (global)");
        column.addView(Ui.button(this, "Edit global pronunciations", R.drawable.text, false,
                v -> pronunciationDialog(0)));
        column.addView(Ui.text(this, "Replacements are for speech only; they never change the translated text.",
                12, Ui.MUTED));

        Ui.section(column, "Reading");
        Ui.valueRow(column, "Font, spacing and theme", "Change", v -> readingPreferences());

        Ui.section(column, "Library data");
        column.addView(Ui.button(this, "Export library and translations", R.drawable.download, false, v -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/zip").putExtra(Intent.EXTRA_TITLE, "readit-export.zip");
            pendingUri = uri -> runTransfer(true, uri);
            startActivityForResult(intent, REQUEST_EXPORT);
        }));
        column.addView(Ui.button(this, "Import library archive", R.drawable.folder, false, v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip"});
            pendingUri = uri -> runTransfer(false, uri);
            startActivityForResult(intent, REQUEST_IMPORT);
        }));
        long total = 0;
        for (Library.BookRow book : lib.books()) total += lib.bookSize(book.id);
        column.addView(Ui.text(this, "Books: " + lib.books().size() + " · Storage: " + Ui.size(total)
                + "\nExports never include your API key.", 12, Ui.MUTED));

        Ui.section(column, "About");
        column.addView(Ui.text(this, "ReadIt 1.0 · Plain Java, on-device VieNeu narration\n"
                + "Gemini 3.5 Flash-Lite translation · Models are downloaded separately and can be updated.",
                12, Ui.MUTED));
        column.addView(Ui.text(this, "Gemini is a trademark of Google. VieNeu-TTS is licensed under Apache-2.0. "
                + "Model licenses are shown in Narration models.", 12, Ui.MUTED));
    }

    private void pronunciationDialog(long bookId) {
        Library lib = library();
        if (lib == null) return;
        LinearLayout body = Ui.dialogBody(this);
        body.addView(Ui.text(this, bookId == 0 ? "Global replacements" : "This book's replacements", 13, Ui.MUTED));
        List<Library.Entry> entries = lib.ownPronunciations(bookId);
        for (Library.Entry entry : entries) {
            if (bookId == 0 && entry.source == null) continue;
            LinearLayout row = Ui.row(this);
            row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            row.addView(Ui.text(this, entry.source + "  →  " + entry.target, 14, Ui.TEXT),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            row.addView(Ui.icon(this, R.drawable.trash, "Delete", Ui.RED, 34, v -> {
                lib.deletePronunciation(bookId, entry.source);
                pronunciationDialog(bookId);
            }));
            body.addView(row);
        }
        body.addView(Ui.button(this, "Add replacement", R.drawable.add, true, v ->
                Ui.prompt(this, "Add replacement", "Word or phrase to replace", "", false, false, source -> {
                    if (source.isEmpty()) return;
                    Ui.prompt(this, "Replacement", "How it should be spoken", source, false, false, target -> {
                        lib.setPronunciation(bookId, source, target);
                        pronunciationDialog(bookId);
                    });
                })));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Pronunciation")
                .setView(Ui.scroll(this, body)).setNegativeButton("Close", null).create();
        dialog.show();
    }

    private void runTransfer(boolean export, Uri uri) {
        AlertDialog progress = Ui.progress(this, export ? "Exporting" : "Importing",
                export ? "Writing the archive…" : "Reading the archive…");
        new Thread(() -> {
            try {
                if (export) Transfer.export(this, player.library, uri);
                else {
                    int imported = Transfer.importZip(this, player.library, uri);
                    handler.post(() -> Ui.toast(this, imported + " translation(s) imported."));
                }
                handler.post(() -> {
                    progress.dismiss();
                    Ui.toast(this, export ? "Export complete." : "Import complete.");
                    show(SETTINGS);
                });
            } catch (Exception e) {
                handler.post(() -> {
                    progress.dismiss();
                    Ui.toast(this, e.getMessage() == null ? "Transfer failed." : e.getMessage());
                });
            }
        }, "readit-transfer").start();
    }

    // ---------------------------------------------------------------- book settings

    private void bookSettingsDialog(Library.BookRow book) {
        if (player == null || book == null) return;
        Library lib = player.library;
        JSONObject settings = lib.settings(book);
        LinearLayout body = Ui.dialogBody(this);
        Ui.section(body, "Narration");
        body.addView(Ui.text(this, "Narrator", 12, Ui.MUTED));
        Spinner voices = new Spinner(this);
        List<String> names = new ArrayList<>();
        int selectedVoice = 0;
        for (int i = 0; i < player.voiceList.size(); i++) {
            names.add(player.voiceList.get(i).name);
            if (player.voiceList.get(i).id.equals(settings.optString("voiceId", player.voiceId)))
                selectedVoice = i;
        }
        if (names.isEmpty()) names.add("No narrator installed");
        voices.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names));
        voices.setSelection(selectedVoice);
        body.addView(voices);
        body.addView(Ui.text(this, "Bilingual mode", 12, Ui.MUTED));
        Spinner mode = new Spinner(this);
        mode.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Original", "Vietnamese", "Bilingual"}));
        mode.setSelection(settings.optString("mode", Reading.VIETNAMESE).equals(Reading.ORIGINAL) ? 0
                : settings.optString("mode").equals(Reading.BILINGUAL) ? 2 : 1);
        body.addView(mode);
        body.addView(Ui.text(this, "Playback speed", 12, Ui.MUTED));
        TextView speedLabel = Ui.text(this, Ui.speed((float) settings.optDouble("speed", 1)), 13, Ui.GOLD);
        body.addView(speedLabel);
        SeekBar speed = Ui.slider(this, 0.5f, 2.5f, (float) settings.optDouble("speed", 1),
                new SeekBar.OnSeekBarChangeListener() {
                    @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                        speedLabel.setText(Ui.speed(0.5f + progress * 0.02f));
                    }
                    @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                    @Override public void onStopTrackingTouch(SeekBar seekBar) {}
                });
        body.addView(speed);
        Ui.section(body, "Background music");
        JSONArray array = settings.optJSONArray("music");
        List<String> playlist = new ArrayList<>();
        if (array != null) for (int i = 0; i < array.length(); i++) playlist.add(array.optString(i));
        TextView tracks = Ui.text(this, playlist.size() + " track" + (playlist.size() == 1 ? "" : "s"), 13, Ui.MUTED);
        body.addView(tracks);
        body.addView(Ui.button(this, "Choose music", R.drawable.music, false, v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("audio/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            pendingMusic = uris -> {
                List<String> values = new ArrayList<>();
                for (Uri uri : uris) {
                    persist(uri);
                    values.add(uri.toString());
                }
                JSONObject current = lib.settings(book);
                try {
                    JSONArray music = new JSONArray();
                    for (String value : values) music.put(value);
                    current.put("music", music);
                } catch (JSONException ignored) {
                    // Strings only.
                }
                lib.saveSettings(book, current);
                if (player.book != null && player.book.id == book.id)
                    player.setMusic(values, current.optBoolean("musicLoop", true),
                            (float) current.optDouble("musicVolume", 0.25));
                tracks.setText(values.size() + " tracks");
            };
            startActivityForResult(intent, REQUEST_MUSIC);
        }));
        Switch loop = new Switch(this);
        loop.setText("Loop playlist");
        loop.setTextColor(Ui.TEXT);
        loop.setChecked(settings.optBoolean("musicLoop", true));
        body.addView(loop);
        Ui.section(body, "Translation style");
        body.addView(Ui.text(this, "Register", 12, Ui.MUTED));
        Spinner register = new Spinner(this);
        String[] registers = {"natural", "formal", "casual", "lyrical"};
        register.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Natural", "Formal", "Casual", "Lyrical"}));
        JSONObject style = settings.optJSONObject("style");
        String currentRegister = style == null ? "natural" : style.optString("register", "natural");
        for (int i = 0; i < registers.length; i++) if (registers[i].equals(currentRegister)) register.setSelection(i);
        body.addView(register);
        EditText pronouns = Ui.field(this, "Pronouns, e.g. “em for the heroine, anh for the hero”",
                style == null ? "" : style.optString("pronouns", "auto"));
        body.addView(pronouns);
        EditText note = Ui.field(this, "Free-text style preference",
                style == null ? "" : style.optString("note", ""));
        note.setMinLines(2);
        note.setGravity(Gravity.TOP | Gravity.START);
        body.addView(note);
        body.addView(Ui.button(this, "Book pronunciation overrides", R.drawable.headphone, false,
                v -> pronunciationDialog(book.id)));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Book settings")
                .setView(Ui.scroll(this, body)).setPositiveButton("Save", null)
                .setNegativeButton("Cancel", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    JSONObject updated = lib.settings(book);
                    try {
                        if (!player.voiceList.isEmpty())
                            updated.put("voiceId", player.voiceList.get(
                                    Math.min(voices.getSelectedItemPosition(), player.voiceList.size() - 1)).id);
                        updated.put("mode", mode.getSelectedItemPosition() == 0 ? Reading.ORIGINAL
                                : mode.getSelectedItemPosition() == 1 ? Reading.VIETNAMESE : Reading.BILINGUAL);
                        updated.put("speed", 0.5 + speed.getProgress() * 0.02);
                        updated.put("musicLoop", loop.isChecked());
                        JSONObject updatedStyle = new JSONObject();
                        updatedStyle.put("register", registers[register.getSelectedItemPosition()]);
                        updatedStyle.put("pronouns", pronouns.getText().toString().trim());
                        updatedStyle.put("note", note.getText().toString().trim());
                        updated.put("style", updatedStyle);
                    } catch (JSONException failure) {
                        // Primitive values.
                    }
                    lib.saveSettings(book, updated);
                    if (player.book != null && player.book.id == book.id) {
                        if (!player.voiceList.isEmpty())
                            player.setVoice(player.voiceList.get(
                                    Math.min(voices.getSelectedItemPosition(), player.voiceList.size() - 1)).id);
                        player.setMode(mode.getSelectedItemPosition() == 0 ? Reading.ORIGINAL
                                : mode.getSelectedItemPosition() == 1 ? Reading.VIETNAMESE : Reading.BILINGUAL);
                        player.setSpeed(0.5f + speed.getProgress() * 0.02f);
                    }
                    dialog.dismiss();
                    Ui.toast(this, "Book settings saved.");
                }));
        dialog.show();
    }

    private void glossaryDialog(Library.BookRow book) {
        if (player == null) return;
        Library lib = player.library;
        LinearLayout body = Ui.dialogBody(this);
        body.addView(Ui.text(this, "Names and terms are passed to Gemini for every passage in this book.", 12, Ui.MUTED));
        List<Library.Entry> entries = lib.glossary(book.id);
        for (Library.Entry entry : entries) {
            LinearLayout row = Ui.row(this);
            row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            row.addView(Ui.text(this, entry.source + "  →  " + entry.target, 14, Ui.TEXT),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            row.addView(Ui.icon(this, R.drawable.trash, "Delete", Ui.RED, 34, v -> {
                lib.deleteGlossary(book.id, entry.source);
                glossaryDialog(book);
            }));
            body.addView(row);
        }
        body.addView(Ui.button(this, "Add glossary entry", R.drawable.add, true, v ->
                Ui.prompt(this, "Glossary source", "English name or term", "", false, false, source -> {
                    if (source.isEmpty()) return;
                    Ui.prompt(this, "Vietnamese rendering", "Use this exact wording", "", false, false, target -> {
                        lib.setGlossary(book.id, source, target);
                        glossaryDialog(book);
                    });
                })));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Glossary")
                .setView(Ui.scroll(this, body)).setNegativeButton("Close", null).create();
        dialog.show();
    }

    private void bookmarksDialog(Library.BookRow book) {
        if (player == null || book == null) return;
        Library lib = player.library;
        LinearLayout body = Ui.dialogBody(this);
        List<Library.Bookmark> bookmarks = lib.bookmarks(book.id);
        if (bookmarks.isEmpty()) body.addView(Ui.text(this, "No bookmarks yet. Long-press a passage to add one.", 13, Ui.MUTED));
        for (Library.Bookmark bookmark : bookmarks) {
            Library.ChapterRow chapter = lib.chapter(bookmark.chapterId);
            LinearLayout row = Ui.row(this);
            row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            LinearLayout text = Ui.column(this);
            text.addView(Ui.text(this, chapter == null ? "Chapter" : chapter.title, 14, Ui.TEXT));
            text.addView(Ui.text(this, (bookmark.note == null || bookmark.note.isEmpty() ? "Bookmark" : bookmark.note)
                    + " · passage " + (bookmark.passageIndex + 1), 11, Ui.MUTED));
            row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            row.addView(Ui.icon(this, R.drawable.edit, "Edit note", Ui.SKY, 34, v ->
                    Ui.prompt(this, "Note", "Bookmark note", bookmark.note, true, false, value -> {
                        lib.updateBookmarkNote(bookmark.id, value);
                        bookmarksDialog(book);
                    })));
            row.addView(Ui.icon(this, R.drawable.trash, "Delete", Ui.RED, 34, v -> {
                lib.deleteBookmark(bookmark.id);
                bookmarksDialog(book);
            }));
            row.setOnClickListener(v -> {
                player.openBook(book.id, bookmark.chapterId, bookmark.passageIndex, bookmark.sentenceIndex, 0);
                show(READER);
            });
            body.addView(row);
        }
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Bookmarks and notes")
                .setView(Ui.scroll(this, body)).setNegativeButton("Close", null).create();
        dialog.show();
    }

    // -------------------------------------------------------------------- importing

    private void importMenu() {
        List<String> items = List.of("From a web link", "From a file (EPUB, TXT, HTML)", "Paste text");
        Ui.choose(this, "Import", items, which -> {
            if (which == 0) importLink(null);
            else if (which == 1) pickImportFile();
            else importPaste();
        });
    }

    private void importLink(String prefill) {
        Ui.prompt(this, "Import a web link", "https://…", prefill, false, false, value -> {
            if (!value.matches("(?i)https?://\\S+")) {
                Ui.toast(this, "Paste an HTTP or HTTPS link.");
                return;
            }
            runImport("Importing link", () -> Importer.url(library(), value, (done, total, detail) -> {
                handler.post(() -> Ui.toast(this, detail == null ? "Working…" : detail));
            }, () -> false));
        });
    }

    private void pickImportFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                        "text/plain", "text/html", "application/epub+zip", "application/xhtml+xml"});
        pendingUri = uri -> runImport("Importing file", () -> Importer.file(library(), this, uri, null));
        startActivityForResult(intent, REQUEST_FILE);
    }

    private void importPaste() {
        LinearLayout body = Ui.dialogBody(this);
        EditText title = Ui.field(this, "Title", "");
        EditText text = Ui.field(this, "Paste the story text", "");
        text.setMinLines(6);
        text.setMaxLines(12);
        text.setGravity(Gravity.TOP | Gravity.START);
        body.addView(title);
        body.addView(text);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Paste text").setView(Ui.scroll(this, body))
                .setPositiveButton("Import", null).setNegativeButton("Cancel", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = title.getText().toString().trim();
            String value = text.getText().toString().trim();
            if (value.isEmpty()) {
                text.setError("Paste some text first.");
                return;
            }
            dialog.dismiss();
            runImport("Importing text", () -> Importer.pasted(library(), name.isEmpty() ? "Pasted text" : name, value));
        }));
        dialog.show();
    }

    private void runImport(String label, Callable<Importer.Result> task) {
        if (player == null) return;
        AlertDialog progress = Ui.progress(this, label, "Please wait…");
        new Thread(() -> {
            try {
                Importer.Result result = task.call();
                handler.post(() -> {
                    progress.dismiss();
                    screenBook = result.book.id;
                    show(BOOK);
                });
            } catch (Exception e) {
                handler.post(() -> {
                    progress.dismiss();
                    new AlertDialog.Builder(this).setTitle("Could not import")
                            .setMessage(e.getMessage() == null ? "Something went wrong." : e.getMessage())
                            .setPositiveButton("OK", null).show();
                });
            }
        }, "readit-import").start();
    }

    private void receive(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (text == null) return;
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("https?://\\S+").matcher(text);
        handler.post(() -> importLink(matcher.find() ? matcher.group() : null));
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        receive(intent);
    }

    // ---------------------------------------------------------------------- pickers

    private void persist(Uri uri) {
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // Some providers do not offer persistable grants.
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null) return;
        if (request == REQUEST_MODEL_ZIP && data.getData() != null) {
            Models.installZip(this, data.getData(), player);
            return;
        }
        if (request == REQUEST_MUSIC) {
            List<Uri> uris = new ArrayList<>();
            ClipData clip = data.getClipData();
            if (clip != null) for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
            else if (data.getData() != null) uris.add(data.getData());
            if (pendingMusic != null && !uris.isEmpty()) {
                Consumer<List<Uri>> action = pendingMusic;
                pendingMusic = null;
                action.accept(uris);
            }
            return;
        }
        Uri uri = data.getData();
        if (uri == null || pendingUri == null) return;
        Consumer<Uri> action = pendingUri;
        pendingUri = null;
        action.accept(uri);
    }

    // --------------------------------------------------------------------- immersive

    private void applyImmersive(boolean value) {
        immersive = value;
        WindowInsetsController controller = Build.VERSION.SDK_INT >= 30 ? getWindow().getInsetsController() : null;
        if (controller != null) {
            if (value) {
                controller.hide(WindowInsets.Type.systemBars());
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                nav.setVisibility(View.GONE);
            } else {
                controller.show(WindowInsets.Type.systemBars());
                nav.setVisibility(View.VISIBLE);
            }
        }
        updateNav();
    }

    // ------------------------------------------------------------------------- misc

    private LinearLayout messagePage(String message) {
        LinearLayout column = Ui.column(this);
        column.setPadding(Ui.dp(this, 24), Ui.dp(this, 60), Ui.dp(this, 24), Ui.dp(this, 24));
        column.addView(Ui.text(this, message, 16, Ui.MUTED));
        return column;
    }

    @Override public void onBackPressed() {
        if (screen == READER) show(BOOK);
        else if (screen == PLAYER) show(READER);
        else if (screen == BOOK) show(LIBRARY);
        else if (screen == DOWNLOADS || screen == SETTINGS) show(LIBRARY);
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (player != null) player.listener = null;
        try {
            unbindService(connection);
        } catch (IllegalArgumentException ignored) {
            // Not bound.
        }
        super.onDestroy();
    }
}
