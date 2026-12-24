package vn.readit;

import static vn.readit.Strings.tr;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.os.SystemClock;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.AbsListView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** After Dark shell: Library, Book, Reader, Now playing, Downloads, Settings and Sound mix. */
public final class Reader extends Activity {
    static final int REQUEST_FILE = 1;
    static final int REQUEST_MODEL_ZIP = 2;
    static final int REQUEST_EXPORT = 3;
    static final int REQUEST_IMPORT = 4;
    static final int REQUEST_MUSIC = 5;
    static final int REQUEST_BOOK_MUSIC = 6;

    static final int LIBRARY = 0, DOWNLOADS = 1, SETTINGS = 2, BOOK = 3, READER = 4, PLAYER = 5,
            SETTINGS_SHEET = 6;
    static final int DOWNLOAD_FILTER_ALL = 0, DOWNLOAD_FILTER_ACTIVE = 1;
    static final Handler MAIN = new Handler(Looper.getMainLooper());
    static final ExecutorService OPERATION_EXECUTOR = Executors.newSingleThreadExecutor(
            runnable -> new Thread(runnable, "readit-operations"));
    static final List<BackgroundOperation> OPERATIONS = new ArrayList<>();

    Playback player;
    private ReaderRepository repository;
    private volatile String currentTargetLang = Language.VI;
    private long targetLangBookId = -1;
    LibraryScreen libraryScreen;
    BookScreen bookScreen;
    ReaderScreen readerScreen;
    PlayerScreen playerScreen;
    DownloadsScreen downloadsScreen;
    SettingsScreen settingsScreen;
    Sheets sheets;
    ReaderDialogs dialogs;
    ReaderImport readerImport;
    final Handler handler = new Handler(Looper.getMainLooper());
    FrameLayout content;
    LinearLayout shell, mini, nav;
    FrameLayout miniCoverHost;
    TextView miniTitle, miniSub;
    ImageButton miniPlay;
    Ui.Meter miniMeter;
    int screen = LIBRARY;
    long screenBook;
    boolean immersive, pendingPlay;
    int insetTop, insetBottom, insetLeft, insetRight;
    boolean insetsApplied;
    volatile boolean started;
    long pendingMusicBook = -1;
    boolean serviceVoicesReady;
    boolean pendingServiceRefresh;
    final List<AlertDialog> progressDialogs = new ArrayList<>();
    final List<Runnable> pendingWithPlayer = new ArrayList<>();
    final ExecutorService ioExecutor = Executors.newSingleThreadExecutor(
            runnable -> new Thread(runnable, "readit-io"));
    final ExecutorService artworkExecutor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "readit-artwork");
        thread.setDaemon(true);
        return thread;
    });

    // Reader
    int readerOrigin = BOOK, playerOrigin = READER, bookOrigin = LIBRARY;
    /** Docked bottom bar of the open page (settings actions, player dock), kept clear by snackbars. */
    View pageDock;
    /** Progress row of the library's "Đọc tiếp" card and the chapter it shows. */
    /** True while the highlighted sentence is followed automatically. */
    /** Invalidates pending follow layout callbacks when the target or follow state changes. */
    /** Invalidates frames of the current bounded follow scroll animation. */

    // Player

    // Downloads

    final Set<Long> artworkAttempted = Collections.newSetFromMap(new ConcurrentHashMap<>());
    final Runnable playerChanged = new Runnable() {
        @Override public void run() { onPlayerChanged(); }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        libraryScreen = new LibraryScreen(this);
        bookScreen = new BookScreen(this);
        readerScreen = new ReaderScreen(this);
        playerScreen = new PlayerScreen(this);
        downloadsScreen = new DownloadsScreen(this);
        settingsScreen = new SettingsScreen(this);
        sheets = new Sheets(this);
        dialogs = new ReaderDialogs(this);
        readerImport = new ReaderImport(this);
        if (state != null) restoreState(state);
        Window window = getWindow();
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 28) {
            window.setNavigationBarDividerColor(Color.TRANSPARENT);
            window.setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false);
        shell = Ui.column(this);
        shell.setBackgroundColor(Ui.BG);
        content = new FrameLayout(this);
        shell.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        mini = buildMini();
        shell.addView(mini);
        nav = buildNav();
        shell.addView(nav);
        setContentView(shell);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                controller.setSystemBarsAppearance(0, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
            }
        }
        shell.setOnApplyWindowInsetsListener((view, insets) -> {
            int top, bottom, left, right;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                top = bars.top; bottom = bars.bottom; left = bars.left; right = bars.right;
            } else {
                top = insets.getSystemWindowInsetTop(); bottom = insets.getSystemWindowInsetBottom();
                left = insets.getSystemWindowInsetLeft(); right = insets.getSystemWindowInsetRight();
            }
            boolean first = !insetsApplied && top > 0;
            if (top != insetTop || bottom != insetBottom || left != insetLeft || right != insetRight) {
                insetTop = top; insetBottom = bottom; insetLeft = left; insetRight = right;
                shell.setPadding(left, 0, right, 0);
                applyChromeInsets();
                if (first) {
                    insetsApplied = true;
                    if (player != null) show(screen);
                }
            }
            return insets;
        });
        shell.requestApplyInsets();
        bindService(new Intent(this, Playback.class), connection, BIND_AUTO_CREATE);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 9);
        }
        if (state == null) readerImport.receive(getIntent());
    }

    final android.content.ServiceConnection connection = new android.content.ServiceConnection() {
        @Override public void onServiceConnected(android.content.ComponentName name, android.os.IBinder binder) {
            player = ((Playback.Binding) binder).get();
            if (player.library() != null) repository = new ReaderRepository(Reader.this, player.library());
            if (started) player.addListener(playerChanged);
            final long restoreId = sheets.restoreBookId();
            final boolean restoreSheet = restoreId >= 0 && repository != null && screen == SETTINGS_SHEET;
            if (restoreId >= 0 && !restoreSheet) sheets.clearRestoreBookId();
            pendingServiceRefresh = true;
            serviceVoicesReady = false;
            player.refreshVoices(() -> {
                serviceVoicesReady = true;
                refreshAfterServiceReady();
            });
            refreshTargetLanguage();
            ensureArtwork();
            if (restoreSheet) {
                repository.read("restoreSheetBook", lib -> lib.book(restoreId), book -> {
                    if (!alive()) return;
                    if (sheets.setRestoredSheetBook(restoreId, book) && screen == SETTINGS_SHEET)
                        show(SETTINGS_SHEET);
                }, failure -> {
                    if (!alive()) return;
                    if (sheets.setRestoredSheetBook(restoreId, null) && screen == SETTINGS_SHEET)
                        show(SETTINGS_SHEET);
                });
            } else {
                show(screen);
            }
            runPendingWithPlayer();
            readerImport.resumePaste();
            bindOperations(false);
            refreshAfterServiceReady();
        }
        @Override public void onServiceDisconnected(android.content.ComponentName name) { player = null; }
    };

    @Override protected void onStart() {
        super.onStart();
        started = true;
        if (player != null) player.addListener(playerChanged);
        if (player == null) {
            bindOperations(true);
            return;
        }
        if (screen == DOWNLOADS) {
            downloadsScreen.onStart();
        } else if (screen == PLAYER) {
            playerScreen.onStart();
        } else if (screen == READER) {
            readerScreen.onStart();
        } else if (screen == LIBRARY || screen == BOOK) {
            show(screen);
        } else if (screen == SETTINGS && !pendingServiceRefresh) {
            show(screen);
        }
        refreshAfterServiceReady();
        bindOperations(true);
    }

    @Override protected void onStop() {
        started = false;
        playerScreen.onStop();
        readerScreen.onStop();
        if (screen == BOOK) bookScreen.invalidate();
        downloadsScreen.onStop();
        if (player != null) player.removeListener(playerChanged);
        super.onStop();
    }

    void runPendingWithPlayer() {
        if (pendingWithPlayer.isEmpty()) return;
        List<Runnable> actions = new ArrayList<>(pendingWithPlayer);
        pendingWithPlayer.clear();
        for (Runnable action : actions) {
            if (player == null) {
                pendingWithPlayer.add(action);
                break;
            }
            action.run();
        }
    }

    /** Rebuilds Settings once the reconnected Playback service has restored its book and voices. */
    void refreshAfterServiceReady() {
        if (!alive() || !started || player == null || !pendingServiceRefresh) return;
        if (!serviceVoicesReady || player.loading()) return;
        pendingServiceRefresh = false;
        if (screen == SETTINGS) show(SETTINGS);
        else if (screen == SETTINGS_SHEET) {
            if (sheets.restoreBookId() < 0 || sheets.isRestoreBookLoaded()) show(SETTINGS_SHEET);
        }
    }

    /** Starts an operation that needs the bound playback service, queuing it until connected. */
    void runWhenConnected(Runnable action) {
        if (player != null) action.run();
        else pendingWithPlayer.add(action);
    }

    boolean alive() {
        return !isFinishing() && !isDestroyed();
    }

    /** Runs Reader background work on the single shared IO executor. */
    void io(Runnable work) {
        if (ioExecutor.isShutdown()) return;
        try {
            ioExecutor.execute(work);
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // The Activity is being torn down.
        }
    }

    /** Posts a background result to the UI, dropping it when the Activity is no longer alive. */
    void post(Runnable result) {
        post(this, result);
    }

    /** Alive-guarded UI post shared with helpers outside Reader (for example Models). */
    static void post(Activity activity, Runnable result) {
        if (activity == null || result == null) return;
        MAIN.post(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed()) result.run();
        });
    }

    interface OperationBody {
        Object run(BackgroundOperation op) throws Exception;
    }

    interface OperationSuccess {
        /** Runs on the host UI thread; returning true keeps a host-bound prompt pending. */
        boolean accept(Reader host, Object result, BackgroundOperation op);
    }

    static final class BackgroundOperation {
        final String title, message, cancelMessage;
        final boolean cancelable;
        final java.util.concurrent.atomic.AtomicBoolean cancelled =
                new java.util.concurrent.atomic.AtomicBoolean();
        final OperationBody body;
        final OperationSuccess onSuccess;
        final java.util.function.BiConsumer<Reader, Throwable> onError;
        volatile Object result;
        volatile Throwable failure;
        volatile boolean cancelledByUser;
        volatile int progressDone, progressTotal;
        volatile String progressText;
        volatile boolean awaitingConfirmation;
        boolean finished;
        Reader host;
        Ui.ProgressUi progressUi;
        boolean[] dialogSuppress;
        AlertDialog dialog;

        BackgroundOperation(String title, String message, boolean cancelable, String cancelMessage,
                            OperationBody body,
                            OperationSuccess onSuccess,
                            java.util.function.BiConsumer<Reader, Throwable> onError) {
            this.title = title;
            this.message = message;
            this.cancelable = cancelable;
            this.cancelMessage = cancelMessage;
            this.body = body;
            this.onSuccess = onSuccess;
            this.onError = onError;
        }
    }

    /**
     * Starts a user-visible mutation on the process-wide executor so it survives Activity
     * recreation. Progress and results follow the currently attached alive Activity.
     */
    void runOperation(String title, String message, boolean cancelable, String cancelMessage,
                              OperationBody body,
                              OperationSuccess onSuccess,
                              java.util.function.BiConsumer<Reader, Throwable> onError) {
        BackgroundOperation op = new BackgroundOperation(title, message, cancelable, cancelMessage,
                body, onSuccess, onError);
        op.host = this;
        OPERATIONS.add(op);
        showOperationProgress(op);
        OPERATION_EXECUTOR.execute(() -> {
            Object result = null;
            Throwable failure = null;
            boolean cancelled = false;
            try {
                result = body.run(op);
            } catch (java.util.concurrent.CancellationException e) {
                cancelled = true;
            } catch (Exception e) {
                failure = e;
            }
            op.result = result;
            op.failure = failure;
            op.cancelledByUser = cancelled;
            MAIN.post(() -> completeOperation(op));
        });
    }

    void showOperationProgress(BackgroundOperation op) {
        if (!alive() || player == null || op.dialog != null) return;
        op.host = this;
        boolean canCancel = op.cancelable && !op.cancelled.get();
        String message = op.cancelable && op.cancelled.get() ? tr(R.string.reader_cancelling)
                : (op.progressText != null ? op.progressText : op.message);
        Ui.ProgressUi ui = Ui.progressUi(this, op.title, message, canCancel ? tr(R.string.cancel) : null,
                canCancel ? () -> {
                    op.cancelled.set(true);
                    dismissOperationProgress(op);
                } : null);
        op.dialog = ui.dialog;
        op.progressUi = ui;
        progressDialogs.add(ui.dialog);
        if (op.progressTotal > 0) ui.setProgress(op.progressDone, op.progressTotal, message);
    }

    void dismissOperationProgress(BackgroundOperation op) {
        if (op.dialogSuppress != null) op.dialogSuppress[0] = true;
        AlertDialog dialog = op.dialog;
        op.dialog = null;
        op.progressUi = null;
        if (dialog != null) dismissProgress(dialog);
    }

    static void completeOperation(BackgroundOperation op) {
        op.finished = true;
        Reader host = op.host;
        if (host != null && !host.alive()) {
            host.dismissOperationProgress(op);
            op.host = null;
            host = null;
        }
        if (host == null) return;
        if (!host.started) return;
        if (host.player == null) return;
        if (op.awaitingConfirmation) {
            if (op.dialog != null) return;
        } else {
            host.dismissOperationProgress(op);
        }
        boolean keep = host.applyOperationResult(op);
        if (keep) {
            op.awaitingConfirmation = true;
        } else {
            op.awaitingConfirmation = false;
            OPERATIONS.remove(op);
        }
    }

    static void detachOperations(Reader activity) {
        for (BackgroundOperation op : new ArrayList<>(OPERATIONS)) {
            if (op.host != activity) continue;
            activity.dismissOperationProgress(op);
            op.host = null;
        }
    }

    void bindOperations(boolean claim) {
        if (!alive() || !started) return;
        for (BackgroundOperation op : new ArrayList<>(OPERATIONS)) {
            if (claim) {
                if (op.host != this) {
                    if (op.host != null) op.host.dismissOperationProgress(op);
                    op.host = this;
                }
            } else if (op.host == null || !op.host.alive()) {
                op.host = this;
            } else if (op.host != this) {
                continue;
            }
            if (player == null) continue;
            if (op.finished) completeOperation(op);
            else if (op.dialog == null) showOperationProgress(op);
        }
    }

    boolean applyOperationResult(BackgroundOperation op) {
        if (op.cancelledByUser) {
            if (op.cancelMessage != null) Ui.toast(this, op.cancelMessage);
            return false;
        } else if (op.failure != null) {
            if (op.onError != null) op.onError.accept(this, op.failure);
            else Ui.toast(this, errorText(op.failure));
            return false;
        } else if (op.onSuccess != null) {
            return op.onSuccess.accept(this, op.result, op);
        }
        return false;
    }

    static void setOperationProgress(BackgroundOperation op, long done, long total, String text) {
        int value = total <= 0 ? 0 : (int) Math.max(0, Math.min(1000, Math.round(done * 1000.0 / total)));
        int max = total <= 0 ? 0 : 1000;
        op.progressDone = value;
        op.progressTotal = max;
        op.progressText = text;
        MAIN.post(() -> {
            if (op.progressUi != null) op.progressUi.setProgress(value, max, text);
        });
    }

    static void postOperationProgress(BackgroundOperation op, java.util.function.Consumer<Reader> action) {
        MAIN.post(() -> {
            Reader host = op.host;
            if (host != null && host.alive()) action.accept(host);
        });
    }

    static void installModel(Activity activity, Playback player, ModelStore.Pack pack) {
        if (!(activity instanceof Reader)) return;
        Reader reader = (Reader) activity;
        if (pack == null || player == null || player.models() == null || reader.playback() == null) return;
        reader.startModelInstall(pack);
    }

    static void inspectModelUrl(Activity activity, Playback player, String url) {
        if (!(activity instanceof Reader)) return;
        Reader reader = (Reader) activity;
        if (url == null || player == null || player.models() == null || reader.playback() == null) return;
        reader.startModelInspectUrl(url);
    }

    static void inspectModelZip(Activity activity, Playback player, Uri uri) {
        if (!(activity instanceof Reader)) return;
        Reader reader = (Reader) activity;
        if (uri == null || player == null || player.models() == null || reader.playback() == null) return;
        reader.startModelInspectZip(uri);
    }

    void startModelInspectUrl(final String url) {
        if (player == null || player.models() == null) return;
        final ModelStore models = player.models();
        runOperation(tr(R.string.reader_checking_model), tr(R.string.reader_reading_model_link), false, null,
                op -> models.inspectUrl(url),
                (activity, result, op) -> showModelConfirm(activity, op, (ModelStore.Pack) result, models),
                (activity, error) -> Ui.toast(activity, ErrorCodes.message(error)));
    }

    void startModelInspectZip(final Uri uri) {
        if (player == null || player.models() == null) return;
        final ModelStore models = player.models();
        runOperation(tr(R.string.reader_checking_model_pack), tr(R.string.reader_reading_zip), false, null,
                op -> models.inspectZip(uri),
                (activity, result, op) -> showModelConfirm(activity, op, (ModelStore.Pack) result, models),
                (activity, error) -> Models.showError(activity, tr(R.string.reader_cannot_import_zip),
                        ErrorCodes.message(error)));
    }

    static boolean showModelConfirm(Reader activity, BackgroundOperation op, ModelStore.Pack pack,
                                            ModelStore models) {
        boolean[] suppress = new boolean[1];
        AlertDialog dialog = Models.confirmPack(activity, pack, suppress,
                () -> activity.confirmModelInspection(op, pack),
                () -> activity.cancelModelInspection(op, pack, models));
        op.dialogSuppress = suppress;
        op.dialog = dialog;
        return true;
    }

    void confirmModelInspection(BackgroundOperation op, ModelStore.Pack pack) {
        op.awaitingConfirmation = false;
        op.dialogSuppress = null;
        op.dialog = null;
        OPERATIONS.remove(op);
        startModelInstall(pack);
    }

    void cancelModelInspection(BackgroundOperation op, ModelStore.Pack pack, ModelStore models) {
        op.awaitingConfirmation = false;
        op.dialogSuppress = null;
        op.dialog = null;
        OPERATIONS.remove(op);
        models.discard(pack);
    }

    void startModelInstall(final ModelStore.Pack pack) {
        if (player == null || player.models() == null || pack == null) return;
        final Playback bound = player;
        final ModelStore models = bound.models();
        runOperation(tr(R.string.reader_installing, pack.name), tr(R.string.reader_starting), true, tr(R.string.reader_install_cancelled),
                op -> {
                    try {
                        models.install(pack, (done, total) -> setOperationProgress(op, done, total,
                                Models.size(done) + " / " + Models.size(total)), op.cancelled::get);
                    } catch (ModelStore.Cancelled e) {
                        throw new java.util.concurrent.CancellationException();
                    }
                    bound.refreshVoices();
                    return null;
                },
                (activity, result, op) -> {
                    Playback updated = activity.playback();
                    if (updated != null) updated.update();
                    activity.refreshSheet();
                    return false;
                },
                (activity, error) -> Models.showError(activity, tr(R.string.reader_cannot_install, pack.name),
                        ErrorCodes.message(error)));
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        readerScreen.onSaveInstanceState(out);
        sheets.saveState(out);
        readerImport.saveState(out);
        out.putInt("screen", screen);
        out.putLong("screenBook", screenBook);
        out.putInt("bookOrigin", bookOrigin);
        out.putInt("playerOrigin", playerOrigin);
        out.putInt("readerOrigin", readerOrigin);
        out.putInt("downloadsFilter", downloadsScreen.filter());
        out.putLong("pendingMusicBook", pendingMusicBook);
    }

    void restoreState(Bundle state) {
        readerScreen.restoreState(state);
        sheets.restoreState(state);
        readerImport.restoreState(state);
        screen = state.getInt("screen", LIBRARY);
        screenBook = state.getLong("screenBook", 0);
        bookOrigin = state.getInt("bookOrigin", LIBRARY);
        playerOrigin = state.getInt("playerOrigin", READER);
        readerOrigin = state.getInt("readerOrigin", BOOK);
        downloadsScreen.setFilter(state.getInt("downloadsFilter", DOWNLOAD_FILTER_ALL));
        pendingMusicBook = state.getLong("pendingMusicBook", -1);
    }

    AlertDialog showProgress(String title, String message) {
        if (!alive()) return null;
        AlertDialog dialog = Ui.progress(this, title, message);
        progressDialogs.add(dialog);
        return dialog;
    }

    AlertDialog showProgress(String title, String message, String cancelLabel, Runnable onCancel) {
        if (!alive()) return null;
        final AlertDialog[] ref = new AlertDialog[1];
        ref[0] = Ui.progress(this, title, message, cancelLabel, () -> {
            if (onCancel != null) onCancel.run();
            dismissProgress(ref[0]);
        });
        progressDialogs.add(ref[0]);
        return ref[0];
    }

    void dismissProgress(AlertDialog dialog) {
        if (dialog == null) return;
        progressDialogs.remove(dialog);
        try {
            if (dialog.isShowing()) dialog.dismiss();
        } catch (IllegalArgumentException ignored) {
            // The activity window may already be gone.
        }
    }

    Library library() { return player == null ? null : player.library(); }

    Playback playback() { return player; }

    ReaderRepository repository() { return repository; }

    String errorText(Throwable error) {
        String code = ErrorCodes.code(error);
        return code + " · " + ErrorCodes.message(code);
    }

    void onPlayerChanged() {
        if (!alive()) return;
        updateMini();
        refreshAfterServiceReady();
        Playback changedPlayback = player;
        long currentBookId = changedPlayback == null || changedPlayback.book() == null ? -1 : changedPlayback.book().id;
        if (currentBookId != targetLangBookId) {
            targetLangBookId = currentBookId;
            refreshTargetLanguage();
        }
        if (screen == READER) {
            readerScreen.onPlayerChanged();
            return;
        }
        if (screen == PLAYER) {
            playerScreen.onPlayerChanged();
        } else if (screen == LIBRARY && player != null && player.library() != null) {
            libraryScreen.onPlayerChanged();
        }
        if (pendingPlay && player != null && player.book() != null && !player.loading()) {
            pendingPlay = false;
            player.play();
        }
    }

    void ensureArtwork() {
        if (player == null || player.library() == null) return;
        final Playback bound = player;
        final Library lib = bound.library();
        final android.content.Context app = getApplicationContext();
        if (artworkExecutor.isShutdown()) return;
        try {
            artworkExecutor.execute(() -> {
                boolean changed = false;
                java.util.List<Library.BookRow> all = lib.books();
                for (Library.BookRow book : all) {
                    File existing = Artwork.cover(app, book);
                    if (existing != null && existing.length() > 1024) {
                        android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
                        bounds.inJustDecodeBounds = true;
                        android.graphics.BitmapFactory.decodeFile(existing.getAbsolutePath(), bounds);
                        if (bounds.outWidth > 0) {
                            continue;
                        }
                    }
                    if (!artworkAttempted.add(book.id)) continue;
                    try {
                        if (Artwork.fetch(app, lib, book)) changed = true;
                    } catch (Exception ignored) {
                        // Offline or the source removed the image: the generated fallback remains.
                    }
                }
                if (changed) post(() -> {
                    if (screen == LIBRARY) show(LIBRARY);
                    else if (screen == BOOK && player != null && player.book() != null) show(BOOK);
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // Activity is being torn down.
        }
    }

    // ------------------------------------------------------------------- navigation

    void show(int target) {
        if (player == null) return;
        if (screen == DOWNLOADS) downloadsScreen.stopTicker();
        if (screen == PLAYER) playerScreen.stopTicker();
        if (screen == LIBRARY && target != LIBRARY) libraryScreen.stop();
        if (screen == BOOK && target != BOOK) bookScreen.invalidate();
        if (screen == DOWNLOADS && target != DOWNLOADS) downloadsScreen.invalidate();
        readerScreen.beforeShow(target);
        // Back returns to where each screen was opened from, not a fixed parent.
        boolean fromTop = screen == LIBRARY || screen == DOWNLOADS || screen == BOOK;
        if (target == READER && fromTop) readerOrigin = screen;
        else if (target == PLAYER && (fromTop || screen == READER)) playerOrigin = screen;
        else if (target == BOOK && (screen == LIBRARY || screen == DOWNLOADS)) bookOrigin = screen;
        screen = target;
        applySystemBarAppearance(false);
        shell.setBackgroundColor(Ui.BG);
        content.removeAllViews();
        switch (target) {
            case LIBRARY: libraryScreen.build(); break;
            case DOWNLOADS: downloadsScreen.buildDownloads(); break;
            case SETTINGS: settingsScreen.build(); break;
            case BOOK: bookScreen.buildBook(); break;
            case READER: readerScreen.buildReader(); readerScreen.updateReader(); break;
            case PLAYER: playerScreen.buildPlayer(); playerScreen.updatePlayer(); break;
            case SETTINGS_SHEET: sheets.build(); break;
            default: libraryScreen.build();
        }
        updateNav();
        updateMini();
        updateChrome();
        if (target == DOWNLOADS) downloadsScreen.startTicker();
        else if (target == PLAYER) playerScreen.startTicker();
    }

    void updateChrome() {
        if (mini == null || nav == null) return;
        boolean miniScreen = screen == LIBRARY || screen == DOWNLOADS;
        mini.setVisibility(!miniScreen || player == null || player.book() == null ? View.GONE : View.VISIBLE);
        nav.setVisibility(screen == LIBRARY || screen == DOWNLOADS || screen == SETTINGS ? View.VISIBLE : View.GONE);
        applyChromeInsets();
    }

    /** Height of the visible bottom chrome (nav, mini player, reader dock), so snackbars sit above it. */
    int snackbarBottom() {
        View root = getWindow().getDecorView();
        int top = root.getHeight();
        int[] at = new int[2];
        for (View view : new View[]{nav, mini, readerScreen.dock(), pageDock}) {
            if (view == null || !view.isShown() || view.getHeight() == 0) continue;
            view.getLocationInWindow(at);
            top = Math.min(top, at[1]);
        }
        return Math.max(root.getHeight() - top, insetBottom);
    }

    /** Width left for screens once side system bars are excluded. */
    int contentWidth() {
        return getResources().getDisplayMetrics().widthPixels - insetLeft - insetRight;
    }

    void applyChromeInsets() {
        if (mini == null || nav == null) return;
        mini.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14),
                nav.getVisibility() == View.VISIBLE ? Ui.dp(this, 8) : Math.max(Ui.dp(this, 8), insetBottom + Ui.dp(this, 8)));
        nav.setPadding(Ui.dp(this, 14), Ui.dp(this, 5), Ui.dp(this, 14),
                Math.max(Ui.dp(this, 8), insetBottom + Ui.dp(this, 6)));
        if (screen == READER) readerScreen.applyReaderInsets();
    }

    void updateNav() {
        if (nav == null) return;
        for (int i = 0; i < nav.getChildCount(); i++) {
            View child = nav.getChildAt(i);
            if (!(child instanceof LinearLayout)) continue;
            LinearLayout item = (LinearLayout) child;
            boolean active = (screen == LIBRARY && i == 0) || (screen == DOWNLOADS && i == 1)
                    || ((screen == SETTINGS || screen == SETTINGS_SHEET) && i == 2);
            int color = active ? Ui.PEACH : Ui.MUTED;
            item.setSelected(active);
            for (int c = 0; c < item.getChildCount(); c++) {
                View label = item.getChildAt(c);
                if (label instanceof TextView) ((TextView) label).setTextColor(color);
                if (label instanceof ImageView) ((ImageView) label).setColorFilter(color);
            }
        }
    }

    LinearLayout buildNav() {
        LinearLayout bar = Ui.row(this);
        bar.setBackgroundColor(0xff18181b);
        bar.setGravity(Gravity.CENTER);
        bar.addView(navItem(tr(R.string.library), R.drawable.library, () -> show(LIBRARY)), weight());
        bar.addView(navItem(tr(R.string.downloads), R.drawable.download, () -> show(DOWNLOADS)), weight());
        bar.addView(navItem(tr(R.string.settings), R.drawable.tune, () -> show(SETTINGS)), weight());
        return bar;
    }

    LinearLayout navItem(String label, int icon, Runnable click) {
        LinearLayout item = Ui.column(this);
        item.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.CENTER_VERTICAL);
        item.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6));
        item.setMinimumHeight(Ui.dp(this, 54));
        item.setMinimumWidth(Ui.dp(this, 48));
        ImageView image = new ImageView(this);
        image.setImageResource(icon);
        image.setColorFilter(Ui.MUTED);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        item.addView(image, new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22)));
        TextView text = Ui.text(this, label, 12, Ui.MUTED);
        text.setTypeface(Ui.sans(this, 650));
        text.setGravity(Gravity.CENTER);
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setPadding(0, Ui.dp(this, 4), 0, 0);
        item.addView(text, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        item.setContentDescription(label);
        item.setBackground(Ui.ripple(this, Color.TRANSPARENT, 16));
        item.setOnClickListener(v -> click.run());
        return item;
    }

    LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
    }

    LinearLayout buildMini() {
        LinearLayout host = Ui.column(this);
        host.setBackgroundColor(Ui.BG);
        host.setVisibility(View.GONE);
        FrameLayout card = new FrameLayout(this);
        card.setBackground(Ui.background(this, Ui.MINI, 18));
        card.setClipToOutline(true);
        LinearLayout row = Ui.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 14), Ui.dp(this, 7), Ui.dp(this, 9), Ui.dp(this, 7));
        miniCoverHost = new FrameLayout(this);
        ImageView sound = new ImageView(this);
        sound.setImageResource(R.drawable.waveform);
        sound.setColorFilter(Ui.PEACH);
        sound.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        miniCoverHost.addView(sound, new FrameLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 22),
                Gravity.CENTER));
        row.addView(miniCoverHost, new LinearLayout.LayoutParams(Ui.dp(this, 30), Ui.dp(this, 30)));
        LinearLayout info = Ui.column(this);
        info.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 8), 0);
        miniTitle = Ui.text(this, "", 13.5f, Ui.TEXT);
        miniTitle.setTypeface(Ui.sans(this, 700));
        miniTitle.setSingleLine(true);
        miniTitle.setEllipsize(TextUtils.TruncateAt.END);
        miniSub = Ui.text(this, "", 12, Ui.MUTED);
        miniSub.setSingleLine(true);
        miniSub.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(miniTitle);
        info.addView(miniSub, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        miniPlay = Ui.circleIcon(this, R.drawable.play, tr(R.string.play), Ui.PEACH_INK, Ui.PEACH, 48, v -> {
            if (player != null) player.toggle();
        });
        row.addView(miniPlay);
        card.addView(row, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        miniMeter = Ui.meter(this, 3);
        miniMeter.colors(Color.TRANSPARENT, Ui.PEACH);
        FrameLayout.LayoutParams meterParams = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 3));
        meterParams.gravity = Gravity.BOTTOM;
        card.addView(miniMeter, meterParams);
        card.setOnClickListener(v -> show(PLAYER));
        host.addView(card, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return host;
    }

    void updateMini() {
        if (mini == null) return;
        if (player == null || player.book() == null) {
            mini.setVisibility(View.GONE);
            return;
        }
        updateChrome();
        Library.BookRow fresh = player.book();
        String titleText;
        if (player.chapter() == null) {
            titleText = ReaderFormat.shortBookTitle(fresh);
        } else {
            String chapter = ReaderFormat.chapterShort(player.chapterTitle());
            titleText = chapter.isEmpty() ? ReaderFormat.shortBookTitle(fresh) : chapter;
        }
        miniTitle.setText(titleText);
        String narrator = player.voiceId() == null || player.voiceId().isEmpty() ? ""
                : player.voiceName(player.voiceId());
        if (narrator == null || narrator.trim().isEmpty()) {
            narrator = fresh.author == null ? "" : fresh.author.trim();
        }
        if (narrator == null || narrator.trim().isEmpty()) narrator = ReaderFormat.shortBookTitle(fresh);
        long position = player.chapter() == null ? 0 : player.chapterPositionMs();
        long total = player.chapter() == null ? 0 : player.chapterDurationMs();
        miniSub.setText(narrator + " · " + Ui.time(position) + " / " + Ui.time(total));
        boolean active = player.playing() && !player.paused();
        miniPlay.setImageResource(active ? R.drawable.pause : R.drawable.play);
        miniPlay.setContentDescription(active ? tr(R.string.pause) : tr(R.string.play));
        miniMeter.setFraction(player.chapterProgress());
    }

    // --------------------------------------------------------------------- library

    /**
     * Saved position on a chapter's timeline. The chapter loaded in the player reports its live clock
     * (it times the current passage by the narrated sentences), so every screen shows the same time.
     */

    static String chapterDisplay(String chapter) {
        return ReaderFormat.chapterDisplay(chapter);
    }

    // ------------------------------------------------------------------------ book

    // ---------------------------------------------------------------------- reader

    /** Explains why a translated mode shows the original, and offers to translate without playing. */

    /** True when another chapter is stored, or the web source can import one. */

    /** Darker peach that keeps the play button and progress fill readable on the light reader themes. */

    /**
     * Schedules one follow pass after the list has finished laying out the current adapter data.
     * Every request bumps the token so stale layout callbacks and scroll animations cannot move
     * the list after a newer target, a manual drag or leaving the reader.
     */

    /** Visible reading band inside the list, kept clear of padding and the controls around it. */

    /**
     * Bounds of the followed sentence inside one rendered passage item, including every line of
     * a multi-line sentence. Coordinates are relative to the passage item's top.
     */

    /**
     * Makes an offscreen passage measurable without scrolling to it first, then selects it with
     * the exact offset that places the followed (translated) sentence inside the reading band.
     * This avoids ListView's intermediate passage-top jump and any layout callback race.
     */

    /** Short bounded programmatic scroll; cancellable by touch, new targets and leaving reader. */

    void refreshScreen() {
        if (screen == READER) show(READER);
        else if (screen == PLAYER) show(PLAYER);
        else if (screen == SETTINGS) show(SETTINGS);
        else if (screen == SETTINGS_SHEET) show(SETTINGS_SHEET);
    }

    // ---------------------------------------------------------------------- player

    String targetLabel() {
        return ReaderFormat.targetLanguageLabel(currentTargetLang);
    }

    String sleepLabel() {
        return playerScreen.sleepLabel();
    }

    void refreshTargetLanguage() {
        final Playback pb = player;
        if (pb == null || pb.book() == null || repository == null) return;
        final long bookId = pb.book().id;
        final long chapterId = pb.chapter() == null ? -1 : pb.chapter().id;
        repository.targetLanguage(bookId, language -> {
            if (!alive()) return;
            currentTargetLang = language == null ? Language.VI : language;
            if (screen == PLAYER) playerScreen.updatePlayer();
            else if (screen == READER) readerScreen.updateReader();
        });
    }

    // ------------------------------------------------------------------- sound mix

    // ------------------------------------------------------------------- downloads

    /** Frees a book's audio, or its translations plus the audio made from them; text stays. */

    // -------------------------------------------------------------------- settings

    // ------------------------------------------------------------------ sheets

    /** Moves the page's title bar out of the scroll so it stays put while the page scrolls. */

    static final String SHEET_HEADER = "sheet-header";

    /** {@code info} puts an ⓘ button in the header that opens the page's longer explanation. */

    /** Larger peach heading that separates the major groups inside a nested settings page. */

    /** One-line switch row with the peach switch and a comfortable 56dp touch target. */

    /** Two-column choice grid with 48dp targets. */

    /** WAV bytes per second for the narrator in use: Turbo renders at 48 kHz, Nano at 24 kHz. */

    /** Model pack part of a voice ID ({@code pack/preset}). */

    // ----------------------------------------------------------------- languages

    // ------------------------------------------------------------------- profile

    // --------------------------------------------------------------- dictionary

    /** Add/edit form for one pronunciation entry, in a sheet over the list. */

    // ------------------------------------------------------------------ narrator

    // ---------------------------------------------------------------- appearance

    /** Font, spacing and theme over the open page, so each change is seen on the real text. */

    /** A− / size / A+ row; saves the reading font and resizes {@code preview} when given. */

    // ---------------------------------------------------------------- api/budget

    // ---------------------------------------------------------------- glossary

    // --------------------------------------------------------------- downloads

    // -------------------------------------------------------------------- models

    /** Per-model actions: details, update when the catalog has a newer version, remove. */

    // -------------------------------------------------------------- book settings

    // ------------------------------------------------------------------ reader menu

    /** Long-press menu for one passage; every action targets the pressed passage, not the playhead. */

    /** Bookmark on the passage being read, if any; the header icon toggles it. */

    /** Text at a bookmark: the marked sentence in the open chapter, else the start of its passage. */

    // -------------------------------------------------------------------- importing

    private interface ImportTask {
        Importer.Result run(Library lib, BackgroundOperation op) throws Exception;
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        readerImport.receive(intent);
    }

    // ---------------------------------------------------------------------- pickers

    void persist(Uri uri) {
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // Some providers do not offer persistable grants.
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null) return;
        if (request == REQUEST_MODEL_ZIP && data.getData() != null) {
            final Uri uri = data.getData();
            runWhenConnected(() -> Models.installZip(this, uri, player));
            return;
        }
        if (request == REQUEST_MUSIC) {
            List<Uri> uris = new ArrayList<>();
            ClipData clip = data.getClipData();
            if (clip != null) for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
            else if (data.getData() != null) uris.add(data.getData());
            if (!uris.isEmpty()) runWhenConnected(() -> addMusicUris(uris));
            return;
        }
        if (request == REQUEST_BOOK_MUSIC) {
            List<Uri> uris = new ArrayList<>();
            ClipData clip = data.getClipData();
            if (clip != null) for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
            else if (data.getData() != null) uris.add(data.getData());
            final long bookId = pendingMusicBook;
            pendingMusicBook = -1;
            if (!uris.isEmpty() && bookId >= 0) runWhenConnected(() -> addBookMusicUris(bookId, uris));
            return;
        }
        Uri uri = data.getData();
        if (uri == null) return;
        if (request == REQUEST_EXPORT) runWhenConnected(() -> runTransfer(true, uri));
        else if (request == REQUEST_IMPORT) runWhenConnected(() -> runTransfer(false, uri));
        else if (request == REQUEST_FILE) {
            readerImport.importFile(uri);
        }
    }

    // --------------------------------------------------------------------- immersive

    void applySystemBarAppearance(boolean light) {
        if (Build.VERSION.SDK_INT < 30) return;
        WindowInsetsController controller = getWindow().getInsetsController();
        if (controller == null) return;
        int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        controller.setSystemBarsAppearance(light ? mask : 0, mask);
    }

    void applyImmersive(boolean value) {
        immersive = value;
        WindowInsetsController controller = Build.VERSION.SDK_INT >= 30 ? getWindow().getInsetsController() : null;
        if (controller != null) {
            if (value) {
                controller.hide(WindowInsets.Type.systemBars());
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            } else {
                controller.show(WindowInsets.Type.systemBars());
            }
        }
        updateChrome();
    }

    // ------------------------------------------------------------------------- misc

    @Override public void onBackPressed() {
        if (screen == READER && readerScreen.chromeHidden()) { readerScreen.toggleReaderChrome(); return; }
        if (immersive) { applyImmersive(false); return; }
        if (screen == READER) show(readerOrigin);
        else if (screen == PLAYER) show(playerOrigin);
        else if (screen == BOOK) show(bookOrigin);
        else if (screen == SETTINGS_SHEET) sheetBack();
        else if (screen == DOWNLOADS || screen == SETTINGS) show(LIBRARY);
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        bookScreen.invalidate();
        downloadsScreen.invalidate();
        handler.removeCallbacksAndMessages(null);
        detachOperations(this);
        for (AlertDialog dialog : new ArrayList<>(progressDialogs)) dismissProgress(dialog);
        progressDialogs.clear();
        sheets.onDestroy();
        if (player != null) player.removeListener(playerChanged);
        ioExecutor.shutdown();
        artworkExecutor.shutdownNow();
        try {
            unbindService(connection);
        } catch (IllegalArgumentException ignored) {
            // Not bound.
        }
        super.onDestroy();
    }

    void read(long bookId, long chapterId) { bookScreen.read(bookId, chapterId); }
    void listenTo(long bookId, long chapterId) { bookScreen.listenTo(bookId, chapterId); }
    void deleteBook(Library.BookRow book) { bookScreen.deleteBook(book); }
    void fetchNext(Library.BookRow book) { bookScreen.fetchNext(book); }

    void openReadAlong() { readerScreen.openReadAlong(); }
    void updatePlayer() { playerScreen.updatePlayer(); }
    void addAutoRetrySetting(LinearLayout page) { settingsScreen.addAutoRetrySetting(page); }
    void openSheet(String id, int returnTo) { sheets.openSheet(id, returnTo); }
    void openBookSheet(String id, Library.BookRow book, int returnTo) { sheets.openBookSheet(id, book, returnTo); }
    void sheetBack() { sheets.sheetBack(); }
    void chapterList() { dialogs.chapterList(); }
    void speedDialog() { dialogs.speedDialog(); }
    void sleepDialog() { dialogs.sleepDialog(); }
    void bookmarksDialog(Library.BookRow book) { dialogs.bookmarksDialog(book); }
    void bookmarksForBook() { dialogs.bookmarksForBook(); }
    void importMenu() { readerImport.importMenu(); }
    void exportArchive() { readerImport.exportArchive(); }
    void importArchive() { readerImport.importArchive(); }
    void runTransfer(boolean export, Uri uri) { readerImport.runTransfer(export, uri); }
    int sheetReturnValue() { return sheets.returnTo(); }
    void setDownloadBook(long bookId) { sheets.setDownloadBook(bookId); }
    void refreshSheet() { sheets.refreshSheet(); }
    void settingsSpeedSheet() { sheets.settingsSpeedSheet(); }
    void showSoundMix() { sheets.showSoundMix(); }
    String downloadSummary() { return sheets.downloadSummary(); }
    void aboutDialog() { sheets.aboutDialog(); }
    void licensesDialog() { sheets.licensesDialog(); }
    void typographySheet() { sheets.typographySheet(); }
    void addMusicUris(List<Uri> uris) { sheets.addMusicUris(uris); }
    void addBookMusicUris(long bookId, List<Uri> uris) { sheets.addBookMusicUris(bookId, uris); }

    void addAutoFollowSetting(LinearLayout page) { settingsScreen.addAutoFollowSetting(page); }
    void newDownload(Long preselect) { downloadsScreen.newDownload(preselect); }

    void storageSheet(long used, long total, long free) {
        downloadsScreen.storageSheet(used, total, free);
    }

    void readerMenu() { readerScreen.readerMenu(); }
    void modeDialog() { readerScreen.modeDialog(); }
    void addBookmark(int passage, int sentence, boolean withNote) { readerScreen.addBookmark(passage, sentence, withNote); }
    void toggleBookmark() { readerScreen.toggleBookmark(); }
    Library.Bookmark currentBookmark() { return readerScreen.currentBookmark(); }
    void restoreBookmark(Library.Bookmark bookmark) { readerScreen.restoreBookmark(bookmark); }
    void updateBookmarkIcon() { readerScreen.updateBookmarkIcon(); }
    void copyPassage(int passage) { readerScreen.copyPassage(passage); }
    void passageMenu(int passage, int sentence) { readerScreen.passageMenu(passage, sentence); }
    String sentenceText(int passage, int sentence) { return readerScreen.sentenceText(passage, sentence); }
    void editTranslation(int passage) { readerScreen.editTranslation(passage); }
    void invalidateReaderContent() { readerScreen.invalidateReaderContent(); }
    float readingSize() { return readerScreen.readingSize(); }
    float lineSpacing() { return readerScreen.lineSpacing(); }

    // Temporary delegates while screens are extracted.

}
