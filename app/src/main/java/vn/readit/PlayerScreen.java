package vn.readit;

import static vn.readit.Strings.tr;

import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;

/** Player screen: cover, waveform, transport and read-along dock. */
final class PlayerScreen extends ScreenBase {
    PlayerScreen(Reader host) {
        super(host);
    }

    final Runnable waveTicker = new Runnable() {
        @Override public void run() {
            if (!host.started || host.screen != PLAYER || p() == null) return;
            loadWaveform();
            host.handler.postDelayed(this, 5000);
        }
    };

    void startTicker() {
        host.handler.removeCallbacks(waveTicker);
        if (host.started && host.screen == PLAYER && p() != null) host.handler.postDelayed(waveTicker, 5000);
    }

    void stopTicker() {
        host.handler.removeCallbacks(waveTicker);
    }


    boolean isBuilt() { return playerTitle != null; }

    void onPlayerChanged() {
        if (playerTitle == null && p() != null && p().book() != null) {
            host.show(PLAYER);
            return;
        }
        updatePlayer();
    }

    void onStart() {
        updatePlayer();
        startTicker();
    }

    void onStop() {
        stopTicker();
    }

    TextView playerTitle, playerBook, playerStatus, playerElapsed, playerRemaining, playerMode;

    ImageButton playerPlay;

    WaveView playerWave;

    Tool playerSpeedTool, playerVoiceTool, playerMusicTool, playerTimerTool;

    long waveChapterId = -1;

    int waveAudioCount = -1;

    boolean waveLoading;

