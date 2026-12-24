package vn.readit;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import static vn.readit.Strings.tr;

/** Library shelf screen: recent book card, sorting, search and the book grid. */
final class LibraryScreen extends ScreenBase {
    private int libraryCount = -1;
    private LinearLayout libraryProgress;
    private long libraryProgressChapter = -1;
    private int loadToken;

    LibraryScreen(Reader host) {
        super(host);
    }

    void onPlayerChanged() {
        if (host.screen != Reader.LIBRARY || p() == null || repo() == null) return;
        final int token = loadToken;
        repo().bookCount(count -> {
            if (!alive() || host.screen != Reader.LIBRARY || token != loadToken) return;
            if (libraryCount >= 0 && count != libraryCount) {
                build();
                return;
            }
            Playback pb = p();
            if (libraryProgress != null && pb != null && pb.chapter() != null
                    && pb.chapter().id == libraryProgressChapter) {
                bindReadingProgress(libraryProgress, pb.chapterPositionMs(), pb.chapterDurationMs());
            }
        });
    }

    void stop() {
        loadToken++;
        libraryProgress = null;
    }

    void build() {
        if (repo() == null) {
            addRoot(messagePage(tr(R.string.starting)));
            return;
        }
        final int token = ++loadToken;
        addRoot(messagePage(tr(R.string.library_loading)));
        repo().libraryState(state -> {
            if (!alive() || host.screen != LIBRARY || token != loadToken) return;
            render(state);
        }, failure -> {
            if (alive() && host.screen == LIBRARY && token == loadToken)
                addRoot(messagePage(tr(R.string.library_load_error)));
        });
    }

