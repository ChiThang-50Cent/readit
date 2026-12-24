package vn.readit;

import static vn.readit.Strings.tr;

import android.app.Activity;
import android.app.AlertDialog;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;

/** Model catalog / install / update / delete UI. */
final class Models {
    private static final int TEXT = 0xfffaf7f4, MUTED = 0xffb6b3b4;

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

    static String size(long bytes) {
        if (bytes >= 1024L * 1024 * 1024) return String.format(Strings.locale(), "%.1f GB", bytes / 1073741824.0);
        if (bytes >= 1024L * 1024) return String.format(Strings.locale(), "%.0f MB", bytes / 1048576.0);
        return String.format(Strings.locale(), "%.0f KB", bytes / 1024.0);
    }

    static void addFromLink(Activity activity, Playback player) {
        Ui.prompt(activity, tr(R.string.model_import_link), tr(R.string.model_link_hint), "",
                false, false, raw -> raw != null && raw.trim().matches("(?i)https://\\S+"),
                tr(R.string.model_https_required), value -> {
                    String url = value == null ? "" : value.trim();
                    Reader.inspectModelUrl(activity, player, url);
                });
    }

    static void confirmRemove(Activity activity, Playback player, ModelStore.Pack pack) {
        if (player == null || player.models() == null || pack == null) return;
        long used = player.models().sizeOnDisk(pack.id);
        String message = tr(R.string.model_remove_message, size(used));
        Ui.confirm(activity, tr(R.string.model_remove_title, pack.name), message, tr(R.string.remove_model), true,
                () -> new Thread(() -> {
                    boolean removed = false;
                    try {
                        player.models().delete(pack.id);
                        player.refreshVoices();
                        removed = true;
                    } catch (IOException e) {
                        Reader.post(activity, () -> toast(activity, ErrorCodes.message(e)));
                    }
                    final boolean success = removed;
                    Reader.post(activity, () -> {
                        if (success) {
                            player.update();
                            refreshHost(activity);
                        }
                    });
                }, "models-delete").start());
    }

    static void install(Activity activity, Playback player, ModelStore.Pack pack) {
        if (activity == null || player == null || player.models() == null || pack == null) return;
        Reader.installModel(activity, player, pack);
    }

    static void showError(Activity activity, String title, String message) {
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(activity, 4), 0, dp(activity, 4));
        TextView note = label(activity, message == null || message.trim().isEmpty()
                ? tr(R.string.model_error) : message, 14, MUTED, 520);
        note.setLineSpacing(dp(activity, 4), 1.12f);
        body.addView(note);
        final AlertDialog[] holder = new AlertDialog[1];
        TextView close = action(activity, tr(R.string.close), true, v -> {
            if (holder[0] != null) holder[0].dismiss();
        });
        body.addView(close, fullWidth(activity, 14));
        holder[0] = Ui.sheet(activity, title, body);
    }

    static void installZip(Activity activity, Uri uri, Playback player) {
        if (activity == null || player == null || player.models() == null || uri == null) return;
        Reader.inspectModelZip(activity, player, uri);
    }

    static AlertDialog confirmPack(Activity activity, ModelStore.Pack pack, boolean[] suppressDismiss,
                                   Runnable onConfirm, Runnable onCancel) {
        final AlertDialog[] dialogRef = new AlertDialog[1];
        final boolean[] resolved = {false};
        final Runnable cancelAction = () -> {
            if (resolved[0]) return;
            resolved[0] = true;
            if (dialogRef[0] != null) dialogRef[0].dismiss();
            if (onCancel != null) onCancel.run();
        };
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(activity, 6), 0, dp(activity, 4));
        TextView details = label(activity, packDetails(pack), 14, MUTED, 520);
        details.setLineSpacing(dp(activity, 4), 1.15f);
        body.addView(details);
        LinearLayout actions = new LinearLayout(activity);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(activity, 18), 0, 0);
        TextView cancel = action(activity, tr(R.string.cancel), false, v -> {
            cancelAction.run();
        });
        TextView install = action(activity, tr(R.string.model_install), true, v -> {
            if (resolved[0]) return;
            resolved[0] = true;
            if (dialogRef[0] != null) dialogRef[0].dismiss();
            if (onConfirm != null) onConfirm.run();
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
                pack.thirdParty ? tr(R.string.model_install_third_party) : tr(R.string.model_install_title, pack.name), body);
        dialogRef[0] = dialog;
        dialog.setOnDismissListener(d -> {
            if (suppressDismiss != null && suppressDismiss[0]) return;
            if (resolved[0]) return;
            resolved[0] = true;
            if (onCancel != null) onCancel.run();
        });
        return dialog;
    }

    private static String packDetails(ModelStore.Pack pack) {
        StringBuilder out = new StringBuilder();
        if (pack.thirdParty) out.append(tr(R.string.model_third_party_note)).append("\n\n");
        out.append(tr(R.string.model_name, pack.name)).append('\n');
        out.append(tr(R.string.model_id, pack.id)).append('\n');
        out.append(tr(R.string.model_version, pack.version)).append('\n');
        out.append(tr(R.string.model_size, size(pack.sizeBytes))).append('\n');
        out.append(tr(R.string.model_license, pack.license)).append('\n');
        String hosts = pack.downloadHosts();
        out.append(tr(R.string.model_download_host, hosts.isEmpty() ? tr(R.string.model_local_zip) : hosts)).append('\n');
        if (pack.thirdParty)
            out.append('\n').append(tr(R.string.model_third_party_warning));
        return out.toString();
    }

    private static void refreshHost(Activity activity) {
        if (activity instanceof Reader) ((Reader) activity).refreshSheet();
    }

    private static void toast(Activity activity, String message) {
        Ui.toast(activity, message == null ? tr(R.string.model_error) : message);
    }
}