    void buildPlayer() {
        if (p() == null || p().book() == null) {
            addRoot(messagePage(tr(R.string.player_nothing_playing)));
            return;
        }
        waveChapterId = -1;
        waveAudioCount = -1;
        LinearLayout root = Ui.column(host);
        root.setBackgroundColor(Ui.BG);
        addRoot(root);

        LinearLayout top = Ui.row(host);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setMinimumHeight(Ui.dp(host, 58));
        top.setPadding(Ui.dp(host, 8), host.insetTop + Ui.dp(host, 4), Ui.dp(host, 8), 0);
        top.addView(Ui.icon(host, R.drawable.arrow, tr(R.string.back), Ui.TEXT, 48, v -> host.show(host.playerOrigin)));
        TextView heading = Ui.text(host, tr(R.string.player_listening), 16, Ui.TEXT);
        heading.setTypeface(Ui.sans(host, 750));
        heading.setGravity(Gravity.CENTER);
        top.addView(heading, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        top.addView(Ui.icon(host, R.drawable.more, tr(R.string.player_options), Ui.TEXT, 48, v -> host.readerMenu()));
        root.addView(top);

        ScrollView scroll = new ScrollView(host);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout page = Ui.column(host);
        page.setPadding(Ui.dp(host, 20), Ui.dp(host, 4), Ui.dp(host, 20), Ui.dp(host, 24));
        scroll.addView(page);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        float widthDp = host.contentWidth()
                / Math.max(1f, host.getResources().getDisplayMetrics().density);
        int availableHeight = host.getResources().getConfiguration().screenHeightDp;
        // Leave enough vertical room for a wrapped Vietnamese title and the
        // p() tool labels above the fixed read-along dock on shorter screens.
        int artBudget = Math.max(104, availableHeight - 635);
        int coverWidth = Math.min(Math.round(artBudget * 160f / 230f),
                Math.min(190, Math.round(widthDp * 0.52f)));
        int coverHeight = Math.round(coverWidth * 230f / 160f);
        View cover = Ui.cover(host, p().book(), coverWidth, coverHeight, 8);
        LinearLayout.LayoutParams coverParams = new LinearLayout.LayoutParams(
                Ui.dp(host, coverWidth), Ui.dp(host, coverHeight));
        coverParams.gravity = Gravity.CENTER_HORIZONTAL;
        coverParams.topMargin = Ui.dp(host, 12);
        coverParams.bottomMargin = Ui.dp(host, 22);
        cover.setElevation(Ui.dp(host, 6));
        page.addView(cover, coverParams);

        LinearLayout name = Ui.row(host);
        name.setGravity(Gravity.TOP);
        playerTitle = Ui.serif(host, "", 26, Ui.TEXT);
        playerTitle.setTypeface(Ui.serifTypeface(host, 680));
        playerTitle.setLetterSpacing(-0.02f);
        playerTitle.setLineSpacing(Ui.dp(host, 4), 1.15f);
        playerTitle.setMaxLines(3);
        playerTitle.setEllipsize(TextUtils.TruncateAt.END);
        name.addView(playerTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        name.addView(Ui.icon(host, R.drawable.bookmark_outline, tr(R.string.player_mark), Ui.MUTED, 48,
                v -> host.addBookmark(p().passageIndex(), p().sentenceIndex(), false)));
        page.addView(name);

        playerBook = Ui.text(host, "", 13, Ui.MUTED);
        playerBook.setPadding(0, Ui.dp(host, 6), 0, 0);
        playerBook.setSingleLine(true);
        playerBook.setEllipsize(TextUtils.TruncateAt.END);
        page.addView(playerBook);

        playerWave = new WaveView(host);
        playerWave.onSeek(fraction -> { if (p() != null) p().seekChapterFraction(fraction); });
        LinearLayout.LayoutParams waveParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(host, 50));
        waveParams.topMargin = Ui.dp(host, 16);
        page.addView(playerWave, waveParams);

        LinearLayout times = Ui.row(host);
        playerElapsed = Ui.text(host, "00:00", 12, Ui.MUTED);
        playerRemaining = Ui.text(host, "00:00", 12, Ui.MUTED);
        playerRemaining.setGravity(Gravity.END);
        times.addView(playerElapsed);
        times.addView(Ui.flexibleSpace(host));
        times.addView(playerRemaining);
        LinearLayout.LayoutParams timesParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        timesParams.topMargin = Ui.dp(host, 2);
        page.addView(times, timesParams);

        playerStatus = Ui.text(host, "", 12, Ui.PEACH);
        playerStatus.setGravity(Gravity.CENTER);
        playerStatus.setPadding(0, Ui.dp(host, 8), 0, 0);
        playerStatus.setVisibility(View.GONE);
        page.addView(playerStatus);

        LinearLayout transport = Ui.row(host);
        transport.setGravity(Gravity.CENTER);
        transport.setPadding(0, Ui.dp(host, 14), 0, 0);
        transport.addView(Ui.icon(host, R.drawable.previous, tr(R.string.previous_sentence), Ui.TEXT, 48,
                v -> p().previousSentence()));
        transport.addView(readerSeekControl(10, false, Ui.TEXT, () -> p().skipSeconds(-10)));
        playerPlay = Ui.circleIcon(host, R.drawable.play, tr(R.string.play), Ui.PEACH_INK, Ui.PEACH, 68,
                v -> p().toggle());
        LinearLayout.LayoutParams playParams = new LinearLayout.LayoutParams(Ui.dp(host, 68), Ui.dp(host, 68));
        playParams.leftMargin = Ui.dp(host, 4);
        playParams.rightMargin = Ui.dp(host, 4);
        transport.addView(playerPlay, playParams);
        transport.addView(readerSeekControl(30, true, Ui.TEXT, () -> p().skipSeconds(30)));
        transport.addView(Ui.icon(host, R.drawable.next, tr(R.string.next_sentence), Ui.TEXT, 48,
                v -> p().nextSentence()));
        page.addView(transport);

        View toolsLine = new View(host);
        toolsLine.setBackgroundColor(Ui.LINE);
        LinearLayout.LayoutParams lineParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
        lineParams.topMargin = Ui.dp(host, 22);
        page.addView(toolsLine, lineParams);

        LinearLayout tools = Ui.row(host);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        tools.setPadding(0, Ui.dp(host, 10), 0, 0);
        playerSpeedTool = tool(R.drawable.gauge, Ui.speed(p().speed()), v -> host.speedDialog());
        playerVoiceTool = tool(R.drawable.mic, tr(R.string.player_voice), v -> host.openSheet("narrator", PLAYER));
        playerMusicTool = tool(R.drawable.sound, tr(R.string.player_sound), v -> host.showSoundMix());
        playerTimerTool = tool(R.drawable.timer, tr(R.string.player_timer), v -> host.sleepDialog());
        tools.addView(tool(R.drawable.list_filter, tr(R.string.contents), v -> host.chapterList()).view, weight());
        tools.addView(playerSpeedTool.view, weight());
        tools.addView(playerVoiceTool.view, weight());
        tools.addView(playerMusicTool.view, weight());
        tools.addView(playerTimerTool.view, weight());
        page.addView(tools);

        LinearLayout dock = Ui.column(host);
        host.pageDock = dock;
        dock.setBackgroundColor(Ui.PANEL2);
        View dockLine = new View(host);
        dockLine.setBackgroundColor(Ui.LINE);
        dock.addView(dockLine, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        LinearLayout dockInner = Ui.column(host);
        dockInner.setPadding(Ui.dp(host, 20), Ui.dp(host, 10), Ui.dp(host, 20),
                host.insetBottom + Ui.dp(host, 18));
        playerMode = Ui.text(host, modeLabel(p().mode()), 12, Ui.MUTED);
        playerMode.setGravity(Gravity.CENTER);
        playerMode.setPadding(0, 0, 0, Ui.dp(host, 6));
        dockInner.addView(playerMode);
        TextView readAlong = Ui.text(host, tr(R.string.player_read_along), 15, Ui.TEXT);
        readAlong.setTypeface(Ui.sans(host, 760));
        readAlong.setGravity(Gravity.CENTER);
        readAlong.setMinHeight(Ui.dp(host, 48));
        readAlong.setPadding(Ui.dp(host, 16), Ui.dp(host, 12), Ui.dp(host, 16), Ui.dp(host, 12));
        android.graphics.drawable.Drawable bookIcon = host.getDrawable(R.drawable.book_open).mutate();
        bookIcon.setTint(Ui.TEXT);
        bookIcon.setBounds(0, 0, Ui.dp(host, 19), Ui.dp(host, 19));
        readAlong.setCompoundDrawables(bookIcon, null, null, null);
        readAlong.setCompoundDrawablePadding(Ui.dp(host, 9));
        readAlong.setBackground(Ui.ripple(host, 0xff2b2a2f, 16));
        readAlong.setContentDescription(tr(R.string.player_read_along));
        readAlong.setFocusable(true);
        readAlong.setOnClickListener(v -> host.openReadAlong());
        final float[] downY = {0f};
        readAlong.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) downY[0] = event.getY();
            if (event.getAction() == MotionEvent.ACTION_UP && downY[0] - event.getY() > Ui.dp(host, 16)) {
                host.openReadAlong();
                return true;
            }
            return false;
        });
        dockInner.addView(readAlong, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        dock.addView(dockInner);
        root.addView(dock);
        loadWaveform();
    }

