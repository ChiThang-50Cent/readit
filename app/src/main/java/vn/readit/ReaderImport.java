package vn.readit;

import static vn.readit.Strings.tr;
import static vn.readit.Strings.trCount;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Import/export flows for links, files, pasted text and backups. */
final class ReaderImport extends ScreenBase {
    private boolean pasteDraftOpen;
    private String pasteDraftTitle = "", pasteDraftText = "";

    ReaderImport(Reader host) {
        super(host);
    }

    void saveState(Bundle out) {
        out.putBoolean("pasteDraftOpen", pasteDraftOpen);
        out.putString("pasteDraftTitle", pasteDraftTitle);
        out.putString("pasteDraftText", pasteDraftText);
    }

    void restoreState(Bundle state) {
        pasteDraftOpen = state.getBoolean("pasteDraftOpen", false);
        pasteDraftTitle = state.getString("pasteDraftTitle", "");
        pasteDraftText = state.getString("pasteDraftText", "");
    }

    void resumePaste() {
        if (!pasteDraftOpen) return;
        String title = pasteDraftTitle;
        String text = pasteDraftText;
        pasteDraftOpen = false;
        pasteDraftTitle = "";
        pasteDraftText = "";
        importPaste(title, text);
    }

    void importFile(final Uri uri) {
        final android.content.Context app = host.getApplicationContext();
        host.runWhenConnected(() -> runImport(tr(R.string.import_reading_file),
                (lib, op) -> Importer.file(lib, app, uri, null), false));
    }

