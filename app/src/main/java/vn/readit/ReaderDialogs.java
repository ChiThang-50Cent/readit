package vn.readit;

import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.io.IOException;
import static vn.readit.Strings.tr;
import static vn.readit.Strings.trCount;

/** Reader, player and bookmark dialogs opened from several screens. */
final class ReaderDialogs extends ScreenBase {
    private int chapterListToken;

    ReaderDialogs(Reader host) {
        super(host);
    }

    void bookmarksForBook() {
        if (p() == null || repo() == null) return;
        repo().books(books -> {
            if (!alive()) return;
            if (books.isEmpty()) { Ui.toast(host, tr(R.string.dialog_import_first)); return; }
            Playback pb = p();
            if (pb != null && pb.book() != null) {
                bookmarksDialog(pb.book());
                return;
            }
            List<String> names = new ArrayList<>();
            for (Library.BookRow book : books) names.add(book.title);
            Ui.choose(host, tr(R.string.dialog_bookmarks_notes), names, which -> bookmarksDialog(books.get(which)));
        });
    }

    void chapterList() {
        if (p() == null || p().book() == null || repo() == null) return;
        final long bookId = p().book().id;
        final int token = ++chapterListToken;
        repo().chapterList(bookId, chapters -> {
            if (!alive() || token != chapterListToken || p() == null || p().book() == null
                    || p().book().id != bookId) return;
            showChapterList(bookId, chapters);
        });
    }

