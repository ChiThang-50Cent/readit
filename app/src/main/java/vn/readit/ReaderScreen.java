package vn.readit;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.TypefaceSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static vn.readit.Strings.tr;
import static vn.readit.Strings.trCount;

/** Reader view screen: passage list, tabs, dock, follow behaviour and reader menus. */
final class ReaderScreen extends ScreenBase {
    ReaderScreen(Reader host) {
        super(host);
    }

    ListView readerList;

    ReaderAdapter readerAdapter;

    LinearLayout readerTopBar, readerTabsBar, readerDock;

    TextView readerVoice, readerTime, readerReturn;

    ImageButton readerPlay;

    Ui.Meter readerMeter;

    TextView[] readerModeTabs;

    TextView readerBookLabel;

    ImageButton readerBookmark;

    int readerBookmarkPassage = -1;

    int readerTheme;

    int readerInk;

    long readerBookId = -1, readerChapterId = -1;

    String readerMode;

    int readerPassageCount = -1, readerChapterCount = -1;

    boolean readerNeedsTranslation;

    float readerFontSize = 18f, readerLineSpacing = 1.25f;

    int readerPassageIndex = -1, readerSentenceIndex = -1;

    String readerStatusText = "";

    boolean readerChromeHidden;

    boolean readerRestoreSuppressed;

    boolean readerFollow = true;

    boolean readerAutoFollow;

    int readerFollowToken;

    boolean readerFollowPending;

    int readerScrollToken;

    boolean readerRefreshScheduled;

    int readerScrollState = AbsListView.OnScrollListener.SCROLL_STATE_IDLE;

    boolean readerDeferredUpdate;

    String readerCurrentSignature = "";

    boolean readerPlaybackActive;

    int readerListWidth, readerListHeight, readerListPadTop, readerListPadBottom;

    int readerListPadLeft, readerListPadRight;

    boolean readerListClipToPadding;

    long readerRetryAt;

    long readerVisibleRefreshAt;

    static final long READER_VISIBLE_REFRESH_MS = 600;

    static final long READER_RETRY_REFRESH_MS = 3500;

    long savedAnchorBook = -1, savedAnchorChapter = -1;

    int savedAnchorPos = -1, savedAnchorTop;

    boolean savedFollowSuspended;

    final Map<Integer, CachedPassage> passageCache = new HashMap<>();

    long readerCacheBook = -1, readerCacheChapter = -1;

    String readerCacheMode = "";

    long readerViewRevision = -1;

    static final int LIGHT_ACCENT = 0xffc9772f;

    static final int READER_HEADER = 0, READER_PASSAGE = 1, READER_FOOTER = 2;

    int passageCount() {
        return p() == null || p().passages() == null ? 0 : p().passages().size();
    }

    String playerMode() {
        return p() == null || p().mode() == null ? Reading.ORIGINAL : p().mode();
    }

    boolean readerLightTheme() {
        return readerTheme == Ui.THEME_LIGHT || readerTheme == Ui.THEME_SEPIA;
    }

    int readerMutedColor() {
        return readerLightTheme() ? 0xff6b5c46 : 0xffbcb9bd;
    }

    int readerTranslationColor() {
        return readerLightTheme() ? 0xff201d18 : 0xffddd8d5;
    }

    int readerErrorColor() {
        return readerLightTheme() ? 0xff8a2f2f : Ui.RED;
    }

    boolean adapterShowsCurrentChapter() {
        return readerAdapter != null && p() != null && p().book() != null && p().chapter() != null
                && readerAdapter.bookId == p().book().id && readerAdapter.chapterId == p().chapter().id;
    }

    private boolean statesLoaded;
    private boolean statesLoading;
    private long statesBookId = -1, statesChapterId = -1;
    private int statesToken;
    private int revisionPollToken;
    private boolean revisionPolling;
    private final Map<Integer, String> translations = new HashMap<>();
    private final Map<Integer, String> passageErrors = new HashMap<>();
    private final Map<Integer, Boolean> sameLanguage = new HashMap<>();
    private List<String> statePassages = Collections.emptyList();
    private boolean hasNextUrl;
    private int nextUrlToken;
    private List<Library.Bookmark> bookmarks = Collections.emptyList();
    private long bookmarksBookId = -1;
    private int bookmarksToken;

    void resetPassageCache() {
        passageCache.clear();
        readerCacheBook = p() != null && p().book() != null ? p().book().id : -1;
        readerCacheChapter = p() != null && p().chapter() != null ? p().chapter().id : -1;
        readerCacheMode = playerMode();
    }

    void ensurePassageCacheKey() {
        long bookId = p() != null && p().book() != null ? p().book().id : -1;
        long chapterId = p() != null && p().chapter() != null ? p().chapter().id : -1;
        String mode = playerMode();
        if (bookId != readerCacheBook || chapterId != readerCacheChapter || !mode.equals(readerCacheMode)) {
            passageCache.clear();
            readerCacheBook = bookId;
            readerCacheChapter = chapterId;
            readerCacheMode = mode;
        }
    }

    private void resetStates() {
        statesToken++;
        revisionPollToken++;
        revisionPolling = false;
        statesLoading = false;
        statesLoaded = false;
        readerViewRevision = -1;
        translations.clear();
        passageErrors.clear();
        sameLanguage.clear();
        statePassages = Collections.emptyList();
        passageCache.clear();
    }

    private void ensureStatesChapter() {
        Playback pb = p();
        long bookId = pb == null || pb.book() == null ? -1 : pb.book().id;
        long chapterId = pb == null || pb.chapter() == null ? -1 : pb.chapter().id;
        if (bookId == statesBookId && chapterId == statesChapterId) return;
        boolean bookChanged = bookId != statesBookId;
        resetStates();
        statesBookId = bookId;
        statesChapterId = chapterId;
        if (bookChanged) {
            bookmarks = Collections.emptyList();
            bookmarksBookId = -1;
            bookmarksToken++;
            hasNextUrl = false;
            nextUrlToken++;
        }
    }

    private void loadPassageStates() {
        Playback pb = p();
        if (pb == null || pb.book() == null || pb.chapter() == null || repo() == null) return;
        final Library.BookRow book = pb.book();
        final Library.ChapterRow chapter = pb.chapter();
        final List<String> passages = pb.passages() == null ? Collections.emptyList() : pb.passages();
        final Translator translator = pb.translator();
        final long bookId = book.id, chapterId = chapter.id;
        final int token = ++statesToken;
        final List<String> passageSnapshot = new ArrayList<>(passages);
        statesBookId = bookId;
        statesChapterId = chapterId;
        statesLoading = true;
        repo().passageStates(translator, book, chapter, passageSnapshot, states -> {
            if (token != statesToken) return;
            statesLoading = false;
            if (!alive() || host.screen != host.READER) return;
            Playback current = p();
            if (current == null || current.book() == null || current.chapter() == null
                    || current.book().id != bookId || current.chapter().id != chapterId) return;
            boolean changed = !statesLoaded || states.revision != readerViewRevision
                    || !translations.equals(states.translations)
                    || !passageErrors.equals(states.errors)
                    || !sameLanguage.equals(states.sameLanguage);
            statesLoaded = true;
            readerViewRevision = states.revision;
            translations.clear();
            translations.putAll(states.translations);
            passageErrors.clear();
            passageErrors.putAll(states.errors);
            sameLanguage.clear();
            sameLanguage.putAll(states.sameLanguage);
            statePassages = passageSnapshot;
            passageCache.clear();
            readerNeedsTranslation = currentNeedsTranslation(playerMode(), current.passageIndex());
            if (changed) {
                readerVisibleRefreshAt = 0;
                if (readerList != null && host.screen == host.READER) updateReader();
            }
        }, failure -> {
            if (token == statesToken) statesLoading = false;
        });
    }

    private void requestRevisionCheck() {
        Playback pb = p();
        if (revisionPolling || !statesLoaded || pb == null || pb.book() == null || pb.chapter() == null
                || repo() == null) return;
        final long bookId = pb.book().id, chapterId = pb.chapter().id;
        final int token = ++revisionPollToken;
        revisionPolling = true;
        repo().translationRevision(revision -> {
            if (token != revisionPollToken) return;
            revisionPolling = false;
            if (!alive() || host.screen != host.READER) return;
            if (statesBookId != bookId || statesChapterId != chapterId) return;
            if (revision != readerViewRevision) loadPassageStates();
        });
    }

    boolean refreshPassageRevision() {
        requestRevisionCheck();
        return false;
    }

    private boolean currentNeedsTranslation(String mode, int passageIndex) {
        if (Reading.ORIGINAL.equals(mode)) return false;
        if (!statesLoaded) return true;
        int size = statePassages.size();
        int index = size <= 0 ? 0 : Math.max(0, Math.min(passageIndex, size - 1));
        Boolean same = sameLanguage.get(index);
        return same == null || !same;
    }

    private double[] translationGap() {
        Playback pb = p();
        if (pb == null) return new double[]{0, 0};
        List<String> list = statePassages.isEmpty()
                ? (pb.passages() == null ? Collections.emptyList() : pb.passages()) : statePassages;
        int count = 0, characters = 0;
        for (int i = 0; i < list.size(); i++) {
            if (Boolean.TRUE.equals(sameLanguage.get(i)) || translations.containsKey(i)) continue;
            count++;
            String text = list.get(i);
            characters += text == null ? 0 : text.length();
        }
        return new double[]{count, Translator.estimateCost(characters)};
    }

    String safePassageError(int passage) {
        if (p() == null || passage < 0) return null;
        String error = passageErrors.get(passage);
        return error == null || error.isEmpty() ? null : error;
    }

    String passageSignature(Reading.View view, String error, boolean fallback) {
        String text = view == null || view.text == null ? "" : view.text;
        boolean translated = view != null && view.translated;
        return text.hashCode() + "|" + text.length() + "|" + translated + "|" + fallback + "|"
                + (error == null ? "" : error);
    }