    Tool tool(int icon, String label, View.OnClickListener click) {
        Tool holder = new Tool();
        holder.view = Ui.column(host);
        holder.view.setGravity(Gravity.CENTER);
        holder.view.setMinimumHeight(Ui.dp(host, 64));
        holder.view.setMinimumWidth(Ui.dp(host, 48));
        holder.view.setPadding(0, Ui.dp(host, 8), 0, Ui.dp(host, 8));
        holder.view.setFocusable(true);
        holder.view.setOnClickListener(click);
        holder.view.setBackground(Ui.ripple(host, Color.TRANSPARENT, 12));
        holder.icon = new ImageView(host);
        holder.icon.setImageResource(icon);
        holder.icon.setColorFilter(Ui.TEXT);
        holder.view.addView(holder.icon, new LinearLayout.LayoutParams(Ui.dp(host, 22), Ui.dp(host, 22)));
        holder.label = Ui.text(host, label, 12, 0xffd4cfd0);
        holder.label.setTypeface(Ui.sans(host, 650));
        holder.label.setGravity(Gravity.CENTER);
        holder.label.setSingleLine(true);
        holder.label.setEllipsize(TextUtils.TruncateAt.END);
        holder.label.setPadding(0, Ui.dp(host, 6), 0, 0);
        holder.view.addView(holder.label, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        holder.view.setContentDescription(label);
        return holder;
    }

    void setTool(Tool tool, String label, boolean active) {
        if (tool == null) return;
        tool.label.setText(label);
        int color = active ? Ui.PEACH : 0xffd4cfd0;
        tool.label.setTextColor(color);
        tool.icon.setColorFilter(active ? Ui.PEACH : Ui.TEXT);
        tool.view.setContentDescription(active ? tr(R.string.player_active, label) : label);
    }

    void updatePlayer() {
        if (playerTitle == null || p() == null || p().book() == null || host.screen != PLAYER) return;
        playerTitle.setText(p().chapter() == null ? p().book().title : chapterShort(p().chapterTitle()));
        String author = p().book().author == null ? "" : p().book().author.trim();
        String meta = shortBookTitle(p().book());
        if (!author.isEmpty()) {
            meta += " · " + author;
        } else {
            String part = partOfChapter(p().chapterTitle());
            if (!part.isEmpty()) meta += " · " + part;
        }
        playerBook.setText(meta);
        String status = p().status() == null ? "" : p().status();
        playerStatus.setText(status);
        playerStatus.setVisibility(status.isEmpty() ? View.GONE : View.VISIBLE);
        boolean active = p().playing() && !p().paused();
        playerPlay.setImageResource(active ? R.drawable.pause : R.drawable.play);
        playerPlay.setContentDescription(active ? tr(R.string.pause) : tr(R.string.play));
        long position = p().chapterPositionMs();
        long total = Math.max(1, p().chapterDurationMs());
        playerElapsed.setText(Ui.time(position));
        playerElapsed.setContentDescription(tr(R.string.player_elapsed, Ui.time(position)));
        playerRemaining.setText(Ui.time(total));
        playerRemaining.setContentDescription(tr(R.string.player_total, Ui.time(total)));
        playerWave.setProgress((float) position / total);
        if (playerMode != null) {
            playerMode.setText(modeLabel(p().mode()));
            playerMode.setContentDescription(tr(R.string.player_mode, modeLabel(p().mode())));
        }
        setTool(playerSpeedTool, Ui.speed(p().speed()), false);
        setTool(playerVoiceTool, tr(R.string.player_voice), false);
        setTool(playerMusicTool, tr(R.string.player_sound), p().musicTrackCount() > 0);
        setTool(playerTimerTool, sleepLabel(), p().sleepMinutes() > 0 || p().sleepAtChapterEnd());
        loadWaveform();
    }

    String sleepLabel() {
        if (p() == null) return tr(R.string.player_timer);
        if (p().sleepAtChapterEnd()) return tr(R.string.player_end_chapter);
        if (p().sleepMinutes() > 0) return tr(R.string.minutes, p().sleepMinutes());
        return tr(R.string.player_timer);
    }

    String modeLabel(String mode) {
        if (Reading.BILINGUAL.equals(mode)) return tr(R.string.mode_bilingual);
        if (Reading.ORIGINAL.equals(mode)) return tr(R.string.mode_original);
        return host.targetLabel();
    }

    void loadWaveform() {
        Playback pb = p();
        if (pb == null || pb.chapter() == null || pb.book() == null || repo() == null || waveLoading) return;
        final Library.ChapterRow chapter = pb.chapter();
        final long chapterId = chapter.id;
        waveLoading = true;
        repo().audioCount(chapterId, count -> {
            if (!alive() || host.screen != PLAYER || p() == null || p().chapter() == null
                    || p().chapter().id != chapterId) {
                waveLoading = false;
                return;
            }
            if (waveChapterId == chapterId && waveAudioCount == count) {
                waveLoading = false;
                return;
            }
            repo().waveform(chapter, levels -> {
                waveLoading = false;
                waveChapterId = chapterId;
                waveAudioCount = count;
                Playback current = p();
                if (host.screen == PLAYER && playerWave != null && current != null
                        && current.chapter() != null && current.chapter().id == chapterId) {
                    playerWave.setLevels(levels == null ? new float[0] : levels);
                    long position = current.chapterPositionMs();
                    playerWave.setProgress((float) position / Math.max(1, current.chapterDurationMs()));
                }
            }, error -> {
                waveLoading = false;
                waveChapterId = -1;
                waveAudioCount = -1;
            });
        }, error -> {
            waveLoading = false;
            waveChapterId = -1;
            waveAudioCount = -1;
        });
    }

    private static final class Tool {
        LinearLayout view;
        ImageView icon;
        TextView label;
    }
}