    private void render(ReaderRepository.LibraryState state) {
        List<Library.BookRow> books = state.books;
        libraryCount = books.size();
        LinearLayout root = Ui.column(host);
        root.setBackgroundColor(Ui.BG);

        LinearLayout header = Ui.row(host);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(Ui.dp(host, 12), host.insetTop + Ui.dp(host, 4), Ui.dp(host, 10), Ui.dp(host, 4));
        header.setMinimumHeight(host.insetTop + Ui.dp(host, 58));
        SpannableString brandText = new SpannableString("ReadIt");
        brandText.setSpan(new ForegroundColorSpan(Ui.PEACH), 4, 6, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView brand = Ui.text(host, "", 28, Ui.TEXT);
        brand.setText(brandText);
        brand.setTypeface(Ui.serifTypeface(host, 640));
        brand.setLetterSpacing(-0.035f);
        brand.setSingleLine(true);
        brand.setPadding(Ui.dp(host, 8), 0, 0, 0);
        header.addView(brand, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        header.addView(Ui.icon(host, R.drawable.search, tr(R.string.library_search), Ui.TEXT, 48, v -> searchLibrary()));
        header.addView(Ui.icon(host, R.drawable.add, tr(R.string.library_add), Ui.TEXT, 48, v -> host.importMenu()));
        root.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout page = Ui.column(host);
        page.setPadding(Ui.dp(host, 20), 0, Ui.dp(host, 20), Ui.dp(host, 24));
        ScrollView scroll = Ui.scroll(host, page);
        scroll.setBackgroundColor(Ui.BG);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        addRoot(root);

        int contentW = Math.max(Ui.dp(host, 200), host.contentWidth() - Ui.dp(host, 40));
        page.addView(Ui.spacer(host, 10));

        if (books.isEmpty()) {
            TextView emptyTitle = Ui.serif(host, tr(R.string.library_empty_title), 25, Ui.TEXT);
            emptyTitle.setTypeface(Ui.serifTypeface(host, 620));
            emptyTitle.setLetterSpacing(-0.02f);
            page.addView(emptyTitle);
            TextView emptyText = Ui.text(host, tr(R.string.library_empty_message), 14, Ui.MUTED);
            emptyText.setLineSpacing(0, 1.15f);
            LinearLayout.LayoutParams emptyParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            emptyParams.topMargin = Ui.dp(host, 8);
            page.addView(emptyText, emptyParams);
            TextView emptyAction = Ui.button(host, tr(R.string.library_add), R.drawable.add, true, v -> host.importMenu());
            LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(host, 48));
            actionParams.topMargin = Ui.dp(host, 18);
            page.addView(emptyAction, actionParams);
            return;
        }

        Library.BookRow recent = state.recent;
        List<Library.ChapterRow> recentChapters = state.recentChapters;
        Library.ResumeRow recentResume = state.recentResume;
        Library.ChapterRow savedChapter = state.savedChapter;
        boolean hasResume = savedChapter != null;
        Library.ChapterRow recentChapter = state.recentChapter;
        final Library.BookRow featureBook = recent;
        final long featureChapter = hasResume ? savedChapter.id : 0;

        TextView continueTitle = Ui.sans(host, hasResume ? tr(R.string.library_continue) : tr(R.string.library_recent_book), 19, Ui.TEXT, 760);
        continueTitle.setLetterSpacing(-0.01f);
        page.addView(continueTitle);

        LinearLayout feature = Ui.row(host);
        feature.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams featureParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        featureParams.topMargin = Ui.dp(host, 10);
        featureParams.bottomMargin = Ui.dp(host, 14);
        page.addView(feature, featureParams);

        int coverW = Math.max(Ui.dp(host, 88), Math.min(Ui.dp(host, 140), Math.round(contentW * 0.38f)));
        int coverH = Math.round(coverW / 0.695f);
        View cover = Ui.cover(host, recent, toDp(coverW), toDp(coverH), 10);
        cover.setContentDescription(tr(R.string.library_details_of, shortBookTitle(recent)));
        cover.setOnClickListener(v -> {
            host.screenBook = featureBook.id;
            host.show(BOOK);
        });
        feature.addView(cover, new LinearLayout.LayoutParams(coverW, coverH));

        LinearLayout info = Ui.column(host);
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        infoParams.leftMargin = Ui.dp(host, 16);
        feature.addView(info, infoParams);

        String byline = bookAuthorLine(recent);
        if (!byline.isEmpty()) info.addView(Ui.text(host, byline, 12, Ui.MUTED));

        TextView featureTitle = Ui.serif(host, shortBookTitle(recent), 20, Ui.TEXT);
        featureTitle.setTypeface(Ui.serifTypeface(host, 640));
        featureTitle.setLetterSpacing(-0.02f);
        featureTitle.setMaxLines(2);
        featureTitle.setEllipsize(TextUtils.TruncateAt.END);
        featureTitle.setLineSpacing(Ui.dp(host, 1), 1.12f);
        featureTitle.setPadding(0, Ui.dp(host, 3), 0, Ui.dp(host, 4));
        info.addView(featureTitle);

        String chapterLine = tr(R.string.library_no_chapters);
        if (recentChapter != null) {
            String display = chapterDisplay(recentChapter.title);
            chapterLine = display.isEmpty() ? recentChapter.title : display;
        }
        if (chapterLine != null && !chapterLine.trim().equalsIgnoreCase(shortBookTitle(recent).trim())) {
            TextView chapterView = Ui.text(host, chapterLine, 12, Ui.MUTED);
            chapterView.setSingleLine(true);
            chapterView.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(chapterView);
        }

        Playback playback = p();
        long position = 0;
        if (hasResume) {
            position = playback != null && playback.chapter() != null && playback.chapter().id == savedChapter.id
                    ? playback.chapterPositionMs() : state.position;
        }
        long total = recentChapter == null ? 0 : state.total;
        LinearLayout progress = readingProgress(position, total);
        libraryProgress = progress;
        libraryProgressChapter = hasResume ? savedChapter.id : -1;
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        progressParams.topMargin = Ui.dp(host, 8);
        progressParams.bottomMargin = Ui.dp(host, 10);
        info.addView(progress, progressParams);

        TextView readButton = Ui.button(host, hasResume ? tr(R.string.library_continue_button) : tr(R.string.library_start_reading),
                R.drawable.book_open, true, v -> host.read(featureBook.id, featureChapter));
        info.addView(readButton, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(host, 48)));

        String sort = host.getSharedPreferences("ui", 0).getString("librarySort", "recent");
        String sortName = "title".equals(sort) ? tr(R.string.library_sort_title) : "author".equals(sort) ? tr(R.string.library_sort_author) : tr(R.string.library_sort_recent);

        LinearLayout cap = Ui.row(host);
        cap.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams capParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        capParams.topMargin = Ui.dp(host, 6);
        capParams.bottomMargin = Ui.dp(host, 4);
        page.addView(cap, capParams);
        TextView shelfTitle = Ui.sans(host, tr(R.string.library_on_shelf), 19, Ui.TEXT, 760);
        shelfTitle.setLetterSpacing(-0.01f);
        cap.addView(shelfTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        LinearLayout sortButton = Ui.row(host);
        sortButton.setGravity(Gravity.CENTER_VERTICAL);
        sortButton.setMinimumHeight(Ui.dp(host, 48));
        sortButton.setPadding(Ui.dp(host, 10), 0, Ui.dp(host, 6), 0);
        sortButton.setBackground(Ui.ripple(host, Color.TRANSPARENT, 12));
        sortButton.setContentDescription(tr(R.string.library_sort_description, sortName));
        TextView sortLabel = Ui.text(host, sortName, 13, Ui.PEACH);
        sortLabel.setTypeface(Ui.sans(host, 650));
        sortLabel.setSingleLine(true);
        sortButton.addView(sortLabel);
        ImageView sortIcon = new ImageView(host);
        sortIcon.setImageResource(R.drawable.tune);
        sortIcon.setColorFilter(Ui.PEACH);
        sortIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams sortIconParams = new LinearLayout.LayoutParams(Ui.dp(host, 16), Ui.dp(host, 16));
        sortIconParams.leftMargin = Ui.dp(host, 5);
        sortButton.addView(sortIcon, sortIconParams);
        sortButton.setOnClickListener(v -> sortLibrary());
        cap.addView(sortButton);

        List<Library.BookRow> shelf = new ArrayList<>(books);
        if ("title".equals(sort)) {
            Collections.sort(shelf, (a, b) -> shortBookTitle(a).compareToIgnoreCase(shortBookTitle(b)));
        } else if ("author".equals(sort)) {
            Collections.sort(shelf, (a, b) -> {
                int byAuthor = bookAuthorLine(a).compareToIgnoreCase(bookAuthorLine(b));
                return byAuthor != 0 ? byAuthor : shortBookTitle(a).compareToIgnoreCase(shortBookTitle(b));
            });
        }

        int gap = Ui.dp(host, 12);
        for (int rowStart = 0; rowStart < shelf.size(); rowStart += 3) {
            LinearLayout line = Ui.row(host);
            line.setGravity(Gravity.TOP);
            LinearLayout.LayoutParams lineParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (rowStart > 0) lineParams.topMargin = Ui.dp(host, 14);
            for (int column = 0; column < 3; column++) {
                int index = rowStart + column;
                if (index >= shelf.size()) {
                    line.addView(new View(host), new LinearLayout.LayoutParams(0, 1, 1));
                    continue;
                }
                View card = shelfCard(shelf.get(index));
                LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                if (column > 0) cardParams.leftMargin = gap;
                line.addView(card, cardParams);
            }
            page.addView(line, lineParams);
        }
    }

    View shelfCard(Library.BookRow book) {
        int contentW = Math.max(Ui.dp(host, 200), host.contentWidth() - Ui.dp(host, 40));
        int cardW = Math.max(Ui.dp(host, 72), (contentW - Ui.dp(host, 24)) / 3);
        int coverH = Math.round(cardW / 0.695f);
        LinearLayout card = Ui.column(host);
        card.setBackground(Ui.ripple(host, Color.TRANSPARENT, 10));
        View cover = Ui.cover(host, book, toDp(cardW), toDp(coverH), 8);
        card.addView(cover, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, coverH));
        TextView title = Ui.sans(host, shortBookTitle(book), 12, Ui.TEXT, 650);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setLineSpacing(Ui.dp(host, 1), 1.15f);
        title.setPadding(0, Ui.dp(host, 8), 0, 0);
        card.addView(title);
        String byline = bookAuthorLine(book);
        if (!byline.isEmpty()) {
            TextView small = Ui.text(host, byline, 12, Ui.MUTED);
            small.setSingleLine(true);
            small.setEllipsize(TextUtils.TruncateAt.END);
            small.setPadding(0, Ui.dp(host, 2), 0, 0);
            card.addView(small);
        }
        card.setOnClickListener(v -> {
            host.screenBook = book.id;
            host.show(BOOK);
        });
        card.setOnLongClickListener(v -> {
            Ui.choose(host, shortBookTitle(book),
                    List.of(tr(R.string.library_continue), tr(R.string.library_listen), tr(R.string.book_details), tr(R.string.downloads), tr(R.string.delete_book)), which -> {
                        if (which == 0) host.read(book.id, 0);
                        else if (which == 1) host.listenTo(book.id, 0);
                        else if (which == 2) {
                            host.screenBook = book.id;
                            host.show(BOOK);
                        } else if (which == 3) host.newDownload(book.id);
                        else host.deleteBook(book);
                    });
            return true;
        });
        return card;
    }

