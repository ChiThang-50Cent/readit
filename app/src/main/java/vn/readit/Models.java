package vn.readit;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/** Model catalog / install / update / delete UI. */
final class Models {
    private static final int NIGHT = 0xff111113, PANEL = 0xff1d1c20, TEXT = 0xfffaf7f4,
            MUTED = 0xffb6b3b4, SKY = 0xffffba88, GOLD = 0xffffba88, LINE = 0xff353438;

    private Models() {}

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private static TextView text(Activity activity, String value, int size, int color) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setLineSpacing(dp(activity, 3), 1);
        return view;
    }

    private static TextView label(Activity activity, String value, float size, int color, int weight) {
        TextView view = text(activity, value, Math.round(size), color);
        view.setTextSize(size);
        view.setTypeface(Ui.sans(activity, weight));
        view.setIncludeFontPadding(false);
        view.setLineSpacing(dp(activity, 3), 1.12f);
        return view;
    }

    private static TextView badge(Activity activity, String value, int color, int background) {
        TextView pill = label(activity, value, 11, color, 650);
        pill.setPadding(dp(activity, 9), dp(activity, 4), dp(activity, 9), dp(activity, 4));
        pill.setBackground(Ui.background(activity, background, 12));
        return pill;
    }

    private static TextView action(Activity activity, String value, boolean primary, boolean danger,
                                   View.OnClickListener click) {
        int color = primary ? Ui.PEACH_INK : danger ? 0xffffa9ac : TEXT;
        int background = primary ? Ui.PEACH : danger ? 0xff45272e : Ui.PANEL;
        TextView button = label(activity, value, 14.5f, color, primary ? 700 : 600);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(activity, 48));
        button.setMinWidth(dp(activity, 48));
        button.setMaxLines(2);
        button.setPadding(dp(activity, 16), dp(activity, 10), dp(activity, 16), dp(activity, 10));
        button.setBackground(Ui.ripple(activity, background, primary ? 16 : 12));
        button.setOnClickListener(click);
        button.setFocusable(true);
        return button;
    }

    private static LinearLayout.LayoutParams fullWidth(Activity activity, int topMarginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(activity, topMarginDp);
        return params;
    }

    private static View divider(Activity activity) {
        View view = new View(activity);
        view.setBackgroundColor(LINE);
        return view;
    }

    private static Button button(Activity activity, String value, boolean primary) {
        Button view = new Button(activity);
        view.setText(value);
        view.setAllCaps(false);
        view.setTextColor(primary ? 0xff241a15 : SKY);
        view.setTextSize(14);
        view.setMinHeight(0);
        view.setMinWidth(0);
        view.setPadding(dp(activity, 14), dp(activity, 8), dp(activity, 14), dp(activity, 8));
        if (primary) view.setBackgroundColor(GOLD);
        return view;
    }

    private static String size(long bytes) {
        if (bytes >= 1024L * 1024 * 1024) return String.format(Locale.ROOT, "%.1f GB", bytes / 1073741824.0);
        if (bytes >= 1024L * 1024) return String.format(Locale.ROOT, "%.0f MB", bytes / 1048576.0);
        return String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0);
    }

    private static String kindLabel(String kind) {
        if ("engine".equals(kind)) return "Bộ máy";
        if ("voice".equals(kind)) return "Gói giọng";
        if ("codec".equals(kind)) return "Bộ giải mã";
        return kind == null ? "" : kind;
    }

    private static String breakable(String value) {
        if (value == null) return "";
        StringBuilder out = new StringBuilder(value.length() + 12);
        int run = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            out.append(c);
            if (Character.isWhitespace(c) || c == '-' || c == '_' || c == '@' || c == '.' || c == '/') {
                run = 0;
            } else if (++run >= 12) {
                out.append('\u200B');
                run = 0;
            }
        }
        return out.toString();
    }

    static void show(Activity activity, Playback player) {
        if (player == null || player.models == null) return;
        ModelStore store = player.models;
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(activity, 2), 0, dp(activity, 8));
        AlertDialog dialog = Ui.sheet(activity, "Model giọng đọc", list);
        final Runnable[] reload = new Runnable[1];
        reload[0] = () -> {
            list.removeAllViews();
            list.addView(headerActions(activity, player, dialog, () -> reload[0].run()));
            list.addView(label(activity, "Đang tải danh mục model…", 14, MUTED, 540));
            new Thread(() -> {
                List<ModelStore.Pack> catalog = new ArrayList<>();
                List<ModelStore.Pack> installed = new ArrayList<>();
                ModelStore.Pack active = null;
                String failure = null;
                try {
                    installed.addAll(store.installed());
                } catch (RuntimeException ignored) { }
                try {
                    active = store.enginePack(player.voiceId);
                } catch (Exception ignored) { }
                try {
                    catalog.addAll(store.catalog());
                } catch (IOException e) {
                    failure = e.getMessage();
                }
                List<ModelStore.Pack> finalCatalog = catalog, finalInstalled = installed;
                String catalogError = failure;
                ModelStore.Pack activePack = active;
                activity.runOnUiThread(() -> {
                    if (!dialog.isShowing()) return;
                    render(activity, player, dialog, list, finalCatalog, finalInstalled, activePack,
                            catalogError, reload[0]);
                });
            }, "models-catalog").start();
        };
        dialog.setOnDismissListener(d -> {
            if (player.pendingModelDialog == dialog) player.pendingModelDialog = null;
        });
        reload[0].run();
    }

    private static View headerActions(Activity activity, Playback player, AlertDialog dialog, Runnable reload) {
        LinearLayout wrap = new LinearLayout(activity);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, dp(activity, 2), 0, dp(activity, 4));
        TextView zip = action(activity, "Nhập model từ ZIP", true, false, v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/octet-stream"});
            player.pendingModelDialog = dialog;
            activity.startActivityForResult(intent, Reader.REQUEST_MODEL_ZIP);
        });
        wrap.addView(zip, fullWidth(activity, 0));
        TextView link = action(activity, "Nhập từ liên kết", false, false,
                v -> addFromLink(activity, player, dialog, reload));
        wrap.addView(link, fullWidth(activity, 8));
        return wrap;
    }

    private static void section(Activity activity, LinearLayout parent, String value) {
        TextView header = label(activity, value, 13.5f, SKY, 700);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(activity, 18);
        params.bottomMargin = dp(activity, 4);
        parent.addView(header, params);
    }

    private static TextView meta(Activity activity, String name, String value) {
        TextView line = label(activity, name + ": " + breakable(value), 12, MUTED, 520);
        line.setPadding(0, dp(activity, 2), 0, 0);
        line.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        return line;
    }

    private static void addInstalledCard(Activity activity, Playback player, ModelStore.Pack pack,
                                         boolean active, AlertDialog dialog, Runnable reload,
                                         LinearLayout list) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(0, dp(activity, 10), 0, dp(activity, 10));
        LinearLayout title = new LinearLayout(activity);
        title.setOrientation(LinearLayout.HORIZONTAL);
        title.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = label(activity, pack.name, 16, TEXT, 700);
        name.setMaxLines(2);
        title.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (active) title.addView(badge(activity, "Đang dùng", 0xffbcdfc9, 0xff233830));
        card.addView(title);
        if (pack.description != null && !pack.description.isEmpty() && !pack.description.equals(pack.name)) {
            TextView desc = label(activity, pack.description, 13, MUTED, 520);
            desc.setPadding(0, dp(activity, 3), 0, 0);
            card.addView(desc);
        }
        card.addView(meta(activity, "Phiên bản", pack.version));
        card.addView(meta(activity, "ID", pack.id));
        card.addView(label(activity, kindLabel(pack.kind) + " · " + pack.engine + " · " + size(pack.sizeBytes),
                12, MUTED, 520));
        if (!pack.requires.isEmpty()) card.addView(meta(activity, "Phụ thuộc",
                android.text.TextUtils.join("\n", pack.requires)));
        TextView remove = action(activity, "Gỡ model", false, true,
                v -> confirmRemove(activity, player, pack, reload));
        card.addView(remove, fullWidth(activity, 10));
        list.addView(card);
        list.addView(divider(activity), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
    }

    private static void addCatalogCard(Activity activity, Playback player, ModelStore.Pack pack,
                                       AlertDialog dialog, Runnable reload, LinearLayout list) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(0, dp(activity, 10), 0, dp(activity, 10));
        LinearLayout title = new LinearLayout(activity);
        title.setOrientation(LinearLayout.HORIZONTAL);
        title.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = label(activity, pack.name, 16, TEXT, 700);
        name.setMaxLines(2);
        title.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (pack.updatable) title.addView(badge(activity, "Có bản cập nhật", 0xffffba88, 0xff412f29));
        card.addView(title);
        if (pack.description != null && !pack.description.isEmpty() && !pack.description.equals(pack.name)) {
            TextView desc = label(activity, pack.description, 13, MUTED, 520);
            desc.setPadding(0, dp(activity, 3), 0, 0);
            card.addView(desc);
        }
        card.addView(meta(activity, "Phiên bản", pack.version));
        card.addView(meta(activity, "ID", pack.id));
        card.addView(label(activity, kindLabel(pack.kind) + " · " + pack.engine + " · " + size(pack.sizeBytes),
                12, MUTED, 520));
        TextView install = action(activity, pack.updatable ? "Cập nhật" : "Cài đặt", true, false,
                v -> install(activity, player, pack, dialog, reload));
        card.addView(install, fullWidth(activity, 10));
        list.addView(card);
        list.addView(divider(activity), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
    }

    private static void render(Activity activity, Playback player, AlertDialog dialog, LinearLayout list,
                               List<ModelStore.Pack> catalog, List<ModelStore.Pack> installed,
                               ModelStore.Pack activePack, String error, Runnable reload) {
        list.removeAllViews();
        list.addView(headerActions(activity, player, dialog, reload));
        if (error != null && !error.isEmpty()) {
            TextView note = label(activity, "Không tải được danh mục: " + error, 13, 0xffff9b9b, 520);
            note.setPadding(0, dp(activity, 4), 0, dp(activity, 4));
            list.addView(note);
        }
        if (activePack != null) {
            TextView active = label(activity, "Đang dùng: " + activePack.name + " · " + breakable(activePack.version),
                    12.5f, MUTED, 520);
            active.setPadding(0, dp(activity, 4), 0, dp(activity, 2));
            active.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
            list.addView(active);
        }
        section(activity, list, "Đã cài");
        if (installed.isEmpty()) {
            list.addView(label(activity, "Chưa cài model nào.", 13.5f, MUTED, 520));
        } else {
            for (ModelStore.Pack pack : installed) {
                boolean active = activePack != null && activePack.id.equals(pack.id)
                        && activePack.version.equals(pack.version);
                addInstalledCard(activity, player, pack, active, dialog, reload, list);
            }
        }
        List<ModelStore.Pack> available = new ArrayList<>();
        for (ModelStore.Pack pack : catalog) if (!pack.installed) available.add(pack);
        if (!available.isEmpty()) {
            section(activity, list, "Có thể cài thêm");
            for (ModelStore.Pack pack : available) {
                addCatalogCard(activity, player, pack, dialog, reload, list);
            }
        }
        if (catalog.isEmpty() && installed.isEmpty()) {
            list.addView(label(activity, "Không có model nào.", 14, MUTED, 520));
        }
        list.addView(label(activity, "Danh mục lấy từ catalog.json; gói ZIP được kiểm tra manifest và SHA-256 "
                + "trước khi cài.", 12, MUTED, 520), fullWidth(activity, 14));
    }

    private static void addFromLink(Activity activity, Playback player, AlertDialog parent, Runnable reload) {
        Ui.prompt(activity, "Nhập model từ liên kết", "https://…/manifest.json hoặc tệp .zip", "",
                false, false, raw -> raw != null && raw.trim().matches("(?i)https?://\\S+"),
                "Hãy dán liên kết HTTP hoặc HTTPS.", value -> {
                    String url = value == null ? "" : value.trim();
                    new Thread(() -> {
                        try {
                            ModelStore.Pack pack = player.models.addFromUrl(url);
                            activity.runOnUiThread(() -> install(activity, player, pack, parent, reload));
                        } catch (IOException e) {
                            activity.runOnUiThread(() -> toast(activity, e.getMessage()));
                        }
                    }, "models-link").start();
                });
    }

    static void confirmRemove(Activity activity, Playback player, ModelStore.Pack pack, Runnable reload) {
        if (player == null || player.models == null || pack == null) return;
        long used = player.models.sizeOnDisk(pack.id);
        String message = "Giải phóng " + size(used) + " trên thiết bị. Âm thanh đã tải vẫn được giữ. Để đọc "
                + "trực tiếp bằng giọng này, bạn sẽ cần cài hoặc nhập lại model.";
        Ui.confirm(activity, "Gỡ model " + pack.name + "?", message, "Gỡ model",
                () -> new Thread(() -> {
                    boolean removed = false;
                    try {
                        player.models.delete(pack.id);
                        player.refreshVoices();
                        removed = true;
                    } catch (IOException e) {
                        activity.runOnUiThread(() -> toast(activity, e.getMessage()));
                    }
                    final boolean success = removed;
                    activity.runOnUiThread(() -> {
                        if (reload != null) reload.run();
                        if (success) {
                            player.update();
                            refreshHost(activity);
                        }
                    });
                }, "models-delete").start());
    }

    private static void install(Activity activity, Playback player, ModelStore.Pack pack,
                                AlertDialog parent, Runnable reload) {
        AtomicBoolean cancelled = new AtomicBoolean();
        AtomicBoolean finished = new AtomicBoolean();
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(activity, 8), 0, dp(activity, 4));
        TextView status = label(activity, "Đang bắt đầu…", 14, MUTED, 520);
        ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(SKY));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(LINE));
        body.addView(status);
        body.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        final AlertDialog[] dialogRef = new AlertDialog[1];
        TextView cancel = action(activity, "Hủy", false, false, v -> {
            cancelled.set(true);
            if (dialogRef[0] != null) dialogRef[0].dismiss();
        });
        body.addView(cancel, fullWidth(activity, 12));
        AlertDialog dialog = Ui.sheet(activity, "Đang cài " + pack.name, body);
        dialogRef[0] = dialog;
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(d -> {
            if (!finished.get()) cancelled.set(true);
        });
        new Thread(() -> {
            try {
                player.models.install(pack, (done, total) -> activity.runOnUiThread(() -> {
                    if (!dialog.isShowing()) return;
                    int progress = total <= 0 ? 0 : (int) Math.min(1000, done * 1000 / total);
                    bar.setProgress(progress);
                    status.setText(size(done) + " / " + size(total));
                }), cancelled::get);
                player.refreshVoices();
                finished.set(true);
                activity.runOnUiThread(() -> {
                    dialog.dismiss();
                    if (reload != null) reload.run();
                    player.update();
                    refreshHost(activity);
                });
            } catch (ModelStore.Cancelled e) {
                finished.set(true);
                activity.runOnUiThread(() -> {
                    dialog.dismiss();
                    toast(activity, "Đã hủy cài đặt.");
                });
            } catch (IOException | RuntimeException e) {
                finished.set(true);
                activity.runOnUiThread(() -> {
                    dialog.dismiss();
                    showError(activity, "Không thể cài " + pack.name, e.getMessage());
                });
            }
        }, "models-install").start();
    }

    private static void showError(Activity activity, String title, String message) {
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(activity, 4), 0, dp(activity, 4));
        TextView note = label(activity, message == null || message.trim().isEmpty()
                ? "Đã xảy ra lỗi." : message, 14, MUTED, 520);
        note.setLineSpacing(dp(activity, 4), 1.12f);
        body.addView(note);
        final AlertDialog[] holder = new AlertDialog[1];
        TextView close = action(activity, "Đóng", true, false, v -> {
            if (holder[0] != null) holder[0].dismiss();
        });
        body.addView(close, fullWidth(activity, 14));
        holder[0] = Ui.sheet(activity, title, body);
    }

    static void installZip(Activity activity, Uri uri, Playback player) {
        AlertDialog parent = player.pendingModelDialog;
        player.pendingModelDialog = null;
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(activity, 8), 0, dp(activity, 4));
        TextView status = label(activity, "Đang đọc tệp ZIP…", 14, MUTED, 520);
        ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(SKY));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(LINE));
        body.addView(status);
        body.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        AlertDialog dialog = Ui.sheet(activity, "Đang nhập model", body);
        dialog.setCanceledOnTouchOutside(false);
        new Thread(() -> {
            try {
                ModelStore.Pack pack = player.models.importZip(uri, (done, total) -> activity.runOnUiThread(() -> {
                    if (!dialog.isShowing()) return;
                    bar.setProgress(total <= 0 ? 0 : (int) Math.min(1000, done * 1000 / total));
                    status.setText(size(done) + " / " + size(total));
                }));
                player.refreshVoices();
                activity.runOnUiThread(() -> {
                    dialog.dismiss();
                    toast(activity, "Đã cài " + pack.name + ".");
                    player.update();
                    refreshHost(activity);
                    if (parent != null && parent.isShowing()) {
                        parent.dismiss();
                        show(activity, player);
                    }
                });
            } catch (IOException | RuntimeException e) {
                activity.runOnUiThread(() -> {
                    dialog.dismiss();
                    showError(activity, "Không thể nhập tệp ZIP", e.getMessage());
                });
            }
        }, "models-zip").start();
    }

    private static void refreshHost(Activity activity) {
        if (activity instanceof Reader) ((Reader) activity).refreshSheet();
    }

    private static void toast(Activity activity, String message) {
        Toast.makeText(activity, message == null ? "Đã xảy ra lỗi." : message, Toast.LENGTH_LONG).show();
    }
}
