package vn.readit;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Environment;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static vn.readit.Strings.tr;
import static vn.readit.Strings.trCount;

/** Downloads screen: active jobs, offline books and storage summary. */
final class DownloadsScreen extends ScreenBase {
    private boolean downloadsLoading;
    private boolean downloadsRefreshPending;
    private int downloadsLoadToken;
    private final Map<Long, ReaderRepository.OfflineMeta> offlineMeta = new HashMap<>();

    int filter() { return downloadsFilter; }

    void setFilter(int value) { downloadsFilter = value; }

    DownloadsScreen(Reader host) {
        super(host);
    }

    void startTicker() {
        host.handler.removeCallbacks(downloadsTicker);
        if (host.started && host.screen == DOWNLOADS && p() != null) host.handler.postDelayed(downloadsTicker, 1500);
    }

    void stopTicker() {
        host.handler.removeCallbacks(downloadsTicker);
    }

    void onStart() {
        refreshDownloads();
        startTicker();
    }

    void onStop() {
        stopTicker();
        invalidate();
    }

    void invalidate() {
        downloadsMetaToken++;
        downloadsLoadToken++;
        downloadsLoading = false;
        downloadsRefreshPending = false;
        downloadsSignature = "";
    }

    LinearLayout downloadsJobs;

    int downloadsFilter = DOWNLOAD_FILTER_ALL;

    String downloadsSignature = "";

    final Map<Long, DownloadCardHolder> downloadCardHolders = new HashMap<>();

    final Map<Long, OfflineCardHolder> offlineCardHolders = new HashMap<>();

    TextView downloadsStorageValue, downloadsStorageSub;

    Ui.Meter downloadsStorageMeter;

    long downloadsStorageUsed, downloadsStorageTotal, downloadsStorageFree;

    int downloadsMetaToken;

    final Runnable downloadsTicker = new Runnable() {
        @Override public void run() {
            if (!host.started || host.screen != DOWNLOADS || p() == null) return;
            refreshDownloads();
            host.handler.postDelayed(this, 1500);
        }
    };

    void buildDownloads() {
        if (repo() == null) {
            addRoot(messagePage(tr(R.string.starting)));
            return;
        }
        LinearLayout page = Ui.column(host);
        page.setBackgroundColor(Ui.BG);
        addRoot(page);

        LinearLayout head = Ui.row(host);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Ui.dp(host, 10), host.insetTop + Ui.dp(host, 4), Ui.dp(host, 10), Ui.dp(host, 4));
        head.setMinimumHeight(host.insetTop + Ui.dp(host, 58));
        head.addView(Ui.spacer(host, 1), new LinearLayout.LayoutParams(Ui.dp(host, 48), 1));
        TextView title = Ui.sans(host, tr(R.string.downloads), 16, Ui.TEXT, 740);
        title.setGravity(Gravity.CENTER);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(Ui.dp(host, 4), 0, Ui.dp(host, 4), 0);
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        head.addView(Ui.icon(host, R.drawable.add, tr(R.string.download_create), Ui.TEXT, 48, v -> newDownload(null)));
        page.addView(head, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout top = Ui.column(host);
        top.setPadding(Ui.dp(host, 20), Ui.dp(host, 10), Ui.dp(host, 20), 0);
        TextView heading = Ui.sans(host, tr(R.string.download_offline), 26, Ui.TEXT, 760);
        heading.setLetterSpacing(-0.03f);
        top.addView(heading);

        LinearLayout tabs = Ui.row(host);
        tabs.setBackground(Ui.background(host, Ui.PANEL, 15));
        tabs.setPadding(Ui.dp(host, 4), Ui.dp(host, 4), Ui.dp(host, 4), Ui.dp(host, 4));
        String[] labels = {tr(R.string.download_all), tr(R.string.download_active)};
        for (int i = 0; i < labels.length; i++) {
            final int filter = i;
            TextView tab = Ui.text(host, labels[i], 12.5f, downloadsFilter == i ? Ui.PEACH : Ui.MUTED);
            tab.setTypeface(Ui.sans(host, 650));
            tab.setGravity(Gravity.CENTER);
            tab.setMinHeight(Ui.dp(host, 48));
            tab.setSingleLine(true);
            tab.setEllipsize(TextUtils.TruncateAt.END);
            tab.setBackground(downloadsFilter == i
                    ? Ui.ripple(host, Ui.SOFT, 12)
                    : Ui.ripple(host, Color.TRANSPARENT, 12));
            Ui.radioSemantics(tab, downloadsFilter == i);
            tab.setOnClickListener(v -> {
                downloadsFilter = filter;
                host.show(DOWNLOADS);
            });
            tabs.addView(tab, new LinearLayout.LayoutParams(0, Ui.dp(host, 48), 1));
        }
        LinearLayout.LayoutParams tabParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tabParams.topMargin = Ui.dp(host, 12);
        top.addView(tabs, tabParams);
        page.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        downloadsJobs = Ui.column(host);
        downloadsJobs.setPadding(Ui.dp(host, 20), Ui.dp(host, 2), Ui.dp(host, 20), Ui.dp(host, 24));
        ScrollView scroll = Ui.scroll(host, downloadsJobs);
        scroll.setFillViewport(false);
        page.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        invalidate();
        downloadCardHolders.clear();
        offlineCardHolders.clear();
        refreshDownloads();
    }

