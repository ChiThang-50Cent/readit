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
    private static final int NIGHT = 0xff11182b, PANEL = 0xff1d2740, TEXT = 0xfff3f1fb,
            MUTED = 0xffb1bdd5, SKY = 0xffbbcbff, GOLD = 0xffffce95, LINE = 0xff384563;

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

    private static Button button(Activity activity, String value, boolean primary) {
        Button view = new Button(activity);
        view.setText(value);
        view.setAllCaps(false);
        view.setTextColor(primary ? NIGHT : SKY);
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

    static void show(Activity activity, Playback player) {
        ModelStore store = player.models;
        if (store == null) return;
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(activity, 20), dp(activity, 8), dp(activity, 20), dp(activity, 16));
        list.setBackgroundColor(NIGHT);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(list);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("Narration models")
                .setView(scroll)
                .setNegativeButton("Close", null)
                .create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(SKY);

        LinearLayout actions = new LinearLayout(activity);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Button link = button(activity, "Add from link", false);
        Button zip = button(activity, "Import zip", false);
        actions.addView(link);
        actions.addView(zip);
        list.addView(actions);

        Runnable[] reload = new Runnable[1];
        reload[0] = () -> {
            list.removeAllViews();
            list.addView(actions);
            list.addView(text(activity, "Loading catalog…", 14, MUTED));
            new Thread(() -> {
                List<ModelStore.Pack> catalog = new ArrayList<>();
                List<ModelStore.Pack> installed = new ArrayList<>();
                String error = null;
                try {
                    catalog.addAll(store.catalog());
                    installed.addAll(store.installed());
                } catch (IOException e) {
                    error = e.getMessage();
                }
                List<ModelStore.Pack> finalCatalog = catalog, finalInstalled = installed;
                String failure = error;
                activity.runOnUiThread(() -> {
                    if (dialog.isShowing()) render(activity, player, dialog, list, actions, finalCatalog, finalInstalled,
                            failure, reload[0]);
                });
            }, "models-catalog").start();
        };
        link.setOnClickListener(v -> addFromLink(activity, player, dialog, reload[0]));
        zip.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/octet-stream"});
            player.pendingModelDialog = dialog;
            activity.startActivityForResult(intent, Reader.REQUEST_MODEL_ZIP);
        });
        reload[0].run();
        dialog.setOnDismissListener(d -> { if (player.pendingModelDialog == dialog) player.pendingModelDialog = null; });
    }

    private static void render(Activity activity, Playback player, AlertDialog dialog, LinearLayout list,
                               View actions, List<ModelStore.Pack> catalog, List<ModelStore.Pack> installed,
                               String error, Runnable reload) {
        list.removeAllViews();
        list.addView(actions);
        if (error != null) list.addView(text(activity, error, 14, 0xffff9b9b));
        for (ModelStore.Pack pack : catalog) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, dp(activity, 12), 0, dp(activity, 12));
            View divider = new View(activity);
            divider.setBackgroundColor(LINE);
            list.addView(divider, new LinearLayout.LayoutParams(-1, 1));
            String state;
            if (pack.installed) state = "Installed";
            else if (pack.updatable) state = "Update available";
            else state = "Not installed";
            TextView name = text(activity, pack.name, 17, TEXT);
            name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            row.addView(name);
            row.addView(text(activity, pack.description + "\n" + state + " · " + size(pack.sizeBytes)
                    + " · version " + shortVersion(pack.version), 13, MUTED));
            LinearLayout buttons = new LinearLayout(activity);
            buttons.setOrientation(LinearLayout.HORIZONTAL);
            buttons.setGravity(Gravity.CENTER_VERTICAL);
            if (!pack.installed || pack.updatable) {
                Button install = button(activity, pack.installed ? "Update" : "Install", true);
                install.setOnClickListener(v -> install(activity, player, pack, dialog, reload));
                buttons.addView(install);
            }
            if (pack.installed) {
                long used = player.models.sizeOnDisk(pack.id);
                TextView disk = text(activity, "  " + size(used) + " on device", 13, MUTED);
                buttons.addView(disk);
            }
            row.addView(buttons);
            list.addView(row);
        }
        for (ModelStore.Pack pack : installed) {
            boolean listed = false;
            for (ModelStore.Pack candidate : catalog)
                if (candidate.id.equals(pack.id)) { listed = true; break; }
            if (listed) continue;
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, dp(activity, 12), 0, dp(activity, 12));
            row.addView(text(activity, pack.name + " (imported)", 17, TEXT));
            row.addView(text(activity, size(player.models.sizeOnDisk(pack.id)) + " on device", 13, MUTED));
            Button remove = button(activity, "Delete", false);
            remove.setTextColor(0xffff9b9b);
            remove.setOnClickListener(v -> confirmDelete(activity, player, pack, dialog, reload));
            row.addView(remove);
            list.addView(row);
        }
        if (catalog.isEmpty() && installed.isEmpty())
            list.addView(text(activity, "No models found.", 14, MUTED));
    }

    private static String shortVersion(String version) {
        return version.length() > 12 ? version.substring(0, 12) : version;
    }

    private static void addFromLink(Activity activity, Playback player, AlertDialog parent, Runnable reload) {
        EditText input = new EditText(activity);
        input.setHint("https://…/manifest.json or a .zip");
        input.setSingleLine(false);
        input.setTextColor(TEXT);
        input.setHintTextColor(MUTED);
        LinearLayout wrap = new LinearLayout(activity);
        wrap.setPadding(dp(activity, 20), dp(activity, 8), dp(activity, 20), dp(activity, 8));
        wrap.addView(input);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("Add a model link")
                .setView(wrap).setPositiveButton("Add", null).setNegativeButton("Cancel", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String url = input.getText().toString().trim();
            if (!url.matches("(?i)https?://\\S+")) {
                input.setError("Paste an HTTP or HTTPS link.");
                return;
            }
            dialog.dismiss();
            new Thread(() -> {
                try {
                    ModelStore.Pack pack = player.models.addFromUrl(url);
                    activity.runOnUiThread(() -> install(activity, player, pack, parent, reload));
                } catch (IOException e) {
                    activity.runOnUiThread(() -> toast(activity, e.getMessage()));
                }
            }, "models-link").start();
        }));
        dialog.show();
    }

    private static void confirmDelete(Activity activity, Playback player, ModelStore.Pack pack,
                                      AlertDialog parent, Runnable reload) {
        new AlertDialog.Builder(activity).setTitle("Delete " + pack.name + "?")
                .setMessage("The model files are removed from this device. Downloaded narration audio is kept.")
                .setPositiveButton("Delete", (d, w) -> new Thread(() -> {
                    try {
                        player.models.delete(pack.id);
                        player.refreshVoices();
                    } catch (IOException e) {
                        activity.runOnUiThread(() -> toast(activity, e.getMessage()));
                    }
                    activity.runOnUiThread(reload);
                }, "models-delete").start())
                .setNegativeButton("Cancel", null).show();
    }

    private static void install(Activity activity, Playback player, ModelStore.Pack pack,
                                AlertDialog parent, Runnable reload) {
        AtomicBoolean cancelled = new AtomicBoolean();
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(activity, 24), dp(activity, 16), dp(activity, 24), dp(activity, 8));
        ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        TextView status = text(activity, "Starting…", 14, MUTED);
        body.addView(status);
        body.addView(bar);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("Installing " + pack.name)
                .setView(body)
                .setNegativeButton("Cancel", (d, w) -> cancelled.set(true))
                .create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.show();
        new Thread(() -> {
            try {
                player.models.install(pack, (done, total) -> activity.runOnUiThread(() -> {
                    int progress = total <= 0 ? 0 : (int) Math.min(1000, done * 1000 / total);
                    bar.setProgress(progress);
                    status.setText(size(done) + " of " + size(total));
                }), cancelled::get);
                player.refreshVoices();
                activity.runOnUiThread(() -> {
                    dialog.dismiss();
                    reload.run();
                    player.update();
                });
            } catch (ModelStore.Cancelled e) {
                activity.runOnUiThread(() -> { dialog.dismiss(); toast(activity, "Installation cancelled."); });
            } catch (IOException e) {
                activity.runOnUiThread(() -> {
                    dialog.dismiss();
                    new AlertDialog.Builder(activity).setTitle("Could not install " + pack.name)
                            .setMessage(e.getMessage()).setPositiveButton("OK", null).show();
                });
            }
        }, "models-install").start();
    }

    static void installZip(Activity activity, Uri uri, Playback player) {
        AlertDialog parent = player.pendingModelDialog;
        player.pendingModelDialog = null;
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(activity, 24), dp(activity, 16), dp(activity, 24), dp(activity, 8));
        ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        TextView status = text(activity, "Reading archive…", 14, MUTED);
        body.addView(status);
        body.addView(bar);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("Importing model")
                .setView(body).setNegativeButton("Hide", null).create();
        dialog.show();
        new Thread(() -> {
            try {
                ModelStore.Pack pack = player.models.importZip(uri, (done, total) -> activity.runOnUiThread(() -> {
                    bar.setProgress(total <= 0 ? 0 : (int) Math.min(1000, done * 1000 / total));
                    status.setText(size(done) + " of " + size(total));
                }));
                player.refreshVoices();
                activity.runOnUiThread(() -> {
                    dialog.dismiss();
                    toast(activity, "Installed " + pack.name + ".");
                    player.update();
                    if (parent != null && parent.isShowing()) {
                        parent.dismiss();
                        show(activity, player);
                    }
                });
            } catch (IOException e) {
                activity.runOnUiThread(() -> {
                    dialog.dismiss();
                    new AlertDialog.Builder(activity).setTitle("Could not import this archive")
                            .setMessage(e.getMessage()).setPositiveButton("OK", null).show();
                });
            }
        }, "models-zip").start();
    }

    private static void toast(Activity activity, String message) {
        Toast.makeText(activity, message == null ? "Something went wrong." : message, Toast.LENGTH_LONG).show();
    }
}