    void buildReader() {
        readerAutoFollow = host.getSharedPreferences("ui", 0).getBoolean("autoFollow", true);
        host.handler.removeCallbacks(readerRefresh);
        readerRefreshScheduled = false;
        readerFollowToken++;
        readerFollowPending = false;
        cancelReaderScroll();
        readerList = null;
        readerAdapter = null;
        readerReturn = null;
        readerTopBar = null;
        readerTabsBar = null;
        readerDock = null;
        readerBookLabel = null;
        readerBookmark = null;
        if (p() == null || p().book() == null) {
            addRoot(messagePage(tr(R.string.status_opening_book)));
            return;
        }
        if (p().chapter() == null) {
            addRoot(messagePage(tr(R.string.status_opening_chapter)));
            return;
        }
        readerTheme = Ui.theme(host);
        readerFontSize = readingSize();
        readerLineSpacing = lineSpacing();
        int background = themeBackground(readerTheme);
        readerInk = themeText(readerTheme);
        host.applySystemBarAppearance(readerLightTheme());
        host.content.setBackgroundColor(background);
        host.shell.setBackgroundColor(background);
        readerChromeHidden = false;
        readerBookId = p().book().id;
        readerChapterId = p().chapter().id;
        readerChapterCount = p().chapters() == null ? 0 : p().chapters().size();
        readerPassageCount = passageCount();
        readerMode = playerMode();
        ensureStatesChapter();
        readerNeedsTranslation = currentNeedsTranslation(readerMode, p().passageIndex());
        resetPassageCache();
        readerPassageIndex = p().passageIndex();
        readerSentenceIndex = p().sentenceIndex();
        readerStatusText = p().status() == null ? "" : p().status();
        readerVisibleRefreshAt = 0;
        readerRetryAt = 0;
        readerCurrentSignature = "";
        readerScrollState = AbsListView.OnScrollListener.SCROLL_STATE_IDLE;
        readerDeferredUpdate = false;
        readerPlaybackActive = p().playing() && !p().paused();
        final boolean suppressSaved = readerRestoreSuppressed;
        readerRestoreSuppressed = false;
        LinearLayout page = Ui.column(host);
        page.setBackgroundColor(background);
        addRoot(page);

        LinearLayout bar = Ui.row(host);
        readerTopBar = bar;
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setMinimumHeight(Ui.dp(host, 58));
        bar.setPadding(Ui.dp(host, 8), host.insetTop + Ui.dp(host, 4), Ui.dp(host, 8), 0);
        bar.addView(Ui.icon(host, R.drawable.arrow, tr(R.string.back), readerInk, 48, v -> host.show(host.readerOrigin)));
        TextView title = Ui.text(host, shortBookTitle(p().book()), 16, readerInk);
        readerBookLabel = title;
        title.setTypeface(Ui.sans(host, 720));
        title.setGravity(Gravity.CENTER);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setContentDescription(tr(R.string.contents));
        title.setMinHeight(Ui.dp(host, 48));
        title.setOnClickListener(v -> host.chapterList());
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        bar.addView(Ui.icon(host, R.drawable.more, tr(R.string.reading_options), readerInk, 48, v -> readerMenu()));
        readerBookmark = Ui.icon(host, R.drawable.bookmark_outline, tr(R.string.reading_mark), readerInk, 48,
                v -> toggleBookmark());
        bar.addView(readerBookmark);
        updateBookmarkIcon();
        page.addView(bar);

        LinearLayout tabs = Ui.row(host);
        readerTabsBar = tabs;
        tabs.setGravity(Gravity.CENTER_VERTICAL);
        tabs.setBackground(Ui.background(host, readerLightTheme() ? 0xffe9e5da : 0xff202024, 15));
        tabs.setPadding(Ui.dp(host, 4), Ui.dp(host, 4), Ui.dp(host, 4), Ui.dp(host, 4));
        tabs.setMinimumHeight(Ui.dp(host, 56));
        readerModeTabs = new TextView[3];
        String[] labels = {tr(R.string.mode_original), host.targetLabel(), tr(R.string.mode_bilingual)};
        for (int i = 0; i < labels.length; i++) {
            final int mode = i;
            TextView tab = Ui.text(host, labels[i], 13, readerInk);
            tab.setTypeface(Ui.sans(host, 700));
            tab.setGravity(Gravity.CENTER);
            tab.setSingleLine(true);
            tab.setEllipsize(TextUtils.TruncateAt.END);
            tab.setMinHeight(Ui.dp(host, 48));
            tab.setMinWidth(Ui.dp(host, 48));
            tab.setOnClickListener(v -> setReaderMode(mode));
            readerModeTabs[i] = tab;
            LinearLayout.LayoutParams itemParams = new LinearLayout.LayoutParams(0, Ui.dp(host, 48), 1);
            itemParams.leftMargin = i == 0 ? 0 : Ui.dp(host, 2);
            itemParams.rightMargin = i == labels.length - 1 ? 0 : Ui.dp(host, 2);
            tabs.addView(tab, itemParams);
        }
        LinearLayout.LayoutParams tabParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(host, 56));
        tabParams.leftMargin = Ui.dp(host, 20);
        tabParams.rightMargin = Ui.dp(host, 20);
        tabParams.topMargin = Ui.dp(host, 4);
        page.addView(tabs, tabParams);
        updateReaderTabs();

