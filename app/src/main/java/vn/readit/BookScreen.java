package vn.readit;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import static vn.readit.Strings.tr;
import static vn.readit.Strings.trCount;

/** Book detail screen: cover, actions and the virtualized chapter list. */
final class BookScreen extends ScreenBase {
    private int chapterMetaToken;
    private BookChapterAdapter chapterAdapter;
    private Library.ChapterRow currentChapter;
    private Library.ResumeRow resume;
    private TextView metaView;
    private LinearLayout progressView;
    private long activeChapter;

    BookScreen(Reader host) {
        super(host);
    }

    void invalidate() {
        chapterMetaToken++;
    }

    void buildBook() {
        if (repo() == null) {
            addRoot(messagePage(tr(R.string.starting)));
            return;
        }
        final long bookId = host.screenBook;
        final int metaToken = ++chapterMetaToken;
        addRoot(messagePage(tr(R.string.book_loading)));
        repo().bookState(bookId, state -> {
            if (!alive() || host.screen != BOOK || host.screenBook != bookId || metaToken != chapterMetaToken) return;
            if (state.book == null) {
                addRoot(messagePage(tr(R.string.book_missing)));
                return;
            }
            renderBook(state, metaToken);
        }, failure -> {
            if (alive() && host.screen == BOOK && host.screenBook == bookId && metaToken == chapterMetaToken)
                addRoot(messagePage(tr(R.string.book_load_error)));
        });
    }