    void refreshDownloads() {
        if (downloadsJobs == null || p() == null || repo() == null || host.screen != DOWNLOADS) return;
        if (downloadsLoading) {
            downloadsRefreshPending = true;
            return;
        }
        downloadsLoading = true;
        downloadsRefreshPending = false;
        final int filter = downloadsFilter;
        final int loadToken = ++downloadsLoadToken;
        repo().downloadsData(filter, data -> {
            if (loadToken != downloadsLoadToken) return;
            downloadsLoading = false;
            if (!alive() || host.screen != DOWNLOADS || downloadsJobs == null) {
                resumeDownloadsRefresh();
                return;
            }
            applyDownloadsData(filter, data);
            resumeDownloadsRefresh();
        }, failure -> {
            if (loadToken == downloadsLoadToken) downloadsLoading = false;
            resumeDownloadsRefresh();
        });
    }

    private void resumeDownloadsRefresh() {
        if (!downloadsRefreshPending) return;
        if (downloadsJobs == null || p() == null || repo() == null || host.screen != DOWNLOADS) {
            downloadsRefreshPending = false;
            return;
        }
        downloadsRefreshPending = false;
        refreshDownloads();
    }

    private void applyDownloadsData(int filter, ReaderRepository.DownloadsData data) {
        String key = RepositoryLogic.downloadsSignature(filter, data.active, data.offline);
        if (key.equals(downloadsSignature) && downloadsJobs.getChildCount() > 0) {
            for (Library.JobRow job : data.active) {
                DownloadCardHolder holder = downloadCardHolders.get(job.id);
                if (holder != null) bindDownloadCard(holder, job);
            }
            return;
        }
        downloadsSignature = key;
        final int token = ++downloadsMetaToken;
        downloadsJobs.removeAllViews();
        downloadCardHolders.clear();
        offlineCardHolders.clear();
        offlineMeta.clear();
        downloadsStorageValue = null;
        downloadsStorageSub = null;
        downloadsStorageMeter = null;
        boolean any = false;
        Map<Long, Library.BookRow> books = new HashMap<>();
        for (Library.BookRow book : data.allBooks) books.put(book.id, book);
        if (!data.active.isEmpty()) {
            any = true;
            downloadsJobs.addView(downloadHeading(tr(R.string.download_active)));
            for (Library.JobRow job : data.active) downloadsJobs.addView(downloadCard(books, job));
        } else if (filter == DOWNLOAD_FILTER_ACTIVE) {
            downloadsJobs.addView(downloadEmpty(tr(R.string.download_no_active)));
            return;
        }
        if (filter == DOWNLOAD_FILTER_ALL) {
            downloadsJobs.addView(downloadHeading(tr(R.string.download_on_device)));
            if (!data.offline.isEmpty()) {
                any = true;
                for (Library.BookRow book : data.offline) downloadsJobs.addView(offlineCard(book));
            }
            if (!any) {
                downloadsJobs.addView(downloadEmpty(tr(R.string.download_empty)));
            }
            downloadsStorageUsed = 0;
            downloadsStorageTotal = 0;
            downloadsStorageFree = 0;
            LinearLayout storageRow = (LinearLayout) downloadsRow(R.drawable.folder, tr(R.string.download_storage), "…",
                    tr(R.string.download_calculating), v -> storageSheet(downloadsStorageUsed, downloadsStorageTotal,
                            downloadsStorageFree));
            downloadsJobs.addView(storageRow);
            if (storageRow.getTag() instanceof RowViews) {
                RowViews views = (RowViews) storageRow.getTag();
                downloadsStorageValue = views.value;
                downloadsStorageSub = views.sub;
            }
            Ui.Meter meter = Ui.meter(host, 4);
            downloadsStorageMeter = meter;
            meter.colors(Ui.LINE, Ui.PEACH);
            LinearLayout.LayoutParams meterParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(host, 4));
            meterParams.topMargin = Ui.dp(host, 2);
            meterParams.bottomMargin = Ui.dp(host, 6);
            downloadsJobs.addView(meter, meterParams);
            View divider = new View(host);
            divider.setBackgroundColor(Ui.LINE);
            downloadsJobs.addView(divider, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 1));

