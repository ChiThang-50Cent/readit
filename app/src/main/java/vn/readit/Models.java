package vn.readit;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/** Model catalog / install / update / delete UI. */
final class Models {
    private static final int TEXT = 0xfffaf7f4, MUTED = 0xffb6b3b4, SKY = 0xffffba88, LINE = 0xff353438;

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

    private static TextView action(Activity activity, String value, boolean primary, View.OnClickListener click) {
        int color = primary ? Ui.PEACH_INK : TEXT;
        int background = primary ? Ui.PEACH : Ui.PANEL;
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

    private static String size(long bytes) {
        if (bytes >= 1024L * 1024 * 1024) return String.format(Locale.ROOT, "%.1f GB", bytes / 1073741824.0);
        if (bytes >= 1024L * 1024) return String.format(Locale.ROOT, "%.0f MB", bytes / 1048576.0);
        return String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0);
    }

    static void addFromLink(Activity activity, Playback player) {
        Ui.prompt(activity, "Nhập model từ liên kết", "https://…/manifest.json hoặc tệp .zip", "",
                false, false, raw -> raw != null && raw.trim().matches("(?i)https://\\S+"),
                "Hãy dán liên kết HTTPS.", value -> {
                    String url = value == null ? "" : value.trim();
                    new Thread(() -> {
                        try {
                            ModelStore.Pack pack = player.models.inspectUrl(url);
                            activity.runOnUiThread(() -> {
                                if (activity.isFinishing() || activity.isDestroyed()) {
                                    player.models.discard(pack);
                                    return;
                                }
                                confirmPack(activity, player, pack, () -> install(activity, player, pack));
                            });
                        } catch (IOException e) {
                            activity.runOnUiThread(() -> toast(activity, ErrorCodes.message(e)));
                        }
                    }, "models-link").start();
                });
    }

    static void confirmRemove(Activity activity, Playback player, ModelStore.Pack pack) {
        if (player == null || player.models == null || pack == null) return;
        long used = player.models.sizeOnDisk(pack.id);
        String message = "Giải phóng " + size(used) + ". Âm thanh đã tải vẫn còn; muốn đọc lại bằng giọng này "
                + "phải cài lại model.";
        Ui.confirm(activity, "Gỡ model " + pack.name + "?", message, "Gỡ model",
                () -> new Thread(() -> {
                    boolean removed = false;
                    try {
                        player.models.delete(pack.id);
                        player.refreshVoices();
                        removed = true;
                    } catch (IOException e) {
                        activity.runOnUiThread(() -> toast(activity, ErrorCodes.message(e)));
                    }
                    final boolean success = removed;
                    activity.runOnUiThread(() -> {
                        if (success) {
                            player.update();
                            refreshHost(activity);
                        }
                    });
                }, "models-delete").start());
    }

    static void install(Activity activity, Playback player, ModelStore.Pack pack) {
        if (activity == null || player == null || player.models == null || pack == null) return;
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
        TextView cancel = action(activity, "Hủy", false, v -> {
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
                    showError(activity, "Không thể cài " + pack.name, ErrorCodes.message(e));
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
        TextView close = action(activity, "Đóng", true, v -> {
            if (holder[0] != null) holder[0].dismiss();
        });
        body.addView(close, fullWidth(activity, 14));
        holder[0] = Ui.sheet(activity, title, body);
    }

    static void installZip(Activity activity, Uri uri, Playback player) {
        new Thread(() -> {
            try {
                ModelStore.Pack pack = player.models.inspectZip(uri);
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) {
                        player.models.discard(pack);
                        return;
                    }
                    confirmPack(activity, player, pack, () -> install(activity, player, pack));
                });
            } catch (IOException | RuntimeException e) {
                activity.runOnUiThread(() -> showError(activity, "Không thể nhập tệp ZIP",
                        ErrorCodes.message(e)));
            }
        }, "models-zip").start();
    }

    private static void confirmPack(Activity activity, Playback player, ModelStore.Pack pack, Runnable proceed) {
        final AlertDialog[] dialogRef = new AlertDialog[1];
        boolean[] accepted = {false};
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(activity, 6), 0, dp(activity, 4));
        TextView details = label(activity, packDetails(pack), 14, MUTED, 520);
        details.setLineSpacing(dp(activity, 4), 1.15f);
        body.addView(details);
        LinearLayout actions = new LinearLayout(activity);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(activity, 18), 0, 0);
        TextView cancel = action(activity, "Hủy", false, v -> {
            if (dialogRef[0] != null) dialogRef[0].dismiss();
        });
        TextView install = action(activity, "Cài model", true, v -> {
            accepted[0] = true;
            if (dialogRef[0] != null) dialogRef[0].dismiss();
            proceed.run();
        });
        LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        actions.addView(cancel, cancelParams);
        LinearLayout.LayoutParams installParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        installParams.leftMargin = dp(activity, 10);
        actions.addView(install, installParams);
        body.addView(actions, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        AlertDialog dialog = Ui.sheet(activity,
                pack.thirdParty ? "Cài gói bên thứ ba?" : "Cài " + pack.name + "?", body);
        dialogRef[0] = dialog;
        dialog.setOnDismissListener(d -> {
            if (!accepted[0]) player.models.discard(pack);
        });
    }

    private static String packDetails(ModelStore.Pack pack) {
        StringBuilder out = new StringBuilder();
        if (pack.thirdParty) out.append("Gói bên thứ ba — không nằm trong danh mục chính thức.\n\n");
        out.append("Tên: ").append(pack.name).append('\n');
        out.append("Mã: ").append(pack.id).append('\n');
        out.append("Phiên bản: ").append(pack.version).append('\n');
        out.append("Dung lượng: ").append(size(pack.sizeBytes)).append('\n');
        out.append("Giấy phép: ").append(pack.license).append('\n');
        String hosts = pack.downloadHosts();
        out.append("Máy chủ tải: ").append(hosts.isEmpty() ? "tệp ZIP trên máy" : hosts).append('\n');
        if (pack.thirdParty)
            out.append("\nChỉ cài nếu bạn tin nguồn gói này. Gói bên thứ ba không thể dùng mã của danh mục chính thức.");
        return out.toString();
    }

    private static void refreshHost(Activity activity) {
        if (activity instanceof Reader) ((Reader) activity).refreshSheet();
    }

    private static void toast(Activity activity, String message) {
        Ui.toast(activity, message == null ? "Đã xảy ra lỗi." : message);
    }
}
