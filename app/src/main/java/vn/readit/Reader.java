package vn.readit;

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
    boolean pasteDraftOpen;
    String pasteDraftTitle = "", pasteDraftText = "";
    final List<AlertDialog> progressDialogs = new ArrayList<>();
    final List<Runnable> pendingWithPlayer = new ArrayList<>();
    final ExecutorService ioExecutor = Executors.newSingleThreadExecutor(
            runnable -> new Thread(runnable, "readit-io"));

    // Reader
    int readerOrigin = BOOK, playerOrigin = READER, bookOrigin = LIBRARY;
    /** Docked bottom bar of the open page (settings actions, player dock), kept clear by snackbars. */
    View pageDock;
    /** Progress row of the library's "Đọc tiếp" card and the chapter it shows. */
    /** True while the highlighted sentence is followed automatically. */
    /** Invalidates pending follow layout callbacks when the target or follow state changes. */
    /** Invalidates frames of the current bounded follow scroll animation. */
    long sampleCacheBook = -1, sampleCacheChapter = -1;
    String sampleCacheText = "";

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
        if (state == null) receive(getIntent());
    }

    final android.content.ServiceConnection connection = new android.content.ServiceConnection() {
        @Override public void onServiceConnected(android.content.ComponentName name, android.os.IBinder binder) {
            player = ((Playback.Binding) binder).get();
            if (player.library() != null) repository = new ReaderRepository(Reader.this, player.library());
            if (started) player.addListener(playerChanged);
            if (sheets.restoreBookId() >= 0 && repository != null) {
                final long restoreId = sheets.restoreBookId();
                sheets.clearRestoreBookId();
                repository.read("restoreSheetBook", lib -> lib.book(restoreId), book -> {
                    if (alive() && book != null) sheets.setSheetBook(book);
                });
            }
            player.refreshVoices();
            refreshTargetLanguage();
            show(screen);
            ensureArtwork();
            runPendingWithPlayer();
            if (pasteDraftOpen) {
                String title = pasteDraftTitle;
                String text = pasteDraftText;
                pasteDraftOpen = false;
                pasteDraftTitle = "";
                pasteDraftText = "";
                importPaste(title, text);
            }
            bindOperations(false);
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
        } else if (screen == LIBRARY || screen == BOOK || screen == SETTINGS) {
            show(screen);
        }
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
        String message = op.cancelable && op.cancelled.get() ? "Đang hủy…"
                : (op.progressText != null ? op.progressText : op.message);
        Ui.ProgressUi ui = Ui.progressUi(this, op.title, message, canCancel ? "Hủy" : null,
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
        if (pack == null || player == null || player.models() == null || reader.player == null) return;
        reader.startModelInstall(pack);
    }

    static void inspectModelUrl(Activity activity, Playback player, String url) {
        if (!(activity instanceof Reader)) return;
        Reader reader = (Reader) activity;
        if (url == null || player == null || player.models() == null || reader.player == null) return;
        reader.startModelInspectUrl(url);
    }

    static void inspectModelZip(Activity activity, Playback player, Uri uri) {
        if (!(activity instanceof Reader)) return;
        Reader reader = (Reader) activity;
        if (uri == null || player == null || player.models() == null || reader.player == null) return;
        reader.startModelInspectZip(uri);
    }

    void startModelInspectUrl(final String url) {
        if (player == null || player.models() == null) return;
        final ModelStore models = player.models();
        runOperation("Đang kiểm tra model", "Đang đọc liên kết model…", false, null,
                op -> models.inspectUrl(url),
                (activity, result, op) -> showModelConfirm(activity, op, (ModelStore.Pack) result, models),
                (activity, error) -> Ui.toast(activity, ErrorCodes.message(error)));
    }

    void startModelInspectZip(final Uri uri) {
        if (player == null || player.models() == null) return;
        final ModelStore models = player.models();
        runOperation("Đang kiểm tra gói model", "Đang đọc tệp ZIP…", false, null,
                op -> models.inspectZip(uri),
                (activity, result, op) -> showModelConfirm(activity, op, (ModelStore.Pack) result, models),
                (activity, error) -> Models.showError(activity, "Không thể nhập tệp ZIP",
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
        runOperation("Đang cài " + pack.name, "Đang bắt đầu…", true, "Đã hủy cài đặt.",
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
                    if (activity.player != null) activity.player.update();
                    activity.refreshSheet();
                    return false;
                },
                (activity, error) -> Models.showError(activity, "Không thể cài " + pack.name,
                        ErrorCodes.message(error)));
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        readerScreen.onSaveInstanceState(out);
        sheets.saveState(out);
        out.putInt("screen", screen);
        out.putLong("screenBook", screenBook);
        out.putInt("bookOrigin", bookOrigin);
        out.putInt("playerOrigin", playerOrigin);
        out.putInt("readerOrigin", readerOrigin);
        out.putInt("downloadsFilter", downloadsScreen.filter());
        out.putLong("pendingMusicBook", pendingMusicBook);
        out.putBoolean("pasteDraftOpen", pasteDraftOpen);
        out.putString("pasteDraftTitle", pasteDraftTitle);
        out.putString("pasteDraftText", pasteDraftText);
    }

    void restoreState(Bundle state) {
        readerScreen.restoreState(state);
        sheets.restoreState(state);
        screen = state.getInt("screen", LIBRARY);
        screenBook = state.getLong("screenBook", 0);
        bookOrigin = state.getInt("bookOrigin", LIBRARY);
        playerOrigin = state.getInt("playerOrigin", READER);
        readerOrigin = state.getInt("readerOrigin", BOOK);
        downloadsScreen.setFilter(state.getInt("downloadsFilter", DOWNLOAD_FILTER_ALL));
        pendingMusicBook = state.getLong("pendingMusicBook", -1);
        pasteDraftOpen = state.getBoolean("pasteDraftOpen", false);
        pasteDraftTitle = state.getString("pasteDraftTitle", "");
        pasteDraftText = state.getString("pasteDraftText", "");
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
        io(() -> {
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
        bar.addView(navItem("Thư viện", R.drawable.library, () -> show(LIBRARY)), weight());
        bar.addView(navItem("Tải xuống", R.drawable.download, () -> show(DOWNLOADS)), weight());
        bar.addView(navItem("Cài đặt", R.drawable.tune, () -> show(SETTINGS)), weight());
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
        miniPlay = Ui.circleIcon(this, R.drawable.play, "Phát", Ui.PEACH_INK, Ui.PEACH, 48, v -> {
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
        Library.BookRow fresh = player.library() == null ? player.book() : player.library().book(player.book().id);
        if (fresh == null) fresh = player.book();
        String titleText;
        if (player.chapter() == null) {
            titleText = shortBookTitle(fresh);
        } else {
            String chapter = chapterShort(player.chapterTitle());
            titleText = chapter.isEmpty() ? shortBookTitle(fresh) : chapter;
        }
        miniTitle.setText(titleText);
        String narrator = player.voiceId() == null || player.voiceId().isEmpty() ? ""
                : player.voiceName(player.voiceId());
        if (narrator == null || narrator.trim().isEmpty() || "No narrator".equals(narrator)) {
            narrator = fresh.author == null ? "" : fresh.author.trim();
        }
        if (narrator == null || narrator.trim().isEmpty()) narrator = shortBookTitle(fresh);
        long position = player.chapter() == null ? 0 : player.chapterPositionMs();
        long total = player.chapter() == null ? 0 : player.chapterDurationMs();
        if (total <= 0 && player.chapter() != null && player.library() != null) {
            total = Durations.chapter(player.library(), player.chapter());
        }
        miniSub.setText(narrator + " · " + Ui.time(position) + " / " + Ui.time(total));
        boolean active = player.playing() && !player.paused();
        miniPlay.setImageResource(active ? R.drawable.pause : R.drawable.play);
        miniPlay.setContentDescription(active ? "Tạm dừng" : "Phát");
        miniMeter.setFraction(player.chapterProgress());
    }

    // --------------------------------------------------------------------- library

    /**
     * Saved position on a chapter's timeline. The chapter loaded in the player reports its live clock
     * (it times the current passage by the narrated sentences), so every screen shows the same time.
     */
    long chapterPosition(Library lib, Library.ChapterRow chapter, Library.ResumeRow resume) {
        if (player.chapter() != null && player.chapter().id == chapter.id) return player.chapterPositionMs();
        return Durations.position(lib, chapter, resume);
    }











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


    void settingGroup(LinearLayout page, String label) {
        TextView header = Ui.text(this, label, 13, Ui.PEACH);
        header.setTypeface(Ui.sans(this, 700));
        header.setLetterSpacing(0.01f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = Ui.dp(this, 22);
        params.bottomMargin = Ui.dp(this, 4);
        page.addView(header, params);
    }

    void settingRow(LinearLayout page, int icon, String label, String value, View.OnClickListener click) {
        LinearLayout row = Ui.row(this);
        row.setMinimumHeight(Ui.dp(this, 56));
        row.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
        if (icon != 0) {
            ImageView image = new ImageView(this);
            image.setImageResource(icon);
            image.setColorFilter(Ui.PEACH);
            LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22));
            iconParams.rightMargin = Ui.dp(this, 12);
            row.addView(image, iconParams);
        }
        TextView name = Ui.text(this, label, 15, Ui.TEXT);
        name.setTypeface(Ui.sans(this, 560));
        name.setMaxLines(2);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (value != null && !value.isEmpty()) {
            TextView val = Ui.text(this, value, 12.5f, Ui.MUTED);
            val.setGravity(Gravity.END);
            val.setMaxLines(2);
            val.setEllipsize(TextUtils.TruncateAt.END);
            val.setMaxWidth(Ui.dp(this, 124));
            LinearLayout.LayoutParams valueParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            valueParams.leftMargin = Ui.dp(this, 10);
            row.addView(val, valueParams);
        }
        ImageView chevron = new ImageView(this);
        chevron.setImageResource(R.drawable.chevron_right);
        chevron.setColorFilter(Ui.MUTED);
        LinearLayout.LayoutParams chevronParams = new LinearLayout.LayoutParams(Ui.dp(this, 16), Ui.dp(this, 16));
        chevronParams.leftMargin = Ui.dp(this, 6);
        row.addView(chevron, chevronParams);
        row.setBackground(Ui.ripple(this, Color.TRANSPARENT, 12));
        row.setOnClickListener(click);
        page.addView(row);
        addDivider(page);
    }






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





    void bookmarksForBook() {
        if (player == null) return;
        List<Library.BookRow> books = player.library().books();
        if (books.isEmpty()) { Ui.toast(this, "Hãy nhập một cuốn sách trước."); return; }
        if (player.book() != null) {
            bookmarksDialog(player.book());
            return;
        }
        List<String> names = new ArrayList<>();
        for (Library.BookRow book : books) names.add(book.title);
        Ui.choose(this, "Dấu trang & ghi chú", names, which -> bookmarksDialog(books.get(which)));
    }

    // ------------------------------------------------------------------ reader menu



    /** Long-press menu for one passage; every action targets the pressed passage, not the playhead. */




    /** Bookmark on the passage being read, if any; the header icon toggles it. */





    void chapterList() {
        if (player == null || player.book() == null) return;
        List<Library.ChapterRow> chapters = player.library().chapters(player.book().id);
        List<String> names = new ArrayList<>(chapters.size());
        int ordinal = 0;
        long activeChapterId = player.chapter() == null ? -1 : player.chapter().id;
        int current = -1;
        for (int i = 0; i < chapters.size(); i++) {
            Library.ChapterRow chapter = chapters.get(i);
            if (!Chapters.isSection(chapter.title)) ordinal++;
            String number = Chapters.number(chapter.title, ordinal);
            String title = chapterDisplay(chapter.title);
            names.add(number.isEmpty() ? title : number + "  " + title);
            if (chapter.id == activeChapterId) current = i;
        }
        final boolean fromPlayer = screen == PLAYER;
        final int active = current;
        final AlertDialog[] dialog = new AlertDialog[1];
        ListView list = new ListView(this);
        list.setBackgroundColor(Ui.BG);
        list.setDivider(new android.graphics.drawable.ColorDrawable(Ui.SHEET_LINE));
        list.setDividerHeight(1);
        list.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        list.setVerticalScrollBarEnabled(false);
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return names.size(); }
            @Override public Object getItem(int position) { return names.get(position); }
            @Override public long getItemId(int position) { return chapters.get(position).id; }
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                boolean selected = position == active;
                LinearLayout row;
                TextView label;
                ImageView check;
                if (convertView != null && convertView.getTag() instanceof View[]) {
                    View[] views = (View[]) convertView.getTag();
                    row = (LinearLayout) views[0];
                    label = (TextView) views[1];
                    check = (ImageView) views[2];
                } else {
                    row = Ui.row(Reader.this);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setMinimumHeight(Ui.dp(Reader.this, 58));
                    row.setPadding(Ui.dp(Reader.this, 2), Ui.dp(Reader.this, 11),
                            Ui.dp(Reader.this, 2), Ui.dp(Reader.this, 11));
                    row.setBackground(Ui.ripple(Reader.this, Color.TRANSPARENT, 12));
                    label = Ui.text(Reader.this, "", 16, Ui.TEXT);
                    label.setLineSpacing(Ui.dp(Reader.this, 2), 1.15f);
                    row.addView(label, new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                    check = new ImageView(Reader.this);
                    check.setImageResource(R.drawable.check);
                    check.setColorFilter(Ui.PEACH);
                    check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(
                            Ui.dp(Reader.this, 20), Ui.dp(Reader.this, 20));
                    checkParams.leftMargin = Ui.dp(Reader.this, 8);
                    row.addView(check, checkParams);
                    row.setFocusable(true);
                    row.setClickable(true);
                    row.setTag(new View[]{row, label, check});
                    convertView = row;
                }
                String name = names.get(position);
                label.setText(name);
                label.setTextColor(selected ? Ui.PEACH : Ui.TEXT);
                label.setTypeface(Ui.sans(Reader.this, selected ? 700 : 520));
                check.setVisibility(selected ? View.VISIBLE : View.GONE);
                row.setSelected(selected);
                row.setContentDescription(name + (selected ? ", đang đọc" : ""));
                final int which = position;
                row.setOnClickListener(v -> {
                    if (dialog[0] != null) dialog[0].dismiss();
                    if (chapters.get(which).id == activeChapterId) return;
                    if (!fromPlayer) readerScreen.setRestoreSuppressed(true);
                    player.openChapter(chapters.get(which).id, 0, 0, 0);
                    if (!fromPlayer) show(READER);
                });
                return convertView;
            }
        });
        if (current > 0) list.setSelection(Math.max(0, current - 3));
        dialog[0] = Ui.listSheet(this, "Mục lục", list);
    }


    void speedDialog() {
        if (player == null) return;
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = Ui.dialogBody(this);
        final TextView label = Ui.text(this, Ui.speed(player.speed()), 20, Ui.PEACH);
        label.setGravity(Gravity.CENTER);
        label.setTypeface(Ui.sans(this, 700));
        body.addView(label, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final float[] presets = {0.75f, 1f, 1.15f, 1.25f, 1.5f, 2f};
        for (int start = 0; start < presets.length; start += 3) {
            LinearLayout line = Ui.row(this);
            for (int column = 0; column < 3; column++) {
                int index = start + column;
                LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                if (column > 0) chipParams.leftMargin = Ui.dp(this, 8);
                chipParams.topMargin = Ui.dp(this, start == 0 ? 14 : 8);
                if (index < presets.length) {
                    final float preset = presets[index];
                    boolean selected = Math.abs(player.speed() - preset) < 0.001f;
                    TextView chip = Ui.sheetButton(this, Ui.speed(preset), 0,
                            selected ? Ui.STYLE_SELECTED : Ui.STYLE_SUB, v -> {
                                player.setSpeed(preset);
                                updatePlayer();
                                if (ref[0] != null) ref[0].dismiss();
                            });
                    line.addView(chip, chipParams);
                } else {
                    line.addView(Ui.spacer(this, 1), chipParams);
                }
            }
            body.addView(line, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        SeekBar bar = Ui.slider(this, 0.5f, 2.5f, player.speed(), new SeekBar.OnSeekBarChangeListener() {
            private boolean dragging;
            private float speedValue(int progress) {
                return Math.round((0.5f + progress * 0.02f) * 20) / 20f;
            }
            private void commit(int progress) {
                if (player == null) return;
                float value = speedValue(progress);
                if (Math.abs(player.speed() - value) > 0.0001f) {
                    player.setSpeed(value);
                    updatePlayer();
                }
            }
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float value = speedValue(progress);
                label.setText(Ui.speed(value));
                // Keyboard and accessibility actions do not send a touch-stop callback.
                if (fromUser && !dragging) commit(progress);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                dragging = false;
                commit(seekBar.getProgress());
            }
        });
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barParams.topMargin = Ui.dp(this, 8);
        body.addView(bar, barParams);
        TextView note = Ui.text(this, "Từ 0,5× đến 2,5× · Bước 0,05×", 12, Ui.MUTED);
        note.setGravity(Gravity.CENTER);
        body.addView(note, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView done = Ui.sheetButton(this, "Xong", 0, Ui.STYLE_PRIMARY,
                v -> { if (ref[0] != null) ref[0].dismiss(); });
        LinearLayout.LayoutParams doneParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        doneParams.topMargin = Ui.dp(this, 16);
        body.addView(done, doneParams);
        ref[0] = Ui.sheet(this, "Tốc độ đọc", body);
    }

    void sleepDialog() {
        if (player == null) return;
        List<String> items = List.of("Tắt", "5 phút", "10 phút", "15 phút", "30 phút",
                "45 phút", "60 phút", "Hết chương này");
        int selected = -1;
        if (player.sleepAtChapterEnd()) selected = 7;
        else {
            int minutes = player.sleepMinutes();
            int[] presets = {0, 5, 10, 15, 30, 45, 60};
            for (int i = 0; i < presets.length; i++) {
                if (presets[i] == minutes) { selected = i; break; }
            }
        }
        Ui.choose(this, "Hẹn giờ tắt", items, selected, which -> {
            if (which == 0) player.setSleepTimer(0);
            else if (which == 7) player.setSleepAtChapterEnd(true);
            else player.setSleepTimer(new int[]{0, 5, 10, 15, 30, 45, 60}[which]);
            updatePlayer();
            if (which == 0) Ui.toast(this, "Đã tắt hẹn giờ.");
            else if (which == 7) Ui.toast(this, "Hẹn giờ: Hết chương này.");
            else Ui.toast(this, "Hẹn giờ: " + items.get(which) + ".");
        });
    }

    void exportArchive() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/zip").putExtra(Intent.EXTRA_TITLE, "readit-export.zip");
        startActivityForResult(intent, REQUEST_EXPORT);
    }

    void importArchive() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip"});
        startActivityForResult(intent, REQUEST_IMPORT);
    }

    void runTransfer(boolean export, Uri uri) {
        if (player == null || player.library() == null) return;
        final Library lib = player.library();
        final android.content.Context app = getApplicationContext();
        runOperation(export ? "Đang xuất" : "Đang nhập",
                export ? "Đang ghi tệp lưu trữ…" : "Đang đọc tệp lưu trữ…", false, null,
                op -> {
                    if (export) {
                        Transfer.export(app, lib, uri);
                        return null;
                    }
                    return Transfer.importZip(app, lib, uri);
                },
                (activity, result, op) -> {
                    if (!export) Ui.toast(activity, (Integer) result + " bản dịch đã được nhập.");
                    Ui.toast(activity, export ? "Xuất hoàn tất." : "Nhập hoàn tất.");
                    activity.show(SETTINGS);
                    return false;
                },
                (activity, error) -> {
                    if (error instanceof BackupFormat.ExportError)
                        Models.showError(activity, "Không thể xuất thư viện", error.getMessage());
                    else Ui.toast(activity, activity.errorText(error));
                });
    }

    void bookmarksDialog(Library.BookRow book) {
        if (player == null || book == null) return;
        Library lib = player.library();
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = Ui.dialogBody(this);
        List<Library.Bookmark> bookmarks = lib.bookmarks(book.id);
        Map<Long, List<String>> passagesByChapter = new HashMap<>();
        if (bookmarks.isEmpty()) {
            TextView empty = Ui.text(this,
                    "Chưa có dấu trang. Bấm biểu tượng dấu trang khi đang đọc.",
                    14, Ui.MUTED);
            empty.setLineSpacing(Ui.dp(this, 3), 1.18f);
            body.addView(empty, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        for (int index = 0; index < bookmarks.size(); index++) {
            Library.Bookmark bookmark = bookmarks.get(index);
            Library.ChapterRow chapter = lib.chapter(bookmark.chapterId);
            LinearLayout row = Ui.row(this);
            row.setMinimumHeight(Ui.dp(this, 56));
            row.setPadding(Ui.dp(this, 2), Ui.dp(this, 8), 0, Ui.dp(this, 8));
            row.setBackground(Ui.ripple(this, Color.TRANSPARENT, 12));
            LinearLayout text = Ui.column(this);
            text.setPadding(0, 0, Ui.dp(this, 6), 0);
            TextView name = Ui.text(this, chapter == null ? "Chương" : chapterDisplay(chapter.title), 15, Ui.TEXT);
            name.setTypeface(Ui.sans(this, 600));
            name.setLineSpacing(Ui.dp(this, 2), 1.15f);
            text.addView(name);
            String excerpt = bookmarkExcerpt(lib, passagesByChapter, bookmark, chapter);
            if (!excerpt.isEmpty()) {
                TextView quote = Ui.serif(this, Ui.quoted(excerpt), 14, Ui.MUTED);
                quote.setTypeface(Ui.serifTypeface(this, 420), Typeface.ITALIC);
                quote.setMaxLines(2);
                quote.setEllipsize(TextUtils.TruncateAt.END);
                quote.setPadding(0, Ui.dp(this, 3), 0, 0);
                text.addView(quote);
            }
            TextView detail = Ui.text(this,
                    (bookmark.note == null || bookmark.note.isEmpty() ? "Dấu trang" : bookmark.note)
                            + " · đoạn " + (bookmark.passageIndex + 1), 12, Ui.MUTED);
            detail.setLineSpacing(Ui.dp(this, 2), 1.15f);
            detail.setPadding(0, Ui.dp(this, 3), 0, 0);
            text.addView(detail);
            row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            row.addView(Ui.icon(this, R.drawable.edit, "Sửa ghi chú", Ui.PEACH, 42, v ->
                    Ui.prompt(this, "Ghi chú", "Ghi chú dấu trang",
                            bookmark.note == null ? "" : bookmark.note, true, false, value -> {
                                lib.updateBookmarkNote(bookmark.id, value);
                                if (ref[0] != null) ref[0].dismiss();
                                bookmarksDialog(book);
                            })));
            row.addView(Ui.icon(this, R.drawable.trash, "Xóa dấu trang", Ui.RED, 42, v -> {
                lib.deleteBookmark(bookmark.id);
                if (ref[0] != null) ref[0].dismiss();
                updateBookmarkIcon();
                Ui.snackbar(this, "Đã xóa dấu trang.", "Hoàn tác", () -> restoreBookmark(bookmark));
            }));
            row.setFocusable(true);
            row.setClickable(true);
            row.setOnClickListener(v -> {
                if (ref[0] != null) ref[0].dismiss();
                readerScreen.setRestoreSuppressed(true);
                player.openBook(book.id, bookmark.chapterId, bookmark.passageIndex, bookmark.sentenceIndex, 0);
                show(READER);
            });
            body.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            if (index < bookmarks.size() - 1) {
                View divider = new View(this);
                divider.setBackgroundColor(Ui.SHEET_LINE);
                body.addView(divider, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(this, 0.5f))));
            }
        }
        ref[0] = Ui.sheet(this, "Dấu trang & ghi chú", body);
    }

    /** Text at a bookmark: the marked sentence in the open chapter, else the start of its passage. */
    String bookmarkExcerpt(Library lib, Map<Long, List<String>> cache, Library.Bookmark bookmark,
                                   Library.ChapterRow chapter) {
        if (player.chapter() != null && player.chapter().id == bookmark.chapterId)
            return sentenceText(bookmark.passageIndex, bookmark.sentenceIndex).trim();
        if (chapter == null) return "";
        List<String> passages = cache.computeIfAbsent(chapter.id, id -> {
            try {
                return lib.passages(chapter);
            } catch (IOException e) {
                return List.of();
            }
        });
        if (bookmark.passageIndex < 0 || bookmark.passageIndex >= passages.size()) return "";
        String text = passages.get(bookmark.passageIndex).replaceAll("\\s+", " ").trim();
        return text.length() > 140 ? text.substring(0, 140) : text;
    }

    // -------------------------------------------------------------------- importing

    void importMenu() {
        List<String> items = List.of("Từ liên kết web", "Từ tệp (EPUB, TXT, HTML)", "Dán văn bản");
        Ui.choose(this, "Nhập sách", items, which -> {
            if (which == 0) importLink(null);
            else if (which == 1) pickImportFile();
            else importPaste();
        });
    }

    void importLink(String prefill) {
        Ui.promptAction(this, "Nhập từ liên kết", "https://…", prefill, false, false, "Nhập",
                value -> value.matches("(?i)https?://\\S+"), "Dán liên kết HTTP hoặc HTTPS.",
                value -> runImport("Đang nhập liên kết", (lib, op) -> Importer.url(lib, value,
                        (done, total, detail) -> postOperationProgress(op, activity -> {
                            if (detail != null) Ui.toast(activity, detail);
                        }), op.cancelled::get), true));
    }

    void pickImportFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                        "text/plain", "text/html", "application/epub+zip", "application/xhtml+xml"});
        startActivityForResult(intent, REQUEST_FILE);
    }

    void importPaste() {
        importPaste("", "");
    }

    void importPaste(String initialTitle, String initialText) {
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = Ui.dialogBody(this);
        EditText title = Ui.sheetField(this, "Tiêu đề", initialTitle == null ? "" : initialTitle);
        EditText text = Ui.sheetField(this, "Dán văn bản truyện", initialText == null ? "" : initialText);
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
        textParams.topMargin = Ui.dp(this, 10);
        body.addView(text, textParams);
        LinearLayout actions = Ui.row(this);
        actions.setPadding(0, Ui.dp(this, 18), 0, 0);
        TextView cancel = Ui.sheetButton(this, "Hủy", 0, Ui.STYLE_SUB,
                v -> { if (ref[0] != null) ref[0].dismiss(); });
        actions.addView(cancel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView submit = Ui.sheetButton(this, "Nhập", 0, Ui.STYLE_PRIMARY, v -> {
            String name = title.getText().toString().trim();
            String value = text.getText().toString().trim();
            if (value.isEmpty()) {
                text.setError("Hãy dán văn bản trước.");
                text.requestFocus();
                return;
            }
            pasteDraftOpen = false;
            if (ref[0] != null) ref[0].dismiss();
            runImport("Đang nhập văn bản",
                    (lib, op) -> Importer.pasted(lib, name.isEmpty() ? "Văn bản đã dán" : name, value),
                    false);
        });
        LinearLayout.LayoutParams submitParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        submitParams.leftMargin = Ui.dp(this, 10);
        actions.addView(submit, submitParams);
        body.addView(actions, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ref[0] = Ui.sheet(this, "Dán văn bản", body);
        ref[0].setOnDismissListener(dialog -> {
            if (!isChangingConfigurations()) {
                pasteDraftOpen = false;
                pasteDraftTitle = "";
                pasteDraftText = "";
            }
        });
        text.requestFocus();
    }

    private interface ImportTask {
        Importer.Result run(Library lib, BackgroundOperation op) throws Exception;
    }

    void runImport(String label, ImportTask task) {
        runImport(label, task, false);
    }

    void runImport(String label, ImportTask task, boolean cancelable) {
        if (player == null || player.library() == null) return;
        final Library lib = player.library();
        runOperation(label, "Vui lòng chờ…", cancelable, cancelable ? "Đã hủy nhập." : null,
                op -> task.run(lib, op),
                (activity, result, op) -> {
                    Importer.Result imported = (Importer.Result) result;
                    activity.screenBook = imported.book.id;
                    activity.show(BOOK);
                    return false;
                },
                (activity, error) -> activity.showImportError(error));
    }

    void showImportError(Throwable error) {
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = Ui.dialogBody(this);
        TextView copy = Ui.text(this, errorText(error), 14.5f, Ui.MUTED);
        copy.setLineSpacing(Ui.dp(this, 4), 1.18f);
        body.addView(copy, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView close = Ui.sheetButton(this, "Đóng", 0, Ui.STYLE_PRIMARY,
                v -> { if (ref[0] != null) ref[0].dismiss(); });
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        closeParams.topMargin = Ui.dp(this, 18);
        body.addView(close, closeParams);
        ref[0] = Ui.sheet(this, "Không thể nhập", body);
    }

    void receive(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (text == null) return;
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("https?://\\S+").matcher(text);
        String link = matcher.find() ? matcher.group() : null;
        post(() -> {
            if (link != null) importLink(link);
            else importPaste("", text);
        });
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        receive(intent);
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
            final android.content.Context app = getApplicationContext();
            runWhenConnected(() -> runImport("Đang nhập tệp",
                    (lib, op) -> Importer.file(lib, app, uri, null), false));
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
    View messagePage(String message) {
        LinearLayout column = Ui.column(this);
        column.setGravity(Gravity.CENTER);
        column.setPadding(Ui.dp(this, 24), Ui.dp(this, 60), Ui.dp(this, 24), Ui.dp(this, 24));
        TextView label = Ui.text(this, message, 16, Ui.MUTED);
        label.setGravity(Gravity.CENTER);
        column.addView(label);
        return column;
    }

    ScrollView pageScroll(LinearLayout page) {
        ScrollView scroll = Ui.scroll(this, page);
        scroll.setBackgroundColor(Ui.BG);
        return scroll;
    }

    void addRoot(View view) {
        content.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    LinearLayout readingProgress(long position, long total) {
        LinearLayout line = Ui.row(this);
        line.setMinimumHeight(Ui.dp(this, 22));
        TextView left = Ui.text(this, "", 12, Ui.MUTED);
        left.setTypeface(Ui.sans(this, 550));
        line.addView(left);
        Ui.Meter track = Ui.meter(this, 4);
        track.colors(Ui.TRACK, Ui.PEACH);
        LinearLayout.LayoutParams trackParams = new LinearLayout.LayoutParams(0, Ui.dp(this, 4), 1);
        trackParams.leftMargin = Ui.dp(this, 10);
        trackParams.rightMargin = Ui.dp(this, 10);
        line.addView(track, trackParams);
        TextView right = Ui.text(this, "", 12, Ui.MUTED);
        right.setTypeface(Ui.sans(this, 550));
        line.addView(right);
        bindReadingProgress(line, position, total);
        return line;
    }

    void bindReadingProgress(LinearLayout line, long position, long total) {
        ((TextView) line.getChildAt(0)).setText(Ui.time(position));
        ((Ui.Meter) line.getChildAt(1)).setFraction(total <= 0 ? 0f
                : Math.max(0f, Math.min(1f, position / (float) total)));
        ((TextView) line.getChildAt(2)).setText(Ui.time(total));
    }

    void compactAction(TextView button) {
        button.setTextSize(14);
        button.setGravity(Gravity.CENTER);
        button.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
        android.graphics.drawable.Drawable icon = button.getCompoundDrawables()[0];
        if (icon != null) {
            icon.setBounds(0, 0, Ui.dp(this, 16), Ui.dp(this, 16));
            button.setCompoundDrawables(icon, null, null, null);
        }
        button.setCompoundDrawablePadding(Ui.dp(this, 6));
        button.setSingleLine(true);
        button.setEllipsize(TextUtils.TruncateAt.END);
    }

    TextView designButton(String label, int icon, int style, View.OnClickListener click) {
        // style: 0 secondary, 1 primary, 2 danger, 3 link
        int color = style == 1 ? Ui.PEACH_INK : style == 2 ? 0xffffa9ac : style == 3 ? Ui.PEACH : Ui.TEXT;
        int background = style == 1 ? Ui.PEACH : style == 2 ? 0xff45272e
                : style == 3 ? Color.TRANSPARENT : Ui.PANEL;
        TextView button = Ui.text(this, label, 15, color);
        button.setTypeface(Ui.sans(this, 600));
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(Ui.dp(this, 48));
        button.setMinWidth(Ui.dp(this, 48));
        button.setPadding(Ui.dp(this, style == 3 ? 10 : 18), Ui.dp(this, 10),
                Ui.dp(this, style == 3 ? 10 : 18), Ui.dp(this, 10));
        button.setMaxLines(2);
        if (icon != 0) {
            button.setCompoundDrawablesWithIntrinsicBounds(icon, 0, 0, 0);
            button.setCompoundDrawableTintList(ColorStateList.valueOf(color));
            button.setCompoundDrawablePadding(Ui.dp(this, 9));
        }
        button.setBackground(Ui.ripple(this, background, style == 1 ? 16 : 12));
        button.setOnClickListener(click);
        button.setFocusable(true);
        return button;
    }

    TextView badge(String label, int textColor, int backgroundColor) {
        TextView pill = Ui.text(this, label, 12, textColor);
        pill.setTypeface(Ui.sans(this, 650));
        pill.setPadding(Ui.dp(this, 9), Ui.dp(this, 4), Ui.dp(this, 9), Ui.dp(this, 4));
        pill.setBackground(Ui.background(this, backgroundColor, 12));
        return pill;
    }

    void addDivider(LinearLayout parent) {
        View divider = new View(this);
        divider.setBackgroundColor(Ui.LINE);
        parent.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
    }

    LinearLayout switchRow(String label, boolean checked, Consumer<Boolean> listener) {
        LinearLayout row = Ui.row(this);
        row.setMinimumHeight(Ui.dp(this, 56));
        row.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        TextView name = Ui.text(this, label, 14, Ui.TEXT);
        name.setTypeface(Ui.sans(this, 560));
        name.setMaxLines(2);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        MixSwitch toggle = new MixSwitch(this);
        toggle.setLabel(label);
        toggle.setChecked(checked);
        if (listener != null) toggle.listener(listener);
        LinearLayout.LayoutParams toggleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        toggleParams.leftMargin = Ui.dp(this, 12);
        row.addView(toggle, toggleParams);
        row.setTag(toggle);
        row.setOnClickListener(v -> toggle.performClick());
        return row;
    }

    static boolean switchChecked(View row) {
        Object tag = row == null ? null : row.getTag();
        return tag instanceof MixSwitch && ((MixSwitch) tag).isChecked();
    }

    TextView choiceChip(String label, boolean selected) {
        TextView chip = Ui.text(this, label, 13.5f, selected ? Ui.PEACH : Ui.TEXT);
        chip.setTypeface(Ui.sans(this, selected ? 700 : 560));
        chip.setGravity(Gravity.CENTER);
        chip.setMinHeight(Ui.dp(this, 48));
        chip.setMaxLines(2);
        chip.setPadding(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10));
        chip.setBackground(Ui.ripple(this, selected ? Ui.SOFT : Ui.PANEL, 12));
        return chip;
    }

    void choices(LinearLayout page, String[] labels, int selected, Consumer<Integer> pick) {
        choices(page, labels, selected, null, pick);
    }

    void choices(LinearLayout page, String[] labels, int selected, boolean[] enabled,
                         Consumer<Integer> pick) {
        for (int row = 0; row < labels.length; row += 2) {
            LinearLayout line = Ui.row(this);
            for (int column = 0; column < 2; column++) {
                int index = row + column;
                if (index >= labels.length) {
                    line.addView(Ui.spacer(this, 1), new LinearLayout.LayoutParams(0, 1, 1));
                    continue;
                }
                TextView chip = choiceChip(labels[index], index == selected);
                final int value = index;
                Ui.radioSemantics(chip, index == selected);
                if (enabled != null && !enabled[index]) {
                    chip.setEnabled(false);
                    chip.setAlpha(0.38f);
                } else chip.setOnClickListener(v -> pick.accept(value));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                params.leftMargin = Ui.dp(this, column == 0 ? 0 : 8);
                params.rightMargin = Ui.dp(this, column == 0 ? 8 : 0);
                params.topMargin = Ui.dp(this, row == 0 ? 0 : 8);
                line.addView(chip, params);
            }
            page.addView(line);
        }
    }

    void segmented(LinearLayout page, String[] labels, int selected, Consumer<Integer> pick) {
        LinearLayout seg = Ui.row(this);
        seg.setBackground(Ui.background(this, Ui.PANEL, 15));
        seg.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            TextView item = Ui.text(this, labels[i], 12, i == selected ? Ui.PEACH : Ui.TEXT);
            item.setTypeface(Ui.sans(this, i == selected ? 700 : 560));
            item.setGravity(Gravity.CENTER);
            item.setMaxLines(2);
            item.setMinHeight(Ui.dp(this, 48));
            item.setPadding(Ui.dp(this, 3), Ui.dp(this, 4), Ui.dp(this, 3), Ui.dp(this, 4));
            item.setBackground(Ui.ripple(this, i == selected ? Ui.SOFT : Color.TRANSPARENT, 12));
            Ui.radioSemantics(item, i == selected);
            item.setOnClickListener(v -> pick.accept(index));
            LinearLayout.LayoutParams itemParams = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            if (i > 0) itemParams.leftMargin = Ui.dp(this, 3);
            seg.addView(item, itemParams);
        }
        LinearLayout.LayoutParams outer = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        outer.topMargin = Ui.dp(this, 8);
        outer.bottomMargin = Ui.dp(this, 12);
        page.addView(seg, outer);
    }

    void choiceRows(LinearLayout page, String[] labels, int selected, Consumer<Integer> pick) {
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            LinearLayout row = Ui.row(this);
            row.setMinimumHeight(Ui.dp(this, 52));
            row.setPadding(Ui.dp(this, 2), Ui.dp(this, 8), Ui.dp(this, 2), Ui.dp(this, 8));
            row.addView(Ui.radio(this, i == selected), new LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20)));
            Ui.radioSemantics(row, i == selected);
            TextView text = Ui.text(this, labels[i], 14, i == selected ? Ui.PEACH : Ui.TEXT);
            text.setTypeface(Ui.sans(this, i == selected ? 650 : 540));
            LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            textParams.leftMargin = Ui.dp(this, 12);
            row.addView(text, textParams);
            row.setBackground(Ui.ripple(this, Color.TRANSPARENT, 12));
            row.setOnClickListener(v -> pick.accept(index));
            page.addView(row);
            addDivider(page);
        }
    }

    void kvBlock(LinearLayout page, String label, String value) {
        if (value == null || value.isEmpty()) return;
        LinearLayout block = Ui.column(this);
        block.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        TextView name = Ui.text(this, label, 12, Ui.MUTED);
        block.addView(name);
        TextView val = Ui.text(this, breakable(value), 13.5f, Ui.TEXT);
        val.setTypeface(Ui.sans(this, 560));
        val.setPadding(0, Ui.dp(this, 2), 0, 0);
        val.setLineSpacing(0, 1.18f);
        val.setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE);
        block.addView(val);
        page.addView(block);
    }

    void sheetNote(LinearLayout page, String text) {
        TextView note = Ui.text(this, text, 13, Ui.MUTED);
        note.setLineSpacing(0, 1.15f);
        note.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 10));
        page.addView(note);
    }

    void sheetLabel(LinearLayout page, String label) {
        TextView header = Ui.text(this, label, 13.5f, Ui.PEACH);
        header.setTypeface(Ui.sans(this, 760));
        header.setPadding(0, Ui.dp(this, 18), 0, Ui.dp(this, 6));
        page.addView(header);
    }

    void sheetSection(LinearLayout page, String label) {
        TextView header = Ui.text(this, label, 14.5f, Ui.PEACH);
        header.setTypeface(Ui.sans(this, 780));
        header.setLetterSpacing(0.01f);
        header.setPadding(0, Ui.dp(this, 26), 0, Ui.dp(this, 6));
        page.addView(header);
    }

    void infoSheet(String title, String text) {
        LinearLayout body = Ui.dialogBody(this);
        TextView copy = Ui.text(this, text, 14.5f, Ui.TEXT);
        copy.setLineSpacing(Ui.dp(this, 3), 1.15f);
        body.addView(copy, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.sheet(this, title, body);
    }

    void finishSheet(LinearLayout page) {
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(0, insetTop, 0, 0);
        addSheetHeader(root, page);
        ScrollView scroll = Ui.scroll(this, page);
        scroll.setBackgroundColor(Ui.BG);
        // Keep the nav-bar inset on the viewport itself so the last row always rests above it.
        scroll.setPadding(0, 0, 0, insetBottom);
        scroll.setClipToPadding(true);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        addRoot(root);
    }

    void finishDocked(LinearLayout page, View dock) {
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(0, insetTop, 0, 0);
        addSheetHeader(root, page);
        ScrollView scroll = Ui.scroll(this, page);
        scroll.setBackgroundColor(Ui.BG);
        scroll.setClipToPadding(true);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        pageDock = null;
        if (dock != null) {
            View line = new View(this);
            line.setBackgroundColor(Ui.LINE);
            root.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
            LinearLayout bar = Ui.column(this);
            bar.setBackgroundColor(Ui.PANEL);
            bar.setPadding(insetLeft + Ui.dp(this, 20), Ui.dp(this, 10),
                    insetRight + Ui.dp(this, 20), insetBottom + Ui.dp(this, 14));
            bar.addView(dock, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            pageDock = bar;
        }
        addRoot(root);
    }

    void addSheetHeader(LinearLayout root, LinearLayout page) {
        View bar = page.getChildCount() > 0 ? page.getChildAt(0) : null;
        if (bar == null || !SHEET_HEADER.equals(bar.getTag())) return;
        page.removeViewAt(0);
        bar.setPadding(page.getPaddingLeft(), 0, page.getPaddingRight(), 0);
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    LinearLayout sheetPage(String title, String info) {
        return sheetPage(title, null, null, info);
    }

    LinearLayout sheetPage(String title, String action, Runnable actionClick) {
        return sheetPage(title, action, actionClick, null);
    }

    LinearLayout sheetPage(String title, String action, Runnable actionClick, String info) {
        LinearLayout page = Ui.column(this);
        page.setBackgroundColor(Ui.BG);
        page.setPadding(insetLeft + Ui.dp(this, 20), Ui.dp(this, 4), insetRight + Ui.dp(this, 20),
                Ui.dp(this, 20));
        LinearLayout bar = Ui.row(this);
        bar.setTag(SHEET_HEADER);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Ui.BG);
        bar.setMinimumHeight(Ui.dp(this, 56));
        bar.addView(Ui.icon(this, R.drawable.arrow, "Quay lại", Ui.TEXT, 48, v -> sheetBack()));
        TextView heading = Ui.text(this, title, 17, Ui.TEXT);
        heading.setTypeface(Ui.sans(this, 700));
        heading.setGravity(Gravity.CENTER);
        heading.setMaxLines(2);
        heading.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        bar.addView(heading, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (action != null) {
            TextView button = Ui.text(this, action, 14, Ui.PEACH);
            button.setTypeface(Ui.sans(this, 700));
            button.setGravity(Gravity.CENTER);
            button.setMinHeight(Ui.dp(this, 48));
            button.setMinWidth(Ui.dp(this, 48));
            button.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8));
            button.setOnClickListener(v -> actionClick.run());
            bar.addView(button);
        } else if (info != null) {
            bar.addView(Ui.icon(this, R.drawable.info, "Giải thích", Ui.MUTED, 48, v -> infoSheet(title, info)));
        } else {
            View blank = new View(this);
            bar.addView(blank, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        }
        page.addView(bar);
        page.addView(Ui.spacer(this, 8));
        return page;
    }

    View mixDivider() {
        View divider = new View(this);
        divider.setBackgroundColor(0xff3b393f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1);
        params.topMargin = Ui.dp(this, 12);
        params.bottomMargin = Ui.dp(this, 12);
        divider.setLayoutParams(params);
        return divider;
    }

    static String chapterShort(String chapter) {
        return ReaderFormat.chapterShort(chapter);
    }

    static String partOfChapter(String chapter) {
        return ReaderFormat.partOfChapter(chapter);
    }

    static String bookAuthorLine(Library.BookRow book) {
        return ReaderFormat.bookAuthorLine(book);
    }

    String spanText(long millis) {
        return ReaderFormat.spanText(millis);
    }

    int toDp(int px) {
        return ReaderFormat.toDp(px, getResources().getDisplayMetrics().density);
    }

    static String viLanguage(String code) {
        return ReaderFormat.viLanguage(code);
    }

    static String viModeName(String mode, String targetLang) {
        return ReaderFormat.viModeName(mode, targetLang);
    }

    static String viRegister(String register) {
        return ReaderFormat.viRegister(register);
    }

    static String viPackKind(String kind) {
        return ReaderFormat.viPackKind(kind);
    }

    static String breakable(String value) {
        return ReaderFormat.breakable(value);
    }

    static String speedText(float value) {
        return ReaderFormat.speedText(value);
    }

    static String themeLabel(int theme) {
        return ReaderFormat.themeLabel(theme);
    }

    static String targetLanguageLabel(String code) {
        return ReaderFormat.targetLanguageLabel(code);
    }

    static String packOf(String voiceId) {
        return ReaderFormat.packOf(voiceId);
    }

    static String scopeValue(int position) {
        return ReaderFormat.scopeValue(position);
    }

    static String titleCase(String value) {
        if (value == null || value.isEmpty()) return "";
        return Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }

    String shortBookTitle(Library.BookRow book) {
        return book == null ? "" : Ui.shortTitle(book.title);
    }
}