    interface ImportTask {
        Importer.Result run(Library lib, Reader.BackgroundOperation op) throws Exception;
    }
    void exportArchive() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/zip").putExtra(Intent.EXTRA_TITLE, "readit-export.zip");
        host.startActivityForResult(intent, REQUEST_EXPORT);
    }

    void importArchive() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip"});
        host.startActivityForResult(intent, REQUEST_IMPORT);
    }

    void runTransfer(boolean export, Uri uri) {
        if (p() == null || p().library() == null) return;
        final Library lib = p().library();
        final android.content.Context app = host.getApplicationContext();
        host.runOperation(export ? tr(R.string.import_exporting) : tr(R.string.import_importing),
                export ? tr(R.string.import_writing_archive) : tr(R.string.import_reading_archive), false, null,
                op -> {
                    if (export) {
                        Transfer.export(app, lib, uri);
                        return null;
                    }
                    return Transfer.importZip(app, lib, uri);
                },
                (activity, result, op) -> {
                    if (!export) Ui.toast(activity, trCount(R.plurals.import_translations_imported, (Integer) result));
                    Ui.toast(activity, export ? tr(R.string.import_export_complete) : tr(R.string.import_complete));
                    activity.show(SETTINGS);
                    return false;
                },
                (activity, error) -> {
                    if (error instanceof BackupFormat.ExportError)
                        Models.showError(activity, tr(R.string.import_cannot_export), error.getMessage());
                    else Ui.toast(activity, activity.errorText(error));
                });
    }

    void importMenu() {
        List<String> items = List.of(tr(R.string.import_from_web), tr(R.string.import_from_file), tr(R.string.import_paste));
        Ui.choose(host, tr(R.string.import_book), items, which -> {
            if (which == 0) importLink(null);
            else if (which == 1) pickImportFile();
            else importPaste();
        });
    }

    void importLink(String prefill) {
        Ui.promptAction(host, tr(R.string.import_from_link), "https://…", prefill, false, false, tr(R.string.import_action),
                value -> value.matches("(?i)https?://\\S+"), tr(R.string.import_http_link),
                value -> runImport(tr(R.string.import_reading_link), (lib, op) -> Importer.url(lib, value,
                        (done, total, detail) -> Reader.postOperationProgress(op, activity -> {
                            if (detail != null) Ui.toast(activity, detail);
                        }), op.cancelled::get), true));
    }

    void pickImportFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                        "text/plain", "text/html", "application/epub+zip", "application/xhtml+xml"});
        host.startActivityForResult(intent, REQUEST_FILE);
    }

    void importPaste() {
        importPaste("", "");
    }

    void importPaste(String initialTitle, String initialText) {
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = Ui.dialogBody(host);
        EditText title = Ui.sheetField(host, tr(R.string.import_title), initialTitle == null ? "" : initialTitle);
        EditText text = Ui.sheetField(host, tr(R.string.import_paste_story), initialText == null ? "" : initialText);
        text.setMinLines(6);
        text.setMaxLines(12);
        text.setGravity(Gravity.TOP | Gravity.START);
        text.setHorizontallyScrolling(false);
        pasteDraftOpen = true;
        pasteDraftTitle = title.getText().toString();
        pasteDraftText = text.getText().toString();
        android.text.TextWatcher draftWatcher = new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(android.text.Editable s) {
                pasteDraftTitle = title.getText().toString();
                pasteDraftText = text.getText().toString();
            }
        };
        title.addTextChangedListener(draftWatcher);
        text.addTextChangedListener(draftWatcher);
        body.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        textParams.topMargin = Ui.dp(host, 10);
        body.addView(text, textParams);
        LinearLayout actions = Ui.row(host);
        actions.setPadding(0, Ui.dp(host, 18), 0, 0);
        TextView cancel = Ui.sheetButton(host, tr(R.string.cancel), 0, Ui.STYLE_SUB,
                v -> { if (ref[0] != null) ref[0].dismiss(); });
        actions.addView(cancel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView submit = Ui.sheetButton(host, tr(R.string.import_action), 0, Ui.STYLE_PRIMARY, v -> {
            String name = title.getText().toString().trim();
            String value = text.getText().toString().trim();
            if (value.isEmpty()) {
                text.setError(tr(R.string.import_paste_first));
                text.requestFocus();
                return;
            }
            pasteDraftOpen = false;
            if (ref[0] != null) ref[0].dismiss();
            runImport(tr(R.string.import_reading_text),
                    (lib, op) -> Importer.pasted(lib, name.isEmpty() ? tr(R.string.import_pasted_title) : name, value),
                    false);
        });
        LinearLayout.LayoutParams submitParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        submitParams.leftMargin = Ui.dp(host, 10);
        actions.addView(submit, submitParams);
        body.addView(actions, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ref[0] = Ui.sheet(host, tr(R.string.import_paste), body);
        ref[0].setOnDismissListener(dialog -> {
            if (!host.isChangingConfigurations()) {
                pasteDraftOpen = false;
                pasteDraftTitle = "";
                pasteDraftText = "";
            }
        });
        text.requestFocus();
    }

    void runImport(String label, ImportTask task) {
        runImport(label, task, false);
    }

    void runImport(String label, ImportTask task, boolean cancelable) {
        if (p() == null || p().library() == null) return;
        final Library lib = p().library();
        host.runOperation(label, tr(R.string.import_wait), cancelable, cancelable ? tr(R.string.import_cancelled) : null,
                op -> task.run(lib, op),
                (activity, result, op) -> {
                    Importer.Result imported = (Importer.Result) result;
                    activity.screenBook = imported.book.id;
                    activity.show(BOOK);
                    return false;
                },
                (activity, error) -> showImportError(activity, error));
    }

    void showImportError(Reader activity, Throwable error) {
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = Ui.dialogBody(activity);
        TextView copy = Ui.text(activity, activity.errorText(error), 14.5f, Ui.MUTED);
        copy.setLineSpacing(Ui.dp(activity, 4), 1.18f);
        body.addView(copy, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView close = Ui.sheetButton(activity, tr(R.string.close), 0, Ui.STYLE_PRIMARY,
                v -> { if (ref[0] != null) ref[0].dismiss(); });
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        closeParams.topMargin = Ui.dp(activity, 18);
        body.addView(close, closeParams);
        ref[0] = Ui.sheet(activity, tr(R.string.import_cannot_import), body);
    }

    void receive(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (text == null) return;
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("https?://\\S+").matcher(text);
        String link = matcher.find() ? matcher.group() : null;
        host.post(() -> {
            if (link != null) importLink(link);
            else importPaste("", text);
        });
    }
}