            boolean wifi = host.getSharedPreferences("settings", 0).getBoolean("downloadWifi", true);
            boolean charging = host.getSharedPreferences("settings", 0).getBoolean("downloadCharging", false);
            String network = (wifi ? tr(R.string.download_wifi) : tr(R.string.download_any_network))
                    + (charging ? " · " + tr(R.string.download_charging) : "");
            downloadsJobs.addView(downloadsRow(R.drawable.tune, tr(R.string.download_options), network,
                    tr(R.string.download_network_charging), v -> host.openSheet("downloads", DOWNLOADS)));

            if (!any) {
                TextView create = Ui.button(host, tr(R.string.download_create), R.drawable.download, true,
                        v -> newDownload(null));
                LinearLayout.LayoutParams createParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(host, 48));
                createParams.topMargin = Ui.dp(host, 14);
                downloadsJobs.addView(create, createParams);
            }
            final List<Library.BookRow> offlineSnapshot = new ArrayList<>(data.offline);
            final List<Library.BookRow> allSnapshot = new ArrayList<>(data.allBooks);
            repo().downloadsMetadata(offlineSnapshot, allSnapshot, meta -> {
                if (token != downloadsMetaToken || host.screen != DOWNLOADS) return;
                applyDownloadsMetadata(meta);
            }, failure -> {
                // Keep storage placeholders when metadata cannot be read.
            });
        }
    }

    private void applyDownloadsMetadata(ReaderRepository.DownloadsMetadata meta) {
        offlineMeta.clear();
        offlineMeta.putAll(meta.offline);
        for (Map.Entry<Long, ReaderRepository.OfflineMeta> entry : meta.offline.entrySet()) {
            OfflineCardHolder holder = offlineCardHolders.get(entry.getKey());
            if (holder == null) continue;
            ReaderRepository.OfflineMeta item = entry.getValue();
            holder.first.setText(holder.baseMeta + spanText(item.duration));
            holder.second.setText(item.text);
        }
        downloadsStorageUsed = meta.used;
        downloadsStorageTotal = meta.total;
        downloadsStorageFree = meta.free;
        if (downloadsStorageValue != null) downloadsStorageValue.setText(Ui.size(meta.used));
        if (downloadsStorageSub != null) downloadsStorageSub.setText(tr(R.string.download_free, Ui.size(meta.free)));
        if (downloadsStorageMeter != null) downloadsStorageMeter.setFraction(meta.total <= 0 ? 0f
                : Math.max(0f, Math.min(1f, (meta.total - meta.free) / (float) meta.total)));
    }

    View downloadHeading(String label) {
        TextView heading = Ui.text(host, label, 13.5f, Ui.PEACH);
        heading.setTypeface(Ui.sans(host, 720));
        heading.setLetterSpacing(0.01f);
        heading.setPadding(0, Ui.dp(host, 20), 0, Ui.dp(host, 6));
        return heading;
    }

    View downloadEmpty(String message) {
        TextView empty = Ui.text(host, message, 14, Ui.MUTED);
        empty.setLineSpacing(0, 1.15f);
        empty.setPadding(0, Ui.dp(host, 12), 0, Ui.dp(host, 14));
        return empty;
    }

    View downloadsRow(int icon, String label, String value, String sub, View.OnClickListener click) {
        LinearLayout row = Ui.row(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Ui.dp(host, 59));
        row.setPadding(0, Ui.dp(host, 10), 0, Ui.dp(host, 10));
        row.setBackground(Ui.ripple(host, Color.TRANSPARENT, 12));
        ImageView image = new ImageView(host);
        image.setImageResource(icon);
        image.setColorFilter(Ui.PEACH);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(image, new LinearLayout.LayoutParams(Ui.dp(host, 21), Ui.dp(host, 21)));
        LinearLayout text = Ui.column(host);
        text.setPadding(Ui.dp(host, 12), 0, Ui.dp(host, 8), 0);
        TextView name = Ui.sans(host, label, 15, Ui.TEXT, 600);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(name);
        TextView small = null;
        if (sub != null && !sub.isEmpty()) {
            small = Ui.text(host, sub, 12, Ui.MUTED);
            small.setSingleLine(true);
            small.setEllipsize(TextUtils.TruncateAt.END);
            small.setPadding(0, Ui.dp(host, 2), 0, 0);
            text.addView(small);
        }
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView val = null;
        if (value != null && !value.isEmpty()) {
            val = Ui.text(host, value, 12, Ui.MUTED);
            val.setSingleLine(true);
            val.setEllipsize(TextUtils.TruncateAt.END);
            val.setGravity(Gravity.END);
            val.setMaxWidth(Ui.dp(host, 120));
            row.addView(val, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        ImageView chevron = new ImageView(host);
        chevron.setImageResource(R.drawable.chevron_right);
        chevron.setColorFilter(Ui.MUTED);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams chevronParams = new LinearLayout.LayoutParams(Ui.dp(host, 16), Ui.dp(host, 16));
        chevronParams.leftMargin = Ui.dp(host, 8);
        row.addView(chevron, chevronParams);
        if (click != null) row.setOnClickListener(click);
        RowViews views = new RowViews();
        views.sub = small;
        views.value = val;
        row.setTag(views);
        return row;
    }

    void storageSheet(long used, long total, long free) {
        final AlertDialog[] sheet = new AlertDialog[1];
        LinearLayout body = Ui.column(host);
        TextView summary = Ui.text(host, tr(R.string.download_storage_summary, Ui.size(used), Ui.size(free)),
                13, Ui.MUTED);
        summary.setLineSpacing(0, 1.15f);
        summary.setPadding(0, Ui.dp(host, 4), 0, Ui.dp(host, 12));
        body.addView(summary);
        Ui.Meter meter = Ui.meter(host, 6);
        meter.colors(Ui.LINE, Ui.PEACH);
        meter.setFraction(total <= 0 ? 0f : Math.max(0f, Math.min(1f, (total - free) / (float) total)));
        body.addView(meter, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(host, 6)));
        body.addView(Ui.spacer(host, 12));
        body.addView(downloadsRow(R.drawable.folder, tr(R.string.download_export), "", tr(R.string.download_export_detail),
                v -> {
                    if (sheet[0] != null) sheet[0].dismiss();
                    host.exportArchive();
                }));
        View divider = new View(host);
        divider.setBackgroundColor(Ui.SHEET_LINE);
        body.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        body.addView(downloadsRow(R.drawable.book_open, tr(R.string.download_import), "", tr(R.string.download_import_detail),
                v -> {
                    if (sheet[0] != null) sheet[0].dismiss();
                    host.importArchive();
                }));
        View divider2 = new View(host);
        divider2.setBackgroundColor(Ui.SHEET_LINE);
        body.addView(divider2, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        body.addView(downloadsRow(R.drawable.tune, tr(R.string.download_options), "", tr(R.string.download_options_detail),
                v -> {
                    if (sheet[0] != null) sheet[0].dismiss();
                    host.openSheet("downloads", DOWNLOADS);
                }));
        sheet[0] = Ui.sheet(host, tr(R.string.storage_and_backup), body);
    }

    View downloadCard(Map<Long, Library.BookRow> books, Library.JobRow job) {
        Library.BookRow book = books.get(job.bookId);
        final String state = job.state == null ? "" : job.state;
        boolean resumable = "paused".equals(state) || "failed".equals(state);
        int total = Math.max(1, job.total);
        int percent = job.total <= 0 ? 0
                : Math.max(0, Math.min(100, (int) Math.round(job.progress * 100.0 / job.total)));
        LinearLayout card = Ui.column(host);
        card.setPadding(0, Ui.dp(host, 8), 0, Ui.dp(host, 6));
        card.setBackground(Ui.ripple(host, Color.TRANSPARENT, 14));
        LinearLayout line = Ui.row(host);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setMinimumHeight(Ui.dp(host, 48));
        ImageView mark = new ImageView(host);
        mark.setImageResource(R.drawable.download);
        mark.setColorFilter(Ui.PEACH);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        line.addView(mark, new LinearLayout.LayoutParams(Ui.dp(host, 21), Ui.dp(host, 21)));
        LinearLayout info = Ui.column(host);
        info.setPadding(Ui.dp(host, 12), 0, Ui.dp(host, 8), 0);
        TextView title = Ui.sans(host, book == null ? tr(R.string.download_deleted_book) : shortBookTitle(book), 15, Ui.TEXT, 700);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(title);
        String detail = Downloads.detailText(job.detail);
        String stateText;
        if ("paused".equals(state)) stateText = tr(R.string.job_paused);
        else if ("failed".equals(state)) stateText = detail.isEmpty() ? tr(R.string.download_stopped) : detail;
        else stateText = detail.isEmpty() ? tr(R.string.download_active) : detail;
        TextView status = Ui.text(host, stateText, 12, "failed".equals(state) ? Ui.RED : Ui.MUTED);
        status.setSingleLine(true);
        status.setEllipsize(TextUtils.TruncateAt.END);
        status.setPadding(0, Ui.dp(host, 2), 0, 0);
        info.addView(status);
        String progress = trCount(Downloads.ORIGINAL.equals(job.level) ? R.plurals.download_progress_chapters
                : R.plurals.download_progress_passages, total, job.progress);
        TextView meta = Ui.text(host, Downloads.levelLabel(job.level) + " · " + Downloads.scopeLabel(job.scope)
                + " · " + progress, 12, Ui.MUTED);
        meta.setSingleLine(true);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(meta);
        line.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        int icon = resumable ? R.drawable.play : R.drawable.pause;
        String description = resumable ? tr(R.string.download_resume) : tr(R.string.download_pause);
        ImageButton action = Ui.icon(host, icon, description, Ui.PEACH, 48, v -> {
            if (resumable) {
                repo().write("resumeDownload", lib -> {
                    Downloads.resume(host, lib, job.id);
                    Downloads.schedule(host, lib);
                    return null;
                }, error -> Ui.toast(host, errorText(error)));
            } else {
                repo().write("pauseDownload", lib -> {
                    Downloads.pause(host, lib, job.id);
                    return null;
                }, error -> Ui.toast(host, errorText(error)));
            }
            refreshDownloads();
        });
        line.addView(action);
        card.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout progressLine = Ui.row(host);
        progressLine.setGravity(Gravity.CENTER_VERTICAL);
        Ui.Meter meter = Ui.meter(host, 4);
        meter.colors(Ui.LINE, Ui.PEACH);
        meter.setFraction(job.total <= 0 ? 0f : Math.max(0f, Math.min(1f, job.progress / (float) job.total)));
        LinearLayout.LayoutParams meterParams = new LinearLayout.LayoutParams(0, Ui.dp(host, 4), 1);
        progressLine.addView(meter, meterParams);
        TextView pct = Ui.text(host, percent + "%", 12, Ui.MUTED);
        LinearLayout.LayoutParams pctParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        pctParams.leftMargin = Ui.dp(host, 10);
        progressLine.addView(pct, pctParams);
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        progressParams.topMargin = Ui.dp(host, 2);
        progressParams.bottomMargin = Ui.dp(host, 4);
        card.addView(progressLine, progressParams);
        card.setOnClickListener(v -> {
            host.screenBook = job.bookId;
            host.show(BOOK);
        });
        card.setOnLongClickListener(v -> {
            Ui.choose(host, book == null ? tr(R.string.download_item) : shortBookTitle(book),
                    List.of(tr(R.string.download_cancel_item), tr(R.string.open_book), tr(R.string.download_options)), which -> {
                        if (which == 0) {
                            Ui.confirm(host, tr(R.string.download_cancel_title), tr(R.string.download_cancel_message),
                                    tr(R.string.download_cancel_action), false, () -> {
                                        repo().write("cancelDownload", lib -> {
                                            Downloads.cancel(host, lib, job.id);
                                            return null;
                                        }, error -> Ui.toast(host, errorText(error)));
                                        refreshDownloads();
                                    });
                        } else if (which == 1) {
                            host.screenBook = job.bookId;
                            host.show(BOOK);
                        } else {
                            host.openSheet("downloads", DOWNLOADS);
                        }
                    });
            return true;
        });
        DownloadCardHolder holder = new DownloadCardHolder();
        holder.jobId = job.id;
        holder.status = status;
        holder.meta = meta;
        holder.pct = pct;
        holder.meter = meter;
        holder.action = action;
        card.setTag(holder);
        downloadCardHolders.put(job.id, holder);
        bindDownloadCard(holder, job);
        return card;
    }

    void bindDownloadCard(DownloadCardHolder holder, Library.JobRow job) {
        String state = job.state == null ? "" : job.state;
        boolean resumable = "paused".equals(state) || "failed".equals(state);
        int total = Math.max(1, job.total);
        int percent = job.total <= 0 ? 0
                : Math.max(0, Math.min(100, (int) Math.round(job.progress * 100.0 / job.total)));
        String detail = Downloads.detailText(job.detail);
        String stateText;
        if ("paused".equals(state)) stateText = tr(R.string.job_paused);
        else if ("failed".equals(state)) stateText = detail.isEmpty() ? tr(R.string.download_stopped) : detail;
        else stateText = detail.isEmpty() ? tr(R.string.download_active) : detail;
        holder.status.setText(stateText);
        holder.status.setTextColor("failed".equals(state) ? Ui.RED : Ui.MUTED);
        String progress = trCount(Downloads.ORIGINAL.equals(job.level) ? R.plurals.download_progress_chapters
                : R.plurals.download_progress_passages, total, job.progress);
        holder.meta.setText(Downloads.levelLabel(job.level) + " · " + Downloads.scopeLabel(job.scope)
                + " · " + progress);
        holder.meter.setFraction(job.total <= 0 ? 0f : Math.max(0f, Math.min(1f, job.progress / (float) job.total)));
        holder.pct.setText(percent + "%");
        holder.action.setImageResource(resumable ? R.drawable.play : R.drawable.pause);
        holder.action.setContentDescription(resumable ? tr(R.string.download_resume) : tr(R.string.download_pause));
    }

    View offlineCard(Library.BookRow book) {
        int contentW = Math.max(Ui.dp(host, 200), host.contentWidth() - Ui.dp(host, 40));
        int coverW = Math.max(Ui.dp(host, 76), Math.min(Ui.dp(host, 112), Math.round(contentW * 0.32f)));
        int coverH = Math.round(coverW / 0.695f);
        LinearLayout card = Ui.row(host);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(0, Ui.dp(host, 8), 0, Ui.dp(host, 8));
        card.setBackground(Ui.ripple(host, Color.TRANSPARENT, 14));
        card.addView(Ui.cover(host, book, toDp(coverW), toDp(coverH), 8),
                new LinearLayout.LayoutParams(coverW, coverH));
        LinearLayout info = Ui.column(host);
        info.setPadding(Ui.dp(host, 16), 0, 0, 0);
        TextView title = Ui.sans(host, shortBookTitle(book), 16, Ui.TEXT, 720);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setLineSpacing(Ui.dp(host, 1), 1.12f);
        info.addView(title);
        String byline = bookAuthorLine(book);
        String baseMeta = byline.isEmpty() ? "" : byline + " · ";
        TextView first = Ui.text(host, baseMeta + "…", 12, Ui.MUTED);
        first.setSingleLine(true);
        first.setEllipsize(TextUtils.TruncateAt.END);
        first.setPadding(0, Ui.dp(host, 4), 0, 0);
        info.addView(first);
        TextView second = Ui.text(host, tr(R.string.download_calculating_storage), 12, Ui.MUTED);
        second.setSingleLine(true);
        second.setEllipsize(TextUtils.TruncateAt.END);
        second.setPadding(0, Ui.dp(host, 2), 0, 0);
        info.addView(second);
        TextView listen = Ui.text(host, tr(R.string.library_listen), 13, Ui.PEACH);
        listen.setTypeface(Ui.sans(host, 720));
        android.graphics.drawable.Drawable head = host.getDrawable(R.drawable.headphone).mutate();
        head.setTint(Ui.PEACH);
        head.setBounds(0, 0, Ui.dp(host, 16), Ui.dp(host, 16));
        listen.setCompoundDrawables(head, null, null, null);
        listen.setCompoundDrawablePadding(Ui.dp(host, 7));
        listen.setGravity(Gravity.CENTER_VERTICAL);
        listen.setMinHeight(Ui.dp(host, 48));
        listen.setMinWidth(Ui.dp(host, 48));
        listen.setPadding(0, 0, Ui.dp(host, 8), 0);
        listen.setContentDescription(tr(R.string.download_listen_book, shortBookTitle(book)));
        listen.setOnClickListener(v -> host.listenTo(book.id, 0));
        info.addView(listen, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(host, 48)));
        card.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        card.setOnClickListener(v -> {
            host.screenBook = book.id;
            host.show(BOOK);
        });
        card.setOnLongClickListener(v -> {
            List<Integer> items = new ArrayList<>(List.of(R.string.open_book, R.string.book_download_this));
            ReaderRepository.OfflineMeta meta = offlineMeta.get(book.id);
            if (meta != null && meta.audioCount > 0) items.add(R.string.delete_audio);
            if (meta != null && meta.translationCount > 0) items.add(R.string.delete_translation);
            List<String> labels = new ArrayList<>();
            for (int item : items) labels.add(tr(item));
            Ui.choose(host, shortBookTitle(book), labels, which -> {
                switch (items.get(which)) {
                    case R.string.open_book:
                        host.screenBook = book.id;
                        host.show(BOOK);
                        break;
                    case R.string.book_download_this: newDownload(book.id); break;
                    case R.string.delete_audio: deleteDownloaded(book, true); break;
                    case R.string.delete_translation: deleteDownloaded(book, false); break;
                }
            });
            return true;
        });
        OfflineCardHolder holder = new OfflineCardHolder();
        holder.bookId = book.id;
        holder.first = first;
        holder.second = second;
        holder.baseMeta = baseMeta;
        card.setTag(holder);
        offlineCardHolders.put(book.id, holder);
        return card;
    }

    void deleteDownloaded(Library.BookRow book, boolean audioOnly) {
        if (p() != null && p().book() != null && p().book().id == book.id && p().playing() && !p().paused()) {
            Ui.toast(host, tr(R.string.download_pause_before_delete));
            return;
        }
        Ui.confirm(host, tr(audioOnly ? R.string.download_delete_audio_title : R.string.download_delete_translation_title,
                        shortBookTitle(book)),
                tr(audioOnly ? R.string.download_delete_audio_message : R.string.download_delete_translation_message),
                tr(audioOnly ? R.string.delete_audio : R.string.delete_translation), true, () -> {
                    final long bookId = book.id;
                    repo().write("deleteDownloaded", lib -> {
                        if (audioOnly) lib.deleteBookAudio(bookId);
                        else lib.deleteBookTranslations(bookId);
                        return null;
                    }, done -> {
                        if (!alive()) return;
                        Playback pb = p();
                        if (pb != null && pb.book() != null && pb.book().id == bookId)
                            host.invalidateReaderContent();
                        invalidate();
                        refreshDownloads();
                        Ui.toast(host, audioOnly ? tr(R.string.download_audio_deleted) : tr(R.string.download_translation_deleted));
                    }, error -> Ui.toast(host, errorText(error)));
                });
    }

    void newDownload(Long preselect) {
        if (p() == null) return;
        if (preselect != null) host.setDownloadBook(preselect);
        host.openSheet("newdownload", host.screen);
    }

    private static final class RowViews {
        TextView sub, value;
    }

    private static final class DownloadCardHolder {
        long jobId;
        TextView status, meta, pct;
        Ui.Meter meter;
        ImageButton action;
    }

    private static final class OfflineCardHolder {
        long bookId;
        TextView first, second;
        String baseMeta;
    }
}