    private void renderBook(ReaderRepository.BookState state, int metaToken) {
        Library.BookRow book = state.book;
        LinearLayout root = Ui.column(host);
        root.setBackgroundColor(Ui.BG);
        addRoot(root);

        LinearLayout head = Ui.row(host);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Ui.dp(host, 10), host.insetTop + Ui.dp(host, 4), Ui.dp(host, 10), Ui.dp(host, 4));
        head.setMinimumHeight(host.insetTop + Ui.dp(host, 58));
        head.addView(Ui.icon(host, R.drawable.arrow, tr(R.string.back), Ui.TEXT, 48, v -> host.show(host.bookOrigin)));
        TextView headTitle = Ui.sans(host, tr(R.string.book_details), 16, Ui.TEXT, 740);
        headTitle.setGravity(Gravity.CENTER);
        headTitle.setSingleLine(true);
        headTitle.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(headTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        head.addView(Ui.icon(host, R.drawable.more, tr(R.string.book_options), Ui.TEXT, 48, v -> bookMenu(book)));
        root.addView(head, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        List<Library.ChapterRow> chapters = state.chapters;
        Library.ResumeRow resume = state.resume;
        Library.ChapterRow current = state.current;
        final long openChapterId = state.openChapterId;
        final long activeChapter = resume == null ? 0 : resume.chapterId;

        ListView list = new ListView(host);
        list.setBackgroundColor(Ui.BG);
        list.setDivider(new android.graphics.drawable.ColorDrawable(Ui.LINE));
        list.setDividerHeight(1);
        list.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        list.setVerticalScrollBarEnabled(false);
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list.setPadding(Ui.dp(host, 20), 0, Ui.dp(host, 20), Ui.dp(host, 24));
        list.setClipToPadding(false);
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout page = Ui.column(host);

        int contentW = Math.max(Ui.dp(host, 200), host.contentWidth() - Ui.dp(host, 40));
        page.addView(Ui.spacer(host, 10));
        LinearLayout feature = Ui.row(host);
        feature.setGravity(Gravity.CENTER_VERTICAL);
        page.addView(feature, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        int coverW = Math.max(Ui.dp(host, 88), Math.min(Ui.dp(host, 140), Math.round(contentW * 0.38f)));
        int coverH = Math.round(coverW / 0.695f);
        feature.addView(Ui.cover(host, book, toDp(coverW), toDp(coverH), 10),
                new LinearLayout.LayoutParams(coverW, coverH));
        LinearLayout info = Ui.column(host);
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        infoParams.leftMargin = Ui.dp(host, 16);
        feature.addView(info, infoParams);

        String byline = bookAuthorLine(book);
        if (!byline.isEmpty()) info.addView(Ui.text(host, byline, 12, Ui.MUTED));

        TextView title = Ui.serif(host, shortBookTitle(book), 20, Ui.TEXT);
        title.setTypeface(Ui.serifTypeface(host, 640));
        title.setLetterSpacing(-0.02f);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setLineSpacing(Ui.dp(host, 1), 1.12f);
        title.setPadding(0, Ui.dp(host, 4), 0, Ui.dp(host, 4));
        info.addView(title);

        final int chapterCount = chapters.size();
        TextView meta = Ui.text(host, chapterCount == 0 ? tr(R.string.library_no_chapters) : trCount(R.plurals.chapters, chapterCount),
                12, Ui.MUTED);
        meta.setSingleLine(true);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(meta);

        LinearLayout progress = readingProgress(0, 0);
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        progressParams.topMargin = Ui.dp(host, 8);
        info.addView(progress, progressParams);

        LinearLayout actions = Ui.row(host);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsParams.topMargin = Ui.dp(host, 16);
        page.addView(actions, actionsParams);

        TextView readButton = Ui.button(host, tr(R.string.book_read), R.drawable.book_open, true,
                v -> read(book.id, openChapterId));
        compactAction(readButton);
        actions.addView(readButton, new LinearLayout.LayoutParams(0, Ui.dp(host, 48), 1));

        TextView listenButton = Ui.button(host, tr(R.string.library_listen), R.drawable.headphone, false,
                v -> listenTo(book.id, openChapterId));
        compactAction(listenButton);
        LinearLayout.LayoutParams listenParams = new LinearLayout.LayoutParams(0, Ui.dp(host, 48), 1);
        listenParams.leftMargin = Ui.dp(host, 8);
        actions.addView(listenButton, listenParams);

        LinearLayout.LayoutParams downloadParams = new LinearLayout.LayoutParams(Ui.dp(host, 48), Ui.dp(host, 48));
        downloadParams.leftMargin = Ui.dp(host, 4);
        actions.addView(Ui.icon(host, R.drawable.download, tr(R.string.book_download), Ui.TEXT, 48, v -> host.newDownload(book.id)),
                downloadParams);

        LinearLayout cap = Ui.row(host);
        cap.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams capParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        capParams.topMargin = Ui.dp(host, 20);
        capParams.bottomMargin = Ui.dp(host, 6);
        page.addView(cap, capParams);
        TextView capTitle = Ui.sans(host, tr(R.string.contents), 19, Ui.TEXT, 760);
        capTitle.setLetterSpacing(-0.01f);
        cap.addView(capTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        cap.addView(Ui.icon(host, R.drawable.list_filter, tr(R.string.book_options), Ui.MUTED, 48, v -> bookMenu(book)));

        if (chapters.isEmpty()) {
            TextView empty = Ui.text(host, tr(R.string.book_no_chapters), 14, Ui.MUTED);
            empty.setPadding(0, Ui.dp(host, 18), 0, Ui.dp(host, 18));
            page.addView(empty);
        }

        BookChapterAdapter chapterAdapter = new BookChapterAdapter(book, chapters, activeChapter);
        this.chapterAdapter = chapterAdapter;
        this.currentChapter = current;
        this.resume = resume;
        this.metaView = meta;
        this.progressView = progress;
        this.activeChapter = activeChapter;
        list.addHeaderView(page, null, false);
        list.setAdapter(chapterAdapter);
        if (!chapters.isEmpty()) {
            chapterAdapter.setCounts(state.counts);
            chapterAdapter.setActivePosition(state.activePosition);
            Playback playback = p();
            long position = playback != null && playback.chapter() != null && current != null
                    && playback.chapter().id == current.id ? playback.chapterPositionMs() : state.headerPosition;
            bindReadingProgress(progress, position, state.headerDuration);
            loadBookDurations(book.id, chapters, chapterAdapter, meta, activeChapter, metaToken);
        }
    }

    private void loadBookDurations(final long bookId, final List<Library.ChapterRow> chapters,
                                   final BookChapterAdapter adapter, final TextView meta,
                                   final long activeChapter, final int token) {
        repo().bookDurations(chapters, durations -> {
            if (token != chapterMetaToken || host.screen != BOOK || host.screenBook != bookId) return;
            long total = 0;
            for (Map.Entry<Long, Long> entry : durations.entrySet()) {
                adapter.putDuration(entry.getKey(), entry.getValue());
                total += entry.getValue();
            }
            adapter.notifyDataSetChanged();
            meta.setText(trCount(R.plurals.chapters, chapters.size()) + " · " + spanText(total));
        });
    }

    void chapterMenu(Library.BookRow book, Library.ChapterRow chapter) {
        List<String> items = List.of(tr(R.string.book_read_chapter), tr(R.string.book_listen_chapter), tr(R.string.book_download_translation),
                tr(R.string.book_download_audiobook));
        String label = chapterDisplay(chapter.title);
        Ui.choose(host, label.isEmpty() ? chapter.title : label, items, which -> {
            if (which == 0) read(book.id, chapter.id);
            else if (which == 1) listenTo(book.id, chapter.id);
            else downloadChapter(book, chapter, which == 2 ? Downloads.TRANSLATED : Downloads.AUDIOBOOK);
        });
    }

    void chapterDownloadMenu(Library.BookRow book, Library.ChapterRow chapter) {
        String label = chapterDisplay(chapter.title);
        Ui.choose(host, label.isEmpty() ? chapter.title : label,
                List.of(tr(R.string.book_download_translation), tr(R.string.book_download_audiobook)),
                which -> downloadChapter(book, chapter, which == 0 ? Downloads.TRANSLATED : Downloads.AUDIOBOOK));
    }

    void downloadChapter(final Library.BookRow book, final Library.ChapterRow chapter, final String level) {
        if (p() == null || p().gemini() == null || !p().gemini().configured()) {
            Ui.toast(host, tr(R.string.gemini_key_needed));
            return;
        }
        if (repo() == null) return;
        android.content.SharedPreferences prefs = host.getSharedPreferences("settings", 0);
        final boolean wifi = prefs.getBoolean("downloadWifi", true);
        final boolean charging = prefs.getBoolean("downloadCharging", false);
        final long bookId = book.id;
        final String scope = Downloads.chapterScope(chapter.id);
        repo().write("downloadChapter", lib -> {
            Downloads.start(host, lib, bookId, level, scope, wifi, charging);
            return null;
        }, started -> {
            if (alive()) Ui.toast(host, tr(R.string.queued_download));
        }, failure -> Ui.toast(host, errorText(failure)));
    }

    void bookMenu(final Library.BookRow book) {
        if (repo() == null) return;
        repo().nextUrl(book.id, nextUrl -> {
            if (!alive() || host.screen != BOOK) return;
            List<Integer> items = new ArrayList<>(List.of(R.string.book_settings, R.string.bookmarks_and_notes,
                    R.string.glossary, R.string.name_pronunciation, R.string.book_download_this, R.string.voice_models));
            if (nextUrl != null && !nextUrl.isEmpty()) items.add(R.string.book_download_next);
            items.add(R.string.delete_book);
            List<String> labels = new ArrayList<>();
            for (int item : items) labels.add(tr(item));
            Ui.choose(host, tr(R.string.book_options), labels, which -> {
                switch (items.get(which)) {
                    case R.string.book_settings: host.openBookSheet("book", book, BOOK); break;
                    case R.string.bookmarks_and_notes: host.bookmarksDialog(book); break;
                    case R.string.glossary: host.openBookSheet("glossary", book, BOOK); break;
                    case R.string.name_pronunciation: host.openBookSheet("names", book, BOOK); break;
                    case R.string.book_download_this: host.newDownload(book.id); break;
                    case R.string.voice_models: host.openBookSheet("models", book, BOOK); break;
                    case R.string.book_download_next: fetchNext(book); break;
                    case R.string.delete_book: deleteBook(book); break;
                }
            });
        });
    }

    void fetchNext(Library.BookRow book) {
        if (p() == null || p().library() == null) return;
        final Library lib = p().library();
        host.runOperation(tr(R.string.book_fetch_next), tr(R.string.book_fetch_next_progress), false, null,
                op -> Importer.addNextChapter(lib, book),
                (activity, result, op) -> {
                    if (result == null) Ui.toast(activity, tr(R.string.book_no_next));
                    activity.show(BOOK);
                    return false;
                },
                (activity, error) -> Ui.toast(activity, activity.errorText(error)));
    }

    void deleteBook(Library.BookRow book) {
        String name = shortBookTitle(book);
        Ui.confirm(host, tr(R.string.book_delete_title, name),
                tr(R.string.book_delete_message), tr(R.string.delete), true, () -> {
                    if (p() == null || p().library() == null) return;
                    final Library lib = p().library();
                    final long bookId = book.id;
                    final android.content.Context app = host.getApplicationContext();
                    if (p().book() != null && p().book().id == bookId) p().closeBook();
                    host.runOperation(tr(R.string.book_deleting), tr(R.string.book_deleting_name, name), false, null,
                            op -> {
                                for (Library.JobRow job : lib.jobs()) {
                                    if (job.bookId == bookId) Downloads.cancel(app, lib, job.id);
                                }
                                lib.deleteBook(bookId);
                                return null;
                            },
                            (activity, result, op) -> {
                                if (activity.screen == READER
                                        && (activity.playback() == null || activity.playback().book() == null))
                                    activity.show(LIBRARY);
                                else if (activity.screen == BOOK && activity.screenBook == bookId)
                                    activity.show(LIBRARY);
                                else if (activity.screen == LIBRARY || activity.screen == DOWNLOADS)
                                    activity.show(activity.screen);
                                Ui.toast(activity, tr(R.string.book_deleted));
                                return false;
                            },
                            (activity, error) -> Ui.toast(activity, activity.errorText(error)));
                });
    }

    void read(long bookId, long chapterId) {
        if (p() == null) return;
        host.screenBook = bookId;
        boolean changed = p().book() == null || p().book().id != bookId
                || (chapterId != 0 && (p().chapter() == null || p().chapter().id != chapterId));
        if (changed) p().openBook(bookId, chapterId);
        host.show(READER);
    }

    void listenTo(long bookId, long chapterId) {
        if (p() == null) return;
        host.screenBook = bookId;
        final int origin = host.screen;
        boolean changed = p().loading() || p().book() == null || p().book().id != bookId
                || (chapterId != 0 && (p().chapter() == null || p().chapter().id != chapterId));
        if (!changed) {
            host.show(PLAYER);
            p().play();
            return;
        }
        p().openBook(bookId, chapterId);
        final Runnable[] starter = new Runnable[1];
        final int[] attempts = {0};
        starter[0] = new Runnable() {
            @Override public void run() {
                if (!host.started || p() == null || host.screen != origin || host.screenBook != bookId) return;
                boolean sameBook = p().book() != null && p().book().id == bookId;
                if (!sameBook || p().loading()) {
                    if (++attempts[0] < 150) {
                        host.handler.postDelayed(starter[0], 100);
                    } else if (sameBook && !p().loading()) {
                        host.show(PLAYER);
                        p().play();
                    }
                    return;
                }
                host.show(PLAYER);
                p().play();
            }
        };
        host.handler.postDelayed(starter[0], 100);
    }

    private static final class ChapterHolder {
        LinearLayout root;
        ImageView mark;
        TextView name, small;
        ImageButton action;
        Library.ChapterRow chapter;
    }

    private final class BookChapterAdapter extends BaseAdapter {
        private final Library.BookRow book;
        private final List<Library.ChapterRow> chapters;
        private final List<String> numbers = new ArrayList<>();
        private final long activeChapter;
        private final Map<Long, Library.ChapterCount> counts = new HashMap<>();
        private final Map<Long, Long> durations = new ConcurrentHashMap<>();
        private volatile long activePosition;

        BookChapterAdapter(Library.BookRow book, List<Library.ChapterRow> chapters, long activeChapter) {
            this.book = book;
            this.chapters = chapters;
            this.activeChapter = activeChapter;
            int ordinal = 0;
            for (Library.ChapterRow chapter : chapters) {
                if (!Chapters.isSection(chapter.title)) ordinal++;
                numbers.add(Chapters.number(chapter.title, ordinal));
            }
        }

        void setCounts(Map<Long, Library.ChapterCount> values) {
            counts.clear();
            if (values != null) counts.putAll(values);
            notifyDataSetChanged();
        }

        void putDuration(long chapterId, long duration) {
            durations.put(chapterId, duration);
        }

        void setActivePosition(long value) {
            activePosition = value;
        }

        @Override public int getCount() { return chapters.size(); }

        @Override public Object getItem(int position) { return chapters.get(position); }

        @Override public long getItemId(int position) { return chapters.get(position).id; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            ChapterHolder holder;
            if (convertView != null && convertView.getTag() instanceof ChapterHolder) {
                holder = (ChapterHolder) convertView.getTag();
                convertView = holder.root;
            } else {
                LinearLayout row = Ui.row(host);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(Ui.dp(host, 59));
                row.setPadding(0, Ui.dp(host, 10), 0, Ui.dp(host, 10));
                row.setBackground(Ui.ripple(host, Color.TRANSPARENT, 12));
                ImageView mark = new ImageView(host);
                mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(mark, new LinearLayout.LayoutParams(Ui.dp(host, 20), Ui.dp(host, 20)));
                LinearLayout text = Ui.column(host);
                text.setPadding(Ui.dp(host, 12), 0, Ui.dp(host, 8), 0);
                TextView name = Ui.sans(host, "", 15, Ui.TEXT, 650);
                name.setMaxLines(2);
                name.setEllipsize(TextUtils.TruncateAt.END);
                name.setLineSpacing(Ui.dp(host, 1), 1.12f);
                text.addView(name);
                TextView small = Ui.text(host, "", 12, Ui.MUTED);
                small.setSingleLine(true);
                small.setEllipsize(TextUtils.TruncateAt.END);
                small.setPadding(0, Ui.dp(host, 3), 0, 0);
                text.addView(small);
                row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                final ChapterHolder created = new ChapterHolder();
                created.root = row;
                created.mark = mark;
                created.name = name;
                created.small = small;
                created.action = Ui.icon(host, R.drawable.download, tr(R.string.book_download_chapter), Ui.MUTED, 48,
                        v -> {
                            if (created.chapter != null) chapterDownloadMenu(book, created.chapter);
                        });
                row.addView(created.action);
                row.setTag(created);
                row.setOnClickListener(v -> {
                    if (created.chapter != null) read(book.id, created.chapter.id);
                });
                row.setOnLongClickListener(v -> {
                    if (created.chapter != null) chapterMenu(book, created.chapter);
                    return true;
                });
                holder = created;
                convertView = row;
            }
            Library.ChapterRow chapter = chapters.get(position);
            holder.chapter = chapter;
            boolean active = chapter.id == activeChapter || (p() != null && p().chapter() != null
                    && p().chapter().id == chapter.id && p().book() != null && p().book().id == book.id);
            holder.mark.setImageResource(active ? R.drawable.waveform : R.drawable.book_open);
            holder.mark.setColorFilter(Ui.PEACH);
            String display = chapterDisplay(chapter.title);
            holder.name.setText(display.isEmpty() ? chapter.title : display);
            holder.name.setTextColor(active ? Ui.PEACH : Ui.TEXT);
            Library.ChapterCount count = counts.get(chapter.id);
            boolean hasAudio = count != null && count.audio > 0;
            boolean hasTranslation = count != null && count.translations > 0;
            String chapterNumber = numbers.get(position);
            Long durationValue = durations.get(chapter.id);
            long duration = durationValue == null ? 0 : durationValue;
            StringBuilder smallText = new StringBuilder();
            if (!chapterNumber.isEmpty()) smallText.append(tr(R.string.book_chapter_number, chapterNumber));
            if (duration > 0) {
                if (smallText.length() > 0) smallText.append(" · ");
                if (active) {
                    long currentPosition = p() != null && p().chapter() != null && p().chapter().id == chapter.id
                            ? p().chapterPositionMs() : activePosition;
                    long left = Math.max(0, duration - Math.max(0, currentPosition));
                    smallText.append(tr(R.string.book_remaining, spanText(left > 0 ? left : 60000L)));
                } else {
                    smallText.append(spanText(duration));
                }
            }
            if (active) {
                if (smallText.length() > 0) smallText.append(" · ");
                smallText.append(tr(R.string.book_reading));
            } else if (hasAudio) {
                if (smallText.length() > 0) smallText.append(" · ");
                smallText.append(tr(R.string.book_has_audio));
            } else if (hasTranslation) {
                if (smallText.length() > 0) smallText.append(" · ");
                smallText.append(tr(R.string.book_translated));
            }
            holder.small.setText(smallText);
            holder.small.setTextColor(active ? Ui.PEACH : Ui.MUTED);
            String chapterName = display.isEmpty() ? chapter.title : display;
            holder.action.setImageResource(hasAudio ? R.drawable.headphone
                    : hasTranslation ? R.drawable.languages : R.drawable.download);
            holder.action.setColorFilter(hasAudio || hasTranslation ? Ui.PEACH : Ui.MUTED);
            holder.action.setContentDescription((hasAudio ? tr(R.string.book_has_audio) : hasTranslation ? tr(R.string.book_translated) : tr(R.string.book_not_downloaded))
                    + " · " + tr(R.string.book_download_named, chapterName));
            return convertView;
        }
    }
}