    private void showChapterList(long bookId, List<Library.ChapterRow> chapters) {
        Playback pb = p();
        if (!alive() || pb == null || pb.book() == null || pb.book().id != bookId) return;
        List<String> names = new ArrayList<>(chapters.size());
        int ordinal = 0;
        long activeChapterId = p().chapter() == null ? -1 : p().chapter().id;
        int current = -1;
        for (int i = 0; i < chapters.size(); i++) {
            Library.ChapterRow chapter = chapters.get(i);
            if (!Chapters.isSection(chapter.title)) ordinal++;
            String number = Chapters.number(chapter.title, ordinal);
            String title = chapterDisplay(chapter.title);
            names.add(number.isEmpty() ? title : number + "  " + title);
            if (chapter.id == activeChapterId) current = i;
        }
        final boolean fromPlayer = host.screen == PLAYER;
        final int active = current;
        final AlertDialog[] dialog = new AlertDialog[1];
        ListView list = new ListView(host);
        list.setBackgroundColor(Ui.BG);
        list.setDivider(new android.graphics.drawable.ColorDrawable(Ui.SHEET_LINE));
        list.setDividerHeight(1);
        list.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        list.setVerticalScrollBarEnabled(false);
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return names.size(); }
            @Override public Object getItem(int position) { return names.get(position); }
            @Override public long getItemId(int position) { return chapters.get(position).id; }
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                boolean selected = position == active;
                LinearLayout row;
                TextView label;
                ImageView check;
                if (convertView != null && convertView.getTag() instanceof View[]) {
                    View[] views = (View[]) convertView.getTag();
                    row = (LinearLayout) views[0];
                    label = (TextView) views[1];
                    check = (ImageView) views[2];
                } else {
                    row = Ui.row(host);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setMinimumHeight(Ui.dp(host, 58));
                    row.setPadding(Ui.dp(host, 2), Ui.dp(host, 11),
                            Ui.dp(host, 2), Ui.dp(host, 11));
                    row.setBackground(Ui.ripple(host, Color.TRANSPARENT, 12));
                    label = Ui.text(host, "", 16, Ui.TEXT);
                    label.setLineSpacing(Ui.dp(host, 2), 1.15f);
                    row.addView(label, new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                    check = new ImageView(host);
                    check.setImageResource(R.drawable.check);
                    check.setColorFilter(Ui.PEACH);
                    check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(
                            Ui.dp(host, 20), Ui.dp(host, 20));
                    checkParams.leftMargin = Ui.dp(host, 8);
                    row.addView(check, checkParams);
                    row.setFocusable(true);
                    row.setClickable(true);
                    row.setTag(new View[]{row, label, check});
                    convertView = row;
                }
                String name = names.get(position);
                label.setText(name);
                label.setTextColor(selected ? Ui.PEACH : Ui.TEXT);
                label.setTypeface(Ui.sans(host, selected ? 700 : 520));
                check.setVisibility(selected ? View.VISIBLE : View.GONE);
                row.setSelected(selected);
                row.setContentDescription(selected ? tr(R.string.dialog_current_chapter, name) : name);
                final int which = position;
                row.setOnClickListener(v -> {
                    if (dialog[0] != null) dialog[0].dismiss();
                    Playback current = p();
                    if (!alive() || current == null || current.book() == null
                            || current.book().id != bookId) return;
                    Library.ChapterRow chosen = chapters.get(which);
                    if (current.chapter() != null && current.chapter().id == chosen.id) return;
                    if (!fromPlayer) host.readerScreen.setRestoreSuppressed(true);
                    current.openChapter(chosen.id, 0, 0, 0);
                    if (!fromPlayer) host.show(READER);
                });
                return convertView;
            }
        });
        if (current > 0) list.setSelection(Math.max(0, current - 3));
        dialog[0] = Ui.listSheet(host, tr(R.string.contents), list);
    }

    void speedDialog() {
        if (p() == null) return;
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = Ui.dialogBody(host);
        final TextView label = Ui.text(host, Ui.speed(p().speed()), 20, Ui.PEACH);
        label.setGravity(Gravity.CENTER);
        label.setTypeface(Ui.sans(host, 700));
        body.addView(label, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final float[] presets = {0.75f, 1f, 1.15f, 1.25f, 1.5f, 2f};
        for (int start = 0; start < presets.length; start += 3) {
            LinearLayout line = Ui.row(host);
            for (int column = 0; column < 3; column++) {
                int index = start + column;
                LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                if (column > 0) chipParams.leftMargin = Ui.dp(host, 8);
                chipParams.topMargin = Ui.dp(host, start == 0 ? 14 : 8);
                if (index < presets.length) {
                    final float preset = presets[index];
                    boolean selected = Math.abs(p().speed() - preset) < 0.001f;
                    TextView chip = Ui.sheetButton(host, Ui.speed(preset), 0,
                            selected ? Ui.STYLE_SELECTED : Ui.STYLE_SUB, v -> {
                                p().setSpeed(preset);
                                host.updatePlayer();
                                if (ref[0] != null) ref[0].dismiss();
                            });
                    line.addView(chip, chipParams);
                } else {
                    line.addView(Ui.spacer(host, 1), chipParams);
                }
            }
            body.addView(line, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        SeekBar bar = Ui.slider(host, 0.5f, 2.5f, p().speed(), new SeekBar.OnSeekBarChangeListener() {
            private boolean dragging;
            private float speedValue(int progress) {
                return Math.round((0.5f + progress * 0.02f) * 20) / 20f;
            }
            private void commit(int progress) {
                if (p() == null) return;
                float value = speedValue(progress);
                if (Math.abs(p().speed() - value) > 0.0001f) {
                    p().setSpeed(value);
                    host.updatePlayer();
                }
            }
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float value = speedValue(progress);
                label.setText(Ui.speed(value));
                // Keyboard and accessibility actions do not send a touch-stop callback.
                if (fromUser && !dragging) commit(progress);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                dragging = false;
                commit(seekBar.getProgress());
            }
        });
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barParams.topMargin = Ui.dp(host, 8);
        body.addView(bar, barParams);
        TextView note = Ui.text(host, tr(R.string.dialog_speed_range), 12, Ui.MUTED);
        note.setGravity(Gravity.CENTER);
        body.addView(note, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView done = Ui.sheetButton(host, tr(R.string.done), 0, Ui.STYLE_PRIMARY,
                v -> { if (ref[0] != null) ref[0].dismiss(); });
        LinearLayout.LayoutParams doneParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        doneParams.topMargin = Ui.dp(host, 16);
        body.addView(done, doneParams);
        ref[0] = Ui.sheet(host, tr(R.string.narration_speed), body);
    }

    void sleepDialog() {
        if (p() == null) return;
        int[] presets = {0, 5, 10, 15, 30, 45, 60};
        List<String> items = new ArrayList<>();
        items.add(tr(R.string.off));
        for (int i = 1; i < presets.length; i++) items.add(trCount(R.plurals.dialog_timer_minutes, presets[i]));
        items.add(tr(R.string.dialog_end_chapter));
        int selected = -1;
        if (p().sleepAtChapterEnd()) selected = 7;
        else {
            int minutes = p().sleepMinutes();
            for (int i = 0; i < presets.length; i++) {
                if (presets[i] == minutes) { selected = i; break; }
            }
        }
        Ui.choose(host, tr(R.string.dialog_sleep_timer), items, selected, which -> {
            if (which == 0) p().setSleepTimer(0);
            else if (which == 7) p().setSleepAtChapterEnd(true);
            else p().setSleepTimer(presets[which]);
            host.updatePlayer();
            if (which == 0) Ui.toast(host, tr(R.string.dialog_timer_off));
            else Ui.toast(host, tr(R.string.dialog_timer_set, items.get(which)));
        });
    }

    private static final class BookmarkDialogData {
        List<Library.Bookmark> bookmarks = new ArrayList<>();
        final Map<Long, Library.ChapterRow> chapters = new HashMap<>();
        final Map<Long, List<String>> passages = new HashMap<>();
    }

    void bookmarksDialog(final Library.BookRow book) {
        if (p() == null || book == null || repo() == null) return;
        repo().read("bookmarkDialog", lib -> {
            BookmarkDialogData data = new BookmarkDialogData();
            data.bookmarks = lib.bookmarks(book.id);
            Map<Long, List<String>> cache = new HashMap<>();
            Playback pb = p();
            long openChapter = pb != null && pb.chapter() != null ? pb.chapter().id : -1;
            for (Library.Bookmark bookmark : data.bookmarks) {
                Library.ChapterRow chapter = data.chapters.get(bookmark.chapterId);
                if (chapter == null) {
                    chapter = lib.chapter(bookmark.chapterId);
                    if (chapter != null) data.chapters.put(bookmark.chapterId, chapter);
                }
                if (chapter == null || bookmark.chapterId == openChapter) continue;
                final Library.ChapterRow loadedChapter = chapter;
                try {
                    List<String> passages = cache.computeIfAbsent(loadedChapter.id, id -> {
                        try {
                            return lib.passages(loadedChapter);
                        } catch (IOException e) {
                            return List.of();
                        }
                    });
                    data.passages.put(bookmark.chapterId, passages);
                } catch (RuntimeException ignored) {
                    // A missing chapter still shows its bookmark metadata.
                }
            }
            return data;
        }, data -> {
            if (!alive()) return;
            showBookmarksDialog(book, data);
        });
    }

    private void showBookmarksDialog(final Library.BookRow book, final BookmarkDialogData data) {
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = Ui.dialogBody(host);
        List<Library.Bookmark> bookmarks = data.bookmarks;
        if (bookmarks.isEmpty()) {
            TextView empty = Ui.text(host,
                    tr(R.string.dialog_no_bookmarks),
                    14, Ui.MUTED);
            empty.setLineSpacing(Ui.dp(host, 3), 1.18f);
            body.addView(empty, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        for (int index = 0; index < bookmarks.size(); index++) {
            final Library.Bookmark bookmark = bookmarks.get(index);
            Library.ChapterRow chapter = data.chapters.get(bookmark.chapterId);
            LinearLayout row = Ui.row(host);
            row.setMinimumHeight(Ui.dp(host, 56));
            row.setPadding(Ui.dp(host, 2), Ui.dp(host, 8), 0, Ui.dp(host, 8));
            row.setBackground(Ui.ripple(host, Color.TRANSPARENT, 12));
            LinearLayout text = Ui.column(host);
            text.setPadding(0, 0, Ui.dp(host, 6), 0);
            TextView name = Ui.text(host, chapter == null ? tr(R.string.dialog_chapter) : chapterDisplay(chapter.title), 15, Ui.TEXT);
            name.setTypeface(Ui.sans(host, 600));
            name.setLineSpacing(Ui.dp(host, 2), 1.15f);
            text.addView(name);
            String excerpt = bookmarkExcerpt(data, bookmark, chapter);
            if (!excerpt.isEmpty()) {
                TextView quote = Ui.serif(host, Ui.quoted(excerpt), 14, Ui.MUTED);
                quote.setTypeface(Ui.serifTypeface(host, 420), Typeface.ITALIC);
                quote.setMaxLines(2);
                quote.setEllipsize(TextUtils.TruncateAt.END);
                quote.setPadding(0, Ui.dp(host, 3), 0, 0);
                text.addView(quote);
            }
            TextView detail = Ui.text(host,
                    tr(R.string.dialog_bookmark_passage, bookmark.note == null || bookmark.note.isEmpty() ? tr(R.string.bookmark) : bookmark.note,
                            bookmark.passageIndex + 1), 12, Ui.MUTED);
            detail.setLineSpacing(Ui.dp(host, 2), 1.15f);
            detail.setPadding(0, Ui.dp(host, 3), 0, 0);
            text.addView(detail);
            row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            row.addView(Ui.icon(host, R.drawable.edit, tr(R.string.dialog_edit_note), Ui.PEACH, 42, v ->
                    Ui.prompt(host, tr(R.string.note), tr(R.string.dialog_bookmark_note),
                            bookmark.note == null ? "" : bookmark.note, true, false, value ->
                                    repo().updateBookmarkNote(bookmark.id, value, saved -> {
                                        if (!alive()) return;
                                        if (ref[0] != null) ref[0].dismiss();
                                        bookmarksDialog(book);
                                    }))));
            row.addView(Ui.icon(host, R.drawable.trash, tr(R.string.dialog_delete_bookmark), Ui.RED, 42, v -> {
                repo().deleteBookmark(bookmark.id, deleted -> {
                    if (!alive()) return;
                    if (ref[0] != null) ref[0].dismiss();
                    host.updateBookmarkIcon();
                    Ui.snackbar(host, tr(R.string.dialog_bookmark_deleted), tr(R.string.undo), () -> host.restoreBookmark(bookmark));
                });
            }));
            row.setFocusable(true);
            row.setClickable(true);
            row.setOnClickListener(v -> {
                if (ref[0] != null) ref[0].dismiss();
                host.readerScreen.setRestoreSuppressed(true);
                p().openBook(book.id, bookmark.chapterId, bookmark.passageIndex, bookmark.sentenceIndex, 0);
                host.show(READER);
            });
            body.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            if (index < bookmarks.size() - 1) {
                View divider = new View(host);
                divider.setBackgroundColor(Ui.SHEET_LINE);
                body.addView(divider, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(host, 0.5f))));
            }
        }
        ref[0] = Ui.sheet(host, tr(R.string.dialog_bookmarks_notes), body);
    }

    String bookmarkExcerpt(BookmarkDialogData data, Library.Bookmark bookmark,
                                   Library.ChapterRow chapter) {
        if (p() != null && p().chapter() != null && p().chapter().id == bookmark.chapterId)
            return host.sentenceText(bookmark.passageIndex, bookmark.sentenceIndex).trim();
        if (chapter == null) return "";
        List<String> passages = data.passages.getOrDefault(chapter.id, List.of());
        if (bookmark.passageIndex < 0 || bookmark.passageIndex >= passages.size()) return "";
        String text = passages.get(bookmark.passageIndex).replaceAll("\\s+", " ").trim();
        return text.length() > 140 ? text.substring(0, 140) : text;
    }
}