    void searchLibrary() {
        if (repo() == null) return;
        repo().books(books -> {
            if (!alive() || host.screen != LIBRARY) return;
            showSearch(books);
        });
    }

    private void showSearch(List<Library.BookRow> books) {
        if (books.isEmpty()) {
            Ui.toast(host, tr(R.string.library_empty));
            return;
        }
        LinearLayout body = Ui.column(host);
        final EditText query = Ui.sheetField(host, tr(R.string.library_search_hint), "");
        query.setSingleLine(true);
        query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        body.addView(query, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        final LinearLayout results = Ui.column(host);
        body.addView(results, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        final AlertDialog[] sheet = new AlertDialog[1];
        final Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> {
            results.removeAllViews();
            String q = query.getText().toString().trim().toLowerCase(Locale.ROOT);
            if (q.isEmpty()) {
                TextView hint = Ui.text(host, tr(R.string.library_search_prompt), 13, Ui.MUTED);
                hint.setPadding(0, Ui.dp(host, 16), 0, Ui.dp(host, 8));
                results.addView(hint);
                return;
            }
            List<Library.BookRow> matches = new ArrayList<>();
            for (Library.BookRow book : books) {
                String haystack = (book.title + " " + (book.author == null ? "" : book.author))
                        .toLowerCase(Locale.ROOT);
                if (haystack.contains(q)) matches.add(book);
            }
            if (matches.isEmpty()) {
                TextView none = Ui.text(host, tr(R.string.library_search_none), 13, Ui.MUTED);
                none.setPadding(0, Ui.dp(host, 16), 0, Ui.dp(host, 8));
                results.addView(none);
                return;
            }
            for (Library.BookRow book : matches) {
                LinearLayout row = Ui.row(host);
                row.setMinimumHeight(Ui.dp(host, 56));
                row.setPadding(0, Ui.dp(host, 8), 0, Ui.dp(host, 8));
                row.setBackground(Ui.ripple(host, Color.TRANSPARENT, 12));
                ImageView icon = new ImageView(host);
                icon.setImageResource(R.drawable.book_open);
                icon.setColorFilter(Ui.PEACH);
                icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(host, 20), Ui.dp(host, 20)));
                LinearLayout text = Ui.column(host);
                text.setPadding(Ui.dp(host, 14), 0, Ui.dp(host, 10), 0);
                TextView name = Ui.sans(host, shortBookTitle(book), 15, Ui.TEXT, 650);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.END);
                text.addView(name);
                String byline = bookAuthorLine(book);
                if (!byline.isEmpty()) {
                    TextView sub = Ui.text(host, byline, 12, Ui.MUTED);
                    sub.setSingleLine(true);
                    sub.setEllipsize(TextUtils.TruncateAt.END);
                    text.addView(sub);
                }
                row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                ImageView chevron = new ImageView(host);
                chevron.setImageResource(R.drawable.chevron_right);
                chevron.setColorFilter(Ui.MUTED);
                chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(chevron, new LinearLayout.LayoutParams(Ui.dp(host, 16), Ui.dp(host, 16)));
                row.setOnClickListener(v -> {
                    if (sheet[0] != null) sheet[0].dismiss();
                    host.screenBook = book.id;
                    host.show(BOOK);
                });
                results.addView(row);
                View divider = new View(host);
                divider.setBackgroundColor(Ui.SHEET_LINE);
                results.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
            }
        };
        query.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(android.text.Editable s) { refresh[0].run(); }
        });
        sheet[0] = Ui.sheet(host, tr(R.string.library_search), body);
        refresh[0].run();
    }

    void sortLibrary() {
        final String current = host.getSharedPreferences("ui", 0).getString("librarySort", "recent");
        final String[] keys = {"recent", "title", "author"};
        String[] labels = {tr(R.string.library_sort_recent), tr(R.string.library_sort_title), tr(R.string.library_sort_author)};
        LinearLayout body = Ui.column(host);
        final AlertDialog[] sheet = new AlertDialog[1];
        for (int i = 0; i < keys.length; i++) {
            final String key = keys[i];
            LinearLayout row = Ui.row(host);
            row.setMinimumHeight(Ui.dp(host, 56));
            row.setPadding(0, Ui.dp(host, 8), 0, Ui.dp(host, 8));
            row.setBackground(Ui.ripple(host, Color.TRANSPARENT, 12));
            TextView label = Ui.sans(host, labels[i], 15, key.equals(current) ? Ui.PEACH : Ui.TEXT, 650);
            row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (key.equals(current)) {
                ImageView check = new ImageView(host);
                check.setImageResource(R.drawable.check);
                check.setColorFilter(Ui.PEACH);
                check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(check, new LinearLayout.LayoutParams(Ui.dp(host, 18), Ui.dp(host, 18)));
            }
            row.setOnClickListener(v -> {
                host.getSharedPreferences("ui", 0).edit().putString("librarySort", key).apply();
                if (sheet[0] != null) sheet[0].dismiss();
                host.show(LIBRARY);
            });
            body.addView(row);
            if (i < keys.length - 1) {
                View divider = new View(host);
                divider.setBackgroundColor(Ui.SHEET_LINE);
                body.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
            }
        }
        sheet[0] = Ui.sheet(host, tr(R.string.library_sort), body);
    }

    void allBooksDialog(List<Library.BookRow> books) {
        List<String> names = new ArrayList<>();
        for (Library.BookRow book : books) names.add(shortBookTitle(book));
        Ui.choose(host, tr(R.string.library_all_books), names, which -> {
            host.screenBook = books.get(which).id;
            host.show(BOOK);
        });
    }

}