        final ListView list = new ListView(host);
        readerList = list;
        list.setBackgroundColor(background);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        list.setVerticalScrollBarEnabled(false);
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list.setClipToPadding(false);
        list.setPadding(0, 0, 0, 0);
        readerListWidth = 0;
        readerListHeight = 0;
        readerListPadTop = 0;
        readerListPadBottom = 0;
        readerListPadLeft = 0;
        readerListPadRight = 0;
        readerListClipToPadding = false;
        readerAdapter = new ReaderAdapter();
        readerAdapter.setPassages(p().book().id, p().chapter().id, p().passages());
        list.setAdapter(readerAdapter);
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int scrollState) {
                if (view != readerList) return;
                readerScrollState = scrollState;
                // Only a real finger drag suspends following. Programmatic selection, smooth
                // follow scrolls and layout changes must never look like manual browsing.
                if (scrollState == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) {
                    suspendReaderFollow();
                } else if (scrollState == AbsListView.OnScrollListener.SCROLL_STATE_IDLE
                        && readerDeferredUpdate) {
                    readerDeferredUpdate = false;
                    if (host.screen == READER && readerList == view) updateReader();
                }
            }
            @Override public void onScroll(AbsListView view, int firstVisibleItem, int visibleItemCount,
                                           int totalItemCount) { }
        });
        list.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (readerList != v) return;
            int width = v.getWidth(), height = v.getHeight();
            int padTop = v.getPaddingTop(), padBottom = v.getPaddingBottom();
            int padLeft = v.getPaddingLeft(), padRight = v.getPaddingRight();
            boolean clip = v instanceof ViewGroup && ((ViewGroup) v).getClipToPadding();
            boolean geometryChanged = width != readerListWidth || height != readerListHeight
                    || padTop != readerListPadTop || padBottom != readerListPadBottom
                    || padLeft != readerListPadLeft || padRight != readerListPadRight
                    || clip != readerListClipToPadding;
            if (!geometryChanged) return;
            readerListWidth = width;
            readerListHeight = height;
            readerListPadTop = padTop;
            readerListPadBottom = padBottom;
            readerListPadLeft = padLeft;
            readerListPadRight = padRight;
            readerListClipToPadding = clip;
            if (host.screen == READER && readerAutoFollow && readerFollow && !readerFollowPending) {
                requestReaderFollow(false);
            }
        });
        list.setOnItemClickListener((parent, view, position, id) -> toggleReaderChrome());
        page.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        readerReturn = Ui.text(host, tr(R.string.reading_follow), 13, highlightColor());
        readerReturn.setTypeface(Ui.sans(host, 760));
        readerReturn.setGravity(Gravity.CENTER);
        readerReturn.setMinHeight(Ui.dp(host, 48));
        readerReturn.setMinWidth(Ui.dp(host, 48));
        readerReturn.setPadding(Ui.dp(host, 18), Ui.dp(host, 10), Ui.dp(host, 18), Ui.dp(host, 10));
        readerReturn.setBackground(Ui.ripple(host, readerLightTheme() ? 0xfffbe7d6 : 0xff412f29, 24));
        readerReturn.setContentDescription(tr(R.string.reading_return_sentence));
        readerReturn.setVisibility(View.GONE);
        readerReturn.setOnClickListener(v -> returnToCurrent());
        LinearLayout.LayoutParams returnParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        returnParams.gravity = Gravity.CENTER_HORIZONTAL;
        returnParams.bottomMargin = Ui.dp(host, 8);
        page.addView(readerReturn, returnParams);

        int dockBg;
        if (readerTheme == Ui.THEME_LIGHT) dockBg = 0xfffffbf4;
        else if (readerTheme == Ui.THEME_SEPIA) dockBg = 0xffead8b6;
        else if (readerTheme == Ui.THEME_AMOLED) dockBg = 0xff141416;
        else dockBg = 0xff202024;
        int dockLine = readerLightTheme() ? 0xffe1d5c2 : 0xff333237;
        LinearLayout dock = Ui.column(host);
        readerDock = dock;
        dock.setBackgroundColor(dockBg);
        View border = new View(host);
        border.setBackgroundColor(dockLine);
        dock.addView(border, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        LinearLayout dockInner = Ui.column(host);
        dockInner.setPadding(Ui.dp(host, 16), Ui.dp(host, 10), Ui.dp(host, 16),
                host.insetBottom + Ui.dp(host, 12));

        ReaderDockHolder dockHolder = new ReaderDockHolder();
        int dockMuted = readerLightTheme() ? 0xff6b5c46 : Ui.MUTED;
        int accent = highlightColor();

        LinearLayout toolRow = Ui.row(host);
        toolRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout voiceHost = Ui.row(host);
        voiceHost.setGravity(Gravity.CENTER_VERTICAL);
        voiceHost.setMinimumHeight(Ui.dp(host, 48));
        voiceHost.setMinimumWidth(Ui.dp(host, 48));
        voiceHost.setPadding(0, 0, Ui.dp(host, 4), 0);
        voiceHost.setBackground(Ui.ripple(host, Color.TRANSPARENT, 12));
        voiceHost.setFocusable(true);
        voiceHost.setOnClickListener(v -> host.show(PLAYER));
        ImageView soundIcon = new ImageView(host);
        soundIcon.setImageResource(R.drawable.sound);
        soundIcon.setColorFilter(accent);
        LinearLayout.LayoutParams soundParams = new LinearLayout.LayoutParams(Ui.dp(host, 18), Ui.dp(host, 18));
        soundParams.rightMargin = Ui.dp(host, 7);
        voiceHost.addView(soundIcon, soundParams);
        readerVoice = Ui.text(host, "", 13, readerInk);
        readerVoice.setTypeface(Ui.sans(host, 700));
        readerVoice.setSingleLine(true);
        readerVoice.setEllipsize(TextUtils.TruncateAt.END);
        readerVoice.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        readerVoice.setMinHeight(Ui.dp(host, 48));
        voiceHost.addView(readerVoice, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ImageView chevron = new ImageView(host);
        chevron.setImageResource(R.drawable.chevron_right);
        chevron.setColorFilter(dockMuted);
        LinearLayout.LayoutParams chevronParams = new LinearLayout.LayoutParams(Ui.dp(host, 14), Ui.dp(host, 14));
        chevronParams.leftMargin = Ui.dp(host, 2);
        voiceHost.addView(chevron, chevronParams);
        toolRow.addView(voiceHost, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView speed = Ui.text(host, Ui.speed(p().speed()), 13, accent);
        speed.setTypeface(Ui.sans(host, 700));
        speed.setGravity(Gravity.CENTER);
        speed.setSingleLine(true);
        speed.setMinWidth(Ui.dp(host, 48));
        speed.setMinHeight(Ui.dp(host, 48));
        speed.setPadding(Ui.dp(host, 6), 0, Ui.dp(host, 6), 0);
        speed.setBackground(Ui.ripple(host, Color.TRANSPARENT, 12));
        speed.setFocusable(true);
        speed.setOnClickListener(v -> host.speedDialog());
        speed.setContentDescription(tr(R.string.reading_speed_value, Ui.speed(p().speed())));
        toolRow.addView(speed);

        toolRow.addView(Ui.icon(host, R.drawable.text, tr(R.string.text_and_appearance), readerInk, 48,
                v -> host.typographySheet()));
        ImageButton timerButton = Ui.icon(host, R.drawable.timer, tr(R.string.sleep_timer), readerInk, 48,
                v -> host.sleepDialog());
        dockHolder.timer = timerButton;
        toolRow.addView(timerButton);
        dockInner.addView(toolRow);

        LinearLayout progress = Ui.row(host);
        progress.setGravity(Gravity.CENTER_VERTICAL);
        progress.setMinimumHeight(Ui.dp(host, 48));
        progress.setBackground(Ui.ripple(host, Color.TRANSPARENT, 12));
        progress.setFocusable(true);
        progress.setContentDescription(tr(R.string.reading_open_player));
        progress.setOnClickListener(v -> host.show(PLAYER));
        // A tap on the bar seeks there; the times on either side open the p().
        progress.setOnTouchListener((v, event) -> {
            if (readerMeter == null || p() == null) return false;
            int slop = Ui.dp(host, 8);
            float x = event.getX();
            if (x < readerMeter.getLeft() - slop || x > readerMeter.getRight() + slop) return false;
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                float fraction = Math.max(0f, Math.min(1f,
                        (x - readerMeter.getLeft()) / Math.max(1f, readerMeter.getWidth())));
                readerMeter.setFraction(fraction);
                explicitReaderTransport(() -> p().seekChapterFraction(fraction));
            }
            return true;
        });
        TextView elapsed = Ui.text(host, "00:00", 12, dockMuted);
        elapsed.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        elapsed.setMinWidth(Ui.dp(host, 44));
        progress.addView(elapsed);
        readerMeter = Ui.meter(host, 4);
        LinearLayout.LayoutParams meterParams = new LinearLayout.LayoutParams(0, Ui.dp(host, 4), 1);
        meterParams.leftMargin = Ui.dp(host, 10);
        meterParams.rightMargin = Ui.dp(host, 10);
        progress.addView(readerMeter, meterParams);
        readerTime = Ui.text(host, "00:00", 12, dockMuted);
        readerTime.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        readerTime.setMinWidth(Ui.dp(host, 44));
        progress.addView(readerTime);
        dockInner.addView(progress);

        LinearLayout transport = Ui.row(host);
        transport.setGravity(Gravity.CENTER);
        transport.setPadding(0, Ui.dp(host, 6), 0, 0);
        transport.addView(Ui.icon(host, R.drawable.previous, tr(R.string.previous_sentence), readerInk, 48,
                v -> explicitReaderTransport(() -> p().previousSentence())));
        transport.addView(readerSeekControl(10, false, readerInk,
                () -> explicitReaderTransport(() -> p().skipSeconds(-10))));
        readerPlay = readerLightTheme()
                ? Ui.circleIcon(host, R.drawable.play, tr(R.string.play), Color.WHITE, LIGHT_ACCENT, 64, v -> toggleReaderPlayback())
                : Ui.circleIcon(host, R.drawable.play, tr(R.string.play), Ui.PEACH_INK, Ui.PEACH, 64, v -> toggleReaderPlayback());
        LinearLayout.LayoutParams playParams = new LinearLayout.LayoutParams(Ui.dp(host, 64), Ui.dp(host, 64));
        playParams.leftMargin = Ui.dp(host, 4);
        playParams.rightMargin = Ui.dp(host, 4);
        transport.addView(readerPlay, playParams);
        transport.addView(readerSeekControl(30, true, readerInk,
                () -> explicitReaderTransport(() -> p().skipSeconds(30))));
        transport.addView(Ui.icon(host, R.drawable.next, tr(R.string.next_sentence), readerInk, 48,
                v -> explicitReaderTransport(() -> p().nextSentence())));
        dockInner.addView(transport);
        dock.addView(dockInner);
        page.addView(dock);

        dockHolder.voiceHost = voiceHost;
        dockHolder.elapsed = elapsed;
        dockHolder.speed = speed;
        dock.setTag(dockHolder);

        final long savedBook = savedAnchorBook;
        final long savedChapter = savedAnchorChapter;
        final int savedPos = savedAnchorPos;
        final int savedTop = savedAnchorTop;
        final boolean savedSuspended = savedFollowSuspended;
        clearSavedReaderAnchor();
        readerFollow = suppressSaved ? true : !savedSuspended;
        updateReaderReturnButton();
        if (p().passageIndex() >= 0 && p().passageIndex() < passageCount()) {
            readerCurrentSignature = currentPassageSignature(readerMode, readerNeedsTranslation);
        }
        whenReaderLaidOut(list, () -> {
            if (readerList != list || host.screen != READER || p() == null || p().book() == null
                    || p().chapter() == null) return;
            boolean restored = !suppressSaved && savedBook == p().book().id
                    && savedChapter == p().chapter().id && savedPos >= 0 && readerAdapter != null;
            if (restored) {
                readerFollow = !savedSuspended;
                int pos = Math.max(0, Math.min(savedPos, Math.max(0, readerAdapter.getCount() - 1)));
                list.setSelectionFromTop(pos, savedTop);
                updateReaderReturnButton();
                if (readerAutoFollow && readerFollow) requestReaderFollow(false);
            } else {
                readerFollow = suppressSaved ? true : !savedSuspended;
                updateReaderReturnButton();
                if (readerFollow) requestReaderFollow(false);
                else list.setSelection(0);
            }
        });
        if (!statesLoaded && !statesLoading) loadPassageStates();
        loadNextUrl();
        loadBookmarks();
    }

    private void loadNextUrl() {
        Playback pb = p();
        if (pb == null || pb.book() == null || repo() == null) return;
        final long bookId = pb.book().id;
        final int token = ++nextUrlToken;
        repo().nextUrl(bookId, url -> {
            if (!alive() || host.screen != host.READER || token != nextUrlToken) return;
            Playback current = p();
            if (current == null || current.book() == null || current.book().id != bookId) return;
            boolean value = url != null && !url.isEmpty();
            if (value == hasNextUrl) return;
            hasNextUrl = value;
            if (readerAdapter != null) {
                int[] anchor = !readerAutoFollow || !readerFollow ? captureReaderAnchor() : null;
                readerAdapter.notifyDataSetChanged();
                if (anchor != null) restoreReaderAnchor(anchor);
            }
        });
    }

    private void loadBookmarks() {
        Playback pb = p();
        if (pb == null || pb.book() == null || repo() == null) return;
        final long bookId = pb.book().id;
        final int token = ++bookmarksToken;
        repo().bookmarks(bookId, list -> {
            if (!alive() || token != bookmarksToken) return;
            bookmarksBookId = bookId;
            bookmarks = list == null ? Collections.emptyList() : new ArrayList<>(list);
            updateBookmarkIcon();
            if (readerBookmark != null) {
                // Re-bind the visible header/passage error rows if the row state changed with it.
                if (readerList != null && host.screen == host.READER && readerList.getFirstVisiblePosition() == 0) {
                    updateReader();
                }
            }
        });
    }

    View readerHeaderView(View convertView) {
        ReaderHeaderHolder holder;
        if (convertView != null && convertView.getTag() instanceof ReaderHeaderHolder) {
            holder = (ReaderHeaderHolder) convertView.getTag();
        } else {
            LinearLayout root = Ui.column(host);
            root.setPadding(Ui.dp(host, 20), Ui.dp(host, 10), Ui.dp(host, 20), Ui.dp(host, 14));
            TextView chapter = Ui.serif(host, "", 26, readerInk);
            chapter.setTypeface(Ui.serifTypeface(host, 680));
            chapter.setLetterSpacing(-0.02f);
            chapter.setLineSpacing(Ui.dp(host, 4), 1.15f);
            root.addView(chapter);
            TextView status = Ui.text(host, "", 12, highlightColor());
            status.setPadding(0, Ui.dp(host, 8), 0, 0);
            status.setVisibility(View.GONE);
            root.addView(status);
            LinearLayout banner = Ui.column(host);
            banner.setPadding(Ui.dp(host, 14), Ui.dp(host, 12), Ui.dp(host, 14), Ui.dp(host, 12));
            banner.setBackground(readerWarningBackground());
            TextView bannerText = Ui.text(host, "", 13.5f, readerInk);
            bannerText.setLineSpacing(0, 1.15f);
            banner.addView(bannerText);
            TextView bannerAction = designButton(tr(R.string.reading_translate_chapter), R.drawable.languages, 1, v -> {
                if (p() != null) p().translateChapter();
            });
            LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            actionParams.topMargin = Ui.dp(host, 10);
            banner.addView(bannerAction, actionParams);
            banner.setVisibility(View.GONE);
            LinearLayout.LayoutParams bannerParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bannerParams.topMargin = Ui.dp(host, 12);
            root.addView(banner, bannerParams);
            root.setOnClickListener(v -> toggleReaderChrome());
            holder = new ReaderHeaderHolder();
            holder.root = root;
            holder.chapter = chapter;
            holder.status = status;
            holder.banner = banner;
            holder.bannerText = bannerText;
            holder.bannerAction = bannerAction;
            root.setTag(holder);
            convertView = root;
        }
        holder.chapter.setText(p() != null && p().chapter() != null ? p().chapter().title : "");
        holder.chapter.setTextColor(readerInk);
        String status = readerStatusText == null ? "" : readerStatusText;
        holder.status.setText(status);
        holder.status.setTextColor(highlightColor());
        holder.status.setVisibility(status.isEmpty() ? View.GONE : View.VISIBLE);
        bindTranslationBanner(holder);
        return convertView;
    }

    void bindTranslationBanner(ReaderHeaderHolder holder) {
        boolean translating = p() != null && p().translatingChapter();
        double[] gap = !translating && p() != null && readerNeedsTranslation
                && !(p().playing() && !p().paused()) ? translationGap() : null;
        if (!translating && (gap == null || gap[0] < 1)) {
            holder.banner.setVisibility(View.GONE);
            return;
        }
        holder.bannerText.setText(translating ? tr(R.string.reading_translating_chapter)
                : trCount(R.plurals.reading_untranslated, (int) gap[0], Ui.money(gap[1])));
        holder.bannerText.setTextColor(readerInk);
        holder.bannerAction.setVisibility(translating ? View.GONE : View.VISIBLE);
        holder.banner.setVisibility(View.VISIBLE);
    }

    View readerFooterView(View convertView) {
        ReaderFooterHolder holder;
        if (convertView != null && convertView instanceof LinearLayout
                && convertView.getTag() instanceof ReaderFooterHolder) {
            holder = (ReaderFooterHolder) convertView.getTag();
        } else {
            LinearLayout root = Ui.column(host);
            root.setPadding(Ui.dp(host, 20), Ui.dp(host, 18), Ui.dp(host, 20), Ui.dp(host, 28));
            holder = new ReaderFooterHolder();
            holder.end = Ui.serif(host, "", 20, readerInk);
            holder.end.setTypeface(Ui.serifTypeface(host, 650));
            holder.end.setGravity(Gravity.CENTER);
            root.addView(holder.end);
            holder.detail = Ui.text(host, "", 13, readerMutedColor());
            holder.detail.setGravity(Gravity.CENTER);
            holder.detail.setPadding(0, Ui.dp(host, 4), 0, Ui.dp(host, 14));
            root.addView(holder.detail);
            LinearLayout row = Ui.row(host);
            row.setGravity(Gravity.CENTER);
            TextView previous = readerActionButton(tr(R.string.reading_previous_chapter), () -> {
                if (p() != null) p().previousChapter();
            });
            previous.setContentDescription(tr(R.string.reading_previous_chapter));
            TextView next = readerActionButton(tr(R.string.reading_next_chapter), () -> {
                if (p() == null) return;
                if (readerHasNextChapter()) p().nextChapter();
                else host.show(BOOK);
            });
            holder.previous = previous;
            holder.next = next;
            LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, Ui.dp(host, 48), 1);
            left.rightMargin = Ui.dp(host, 6);
            row.addView(previous, left);
            LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(0, Ui.dp(host, 48), 1);
            right.leftMargin = Ui.dp(host, 6);
            row.addView(next, right);
            root.addView(row);
            root.setOnClickListener(v -> toggleReaderChrome());
            root.setTag(holder);
            convertView = root;
        }
        int index = p() == null ? -1 : p().chapterIndex();
        List<Library.ChapterRow> chapters = p() == null ? null : p().chapters();
        boolean hasNext = readerHasNextChapter();
        String nextTitle = hasNext && chapters != null && index + 1 < chapters.size()
                ? chapterDisplay(chapters.get(index + 1).title) : "";
        holder.end.setText(tr(hasNext ? R.string.reading_end_chapter : R.string.reading_end_book));
        holder.end.setTextColor(readerInk);
        holder.detail.setText(hasNext ? (nextTitle.isEmpty() ? tr(R.string.reading_next_download) : tr(R.string.reading_next_title, nextTitle))
                : tr(R.string.reading_last_chapter));
        holder.detail.setTextColor(readerMutedColor());
        holder.previous.setEnabled(index > 0);
        holder.previous.setAlpha(index > 0 ? 1f : 0.38f);
        holder.next.setText(tr(hasNext ? R.string.reading_next_chapter : R.string.reading_book_page));
        holder.next.setContentDescription(tr(hasNext ? R.string.reading_next_chapter : R.string.reading_book_page));
        return convertView;
    }

    boolean readerHasNextChapter() {
        if (p() == null || p().book() == null || p().chapters() == null) return false;
        if (p().chapterIndex() + 1 < p().chapters().size()) return true;
        return hasNextUrl;
    }

    TextView readerActionButton(String label, Runnable action) {
        TextView button = Ui.text(host, label, 13.5f, readerInk);
        button.setTypeface(Ui.sans(host, 720));
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setMinHeight(Ui.dp(host, 48));
        button.setMinWidth(Ui.dp(host, 48));
        button.setPadding(Ui.dp(host, 12), Ui.dp(host, 8), Ui.dp(host, 12), Ui.dp(host, 8));
        button.setBackground(Ui.ripple(host, readerLightTheme() ? 0xffebe3d4 : 0xff28272b, 14));
        button.setOnClickListener(v -> action.run());
        button.setFocusable(true);
        return button;
    }

    View readerPassageView(int passage, View convertView) {
        PassageHolder holder;
        if (convertView != null && convertView.getTag() instanceof PassageHolder) {
            holder = (PassageHolder) convertView.getTag();
            convertView = holder.root;
        } else {
            LinearLayout root = Ui.column(host);
            root.setPadding(Ui.dp(host, 20), 0, Ui.dp(host, 20), Ui.dp(host, 24));
            TextView label = Ui.text(host, tr(R.string.level_original), 12, readerMutedColor());
            label.setTypeface(Ui.sans(host, 700));
            label.setLetterSpacing(0.08f);
            label.setPadding(0, 0, 0, Ui.dp(host, 3));
            label.setVisibility(View.GONE);
            root.addView(label);
            TextView text = Ui.text(host, "", readerFontSize, readerInk);
            text.setTypeface(Ui.serifTypeface(host, 500));
            text.setLineSpacing(0, readerLineSpacing);
            text.setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE);
            text.setPadding(0, Ui.dp(host, 2), 0, 0);
            text.setLongClickable(true);
            text.setClickable(true);
            text.setFocusable(true);
            root.addView(text);
            LinearLayout errorRow = Ui.row(host);
            errorRow.setGravity(Gravity.CENTER_VERTICAL);
            errorRow.setMinimumHeight(Ui.dp(host, 48));
            errorRow.setPadding(Ui.dp(host, 12), Ui.dp(host, 4), Ui.dp(host, 6), Ui.dp(host, 4));
            TextView alert = Ui.text(host, "!", 16, readerErrorColor());
            alert.setTypeface(Ui.sans(host, 800));
            alert.setGravity(Gravity.CENTER);
            alert.setMinWidth(Ui.dp(host, 16));
            alert.setPadding(0, 0, Ui.dp(host, 8), 0);
            alert.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            errorRow.addView(alert);
            TextView errorCode = Ui.text(host, "", 13, readerErrorColor());
            errorCode.setTypeface(Ui.sans(host, 750));
            errorCode.setGravity(Gravity.CENTER_VERTICAL);
            errorCode.setSingleLine(true);
            errorCode.setEllipsize(TextUtils.TruncateAt.END);
            errorRow.addView(errorCode, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView retry = readerActionButton(tr(R.string.reading_retry), () -> { });
            retry.setTextSize(13);
            retry.setTextColor(highlightColor());
            retry.setBackground(Ui.ripple(host, Color.TRANSPARENT, 12));
            retry.setPadding(Ui.dp(host, 12), Ui.dp(host, 8), Ui.dp(host, 12), Ui.dp(host, 8));
            errorRow.addView(retry, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(host, 48)));
            errorRow.setBackground(readerWarningBackground());
            errorRow.setVisibility(View.GONE);
            LinearLayout.LayoutParams errorParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            errorParams.topMargin = Ui.dp(host, 10);
            root.addView(errorRow, errorParams);
            holder = new PassageHolder();
            holder.root = root;
            holder.label = label;
            holder.text = text;
            holder.errorRow = errorRow;
            holder.errorCode = errorCode;
            holder.retry = retry;
            holder.alert = alert;
            root.setTag(holder);
            root.setOnClickListener(v -> toggleReaderChrome());
            text.setOnClickListener(v -> toggleReaderChrome());
            text.setOnLongClickListener(v -> {
                int p = holder.passage;
                if (p >= 0 && p() != null) {
                    Reading.View view = adapterPassageView(p);
                    int offset = holder.downValid ? offsetAt(holder.text, holder.downX, holder.downY) : 0;
                    int sentence = Reading.sentenceIndexAt(view, offset);
                    if (sentence >= 0) passageMenu(p, sentence);
                }
                return true;
            });
            text.setOnTouchListener((v, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    holder.downX = event.getX();
                    holder.downY = event.getY();
                    holder.downValid = true;
                }
                return false;
            });
            retry.setOnClickListener(v -> {
                int p = holder.passage;
                if (p >= 0 && p() != null) {
                    readerRetryAt = System.currentTimeMillis();
                    p().retryPassage(p);
                }
            });
            convertView = root;
        }
        holder.passage = passage;
        CachedPassage cached = cachedPassage(passage);
        Reading.View view = cached.view;
        boolean fallback = Reading.originalFallback(view, readerMode, readerNeedsTranslation);
        String error = cached.error;
        holder.text.setText(styled(view, passage == readerPassageIndex ? readerSentenceIndex : -1, fallback));
        holder.text.setTextSize(readerFontSize);
        holder.text.setLineSpacing(0, readerLineSpacing);
        holder.text.setTypeface(Ui.serifTypeface(host, 500));
        holder.text.setTextColor(fallback ? readerMutedColor() : readerInk);
        holder.view = view;
        holder.label.setVisibility(fallback ? View.VISIBLE : View.GONE);
        holder.label.setTextColor(readerMutedColor());
        boolean failed = error != null;
        holder.errorRow.setVisibility(failed ? View.VISIBLE : View.GONE);
        holder.errorRow.setBackground(readerWarningBackground());
        holder.retry.setContentDescription(tr(R.string.reading_retry_passage, passage + 1));
        holder.retry.setTextColor(highlightColor());
        holder.errorCode.setTextColor(readerErrorColor());
        holder.alert.setTextColor(readerErrorColor());
        if (failed) {
            holder.errorCode.setText(error);
            holder.errorCode.setContentDescription(tr(R.string.reading_error, error));
        }
        holder.signature = passageSignature(view, error, fallback);
        return convertView;
    }

    GradientDrawable readerWarningBackground() {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(readerLightTheme() ? 0xfffbeee2 : 0xff2a2220);
        drawable.setCornerRadius(Ui.dp(host, 16));
        drawable.setStroke(Ui.dp(host, 1), readerLightTheme() ? 0xffe2c4ad : 0xff604437);
        return drawable;
    }

    int offsetAt(TextView text, float x, float y) {
        Layout layout = text.getLayout();
        if (layout == null || layout.getLineCount() <= 0) return 0;
        int line = layout.getLineForVertical((int) Math.max(0, y - text.getTotalPaddingTop()));
        line = Math.max(0, Math.min(layout.getLineCount() - 1, line));
        int offset = layout.getOffsetForHorizontal(line, Math.max(0, x - text.getTotalPaddingLeft()));
        return Math.max(0, Math.min(text.length(), offset));
    }

    void setReaderMode(int mode) {
        if (p() == null) return;
        String chosen = mode == 0 ? Reading.ORIGINAL : mode == 1 ? Reading.VIETNAMESE : Reading.BILINGUAL;
        if (!chosen.equals(playerMode())) p().setMode(chosen);
        updateReader();
    }

    int themeBackground(int theme) {
        switch (theme) {
            case Ui.THEME_AMOLED: return 0xff000000;
            case Ui.THEME_LIGHT: return 0xfff7f2e7;
            case Ui.THEME_SEPIA: return 0xfff0e2c6;
            default: return Ui.BG;
        }
    }

    int themeText(int theme) {
        return theme == Ui.THEME_LIGHT || theme == Ui.THEME_SEPIA ? 0xff201d18 : 0xfff2f0fa;
    }

    int highlightColor() {
        return readerLightTheme() ? 0xff8a5a12 : 0xffffbf94;
    }

    float readingSize() {
        return host.getSharedPreferences("ui", 0).getFloat("font", 18f);
    }

    float lineSpacing() {
        return host.getSharedPreferences("ui", 0).getFloat("spacing", 1.25f);
    }

    void updateReaderTabs() {
        int mode = Reading.BILINGUAL.equals(readerMode) ? 2 : Reading.VIETNAMESE.equals(readerMode) ? 1 : 0;
        boolean light = readerLightTheme();
        for (int i = 0; i < readerModeTabs.length; i++) {
            boolean on = i == mode;
            readerModeTabs[i].setTextColor(on ? (light ? 0xff7a4b18 : Ui.PEACH)
                    : (light ? 0xff6b5c46 : 0xffb4afb1));
            readerModeTabs[i].setBackground(on ? Ui.background(host,
                    light ? 0xffffffff : 0xff412f29, 11) : null);
            readerModeTabs[i].setTypeface(Ui.sans(host, on ? 800 : 700));
            readerModeTabs[i].setSelected(on);
            String name = i == 0 ? tr(R.string.mode_original) : i == 1 ? host.targetLabel() : tr(R.string.mode_bilingual);
            readerModeTabs[i].setContentDescription(tr(on ? R.string.reading_mode_selected : R.string.reading_mode_description, name));
        }
        if (readerTabsBar != null) {
            readerTabsBar.setBackground(Ui.background(host, light ? 0xffe9e5da : 0xff202024, 15));
        }
    }

    void updateReader() {
        if (readerList == null || readerAdapter == null || p() == null || host.screen != READER) return;
        if (p().book() == null || p().chapter() == null) return;
        if (readerBookLabel != null) readerBookLabel.setText(shortBookTitle(p().book()));
        List<String> currentPassages = p().passages() == null ? Collections.emptyList() : p().passages();
        String mode = playerMode();
        boolean needs = currentNeedsTranslation(mode, p().passageIndex());
        float size = readingSize();
        float spacing = lineSpacing();
        String status = p().status() == null ? "" : p().status();
        int chapters = p().chapters() == null ? 0 : p().chapters().size();
        boolean chapterChanged = readerBookId != p().book().id || readerChapterId != p().chapter().id
                || readerPassageCount != currentPassages.size()
                || readerAdapter.sourceList != currentPassages;
        boolean styleChanged = !mode.equals(readerMode) || size != readerFontSize
                || spacing != readerLineSpacing || needs != readerNeedsTranslation;
        boolean highlightChanged = readerPassageIndex != p().passageIndex()
                || readerSentenceIndex != p().sentenceIndex();
        boolean statusChanged = !status.equals(readerStatusText);
        boolean chaptersChanged = chapters != readerChapterCount;
        long now = System.currentTimeMillis();
        boolean active = p().playing() && !p().paused();
        boolean playbackStarted = active && !readerPlaybackActive;
        readerPlaybackActive = active;
        boolean retryRecent = now - readerRetryAt < READER_RETRY_REFRESH_MS;
        boolean refreshVisible = retryRecent || now - readerVisibleRefreshAt >= READER_VISIBLE_REFRESH_MS;
        if (p().passageIndex() != readerBookmarkPassage) updateBookmarkIcon();
        boolean scrolling = readerScrollState != AbsListView.OnScrollListener.SCROLL_STATE_IDLE;
        if (scrolling && !chapterChanged) {
            readerDeferredUpdate = true;
        } else if (chapterChanged) {
            readerDeferredUpdate = false;
            readerStatusText = status;
            readerChapterCount = chapters;
            readerBookId = p().book().id;
            readerChapterId = p().chapter().id;
            readerPassageCount = currentPassages.size();
            readerMode = mode;
            readerNeedsTranslation = needs;
            readerFontSize = size;
            readerLineSpacing = spacing;
            updateReaderTabs();
            readerPassageIndex = p().passageIndex();
            readerSentenceIndex = p().sentenceIndex();
            readerVisibleRefreshAt = now;
            readerAdapter.setPassages(p().book().id, p().chapter().id, currentPassages);
            ensureStatesChapter();
            if (!statesLoaded && !statesLoading) loadPassageStates();
            loadNextUrl();
            if (bookmarksBookId != p().book().id || bookmarks.isEmpty()) loadBookmarks();
            resetPassageCache();
            readerCurrentSignature = currentPassageSignature(mode, needs);
            updateReaderReturnButton();
            if (readerFollow) requestReaderFollow(false);
            else readerList.setSelection(0);
        } else {
            readerStatusText = status;
            readerChapterCount = chapters;
            int previousPassage = readerPassageIndex;
            if (statusChanged && readerNeedsTranslation) passageCache.clear();
            boolean followAfter = false;
            boolean notify = false;
            boolean followAnimate = false;
            if (styleChanged) {
                readerMode = mode;
                readerNeedsTranslation = needs;
                readerFontSize = size;
                readerLineSpacing = spacing;
                resetPassageCache();
                updateReaderTabs();
                notify = true;
                followAfter = readerFollow;
                followAnimate = false;
            }
            if (highlightChanged) {
                readerPassageIndex = p().passageIndex();
                readerSentenceIndex = p().sentenceIndex();
                followAfter = followAfter || readerFollow;
                followAnimate = true;
            }
            if (refreshVisible) {
                readerVisibleRefreshAt = now;
                refreshPassageRevision();
                String currentSig = currentPassageSignature(mode, needs);
                boolean currentChanged = !currentSig.equals(readerCurrentSignature);
                boolean visibleChanged = visiblePassageContentChanged();
                readerCurrentSignature = currentSig;
                if (currentChanged || visibleChanged) {
                    notify = true;
                    followAfter = followAfter || readerFollow;
                    // A late translation, manual edit or font reflow changes the offsets of
                    // the rendered text; snap to the recalculated sentence instead of
                    // animating from stale geometry.
                    followAnimate = false;
                }
            } else {
                scheduleReaderRefresh(now);
            }
            if (chaptersChanged) notify = true;
            if (notify) {
                boolean follow = readerAutoFollow && followAfter;
                int[] anchor = follow ? null : captureReaderAnchor();
                readerAdapter.notifyDataSetChanged();
                if (anchor != null) restoreReaderAnchor(anchor);
                if (follow) {
                    requestReaderFollow(followAnimate);
                } else if (statusChanged) {
                    refreshHeaderIfVisible();
                }
            } else {
                if (highlightChanged) {
                    updatePassageRow(previousPassage);
                    if (previousPassage != p().passageIndex()) updatePassageRow(p().passageIndex());
                }
                if (statusChanged) refreshHeaderIfVisible();
            }
        }
        if (readerAutoFollow && playbackStarted && !readerFollow) {
            readerFollow = true;
            updateReaderReturnButton();
            requestReaderFollow(true);
        } else if (!readerFollow) {
            updateReaderReturnButton();
        }
        if (readerPlay != null) {
            readerPlay.setImageResource(active ? R.drawable.pause : R.drawable.play);
            readerPlay.setContentDescription(tr(active ? R.string.pause : R.string.play));
        }
        if (readerVoice != null) {
            readerVoice.setText(p().narrationName());
            readerVoice.setTextColor(readerInk);
        }
        long position = p().chapterPositionMs();
        long total = Math.max(1, p().chapterDurationMs());
        int muted = readerLightTheme() ? 0xff6b5c46 : Ui.MUTED;
        if (readerTime != null) {
            readerTime.setText(Ui.time(total));
            readerTime.setTextColor(muted);
        }
        if (readerMeter != null) {
            readerMeter.colors(readerLightTheme() ? 0xffcdbfa6 : 0xff424146,
                    readerLightTheme() ? LIGHT_ACCENT : Ui.PEACH);
            readerMeter.setFraction(p().chapterProgress());
        }
        if (readerDock != null && readerDock.getTag() instanceof ReaderDockHolder) {
            ReaderDockHolder dock = (ReaderDockHolder) readerDock.getTag();
            if (dock.elapsed != null) {
                dock.elapsed.setText(Ui.time(position));
                dock.elapsed.setTextColor(muted);
            }
            if (dock.speed != null) {
                String speed = Ui.speed(p().speed());
                dock.speed.setText(speed);
                dock.speed.setTextColor(highlightColor());
                dock.speed.setContentDescription(tr(R.string.reading_speed_value, speed));
            }
            if (dock.voiceHost != null) {
                dock.voiceHost.setContentDescription(tr(R.string.reading_open_player_voice, p().narrationName()));
            }
            if (dock.timer != null) {
                boolean timerOn = p().sleepMinutes() > 0 || p().sleepAtChapterEnd();
                dock.timer.setColorFilter(timerOn ? Ui.PEACH : readerInk);
                dock.timer.setContentDescription(tr(R.string.reading_timer_value, host.sleepLabel()));
            }
        }
    }

    void scheduleReaderRefresh(long now) {
        if (readerRefreshScheduled) return;
        long elapsed = now - readerVisibleRefreshAt;
        long delay = Math.max(1L, READER_VISIBLE_REFRESH_MS - elapsed);
        readerRefreshScheduled = true;
        host.handler.postDelayed(readerRefresh, delay);
    }

    String currentPassageSignature(String mode, boolean needs) {
        if (p() == null || passageCount() <= 0) return "";
        int passage = Math.max(0, Math.min(p().passageIndex(), passageCount() - 1));
        CachedPassage cached = readerAdapter != null ? cachedPassage(passage) : null;
        Reading.View view = cached != null ? cached.view : safePassageView(passage);
        boolean fallback = Reading.originalFallback(view, mode, needs);
        String error = needs ? (cached != null ? cached.error : safePassageError(passage)) : null;
        return passageSignature(view, error, fallback);
    }

    void invalidateReaderContent() {
        resetStates();
        readerVisibleRefreshAt = 0;
        if (host.screen == READER && readerList != null) {
            loadPassageStates();
            updateReader();
        }
    }

    void updatePassageRow(int passage) {
        if (readerAdapter == null || passage < 0 || passage >= passageCount()) return;
        View child = passageChild(passage);
        if (child != null) readerPassageView(passage, child);
    }

    boolean visiblePassageContentChanged() {
        if (readerList == null || p() == null) return false;
        String mode = readerMode;
        boolean needs = readerNeedsTranslation;
        for (int i = 0; i < readerList.getChildCount(); i++) {
            View child = readerList.getChildAt(i);
            if (child == null || !(child.getTag() instanceof PassageHolder)) continue;
            PassageHolder holder = (PassageHolder) child.getTag();
            int passage = holder.passage;
            if (passage < 0 || passage >= passageCount()) continue;
            CachedPassage cached = cachedPassage(passage);
            Reading.View view = cached.view;
            String error = needs ? cached.error : null;
            boolean fallback = Reading.originalFallback(view, mode, needs);
            if (!passageSignature(view, error, fallback).equals(holder.signature)) return true;
        }
        return false;
    }

    void refreshHeaderIfVisible() {
        if (readerList == null || readerList.getChildCount() == 0) return;
        if (readerList.getFirstVisiblePosition() != 0) return;
        View child = readerList.getChildAt(0);
        if (child == null || !(child.getTag() instanceof ReaderHeaderHolder)) return;
        ReaderHeaderHolder holder = (ReaderHeaderHolder) child.getTag();
        holder.chapter.setText(p() != null && p().chapter() != null ? p().chapter().title : "");
        String status = readerStatusText == null ? "" : readerStatusText;
        holder.status.setText(status);
        holder.status.setVisibility(status.isEmpty() ? View.GONE : View.VISIBLE);
    }

    CharSequence styled(Reading.View view, int highlightSentence, boolean originalFallback) {
        String text = view.text == null ? "" : view.text;
        SpannableString span = new SpannableString(text);
        boolean bilingual = Reading.BILINGUAL.equals(playerMode()) && view.translated;
        int muted = readerMutedColor();
        int translation = readerTranslationColor();
        for (Reading.Block block : view.blocks) {
            int start = Math.max(0, Math.min(text.length(), block.start));
            int end = Math.max(start, Math.min(text.length(), block.end));
            if (end <= start) continue;
            if (bilingual && !block.translation) {
                span.setSpan(new TypefaceSpan(Ui.sans(host, 520)), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                span.setSpan(new RelativeSizeSpan(0.833f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                span.setSpan(new ForegroundColorSpan(muted), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else {
                span.setSpan(new TypefaceSpan(Ui.serifTypeface(host, 500)), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                span.setSpan(new ForegroundColorSpan(originalFallback ? muted : translation), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        if (highlightSentence >= 0 && highlightSentence < view.sentences.size()) {
            Passages.Sentence sentence = view.sentences.get(highlightSentence);
            int start = Math.max(0, Math.min(text.length(), sentence.start));
            int end = Math.max(start, Math.min(text.length(), sentence.end));
            if (end > start) {
                span.setSpan(new ForegroundColorSpan(highlightColor()), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return span;
    }

    void suspendReaderFollow() {
        if (!readerFollow) {
            cancelReaderScroll();
            return;
        }
        readerFollow = false;
        readerFollowToken++;
        readerFollowPending = false;
        cancelReaderScroll();
        updateReaderReturnButton();
    }

    void enableReaderFollow(boolean animate) {
        if (host.screen != READER || readerList == null || p() == null) return;
        readerFollow = true;
        updateReaderReturnButton();
        requestReaderFollow(animate);
    }

    void returnToCurrent() {
        if (p() == null || readerList == null) return;
        enableReaderFollow(true);
    }

    void toggleReaderPlayback() {
        if (p() == null) return;
        boolean wasActive = p().playing() && !p().paused();
        p().toggle();
        if (!wasActive && p().playing() && !p().paused()) enableReaderFollow(true);
    }

    void explicitReaderTransport(Runnable action) {
        if (p() == null) return;
        action.run();
        enableReaderFollow(true);
    }

    void updateReaderReturnButton() {
        if (readerReturn == null) return;
        boolean show = (!readerAutoFollow || !readerFollow) && p() != null
                && p().book() != null && p().chapter() != null;
        readerReturn.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    void toggleReaderChrome() {
        if (host.screen != READER || readerList == null) return;
        int[] anchor = readerAutoFollow && readerFollow ? null : captureReaderAnchor();
        readerChromeHidden = !readerChromeHidden;
        if (readerTopBar != null) readerTopBar.setVisibility(readerChromeHidden ? View.GONE : View.VISIBLE);
        if (readerTabsBar != null) readerTabsBar.setVisibility(readerChromeHidden ? View.GONE : View.VISIBLE);
        if (readerDock != null) readerDock.setVisibility(readerChromeHidden ? View.GONE : View.VISIBLE);
        host.applyImmersive(readerChromeHidden);
        applyReaderInsets();
        if (readerAutoFollow && readerFollow) requestReaderFollow(false);
        else restoreReaderAnchor(anchor);
    }

    void applyReaderInsets() {
        if (readerList == null) return;
        int top = readerChromeHidden ? host.insetTop : 0;
        int bottom = readerChromeHidden ? host.insetBottom : 0;
        boolean changed = readerList.getPaddingTop() != top || readerList.getPaddingBottom() != bottom
                || readerList.getClipToPadding() != readerChromeHidden;
        readerList.setPadding(0, top, 0, bottom);
        readerList.setClipToPadding(readerChromeHidden);
        if (readerReturn != null) {
            ViewGroup.LayoutParams raw = readerReturn.getLayoutParams();
            if (raw instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) raw;
                int margin = (readerChromeHidden ? host.insetBottom : 0) + Ui.dp(host, 8);
                if (lp.bottomMargin != margin) {
                    lp.bottomMargin = margin;
                    readerReturn.setLayoutParams(lp);
                }
            }
        }
        if (changed && host.screen == READER && readerAutoFollow && readerFollow && readerList.getHeight() > 0) {
            requestReaderFollow(false);
        }
    }

    int[] captureReaderAnchor() {
        if (readerList == null || readerAdapter == null || readerList.getChildCount() == 0) return null;
        int first = readerList.getFirstVisiblePosition();
        View child = readerList.getChildAt(0);
        if (first < 0 || child == null) return null;
        return new int[]{first, child.getTop() - readerList.getPaddingTop()};
    }

    void restoreReaderAnchor(int[] anchor) {
        if (anchor == null || readerList == null || readerAdapter == null) return;
        int count = readerAdapter.getCount();
        if (count <= 0) return;
        int pos = Math.max(0, Math.min(anchor[0], count - 1));
        readerList.setSelectionFromTop(pos, anchor[1]);
    }

    void captureSavedReaderAnchor() {
        if (p() == null || p().book() == null || p().chapter() == null || readerList == null) {
            savedAnchorPos = -1;
            return;
        }
        int[] anchor = captureReaderAnchor();
        savedAnchorBook = p().book().id;
        savedAnchorChapter = p().chapter().id;
        savedAnchorPos = anchor == null ? -1 : anchor[0];
        savedAnchorTop = anchor == null ? 0 : anchor[1];
        savedFollowSuspended = !readerFollow;
    }

    void clearSavedReaderAnchor() {
        savedAnchorBook = -1;
        savedAnchorChapter = -1;
        savedAnchorPos = -1;
        savedAnchorTop = 0;
        savedFollowSuspended = false;
    }

    void whenReaderLaidOut(View view, Runnable action) {
        if (view == null) return;
        final ViewTreeObserver observer = view.getViewTreeObserver();
        if (!observer.isAlive()) {
            view.post(() -> {
                if (alive()) action.run();
            });
            return;
        }
        observer.addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() {
                ViewTreeObserver current = view.getViewTreeObserver();
                if (current.isAlive()) current.removeOnGlobalLayoutListener(this);
                if (observer.isAlive()) observer.removeOnGlobalLayoutListener(this);
                if (alive()) action.run();
            }
        });
        view.requestLayout();
    }

    void requestReaderFollow(final boolean animate) {
        if (!readerFollow || host.screen != READER || readerList == null || readerAdapter == null
                || p() == null) return;
        final int token = ++readerFollowToken;
        readerFollowPending = true;
        final ListView list = readerList;
        whenReaderLaidOut(list, () -> {
            if (token != readerFollowToken || readerList != list || host.screen != READER || !readerFollow
                    || p() == null) return;
            readerFollowPending = false;
            followCurrentNow(animate);
        });
    }

    void cancelReaderScroll() {
        readerScrollToken++;
    }

    void followCurrentNow(boolean animate) {
        if (!readerFollow || host.screen != READER || p() == null || readerList == null
                || readerAdapter == null) return;
        int passage = p().passageIndex();
        int sentence = p().sentenceIndex();
        if (passage < 0 || passage >= passageCount()) return;
        cancelReaderScroll();
        if (adjustToSentence(passage, sentence, animate)) return;
        ensurePassageVisibleNow(passage, sentence);
    }

    View passageChild(int passage) {
        if (readerList == null) return null;
        int index = (passage + 1) - readerList.getFirstVisiblePosition();
        if (index < 0 || index >= readerList.getChildCount()) return null;
        View child = readerList.getChildAt(index);
        if (child != null && child.getTag() instanceof PassageHolder
                && ((PassageHolder) child.getTag()).passage == passage) return child;
        return null;
    }

    int[] visibleReadingBand() {
        if (readerList == null) return null;
        int height = readerList.getHeight();
        if (height <= 0) return null;
        int margin = Math.max(Ui.dp(host, 16), height / 12);
        int top = readerList.getPaddingTop() + margin;
        int bottom = height - readerList.getPaddingBottom() - margin;
        if (bottom <= top) {
            top = readerList.getPaddingTop();
            bottom = height - readerList.getPaddingBottom();
        }
        if (bottom <= top) return null;
        return new int[]{top, bottom};
    }

    int[] sentenceBounds(View passageView, int passage, int sentence) {
        if (passageView == null || !(passageView.getTag() instanceof PassageHolder)) return null;
        PassageHolder holder = (PassageHolder) passageView.getTag();
        Reading.View view = holder.view != null ? holder.view : safePassageView(passage);
        if (view == null || view.sentences == null || view.sentences.isEmpty()) return null;
        Layout layout = holder.text.getLayout();
        if (layout == null || layout.getLineCount() <= 0) return null;
        int s = Math.max(0, Math.min(sentence, view.sentences.size() - 1));
        Passages.Sentence target = view.sentences.get(s);
        int length = holder.text.length();
        int start = Math.max(0, Math.min(length, target.start));
        int end = Math.max(start, Math.min(length, target.end));
        int firstLine = layout.getLineForOffset(start);
        int lastLine = layout.getLineForOffset(Math.max(start, end - 1));
        int textTop = holder.text.getTop() + holder.text.getTotalPaddingTop();
        return new int[]{textTop + layout.getLineTop(firstLine), textTop + layout.getLineBottom(lastLine)};
    }

    boolean adjustToSentence(int passage, int sentence, boolean animate) {
        if (readerList == null || p() == null) return false;
        View child = passageChild(passage);
        if (child == null) return false;
        int[] bounds = sentenceBounds(child, passage, sentence);
        int[] band = visibleReadingBand();
        if (bounds == null || band == null) return false;
        int childTop = child.getTop();
        int sentenceTop = childTop + bounds[0];
        int sentenceBottom = childTop + bounds[1];
        int lead = (band[1] - band[0]) / 4;
        int delta = Reading.followDelta(sentenceTop, sentenceBottom, band[0], band[1], lead);
        if (delta == 0) return true;
        if (animate) {
            animateReaderScrollBy(delta);
        } else {
            int relativeTop = childTop - readerList.getPaddingTop();
            readerList.setSelectionFromTop(passage + 1, relativeTop - delta);
        }
        return true;
    }

    void ensurePassageVisibleNow(int passage, int sentence) {
        if (readerList == null || readerAdapter == null || p() == null) return;
        if (passage < 0 || passage >= passageCount()) return;
        int width = readerList.getWidth() - readerList.getPaddingLeft() - readerList.getPaddingRight();
        int[] band = visibleReadingBand();
        if (width <= 0 || band == null) return;
        View probe = null;
        try {
            probe = readerAdapter.getView(passage + 1, null, readerList);
            if (probe == null) {
                readerList.setSelectionFromTop(passage + 1, 0);
                return;
            }
            probe.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            probe.layout(0, 0, probe.getMeasuredWidth(), probe.getMeasuredHeight());
        } catch (RuntimeException ignored) {
            readerList.setSelectionFromTop(passage + 1, 0);
            return;
        }
        int[] bounds = sentenceBounds(probe, passage, sentence);
        if (bounds == null) {
            readerList.setSelectionFromTop(passage + 1, 0);
            return;
        }
        int lead = (band[1] - band[0]) / 4;
        int targetTop = Reading.followTargetTop(bounds[0], bounds[1], band[0], band[1], lead);
        int desiredChildTop = targetTop - bounds[0];
        readerList.setSelectionFromTop(passage + 1, desiredChildTop - readerList.getPaddingTop());
    }

    void animateReaderScrollBy(final int delta) {
        if (readerList == null || delta == 0) return;
        cancelReaderScroll();
        final ListView list = readerList;
        final int token = readerScrollToken;
        final long start = SystemClock.uptimeMillis();
        final long duration = Math.max(140L, Math.min(300L, 120L + Math.abs(delta) / 4L));
        final int[] moved = {0};
        Runnable step = new Runnable() {
            @Override public void run() {
                if (token != readerScrollToken || readerList != list || !readerFollow
                        || host.screen != READER) return;
                long elapsed = SystemClock.uptimeMillis() - start;
                float fraction = Math.min(1f, elapsed / (float) duration);
                float eased = 1f - (float) Math.pow(1f - fraction, 3f);
                int target = Math.round(delta * eased);
                int stepPixels = target - moved[0];
                if (stepPixels != 0) {
                    moved[0] = target;
                    list.scrollListBy(stepPixels);
                }
                if (fraction < 1f) list.postOnAnimation(this);
            }
        };
        list.postOnAnimation(step);
    }

    void readerMenu() {
        if (p() == null || p().book() == null) return;
        Library.BookRow book = p().book();
        // The timer, speed and voice already sit on the dock and p(), so the menu leaves them out.
        List<String> headers = List.of(tr(R.string.reading_navigation), tr(host.screen == PLAYER ? R.string.reading_listen : R.string.reading_display), tr(R.string.reading_this_book));
        List<List<String>> groups = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        List<String> move = new ArrayList<>(List.of(tr(R.string.contents), tr(R.string.bookmarks_and_notes)));
        actions.add(host::chapterList);
        actions.add(() -> host.bookmarksDialog(book));
        if (p().chapterIndex() > 0) {
            move.add(tr(R.string.reading_previous_chapter));
            actions.add(() -> { p().previousChapter(); host.updatePlayer(); });
        }
        move.add(tr(R.string.reading_next_chapter));
        actions.add(() -> { p().nextChapter(); host.updatePlayer(); });
        groups.add(move);
        if (host.screen == PLAYER) {
            groups.add(List.of(tr(R.string.reading_open_reader), tr(R.string.reading_translation_mode)));
            actions.add(host::openReadAlong);
            actions.add(host::modeDialog);
        } else {
            groups.add(List.of(tr(R.string.text_and_appearance), tr(R.string.reading_translation_mode),
                    tr(host.immersive ? R.string.reading_exit_fullscreen : R.string.reading_fullscreen)));
            actions.add(host::typographySheet);
            actions.add(host::modeDialog);
            actions.add(() -> host.applyImmersive(!host.immersive));
        }
        groups.add(List.of(tr(R.string.book_settings), tr(R.string.reading_name_pronunciation)));
        actions.add(() -> host.openBookSheet("book", book, READER));
        actions.add(() -> host.openBookSheet("names", book, READER));
        Ui.chooseSections(host, tr(host.screen == PLAYER ? R.string.reading_listening : R.string.reading_reading), null, headers, groups, -1,
                which -> actions.get(which).run());
    }

    void modeDialog() {
        if (p() == null) return;
        String target = host.targetLabel();
        List<String> items = List.of(tr(R.string.reading_original), target, tr(R.string.mode_bilingual));
        String mode = playerMode();
        int current = Reading.BILINGUAL.equals(mode) ? 2 : Reading.VIETNAMESE.equals(mode) ? 1 : 0;
        Ui.choose(host, tr(R.string.reading_translation_mode), items, current, which -> {
            p().setMode(which == 0 ? Reading.ORIGINAL : which == 1 ? Reading.VIETNAMESE : Reading.BILINGUAL);
            host.refreshScreen();
        });
    }

    void passageMenu(int passage, int sentence) {
        if (p() == null || p().book() == null) return;
        String quote = sentenceText(passage, sentence);
        List<Integer> ids = new ArrayList<>(List.of(R.string.reading_play_from, R.string.reading_add_bookmark, R.string.reading_add_note,
                R.string.reading_copy_passage));
        if (readerNeedsTranslation) ids.addAll(List.of(R.string.reading_retranslate, R.string.reading_edit_translation));
        ids.add(R.string.reading_regenerate_audio);
        List<String> items = new ArrayList<>();
        for (int id : ids) items.add(tr(id));
        Ui.choose(host, tr(R.string.reading_passage_number, passage + 1), quote, items, which -> {
            switch (ids.get(which)) {
                case R.string.reading_play_from:
                    p().playFrom(passage, sentence);
                    enableReaderFollow(true);
                    break;
                case R.string.reading_add_bookmark: addBookmark(passage, sentence, false); break;
                case R.string.reading_add_note: addBookmark(passage, sentence, true); break;
                case R.string.reading_copy_passage: copyPassage(passage); break;
                case R.string.reading_retranslate: p().retranslate(passage); break;
                case R.string.reading_edit_translation: editTranslation(passage); break;
                default: p().regenerateAudio(passage); break;
            }
        });
    }

    String sentenceText(int passage, int sentence) {
        Reading.View view = adapterPassageView(passage);
        if (view == null || sentence < 0 || sentence >= view.sentences.size()) return "";
        return view.sentences.get(sentence).text;
    }

    void editTranslation(int passage) {
        if (p() == null) return;
        String current = translations.get(passage);
        if (current == null) current = "";
        String target = host.targetLabel();
        Ui.promptQuoted(host, tr(R.string.reading_edit_translation), p().original(passage), tr(R.string.reading_target_passage, target), current,
                true, false, tr(R.string.save), value -> !value.isEmpty(), tr(R.string.reading_translation_empty), value -> {
                    p().editTranslation(passage, value);
                    invalidateReaderContent();
                });
    }

    void addBookmark(int passage, int sentence, boolean withNote) {
        Playback pb = p();
        if (pb == null || pb.book() == null || pb.chapter() == null || repo() == null) return;
        final Library.BookRow book = pb.book();
        final Library.ChapterRow chapter = pb.chapter();
        Reading.View view = safePassageView(passage);
        int offset = sentence >= 0 && sentence < view.sentences.size() ? view.sentences.get(sentence).start : 0;
        if (withNote) {
            Ui.promptQuoted(host, tr(R.string.reading_add_note), sentenceText(passage, sentence), tr(R.string.note), "", true, false,
                    tr(R.string.save), null, null, value -> repo().addBookmark(book.id, chapter.id, passage, sentence, offset,
                            value, id -> {
                                if (!alive()) return;
                                loadBookmarks();
                                updateBookmarkIcon();
                                Ui.toast(host, tr(R.string.reading_note_saved));
                            }));
            return;
        }
        repo().addBookmark(book.id, chapter.id, passage, sentence, offset, "", id -> {
            if (!alive()) return;
            loadBookmarks();
            updateBookmarkIcon();
            Ui.snackbar(host, tr(R.string.reading_bookmark_added), tr(R.string.undo), () -> {
                repo().deleteBookmark(id, ignored -> {
                    if (!alive()) return;
                    loadBookmarks();
                    updateBookmarkIcon();
                });
            });
        });
    }

    /** Bookmark on the passage being read, if any; the header icon toggles it. */
    Library.Bookmark currentBookmark() {
        Playback pb = p();
        if (pb == null || pb.book() == null || pb.chapter() == null || bookmarksBookId != pb.book().id) return null;
        for (Library.Bookmark bookmark : bookmarks)
            if (bookmark.chapterId == pb.chapter().id && bookmark.passageIndex == pb.passageIndex()) return bookmark;
        return null;
    }

    void toggleBookmark() {
        Library.Bookmark existing = currentBookmark();
        if (existing == null) {
            addBookmark(p().passageIndex(), p().sentenceIndex(), false);
            return;
        }
        repo().deleteBookmark(existing.id, ignored -> {
            if (!alive()) return;
            loadBookmarks();
            updateBookmarkIcon();
            Ui.snackbar(host, tr(R.string.reading_bookmark_removed), tr(R.string.undo), () -> restoreBookmark(existing));
        });
    }

    void restoreBookmark(final Library.Bookmark bookmark) {
        repo().addBookmark(bookmark.bookId, bookmark.chapterId, bookmark.passageIndex,
                bookmark.sentenceIndex, bookmark.charOffset, bookmark.note, id -> {
                    if (!alive()) return;
                    loadBookmarks();
                    updateBookmarkIcon();
                });
    }

    void updateBookmarkIcon() {
        if (readerBookmark == null) return;
        boolean marked = currentBookmark() != null;
        readerBookmarkPassage = p() == null ? -1 : p().passageIndex();
        readerBookmark.setImageResource(marked ? R.drawable.bookmark : R.drawable.bookmark_outline);
        readerBookmark.setColorFilter(marked ? highlightColor() : readerInk);
        readerBookmark.setContentDescription(tr(marked ? R.string.reading_remove_bookmark : R.string.reading_mark));
    }

    void copyPassage(int passage) {
        String text = safePassageView(passage).text;
        android.content.ClipboardManager clipboard = host.getSystemService(android.content.ClipboardManager.class);
        clipboard.setPrimaryClip(ClipData.newPlainText(tr(R.string.reading_passage), text));
        Ui.toast(host, tr(R.string.reading_passage_copied));
    }

    void openReadAlong() {
        if (p() == null) return;
        // Reader navigation must not change the narration language or restart playback.
        clearSavedReaderAnchor();
        readerRestoreSuppressed = true;
        host.show(READER);
        returnToCurrent();
    }

    private static final class PassageHolder {
        int passage = -1;
        float downX, downY;
        boolean downValid;
        String signature = "";
        Reading.View view;
        LinearLayout root;
        TextView label, text, errorCode, retry, alert;
        View errorRow;
    }

    private static final class ReaderDockHolder {
        View voiceHost;
        TextView elapsed, speed;
        ImageButton timer;
    }

    private static final class ReaderHeaderHolder {
        LinearLayout root, banner;
        TextView chapter, status, bannerText, bannerAction;
    }

    private static final class ReaderFooterHolder {
        TextView end, detail, previous, next;
        LinearLayout root;
    }

    private final class ReaderAdapter extends BaseAdapter {
        private long bookId = -1, chapterId = -1;
        private List<String> sourceList = Collections.emptyList();
        private List<String> passages = Collections.emptyList();

        void setPassages(long bookId, long chapterId, List<String> list) {
            this.bookId = bookId;
            this.chapterId = chapterId;
            sourceList = list == null ? Collections.emptyList() : list;
            passages = list == null ? Collections.emptyList() : new ArrayList<>(list);
            notifyDataSetChanged();
        }

        @Override public int getCount() {
            return passages.size() + 2;
        }

        @Override public int getViewTypeCount() { return 3; }

        @Override public int getItemViewType(int position) {
            if (position == 0) return READER_HEADER;
            if (position == getCount() - 1) return READER_FOOTER;
            return READER_PASSAGE;
        }

        @Override public Object getItem(int position) { return position; }

        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            int type = getItemViewType(position);
            if (type == READER_HEADER) return readerHeaderView(convertView);
            if (type == READER_FOOTER) return readerFooterView(convertView);
            return readerPassageView(position - 1, convertView);
        }
    }

    private static final class CachedPassage {
        Reading.View view;
        String error;
    }


    final Runnable readerRefresh = new Runnable() {
        @Override public void run() {
            readerRefreshScheduled = false;
            if (host.started && host.screen == READER && readerList != null && alive()) updateReader();
        }
    };

    Reading.View safePassageView(int passage) {
        Playback pb = p();
        String mode = playerMode();
        if (pb == null || passage < 0) return Reading.build("", null, mode);
        List<String> list = statePassages.isEmpty()
                ? (pb.passages() == null ? Collections.emptyList() : pb.passages()) : statePassages;
        String original = passage < list.size() && list.get(passage) != null ? list.get(passage) : "";
        String translation = Reading.ORIGINAL.equals(mode) ? null : translations.get(passage);
        if (Boolean.TRUE.equals(sameLanguage.get(passage))) translation = null;
        try {
            return Reading.build(original, translation, mode);
        } catch (RuntimeException e) {
            return Reading.build("", null, mode);
        }
    }

    CachedPassage cachedPassage(int passage) {
        ensurePassageCacheKey();
        CachedPassage cached = passageCache.get(passage);
        if (cached != null) return cached;
        CachedPassage result = new CachedPassage();
        if (readerAdapter == null || passage < 0 || passage >= readerAdapter.passages.size()) {
            result.view = safePassageView(passage);
            return result;
        }
        String original = readerAdapter.passages.get(passage);
        if (original == null) original = "";
        String mode = playerMode();
        String translation = null;
        if (adapterShowsCurrentChapter()) {
            if (!Reading.ORIGINAL.equals(mode) && !Boolean.TRUE.equals(sameLanguage.get(passage))) {
                translation = translations.get(passage);
            }
            if (readerNeedsTranslation) result.error = safePassageError(passage);
        }
        try {
            result.view = Reading.build(original, translation, mode);
        } catch (RuntimeException e) {
            try {
                result.view = Reading.build(original, null, mode);
            } catch (RuntimeException ignored) {
                result.view = Reading.build("", null, mode);
            }
        }
        passageCache.put(passage, result);
        return result;
    }

    Reading.View adapterPassageView(int passage) {
        return cachedPassage(passage).view;
    }

    void onStart() {
        if (readerList != null) updateReader();
    }

    void onStop() {
        host.handler.removeCallbacks(readerRefresh);
        readerRefreshScheduled = false;
    }

    void onPlayerChanged() {
        if (!alive()) return;
        if (readerList == null && p() != null && p().book() != null) {
            host.show(host.READER);
            return;
        }
        if (readerList != null) updateReader();
    }

    void beforeShow(int target) {
        if (host.screen == host.READER && readerList != null) {
            if (readerRestoreSuppressed) {
                clearSavedReaderAnchor();
                readerRestoreSuppressed = false;
            } else if (target == host.READER || (target == host.SETTINGS_SHEET && host.sheetReturnValue() == host.READER)) {
                captureSavedReaderAnchor();
            } else if (target != host.SETTINGS_SHEET) {
                clearSavedReaderAnchor();
            }
        } else if (readerRestoreSuppressed && target != host.READER) {
            readerRestoreSuppressed = false;
        }
        if (host.screen == host.READER && target != host.READER) host.applyImmersive(false);
    }

    boolean chromeHidden() { return readerChromeHidden; }

    void setRestoreSuppressed(boolean value) { readerRestoreSuppressed = value; }

    View dock() { return readerDock; }

    void onSaveInstanceState(Bundle out) {
        if (host.screen == host.READER && readerList != null) captureSavedReaderAnchor();
        out.putBoolean("readerChromeHidden", readerChromeHidden);
        out.putBoolean("readerFollow", readerFollow);
        out.putLong("savedAnchorBook", savedAnchorBook);
        out.putLong("savedAnchorChapter", savedAnchorChapter);
        out.putInt("savedAnchorPos", savedAnchorPos);
        out.putInt("savedAnchorTop", savedAnchorTop);
        out.putBoolean("savedFollowSuspended", savedFollowSuspended);
        out.putBoolean("readerRestoreSuppressed", readerRestoreSuppressed);
    }

    void restoreState(Bundle state) {
        readerChromeHidden = state.getBoolean("readerChromeHidden", false);
        readerFollow = state.getBoolean("readerFollow", true);
        savedAnchorBook = state.getLong("savedAnchorBook", -1);
        savedAnchorChapter = state.getLong("savedAnchorChapter", -1);
        savedAnchorPos = state.getInt("savedAnchorPos", -1);
        savedAnchorTop = state.getInt("savedAnchorTop", 0);
        savedFollowSuspended = state.getBoolean("savedFollowSuspended", false);
        readerRestoreSuppressed = state.getBoolean("readerRestoreSuppressed", false);
    }


}
