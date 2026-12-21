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

    private static final int LIBRARY = 0, DOWNLOADS = 1, SETTINGS = 2, BOOK = 3, READER = 4, PLAYER = 5,
            SETTINGS_SHEET = 6;
    private static final int DOWNLOAD_FILTER_ALL = 0, DOWNLOAD_FILTER_ACTIVE = 1;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService OPERATION_EXECUTOR = Executors.newSingleThreadExecutor(
            runnable -> new Thread(runnable, "readit-operations"));
    private static final List<BackgroundOperation> OPERATIONS = new ArrayList<>();

    private Playback player;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private FrameLayout content;
    private LinearLayout shell, mini, nav;
    private FrameLayout miniCoverHost;
    private TextView miniTitle, miniSub;
    private ImageButton miniPlay;
    private Ui.Meter miniMeter;
    private int screen = LIBRARY;
    private long screenBook;
    private long downloadBook;
    private int libraryCount = -1;
    private boolean immersive, pendingPlay;
    private int insetTop, insetBottom, insetLeft, insetRight;
    private String sheetId = "";
    private int sheetReturn = SETTINGS;
    private final ArrayList<String> sheetParents = new ArrayList<>();
    private Library.BookRow sheetBook;
    private String glossarySource = "", glossaryTarget = "";
    private int dictionaryScope = 1;
    private int downloadLevel = 1, downloadScope = 0;
    private boolean downloadWifi = true, downloadCharging = false;
    private boolean insetsApplied;
    private volatile boolean started;
    private long restoreSheetBookId = -1;
    private long pendingMusicBook = -1;
    private boolean pasteDraftOpen;
    private String pasteDraftTitle = "", pasteDraftText = "";
    private final List<AlertDialog> progressDialogs = new ArrayList<>();
    private final List<Runnable> pendingWithPlayer = new ArrayList<>();
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor(
            runnable -> new Thread(runnable, "readit-io"));
    private volatile int chapterMetaToken;
    private int downloadsMetaToken;

    // Reader
    private ListView readerList;
    private ReaderAdapter readerAdapter;
    private LinearLayout readerTopBar, readerTabsBar, readerDock;
    private TextView readerVoice, readerTime, readerReturn;
    private ImageButton readerPlay;
    private Ui.Meter readerMeter;
    private TextView[] readerModeTabs;
    private TextView readerBookLabel;
    private ImageButton readerBookmark;
    private String narratorPick, previewingVoice;
    private int readerOrigin = BOOK, playerOrigin = READER, bookOrigin = LIBRARY;
    /** Docked bottom bar of the open page (settings actions, player dock), kept clear by snackbars. */
    private View pageDock;
    /** Progress row of the library's "Đọc tiếp" card and the chapter it shows. */
    private LinearLayout libraryProgress;
    private long libraryProgressChapter = -1;
    private int readerBookmarkPassage = -1;
    private int readerTheme;
    private int readerInk;
    private long readerBookId = -1, readerChapterId = -1;
    private String readerMode;
    private int readerPassageCount = -1, readerChapterCount = -1;
    private boolean readerNeedsTranslation;
    private float readerFontSize = 18f, readerLineSpacing = 1.25f;
    private int readerPassageIndex = -1, readerSentenceIndex = -1;
    private String readerStatusText = "";
    private boolean readerChromeHidden;
    private boolean readerRestoreSuppressed;
    /** True while the highlighted sentence is followed automatically. */
    private boolean readerFollow = true;
    private boolean readerAutoFollow;
    /** Invalidates pending follow layout callbacks when the target or follow state changes. */
    private int readerFollowToken;
    private boolean readerFollowPending;
    /** Invalidates frames of the current bounded follow scroll animation. */
    private int readerScrollToken;
    private boolean readerRefreshScheduled;
    private int readerScrollState = AbsListView.OnScrollListener.SCROLL_STATE_IDLE;
    private boolean readerDeferredUpdate;
    private String readerCurrentSignature = "";
    private boolean readerPlaybackActive;
    private int readerListWidth, readerListHeight, readerListPadTop, readerListPadBottom;
    private int readerListPadLeft, readerListPadRight;
    private boolean readerListClipToPadding;
    private long readerRetryAt;
    private long readerVisibleRefreshAt;
    private static final long READER_VISIBLE_REFRESH_MS = 600;
    private static final long READER_RETRY_REFRESH_MS = 3500;
    private long savedAnchorBook = -1, savedAnchorChapter = -1;
    private int savedAnchorPos = -1, savedAnchorTop;
    private boolean savedFollowSuspended;
    private final Map<Integer, CachedPassage> passageCache = new HashMap<>();
    private long readerCacheBook = -1, readerCacheChapter = -1;
    private String readerCacheMode = "";
    private long readerViewRevision = -1;
    private long sampleCacheBook = -1, sampleCacheChapter = -1;
    private String sampleCacheText = "";

    // Player
    private TextView playerTitle, playerBook, playerStatus, playerElapsed, playerRemaining, playerMode;
    private ImageButton playerPlay;
    private WaveView playerWave;
    private Tool playerSpeedTool, playerVoiceTool, playerMusicTool, playerTimerTool;
    private long waveChapterId = -1;
    private int waveAudioCount = -1;
    private boolean waveLoading;

    // Downloads
    private LinearLayout downloadsJobs;
    private int downloadsFilter = DOWNLOAD_FILTER_ALL;
    private String downloadsSignature = "";
    private final Map<Long, DownloadCardHolder> downloadCardHolders = new HashMap<>();
    private final Map<Long, OfflineCardHolder> offlineCardHolders = new HashMap<>();
    private TextView downloadsStorageValue, downloadsStorageSub;
    private Ui.Meter downloadsStorageMeter;
    private long downloadsStorageUsed, downloadsStorageTotal, downloadsStorageFree;

    private Dialog soundDialog;
    private final Set<Long> artworkAttempted = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final Runnable playerChanged = new Runnable() {
        @Override public void run() { onPlayerChanged(); }
    };

    private final Runnable downloadsTicker = new Runnable() {
        @Override public void run() {
            if (!started || screen != DOWNLOADS || player == null) return;
            refreshDownloads();
            handler.postDelayed(this, 1500);
        }
    };

    private final Runnable waveTicker = new Runnable() {
        @Override public void run() {
            if (!started || screen != PLAYER || player == null) return;
            loadWaveform();
            handler.postDelayed(this, 5000);
        }
    };

    private final Runnable readerRefresh = new Runnable() {
        @Override public void run() {
            readerRefreshScheduled = false;
            if (started && screen == READER && readerList != null && alive()) updateReader();
        }
    };

    private static final class Tool {
        LinearLayout view;
        ImageView icon;
        TextView label;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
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

    private final android.content.ServiceConnection connection = new android.content.ServiceConnection() {
        @Override public void onServiceConnected(android.content.ComponentName name, android.os.IBinder binder) {
            player = ((Playback.Binding) binder).get();
            if (started) player.addListener(playerChanged);
            if (restoreSheetBookId >= 0 && player.library != null) {
                sheetBook = player.library.book(restoreSheetBookId);
            }
            restoreSheetBookId = -1;
            player.refreshVoices();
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
            refreshDownloads();
            startDownloadsTicker();
        } else if (screen == PLAYER) {
            updatePlayer();
            startWaveTicker();
        } else if (screen == READER) {
            if (readerList != null) updateReader();
        } else if (screen == LIBRARY || screen == BOOK || screen == SETTINGS) {
            show(screen);
        }
        bindOperations(true);
    }

    @Override protected void onStop() {
        started = false;
        handler.removeCallbacks(downloadsTicker);
        handler.removeCallbacks(waveTicker);
        handler.removeCallbacks(readerRefresh);
        readerRefreshScheduled = false;
        if (screen == BOOK) chapterMetaToken++;
        if (screen == DOWNLOADS) {
            downloadsMetaToken++;
            downloadsSignature = "";
        }
        if (player != null) player.removeListener(playerChanged);
        super.onStop();
    }

    private void startDownloadsTicker() {
        handler.removeCallbacks(downloadsTicker);
        if (started && screen == DOWNLOADS && player != null) handler.postDelayed(downloadsTicker, 1500);
    }

    private void startWaveTicker() {
        handler.removeCallbacks(waveTicker);
        if (started && screen == PLAYER && player != null) handler.postDelayed(waveTicker, 5000);
    }

    private void runPendingWithPlayer() {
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
    private void runWhenConnected(Runnable action) {
        if (player != null) action.run();
        else pendingWithPlayer.add(action);
    }

    private boolean alive() {
        return !isFinishing() && !isDestroyed();
    }

    /** Runs Reader background work on the single shared IO executor. */
    private void io(Runnable work) {
        if (ioExecutor.isShutdown()) return;
        try {
            ioExecutor.execute(work);
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // The Activity is being torn down.
        }
    }

    /** Posts a background result to the UI, dropping it when the Activity is no longer alive. */
    private void post(Runnable result) {
        post(this, result);
    }

    /** Alive-guarded UI post shared with helpers outside Reader (for example Models). */
    static void post(Activity activity, Runnable result) {
        if (activity == null || result == null) return;
        MAIN.post(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed()) result.run();
        });
    }

    private interface OperationBody {
        Object run(BackgroundOperation op) throws Exception;
    }

    private interface OperationSuccess {
        /** Runs on the host UI thread; returning true keeps a host-bound prompt pending. */
        boolean accept(Reader host, Object result, BackgroundOperation op);
    }

    private static final class BackgroundOperation {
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
    private void runOperation(String title, String message, boolean cancelable, String cancelMessage,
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

    private void showOperationProgress(BackgroundOperation op) {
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

    private void dismissOperationProgress(BackgroundOperation op) {
        if (op.dialogSuppress != null) op.dialogSuppress[0] = true;
        AlertDialog dialog = op.dialog;
        op.dialog = null;
        op.progressUi = null;
        if (dialog != null) dismissProgress(dialog);
    }

    private static void completeOperation(BackgroundOperation op) {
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

    private static void detachOperations(Reader activity) {
        for (BackgroundOperation op : new ArrayList<>(OPERATIONS)) {
            if (op.host != activity) continue;
            activity.dismissOperationProgress(op);
            op.host = null;
        }
    }

    private void bindOperations(boolean claim) {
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

    private boolean applyOperationResult(BackgroundOperation op) {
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

    private static void setOperationProgress(BackgroundOperation op, long done, long total, String text) {
        int value = total <= 0 ? 0 : (int) Math.max(0, Math.min(1000, Math.round(done * 1000.0 / total)));
        int max = total <= 0 ? 0 : 1000;
        op.progressDone = value;
        op.progressTotal = max;
        op.progressText = text;
        MAIN.post(() -> {
            if (op.progressUi != null) op.progressUi.setProgress(value, max, text);
        });
    }

    private static void postOperationProgress(BackgroundOperation op, java.util.function.Consumer<Reader> action) {
        MAIN.post(() -> {
            Reader host = op.host;
            if (host != null && host.alive()) action.accept(host);
        });
    }

    static void installModel(Activity activity, Playback player, ModelStore.Pack pack) {
        if (!(activity instanceof Reader)) return;
        Reader reader = (Reader) activity;
        if (pack == null || player == null || player.models == null || reader.player == null) return;
        reader.startModelInstall(pack);
    }

    static void inspectModelUrl(Activity activity, Playback player, String url) {
        if (!(activity instanceof Reader)) return;
        Reader reader = (Reader) activity;
        if (url == null || player == null || player.models == null || reader.player == null) return;
        reader.startModelInspectUrl(url);
    }

    static void inspectModelZip(Activity activity, Playback player, Uri uri) {
        if (!(activity instanceof Reader)) return;
        Reader reader = (Reader) activity;
        if (uri == null || player == null || player.models == null || reader.player == null) return;
        reader.startModelInspectZip(uri);
    }

    private void startModelInspectUrl(final String url) {
        if (player == null || player.models == null) return;
        final ModelStore models = player.models;
        runOperation("Đang kiểm tra model", "Đang đọc liên kết model…", false, null,
                op -> models.inspectUrl(url),
                (activity, result, op) -> showModelConfirm(activity, op, (ModelStore.Pack) result, models),
                (activity, error) -> Ui.toast(activity, ErrorCodes.message(error)));
    }

    private void startModelInspectZip(final Uri uri) {
        if (player == null || player.models == null) return;
        final ModelStore models = player.models;
        runOperation("Đang kiểm tra gói model", "Đang đọc tệp ZIP…", false, null,
                op -> models.inspectZip(uri),
                (activity, result, op) -> showModelConfirm(activity, op, (ModelStore.Pack) result, models),
                (activity, error) -> Models.showError(activity, "Không thể nhập tệp ZIP",
                        ErrorCodes.message(error)));
    }

    private static boolean showModelConfirm(Reader activity, BackgroundOperation op, ModelStore.Pack pack,
                                            ModelStore models) {
        boolean[] suppress = new boolean[1];
        AlertDialog dialog = Models.confirmPack(activity, pack, suppress,
                () -> activity.confirmModelInspection(op, pack),
                () -> activity.cancelModelInspection(op, pack, models));
        op.dialogSuppress = suppress;
        op.dialog = dialog;
        return true;
    }

    private void confirmModelInspection(BackgroundOperation op, ModelStore.Pack pack) {
        op.awaitingConfirmation = false;
        op.dialogSuppress = null;
        op.dialog = null;
        OPERATIONS.remove(op);
        startModelInstall(pack);
    }

    private void cancelModelInspection(BackgroundOperation op, ModelStore.Pack pack, ModelStore models) {
        op.awaitingConfirmation = false;
        op.dialogSuppress = null;
        op.dialog = null;
        OPERATIONS.remove(op);
        models.discard(pack);
    }

    private void startModelInstall(final ModelStore.Pack pack) {
        if (player == null || player.models == null || pack == null) return;
        final Playback bound = player;
        final ModelStore models = bound.models;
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
        if (screen == READER && readerList != null) captureSavedReaderAnchor();
        out.putInt("screen", screen);
        out.putLong("screenBook", screenBook);
        out.putInt("bookOrigin", bookOrigin);
        out.putInt("playerOrigin", playerOrigin);
        out.putInt("readerOrigin", readerOrigin);
        out.putLong("downloadBook", downloadBook);
        out.putInt("downloadsFilter", downloadsFilter);
        out.putInt("downloadLevel", downloadLevel);
        out.putInt("downloadScope", downloadScope);
        out.putBoolean("downloadWifi", downloadWifi);
        out.putBoolean("downloadCharging", downloadCharging);
        out.putString("sheetId", sheetId);
        out.putInt("sheetReturn", sheetReturn);
        out.putStringArrayList("sheetParents", new ArrayList<>(sheetParents));
        out.putLong("sheetBookId", sheetBook == null ? -1 : sheetBook.id);
        out.putLong("pendingMusicBook", pendingMusicBook);
        out.putBoolean("readerChromeHidden", readerChromeHidden);
        out.putBoolean("readerFollow", readerFollow);
        out.putLong("savedAnchorBook", savedAnchorBook);
        out.putLong("savedAnchorChapter", savedAnchorChapter);
        out.putInt("savedAnchorPos", savedAnchorPos);
        out.putInt("savedAnchorTop", savedAnchorTop);
        out.putBoolean("savedFollowSuspended", savedFollowSuspended);
        out.putBoolean("readerRestoreSuppressed", readerRestoreSuppressed);
        out.putBoolean("pasteDraftOpen", pasteDraftOpen);
        out.putString("pasteDraftTitle", pasteDraftTitle);
        out.putString("pasteDraftText", pasteDraftText);
    }

    private void restoreState(Bundle state) {
        screen = state.getInt("screen", LIBRARY);
        screenBook = state.getLong("screenBook", 0);
        bookOrigin = state.getInt("bookOrigin", LIBRARY);
        playerOrigin = state.getInt("playerOrigin", READER);
        readerOrigin = state.getInt("readerOrigin", BOOK);
        downloadBook = state.getLong("downloadBook", 0);
        downloadsFilter = state.getInt("downloadsFilter", DOWNLOAD_FILTER_ALL);
        downloadLevel = state.getInt("downloadLevel", 1);
        downloadScope = state.getInt("downloadScope", 0);
        downloadWifi = state.getBoolean("downloadWifi", true);
        downloadCharging = state.getBoolean("downloadCharging", false);
        sheetId = state.getString("sheetId", "");
        sheetReturn = state.getInt("sheetReturn", SETTINGS);
        sheetParents.clear();
        ArrayList<String> parents = state.getStringArrayList("sheetParents");
        if (parents != null) sheetParents.addAll(parents);
        restoreSheetBookId = state.getLong("sheetBookId", -1);
        pendingMusicBook = state.getLong("pendingMusicBook", -1);
        readerChromeHidden = state.getBoolean("readerChromeHidden", false);
        readerFollow = state.getBoolean("readerFollow", true);
        savedAnchorBook = state.getLong("savedAnchorBook", -1);
        savedAnchorChapter = state.getLong("savedAnchorChapter", -1);
        savedAnchorPos = state.getInt("savedAnchorPos", -1);
        savedAnchorTop = state.getInt("savedAnchorTop", 0);
        savedFollowSuspended = state.getBoolean("savedFollowSuspended", false);
        readerRestoreSuppressed = state.getBoolean("readerRestoreSuppressed", false);
        pasteDraftOpen = state.getBoolean("pasteDraftOpen", false);
        pasteDraftTitle = state.getString("pasteDraftTitle", "");
        pasteDraftText = state.getString("pasteDraftText", "");
    }

    private AlertDialog showProgress(String title, String message) {
        if (!alive()) return null;
        AlertDialog dialog = Ui.progress(this, title, message);
        progressDialogs.add(dialog);
        return dialog;
    }

    private AlertDialog showProgress(String title, String message, String cancelLabel, Runnable onCancel) {
        if (!alive()) return null;
        final AlertDialog[] ref = new AlertDialog[1];
        ref[0] = Ui.progress(this, title, message, cancelLabel, () -> {
            if (onCancel != null) onCancel.run();
            dismissProgress(ref[0]);
        });
        progressDialogs.add(ref[0]);
        return ref[0];
    }

    private void dismissProgress(AlertDialog dialog) {
        if (dialog == null) return;
        progressDialogs.remove(dialog);
        try {
            if (dialog.isShowing()) dialog.dismiss();
        } catch (IllegalArgumentException ignored) {
            // The activity window may already be gone.
        }
    }

    private Library library() { return player == null ? null : player.library; }

    private String errorText(Throwable error) {
        String code = ErrorCodes.code(error);
        return code + " · " + ErrorCodes.message(code);
    }

    private void onPlayerChanged() {
        if (!alive()) return;
        updateMini();
        if (screen == READER && readerList == null && player != null && player.book != null) {
            show(READER);
            return;
        }
        if (screen == PLAYER && playerTitle == null && player != null && player.book != null) {
            show(PLAYER);
            return;
        }
        if (screen == READER) updateReader();
        else if (screen == PLAYER) updatePlayer();
        else if (screen == LIBRARY && player != null && player.library != null) {
            int count = player.library.books().size();
            if (libraryCount >= 0 && count != libraryCount) show(LIBRARY);
            // The shelf can render before the player restores its chapter; follow the player's clock then.
            else if (libraryProgress != null && player.chapter != null && player.chapter.id == libraryProgressChapter)
                bindReadingProgress(libraryProgress, player.chapterPositionMs(), player.chapterDurationMs());
        }
        if (pendingPlay && player != null && player.book != null && !player.loading) {
            pendingPlay = false;
            player.play();
        }
    }

    private void ensureArtwork() {
        if (player == null || player.library == null) return;
        final Playback bound = player;
        final Library lib = bound.library;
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
                else if (screen == BOOK && player != null && player.book != null) show(BOOK);
            });
        });
    }

    // ------------------------------------------------------------------- navigation

    private void show(int target) {
        if (player == null) return;
        if (screen == DOWNLOADS) handler.removeCallbacks(downloadsTicker);
        if (screen == PLAYER) handler.removeCallbacks(waveTicker);
        if (screen == BOOK && target != BOOK) chapterMetaToken++;
        if (screen == DOWNLOADS && target != DOWNLOADS) downloadsMetaToken++;
        if (screen == READER && readerList != null) {
            if (readerRestoreSuppressed) {
                clearSavedReaderAnchor();
                readerRestoreSuppressed = false;
            } else if (target == READER || (target == SETTINGS_SHEET && sheetReturn == READER)) {
                captureSavedReaderAnchor();
            } else if (target != SETTINGS_SHEET) {
                clearSavedReaderAnchor();
            }
        } else if (readerRestoreSuppressed && target != READER) {
            readerRestoreSuppressed = false;
        }
        if (screen == READER && target != READER) applyImmersive(false);
        // Back returns to where each screen was opened from, not a fixed parent.
        boolean fromTop = screen == LIBRARY || screen == DOWNLOADS || screen == BOOK;
        if (target == READER && fromTop) readerOrigin = screen;
        else if (target == PLAYER && (fromTop || screen == READER)) playerOrigin = screen;
        else if (target == BOOK && (screen == LIBRARY || screen == DOWNLOADS)) bookOrigin = screen;
        screen = target;
        applySystemBarAppearance(false);
        content.removeAllViews();
        switch (target) {
            case LIBRARY: buildLibrary(); break;
            case DOWNLOADS: buildDownloads(); break;
            case SETTINGS: buildSettings(); break;
            case BOOK: buildBook(); break;
            case READER: buildReader(); updateReader(); break;
            case PLAYER: buildPlayer(); updatePlayer(); break;
            case SETTINGS_SHEET: buildSettingsSheet(); break;
            default: buildLibrary();
        }
        updateNav();
        updateMini();
        updateChrome();
        if (target == DOWNLOADS) startDownloadsTicker();
        else if (target == PLAYER) startWaveTicker();
    }

    private void updateChrome() {
        if (mini == null || nav == null) return;
        boolean miniScreen = screen == LIBRARY || screen == DOWNLOADS;
        mini.setVisibility(!miniScreen || player == null || player.book == null ? View.GONE : View.VISIBLE);
        nav.setVisibility(screen == LIBRARY || screen == DOWNLOADS || screen == SETTINGS ? View.VISIBLE : View.GONE);
        applyChromeInsets();
    }

    /** Height of the visible bottom chrome (nav, mini player, reader dock), so snackbars sit above it. */
    int snackbarBottom() {
        View root = getWindow().getDecorView();
        int top = root.getHeight();
        int[] at = new int[2];
        for (View view : new View[]{nav, mini, readerDock, pageDock}) {
            if (view == null || !view.isShown() || view.getHeight() == 0) continue;
            view.getLocationInWindow(at);
            top = Math.min(top, at[1]);
        }
        return Math.max(root.getHeight() - top, insetBottom);
    }

    private void applyChromeInsets() {
        if (mini == null || nav == null) return;
        mini.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14),
                nav.getVisibility() == View.VISIBLE ? Ui.dp(this, 8) : Math.max(Ui.dp(this, 8), insetBottom + Ui.dp(this, 8)));
        nav.setPadding(Ui.dp(this, 14), Ui.dp(this, 5), Ui.dp(this, 14),
                Math.max(Ui.dp(this, 8), insetBottom + Ui.dp(this, 6)));
        if (screen == READER && readerList != null) applyReaderInsets();
    }

    private void addAutoRetrySetting(LinearLayout page) {
        addSwitch(page, "Tự thử lại khi dịch lỗi", "settings", "autoRetryTranslation");
        sheetNote(page, "Mọi sách · tối đa 2 lần, mỗi lần đều tính phí.");
    }

    private void addAutoFollowSetting(LinearLayout page) {
        addSwitch(page, "Cuộn theo giọng đọc", "ui", "autoFollow");
    }

    private void addSwitch(LinearLayout page, String label, String store, String key) {
        android.content.SharedPreferences prefs = getSharedPreferences(store, 0);
        LinearLayout row = Ui.row(this);
        row.setMinimumHeight(Ui.dp(this, 56));
        row.addView(Ui.text(this, label, 14, Ui.TEXT), weight());
        MixSwitch toggle = new MixSwitch(this);
        toggle.setLabel(label);
        toggle.setChecked(prefs.getBoolean(key, true));
        toggle.listener(on -> prefs.edit().putBoolean(key, on).apply());
        row.addView(toggle);
        Ui.clickable(row, toggle::performClick);
        page.addView(row);
    }

    private void updateNav() {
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

    private LinearLayout buildNav() {
        LinearLayout bar = Ui.row(this);
        bar.setBackgroundColor(0xff18181b);
        bar.setGravity(Gravity.CENTER);
        bar.addView(navItem("Thư viện", R.drawable.library, () -> show(LIBRARY)), weight());
        bar.addView(navItem("Tải xuống", R.drawable.download, () -> show(DOWNLOADS)), weight());
        bar.addView(navItem("Cài đặt", R.drawable.tune, () -> show(SETTINGS)), weight());
        return bar;
    }

    private LinearLayout navItem(String label, int icon, Runnable click) {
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

    private LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
    }

    private LinearLayout buildMini() {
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

    private void updateMini() {
        if (mini == null) return;
        if (player == null || player.book == null) {
            mini.setVisibility(View.GONE);
            return;
        }
        updateChrome();
        Library.BookRow fresh = player.library == null ? player.book : player.library.book(player.book.id);
        if (fresh == null) fresh = player.book;
        String titleText;
        if (player.chapter == null) {
            titleText = shortBookTitle(fresh);
        } else {
            String chapter = chapterShort(player.chapterTitle());
            titleText = chapter.isEmpty() ? shortBookTitle(fresh) : chapter;
        }
        miniTitle.setText(titleText);
        String narrator = player.voiceId == null || player.voiceId.isEmpty() ? ""
                : player.voiceName(player.voiceId);
        if (narrator == null || narrator.trim().isEmpty() || "No narrator".equals(narrator)) {
            narrator = fresh.author == null ? "" : fresh.author.trim();
        }
        if (narrator == null || narrator.trim().isEmpty()) narrator = shortBookTitle(fresh);
        long position = player.chapter == null ? 0 : player.chapterPositionMs();
        long total = player.chapter == null ? 0 : player.chapterDurationMs();
        if (total <= 0 && player.chapter != null && player.library != null) {
            total = Durations.chapter(player.library, player.chapter);
        }
        miniSub.setText(narrator + " · " + Ui.time(position) + " / " + Ui.time(total));
        boolean active = player.playing && !player.paused;
        miniPlay.setImageResource(active ? R.drawable.pause : R.drawable.play);
        miniPlay.setContentDescription(active ? "Tạm dừng" : "Phát");
        miniMeter.setFraction(player.chapterProgress());
    }

    // --------------------------------------------------------------------- library

    /**
     * Saved position on a chapter's timeline. The chapter loaded in the player reports its live clock
     * (it times the current passage by the narrated sentences), so every screen shows the same time.
     */
    private long chapterPosition(Library lib, Library.ChapterRow chapter, Library.ResumeRow resume) {
        if (player.chapter != null && player.chapter.id == chapter.id) return player.chapterPositionMs();
        return Durations.position(lib, chapter, resume);
    }

    private View messagePage(String message) {
        LinearLayout column = Ui.column(this);
        column.setGravity(Gravity.CENTER);
        column.setPadding(Ui.dp(this, 24), Ui.dp(this, 60), Ui.dp(this, 24), Ui.dp(this, 24));
        TextView label = Ui.text(this, message, 16, Ui.MUTED);
        label.setGravity(Gravity.CENTER);
        column.addView(label);
        return column;
    }

    private ScrollView pageScroll(LinearLayout page) {
        ScrollView scroll = Ui.scroll(this, page);
        scroll.setBackgroundColor(Ui.BG);
        return scroll;
    }

    private void addRoot(View view) {
        content.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void buildLibrary() {
        Library lib = library();
        if (lib == null) {
            addRoot(messagePage("Đang khởi động…"));
            return;
        }
        List<Library.BookRow> books = lib.books();
        libraryCount = books.size();
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);

        LinearLayout header = Ui.row(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(Ui.dp(this, 12), insetTop + Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4));
        header.setMinimumHeight(insetTop + Ui.dp(this, 58));
        SpannableString brandText = new SpannableString("ReadIt");
        brandText.setSpan(new ForegroundColorSpan(Ui.PEACH), 4, 6, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView brand = Ui.text(this, "", 28, Ui.TEXT);
        brand.setText(brandText);
        brand.setTypeface(Ui.serifTypeface(this, 640));
        brand.setLetterSpacing(-0.035f);
        brand.setSingleLine(true);
        brand.setPadding(Ui.dp(this, 8), 0, 0, 0);
        header.addView(brand, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        header.addView(Ui.icon(this, R.drawable.search, "Tìm sách", Ui.TEXT, 48, v -> searchLibrary()));
        header.addView(Ui.icon(this, R.drawable.add, "Thêm sách", Ui.TEXT, 48, v -> importMenu()));
        root.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout page = Ui.column(this);
        page.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), Ui.dp(this, 24));
        ScrollView scroll = Ui.scroll(this, page);
        scroll.setBackgroundColor(Ui.BG);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        addRoot(root);

        int contentW = Math.max(Ui.dp(this, 200), getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 40));
        page.addView(Ui.spacer(this, 10));

        if (books.isEmpty()) {
            TextView emptyTitle = Ui.serif(this, "Kệ sách đang chờ bạn", 25, Ui.TEXT);
            emptyTitle.setTypeface(Ui.serifTypeface(this, 620));
            emptyTitle.setLetterSpacing(-0.02f);
            page.addView(emptyTitle);
            TextView emptyText = Ui.text(this, "Nhập EPUB, TXT, HTML hoặc dán liên kết để bắt đầu đọc.", 14, Ui.MUTED);
            emptyText.setLineSpacing(0, 1.15f);
            LinearLayout.LayoutParams emptyParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            emptyParams.topMargin = Ui.dp(this, 8);
            page.addView(emptyText, emptyParams);
            TextView emptyAction = Ui.button(this, "Thêm sách", R.drawable.add, true, v -> importMenu());
            LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 48));
            actionParams.topMargin = Ui.dp(this, 18);
            page.addView(emptyAction, actionParams);
            return;
        }

        Library.BookRow recent = books.get(0);
        List<Library.ChapterRow> recentChapters = lib.chapters(recent.id);
        Library.ResumeRow recentResume = lib.resume(recent.id);
        Library.ChapterRow savedChapter = recentResume == null ? null
                : chapterById(recentChapters, recentResume.chapterId);
        boolean hasResume = savedChapter != null;
        Library.ChapterRow recentChapter = hasResume ? savedChapter
                : (recentChapters.isEmpty() ? null : recentChapters.get(0));
        final Library.BookRow featureBook = recent;
        final long featureChapter = hasResume ? savedChapter.id : 0;

        TextView continueTitle = Ui.sans(this, hasResume ? "Đọc tiếp" : "Sách gần đây", 19, Ui.TEXT, 760);
        continueTitle.setLetterSpacing(-0.01f);
        page.addView(continueTitle);

        LinearLayout feature = Ui.row(this);
        feature.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams featureParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        featureParams.topMargin = Ui.dp(this, 10);
        featureParams.bottomMargin = Ui.dp(this, 14);
        page.addView(feature, featureParams);

        int coverW = Math.max(Ui.dp(this, 88), Math.min(Ui.dp(this, 140), Math.round(contentW * 0.38f)));
        int coverH = Math.round(coverW / 0.695f);
        View cover = Ui.cover(this, recent, toDp(coverW), toDp(coverH), 10);
        cover.setContentDescription("Chi tiết " + shortBookTitle(recent));
        cover.setOnClickListener(v -> {
            screenBook = featureBook.id;
            show(BOOK);
        });
        feature.addView(cover, new LinearLayout.LayoutParams(coverW, coverH));

        LinearLayout info = Ui.column(this);
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        infoParams.leftMargin = Ui.dp(this, 16);
        feature.addView(info, infoParams);

        String byline = bookAuthorLine(recent);
        if (!byline.isEmpty()) info.addView(Ui.text(this, byline, 12, Ui.MUTED));

        TextView featureTitle = Ui.serif(this, shortBookTitle(recent), 20, Ui.TEXT);
        featureTitle.setTypeface(Ui.serifTypeface(this, 640));
        featureTitle.setLetterSpacing(-0.02f);
        featureTitle.setMaxLines(2);
        featureTitle.setEllipsize(TextUtils.TruncateAt.END);
        featureTitle.setLineSpacing(Ui.dp(this, 1), 1.12f);
        featureTitle.setPadding(0, Ui.dp(this, 3), 0, Ui.dp(this, 4));
        info.addView(featureTitle);

        String chapterLine = "Chưa có chương";
        if (recentChapter != null) {
            String display = chapterDisplay(recentChapter.title);
            chapterLine = display.isEmpty() ? recentChapter.title : display;
        }
        if (chapterLine != null && !chapterLine.trim().equalsIgnoreCase(shortBookTitle(recent).trim())) {
            TextView chapterView = Ui.text(this, chapterLine, 12, Ui.MUTED);
            chapterView.setSingleLine(true);
            chapterView.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(chapterView);
        }

        long position = hasResume ? chapterPosition(lib, savedChapter, recentResume) : 0;
        long total = recentChapter == null ? 0 : Durations.chapter(lib, recentChapter);
        LinearLayout progress = readingProgress(position, total);
        libraryProgress = progress;
        libraryProgressChapter = hasResume ? savedChapter.id : -1;
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        progressParams.topMargin = Ui.dp(this, 8);
        progressParams.bottomMargin = Ui.dp(this, 10);
        info.addView(progress, progressParams);

        TextView readButton = Ui.button(this, hasResume ? "Đọc tiếp" : "Bắt đầu đọc",
                R.drawable.book_open, true, v -> read(featureBook.id, featureChapter));
        info.addView(readButton, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 48)));

        String sort = getSharedPreferences("ui", 0).getString("librarySort", "recent");
        String sortName = "title".equals(sort) ? "Tên sách" : "author".equals(sort) ? "Tác giả" : "Gần đây";

        LinearLayout cap = Ui.row(this);
        cap.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams capParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        capParams.topMargin = Ui.dp(this, 6);
        capParams.bottomMargin = Ui.dp(this, 4);
        page.addView(cap, capParams);
        TextView shelfTitle = Ui.sans(this, "Trên kệ", 19, Ui.TEXT, 760);
        shelfTitle.setLetterSpacing(-0.01f);
        cap.addView(shelfTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        LinearLayout sortButton = Ui.row(this);
        sortButton.setGravity(Gravity.CENTER_VERTICAL);
        sortButton.setMinimumHeight(Ui.dp(this, 48));
        sortButton.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 6), 0);
        sortButton.setBackground(Ui.ripple(this, Color.TRANSPARENT, 12));
        sortButton.setContentDescription("Sắp xếp sách: " + sortName);
        TextView sortLabel = Ui.text(this, sortName, 13, Ui.PEACH);
        sortLabel.setTypeface(Ui.sans(this, 650));
        sortLabel.setSingleLine(true);
        sortButton.addView(sortLabel);
        ImageView sortIcon = new ImageView(this);
        sortIcon.setImageResource(R.drawable.tune);
        sortIcon.setColorFilter(Ui.PEACH);
        sortIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams sortIconParams = new LinearLayout.LayoutParams(Ui.dp(this, 16), Ui.dp(this, 16));
        sortIconParams.leftMargin = Ui.dp(this, 5);
        sortButton.addView(sortIcon, sortIconParams);
        sortButton.setOnClickListener(v -> sortLibrary());
        cap.addView(sortButton);

        List<Library.BookRow> shelf = new ArrayList<>(books);
        if ("title".equals(sort)) {
            Collections.sort(shelf, (a, b) -> shortBookTitle(a).compareToIgnoreCase(shortBookTitle(b)));
        } else if ("author".equals(sort)) {
            Collections.sort(shelf, (a, b) -> {
                int byAuthor = bookAuthorLine(a).compareToIgnoreCase(bookAuthorLine(b));
                return byAuthor != 0 ? byAuthor : shortBookTitle(a).compareToIgnoreCase(shortBookTitle(b));
            });
        }

        int gap = Ui.dp(this, 12);
        for (int rowStart = 0; rowStart < shelf.size(); rowStart += 3) {
            LinearLayout line = Ui.row(this);
            line.setGravity(Gravity.TOP);
            LinearLayout.LayoutParams lineParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (rowStart > 0) lineParams.topMargin = Ui.dp(this, 14);
            for (int column = 0; column < 3; column++) {
                int index = rowStart + column;
                if (index >= shelf.size()) {
                    line.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
                    continue;
                }
                View card = shelfCard(lib, shelf.get(index));
                LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                if (column > 0) cardParams.leftMargin = gap;
                line.addView(card, cardParams);
            }
            page.addView(line, lineParams);
        }
    }

    private View shelfCard(Library lib, Library.BookRow book) {
        int contentW = Math.max(Ui.dp(this, 200), getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 40));
        int cardW = Math.max(Ui.dp(this, 72), (contentW - Ui.dp(this, 24)) / 3);
        int coverH = Math.round(cardW / 0.695f);
        LinearLayout card = Ui.column(this);
        card.setBackground(Ui.ripple(this, Color.TRANSPARENT, 10));
        View cover = Ui.cover(this, book, toDp(cardW), toDp(coverH), 8);
        card.addView(cover, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, coverH));
        TextView title = Ui.sans(this, shortBookTitle(book), 12, Ui.TEXT, 650);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setLineSpacing(Ui.dp(this, 1), 1.15f);
        title.setPadding(0, Ui.dp(this, 8), 0, 0);
        card.addView(title);
        String byline = bookAuthorLine(book);
        if (!byline.isEmpty()) {
            TextView small = Ui.text(this, byline, 12, Ui.MUTED);
            small.setSingleLine(true);
            small.setEllipsize(TextUtils.TruncateAt.END);
            small.setPadding(0, Ui.dp(this, 2), 0, 0);
            card.addView(small);
        }
        card.setOnClickListener(v -> {
            screenBook = book.id;
            show(BOOK);
        });
        card.setOnLongClickListener(v -> {
            Ui.choose(this, shortBookTitle(book),
                    List.of("Đọc tiếp", "Nghe", "Chi tiết sách", "Tải xuống", "Xóa sách"), which -> {
                        if (which == 0) read(book.id, 0);
                        else if (which == 1) listenTo(book.id, 0);
                        else if (which == 2) {
                            screenBook = book.id;
                            show(BOOK);
                        } else if (which == 3) newDownload(book.id);
                        else deleteBook(book);
                    });
            return true;
        });
        return card;
    }

    private void searchLibrary() {
        Library lib = library();
        if (lib == null) return;
        final List<Library.BookRow> books = lib.books();
        if (books.isEmpty()) {
            Ui.toast(this, "Thư viện đang trống.");
            return;
        }
        LinearLayout body = Ui.column(this);
        final EditText query = Ui.sheetField(this, "Tên sách hoặc tác giả", "");
        query.setSingleLine(true);
        query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        body.addView(query, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        final LinearLayout results = Ui.column(this);
        body.addView(results, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        final AlertDialog[] sheet = new AlertDialog[1];
        final Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> {
            results.removeAllViews();
            String q = query.getText().toString().trim().toLowerCase(Locale.ROOT);
            if (q.isEmpty()) {
                TextView hint = Ui.text(this, "Nhập tên sách hoặc tác giả để tìm.", 13, Ui.MUTED);
                hint.setPadding(0, Ui.dp(this, 16), 0, Ui.dp(this, 8));
                results.addView(hint);
                return;
            }
            List<Library.BookRow> matches = new ArrayList<>();
            for (Library.BookRow book : books) {
                String haystack = (book.title + " " + (book.author == null ? "" : book.author))
                        .toLowerCase(Locale.ROOT);
                if (haystack.contains(q)) matches.add(book);
            }
            if (matches.isEmpty()) {
                TextView none = Ui.text(this, "Không tìm thấy sách phù hợp.", 13, Ui.MUTED);
                none.setPadding(0, Ui.dp(this, 16), 0, Ui.dp(this, 8));
                results.addView(none);
                return;
            }
            for (Library.BookRow book : matches) {
                LinearLayout row = Ui.row(this);
                row.setMinimumHeight(Ui.dp(this, 56));
                row.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
                row.setBackground(Ui.ripple(this, Color.TRANSPARENT, 12));
                ImageView icon = new ImageView(this);
                icon.setImageResource(R.drawable.book_open);
                icon.setColorFilter(Ui.PEACH);
                icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20)));
                LinearLayout text = Ui.column(this);
                text.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 10), 0);
                TextView name = Ui.sans(this, shortBookTitle(book), 15, Ui.TEXT, 650);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.END);
                text.addView(name);
                String byline = bookAuthorLine(book);
                if (!byline.isEmpty()) {
                    TextView sub = Ui.text(this, byline, 12, Ui.MUTED);
                    sub.setSingleLine(true);
                    sub.setEllipsize(TextUtils.TruncateAt.END);
                    text.addView(sub);
                }
                row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                ImageView chevron = new ImageView(this);
                chevron.setImageResource(R.drawable.chevron_right);
                chevron.setColorFilter(Ui.MUTED);
                chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(chevron, new LinearLayout.LayoutParams(Ui.dp(this, 16), Ui.dp(this, 16)));
                row.setOnClickListener(v -> {
                    if (sheet[0] != null) sheet[0].dismiss();
                    screenBook = book.id;
                    show(BOOK);
                });
                results.addView(row);
                View divider = new View(this);
                divider.setBackgroundColor(Ui.SHEET_LINE);
                results.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
            }
        };
        query.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(android.text.Editable s) { refresh[0].run(); }
        });
        sheet[0] = Ui.sheet(this, "Tìm sách", body);
        refresh[0].run();
    }

    private void sortLibrary() {
        final String current = getSharedPreferences("ui", 0).getString("librarySort", "recent");
        final String[] keys = {"recent", "title", "author"};
        String[] labels = {"Gần đây", "Tên sách", "Tác giả"};
        LinearLayout body = Ui.column(this);
        final AlertDialog[] sheet = new AlertDialog[1];
        for (int i = 0; i < keys.length; i++) {
            final String key = keys[i];
            LinearLayout row = Ui.row(this);
            row.setMinimumHeight(Ui.dp(this, 56));
            row.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
            row.setBackground(Ui.ripple(this, Color.TRANSPARENT, 12));
            TextView label = Ui.sans(this, labels[i], 15, key.equals(current) ? Ui.PEACH : Ui.TEXT, 650);
            row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (key.equals(current)) {
                ImageView check = new ImageView(this);
                check.setImageResource(R.drawable.check);
                check.setColorFilter(Ui.PEACH);
                check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(check, new LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18)));
            }
            row.setOnClickListener(v -> {
                getSharedPreferences("ui", 0).edit().putString("librarySort", key).apply();
                if (sheet[0] != null) sheet[0].dismiss();
                show(LIBRARY);
            });
            body.addView(row);
            if (i < keys.length - 1) {
                View divider = new View(this);
                divider.setBackgroundColor(Ui.SHEET_LINE);
                body.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
            }
        }
        sheet[0] = Ui.sheet(this, "Sắp xếp", body);
    }

    private void allBooksDialog(List<Library.BookRow> books) {
        List<String> names = new ArrayList<>();
        for (Library.BookRow book : books) names.add(shortBookTitle(book));
        Ui.choose(this, "Tất cả sách", names, which -> {
            screenBook = books.get(which).id;
            show(BOOK);
        });
    }

    private Library.ChapterRow chapterById(List<Library.ChapterRow> chapters, long id) {
        for (Library.ChapterRow chapter : chapters) if (chapter.id == id) return chapter;
        return null;
    }

    private String shortBookTitle(Library.BookRow book) {
        return book == null ? "" : Ui.shortTitle(book.title);
    }

    static String chapterDisplay(String chapter) {
        if (chapter == null) return "";
        String stripped = chapter.replaceFirst(
                "(?i)^\\s*(?:chapter|chap\\.?|ch\\.?|chương)\\s*(?:\\d+(?:\\.\\d+)?|[ivxlcdm]+)"
                        + "\\s*[:.\\-–—]\\s*", "");
        stripped = stripped.replaceFirst("^\\s*\\d+(?:\\.\\d+)?[.)]\\s+", "");
        return stripped.trim();
    }

    private static String chapterShort(String chapter) {
        String display = chapterDisplay(chapter);
        int colon = display.lastIndexOf(": ");
        if (colon > 0 && colon + 2 < display.length()) return display.substring(colon + 2).trim();
        return display;
    }

    private static String partOfChapter(String chapter) {
        if (chapter == null || chapter.isEmpty()) return "";
        int colon = chapter.indexOf(':');
        if (colon > 0) return chapter.substring(0, colon).trim();
        int space = chapter.indexOf(' ');
        return space > 0 ? chapter.substring(0, space) : chapter;
    }

    private static String bookAuthorLine(Library.BookRow book) {
        if (book == null) return "";
        String author = book.author == null ? "" : book.author.trim();
        if (!author.isEmpty()) return author;
        String title = book.title == null ? "" : book.title;
        int separator = title.lastIndexOf(" · ");
        if (separator > 0) return title.substring(0, separator).trim();
        if ("epub".equals(book.kind)) return "EPUB";
        if ("web".equals(book.kind)) return "Web";
        if ("html".equals(book.kind)) return "HTML";
        return "Văn bản";
    }

    private String spanText(long millis) {
        long minutes = millis <= 0 ? 0 : Math.max(1, Math.round(millis / 60000.0));
        if (minutes < 60) return minutes + " phút";
        long hours = minutes / 60;
        long rest = minutes % 60;
        return rest == 0 ? hours + " giờ" : hours + " giờ " + rest + " phút";
    }

    private int toDp(int px) {
        return Math.round(px / Math.max(1f, getResources().getDisplayMetrics().density));
    }

    private LinearLayout readingProgress(long position, long total) {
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

    private void bindReadingProgress(LinearLayout line, long position, long total) {
        ((TextView) line.getChildAt(0)).setText(Ui.time(position));
        ((Ui.Meter) line.getChildAt(1)).setFraction(total <= 0 ? 0f
                : Math.max(0f, Math.min(1f, position / (float) total)));
        ((TextView) line.getChildAt(2)).setText(Ui.time(total));
    }

    private void compactAction(TextView button) {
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

    private void listenTo(long bookId, long chapterId) {
        if (player == null) return;
        screenBook = bookId;
        final int origin = screen;
        boolean changed = player.loading || player.book == null || player.book.id != bookId
                || (chapterId != 0 && (player.chapter == null || player.chapter.id != chapterId));
        if (!changed) {
            show(PLAYER);
            player.play();
            return;
        }
        player.openBook(bookId, chapterId);
        final Runnable[] starter = new Runnable[1];
        final int[] attempts = {0};
        starter[0] = new Runnable() {
            @Override public void run() {
                if (!started || player == null || screen != origin || screenBook != bookId) return;
                boolean sameBook = player.book != null && player.book.id == bookId;
                if (!sameBook || player.loading) {
                    if (++attempts[0] < 150) {
                        handler.postDelayed(starter[0], 100);
                    } else if (sameBook && !player.loading) {
                        show(PLAYER);
                        player.play();
                    }
                    return;
                }
                show(PLAYER);
                player.play();
            }
        };
        handler.postDelayed(starter[0], 100);
    }

    // ------------------------------------------------------------------------ book

    private void buildBook() {
        Library lib = library();
        Library.BookRow book = lib == null ? null : lib.book(screenBook);
        if (book == null) {
            addRoot(messagePage("Sách này không còn trong thư viện."));
            return;
        }
        final int metaToken = ++chapterMetaToken;
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);
        addRoot(root);

        LinearLayout head = Ui.row(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Ui.dp(this, 10), insetTop + Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4));
        head.setMinimumHeight(insetTop + Ui.dp(this, 58));
        head.addView(Ui.icon(this, R.drawable.arrow, "Quay lại", Ui.TEXT, 48, v -> show(bookOrigin)));
        TextView headTitle = Ui.sans(this, "Chi tiết sách", 16, Ui.TEXT, 740);
        headTitle.setGravity(Gravity.CENTER);
        headTitle.setSingleLine(true);
        headTitle.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(headTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        head.addView(Ui.icon(this, R.drawable.more, "Tùy chọn sách", Ui.TEXT, 48, v -> bookMenu(book)));
        root.addView(head, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        List<Library.ChapterRow> chapters = lib.chapters(book.id);
        Library.ResumeRow resume = lib.resume(book.id);
        Library.ChapterRow current = resume == null ? (chapters.isEmpty() ? null : chapters.get(0))
                : chapterById(chapters, resume.chapterId);
        if (current == null && !chapters.isEmpty()) current = chapters.get(0);
        final long openChapterId = resume == null ? 0 : resume.chapterId;
        final long activeChapter = resume == null ? 0 : resume.chapterId;

        ListView list = new ListView(this);
        list.setBackgroundColor(Ui.BG);
        list.setDivider(new android.graphics.drawable.ColorDrawable(Ui.LINE));
        list.setDividerHeight(1);
        list.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        list.setVerticalScrollBarEnabled(false);
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), Ui.dp(this, 24));
        list.setClipToPadding(false);
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout page = Ui.column(this);

        int contentW = Math.max(Ui.dp(this, 200), getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 40));
        page.addView(Ui.spacer(this, 10));
        LinearLayout feature = Ui.row(this);
        feature.setGravity(Gravity.CENTER_VERTICAL);
        page.addView(feature, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        int coverW = Math.max(Ui.dp(this, 88), Math.min(Ui.dp(this, 140), Math.round(contentW * 0.38f)));
        int coverH = Math.round(coverW / 0.695f);
        feature.addView(Ui.cover(this, book, toDp(coverW), toDp(coverH), 10),
                new LinearLayout.LayoutParams(coverW, coverH));
        LinearLayout info = Ui.column(this);
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        infoParams.leftMargin = Ui.dp(this, 16);
        feature.addView(info, infoParams);

        String byline = bookAuthorLine(book);
        if (!byline.isEmpty()) info.addView(Ui.text(this, byline, 12, Ui.MUTED));

        TextView title = Ui.serif(this, shortBookTitle(book), 20, Ui.TEXT);
        title.setTypeface(Ui.serifTypeface(this, 640));
        title.setLetterSpacing(-0.02f);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setLineSpacing(Ui.dp(this, 1), 1.12f);
        title.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        info.addView(title);

        final int chapterCount = chapters.size();
        TextView meta = Ui.text(this, chapterCount == 0 ? "Chưa có chương" : chapterCount + " chương",
                12, Ui.MUTED);
        meta.setSingleLine(true);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(meta);

        LinearLayout progress = readingProgress(0, 0);
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        progressParams.topMargin = Ui.dp(this, 8);
        info.addView(progress, progressParams);

        LinearLayout actions = Ui.row(this);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsParams.topMargin = Ui.dp(this, 16);
        page.addView(actions, actionsParams);

        TextView readButton = Ui.button(this, "Đọc sách", R.drawable.book_open, true,
                v -> read(book.id, openChapterId));
        compactAction(readButton);
        actions.addView(readButton, new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1));

        TextView listenButton = Ui.button(this, "Nghe", R.drawable.headphone, false,
                v -> listenTo(book.id, openChapterId));
        compactAction(listenButton);
        LinearLayout.LayoutParams listenParams = new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1);
        listenParams.leftMargin = Ui.dp(this, 8);
        actions.addView(listenButton, listenParams);

        LinearLayout.LayoutParams downloadParams = new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48));
        downloadParams.leftMargin = Ui.dp(this, 4);
        actions.addView(Ui.icon(this, R.drawable.download, "Tải sách", Ui.TEXT, 48, v -> newDownload(book.id)),
                downloadParams);

        LinearLayout cap = Ui.row(this);
        cap.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams capParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        capParams.topMargin = Ui.dp(this, 20);
        capParams.bottomMargin = Ui.dp(this, 6);
        page.addView(cap, capParams);
        TextView capTitle = Ui.sans(this, "Mục lục", 19, Ui.TEXT, 760);
        capTitle.setLetterSpacing(-0.01f);
        cap.addView(capTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        cap.addView(Ui.icon(this, R.drawable.list_filter, "Tùy chọn sách", Ui.MUTED, 48, v -> bookMenu(book)));

        if (chapters.isEmpty()) {
            TextView empty = Ui.text(this, "Sách này chưa có chương nào.", 14, Ui.MUTED);
            empty.setPadding(0, Ui.dp(this, 18), 0, Ui.dp(this, 18));
            page.addView(empty);
        }

        BookChapterAdapter chapterAdapter = new BookChapterAdapter(book, chapters, activeChapter);
        list.addHeaderView(page, null, false);
        list.setAdapter(chapterAdapter);
        if (!chapters.isEmpty()) {
            loadBookChapterData(lib, book, chapters, resume, current, chapterAdapter, meta, progress,
                    activeChapter, metaToken);
        }
    }

    private static final class ChapterHolder {
        LinearLayout root;
        ImageView mark;
        TextView name, small;
        ImageButton action;
        Library.ChapterRow chapter;
    }

    private final class BookChapterAdapter extends BaseAdapter {
        private final Library.BookRow book;
        private final List<Library.ChapterRow> chapters;
        private final List<String> numbers = new ArrayList<>();
        private final long activeChapter;
        private final Map<Long, Library.ChapterCount> counts = new HashMap<>();
        private final Map<Long, Long> durations = new ConcurrentHashMap<>();
        private volatile long activePosition;

        BookChapterAdapter(Library.BookRow book, List<Library.ChapterRow> chapters, long activeChapter) {
            this.book = book;
            this.chapters = chapters;
            this.activeChapter = activeChapter;
            int ordinal = 0;
            for (Library.ChapterRow chapter : chapters) {
                if (!Chapters.isSection(chapter.title)) ordinal++;
                numbers.add(Chapters.number(chapter.title, ordinal));
            }
        }

        void setCounts(Map<Long, Library.ChapterCount> values) {
            counts.clear();
            if (values != null) counts.putAll(values);
            notifyDataSetChanged();
        }

        void putDuration(long chapterId, long duration) {
            durations.put(chapterId, duration);
        }

        void setActivePosition(long value) {
            activePosition = value;
        }

        @Override public int getCount() { return chapters.size(); }

        @Override public Object getItem(int position) { return chapters.get(position); }

        @Override public long getItemId(int position) { return chapters.get(position).id; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            ChapterHolder holder;
            if (convertView != null && convertView.getTag() instanceof ChapterHolder) {
                holder = (ChapterHolder) convertView.getTag();
                convertView = holder.root;
            } else {
                LinearLayout row = Ui.row(Reader.this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(Ui.dp(Reader.this, 59));
                row.setPadding(0, Ui.dp(Reader.this, 10), 0, Ui.dp(Reader.this, 10));
                row.setBackground(Ui.ripple(Reader.this, Color.TRANSPARENT, 12));
                ImageView mark = new ImageView(Reader.this);
                mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(mark, new LinearLayout.LayoutParams(Ui.dp(Reader.this, 20), Ui.dp(Reader.this, 20)));
                LinearLayout text = Ui.column(Reader.this);
                text.setPadding(Ui.dp(Reader.this, 12), 0, Ui.dp(Reader.this, 8), 0);
                TextView name = Ui.sans(Reader.this, "", 15, Ui.TEXT, 650);
                name.setMaxLines(2);
                name.setEllipsize(TextUtils.TruncateAt.END);
                name.setLineSpacing(Ui.dp(Reader.this, 1), 1.12f);
                text.addView(name);
                TextView small = Ui.text(Reader.this, "", 12, Ui.MUTED);
                small.setSingleLine(true);
                small.setEllipsize(TextUtils.TruncateAt.END);
                small.setPadding(0, Ui.dp(Reader.this, 3), 0, 0);
                text.addView(small);
                row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                final ChapterHolder created = new ChapterHolder();
                created.root = row;
                created.mark = mark;
                created.name = name;
                created.small = small;
                created.action = Ui.icon(Reader.this, R.drawable.download, "Tải chương", Ui.MUTED, 48,
                        v -> {
                            if (created.chapter != null) chapterDownloadMenu(book, created.chapter);
                        });
                row.addView(created.action);
                row.setTag(created);
                row.setOnClickListener(v -> {
                    if (created.chapter != null) read(book.id, created.chapter.id);
                });
                row.setOnLongClickListener(v -> {
                    if (created.chapter != null) chapterMenu(book, created.chapter);
                    return true;
                });
                holder = created;
                convertView = row;
            }
            Library.ChapterRow chapter = chapters.get(position);
            holder.chapter = chapter;
            boolean active = chapter.id == activeChapter || (player != null && player.chapter != null
                    && player.chapter.id == chapter.id && player.book != null && player.book.id == book.id);
            holder.mark.setImageResource(active ? R.drawable.waveform : R.drawable.book_open);
            holder.mark.setColorFilter(Ui.PEACH);
            String display = chapterDisplay(chapter.title);
            holder.name.setText(display.isEmpty() ? chapter.title : display);
            holder.name.setTextColor(active ? Ui.PEACH : Ui.TEXT);
            Library.ChapterCount count = counts.get(chapter.id);
            boolean hasAudio = count != null && count.audio > 0;
            boolean hasTranslation = count != null && count.translations > 0;
            String chapterNumber = numbers.get(position);
            Long durationValue = durations.get(chapter.id);
            long duration = durationValue == null ? 0 : durationValue;
            StringBuilder smallText = new StringBuilder();
            if (!chapterNumber.isEmpty()) smallText.append("Chương ").append(chapterNumber);
            if (duration > 0) {
                if (smallText.length() > 0) smallText.append(" · ");
                if (active) {
                    long currentPosition = player != null && player.chapter != null && player.chapter.id == chapter.id
                            ? player.chapterPositionMs() : activePosition;
                    long left = Math.max(0, duration - Math.max(0, currentPosition));
                    smallText.append("còn ").append(spanText(left > 0 ? left : 60000L));
                } else {
                    smallText.append(spanText(duration));
                }
            }
            if (active) {
                if (smallText.length() > 0) smallText.append(" · ");
                smallText.append("Đang đọc");
            } else if (hasAudio) {
                if (smallText.length() > 0) smallText.append(" · ");
                smallText.append("Có âm thanh");
            } else if (hasTranslation) {
                if (smallText.length() > 0) smallText.append(" · ");
                smallText.append("Đã dịch");
            }
            holder.small.setText(smallText);
            holder.small.setTextColor(active ? Ui.PEACH : Ui.MUTED);
            String chapterName = display.isEmpty() ? chapter.title : display;
            holder.action.setImageResource(hasAudio ? R.drawable.headphone
                    : hasTranslation ? R.drawable.languages : R.drawable.download);
            holder.action.setColorFilter(hasAudio || hasTranslation ? Ui.PEACH : Ui.MUTED);
            holder.action.setContentDescription((hasAudio ? "Có âm thanh" : hasTranslation ? "Đã dịch" : "Chưa tải")
                    + " · Tải " + chapterName);
            return convertView;
        }
    }

    private long resumePosition(Library lib, Library.ChapterRow chapter, Library.ResumeRow resume) {
        if (lib == null || chapter == null || resume == null || resume.chapterId != chapter.id) return 0;
        try {
            long position = Durations.positionInChapter(lib.chapterText(chapter), resume.passageIndex,
                    resume.sentenceIndex, resume.msOffset);
            return Math.max(0, Math.min(Durations.chapter(lib, chapter), position));
        } catch (IOException | RuntimeException ignored) {
            return 0;
        }
    }

    private void loadBookChapterData(final Library lib, final Library.BookRow book,
                                     final List<Library.ChapterRow> chapters, final Library.ResumeRow resume,
                                     final Library.ChapterRow current, final BookChapterAdapter adapter,
                                     final TextView meta, final LinearLayout progress,
                                     final long activeChapter, final int token) {
        io(() -> {
            if (token != chapterMetaToken) return;
            final Map<Long, Library.ChapterCount> counts = lib.chapterCounts(book.id);
            long headerDuration = 0, headerPosition = 0;
            if (current != null) {
                headerDuration = Durations.chapter(lib, current);
                if (resume != null && resume.chapterId == current.id)
                    headerPosition = resumePosition(lib, current, resume);
            }
            long activePosition = 0;
            if (resume != null) {
                Library.ChapterRow activeRow = null;
                for (Library.ChapterRow candidate : chapters) {
                    if (candidate.id == resume.chapterId) {
                        activeRow = candidate;
                        break;
                    }
                }
                if (activeRow != null) activePosition = resumePosition(lib, activeRow, resume);
            }
            final long activePositionValue = activePosition;
            final long currentPosition = headerPosition;
            final long currentDuration = headerDuration;
            post(() -> {
                if (token != chapterMetaToken || screen != BOOK || screenBook != book.id) return;
                adapter.setCounts(counts);
                adapter.setActivePosition(activePositionValue);
                long position = player != null && player.chapter != null && current != null
                        && player.chapter.id == current.id ? player.chapterPositionMs() : currentPosition;
                bindReadingProgress(progress, position, currentDuration);
            });
            long total = 0;
            int processed = 0;
            for (Library.ChapterRow chapter : chapters) {
                if (token != chapterMetaToken) return;
                long duration = Durations.chapter(lib, chapter);
                total += duration;
                adapter.putDuration(chapter.id, duration);
                processed++;
                if (processed % 40 == 0) {
                    post(() -> {
                        if (token == chapterMetaToken && screen == BOOK && screenBook == book.id)
                            adapter.notifyDataSetChanged();
                    });
                }
            }
            final long totalDuration = total;
            post(() -> {
                if (token != chapterMetaToken || screen != BOOK || screenBook != book.id) return;
                adapter.notifyDataSetChanged();
                meta.setText(chapters.size() + " chương · " + spanText(totalDuration));
            });
        });
    }

    private void chapterMenu(Library.BookRow book, Library.ChapterRow chapter) {
        List<String> items = List.of("Đọc chương này", "Nghe chương này", "Tải bản dịch chương này",
                "Tải sách nói chương này");
        String label = chapterDisplay(chapter.title);
        Ui.choose(this, label.isEmpty() ? chapter.title : label, items, which -> {
            if (which == 0) read(book.id, chapter.id);
            else if (which == 1) listenTo(book.id, chapter.id);
            else downloadChapter(book, chapter, which == 2 ? Downloads.TRANSLATED : Downloads.AUDIOBOOK);
        });
    }

    private void chapterDownloadMenu(Library.BookRow book, Library.ChapterRow chapter) {
        String label = chapterDisplay(chapter.title);
        Ui.choose(this, label.isEmpty() ? chapter.title : label,
                List.of("Tải bản dịch chương này", "Tải sách nói chương này"),
                which -> downloadChapter(book, chapter, which == 0 ? Downloads.TRANSLATED : Downloads.AUDIOBOOK));
    }

    private void downloadChapter(Library.BookRow book, Library.ChapterRow chapter, String level) {
        if (player.gemini == null || !player.gemini.configured()) {
            Ui.toast(this, "Cần khóa Gemini: Cài đặt → Gemini API.");
            return;
        }
        android.content.SharedPreferences prefs = getSharedPreferences("settings", 0);
        Downloads.start(this, player.library, book.id, level, Downloads.chapterScope(chapter.id),
                prefs.getBoolean("downloadWifi", true), prefs.getBoolean("downloadCharging", false));
        Ui.toast(this, "Đã thêm vào hàng đợi tải.");
    }

    private void bookMenu(Library.BookRow book) {
        List<String> items = new ArrayList<>(List.of("Cài đặt sách", "Dấu trang và ghi chú", "Thuật ngữ",
                "Phát âm tên riêng", "Tải sách này", "Model giọng đọc"));
        boolean hasNext = !player.library.nextUrl(book.id).isEmpty();
        if (hasNext) items.add("Tải chương tiếp theo");
        items.add("Xóa sách");
        Ui.choose(this, "Tùy chọn sách", items, which -> {
            if (which == 0) openBookSheet("book", book, BOOK);
            else if (which == 1) bookmarksDialog(book);
            else if (which == 2) openBookSheet("glossary", book, BOOK);
            else if (which == 3) openBookSheet("names", book, BOOK);
            else if (which == 4) newDownload(book.id);
            else if (which == 5) openBookSheet("models", book, BOOK);
            else if (hasNext && which == 6) fetchNext(book);
            else if (which == (hasNext ? 7 : 6)) deleteBook(book);
        });
    }

    private void fetchNext(Library.BookRow book) {
        if (player == null || player.library == null) return;
        final Library lib = player.library;
        runOperation("Đang tải chương tiếp theo", "Đang tải chương tiếp theo…", false, null,
                op -> Importer.addNextChapter(lib, book),
                (activity, result, op) -> {
                    if (result == null) Ui.toast(activity, "Không có chương tiếp theo.");
                    activity.show(BOOK);
                    return false;
                },
                (activity, error) -> Ui.toast(activity, activity.errorText(error)));
    }

    private void deleteBook(Library.BookRow book) {
        String name = shortBookTitle(book);
        Ui.confirm(this, "Xóa " + name + "?",
                "Sách, bản dịch và âm thanh của sách sẽ bị xóa.", "Xóa", () -> {
                    if (player == null || player.library == null) return;
                    final Library lib = player.library;
                    final long bookId = book.id;
                    final android.content.Context app = getApplicationContext();
                    if (player.book != null && player.book.id == bookId) player.closeBook();
                    runOperation("Đang xóa sách", "Đang xóa " + name + "…", false, null,
                            op -> {
                                for (Library.JobRow job : lib.jobs()) {
                                    if (job.bookId == bookId) Downloads.cancel(app, lib, job.id);
                                }
                                lib.deleteBook(bookId);
                                return null;
                            },
                            (activity, result, op) -> {
                                if (activity.screen == READER
                                        && (activity.player == null || activity.player.book == null))
                                    activity.show(LIBRARY);
                                else if (activity.screen == BOOK && activity.screenBook == bookId)
                                    activity.show(LIBRARY);
                                else if (activity.screen == LIBRARY || activity.screen == DOWNLOADS)
                                    activity.show(activity.screen);
                                Ui.toast(activity, "Đã xóa sách.");
                                return false;
                            },
                            (activity, error) -> Ui.toast(activity, activity.errorText(error)));
                });
    }

    private void read(long bookId, long chapterId) {
        if (player == null) return;
        screenBook = bookId;
        boolean changed = player.book == null || player.book.id != bookId
                || (chapterId != 0 && (player.chapter == null || player.chapter.id != chapterId));
        if (changed) player.openBook(bookId, chapterId);
        show(READER);
    }

    // ---------------------------------------------------------------------- reader

    private static final int READER_HEADER = 0, READER_PASSAGE = 1, READER_FOOTER = 2;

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

    private int passageCount() {
        return player == null || player.passages == null ? 0 : player.passages.size();
    }

    private String playerMode() {
        return player == null || player.mode == null ? Reading.ORIGINAL : player.mode;
    }

    private boolean readerLightTheme() {
        return readerTheme == Ui.THEME_LIGHT || readerTheme == Ui.THEME_SEPIA;
    }

    private int readerMutedColor() {
        return readerLightTheme() ? 0xff6b5c46 : 0xffbcb9bd;
    }

    private int readerTranslationColor() {
        return readerLightTheme() ? 0xff201d18 : 0xffddd8d5;
    }

    private int readerErrorColor() {
        return readerLightTheme() ? 0xff8a2f2f : Ui.RED;
    }

    private Reading.View safePassageView(int passage) {
        if (player == null || passage < 0) return Reading.build("", null, playerMode());
        Reading.View view = player.passageView(passage);
        return view != null ? view : Reading.build("", null, playerMode());
    }

    private boolean adapterShowsCurrentChapter() {
        return readerAdapter != null && player != null && player.book != null && player.chapter != null
                && readerAdapter.bookId == player.book.id && readerAdapter.chapterId == player.chapter.id;
    }

    private static final class CachedPassage {
        Reading.View view;
        String error;
    }

    private long currentTranslationRevision() {
        if (player == null || player.library == null) return -1;
        try {
            String value = player.library.meta("translation_revision");
            return value == null ? 0 : Long.parseLong(value);
        } catch (RuntimeException ignored) {
            return -1;
        }
    }

    private void resetPassageCache() {
        passageCache.clear();
        readerCacheBook = player != null && player.book != null ? player.book.id : -1;
        readerCacheChapter = player != null && player.chapter != null ? player.chapter.id : -1;
        readerCacheMode = playerMode();
        readerViewRevision = currentTranslationRevision();
    }

    private void ensurePassageCacheKey() {
        long bookId = player != null && player.book != null ? player.book.id : -1;
        long chapterId = player != null && player.chapter != null ? player.chapter.id : -1;
        String mode = playerMode();
        if (bookId != readerCacheBook || chapterId != readerCacheChapter || !mode.equals(readerCacheMode)) {
            passageCache.clear();
            readerCacheBook = bookId;
            readerCacheChapter = chapterId;
            readerCacheMode = mode;
        }
    }

    private boolean refreshPassageRevision() {
        long revision = currentTranslationRevision();
        boolean changed = revision != readerViewRevision;
        if (changed) {
            readerViewRevision = revision;
            passageCache.clear();
        }
        if (!changed && readerNeedsTranslation && adapterShowsCurrentChapter()
                && player != null && passageCount() > 0) {
            int passage = Math.max(0, Math.min(player.passageIndex, passageCount() - 1));
            String liveError = safePassageError(passage);
            CachedPassage cached = passageCache.get(passage);
            String cachedError = cached == null ? null : cached.error;
            boolean same = liveError == null ? cachedError == null : liveError.equals(cachedError);
            if (!same) {
                passageCache.clear();
                changed = true;
            }
        }
        return changed;
    }

    private CachedPassage cachedPassage(int passage) {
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
            if (!Reading.ORIGINAL.equals(mode)) {
                try {
                    if (!player.translator.sameLanguage(player.book, player.chapter, passage))
                        translation = player.translator.existing(player.book, player.chapter, passage);
                } catch (RuntimeException ignored) {
                    translation = null;
                }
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

    private Reading.View adapterPassageView(int passage) {
        return cachedPassage(passage).view;
    }

    private String safePassageError(int passage) {
        if (player == null || passage < 0) return null;
        String error = player.passageError(passage);
        return error == null || error.isEmpty() ? null : error;
    }

    private String passageSignature(Reading.View view, String error, boolean fallback) {
        String text = view == null || view.text == null ? "" : view.text;
        boolean translated = view != null && view.translated;
        return text.hashCode() + "|" + text.length() + "|" + translated + "|" + fallback + "|"
                + (error == null ? "" : error);
    }

    private void buildReader() {
        readerAutoFollow = getSharedPreferences("ui", 0).getBoolean("autoFollow", true);
        handler.removeCallbacks(readerRefresh);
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
        if (player == null || player.book == null) {
            addRoot(messagePage("Đang mở sách…"));
            return;
        }
        if (player.chapter == null) {
            addRoot(messagePage("Đang mở chương…"));
            return;
        }
        readerTheme = Ui.theme(this);
        readerFontSize = readingSize();
        readerLineSpacing = lineSpacing();
        int background = themeBackground(readerTheme);
        readerInk = themeText(readerTheme);
        applySystemBarAppearance(readerLightTheme());
        content.setBackgroundColor(background);
        readerChromeHidden = false;
        readerBookId = player.book.id;
        readerChapterId = player.chapter.id;
        readerChapterCount = player.chapters == null ? 0 : player.chapters.size();
        readerPassageCount = passageCount();
        readerMode = playerMode();
        readerNeedsTranslation = player.needsTranslation();
        resetPassageCache();
        readerPassageIndex = player.passageIndex;
        readerSentenceIndex = player.sentenceIndex;
        readerStatusText = player.status == null ? "" : player.status;
        readerVisibleRefreshAt = 0;
        readerRetryAt = 0;
        readerCurrentSignature = "";
        readerScrollState = AbsListView.OnScrollListener.SCROLL_STATE_IDLE;
        readerDeferredUpdate = false;
        readerPlaybackActive = player.playing && !player.paused;
        final boolean suppressSaved = readerRestoreSuppressed;
        readerRestoreSuppressed = false;
        LinearLayout page = Ui.column(this);
        page.setBackgroundColor(background);
        addRoot(page);

        LinearLayout bar = Ui.row(this);
        readerTopBar = bar;
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setMinimumHeight(Ui.dp(this, 58));
        bar.setPadding(Ui.dp(this, 8), insetTop + Ui.dp(this, 4), Ui.dp(this, 8), 0);
        bar.addView(Ui.icon(this, R.drawable.arrow, "Quay lại", readerInk, 48, v -> show(readerOrigin)));
        TextView title = Ui.text(this, shortBookTitle(player.book), 16, readerInk);
        readerBookLabel = title;
        title.setTypeface(Ui.sans(this, 720));
        title.setGravity(Gravity.CENTER);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setContentDescription("Mục lục");
        title.setMinHeight(Ui.dp(this, 48));
        title.setOnClickListener(v -> chapterList());
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        bar.addView(Ui.icon(this, R.drawable.more, "Tùy chọn đọc", readerInk, 48, v -> readerMenu()));
        readerBookmark = Ui.icon(this, R.drawable.bookmark_outline, "Đánh dấu", readerInk, 48,
                v -> toggleBookmark());
        bar.addView(readerBookmark);
        updateBookmarkIcon();
        page.addView(bar);

        LinearLayout tabs = Ui.row(this);
        readerTabsBar = tabs;
        tabs.setGravity(Gravity.CENTER_VERTICAL);
        tabs.setBackground(Ui.background(this, readerLightTheme() ? 0xffe9e5da : 0xff202024, 15));
        tabs.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        tabs.setMinimumHeight(Ui.dp(this, 56));
        readerModeTabs = new TextView[3];
        String[] labels = {"Gốc", targetLabel(), "Song ngữ"};
        for (int i = 0; i < labels.length; i++) {
            final int mode = i;
            TextView tab = Ui.text(this, labels[i], 13, readerInk);
            tab.setTypeface(Ui.sans(this, 700));
            tab.setGravity(Gravity.CENTER);
            tab.setSingleLine(true);
            tab.setEllipsize(TextUtils.TruncateAt.END);
            tab.setMinHeight(Ui.dp(this, 48));
            tab.setMinWidth(Ui.dp(this, 48));
            tab.setOnClickListener(v -> setReaderMode(mode));
            readerModeTabs[i] = tab;
            LinearLayout.LayoutParams itemParams = new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1);
            itemParams.leftMargin = i == 0 ? 0 : Ui.dp(this, 2);
            itemParams.rightMargin = i == labels.length - 1 ? 0 : Ui.dp(this, 2);
            tabs.addView(tab, itemParams);
        }
        LinearLayout.LayoutParams tabParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 56));
        tabParams.leftMargin = Ui.dp(this, 20);
        tabParams.rightMargin = Ui.dp(this, 20);
        tabParams.topMargin = Ui.dp(this, 4);
        page.addView(tabs, tabParams);
        updateReaderTabs();

        final ListView list = new ListView(this);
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
        readerAdapter.setPassages(player.book.id, player.chapter.id, player.passages);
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
                    if (screen == READER && readerList == view) updateReader();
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
            if (screen == READER && readerAutoFollow && readerFollow && !readerFollowPending) {
                requestReaderFollow(false);
            }
        });
        list.setOnItemClickListener((parent, view, position, id) -> toggleReaderChrome());
        page.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        readerReturn = Ui.text(this, "Theo dòng đọc", 13, highlightColor());
        readerReturn.setTypeface(Ui.sans(this, 760));
        readerReturn.setGravity(Gravity.CENTER);
        readerReturn.setMinHeight(Ui.dp(this, 48));
        readerReturn.setMinWidth(Ui.dp(this, 48));
        readerReturn.setPadding(Ui.dp(this, 18), Ui.dp(this, 10), Ui.dp(this, 18), Ui.dp(this, 10));
        readerReturn.setBackground(Ui.ripple(this, readerLightTheme() ? 0xfffbe7d6 : 0xff412f29, 24));
        readerReturn.setContentDescription("Quay lại câu đang đọc");
        readerReturn.setVisibility(View.GONE);
        readerReturn.setOnClickListener(v -> returnToCurrent());
        LinearLayout.LayoutParams returnParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        returnParams.gravity = Gravity.CENTER_HORIZONTAL;
        returnParams.bottomMargin = Ui.dp(this, 8);
        page.addView(readerReturn, returnParams);

        int dockBg;
        if (readerTheme == Ui.THEME_LIGHT) dockBg = 0xfffffbf4;
        else if (readerTheme == Ui.THEME_SEPIA) dockBg = 0xffead8b6;
        else if (readerTheme == Ui.THEME_AMOLED) dockBg = 0xff141416;
        else dockBg = 0xff202024;
        int dockLine = readerLightTheme() ? 0xffe1d5c2 : 0xff333237;
        LinearLayout dock = Ui.column(this);
        readerDock = dock;
        dock.setBackgroundColor(dockBg);
        View border = new View(this);
        border.setBackgroundColor(dockLine);
        dock.addView(border, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        LinearLayout dockInner = Ui.column(this);
        dockInner.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16),
                insetBottom + Ui.dp(this, 12));

        ReaderDockHolder dockHolder = new ReaderDockHolder();
        int dockMuted = readerLightTheme() ? 0xff6b5c46 : Ui.MUTED;
        int accent = highlightColor();

        LinearLayout toolRow = Ui.row(this);
        toolRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout voiceHost = Ui.row(this);
        voiceHost.setGravity(Gravity.CENTER_VERTICAL);
        voiceHost.setMinimumHeight(Ui.dp(this, 48));
        voiceHost.setMinimumWidth(Ui.dp(this, 48));
        voiceHost.setPadding(0, 0, Ui.dp(this, 4), 0);
        voiceHost.setBackground(Ui.ripple(this, Color.TRANSPARENT, 12));
        voiceHost.setFocusable(true);
        voiceHost.setOnClickListener(v -> show(PLAYER));
        ImageView soundIcon = new ImageView(this);
        soundIcon.setImageResource(R.drawable.sound);
        soundIcon.setColorFilter(accent);
        LinearLayout.LayoutParams soundParams = new LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18));
        soundParams.rightMargin = Ui.dp(this, 7);
        voiceHost.addView(soundIcon, soundParams);
        readerVoice = Ui.text(this, "", 13, readerInk);
        readerVoice.setTypeface(Ui.sans(this, 700));
        readerVoice.setSingleLine(true);
        readerVoice.setEllipsize(TextUtils.TruncateAt.END);
        readerVoice.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        readerVoice.setMinHeight(Ui.dp(this, 48));
        voiceHost.addView(readerVoice, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ImageView chevron = new ImageView(this);
        chevron.setImageResource(R.drawable.chevron_right);
        chevron.setColorFilter(dockMuted);
        LinearLayout.LayoutParams chevronParams = new LinearLayout.LayoutParams(Ui.dp(this, 14), Ui.dp(this, 14));
        chevronParams.leftMargin = Ui.dp(this, 2);
        voiceHost.addView(chevron, chevronParams);
        toolRow.addView(voiceHost, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView speed = Ui.text(this, Ui.speed(player.speed), 13, accent);
        speed.setTypeface(Ui.sans(this, 700));
        speed.setGravity(Gravity.CENTER);
        speed.setSingleLine(true);
        speed.setMinWidth(Ui.dp(this, 48));
        speed.setMinHeight(Ui.dp(this, 48));
        speed.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
        speed.setBackground(Ui.ripple(this, Color.TRANSPARENT, 12));
        speed.setFocusable(true);
        speed.setOnClickListener(v -> speedDialog());
        speed.setContentDescription("Tốc độ đọc " + Ui.speed(player.speed));
        toolRow.addView(speed);

        toolRow.addView(Ui.icon(this, R.drawable.text, "Chữ và giao diện", readerInk, 48,
                v -> typographySheet()));
        ImageButton timerButton = Ui.icon(this, R.drawable.timer, "Hẹn giờ", readerInk, 48,
                v -> sleepDialog());
        dockHolder.timer = timerButton;
        toolRow.addView(timerButton);
        dockInner.addView(toolRow);

        LinearLayout progress = Ui.row(this);
        progress.setGravity(Gravity.CENTER_VERTICAL);
        progress.setMinimumHeight(Ui.dp(this, 48));
        progress.setBackground(Ui.ripple(this, Color.TRANSPARENT, 12));
        progress.setFocusable(true);
        progress.setContentDescription("Mở trình phát");
        progress.setOnClickListener(v -> show(PLAYER));
        // A tap on the bar seeks there; the times on either side open the player.
        progress.setOnTouchListener((v, event) -> {
            if (readerMeter == null || player == null) return false;
            int slop = Ui.dp(this, 8);
            float x = event.getX();
            if (x < readerMeter.getLeft() - slop || x > readerMeter.getRight() + slop) return false;
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                float fraction = Math.max(0f, Math.min(1f,
                        (x - readerMeter.getLeft()) / Math.max(1f, readerMeter.getWidth())));
                readerMeter.setFraction(fraction);
                explicitReaderTransport(() -> player.seekChapterFraction(fraction));
            }
            return true;
        });
        TextView elapsed = Ui.text(this, "00:00", 12, dockMuted);
        elapsed.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        elapsed.setMinWidth(Ui.dp(this, 44));
        progress.addView(elapsed);
        readerMeter = Ui.meter(this, 4);
        LinearLayout.LayoutParams meterParams = new LinearLayout.LayoutParams(0, Ui.dp(this, 4), 1);
        meterParams.leftMargin = Ui.dp(this, 10);
        meterParams.rightMargin = Ui.dp(this, 10);
        progress.addView(readerMeter, meterParams);
        readerTime = Ui.text(this, "00:00", 12, dockMuted);
        readerTime.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        readerTime.setMinWidth(Ui.dp(this, 44));
        progress.addView(readerTime);
        dockInner.addView(progress);

        LinearLayout transport = Ui.row(this);
        transport.setGravity(Gravity.CENTER);
        transport.setPadding(0, Ui.dp(this, 6), 0, 0);
        transport.addView(Ui.icon(this, R.drawable.previous, "Câu trước", readerInk, 48,
                v -> explicitReaderTransport(() -> player.previousSentence())));
        transport.addView(readerSeekControl(10, false, readerInk,
                () -> explicitReaderTransport(() -> player.skipSeconds(-10))));
        readerPlay = readerLightTheme()
                ? Ui.circleIcon(this, R.drawable.play, "Phát", Color.WHITE, LIGHT_ACCENT, 64, v -> toggleReaderPlayback())
                : Ui.circleIcon(this, R.drawable.play, "Phát", Ui.PEACH_INK, Ui.PEACH, 64, v -> toggleReaderPlayback());
        LinearLayout.LayoutParams playParams = new LinearLayout.LayoutParams(Ui.dp(this, 64), Ui.dp(this, 64));
        playParams.leftMargin = Ui.dp(this, 4);
        playParams.rightMargin = Ui.dp(this, 4);
        transport.addView(readerPlay, playParams);
        transport.addView(readerSeekControl(30, true, readerInk,
                () -> explicitReaderTransport(() -> player.skipSeconds(30))));
        transport.addView(Ui.icon(this, R.drawable.next, "Câu sau", readerInk, 48,
                v -> explicitReaderTransport(() -> player.nextSentence())));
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
        if (player.passageIndex >= 0 && player.passageIndex < passageCount()) {
            readerCurrentSignature = currentPassageSignature(readerMode, readerNeedsTranslation);
        }
        whenReaderLaidOut(list, () -> {
            if (readerList != list || screen != READER || player == null || player.book == null
                    || player.chapter == null) return;
            boolean restored = !suppressSaved && savedBook == player.book.id
                    && savedChapter == player.chapter.id && savedPos >= 0 && readerAdapter != null;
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
    }

    private View readerHeaderView(View convertView) {
        ReaderHeaderHolder holder;
        if (convertView != null && convertView.getTag() instanceof ReaderHeaderHolder) {
            holder = (ReaderHeaderHolder) convertView.getTag();
        } else {
            LinearLayout root = Ui.column(this);
            root.setPadding(Ui.dp(this, 20), Ui.dp(this, 10), Ui.dp(this, 20), Ui.dp(this, 14));
            TextView chapter = Ui.serif(this, "", 26, readerInk);
            chapter.setTypeface(Ui.serifTypeface(this, 680));
            chapter.setLetterSpacing(-0.02f);
            chapter.setLineSpacing(Ui.dp(this, 4), 1.15f);
            root.addView(chapter);
            TextView status = Ui.text(this, "", 12, highlightColor());
            status.setPadding(0, Ui.dp(this, 8), 0, 0);
            status.setVisibility(View.GONE);
            root.addView(status);
            LinearLayout banner = Ui.column(this);
            banner.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
            banner.setBackground(readerWarningBackground());
            TextView bannerText = Ui.text(this, "", 13.5f, readerInk);
            bannerText.setLineSpacing(0, 1.15f);
            banner.addView(bannerText);
            TextView bannerAction = designButton("Dịch chương này", R.drawable.languages, 1, v -> {
                if (player != null) player.translateChapter();
            });
            LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            actionParams.topMargin = Ui.dp(this, 10);
            banner.addView(bannerAction, actionParams);
            banner.setVisibility(View.GONE);
            LinearLayout.LayoutParams bannerParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bannerParams.topMargin = Ui.dp(this, 12);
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
        holder.chapter.setText(player != null && player.chapter != null ? player.chapter.title : "");
        holder.chapter.setTextColor(readerInk);
        String status = readerStatusText == null ? "" : readerStatusText;
        holder.status.setText(status);
        holder.status.setTextColor(highlightColor());
        holder.status.setVisibility(status.isEmpty() ? View.GONE : View.VISIBLE);
        bindTranslationBanner(holder);
        return convertView;
    }

    /** Explains why a translated mode shows the original, and offers to translate without playing. */
    private void bindTranslationBanner(ReaderHeaderHolder holder) {
        boolean translating = player != null && player.translatingChapter();
        double[] gap = !translating && player != null && readerNeedsTranslation
                && !(player.playing && !player.paused) ? player.chapterTranslationGap() : null;
        if (!translating && (gap == null || gap[0] < 1)) {
            holder.banner.setVisibility(View.GONE);
            return;
        }
        holder.bannerText.setText(translating ? "Đang dịch chương này…"
                : "Chương này chưa dịch · " + (int) gap[0] + " đoạn · ~" + Ui.money(gap[1]));
        holder.bannerText.setTextColor(readerInk);
        holder.bannerAction.setVisibility(translating ? View.GONE : View.VISIBLE);
        holder.banner.setVisibility(View.VISIBLE);
    }

    private View readerFooterView(View convertView) {
        ReaderFooterHolder holder;
        if (convertView != null && convertView instanceof LinearLayout
                && convertView.getTag() instanceof ReaderFooterHolder) {
            holder = (ReaderFooterHolder) convertView.getTag();
        } else {
            LinearLayout root = Ui.column(this);
            root.setPadding(Ui.dp(this, 20), Ui.dp(this, 18), Ui.dp(this, 20), Ui.dp(this, 28));
            holder = new ReaderFooterHolder();
            holder.end = Ui.serif(this, "", 20, readerInk);
            holder.end.setTypeface(Ui.serifTypeface(this, 650));
            holder.end.setGravity(Gravity.CENTER);
            root.addView(holder.end);
            holder.detail = Ui.text(this, "", 13, readerMutedColor());
            holder.detail.setGravity(Gravity.CENTER);
            holder.detail.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 14));
            root.addView(holder.detail);
            LinearLayout row = Ui.row(this);
            row.setGravity(Gravity.CENTER);
            TextView previous = readerActionButton("Chương trước", () -> {
                if (player != null) player.previousChapter();
            });
            previous.setContentDescription("Chương trước");
            TextView next = readerActionButton("Chương sau", () -> {
                if (player == null) return;
                if (readerHasNextChapter()) player.nextChapter();
                else show(BOOK);
            });
            holder.previous = previous;
            holder.next = next;
            LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1);
            left.rightMargin = Ui.dp(this, 6);
            row.addView(previous, left);
            LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1);
            right.leftMargin = Ui.dp(this, 6);
            row.addView(next, right);
            root.addView(row);
            root.setOnClickListener(v -> toggleReaderChrome());
            root.setTag(holder);
            convertView = root;
        }
        int index = player == null ? -1 : player.chapterIndex;
        List<Library.ChapterRow> chapters = player == null ? null : player.chapters;
        boolean hasNext = readerHasNextChapter();
        String nextTitle = hasNext && chapters != null && index + 1 < chapters.size()
                ? chapterDisplay(chapters.get(index + 1).title) : "";
        holder.end.setText(hasNext ? "Hết chương" : "Hết sách");
        holder.end.setTextColor(readerInk);
        holder.detail.setText(hasNext ? (nextTitle.isEmpty() ? "Chương sau sẽ được tải về." : "Tiếp theo: " + nextTitle)
                : "Bạn đã đọc đến chương cuối.");
        holder.detail.setTextColor(readerMutedColor());
        holder.previous.setEnabled(index > 0);
        holder.previous.setAlpha(index > 0 ? 1f : 0.38f);
        holder.next.setText(hasNext ? "Chương sau" : "Về trang sách");
        holder.next.setContentDescription(hasNext ? "Chương sau" : "Về trang sách");
        return convertView;
    }

    /** True when another chapter is stored, or the web source can import one. */
    private boolean readerHasNextChapter() {
        if (player == null || player.book == null || player.chapters == null) return false;
        if (player.chapterIndex + 1 < player.chapters.size()) return true;
        return !player.library.nextUrl(player.book.id).isEmpty();
    }

    private TextView readerActionButton(String label, Runnable action) {
        TextView button = Ui.text(this, label, 13.5f, readerInk);
        button.setTypeface(Ui.sans(this, 720));
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setMinHeight(Ui.dp(this, 48));
        button.setMinWidth(Ui.dp(this, 48));
        button.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        button.setBackground(Ui.ripple(this, readerLightTheme() ? 0xffebe3d4 : 0xff28272b, 14));
        button.setOnClickListener(v -> action.run());
        button.setFocusable(true);
        return button;
    }

    private View readerPassageView(int passage, View convertView) {
        PassageHolder holder;
        if (convertView != null && convertView.getTag() instanceof PassageHolder) {
            holder = (PassageHolder) convertView.getTag();
            convertView = holder.root;
        } else {
            LinearLayout root = Ui.column(this);
            root.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), Ui.dp(this, 24));
            TextView label = Ui.text(this, "Bản gốc", 12, readerMutedColor());
            label.setTypeface(Ui.sans(this, 700));
            label.setLetterSpacing(0.08f);
            label.setPadding(0, 0, 0, Ui.dp(this, 3));
            label.setVisibility(View.GONE);
            root.addView(label);
            TextView text = Ui.text(this, "", readerFontSize, readerInk);
            text.setTypeface(Ui.serifTypeface(this, 500));
            text.setLineSpacing(0, readerLineSpacing);
            text.setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE);
            text.setPadding(0, Ui.dp(this, 2), 0, 0);
            text.setLongClickable(true);
            text.setClickable(true);
            text.setFocusable(true);
            root.addView(text);
            LinearLayout errorRow = Ui.row(this);
            errorRow.setGravity(Gravity.CENTER_VERTICAL);
            errorRow.setMinimumHeight(Ui.dp(this, 48));
            errorRow.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4));
            TextView alert = Ui.text(this, "!", 16, readerErrorColor());
            alert.setTypeface(Ui.sans(this, 800));
            alert.setGravity(Gravity.CENTER);
            alert.setMinWidth(Ui.dp(this, 16));
            alert.setPadding(0, 0, Ui.dp(this, 8), 0);
            alert.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            errorRow.addView(alert);
            TextView errorCode = Ui.text(this, "", 13, readerErrorColor());
            errorCode.setTypeface(Ui.sans(this, 750));
            errorCode.setGravity(Gravity.CENTER_VERTICAL);
            errorCode.setSingleLine(true);
            errorCode.setEllipsize(TextUtils.TruncateAt.END);
            errorRow.addView(errorCode, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView retry = readerActionButton("Thử lại", () -> { });
            retry.setTextSize(13);
            retry.setTextColor(highlightColor());
            retry.setBackground(Ui.ripple(this, Color.TRANSPARENT, 12));
            retry.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
            errorRow.addView(retry, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 48)));
            errorRow.setBackground(readerWarningBackground());
            errorRow.setVisibility(View.GONE);
            LinearLayout.LayoutParams errorParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            errorParams.topMargin = Ui.dp(this, 10);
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
                if (p >= 0 && player != null) {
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
                if (p >= 0 && player != null) {
                    readerRetryAt = System.currentTimeMillis();
                    player.retryPassage(p);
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
        holder.text.setTypeface(Ui.serifTypeface(this, 500));
        holder.text.setTextColor(fallback ? readerMutedColor() : readerInk);
        holder.view = view;
        holder.label.setVisibility(fallback ? View.VISIBLE : View.GONE);
        holder.label.setTextColor(readerMutedColor());
        boolean failed = error != null;
        holder.errorRow.setVisibility(failed ? View.VISIBLE : View.GONE);
        holder.errorRow.setBackground(readerWarningBackground());
        holder.retry.setContentDescription("Thử lại đoạn " + (passage + 1));
        holder.retry.setTextColor(highlightColor());
        holder.errorCode.setTextColor(readerErrorColor());
        holder.alert.setTextColor(readerErrorColor());
        if (failed) {
            holder.errorCode.setText(error);
            holder.errorCode.setContentDescription("Lỗi " + error);
        }
        holder.signature = passageSignature(view, error, fallback);
        return convertView;
    }

    /** Darker peach that keeps the play button and progress fill readable on the light reader themes. */
    private static final int LIGHT_ACCENT = 0xffc9772f;

    private View readerSeekControl(int seconds, boolean forward, int color, Runnable action) {
        FrameLayout host = new FrameLayout(this);
        SeekControl control = new SeekControl(this, seconds, forward, color, v -> action.run());
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40));
        lp.gravity = Gravity.CENTER;
        control.setClickable(false);
        control.setFocusable(false);
        control.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        host.addView(control, lp);
        host.setClickable(true);
        host.setFocusable(true);
        host.setBackground(Ui.rippleOval(this, Color.TRANSPARENT));
        host.setContentDescription((forward ? "Tiến " : "Lùi ") + seconds + " giây");
        host.setOnClickListener(v -> action.run());
        host.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        return host;
    }

    private GradientDrawable readerWarningBackground() {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(readerLightTheme() ? 0xfffbeee2 : 0xff2a2220);
        drawable.setCornerRadius(Ui.dp(this, 16));
        drawable.setStroke(Ui.dp(this, 1), readerLightTheme() ? 0xffe2c4ad : 0xff604437);
        return drawable;
    }

    private View mixDivider() {
        View divider = new View(this);
        divider.setBackgroundColor(0xff3b393f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1);
        params.topMargin = Ui.dp(this, 12);
        params.bottomMargin = Ui.dp(this, 12);
        divider.setLayoutParams(params);
        return divider;
    }

    private int offsetAt(TextView text, float x, float y) {
        Layout layout = text.getLayout();
        if (layout == null || layout.getLineCount() <= 0) return 0;
        int line = layout.getLineForVertical((int) Math.max(0, y - text.getTotalPaddingTop()));
        line = Math.max(0, Math.min(layout.getLineCount() - 1, line));
        int offset = layout.getOffsetForHorizontal(line, Math.max(0, x - text.getTotalPaddingLeft()));
        return Math.max(0, Math.min(text.length(), offset));
    }

    private void setReaderMode(int mode) {
        if (player == null) return;
        String chosen = mode == 0 ? Reading.ORIGINAL : mode == 1 ? Reading.VIETNAMESE : Reading.BILINGUAL;
        if (!chosen.equals(playerMode())) player.setMode(chosen);
        updateReader();
    }

    private int themeBackground(int theme) {
        switch (theme) {
            case Ui.THEME_AMOLED: return 0xff000000;
            case Ui.THEME_LIGHT: return 0xfff7f2e7;
            case Ui.THEME_SEPIA: return 0xfff0e2c6;
            default: return Ui.BG;
        }
    }

    private int themeText(int theme) {
        return theme == Ui.THEME_LIGHT || theme == Ui.THEME_SEPIA ? 0xff201d18 : 0xfff2f0fa;
    }

    private int highlightColor() {
        return readerLightTheme() ? 0xff8a5a12 : 0xffffbf94;
    }

    private float readingSize() {
        return getSharedPreferences("ui", 0).getFloat("font", 18f);
    }

    private float lineSpacing() {
        return getSharedPreferences("ui", 0).getFloat("spacing", 1.25f);
    }

    private void updateReaderTabs() {
        int mode = Reading.BILINGUAL.equals(readerMode) ? 2 : Reading.VIETNAMESE.equals(readerMode) ? 1 : 0;
        boolean light = readerLightTheme();
        for (int i = 0; i < readerModeTabs.length; i++) {
            boolean on = i == mode;
            readerModeTabs[i].setTextColor(on ? (light ? 0xff7a4b18 : Ui.PEACH)
                    : (light ? 0xff6b5c46 : 0xffb4afb1));
            readerModeTabs[i].setBackground(on ? Ui.background(this,
                    light ? 0xffffffff : 0xff412f29, 11) : null);
            readerModeTabs[i].setTypeface(Ui.sans(this, on ? 800 : 700));
            readerModeTabs[i].setSelected(on);
            String name = i == 0 ? "Gốc" : i == 1 ? targetLabel() : "Song ngữ";
            readerModeTabs[i].setContentDescription(name + " chế độ đọc" + (on ? ", đã chọn" : ""));
        }
        if (readerTabsBar != null) {
            readerTabsBar.setBackground(Ui.background(this, light ? 0xffe9e5da : 0xff202024, 15));
        }
    }

    private void updateReader() {
        if (readerList == null || readerAdapter == null || player == null || screen != READER) return;
        if (player.book == null || player.chapter == null) return;
        if (readerBookLabel != null) readerBookLabel.setText(shortBookTitle(player.book));
        List<String> currentPassages = player.passages == null ? Collections.emptyList() : player.passages;
        String mode = playerMode();
        boolean needs = player.needsTranslation();
        float size = readingSize();
        float spacing = lineSpacing();
        String status = player.status == null ? "" : player.status;
        int chapters = player.chapters == null ? 0 : player.chapters.size();
        boolean chapterChanged = readerBookId != player.book.id || readerChapterId != player.chapter.id
                || readerPassageCount != currentPassages.size()
                || readerAdapter.sourceList != currentPassages;
        boolean styleChanged = !mode.equals(readerMode) || size != readerFontSize
                || spacing != readerLineSpacing || needs != readerNeedsTranslation;
        boolean highlightChanged = readerPassageIndex != player.passageIndex
                || readerSentenceIndex != player.sentenceIndex;
        boolean statusChanged = !status.equals(readerStatusText);
        boolean chaptersChanged = chapters != readerChapterCount;
        long now = System.currentTimeMillis();
        boolean active = player.playing && !player.paused;
        boolean playbackStarted = active && !readerPlaybackActive;
        readerPlaybackActive = active;
        boolean retryRecent = now - readerRetryAt < READER_RETRY_REFRESH_MS;
        boolean refreshVisible = retryRecent || now - readerVisibleRefreshAt >= READER_VISIBLE_REFRESH_MS;
        if (player.passageIndex != readerBookmarkPassage) updateBookmarkIcon();
        boolean scrolling = readerScrollState != AbsListView.OnScrollListener.SCROLL_STATE_IDLE;
        if (scrolling && !chapterChanged) {
            readerDeferredUpdate = true;
        } else if (chapterChanged) {
            readerDeferredUpdate = false;
            readerStatusText = status;
            readerChapterCount = chapters;
            readerBookId = player.book.id;
            readerChapterId = player.chapter.id;
            readerPassageCount = currentPassages.size();
            readerMode = mode;
            readerNeedsTranslation = needs;
            readerFontSize = size;
            readerLineSpacing = spacing;
            updateReaderTabs();
            readerPassageIndex = player.passageIndex;
            readerSentenceIndex = player.sentenceIndex;
            readerVisibleRefreshAt = now;
            readerAdapter.setPassages(player.book.id, player.chapter.id, currentPassages);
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
                readerPassageIndex = player.passageIndex;
                readerSentenceIndex = player.sentenceIndex;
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
                    if (previousPassage != player.passageIndex) updatePassageRow(player.passageIndex);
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
            readerPlay.setContentDescription(active ? "Tạm dừng" : "Phát");
        }
        if (readerVoice != null) {
            readerVoice.setText(player.narrationName());
            readerVoice.setTextColor(readerInk);
        }
        long position = player.chapterPositionMs();
        long total = Math.max(1, player.chapterDurationMs());
        int muted = readerLightTheme() ? 0xff6b5c46 : Ui.MUTED;
        if (readerTime != null) {
            readerTime.setText(Ui.time(total));
            readerTime.setTextColor(muted);
        }
        if (readerMeter != null) {
            readerMeter.colors(readerLightTheme() ? 0xffcdbfa6 : 0xff424146,
                    readerLightTheme() ? LIGHT_ACCENT : Ui.PEACH);
            readerMeter.setFraction(player.chapterProgress());
        }
        if (readerDock != null && readerDock.getTag() instanceof ReaderDockHolder) {
            ReaderDockHolder dock = (ReaderDockHolder) readerDock.getTag();
            if (dock.elapsed != null) {
                dock.elapsed.setText(Ui.time(position));
                dock.elapsed.setTextColor(muted);
            }
            if (dock.speed != null) {
                String speed = Ui.speed(player.speed);
                dock.speed.setText(speed);
                dock.speed.setTextColor(highlightColor());
                dock.speed.setContentDescription("Tốc độ đọc " + speed);
            }
            if (dock.voiceHost != null) {
                dock.voiceHost.setContentDescription("Mở trình phát, giọng đọc " + player.narrationName());
            }
            if (dock.timer != null) {
                boolean timerOn = player.sleepMinutes() > 0 || player.sleepAtChapterEnd();
                dock.timer.setColorFilter(timerOn ? Ui.PEACH : readerInk);
                dock.timer.setContentDescription("Hẹn giờ: " + sleepLabel());
            }
        }
    }

    private void scheduleReaderRefresh(long now) {
        if (readerRefreshScheduled) return;
        long elapsed = now - readerVisibleRefreshAt;
        long delay = Math.max(1L, READER_VISIBLE_REFRESH_MS - elapsed);
        readerRefreshScheduled = true;
        handler.postDelayed(readerRefresh, delay);
    }

    private String currentPassageSignature(String mode, boolean needs) {
        if (player == null || passageCount() <= 0) return "";
        int passage = Math.max(0, Math.min(player.passageIndex, passageCount() - 1));
        CachedPassage cached = readerAdapter != null ? cachedPassage(passage) : null;
        Reading.View view = cached != null ? cached.view : safePassageView(passage);
        boolean fallback = Reading.originalFallback(view, mode, needs);
        String error = needs ? (cached != null ? cached.error : safePassageError(passage)) : null;
        return passageSignature(view, error, fallback);
    }

    private void invalidateReaderContent() {
        passageCache.clear();
        readerVisibleRefreshAt = 0;
        if (screen == READER && readerList != null) updateReader();
    }

    private void updatePassageRow(int passage) {
        if (readerAdapter == null || passage < 0 || passage >= passageCount()) return;
        View child = passageChild(passage);
        if (child != null) readerPassageView(passage, child);
    }

    private boolean visiblePassageContentChanged() {
        if (readerList == null || player == null) return false;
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

    private void refreshHeaderIfVisible() {
        if (readerList == null || readerList.getChildCount() == 0) return;
        if (readerList.getFirstVisiblePosition() != 0) return;
        View child = readerList.getChildAt(0);
        if (child == null || !(child.getTag() instanceof ReaderHeaderHolder)) return;
        ReaderHeaderHolder holder = (ReaderHeaderHolder) child.getTag();
        holder.chapter.setText(player != null && player.chapter != null ? player.chapter.title : "");
        String status = readerStatusText == null ? "" : readerStatusText;
        holder.status.setText(status);
        holder.status.setVisibility(status.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private CharSequence styled(Reading.View view, int highlightSentence, boolean originalFallback) {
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
                span.setSpan(new TypefaceSpan(Ui.sans(this, 520)), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                span.setSpan(new RelativeSizeSpan(0.833f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                span.setSpan(new ForegroundColorSpan(muted), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else {
                span.setSpan(new TypefaceSpan(Ui.serifTypeface(this, 500)), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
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

    private void suspendReaderFollow() {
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

    private void enableReaderFollow(boolean animate) {
        if (screen != READER || readerList == null || player == null) return;
        readerFollow = true;
        updateReaderReturnButton();
        requestReaderFollow(animate);
    }

    private void returnToCurrent() {
        if (player == null || readerList == null) return;
        enableReaderFollow(true);
    }

    private void toggleReaderPlayback() {
        if (player == null) return;
        boolean wasActive = player.playing && !player.paused;
        player.toggle();
        if (!wasActive && player.playing && !player.paused) enableReaderFollow(true);
    }

    private void explicitReaderTransport(Runnable action) {
        if (player == null) return;
        action.run();
        enableReaderFollow(true);
    }

    private void updateReaderReturnButton() {
        if (readerReturn == null) return;
        boolean show = (!readerAutoFollow || !readerFollow) && player != null
                && player.book != null && player.chapter != null;
        readerReturn.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void toggleReaderChrome() {
        if (screen != READER || readerList == null) return;
        int[] anchor = readerAutoFollow && readerFollow ? null : captureReaderAnchor();
        readerChromeHidden = !readerChromeHidden;
        if (readerTopBar != null) readerTopBar.setVisibility(readerChromeHidden ? View.GONE : View.VISIBLE);
        if (readerTabsBar != null) readerTabsBar.setVisibility(readerChromeHidden ? View.GONE : View.VISIBLE);
        if (readerDock != null) readerDock.setVisibility(readerChromeHidden ? View.GONE : View.VISIBLE);
        applyImmersive(readerChromeHidden);
        applyReaderInsets();
        if (readerAutoFollow && readerFollow) requestReaderFollow(false);
        else restoreReaderAnchor(anchor);
    }

    private void applyReaderInsets() {
        if (readerList == null) return;
        int top = readerChromeHidden ? insetTop : 0;
        int bottom = readerChromeHidden ? insetBottom : 0;
        boolean changed = readerList.getPaddingTop() != top || readerList.getPaddingBottom() != bottom
                || readerList.getClipToPadding() != readerChromeHidden;
        readerList.setPadding(0, top, 0, bottom);
        readerList.setClipToPadding(readerChromeHidden);
        if (readerReturn != null) {
            ViewGroup.LayoutParams raw = readerReturn.getLayoutParams();
            if (raw instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) raw;
                int margin = (readerChromeHidden ? insetBottom : 0) + Ui.dp(this, 8);
                if (lp.bottomMargin != margin) {
                    lp.bottomMargin = margin;
                    readerReturn.setLayoutParams(lp);
                }
            }
        }
        if (changed && screen == READER && readerAutoFollow && readerFollow && readerList.getHeight() > 0) {
            requestReaderFollow(false);
        }
    }

    private int[] captureReaderAnchor() {
        if (readerList == null || readerAdapter == null || readerList.getChildCount() == 0) return null;
        int first = readerList.getFirstVisiblePosition();
        View child = readerList.getChildAt(0);
        if (first < 0 || child == null) return null;
        return new int[]{first, child.getTop() - readerList.getPaddingTop()};
    }

    private void restoreReaderAnchor(int[] anchor) {
        if (anchor == null || readerList == null || readerAdapter == null) return;
        int count = readerAdapter.getCount();
        if (count <= 0) return;
        int pos = Math.max(0, Math.min(anchor[0], count - 1));
        readerList.setSelectionFromTop(pos, anchor[1]);
    }

    private void captureSavedReaderAnchor() {
        if (player == null || player.book == null || player.chapter == null || readerList == null) {
            savedAnchorPos = -1;
            return;
        }
        int[] anchor = captureReaderAnchor();
        savedAnchorBook = player.book.id;
        savedAnchorChapter = player.chapter.id;
        savedAnchorPos = anchor == null ? -1 : anchor[0];
        savedAnchorTop = anchor == null ? 0 : anchor[1];
        savedFollowSuspended = !readerFollow;
    }

    private void clearSavedReaderAnchor() {
        savedAnchorBook = -1;
        savedAnchorChapter = -1;
        savedAnchorPos = -1;
        savedAnchorTop = 0;
        savedFollowSuspended = false;
    }

    private void whenReaderLaidOut(View view, Runnable action) {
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

    /**
     * Schedules one follow pass after the list has finished laying out the current adapter data.
     * Every request bumps the token so stale layout callbacks and scroll animations cannot move
     * the list after a newer target, a manual drag or leaving the reader.
     */
    private void requestReaderFollow(final boolean animate) {
        if (!readerFollow || screen != READER || readerList == null || readerAdapter == null
                || player == null) return;
        final int token = ++readerFollowToken;
        readerFollowPending = true;
        final ListView list = readerList;
        whenReaderLaidOut(list, () -> {
            if (token != readerFollowToken || readerList != list || screen != READER || !readerFollow
                    || player == null) return;
            readerFollowPending = false;
            followCurrentNow(animate);
        });
    }

    private void cancelReaderScroll() {
        readerScrollToken++;
    }

    private void followCurrentNow(boolean animate) {
        if (!readerFollow || screen != READER || player == null || readerList == null
                || readerAdapter == null) return;
        int passage = player.passageIndex;
        int sentence = player.sentenceIndex;
        if (passage < 0 || passage >= passageCount()) return;
        cancelReaderScroll();
        if (adjustToSentence(passage, sentence, animate)) return;
        ensurePassageVisibleNow(passage, sentence);
    }

    private View passageChild(int passage) {
        if (readerList == null) return null;
        int index = (passage + 1) - readerList.getFirstVisiblePosition();
        if (index < 0 || index >= readerList.getChildCount()) return null;
        View child = readerList.getChildAt(index);
        if (child != null && child.getTag() instanceof PassageHolder
                && ((PassageHolder) child.getTag()).passage == passage) return child;
        return null;
    }

    /** Visible reading band inside the list, kept clear of padding and the controls around it. */
    private int[] visibleReadingBand() {
        if (readerList == null) return null;
        int height = readerList.getHeight();
        if (height <= 0) return null;
        int margin = Math.max(Ui.dp(this, 16), height / 12);
        int top = readerList.getPaddingTop() + margin;
        int bottom = height - readerList.getPaddingBottom() - margin;
        if (bottom <= top) {
            top = readerList.getPaddingTop();
            bottom = height - readerList.getPaddingBottom();
        }
        if (bottom <= top) return null;
        return new int[]{top, bottom};
    }

    /**
     * Bounds of the followed sentence inside one rendered passage item, including every line of
     * a multi-line sentence. Coordinates are relative to the passage item's top.
     */
    private int[] sentenceBounds(View passageView, int passage, int sentence) {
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

    private boolean adjustToSentence(int passage, int sentence, boolean animate) {
        if (readerList == null || player == null) return false;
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

    /**
     * Makes an offscreen passage measurable without scrolling to it first, then selects it with
     * the exact offset that places the followed (translated) sentence inside the reading band.
     * This avoids ListView's intermediate passage-top jump and any layout callback race.
     */
    private void ensurePassageVisibleNow(int passage, int sentence) {
        if (readerList == null || readerAdapter == null || player == null) return;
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

    /** Short bounded programmatic scroll; cancellable by touch, new targets and leaving reader. */
    private void animateReaderScrollBy(final int delta) {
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
                        || screen != READER) return;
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

    private void refreshScreen() {
        if (screen == READER) show(READER);
        else if (screen == PLAYER) show(PLAYER);
        else if (screen == SETTINGS) show(SETTINGS);
        else if (screen == SETTINGS_SHEET) show(SETTINGS_SHEET);
    }

    // ---------------------------------------------------------------------- player

    private void buildPlayer() {
        if (player == null || player.book == null) {
            addRoot(messagePage("Chưa có nội dung đang phát."));
            return;
        }
        waveChapterId = -1;
        waveAudioCount = -1;
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);
        addRoot(root);

        LinearLayout top = Ui.row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setMinimumHeight(Ui.dp(this, 58));
        top.setPadding(Ui.dp(this, 8), insetTop + Ui.dp(this, 4), Ui.dp(this, 8), 0);
        top.addView(Ui.icon(this, R.drawable.arrow, "Quay lại", Ui.TEXT, 48, v -> show(playerOrigin)));
        TextView heading = Ui.text(this, "Đang nghe", 16, Ui.TEXT);
        heading.setTypeface(Ui.sans(this, 750));
        heading.setGravity(Gravity.CENTER);
        top.addView(heading, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        top.addView(Ui.icon(this, R.drawable.more, "Tùy chọn trình phát", Ui.TEXT, 48, v -> readerMenu()));
        root.addView(top);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout page = Ui.column(this);
        page.setPadding(Ui.dp(this, 20), Ui.dp(this, 4), Ui.dp(this, 20), Ui.dp(this, 24));
        scroll.addView(page);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        float widthDp = getResources().getDisplayMetrics().widthPixels
                / Math.max(1f, getResources().getDisplayMetrics().density);
        int availableHeight = getResources().getConfiguration().screenHeightDp;
        // Leave enough vertical room for a wrapped Vietnamese title and the
        // player tool labels above the fixed read-along dock on shorter screens.
        int artBudget = Math.max(104, availableHeight - 635);
        int coverWidth = Math.min(Math.round(artBudget * 160f / 230f),
                Math.min(190, Math.round(widthDp * 0.52f)));
        int coverHeight = Math.round(coverWidth * 230f / 160f);
        View cover = Ui.cover(this, player.book, coverWidth, coverHeight, 8);
        LinearLayout.LayoutParams coverParams = new LinearLayout.LayoutParams(
                Ui.dp(this, coverWidth), Ui.dp(this, coverHeight));
        coverParams.gravity = Gravity.CENTER_HORIZONTAL;
        coverParams.topMargin = Ui.dp(this, 12);
        coverParams.bottomMargin = Ui.dp(this, 22);
        cover.setElevation(Ui.dp(this, 6));
        page.addView(cover, coverParams);

        LinearLayout name = Ui.row(this);
        name.setGravity(Gravity.TOP);
        playerTitle = Ui.serif(this, "", 26, Ui.TEXT);
        playerTitle.setTypeface(Ui.serifTypeface(this, 680));
        playerTitle.setLetterSpacing(-0.02f);
        playerTitle.setLineSpacing(Ui.dp(this, 4), 1.15f);
        playerTitle.setMaxLines(3);
        playerTitle.setEllipsize(TextUtils.TruncateAt.END);
        name.addView(playerTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        name.addView(Ui.icon(this, R.drawable.bookmark_outline, "Đánh dấu", Ui.MUTED, 48,
                v -> addBookmark(player.passageIndex, player.sentenceIndex, false)));
        page.addView(name);

        playerBook = Ui.text(this, "", 13, Ui.MUTED);
        playerBook.setPadding(0, Ui.dp(this, 6), 0, 0);
        playerBook.setSingleLine(true);
        playerBook.setEllipsize(TextUtils.TruncateAt.END);
        page.addView(playerBook);

        playerWave = new WaveView(this);
        playerWave.onSeek(fraction -> { if (player != null) player.seekChapterFraction(fraction); });
        LinearLayout.LayoutParams waveParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 50));
        waveParams.topMargin = Ui.dp(this, 16);
        page.addView(playerWave, waveParams);

        LinearLayout times = Ui.row(this);
        playerElapsed = Ui.text(this, "00:00", 12, Ui.MUTED);
        playerRemaining = Ui.text(this, "00:00", 12, Ui.MUTED);
        playerRemaining.setGravity(Gravity.END);
        times.addView(playerElapsed);
        times.addView(Ui.flexibleSpace(this));
        times.addView(playerRemaining);
        LinearLayout.LayoutParams timesParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        timesParams.topMargin = Ui.dp(this, 2);
        page.addView(times, timesParams);

        playerStatus = Ui.text(this, "", 12, Ui.PEACH);
        playerStatus.setGravity(Gravity.CENTER);
        playerStatus.setPadding(0, Ui.dp(this, 8), 0, 0);
        playerStatus.setVisibility(View.GONE);
        page.addView(playerStatus);

        LinearLayout transport = Ui.row(this);
        transport.setGravity(Gravity.CENTER);
        transport.setPadding(0, Ui.dp(this, 14), 0, 0);
        transport.addView(Ui.icon(this, R.drawable.previous, "Câu trước", Ui.TEXT, 48,
                v -> player.previousSentence()));
        transport.addView(readerSeekControl(10, false, Ui.TEXT, () -> player.skipSeconds(-10)));
        playerPlay = Ui.circleIcon(this, R.drawable.play, "Phát", Ui.PEACH_INK, Ui.PEACH, 68,
                v -> player.toggle());
        LinearLayout.LayoutParams playParams = new LinearLayout.LayoutParams(Ui.dp(this, 68), Ui.dp(this, 68));
        playParams.leftMargin = Ui.dp(this, 4);
        playParams.rightMargin = Ui.dp(this, 4);
        transport.addView(playerPlay, playParams);
        transport.addView(readerSeekControl(30, true, Ui.TEXT, () -> player.skipSeconds(30)));
        transport.addView(Ui.icon(this, R.drawable.next, "Câu sau", Ui.TEXT, 48,
                v -> player.nextSentence()));
        page.addView(transport);

        View toolsLine = new View(this);
        toolsLine.setBackgroundColor(Ui.LINE);
        LinearLayout.LayoutParams lineParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
        lineParams.topMargin = Ui.dp(this, 22);
        page.addView(toolsLine, lineParams);

        LinearLayout tools = Ui.row(this);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        tools.setPadding(0, Ui.dp(this, 10), 0, 0);
        playerSpeedTool = tool(R.drawable.gauge, Ui.speed(player.speed), v -> speedDialog());
        playerVoiceTool = tool(R.drawable.mic, "Giọng", v -> openSheet("narrator", PLAYER));
        playerMusicTool = tool(R.drawable.sound, "Âm thanh", v -> showSoundMix());
        playerTimerTool = tool(R.drawable.timer, "Hẹn giờ", v -> sleepDialog());
        tools.addView(tool(R.drawable.list_filter, "Mục lục", v -> chapterList()).view, weight());
        tools.addView(playerSpeedTool.view, weight());
        tools.addView(playerVoiceTool.view, weight());
        tools.addView(playerMusicTool.view, weight());
        tools.addView(playerTimerTool.view, weight());
        page.addView(tools);

        LinearLayout dock = Ui.column(this);
        pageDock = dock;
        dock.setBackgroundColor(Ui.PANEL2);
        View dockLine = new View(this);
        dockLine.setBackgroundColor(Ui.LINE);
        dock.addView(dockLine, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        LinearLayout dockInner = Ui.column(this);
        dockInner.setPadding(Ui.dp(this, 20), Ui.dp(this, 10), Ui.dp(this, 20),
                insetBottom + Ui.dp(this, 18));
        playerMode = Ui.text(this, modeLabel(player.mode), 12, Ui.MUTED);
        playerMode.setGravity(Gravity.CENTER);
        playerMode.setPadding(0, 0, 0, Ui.dp(this, 6));
        dockInner.addView(playerMode);
        TextView readAlong = Ui.text(this, "Đọc cùng giọng kể", 15, Ui.TEXT);
        readAlong.setTypeface(Ui.sans(this, 760));
        readAlong.setGravity(Gravity.CENTER);
        readAlong.setMinHeight(Ui.dp(this, 48));
        readAlong.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
        android.graphics.drawable.Drawable bookIcon = getDrawable(R.drawable.book_open).mutate();
        bookIcon.setTint(Ui.TEXT);
        bookIcon.setBounds(0, 0, Ui.dp(this, 19), Ui.dp(this, 19));
        readAlong.setCompoundDrawables(bookIcon, null, null, null);
        readAlong.setCompoundDrawablePadding(Ui.dp(this, 9));
        readAlong.setBackground(Ui.ripple(this, 0xff2b2a2f, 16));
        readAlong.setContentDescription("Đọc cùng giọng kể");
        readAlong.setFocusable(true);
        readAlong.setOnClickListener(v -> openReadAlong());
        final float[] downY = {0f};
        readAlong.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) downY[0] = event.getY();
            if (event.getAction() == MotionEvent.ACTION_UP && downY[0] - event.getY() > Ui.dp(this, 16)) {
                openReadAlong();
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

    private Tool tool(int icon, String label, View.OnClickListener click) {
        Tool holder = new Tool();
        holder.view = Ui.column(this);
        holder.view.setGravity(Gravity.CENTER);
        holder.view.setMinimumHeight(Ui.dp(this, 64));
        holder.view.setMinimumWidth(Ui.dp(this, 48));
        holder.view.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        holder.view.setFocusable(true);
        holder.view.setOnClickListener(click);
        holder.view.setBackground(Ui.ripple(this, Color.TRANSPARENT, 12));
        holder.icon = new ImageView(this);
        holder.icon.setImageResource(icon);
        holder.icon.setColorFilter(Ui.TEXT);
        holder.view.addView(holder.icon, new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22)));
        holder.label = Ui.text(this, label, 12, 0xffd4cfd0);
        holder.label.setTypeface(Ui.sans(this, 650));
        holder.label.setGravity(Gravity.CENTER);
        holder.label.setSingleLine(true);
        holder.label.setEllipsize(TextUtils.TruncateAt.END);
        holder.label.setPadding(0, Ui.dp(this, 6), 0, 0);
        holder.view.addView(holder.label, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        holder.view.setContentDescription(label);
        return holder;
    }

    private void setTool(Tool tool, String label, boolean active) {
        if (tool == null) return;
        tool.label.setText(label);
        int color = active ? Ui.PEACH : 0xffd4cfd0;
        tool.label.setTextColor(color);
        tool.icon.setColorFilter(active ? Ui.PEACH : Ui.TEXT);
        tool.view.setContentDescription(label + (active ? ", đang bật" : ""));
    }

    private void updatePlayer() {
        if (playerTitle == null || player == null || player.book == null || screen != PLAYER) return;
        playerTitle.setText(player.chapter == null ? player.book.title : chapterShort(player.chapterTitle()));
        String author = player.book.author == null ? "" : player.book.author.trim();
        String meta = shortBookTitle(player.book);
        if (!author.isEmpty()) {
            meta += " · " + author;
        } else {
            String part = partOfChapter(player.chapterTitle());
            if (!part.isEmpty()) meta += " · " + part;
        }
        playerBook.setText(meta);
        String status = player.status == null ? "" : player.status;
        playerStatus.setText(status);
        playerStatus.setVisibility(status.isEmpty() ? View.GONE : View.VISIBLE);
        boolean active = player.playing && !player.paused;
        playerPlay.setImageResource(active ? R.drawable.pause : R.drawable.play);
        playerPlay.setContentDescription(active ? "Tạm dừng" : "Phát");
        long position = player.chapterPositionMs();
        long total = Math.max(1, player.chapterDurationMs());
        playerElapsed.setText(Ui.time(position));
        playerElapsed.setContentDescription("Đã phát " + Ui.time(position));
        playerRemaining.setText(Ui.time(total));
        playerRemaining.setContentDescription("Tổng thời lượng " + Ui.time(total));
        playerWave.setProgress((float) position / total);
        if (playerMode != null) {
            playerMode.setText(modeLabel(player.mode));
            playerMode.setContentDescription("Chế độ đọc: " + modeLabel(player.mode));
        }
        setTool(playerSpeedTool, Ui.speed(player.speed), false);
        setTool(playerVoiceTool, "Giọng", false);
        setTool(playerMusicTool, "Âm thanh", player.musicTrackCount() > 0);
        setTool(playerTimerTool, sleepLabel(), player.sleepMinutes() > 0 || player.sleepAtChapterEnd());
        loadWaveform();
    }

    private String sleepLabel() {
        if (player == null) return "Hẹn giờ";
        if (player.sleepAtChapterEnd()) return "Hết chương";
        if (player.sleepMinutes() > 0) return player.sleepMinutes() + " phút";
        return "Hẹn giờ";
    }

    private String modeLabel(String mode) {
        if (Reading.BILINGUAL.equals(mode)) return "Song ngữ";
        if (Reading.ORIGINAL.equals(mode)) return "Gốc";
        return targetLabel();
    }

    private String targetLabel() {
        if (player == null || player.book == null) return "Tiếng Việt";
        return targetLanguageLabel(Language.target(player.library.settings(player.book)));
    }

    private static String targetLanguageLabel(String code) {
        if (Language.EN.equals(code)) return "Tiếng Anh";
        if (Language.JA.equals(code)) return "Tiếng Nhật";
        if (Language.ZH.equals(code)) return "Tiếng Trung";
        if (Language.KO.equals(code)) return "Tiếng Hàn";
        return "Tiếng Việt";
    }

    private void openReadAlong() {
        if (player == null) return;
        // Reader navigation must not change the narration language or restart playback.
        clearSavedReaderAnchor();
        readerRestoreSuppressed = true;
        show(READER);
        returnToCurrent();
    }

    private void loadWaveform() {
        if (player == null || player.chapter == null || player.library == null || waveLoading) return;
        Library.ChapterRow chapter = player.chapter;
        int count = player.library.chapterAudioCount(chapter.id);
        final long chapterId = chapter.id;
        if (waveChapterId == chapterId && waveAudioCount == count) return;
        waveLoading = true;
        final Library lib = player.library;
        io(() -> {
            float[] levels = new float[0];
            boolean loadedOk = false;
            try {
                try {
                    levels = Waveform.load(lib, chapter, 56);
                    loadedOk = true;
                } catch (RuntimeException ignored) {
                    // Keep the empty rail; the next tick can retry.
                }
            } finally {
                final float[] loaded = levels;
                final boolean loadFailed = !loadedOk;
                post(() -> {
                    waveLoading = false;
                    if (loadFailed) {
                        waveChapterId = -1;
                        waveAudioCount = -1;
                    } else {
                        waveChapterId = chapterId;
                        waveAudioCount = count;
                    }
                    if (screen == PLAYER && playerWave != null && player != null
                            && player.chapter != null && player.chapter.id == chapterId) {
                        playerWave.setLevels(loaded);
                        long position = player.chapterPositionMs();
                        playerWave.setProgress((float) position / Math.max(1, player.chapterDurationMs()));
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------- sound mix

    private void showSoundMix() {
        if (player == null || player.book == null) {
            Ui.toast(this, "Mở một cuốn sách để trộn âm thanh nền.");
            return;
        }
        if (soundDialog != null) soundDialog.dismiss();
        Library lib = player.library;
        JSONObject settings = lib.settings(player.book);
        List<String> playlist = new ArrayList<>();
        JSONArray array = settings.optJSONArray("music");
        if (array != null) for (int i = 0; i < array.length(); i++) playlist.add(array.optString(i));
        float musicVolume = (float) settings.optDouble("musicVolume", 0.25);
        final boolean[] loop = {settings.optBoolean("musicLoop", true)};

        LinearLayout body = Ui.column(this);

        TextView narrationTitle = Ui.text(this, "Giọng đọc", 16, Ui.TEXT);
        narrationTitle.setTypeface(Ui.sans(this, 760));
        narrationTitle.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 6));
        body.addView(narrationTitle);
        TextView narrationValue = Ui.text(this, Math.round(player.narrationVolume() * 100) + "%", 14, Ui.TEXT);
        narrationValue.setTypeface(Ui.sans(this, 750));
        narrationValue.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout narration = Ui.row(this);
        narration.setMinimumHeight(Ui.dp(this, 48));
        ImageView mic = new ImageView(this);
        mic.setImageResource(R.drawable.mic);
        mic.setColorFilter(Ui.PEACH);
        narration.addView(mic, new LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20)));
        SeekBar narrationSlider = Ui.slider(this, 0f, 100f, Math.round(player.narrationVolume() * 100),
                mixerVolumeListener(narrationValue, progress -> {
                    if (player != null) player.setNarrationVolume(progress / 100f);
                }));
        narrationSlider.setContentDescription("Âm lượng giọng đọc");
        narrationSlider.setMinimumHeight(Ui.dp(this, 48));
        LinearLayout.LayoutParams narrationSliderParams = new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1);
        narrationSliderParams.leftMargin = Ui.dp(this, 12);
        narrationSliderParams.rightMargin = Ui.dp(this, 12);
        narration.addView(narrationSlider, narrationSliderParams);
        narration.addView(narrationValue, new LinearLayout.LayoutParams(Ui.dp(this, 46),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        body.addView(narration);

        TextView musicTitle = Ui.text(this, "Nhạc nền", 16, Ui.TEXT);
        musicTitle.setTypeface(Ui.sans(this, 760));
        musicTitle.setPadding(0, Ui.dp(this, 18), 0, Ui.dp(this, 6));
        body.addView(musicTitle);
        TextView musicValue = Ui.text(this, Math.round(musicVolume * 100) + "%", 14, Ui.TEXT);
        musicValue.setTypeface(Ui.sans(this, 750));
        musicValue.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout musicRow = Ui.row(this);
        musicRow.setMinimumHeight(Ui.dp(this, 48));
        ImageView note = new ImageView(this);
        note.setImageResource(R.drawable.music_note);
        note.setColorFilter(Ui.PEACH);
        musicRow.addView(note, new LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20)));
        final float[] chosenVolume = {musicVolume};
        SeekBar musicSlider = Ui.slider(this, 0f, 100f, Math.round(musicVolume * 100),
                mixerVolumeListener(musicValue, progress -> {
                    chosenVolume[0] = progress / 100f;
                    if (player != null) player.setMusicVolume(chosenVolume[0]);
                }));
        musicSlider.setContentDescription("Âm lượng nhạc nền");
        musicSlider.setMinimumHeight(Ui.dp(this, 48));
        LinearLayout.LayoutParams musicSliderParams = new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1);
        musicSliderParams.leftMargin = Ui.dp(this, 12);
        musicSliderParams.rightMargin = Ui.dp(this, 12);
        musicRow.addView(musicSlider, musicSliderParams);
        musicRow.addView(musicValue, new LinearLayout.LayoutParams(Ui.dp(this, 46),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        body.addView(musicRow);

        LinearLayout duck = Ui.row(this);
        duck.setMinimumHeight(Ui.dp(this, 56));
        duck.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 4));
        LinearLayout duckText = Ui.column(this);
        TextView duckTitle = Ui.text(this, "Giảm nhạc khi đọc", 15, Ui.TEXT);
        duckTitle.setTypeface(Ui.sans(this, 720));
        duckText.addView(duckTitle);
        TextView duckSub = Ui.text(this, "Giữ giọng kể rõ hơn", 13, Ui.MUTED);
        duckText.addView(duckSub);
        duck.addView(duckText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        MixSwitch duckSwitch = new MixSwitch(this);
        duckSwitch.setLabel("Giảm nhạc khi đọc");
        duckTitle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        duckSwitch.setChecked(player.musicDucking());
        duckSwitch.listener(value -> {
            if (player != null) player.setMusicDucking(value);
        });
        duck.addView(duckSwitch, new LinearLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 48)));
        body.addView(duck);
        body.addView(mixDivider());

        LinearLayout soundtrackHead = Ui.row(this);
        soundtrackHead.setGravity(Gravity.CENTER_VERTICAL);
        soundtrackHead.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 2));
        TextView soundtrack = Ui.text(this, "Danh sách nhạc", 16, Ui.TEXT);
        soundtrack.setTypeface(Ui.sans(this, 780));
        soundtrackHead.addView(soundtrack, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView importButton = Ui.text(this, "Thêm nhạc", 14, Ui.PEACH);
        importButton.setTypeface(Ui.sans(this, 720));
        importButton.setGravity(Gravity.CENTER);
        importButton.setMinHeight(Ui.dp(this, 48));
        importButton.setMinWidth(Ui.dp(this, 48));
        importButton.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 4), 0);
        importButton.setBackground(Ui.ripple(this, Color.TRANSPARENT, 12));
        importButton.setFocusable(true);
        importButton.setContentDescription("Nhập tệp âm thanh nền");
        importButton.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("audio/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(intent, REQUEST_MUSIC);
        });
        soundtrackHead.addView(importButton);
        body.addView(soundtrackHead);
        body.addView(designButton("Chọn nhạc có sẵn", R.drawable.music_note, 0, v ->
                chooseBuiltinMusic(playlist, values -> {
                    if (player != null) player.setMusic(values, loop[0], chosenVolume[0]);
                    handler.postDelayed(this::showSoundMix, 350);
                })));

        if (playlist.isEmpty()) {
            TextView empty = Ui.text(this, "Chưa có nhạc nền. Nhập tệp âm thanh để phát cùng giọng kể.",
                    13, Ui.MUTED);
            empty.setLineSpacing(0, 1.15f);
            empty.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 12));
            body.addView(empty);
        } else {
            for (int i = 0; i < playlist.size(); i++) {
                final int index = i;
                boolean activeTrack = i == player.currentMusicIndex();
                LinearLayout track = Ui.row(this);
                track.setMinimumHeight(Ui.dp(this, 60));
                track.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
                track.setFocusable(true);
                track.setBackground(Ui.ripple(this, Color.TRANSPARENT, 10));
                ImageView icon = new ImageView(this);
                icon.setImageResource(activeTrack ? R.drawable.waveform : R.drawable.music_note);
                icon.setColorFilter(activeTrack ? Ui.PEACH : Ui.MUTED);
                track.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 21), Ui.dp(this, 21)));
                TextView name = Ui.text(this, player.musicTrackName(i), 15, activeTrack ? Ui.PEACH : Ui.TEXT);
                name.setTypeface(Ui.sans(this, 650));
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.END);
                name.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
                track.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                track.addView(Ui.icon(this, R.drawable.play, "Phát " + player.musicTrackName(i),
                        activeTrack ? Ui.PEACH : Ui.MUTED, 48, v -> {
                            if (player != null) player.playMusicTrack(index);
                            handler.postDelayed(this::showSoundMix, 300);
                        }));
                track.setContentDescription("Phát " + player.musicTrackName(i) + ", nhấn giữ để xóa");
                track.setOnClickListener(v -> {
                    if (player != null) player.playMusicTrack(index);
                    handler.postDelayed(this::showSoundMix, 300);
                });
                track.setOnLongClickListener(v -> {
                    Ui.confirm(this, "Xóa bản nhạc?", player.musicTrackName(index), "Xóa", () -> {
                        List<String> remaining = new ArrayList<>(playlist);
                        remaining.remove(index);
                        player.setMusic(remaining, loop[0], chosenVolume[0]);
                        handler.postDelayed(this::showSoundMix, 200);
                    });
                    return true;
                });
                body.addView(track);
                body.addView(mixDivider());
            }
        }

        LinearLayout loopRow = Ui.row(this);
        loopRow.setMinimumHeight(Ui.dp(this, 56));
        loopRow.setPadding(0, Ui.dp(this, 10), 0, 0);
        TextView loopLabel = Ui.text(this, "Lặp danh sách nhạc", 15, Ui.TEXT);
        loopRow.addView(loopLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        MixSwitch loopSwitch = new MixSwitch(this);
        loopSwitch.setLabel("Lặp danh sách nhạc");
        loopLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        loopSwitch.setChecked(loop[0]);
        loopSwitch.listener(value -> {
            loop[0] = value;
            if (player != null) player.setMusic(playlist, value, chosenVolume[0]);
        });
        loopRow.addView(loopSwitch, new LinearLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 48)));
        body.addView(loopRow);

        soundDialog = Ui.sheet(this, "Trộn âm thanh", body);
    }

    private void addMusicUris(List<Uri> uris) {
        if (player == null || player.book == null || player.library == null) return;
        Library.BookRow book = player.book;
        JSONObject settings = player.library.settings(book);
        List<String> values = new ArrayList<>();
        JSONArray array = settings.optJSONArray("music");
        if (array != null) for (int i = 0; i < array.length(); i++) values.add(array.optString(i));
        for (Uri uri : uris) {
            persist(uri);
            String value = uri.toString();
            if (!values.contains(value)) values.add(value);
        }
        boolean loop = settings.optBoolean("musicLoop", true);
        float volume = (float) settings.optDouble("musicVolume", 0.25);
        player.setMusic(values, loop, volume);
        handler.postDelayed(() -> {
            if (alive() && soundDialog != null && soundDialog.isShowing()) showSoundMix();
        }, 350);
    }

    private static SeekBar.OnSeekBarChangeListener mixerVolumeListener(TextView label,
                                                                       java.util.function.IntConsumer commit) {
        return new SeekBar.OnSeekBarChangeListener() {
            private boolean dragging;
            private int dragStart;

            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                label.setText(Ui.percent(progress));
                // Keyboard and accessibility actions do not send a touch-stop callback.
                if (fromUser && !dragging) commit.accept(progress);
            }

            @Override public void onStartTrackingTouch(SeekBar bar) {
                dragging = true;
                dragStart = bar.getProgress();
            }

            @Override public void onStopTrackingTouch(SeekBar bar) {
                dragging = false;
                if (bar.getProgress() != dragStart) commit.accept(bar.getProgress());
            }
        };
    }

    private void chooseBuiltinMusic(List<String> playlist, java.util.function.Consumer<List<String>> save) {
        final AlertDialog[] dialog = new AlertDialog[1];
        LinearLayout body = Ui.dialogBody(this);
        boolean[] selected = new boolean[BuiltinMusic.TRACKS.length];
        for (int i = 0; i < BuiltinMusic.TRACKS.length; i++) {
            final int index = i;
            BuiltinMusic.Track track = BuiltinMusic.TRACKS[i];
            selected[i] = playlist.contains(track.uri());
            body.addView(switchRow(track.title + " · " + track.artist, selected[i],
                    value -> selected[index] = value));
        }
        body.addView(Ui.sheetButton(this, "Lưu", 0, Ui.STYLE_PRIMARY, v -> {
            List<String> values = new ArrayList<>(playlist);
            for (int i = 0; i < BuiltinMusic.TRACKS.length; i++) {
                String uri = BuiltinMusic.TRACKS[i].uri();
                if (selected[i] && !values.contains(uri)) values.add(uri);
                else if (!selected[i]) while (values.remove(uri)) { }
            }
            dialog[0].dismiss();
            save.accept(values);
        }));
        dialog[0] = Ui.sheet(this, "Nhạc có sẵn", body);
    }

    // ------------------------------------------------------------------- downloads

    private void buildDownloads() {
        Library lib = library();
        if (lib == null) {
            addRoot(messagePage("Đang khởi động…"));
            return;
        }
        LinearLayout page = Ui.column(this);
        page.setBackgroundColor(Ui.BG);
        addRoot(page);

        LinearLayout head = Ui.row(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Ui.dp(this, 10), insetTop + Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4));
        head.setMinimumHeight(insetTop + Ui.dp(this, 58));
        head.addView(Ui.spacer(this, 1), new LinearLayout.LayoutParams(Ui.dp(this, 48), 1));
        TextView title = Ui.sans(this, "Tải xuống", 16, Ui.TEXT, 740);
        title.setGravity(Gravity.CENTER);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        head.addView(Ui.icon(this, R.drawable.add, "Tạo bản tải", Ui.TEXT, 48, v -> newDownload(null)));
        page.addView(head, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout top = Ui.column(this);
        top.setPadding(Ui.dp(this, 20), Ui.dp(this, 10), Ui.dp(this, 20), 0);
        TextView heading = Ui.sans(this, "Ngoại tuyến", 26, Ui.TEXT, 760);
        heading.setLetterSpacing(-0.03f);
        top.addView(heading);

        LinearLayout tabs = Ui.row(this);
        tabs.setBackground(Ui.background(this, Ui.PANEL, 15));
        tabs.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        String[] labels = {"Tất cả", "Đang tải"};
        for (int i = 0; i < labels.length; i++) {
            final int filter = i;
            TextView tab = Ui.text(this, labels[i], 12.5f, downloadsFilter == i ? Ui.PEACH : Ui.MUTED);
            tab.setTypeface(Ui.sans(this, 650));
            tab.setGravity(Gravity.CENTER);
            tab.setMinHeight(Ui.dp(this, 48));
            tab.setSingleLine(true);
            tab.setEllipsize(TextUtils.TruncateAt.END);
            tab.setBackground(downloadsFilter == i
                    ? Ui.ripple(this, Ui.SOFT, 12)
                    : Ui.ripple(this, Color.TRANSPARENT, 12));
            Ui.radioSemantics(tab, downloadsFilter == i);
            tab.setOnClickListener(v -> {
                downloadsFilter = filter;
                show(DOWNLOADS);
            });
            tabs.addView(tab, new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1));
        }
        LinearLayout.LayoutParams tabParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tabParams.topMargin = Ui.dp(this, 12);
        top.addView(tabs, tabParams);
        page.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        downloadsJobs = Ui.column(this);
        downloadsJobs.setPadding(Ui.dp(this, 20), Ui.dp(this, 2), Ui.dp(this, 20), Ui.dp(this, 24));
        ScrollView scroll = Ui.scroll(this, downloadsJobs);
        scroll.setFillViewport(false);
        page.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        downloadsSignature = "";
        downloadCardHolders.clear();
        offlineCardHolders.clear();
        refreshDownloads();
    }

    private void refreshDownloads() {
        if (downloadsJobs == null || player == null || screen != DOWNLOADS) return;
        Library lib = player.library;
        if (lib == null) return;
        List<Library.JobRow> jobs = lib.jobs();
        List<Library.JobRow> active = new ArrayList<>();
        Set<Long> busyBooks = new HashSet<>();
        for (Library.JobRow job : jobs) {
            if (!"done".equals(job.state)) {
                active.add(job);
                busyBooks.add(job.bookId);
            }
        }
        List<Library.BookRow> allBooks = lib.books();
        List<Library.BookRow> offline = new ArrayList<>();
        if (downloadsFilter == DOWNLOAD_FILTER_ALL) {
            for (Library.BookRow book : allBooks) if (!busyBooks.contains(book.id)) offline.add(book);
        }
        StringBuilder signature = new StringBuilder();
        signature.append(downloadsFilter).append('|');
        for (Library.JobRow job : active) signature.append(job.id).append(':').append(job.state).append(',');
        signature.append('|');
        for (Library.BookRow book : offline) signature.append(book.id).append(',');
        signature.append('|').append(active.isEmpty()).append('|').append(offline.isEmpty());
        String key = signature.toString();
        if (key.equals(downloadsSignature) && downloadsJobs.getChildCount() > 0) {
            for (Library.JobRow job : active) {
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
        downloadsStorageValue = null;
        downloadsStorageSub = null;
        downloadsStorageMeter = null;
        boolean any = false;
        if (!active.isEmpty()) {
            any = true;
            downloadsJobs.addView(downloadHeading("Đang tải"));
            for (Library.JobRow job : active) downloadsJobs.addView(downloadCard(lib, job));
        } else if (downloadsFilter == DOWNLOAD_FILTER_ACTIVE) {
            downloadsJobs.addView(downloadEmpty("Không có bản tải nào đang chạy."));
            return;
        }
        if (downloadsFilter == DOWNLOAD_FILTER_ALL) {
            downloadsJobs.addView(downloadHeading("Trên thiết bị"));
            if (!offline.isEmpty()) {
                any = true;
                for (Library.BookRow book : offline) downloadsJobs.addView(offlineCard(lib, book));
            }
            if (!any) {
                downloadsJobs.addView(downloadEmpty("Chưa có bản tải nào. Tạo bản tải để đọc ngoại tuyến."));
            }
            LinearLayout storageRow = (LinearLayout) downloadsRow(R.drawable.folder, "Dung lượng", "…",
                    "Đang tính…", v -> storageSheet(downloadsStorageUsed, downloadsStorageTotal,
                            downloadsStorageFree));
            downloadsJobs.addView(storageRow);
            try {
                StatFs stats = new StatFs(Environment.getDataDirectory().getPath());
                downloadsStorageUsed = 0;
                downloadsStorageTotal = stats.getBlockCountLong() * stats.getBlockSizeLong();
                downloadsStorageFree = stats.getAvailableBlocksLong() * stats.getBlockSizeLong();
            } catch (IllegalArgumentException ignored) {
                downloadsStorageTotal = 0;
                downloadsStorageFree = 0;
            }
            if (storageRow.getTag() instanceof RowViews) {
                RowViews views = (RowViews) storageRow.getTag();
                downloadsStorageValue = views.value;
                downloadsStorageSub = views.sub;
            }
            Ui.Meter meter = Ui.meter(this, 4);
            downloadsStorageMeter = meter;
            meter.colors(Ui.LINE, Ui.PEACH);
            LinearLayout.LayoutParams meterParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    Ui.dp(this, 4));
            meterParams.topMargin = Ui.dp(this, 2);
            meterParams.bottomMargin = Ui.dp(this, 6);
            downloadsJobs.addView(meter, meterParams);
            View divider = new View(this);
            divider.setBackgroundColor(Ui.LINE);
            downloadsJobs.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));

            boolean wifi = getSharedPreferences("settings", 0).getBoolean("downloadWifi", true);
            boolean charging = getSharedPreferences("settings", 0).getBoolean("downloadCharging", false);
            String network = (wifi ? "Wi-Fi" : "Mạng bất kỳ") + (charging ? " · khi sạc" : "");
            downloadsJobs.addView(downloadsRow(R.drawable.tune, "Tùy chọn tải", network,
                    "Mạng và sạc", v -> openSheet("downloads", DOWNLOADS)));

            if (!any) {
                TextView create = Ui.button(this, "Tạo bản tải", R.drawable.download, true,
                        v -> newDownload(null));
                LinearLayout.LayoutParams createParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 48));
                createParams.topMargin = Ui.dp(this, 14);
                downloadsJobs.addView(create, createParams);
            }
            final List<Library.BookRow> offlineSnapshot = new ArrayList<>(offline);
            final List<Library.BookRow> allSnapshot = new ArrayList<>(allBooks);
            io(() -> loadDownloadsMetadata(lib, offlineSnapshot, allSnapshot, token));
        }
    }

    private void loadDownloadsMetadata(Library lib, List<Library.BookRow> offline,
                                       List<Library.BookRow> allBooks, int token) {
        for (Library.BookRow book : offline) {
            if (token != downloadsMetaToken) return;
            List<Library.ChapterRow> chapters;
            try {
                chapters = lib.chapters(book.id);
            } catch (RuntimeException e) {
                chapters = Collections.emptyList();
            }
            String level = lib.audioCount(book.id) > 0 ? "Sách nói"
                    : lib.translationCount(book.id) > 0 ? "Bản dịch" : "Bản gốc";
            String secondText;
            try {
                secondText = level + " · " + Ui.size(lib.bookSize(book.id)) + " · " + chapters.size() + " chương";
            } catch (RuntimeException e) {
                secondText = level + " · " + chapters.size() + " chương";
            }
            long total = 0;
            for (Library.ChapterRow chapter : chapters) {
                if (token != downloadsMetaToken) return;
                total += Durations.chapter(lib, chapter);
            }
            final String secondValue = secondText;
            final long totalDuration = total;
            post(() -> {
                if (token != downloadsMetaToken || screen != DOWNLOADS) return;
                OfflineCardHolder holder = offlineCardHolders.get(book.id);
                if (holder == null) return;
                holder.first.setText(holder.baseMeta + spanText(totalDuration));
                holder.second.setText(secondValue);
            });
        }
        if (token != downloadsMetaToken) return;
        long used = 0;
        for (Library.BookRow book : allBooks) {
            if (token != downloadsMetaToken) return;
            try {
                used += lib.bookSize(book.id);
            } catch (RuntimeException ignored) {
                // A broken book entry should not block the storage summary.
            }
        }
        StatFs stats = new StatFs(Environment.getDataDirectory().getPath());
        final long finalUsed = used;
        final long totalBytes = stats.getBlockCountLong() * stats.getBlockSizeLong();
        final long freeBytes = stats.getAvailableBlocksLong() * stats.getBlockSizeLong();
        post(() -> {
            if (token != downloadsMetaToken || screen != DOWNLOADS) return;
            downloadsStorageUsed = finalUsed;
            downloadsStorageTotal = totalBytes;
            downloadsStorageFree = freeBytes;
            if (downloadsStorageValue != null) downloadsStorageValue.setText(Ui.size(finalUsed));
            if (downloadsStorageSub != null) downloadsStorageSub.setText("Còn trống " + Ui.size(freeBytes));
            if (downloadsStorageMeter != null) downloadsStorageMeter.setFraction(totalBytes <= 0 ? 0f
                    : Math.max(0f, Math.min(1f, (totalBytes - freeBytes) / (float) totalBytes)));
        });
    }

    private View downloadHeading(String label) {
        TextView heading = Ui.text(this, label, 13.5f, Ui.PEACH);
        heading.setTypeface(Ui.sans(this, 720));
        heading.setLetterSpacing(0.01f);
        heading.setPadding(0, Ui.dp(this, 20), 0, Ui.dp(this, 6));
        return heading;
    }

    private View downloadEmpty(String message) {
        TextView empty = Ui.text(this, message, 14, Ui.MUTED);
        empty.setLineSpacing(0, 1.15f);
        empty.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 14));
        return empty;
    }

    private View downloadsRow(int icon, String label, String value, String sub, View.OnClickListener click) {
        LinearLayout row = Ui.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Ui.dp(this, 59));
        row.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
        row.setBackground(Ui.ripple(this, Color.TRANSPARENT, 12));
        ImageView image = new ImageView(this);
        image.setImageResource(icon);
        image.setColorFilter(Ui.PEACH);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(image, new LinearLayout.LayoutParams(Ui.dp(this, 21), Ui.dp(this, 21)));
        LinearLayout text = Ui.column(this);
        text.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
        TextView name = Ui.sans(this, label, 15, Ui.TEXT, 600);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(name);
        TextView small = null;
        if (sub != null && !sub.isEmpty()) {
            small = Ui.text(this, sub, 12, Ui.MUTED);
            small.setSingleLine(true);
            small.setEllipsize(TextUtils.TruncateAt.END);
            small.setPadding(0, Ui.dp(this, 2), 0, 0);
            text.addView(small);
        }
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView val = null;
        if (value != null && !value.isEmpty()) {
            val = Ui.text(this, value, 12, Ui.MUTED);
            val.setSingleLine(true);
            val.setEllipsize(TextUtils.TruncateAt.END);
            val.setGravity(Gravity.END);
            val.setMaxWidth(Ui.dp(this, 120));
            row.addView(val, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        ImageView chevron = new ImageView(this);
        chevron.setImageResource(R.drawable.chevron_right);
        chevron.setColorFilter(Ui.MUTED);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams chevronParams = new LinearLayout.LayoutParams(Ui.dp(this, 16), Ui.dp(this, 16));
        chevronParams.leftMargin = Ui.dp(this, 8);
        row.addView(chevron, chevronParams);
        if (click != null) row.setOnClickListener(click);
        RowViews views = new RowViews();
        views.sub = small;
        views.value = val;
        row.setTag(views);
        return row;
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

    private void storageSheet(long used, long total, long free) {
        final AlertDialog[] sheet = new AlertDialog[1];
        LinearLayout body = Ui.column(this);
        TextView summary = Ui.text(this, "Thư viện đang dùng " + Ui.size(used) + " · Còn trống " + Ui.size(free),
                13, Ui.MUTED);
        summary.setLineSpacing(0, 1.15f);
        summary.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 12));
        body.addView(summary);
        Ui.Meter meter = Ui.meter(this, 6);
        meter.colors(Ui.LINE, Ui.PEACH);
        meter.setFraction(total <= 0 ? 0f : Math.max(0f, Math.min(1f, (total - free) / (float) total)));
        body.addView(meter, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 6)));
        body.addView(Ui.spacer(this, 12));
        body.addView(downloadsRow(R.drawable.folder, "Xuất thư viện", "", "Tạo tệp ZIP sao lưu toàn bộ thư viện",
                v -> {
                    if (sheet[0] != null) sheet[0].dismiss();
                    exportArchive();
                }));
        View divider = new View(this);
        divider.setBackgroundColor(Ui.SHEET_LINE);
        body.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        body.addView(downloadsRow(R.drawable.book_open, "Nhập bản sao lưu", "", "Gộp nội dung mới hơn từ tệp ZIP",
                v -> {
                    if (sheet[0] != null) sheet[0].dismiss();
                    importArchive();
                }));
        View divider2 = new View(this);
        divider2.setBackgroundColor(Ui.SHEET_LINE);
        body.addView(divider2, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        body.addView(downloadsRow(R.drawable.tune, "Tùy chọn tải", "", "Mạng, sạc và tạo bản tải mới",
                v -> {
                    if (sheet[0] != null) sheet[0].dismiss();
                    openSheet("downloads", DOWNLOADS);
                }));
        sheet[0] = Ui.sheet(this, "Bộ nhớ và sao lưu", body);
    }

    private View downloadCard(Library lib, Library.JobRow job) {
        Library.BookRow book = lib.book(job.bookId);
        final String state = job.state == null ? "" : job.state;
        boolean resumable = "paused".equals(state) || "failed".equals(state);
        int total = Math.max(1, job.total);
        int percent = job.total <= 0 ? 0
                : Math.max(0, Math.min(100, (int) Math.round(job.progress * 100.0 / job.total)));
        LinearLayout card = Ui.column(this);
        card.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 6));
        card.setBackground(Ui.ripple(this, Color.TRANSPARENT, 14));
        LinearLayout line = Ui.row(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setMinimumHeight(Ui.dp(this, 48));
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.download);
        mark.setColorFilter(Ui.PEACH);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        line.addView(mark, new LinearLayout.LayoutParams(Ui.dp(this, 21), Ui.dp(this, 21)));
        LinearLayout info = Ui.column(this);
        info.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
        TextView title = Ui.sans(this, book == null ? "Sách đã xóa" : shortBookTitle(book), 15, Ui.TEXT, 700);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(title);
        String detail = job.detail == null ? "" : job.detail.trim();
        String stateText;
        if ("paused".equals(state)) stateText = "Đã tạm dừng";
        else if ("failed".equals(state)) stateText = detail.isEmpty() ? "Đã dừng" : detail;
        else stateText = detail.isEmpty() ? "Đang tải" : detail;
        TextView status = Ui.text(this, stateText, 12, "failed".equals(state) ? Ui.RED : Ui.MUTED);
        status.setSingleLine(true);
        status.setEllipsize(TextUtils.TruncateAt.END);
        status.setPadding(0, Ui.dp(this, 2), 0, 0);
        info.addView(status);
        String unit = Downloads.ORIGINAL.equals(job.level) ? " chương" : " đoạn";
        TextView meta = Ui.text(this, Downloads.levelLabel(job.level) + " · " + Downloads.scopeLabel(job.scope)
                + " · " + job.progress + "/" + total + unit, 12, Ui.MUTED);
        meta.setSingleLine(true);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(meta);
        line.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        int icon = resumable ? R.drawable.play : R.drawable.pause;
        String description = resumable ? "Tiếp tục tải" : "Tạm dừng tải";
        ImageButton action = Ui.icon(this, icon, description, Ui.PEACH, 48, v -> {
            if (resumable) {
                Downloads.resume(this, lib, job.id);
                Downloads.schedule(this, lib);
            } else {
                Downloads.pause(this, lib, job.id);
            }
            refreshDownloads();
        });
        line.addView(action);
        card.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout progressLine = Ui.row(this);
        progressLine.setGravity(Gravity.CENTER_VERTICAL);
        Ui.Meter meter = Ui.meter(this, 4);
        meter.colors(Ui.LINE, Ui.PEACH);
        meter.setFraction(job.total <= 0 ? 0f : Math.max(0f, Math.min(1f, job.progress / (float) job.total)));
        LinearLayout.LayoutParams meterParams = new LinearLayout.LayoutParams(0, Ui.dp(this, 4), 1);
        progressLine.addView(meter, meterParams);
        TextView pct = Ui.text(this, percent + "%", 12, Ui.MUTED);
        LinearLayout.LayoutParams pctParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        pctParams.leftMargin = Ui.dp(this, 10);
        progressLine.addView(pct, pctParams);
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        progressParams.topMargin = Ui.dp(this, 2);
        progressParams.bottomMargin = Ui.dp(this, 4);
        card.addView(progressLine, progressParams);
        card.setOnClickListener(v -> {
            screenBook = job.bookId;
            show(BOOK);
        });
        card.setOnLongClickListener(v -> {
            Ui.choose(this, book == null ? "Bản tải" : shortBookTitle(book),
                    List.of("Hủy bản tải", "Mở sách", "Tùy chọn tải"), which -> {
                        if (which == 0) {
                            Ui.confirm(this, "Hủy bản tải?", "Nội dung đã tải vẫn được giữ lại.",
                                    "Hủy tải", () -> {
                                        Downloads.cancel(this, lib, job.id);
                                        refreshDownloads();
                                    });
                        } else if (which == 1) {
                            screenBook = job.bookId;
                            show(BOOK);
                        } else {
                            openSheet("downloads", DOWNLOADS);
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

    private void bindDownloadCard(DownloadCardHolder holder, Library.JobRow job) {
        String state = job.state == null ? "" : job.state;
        boolean resumable = "paused".equals(state) || "failed".equals(state);
        int total = Math.max(1, job.total);
        int percent = job.total <= 0 ? 0
                : Math.max(0, Math.min(100, (int) Math.round(job.progress * 100.0 / job.total)));
        String detail = job.detail == null ? "" : job.detail.trim();
        String stateText;
        if ("paused".equals(state)) stateText = "Đã tạm dừng";
        else if ("failed".equals(state)) stateText = detail.isEmpty() ? "Đã dừng" : detail;
        else stateText = detail.isEmpty() ? "Đang tải" : detail;
        holder.status.setText(stateText);
        holder.status.setTextColor("failed".equals(state) ? Ui.RED : Ui.MUTED);
        String unit = Downloads.ORIGINAL.equals(job.level) ? " chương" : " đoạn";
        holder.meta.setText(Downloads.levelLabel(job.level) + " · " + Downloads.scopeLabel(job.scope)
                + " · " + job.progress + "/" + total + unit);
        holder.meter.setFraction(job.total <= 0 ? 0f : Math.max(0f, Math.min(1f, job.progress / (float) job.total)));
        holder.pct.setText(percent + "%");
        holder.action.setImageResource(resumable ? R.drawable.play : R.drawable.pause);
        holder.action.setContentDescription(resumable ? "Tiếp tục tải" : "Tạm dừng tải");
    }

    private View offlineCard(Library lib, Library.BookRow book) {
        int contentW = Math.max(Ui.dp(this, 200), getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 40));
        int coverW = Math.max(Ui.dp(this, 76), Math.min(Ui.dp(this, 112), Math.round(contentW * 0.32f)));
        int coverH = Math.round(coverW / 0.695f);
        LinearLayout card = Ui.row(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        card.setBackground(Ui.ripple(this, Color.TRANSPARENT, 14));
        card.addView(Ui.cover(this, book, toDp(coverW), toDp(coverH), 8),
                new LinearLayout.LayoutParams(coverW, coverH));
        LinearLayout info = Ui.column(this);
        info.setPadding(Ui.dp(this, 16), 0, 0, 0);
        TextView title = Ui.sans(this, shortBookTitle(book), 16, Ui.TEXT, 720);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setLineSpacing(Ui.dp(this, 1), 1.12f);
        info.addView(title);
        String byline = bookAuthorLine(book);
        String baseMeta = byline.isEmpty() ? "" : byline + " · ";
        TextView first = Ui.text(this, baseMeta + "…", 12, Ui.MUTED);
        first.setSingleLine(true);
        first.setEllipsize(TextUtils.TruncateAt.END);
        first.setPadding(0, Ui.dp(this, 4), 0, 0);
        info.addView(first);
        TextView second = Ui.text(this, "Đang tính dung lượng…", 12, Ui.MUTED);
        second.setSingleLine(true);
        second.setEllipsize(TextUtils.TruncateAt.END);
        second.setPadding(0, Ui.dp(this, 2), 0, 0);
        info.addView(second);
        TextView listen = Ui.text(this, "Nghe", 13, Ui.PEACH);
        listen.setTypeface(Ui.sans(this, 720));
        android.graphics.drawable.Drawable head = getDrawable(R.drawable.headphone).mutate();
        head.setTint(Ui.PEACH);
        head.setBounds(0, 0, Ui.dp(this, 16), Ui.dp(this, 16));
        listen.setCompoundDrawables(head, null, null, null);
        listen.setCompoundDrawablePadding(Ui.dp(this, 7));
        listen.setGravity(Gravity.CENTER_VERTICAL);
        listen.setMinHeight(Ui.dp(this, 48));
        listen.setMinWidth(Ui.dp(this, 48));
        listen.setPadding(0, 0, Ui.dp(this, 8), 0);
        listen.setContentDescription("Nghe " + shortBookTitle(book));
        listen.setOnClickListener(v -> listenTo(book.id, 0));
        info.addView(listen, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 48)));
        card.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        card.setOnClickListener(v -> {
            screenBook = book.id;
            show(BOOK);
        });
        card.setOnLongClickListener(v -> {
            List<String> items = new ArrayList<>(List.of("Mở sách", "Tải sách này"));
            if (lib.audioCount(book.id) > 0) items.add("Xóa âm thanh");
            if (lib.translationCount(book.id) > 0) items.add("Xóa bản dịch");
            Ui.choose(this, shortBookTitle(book), items, which -> {
                switch (items.get(which)) {
                    case "Mở sách":
                        screenBook = book.id;
                        show(BOOK);
                        break;
                    case "Tải sách này": newDownload(book.id); break;
                    case "Xóa âm thanh": deleteDownloaded(book, true); break;
                    default: deleteDownloaded(book, false); break;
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

    /** Frees a book's audio, or its translations plus the audio made from them; text stays. */
    private void deleteDownloaded(Library.BookRow book, boolean audioOnly) {
        if (player.book != null && player.book.id == book.id && player.playing && !player.paused) {
            Ui.toast(this, "Tạm dừng phát trước khi xóa.");
            return;
        }
        Ui.confirm(this, (audioOnly ? "Xóa âm thanh của " : "Xóa bản dịch của ") + shortBookTitle(book) + "?",
                audioOnly ? "Văn bản và bản dịch vẫn giữ. Âm thanh được tạo lại khi nghe."
                        : "Bản dịch, kể cả bản đã sửa, và âm thanh đọc từ đó sẽ bị xóa. Bản gốc vẫn giữ.",
                audioOnly ? "Xóa âm thanh" : "Xóa bản dịch", () -> {
                    if (audioOnly) player.library.deleteBookAudio(book.id);
                    else player.library.deleteBookTranslations(book.id);
                    if (player.book != null && player.book.id == book.id) invalidateReaderContent();
                    downloadsSignature = "";
                    refreshDownloads();
                    Ui.toast(this, audioOnly ? "Đã xóa âm thanh." : "Đã xóa bản dịch.");
                });
    }

    private void newDownload(Long preselect) {
        if (player == null) return;
        if (preselect != null) downloadBook = preselect;
        openSheet("newdownload", screen);
    }

    private static String scopeValue(int position) {
        if (position == 4) return Downloads.WHOLE;
        int[] counts = {1, 3, 5, 10};
        return "next:" + counts[Math.max(0, Math.min(3, position))];
    }

    // -------------------------------------------------------------------- settings

    private void buildSettings() {
        if (player == null) {
            addRoot(messagePage("Đang khởi động…"));
            return;
        }
        Library lib = player.library;
        LinearLayout page = Ui.column(this);
        page.setBackgroundColor(Ui.BG);
        page.setPadding(insetLeft + Ui.dp(this, 20), insetTop + Ui.dp(this, 12),
                insetRight + Ui.dp(this, 20), insetBottom + Ui.dp(this, 28));
        addRoot(Ui.scroll(this, page));
        TextView title = Ui.text(this, "Cài đặt", 30, Ui.TEXT);
        title.setTypeface(Ui.sans(this, 800));
        title.setLetterSpacing(-0.04f);
        page.addView(title);
        page.addView(Ui.spacer(this, 6));

        String narrationLanguage = player.narrationLanguage();
        String targetLanguage = player.book == null ? Language.VI : Language.target(lib.settings(player.book));
        String voiceValue = !Language.VI.equals(narrationLanguage) ? "Android TTS" : voiceLabel(player.voiceId);

        // Book-specific settings sit in their own card so they are not mistaken for app defaults.
        if (player.book != null) {
            settingGroup(page, "Sách đang đọc");
            LinearLayout card = Ui.column(this);
            card.setBackground(Ui.background(this, Ui.PANEL, 16));
            card.setPadding(Ui.dp(this, 14), Ui.dp(this, 4), Ui.dp(this, 14), Ui.dp(this, 4));
            TextView bookTitle = Ui.sans(this, shortBookTitle(player.book), 15, Ui.TEXT, 720);
            bookTitle.setSingleLine(true);
            bookTitle.setEllipsize(TextUtils.TruncateAt.END);
            bookTitle.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 2));
            card.addView(bookTitle);
            String languageValue = languageSummary();
            settingRow(card, R.drawable.languages, "Ngôn ngữ", languageValue, v -> openSheet("languages", SETTINGS));
            settingRow(card, R.drawable.book_open, "Chế độ đọc", viModeName(player.mode, targetLanguage),
                    v -> modeDialog());
            settingRow(card, R.drawable.edit, "Hồ sơ dịch", profileSummary(), v -> openSheet("profile", SETTINGS));
            settingRow(card, R.drawable.book_open, "Thuật ngữ", lib.glossary(player.book.id).size() + " mục",
                    v -> openSheet("glossary", SETTINGS));
            int pronunciations = lib.pronunciations(player.book.id).size();
            settingRow(card, R.drawable.mic, "Phát âm", pronunciations == 0 ? "Không có" : pronunciations + " mục",
                    v -> openSheet("dictionary", SETTINGS));
            int bookmarks = lib.bookmarks(player.book.id).size();
            settingRow(card, R.drawable.bookmark_outline, "Dấu trang và ghi chú",
                    bookmarks == 0 ? "Chưa có" : bookmarks + " mục", v -> bookmarksForBook());
            settingRow(card, R.drawable.tune, "Tất cả cài đặt sách", "",
                    v -> openBookSheet("book", player.book, SETTINGS));
            page.addView(card);
        }

        settingGroup(page, "Nghe sách");
        settingRow(page, R.drawable.mic, "Giọng đọc", voiceValue, v -> openSheet("narrator", SETTINGS));
        settingRow(page, R.drawable.headphone, "Model giọng đọc", activeModelName(),
                v -> openSheet("models", SETTINGS));
        settingRow(page, R.drawable.gauge, "Tốc độ", speedText(player.speed), v -> settingsSpeedSheet());
        String musicValue = "Tắt";
        if (player.musicTrackCount() > 0) {
            musicValue = player.musicTrackName(player.currentMusicIndex());
            if (musicValue == null || musicValue.isEmpty())
                musicValue = player.musicTrackCount() == 1 ? "1 bản nhạc" : player.musicTrackCount() + " bản nhạc";
        }
        settingRow(page, R.drawable.music_note, "Âm thanh nền", musicValue, v -> showSoundMix());

        settingGroup(page, "Đọc");
        settingRow(page, R.drawable.text, "Chữ và giao diện", Math.round(readingSize()) + " px",
                v -> openSheet("reading", SETTINGS));
        addAutoRetrySetting(page);

        settingGroup(page, "Dữ liệu");
        settingRow(page, R.drawable.key, "Gemini API",
                player.gemini != null && player.gemini.configured() ? "Đã kết nối" : "Chưa đặt",
                v -> openSheet("api", SETTINGS));
        settingRow(page, R.drawable.chart, "Chi phí và hạn mức", "", v -> openSheet("budget", SETTINGS));
        settingRow(page, R.drawable.download, "Tải ngoại tuyến", downloadSummary(),
                v -> openSheet("downloads", SETTINGS));
        settingRow(page, R.drawable.folder, "Bộ nhớ và sao lưu", "", v -> {
            long used = 0;
            for (Library.BookRow item : lib.books()) used += lib.bookSize(item.id);
            StatFs stats = new StatFs(Environment.getDataDirectory().getPath());
            long total = stats.getBlockCountLong() * stats.getBlockSizeLong();
            long free = stats.getAvailableBlocksLong() * stats.getBlockSizeLong();
            storageSheet(used, total, free);
        });

        settingGroup(page, "Giới thiệu");
        settingRow(page, R.drawable.book, "Về ReadIt", "1.0", v -> aboutDialog());
        settingRow(page, R.drawable.text, "Phông chữ, biểu tượng & giấy phép", "", v -> licensesDialog());
        page.addView(Ui.spacer(this, 16));
    }

    private void settingGroup(LinearLayout page, String label) {
        TextView header = Ui.text(this, label, 13, Ui.PEACH);
        header.setTypeface(Ui.sans(this, 700));
        header.setLetterSpacing(0.01f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = Ui.dp(this, 22);
        params.bottomMargin = Ui.dp(this, 4);
        page.addView(header, params);
    }

    private void settingRow(LinearLayout page, int icon, String label, String value, View.OnClickListener click) {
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

    private void addDivider(LinearLayout parent) {
        View divider = new View(this);
        divider.setBackgroundColor(Ui.LINE);
        parent.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
    }

    private TextView designButton(String label, int icon, int style, View.OnClickListener click) {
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

    private TextView badge(String label, int textColor, int backgroundColor) {
        TextView pill = Ui.text(this, label, 12, textColor);
        pill.setTypeface(Ui.sans(this, 650));
        pill.setPadding(Ui.dp(this, 9), Ui.dp(this, 4), Ui.dp(this, 9), Ui.dp(this, 4));
        pill.setBackground(Ui.background(this, backgroundColor, 12));
        return pill;
    }

    private void finishDocked(LinearLayout page, View dock) {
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

    private void settingsSpeedSheet() {
        if (player == null) return;
        float[] rates = {0.75f, 1f, 1.15f, 1.25f, 1.5f, 2f};
        LinearLayout content = Ui.column(this);
        content.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        final AlertDialog[] holder = new AlertDialog[1];
        for (int rowIndex = 0; rowIndex < rates.length; rowIndex += 3) {
            LinearLayout row = Ui.row(this);
            for (int column = 0; column < 3; column++) {
                int index = rowIndex + column;
                if (index >= rates.length) {
                    row.addView(Ui.spacer(this, 1), new LinearLayout.LayoutParams(0, 1, 1));
                    continue;
                }
                final float rate = rates[index];
                boolean selected = Math.abs(player.speed - rate) < 0.005f;
                TextView chip = Ui.text(this, speedText(rate), 13, selected ? Ui.PEACH : Ui.TEXT);
                chip.setTypeface(Ui.sans(this, selected ? 700 : 560));
                chip.setGravity(Gravity.CENTER);
                chip.setMinHeight(Ui.dp(this, 48));
                chip.setPadding(Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8));
                chip.setBackground(Ui.ripple(this, selected ? Ui.SOFT : Ui.PANEL, 12));
                chip.setOnClickListener(v -> {
                    player.setSpeed(rate);
                    if (holder[0] != null) holder[0].dismiss();
                    Ui.toast(this, "Tốc độ đọc: " + speedText(rate));
                });
                LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                chipParams.leftMargin = Ui.dp(this, column == 0 ? 0 : 8);
                chipParams.topMargin = Ui.dp(this, rowIndex == 0 ? 0 : 8);
                row.addView(chip, chipParams);
            }
            content.addView(row);
        }
        holder[0] = Ui.sheet(this, "Tốc độ đọc", content);
    }

    // ------------------------------------------------------------------ sheets

    private void openSheet(String id, int returnTo) {
        if (screen == SETTINGS_SHEET) sheetParents.add(sheetId);
        else {
            sheetParents.clear();
            sheetReturn = returnTo;
        }
        sheetId = id;
        narratorPick = null;
        sheetBook = player == null ? null : player.book;
        if ("newdownload".equals(id)) {
            downloadWifi = getSharedPreferences("settings", 0).getBoolean("downloadWifi", true);
            downloadCharging = getSharedPreferences("settings", 0).getBoolean("downloadCharging", false);
        }
        show(SETTINGS_SHEET);
    }

    private void openBookSheet(String id, Library.BookRow book, int returnTo) {
        if (screen == SETTINGS_SHEET) sheetParents.add(sheetId);
        else {
            sheetParents.clear();
            sheetReturn = returnTo;
        }
        sheetId = id;
        narratorPick = null;
        sheetBook = resolveSheetBook(book);
        if ("newdownload".equals(id)) {
            downloadWifi = getSharedPreferences("settings", 0).getBoolean("downloadWifi", true);
            downloadCharging = getSharedPreferences("settings", 0).getBoolean("downloadCharging", false);
        }
        show(SETTINGS_SHEET);
    }

    private void sheetBack() {
        if (!sheetParents.isEmpty()) {
            sheetId = sheetParents.remove(sheetParents.size() - 1);
            show(SETTINGS_SHEET);
        } else {
            show(sheetReturn);
        }
    }

    private Library.BookRow sheetBook() {
        return resolveSheetBook(sheetBook != null ? sheetBook : (player == null ? null : player.book));
    }

    private Library.BookRow resolveSheetBook(Library.BookRow book) {
        if (book == null) return player == null ? null : player.book;
        if (player != null && player.book != null && player.book.id == book.id) return player.book;
        if (player != null && player.library != null) {
            Library.BookRow fresh = player.library.book(book.id);
            if (fresh != null) return fresh;
        }
        return book;
    }

    void refreshSheet() {
        if (screen == SETTINGS_SHEET) show(SETTINGS_SHEET);
    }

    private void finishSheet(LinearLayout page) {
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

    /** Moves the page's title bar out of the scroll so it stays put while the page scrolls. */
    private void addSheetHeader(LinearLayout root, LinearLayout page) {
        View bar = page.getChildCount() > 0 ? page.getChildAt(0) : null;
        if (bar == null || !SHEET_HEADER.equals(bar.getTag())) return;
        page.removeViewAt(0);
        bar.setPadding(page.getPaddingLeft(), 0, page.getPaddingRight(), 0);
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private static final String SHEET_HEADER = "sheet-header";

    private LinearLayout sheetPage(String title, String info) {
        return sheetPage(title, null, null, info);
    }

    private LinearLayout sheetPage(String title, String action, Runnable actionClick) {
        return sheetPage(title, action, actionClick, null);
    }

    /** {@code info} puts an ⓘ button in the header that opens the page's longer explanation. */
    private LinearLayout sheetPage(String title, String action, Runnable actionClick, String info) {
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

    private static final String SAME_LANGUAGE_NOTE = "Trùng ngôn ngữ gốc nên không dịch.";

    private static final String LANGUAGES_INFO = "Đổi ngôn ngữ dịch không xóa bản dịch và âm thanh cũ; chuyển "
            + "về là dùng lại được. Ngôn ngữ mới chỉ được dịch khi bạn mở hoặc tải chương.\n\n"
            + "Tự nhận diện dựa vào chữ viết của sách.\n\n"
            + "Mặc định chỉ áp dụng cho sách nhập sau này; mỗi sách giữ ngôn ngữ riêng.";

    private static final String PROFILE_INFO = "Hồ sơ chỉ áp dụng cho đoạn dịch mới. Bản dịch theo hồ sơ cũ vẫn "
            + "được giữ và dùng lại khi bạn chuyển về, không tốn thêm phí.\n\n"
            + "Tên riêng: mặc định giữ nguyên. Thuật ngữ luôn được ưu tiên hơn lựa chọn này.\n\n"
            + "Xưng hô: để trống thì tự chọn theo ngữ cảnh. Ví dụ: “em” cho nữ chính, “anh” cho nam chính.";

    private static final String PRONUNCIATION_INFO = "Chỉ đổi cách đọc, chữ trong sách giữ nguyên.\n\n"
            + "Viết cách đọc bằng âm tiết tiếng Việt, ví dụ “Gai”. Tên phải khớp đúng chữ hoa/thường và trọn "
            + "cụm. Chỉ áp dụng cho giọng tiếng Việt.\n\n"
            + "Mục của sách được ưu tiên hơn mục dùng chung. Chỉ những câu có tên đã đổi mới cần tạo lại âm thanh.\n\n"
            + "Tự đọc tên nước ngoài (thử nghiệm): chỉ cho sách này và giọng Turbo, khi đoạn văn cho biết rõ "
            + "tên đọc theo tiếng Anh hoặc Pháp. Không chắc thì giữ cách đọc cũ; mục bạn tự thêm luôn được ưu tiên.";

    private void infoSheet(String title, String text) {
        LinearLayout body = Ui.dialogBody(this);
        TextView copy = Ui.text(this, text, 14.5f, Ui.TEXT);
        copy.setLineSpacing(Ui.dp(this, 3), 1.15f);
        body.addView(copy, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.sheet(this, title, body);
    }

    private void sheetNote(LinearLayout page, String text) {
        TextView note = Ui.text(this, text, 13, Ui.MUTED);
        note.setLineSpacing(0, 1.15f);
        note.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 10));
        page.addView(note);
    }

    private void sheetLabel(LinearLayout page, String label) {
        TextView header = Ui.text(this, label, 13.5f, Ui.PEACH);
        header.setTypeface(Ui.sans(this, 760));
        header.setPadding(0, Ui.dp(this, 18), 0, Ui.dp(this, 6));
        page.addView(header);
    }

    /** Larger peach heading that separates the major groups inside a nested settings page. */
    private void sheetSection(LinearLayout page, String label) {
        TextView header = Ui.text(this, label, 14.5f, Ui.PEACH);
        header.setTypeface(Ui.sans(this, 780));
        header.setLetterSpacing(0.01f);
        header.setPadding(0, Ui.dp(this, 26), 0, Ui.dp(this, 6));
        page.addView(header);
    }

    /** One-line switch row with the peach switch and a comfortable 56dp touch target. */
    private LinearLayout switchRow(String label, boolean checked, Consumer<Boolean> listener) {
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

    private static boolean switchChecked(View row) {
        Object tag = row == null ? null : row.getTag();
        return tag instanceof MixSwitch && ((MixSwitch) tag).isChecked();
    }

    private TextView choiceChip(String label, boolean selected) {
        TextView chip = Ui.text(this, label, 13.5f, selected ? Ui.PEACH : Ui.TEXT);
        chip.setTypeface(Ui.sans(this, selected ? 700 : 560));
        chip.setGravity(Gravity.CENTER);
        chip.setMinHeight(Ui.dp(this, 48));
        chip.setMaxLines(2);
        chip.setPadding(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10));
        chip.setBackground(Ui.ripple(this, selected ? Ui.SOFT : Ui.PANEL, 12));
        return chip;
    }

    /** Two-column choice grid with 48dp targets. */
    private void choices(LinearLayout page, String[] labels, int selected, Consumer<Integer> pick) {
        choices(page, labels, selected, null, pick);
    }

    private void choices(LinearLayout page, String[] labels, int selected, boolean[] enabled,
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

    private void segmented(LinearLayout page, String[] labels, int selected, Consumer<Integer> pick) {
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

    private void choiceRows(LinearLayout page, String[] labels, int selected, Consumer<Integer> pick) {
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

    private void kvBlock(LinearLayout page, String label, String value) {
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

    private static String viLanguage(String code) {
        if (code == null) return "Tự nhận diện";
        switch (code) {
            case Language.EN: return "Tiếng Anh";
            case Language.JA: return "Tiếng Nhật";
            case Language.ZH: return "Tiếng Trung";
            case Language.KO: return "Tiếng Hàn";
            case Language.VI: return "Tiếng Việt";
            default: return "Tự nhận diện";
        }
    }

    private static String viModeName(String mode, String targetLang) {
        String chosen = Reading.mode(mode);
        if (Reading.ORIGINAL.equals(chosen)) return "Gốc";
        if (Reading.BILINGUAL.equals(chosen)) return "Song ngữ";
        return viLanguage(targetLang);
    }

    private static String viRegister(String register) {
        if ("formal".equals(register)) return "Trang trọng";
        if ("casual".equals(register)) return "Đời thường";
        if ("lyrical".equals(register)) return "Trữ tình";
        return "Tự nhiên";
    }

    private static String viPackKind(String kind) {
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

    private static String speedText(float value) {
        return Ui.speed(value).replace('.', ',');
    }

    private static String themeLabel(int theme) {
        switch (theme) {
            case Ui.THEME_AMOLED: return "Đen tuyền";
            case Ui.THEME_LIGHT: return "Sáng";
            case Ui.THEME_SEPIA: return "Giấy";
            default: return "Đêm";
        }
    }

    private String voiceLabel(String id) {
        if (player == null) return "Chưa chọn";
        String name = player.voiceName(id);
        if (name == null || name.isEmpty() || "No narrator".equals(name)) return "Chưa chọn";
        return name;
    }

    /** WAV bytes per second for the narrator in use: Turbo renders at 48 kHz, Nano at 24 kHz. */
    private long audioBytesPerSecond() {
        try {
            ModelStore.Pack pack = player.models.enginePack(player.voiceId);
            return pack != null && "turbo".equals(pack.engine) ? 96_000L : 48_000L;
        } catch (Exception e) {
            return 48_000L;
        }
    }

    /** Model pack part of a voice ID ({@code pack/preset}). */
    private static String packOf(String voiceId) {
        if (voiceId == null) return "";
        int slash = voiceId.indexOf('/');
        return slash < 0 ? voiceId : voiceId.substring(0, slash);
    }

    private String activeModelName() {
        if (player == null || player.models == null) return "Chưa cài";
        try {
            if (player.voiceId == null || player.voiceId.isEmpty())
                return player.voiceList.isEmpty() ? "Chưa cài" : "Chưa chọn";
            ModelStore.Pack pack = player.models.enginePack(player.voiceId);
            return pack == null || pack.name == null || pack.name.isEmpty() ? "Chưa cài" : pack.name;
        } catch (Exception e) {
            return player.voiceList.isEmpty() ? "Chưa cài" : "Chưa chọn";
        }
    }

    private String readingPreviewText() {
        if (player == null) return "Nhập sách để xem trước chữ tại đây.";
        Library.BookRow book = player.book;
        if (book == null && player.library != null) {
            List<Library.BookRow> books = player.library.books();
            if (!books.isEmpty()) book = books.get(0);
        }
        if (book == null) return "Nhập sách để xem trước chữ tại đây.";
        String text = sampleText(book).replaceAll("\\s+", " ").trim();
        if (text.isEmpty()) return "Sách này chưa có nội dung để xem trước.";
        if (text.length() > 170) {
            int cut = text.lastIndexOf(' ', 170);
            text = text.substring(0, cut > 80 ? cut : 170) + "…";
        }
        return text;
    }

    private String profilePreviewText(Library.BookRow book, String targetLang) {
        if (player == null || book == null) return "Chưa có sách để xem trước.";
        Library.ChapterRow chapter = player.chapter != null && player.chapter.bookId == book.id
                ? player.chapter : null;
        if (chapter == null) {
            List<Library.ChapterRow> chapters = player.library.chapters(book.id);
            if (!chapters.isEmpty()) chapter = chapters.get(0);
        }
        String text = null;
        if (chapter != null) {
            try {
                String cached = player.translator.existing(book, chapter, 0);
                if (cached != null && !cached.trim().isEmpty()) text = cached;
            } catch (RuntimeException ignored) { }
            if (text == null) {
                try {
                    text = player.library.chapterText(chapter);
                } catch (Exception ignored) { }
            }
        }
        if (text == null || text.trim().isEmpty()) return "Sách này chưa có nội dung để xem trước.";
        text = text.replaceAll("\\s+", " ").trim();
        if (text.length() > 190) {
            int cut = text.lastIndexOf(' ', 190);
            text = text.substring(0, cut > 90 ? cut : 190) + "…";
        }
        return text;
    }

    private String languageSummary() {
        Library.BookRow book = player == null ? null : player.book;
        if (book == null) return "Chưa có sách";
        JSONObject settings = player.library.settings(book);
        String configured = Language.configuredSource(settings);
        String source = Language.source(settings, sampleText(book));
        String target = Language.target(settings);
        String left = Language.AUTO.equals(configured) ? "Tự động · " : "";
        return left + viLanguage(source) + " → " + viLanguage(target);
    }

    private String profileSummary() {
        Library.BookRow book = player == null ? null : player.book;
        if (book == null) return "Chưa có sách";
        JSONObject style = player.library.settings(book).optJSONObject("style");
        String register = style == null ? "natural" : style.optString("register", "natural");
        String names = style != null && "localize".equals(style.optString("names", "keep"))
                ? "Việt hóa tên" : "Giữ tên";
        return viRegister(register) + " · " + names;
    }

    private String downloadSummary() {
        boolean wifi = getSharedPreferences("settings", 0).getBoolean("downloadWifi", true);
        boolean charging = getSharedPreferences("settings", 0).getBoolean("downloadCharging", false);
        if (wifi && charging) return "Wi-Fi · khi sạc";
        if (wifi) return "Chỉ Wi-Fi";
        if (charging) return "Mọi mạng · khi sạc";
        return "Mọi mạng";
    }

    private String sampleText(Library.BookRow book) {
        if (player == null || book == null) return "";
        Library.ChapterRow chapter = player.chapter != null && player.chapter.bookId == book.id
                ? player.chapter : null;
        if (chapter == null) {
            List<Library.ChapterRow> chapters = player.library.chapters(book.id);
            if (chapters.isEmpty()) return "";
            chapter = chapters.get(0);
        }
        if (sampleCacheBook == book.id && sampleCacheChapter == chapter.id) return sampleCacheText;
        try {
            String text = player.library.chapterTextPrefix(chapter, 5000);
            sampleCacheBook = book.id;
            sampleCacheChapter = chapter.id;
            sampleCacheText = text;
            return text;
        } catch (Exception e) {
            return "";
        }
    }

    private static String titleCase(String value) {
        if (value == null || value.isEmpty()) return "";
        return Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }

    private void saveBookSetting(Library.BookRow book, String key, Object value) {
        saveBookSettings(book, null, key, value);
    }

    private void saveBookStyle(Library.BookRow book, JSONObject style) {
        saveBookSettings(book, style, null, null);
    }

    private void saveBookSettings(Library.BookRow book, JSONObject style, String key, Object value) {
        JSONObject changes = new JSONObject();
        try {
            if (style != null) changes.put("style", style);
            if (key != null) changes.put(key, value);
            player.library.updateSettings(book.id, changes);
        } catch (JSONException e) {
            Ui.toast(this, "Không thể lưu cài đặt: dữ liệu cài đặt bị lỗi.");
            return;
        }
        if (player.book != null && player.book.id == book.id) {
            player.reloadBookSettings();
            invalidateReaderContent();
        }
    }

    private void buildSettingsSheet() {
        Library lib = player == null ? null : player.library;
        if (lib == null) { addRoot(messagePage("Đang khởi động…")); return; }
        switch (sheetId) {
            case "languages": pageLanguages(); break;
            case "profile": pageProfile(); break;
            case "dictionary": pageDictionary(false); break;
            case "names": pageDictionary(true); break;
            case "narrator": pageNarrator(); break;
            case "reading": pageReading(); break;
            case "api": pageApi(); break;
            case "budget": pageBudget(); break;
            case "glossary": pageGlossary(); break;
            case "downloads": pageDownloads(); break;
            case "newdownload": pageNewDownload(); break;
            case "models": pageModels(); break;
            case "book": pageBook(); break;
            default: pageLanguages(); break;
        }
    }

    // ----------------------------------------------------------------- languages

    private void pageLanguages() {
        final String[] sourceLabels = {"Tự nhận diện", "Tiếng Anh", "Tiếng Nhật", "Tiếng Trung", "Tiếng Hàn", "Tiếng Việt"};
        final String[] targetLabels = {"Tiếng Việt", "Tiếng Anh", "Tiếng Nhật", "Tiếng Trung", "Tiếng Hàn"};
        Library.BookRow book = sheetBook();
        if (book == null) {
            LinearLayout page = sheetPage("Ngôn ngữ", LANGUAGES_INFO);
            sheetLabel(page, "Ngôn ngữ gốc mặc định");
            String defaultSource = getSharedPreferences("settings", 0).getString("defaultSourceLang", Language.AUTO);
            int sourceIndex = 0;
            for (int i = 0; i < Language.SOURCES.length; i++)
                if (Language.SOURCES[i].equals(defaultSource)) sourceIndex = i;
            choices(page, sourceLabels, sourceIndex, index -> {
                getSharedPreferences("settings", 0).edit()
                        .putString("defaultSourceLang", Language.SOURCES[index]).apply();
                Ui.toast(this, "Ngôn ngữ gốc cho sách mới: " + sourceLabels[index] + ".");
                refreshSheet();
            });
            sheetLabel(page, "Ngôn ngữ dịch mặc định");
            String defaultTarget = getSharedPreferences("settings", 0).getString("defaultTargetLang", Language.VI);
            int targetIndex = 0;
            for (int i = 0; i < Language.TARGETS.length; i++)
                if (Language.TARGETS[i].equals(defaultTarget)) targetIndex = i;
            choices(page, targetLabels, targetIndex, index -> {
                getSharedPreferences("settings", 0).edit()
                        .putString("defaultTargetLang", Language.TARGETS[index]).apply();
                Ui.toast(this, "Sách mới sẽ dịch sang " + targetLabels[index] + ".");
                refreshSheet();
            });
            finishSheet(page);
            return;
        }
        JSONObject settings = player.library.settings(book);
        String configured = Language.configuredSource(settings);
        String target = Language.target(settings);
        String detected = Language.detect(sampleText(book));
        LinearLayout page = sheetPage("Ngôn ngữ", LANGUAGES_INFO);
        sheetNote(page, "Sách này · " + book.title);
        sheetLabel(page, "Ngôn ngữ gốc");
        int sourceIndex = 0;
        for (int i = 0; i < Language.SOURCES.length; i++)
            if (Language.SOURCES[i].equals(configured)) sourceIndex = i;
        choices(page, sourceLabels, sourceIndex, index -> {
            saveBookSetting(book, "sourceLang", Language.SOURCES[index]);
            Ui.toast(this, Language.AUTO.equals(Language.SOURCES[index])
                    ? "Ngôn ngữ gốc: Tự nhận diện (" + viLanguage(detected) + ")."
                    : "Ngôn ngữ gốc: " + viLanguage(Language.SOURCES[index]) + ".");
            refreshSheet();
        });
        if (Language.AUTO.equals(configured)) sheetNote(page, "Nhận diện được: " + viLanguage(detected) + ".");

        sheetLabel(page, "Dịch sang");
        int targetIndex = 0;
        for (int i = 0; i < Language.TARGETS.length; i++)
            if (Language.TARGETS[i].equals(target)) targetIndex = i;
        choices(page, targetLabels, targetIndex, index -> {
            String next = Language.TARGETS[index];
            saveBookSetting(book, "targetLang", next);
            Ui.toast(this, "Dịch sang " + viLanguage(next) + ".");
            refreshSheet();
        });
        if (Language.same(Language.source(settings, sampleText(book)), target))
            sheetNote(page, SAME_LANGUAGE_NOTE);

        sheetSection(page, "Giọng đọc cho sách này");
        String narrationLang = Language.narration(player.mode, settings, sampleText(book));
        String chosenVoice = player.bookVoice(settings);
        String narrator = Language.VI.equals(narrationLang) ? voiceLabel(chosenVoice)
                : "Android TTS · " + viLanguage(narrationLang);
        sheetNote(page, "Đọc bằng " + narrator + " · chế độ " + viModeName(player.mode, target) + ".");
        settingRow(page, R.drawable.edit, "Hồ sơ dịch", profileSummary(),
                v -> openBookSheet("profile", book, SETTINGS_SHEET));

        sheetSection(page, "Mặc định cho sách mới");
        sheetLabel(page, "Ngôn ngữ gốc");
        String defaultSource = getSharedPreferences("settings", 0).getString("defaultSourceLang", Language.AUTO);
        int defaultSourceIndex = 0;
        for (int i = 0; i < Language.SOURCES.length; i++)
            if (Language.SOURCES[i].equals(defaultSource)) defaultSourceIndex = i;
        choices(page, sourceLabels, defaultSourceIndex, index -> {
            getSharedPreferences("settings", 0).edit()
                    .putString("defaultSourceLang", Language.SOURCES[index]).apply();
            Ui.toast(this, "Ngôn ngữ gốc cho sách mới: " + sourceLabels[index] + ".");
            refreshSheet();
        });
        sheetLabel(page, "Ngôn ngữ dịch");
        String defaultTarget = getSharedPreferences("settings", 0).getString("defaultTargetLang", Language.VI);
        int defaultTargetIndex = 0;
        for (int i = 0; i < Language.TARGETS.length; i++)
            if (Language.TARGETS[i].equals(defaultTarget)) defaultTargetIndex = i;
        choices(page, targetLabels, defaultTargetIndex, index -> {
            getSharedPreferences("settings", 0).edit()
                    .putString("defaultTargetLang", Language.TARGETS[index]).apply();
            Ui.toast(this, "Sách mới sẽ dịch sang " + targetLabels[index] + ".");
            refreshSheet();
        });
        finishSheet(page);
    }

    // ------------------------------------------------------------------- profile

    private void pageProfile() {
        Library.BookRow book = sheetBook();
        if (book == null) {
            LinearLayout page = sheetPage("Hồ sơ dịch", null, null);
            sheetNote(page, "Cần nhập sách trước khi chỉnh hồ sơ dịch.");
            page.addView(designButton("Về thư viện", R.drawable.library, 1, v -> show(LIBRARY)));
            finishSheet(page);
            return;
        }
        final Library lib = player.library;
        JSONObject settings = lib.settings(book);
        JSONObject style = settings.optJSONObject("style");
        if (style == null) {
            style = new JSONObject();
            try { settings.put("style", style); } catch (JSONException ignored) { }
        }
        final JSONObject savedSettings = settings;
        final JSONObject savedStyle = style;
        final EditText[] draft = new EditText[2];
        final Runnable keepDraft = () -> {
            if (draft[0] == null || draft[1] == null) return;
            try {
                String value = draft[0].getText().toString().trim();
                savedStyle.put("pronouns", value.isEmpty() ? "auto" : value);
                savedStyle.put("note", draft[1].getText().toString().trim());
                savedSettings.put("style", savedStyle);
            } catch (JSONException ignored) { }
        };
        final String[] sourceLabels = {"Tự nhận diện", "Tiếng Anh", "Tiếng Nhật", "Tiếng Trung", "Tiếng Hàn", "Tiếng Việt"};
        final String[] targetLabels = {"Tiếng Việt", "Tiếng Anh", "Tiếng Nhật", "Tiếng Trung", "Tiếng Hàn"};
        final String[] registerLabels = {"Tự nhiên", "Trang trọng", "Đời thường", "Trữ tình"};
        final String[] registerKeys = {"natural", "formal", "casual", "lyrical"};
        String names = style.optString("names", "keep");
        String register = style.optString("register", "natural");
        String configured = Language.configuredSource(savedSettings);
        String target = Language.target(savedSettings);
        LinearLayout page = sheetPage("Hồ sơ dịch", PROFILE_INFO);
        sheetNote(page, "Sách này · " + book.title);

        sheetSection(page, "Ngôn ngữ");
        String sourceDisplay = Language.AUTO.equals(configured)
                ? "Tự nhận diện (" + viLanguage(Language.source(savedSettings, sampleText(book))) + ")"
                : viLanguage(configured);
        int sourceChoice = 0;
        for (int i = 0; i < Language.SOURCES.length; i++)
            if (Language.SOURCES[i].equals(configured)) sourceChoice = i;
        final int sourceSelected = sourceChoice;
        settingRow(page, R.drawable.languages, "Dịch từ", sourceDisplay, v -> {
            List<String> items = new ArrayList<>(Arrays.asList(sourceLabels));
            Ui.choose(this, "Dịch từ", items, sourceSelected, which -> {
                try { savedSettings.put("sourceLang", Language.SOURCES[which]); } catch (JSONException ignored) { }
                keepDraft.run();
                saveBookSettings(book, savedStyle, "sourceLang", Language.SOURCES[which]);
                Ui.toast(this, "Ngôn ngữ gốc: " + sourceLabels[which] + ".");
                refreshSheet();
            });
        });
        int targetChoice = 0;
        for (int i = 0; i < Language.TARGETS.length; i++)
            if (Language.TARGETS[i].equals(target)) targetChoice = i;
        final int targetSelected = targetChoice;
        settingRow(page, R.drawable.book_open, "Dịch sang", viLanguage(target), v -> {
            List<String> items = new ArrayList<>(Arrays.asList(targetLabels));
            Ui.choose(this, "Dịch sang", items, targetSelected, which -> {
                try { savedSettings.put("targetLang", Language.TARGETS[which]); } catch (JSONException ignored) { }
                keepDraft.run();
                saveBookSettings(book, savedStyle, "targetLang", Language.TARGETS[which]);
                Ui.toast(this, "Dịch sang: " + targetLabels[which] + ".");
                refreshSheet();
            });
        });
        if (Language.same(Language.source(savedSettings, sampleText(book)), target))
            sheetNote(page, SAME_LANGUAGE_NOTE);
        page.addView(designButton("Ngôn ngữ và mặc định", R.drawable.languages, 3,
                v -> openBookSheet("languages", book, SETTINGS_SHEET)));

        sheetSection(page, "Văn phong");
        int registerIndex = 0;
        for (int i = 0; i < registerKeys.length; i++)
            if (registerKeys[i].equals(register)) registerIndex = i;
        segmented(page, registerLabels, registerIndex, index -> {
            try {
                savedStyle.put("register", registerKeys[index]);
                savedSettings.put("style", savedStyle);
            } catch (JSONException ignored) { }
            keepDraft.run();
            saveBookStyle(book, savedStyle);
            Ui.toast(this, "Văn phong: " + registerLabels[index] + ".");
            refreshSheet();
        });

        LinearLayout preview = Ui.column(this);
        preview.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        preview.setBackground(Ui.background(this, Ui.PANEL, 16));
        TextView previewLabel = Ui.text(this, "Bản xem trước", 12, Ui.PEACH);
        previewLabel.setTypeface(Ui.sans(this, 650));
        preview.addView(previewLabel);
        TextView previewText = Ui.serif(this, profilePreviewText(book, target), 15.5f, Ui.TEXT);
        previewText.setLineSpacing(0, 1.55f);
        previewText.setPadding(0, Ui.dp(this, 8), 0, 0);
        preview.addView(previewText);
        Ui.add(page, preview, 2);

        settingRow(page, R.drawable.text, "Tên riêng",
                "localize".equals(names) ? "Việt hóa" : "Giữ nguyên", v -> {
                    List<String> items = Arrays.asList("Giữ nguyên", "Việt hóa");
                    Ui.choose(this, "Tên riêng", items, "localize".equals(names) ? 1 : 0, which -> {
                        try {
                            savedStyle.put("names", which == 0 ? "keep" : "localize");
                            savedSettings.put("style", savedStyle);
                        } catch (JSONException ignored) { }
                        keepDraft.run();
                        saveBookStyle(book, savedStyle);
                        Ui.toast(this, which == 0 ? "Giữ nguyên tên riêng." : "Việt hóa tên riêng.");
                        refreshSheet();
                    });
                });

        sheetLabel(page, "Xưng hô");
        String pronounsValue = style.optString("pronouns", "auto");
        if ("auto".equalsIgnoreCase(pronounsValue)) pronounsValue = "";
        EditText pronouns = Ui.field(this, "Tự động theo ngữ cảnh", pronounsValue);
        pronouns.setSingleLine(true);
        draft[0] = pronouns;
        page.addView(pronouns);
        sheetLabel(page, "Ghi chú văn phong");
        EditText note = Ui.field(this, "VD: câu ngắn, tránh từ cổ", style.optString("note", ""));
        note.setMinLines(2);
        note.setGravity(Gravity.TOP | Gravity.START);
        draft[1] = note;
        page.addView(note);
        TextView status = Ui.text(this, "Tự động lưu.", 12, Ui.MUTED);
        status.setPadding(0, Ui.dp(this, 6), 0, 0);
        page.addView(status);
        // Text fields save shortly after typing stops, and on leaving the page.
        final String[] saved = {pronouns.getText().toString().trim() + "\n" + note.getText().toString().trim()};
        final Runnable save = () -> {
            String current = pronouns.getText().toString().trim() + "\n" + note.getText().toString().trim();
            if (current.equals(saved[0])) return;
            saved[0] = current;
            keepDraft.run();
            saveBookStyle(book, savedStyle);
            status.setText("Đã lưu.");
        };
        android.text.TextWatcher watcher = new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(android.text.Editable s) {
                handler.removeCallbacks(save);
                handler.postDelayed(save, 800);
            }
        };
        pronouns.addTextChangedListener(watcher);
        note.addTextChangedListener(watcher);
        View.OnAttachStateChangeListener detachSave = new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { }
            @Override public void onViewDetachedFromWindow(View v) {
                handler.removeCallbacks(save);
                save.run();
            }
        };
        pronouns.addOnAttachStateChangeListener(detachSave);
        note.addOnAttachStateChangeListener(detachSave);

        int glossaryCount = lib.glossary(book.id).size();
        settingRow(page, R.drawable.book_open, "Thuật ngữ", glossaryCount + " mục",
                v -> openBookSheet("glossary", book, SETTINGS_SHEET));
        finishDocked(page, designButton("Xong", 0, 1, v -> sheetBack()));
    }

    // --------------------------------------------------------------- dictionary

    private void pageDictionary(boolean namesOnly) {
        Library.BookRow book = sheetBook();
        long bookId = book == null ? 0 : book.id;
        if (dictionaryScope == 1 && book == null) dictionaryScope = 0;
        long scopeId = dictionaryScope == 0 ? 0 : bookId;
        Library lib = player.library;
        LinearLayout page = sheetPage(namesOnly ? "Phát âm tên riêng" : "Từ điển phát âm", PRONUNCIATION_INFO);
        if (book != null) {
            boolean automatic = lib.settings(book).optBoolean(AutoForeignNames.SETTING, false);
            settingRow(page, R.drawable.mic, "Tự đọc tên nước ngoài", automatic ? "Bật" : "Tắt", v -> {
                Ui.choose(this, "Tự đọc tên nước ngoài", Arrays.asList("Tắt", "Bật"), automatic ? 1 : 0, which -> {
                    saveBookSetting(book, AutoForeignNames.SETTING, which == 1);
                    refreshSheet();
                });
            });
            sheetNote(page, "Thử nghiệm · sách này, giọng Turbo.");
        }
        String[] scopes = {"Mọi sách", "Sách này"};
        sheetLabel(page, "Phạm vi");
        choices(page, scopes, dictionaryScope, index -> {
            dictionaryScope = index;
            refreshSheet();
        });
        List<Library.Entry> entries = lib.ownPronunciations(scopeId);
        if (entries.isEmpty()) {
            sheetNote(page, "Chưa có mục nào.");
        } else {
            for (Library.Entry entry : entries) {
                LinearLayout row = Ui.row(this);
                row.setMinimumHeight(Ui.dp(this, 60));
                row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
                LinearLayout text = Ui.column(this);
                TextView source = Ui.text(this, entry.source, 15, Ui.TEXT);
                source.setTypeface(Ui.sans(this, 700));
                source.setMaxLines(2);
                text.addView(source);
                text.addView(Ui.text(this, entry.target, 12.5f, Ui.MUTED));
                row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                row.addView(Ui.icon(this, R.drawable.play, "Nghe thử " + entry.source, Ui.PEACH, 48, v -> {
                    Ui.toast(this, "Đang chuẩn bị nghe thử…");
                    player.previewText(entry.target, message ->
                            Ui.toast(this, message == null ? "Đã nghe thử xong." : message));
                }));
                row.addView(Ui.icon(this, R.drawable.edit, "Sửa " + entry.source, Ui.MUTED, 48,
                        v -> pronunciationForm(scopeId, entry.source, entry.target)));
                row.addView(Ui.icon(this, R.drawable.trash, "Xóa " + entry.source, Ui.RED, 48, v -> {
                    lib.deletePronunciation(scopeId, entry.source);
                    player.onPronunciationChanged();
                    refreshSheet();
                    Ui.snackbar(this, "Đã xóa cách đọc " + entry.source + ".", "Hoàn tác", () -> {
                        lib.setPronunciation(scopeId, entry.source, entry.target);
                        player.onPronunciationChanged();
                        refreshSheet();
                    });
                }));
                page.addView(row);
                addDivider(page);
            }
        }
        if (dictionaryScope == 1 && book != null) {
            List<Library.Entry> inherited = lib.ownPronunciations(0);
            if (!inherited.isEmpty()) {
                sheetLabel(page, "Kế thừa từ Mọi sách");
                for (Library.Entry entry : inherited) {
                    TextView line = Ui.text(this, entry.source + "  →  " + entry.target, 13, Ui.MUTED);
                    line.setPadding(0, Ui.dp(this, 5), 0, Ui.dp(this, 5));
                    page.addView(line);
                }
            }
        }
        if (namesOnly) {
            sheetLabel(page, "Tên trong chương này");
            List<String> names = chapterNames(book);
            Map<String, String> known = new HashMap<>();
            for (Library.Entry entry : lib.ownPronunciations(0)) known.put(entry.source, entry.target);
            for (Library.Entry entry : entries) known.put(entry.source, entry.target);
            if (names.isEmpty()) {
                sheetNote(page, "Không tìm thấy tên nào.");
            } else {
                for (String name : names) {
                    String spokenAs = known.get(Pronunciation.canonicalSource(name));
                    TextView chip = Ui.text(this, spokenAs == null ? name : "✓ " + name + "  →  " + spokenAs,
                            13, spokenAs == null ? Ui.TEXT : Ui.PEACH);
                    chip.setGravity(Gravity.CENTER_VERTICAL);
                    chip.setMinHeight(Ui.dp(this, 48));
                    chip.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
                    chip.setBackground(Ui.ripple(this, Ui.MINI, 12));
                    chip.setContentDescription(spokenAs == null ? name + ", chưa có cách đọc"
                            : name + ", đọc là " + spokenAs);
                    chip.setOnClickListener(v -> pronunciationForm(scopeId, name, spokenAs == null ? "" : spokenAs));
                    LinearLayout wrap = Ui.row(this);
                    wrap.addView(chip, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT));
                    page.addView(wrap);
                }
            }
        }
        finishDocked(page, designButton("Thêm cách đọc", R.drawable.add, 1, v -> pronunciationForm(scopeId, "", "")));
    }

    /** Add/edit form for one pronunciation entry, in a sheet over the list. */
    private void pronunciationForm(long scopeId, String initialSource, String initialSpoken) {
        Library lib = player.library;
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = Ui.column(this);
        EditText source = Ui.field(this, "Tên trong sách", initialSource);
        body.addView(source);
        EditText spoken = Ui.field(this, "Đọc là (VD: Ri-mu-ru)", initialSpoken);
        Ui.add(body, spoken, 8);
        LinearLayout actions = Ui.row(this);
        TextView preview = designButton("Nghe thử", R.drawable.play, 0, v -> {
            String value = spoken.getText().toString().trim();
            if (value.isEmpty()) value = source.getText().toString().trim();
            if (value.isEmpty()) {
                source.setError("Nhập tên trước");
                return;
            }
            final String text = value;
            Ui.toast(this, "Đang chuẩn bị nghe thử…");
            player.previewText(text, message -> Ui.toast(this, message == null ? "Đã nghe thử xong." : message));
        });
        LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        actions.addView(preview, previewParams);
        TextView save = designButton("Lưu", R.drawable.check_circle, 1, v -> {
            String key = source.getText().toString().trim();
            String value = spoken.getText().toString().trim();
            if (key.isEmpty()) {
                source.setError("Nhập tên hoặc từ hiển thị.");
                return;
            }
            if (value.isEmpty()) {
                spoken.setError("Nhập cách đọc.");
                return;
            }
            if (Pronunciation.canonicalSource(key) == null) {
                source.setError("Nhập một từ hoặc cụm hợp lệ (tối đa 256 ký tự).");
                return;
            }
            if (!lib.setPronunciation(scopeId, key, value)) {
                spoken.setError("Nhập cách đọc hợp lệ (tối đa 256 ký tự).");
                return;
            }
            if (ref[0] != null) ref[0].dismiss();
            player.onPronunciationChanged();
            refreshSheet();
            Ui.toast(this, "Đã lưu cách đọc" + (scopeId == 0 ? " cho mọi sách." : " cho sách này."));
        });
        LinearLayout.LayoutParams saveParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        saveParams.leftMargin = Ui.dp(this, 8);
        actions.addView(save, saveParams);
        Ui.add(body, actions, 14);
        ref[0] = Ui.formSheet(this, initialSource.isEmpty() ? "Thêm cách đọc" : "Cách đọc", body);
    }

    private List<String> chapterNames(Library.BookRow book) {
        if (player == null || book == null) return Collections.emptyList();
        Library.ChapterRow chapter = player.chapter != null && player.chapter.bookId == book.id
                ? player.chapter : null;
        if (chapter == null) {
            List<Library.ChapterRow> chapters = player.library.chapters(book.id);
            if (chapters.isEmpty()) return Collections.emptyList();
            chapter = chapters.get(0);
        }
        String text;
        try {
            text = player.library.chapterText(chapter);
        } catch (Exception e) {
            return Collections.emptyList();
        }
        if (text.length() > 200_000) text = text.substring(0, 200_000);
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("\\b[\\p{Lu}][\\p{Ll}'’\\-]{2,}\\b").matcher(text);
        java.util.Map<String, Integer> counts = new java.util.LinkedHashMap<>();
        java.util.Map<String, Integer> midSentence = new java.util.LinkedHashMap<>();
        while (matcher.find()) {
            String value = matcher.group().replaceAll("['’]s$", "")
                    .replaceAll("-(sama|san|kun|chan|dono|senpai|sensei)$", "");
            if (value.length() < 3) continue;
            if (value.indexOf('\'') >= 0 || value.indexOf('’') >= 0) continue;
            if (NAME_STOPWORDS.contains(value.toLowerCase(Locale.ROOT))) continue;
            counts.put(value, counts.getOrDefault(value, 0) + 1);
            int previous = matcher.start() - 1;
            while (previous >= 0 && Character.isWhitespace(text.charAt(previous))) previous--;
            boolean mid = previous >= 0 && (Character.isLetterOrDigit(text.charAt(previous))
                    || text.charAt(previous) == ',' || text.charAt(previous) == '-' || text.charAt(previous) == '’');
            if (mid) midSentence.put(value, midSentence.getOrDefault(value, 0) + 1);
        }
        List<java.util.Map.Entry<String, Integer>> ranked = new ArrayList<>();
        for (java.util.Map.Entry<String, Integer> entry : counts.entrySet())
            if (midSentence.containsKey(entry.getKey())) ranked.add(entry);
        ranked.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        List<String> result = new ArrayList<>();
        for (java.util.Map.Entry<String, Integer> entry : ranked) {
            result.add(entry.getKey());
            if (result.size() >= 40) break;
        }
        return result;
    }

    private static final Set<String> NAME_STOPWORDS = new HashSet<>(Arrays.asList(
            "the", "and", "but", "for", "with", "from", "that", "this", "these", "those", "then", "than",
            "when", "where", "why", "how", "what", "who", "whom", "his", "her", "hers", "him", "she", "they",
            "them", "their", "there", "here", "have", "has", "had", "was", "were", "are", "will", "would",
            "could", "should", "after", "before", "about", "into", "onto", "over", "under", "again", "still",
            "even", "only", "also", "just", "some", "such", "very", "much", "many", "more", "most", "other",
            "another", "chapter", "volume", "prologue", "epilogue", "afterword", "interlude", "part",
            "yes", "not", "now", "one", "two", "three", "first", "last", "next", "back", "down", "out", "off",
            "however", "therefore", "moreover", "meanwhile", "instead", "perhaps", "maybe", "indeed", "still",
            "you", "your", "yours", "we", "our", "ours", "us", "i", "it", "its", "he", "him", "she", "her",
            "they", "them", "their", "theirs", "who", "whom", "whose", "which", "what", "whatever", "whoever",
            "king", "queen", "lord", "lady", "demon", "hero", "heroine", "prince", "princess", "sir", "madam",
            "mr", "mrs", "ms", "miss", "doctor", "captain", "general", "master", "god", "goddess", "saint",
            "oh", "ah", "well", "so", "as", "at", "by", "in", "on", "of", "to", "up", "for", "and", "but",
            "or", "nor", "if", "while", "because", "though", "although", "since", "until", "unless", "yet",
            "ever", "never", "always", "sometimes", "often", "soon", "later", "today", "tomorrow", "yesterday",
            "everyone", "everybody", "someone", "somebody", "anyone", "anybody", "nobody", "nothing", "something",
            "anything", "everything", "here", "there", "where", "everywhere", "somewhere", "anywhere", "nowhere"));

    // ------------------------------------------------------------------ narrator

    private void pageNarrator() {
        Library.BookRow book = sheetBook();
        String language = book == null ? Language.VI
                : Language.narration(player.mode, player.library.settings(book), sampleText(book));
        LinearLayout page = sheetPage("Chọn giọng", null, null);
        if (Language.VI.equals(language)) {
            if (player.voiceList.isEmpty()) {
                sheetLabel(page, "Chưa cài giọng tiếng Việt");
                sheetNote(page, "Cài model VieNeu để nghe tiếng Việt.");
                page.addView(designButton("Quản lý model giọng đọc", R.drawable.headphone, 1,
                        v -> openBookSheet("models", book, SETTINGS_SHEET)));
                finishSheet(page);
                return;
            }
            String activePackName = activeModelName();
            TextView heading = Ui.title(this, viLanguage(language), 20);
            page.addView(heading);
            TextView sub = Ui.text(this, activePackName + " · Trên thiết bị", 12.5f, Ui.MUTED);
            sub.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 10));
            page.addView(sub);
            String picked = narratorPick == null ? player.voiceId : narratorPick;
            for (Voice voice : player.voiceList) {
                boolean selected = voice.id.equals(picked);
                boolean inUse = voice.id.equals(player.voiceId);
                boolean previewing = voice.id.equals(previewingVoice);
                LinearLayout row = Ui.row(this);
                row.setMinimumHeight(Ui.dp(this, 64));
                row.setPadding(Ui.dp(this, 2), Ui.dp(this, 8), Ui.dp(this, 2), Ui.dp(this, 8));
                ImageView mark = new ImageView(this);
                mark.setImageResource(selected ? R.drawable.check_circle : R.drawable.mic);
                mark.setColorFilter(selected ? Ui.PEACH : Ui.MUTED);
                LinearLayout.LayoutParams markParams = new LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20));
                markParams.rightMargin = Ui.dp(this, 12);
                row.addView(mark, markParams);
                LinearLayout text = Ui.column(this);
                TextView name = Ui.text(this, voice.name, 15, selected ? Ui.PEACH : Ui.TEXT);
                name.setTypeface(Ui.sans(this, 700));
                name.setMaxLines(2);
                text.addView(name);
                if (voice.description != null && !voice.description.isEmpty()) {
                    TextView description = Ui.text(this, voice.description, 12.5f, Ui.MUTED);
                    description.setPadding(0, Ui.dp(this, 2), 0, 0);
                    description.setLineSpacing(0, 1.15f);
                    text.addView(description);
                }
                if (previewing || inUse) {
                    TextView state = Ui.text(this, previewing ? "Đang nghe thử…" : "Đang dùng", 12, Ui.PEACH);
                    state.setTypeface(Ui.sans(this, 650));
                    state.setPadding(0, Ui.dp(this, 3), 0, 0);
                    text.addView(state);
                }
                row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                row.addView(Ui.icon(this, previewing ? R.drawable.waveform : R.drawable.play,
                        previewing ? "Đang nghe thử " + voice.name : "Nghe thử " + voice.name, Ui.PEACH, 48, v -> {
                    if (previewingVoice != null) return;
                    previewingVoice = voice.id;
                    refreshSheet();
                    player.previewVoice(voice.id, language, message -> {
                        previewingVoice = null;
                        if ("narrator".equals(sheetId)) refreshSheet();
                        if (message != null) Ui.toast(this, message);
                    });
                }));
                row.setBackground(Ui.ripple(this, selected ? Ui.SOFT : Color.TRANSPARENT, 12));
                row.setSelected(selected);
                row.setOnClickListener(v -> {
                    narratorPick = voice.id;
                    refreshSheet();
                });
                page.addView(row);
                addDivider(page);
            }
            settingRow(page, R.drawable.headphone, "Quản lý model", activePackName,
                    v -> openBookSheet("models", book, SETTINGS_SHEET));
            boolean changed = picked != null && !picked.equals(player.voiceId);
            if (changed && !packOf(picked).equals(packOf(player.voiceId)))
                sheetNote(page, "Giọng này thuộc model khác. Lần phát tới sẽ nạp model mới, mất vài giây.");
            TextView use = changed
                    ? designButton("Dùng giọng " + voiceLabel(picked), 0, 1, v -> {
                        player.setVoice(picked);
                        Ui.toast(this, "Đã đổi sang giọng " + voiceLabel(picked) + ".");
                        sheetBack();
                    })
                    : designButton("Xong", 0, 1, v -> sheetBack());
            finishDocked(page, use);
            return;
        }
        sheetNote(page, "Ngôn ngữ này dùng giọng đọc của Android.");
        sheetLabel(page, "Android TTS · " + viLanguage(language));
        LinearLayout row = Ui.row(this);
        row.setMinimumHeight(Ui.dp(this, 64));
        row.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.mic);
        icon.setColorFilter(Ui.PEACH);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22));
        iconParams.rightMargin = Ui.dp(this, 12);
        row.addView(icon, iconParams);
        LinearLayout text = Ui.column(this);
        TextView name = Ui.text(this, "Android TTS · " + viLanguage(language), 15, Ui.TEXT);
        name.setTypeface(Ui.sans(this, 700));
        name.setMaxLines(2);
        text.addView(name);
        text.addView(Ui.text(this, "Giọng hệ thống · " + Language.tag(language), 12.5f, Ui.MUTED));
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(Ui.icon(this, R.drawable.play, "Nghe thử giọng hệ thống", Ui.PEACH, 48, v -> {
            Ui.toast(this, "Đang chuẩn bị nghe thử…");
            player.previewVoice("", language, message ->
                    Ui.toast(this, message == null ? "Đã nghe thử xong." : message));
        }));
        page.addView(row);
        addDivider(page);
        Ui.add(page, designButton("Mở cài đặt đọc văn bản Android", R.drawable.tune, 0, v -> openTtsSettings()), 10);
        sheetNote(page, "Thiếu giọng " + viLanguage(language) + "? Cài ở đây.");
        Ui.add(page, designButton("Đổi ngôn ngữ đọc", R.drawable.languages, 0,
                v -> openBookSheet("languages", book, SETTINGS_SHEET)), 10);
        finishDocked(page, designButton("Xong", 0, 1, v -> sheetBack()));
    }

    private void openTtsSettings() {
        try {
            startActivity(new Intent("com.android.settings.TTS_SETTINGS"));
        } catch (RuntimeException e) {
            Ui.toast(this, "Mở Cài đặt Android → Quản lý chung → Đọc văn bản (Text-to-speech).");
        }
    }

    // ---------------------------------------------------------------- appearance

    /** Font, spacing and theme over the open page, so each change is seen on the real text. */
    private void typographySheet() {
        if (screen != READER) {
            openSheet("reading", READER);
            return;
        }
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = Ui.column(this);
        sheetLabel(body, "Cỡ chữ");
        body.addView(fontSizeRow(17, null));
        float spacing = lineSpacing();
        sheetLabel(body, "Giãn dòng");
        body.addView(Ui.slider(this, 1.0f, 2.0f, spacing, new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) getSharedPreferences("ui", 0).edit().putFloat("spacing", 1.0f + progress * 0.01f).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                invalidateReaderContent();
            }
        }));
        sheetLabel(body, "Giao diện");
        segmented(body, new String[]{"Đêm", "Đen tuyền", "Sáng", "Giấy"}, Ui.theme(this), which -> {
            getSharedPreferences("ui", 0).edit().putInt("theme", which).apply();
            if (ref[0] != null) ref[0].dismiss();
            show(READER);
            typographySheet();
        });
        TextView more = designButton("Tùy chọn khác", 0, 3, v -> {
            if (ref[0] != null) ref[0].dismiss();
            openSheet("reading", READER);
        });
        LinearLayout.LayoutParams moreParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        moreParams.topMargin = Ui.dp(this, 10);
        body.addView(more, moreParams);
        ref[0] = Ui.overlaySheet(this, "Chữ & giao diện", body);
    }

    /** A− / size / A+ row; saves the reading font and resizes {@code preview} when given. */
    private LinearLayout fontSizeRow(int labelSize, TextView preview) {
        final float[] font = {readingSize()};
        TextView sizeLabel = Ui.title(this, Math.round(font[0]) + " px", labelSize);
        sizeLabel.setGravity(Gravity.CENTER);
        TextView smaller = designButton("A−", 0, 0, null);
        TextView larger = designButton("A+", 0, 0, null);
        smaller.setContentDescription("Chữ nhỏ hơn");
        larger.setContentDescription("Chữ lớn hơn");
        View.OnClickListener resize = v -> {
            float next = Math.max(14f, Math.min(30f, Math.round(font[0]) + (v == larger ? 1f : -1f)));
            if (next == font[0]) return;
            font[0] = next;
            sizeLabel.setText(Math.round(next) + " px");
            if (preview != null) preview.setTextSize(next);
            getSharedPreferences("ui", 0).edit().putFloat("font", next).apply();
            invalidateReaderContent();
        };
        smaller.setOnClickListener(resize);
        larger.setOnClickListener(resize);
        LinearLayout row = Ui.row(this);
        row.addView(smaller, new LinearLayout.LayoutParams(Ui.dp(this, 64), Ui.dp(this, 48)));
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        labelParams.leftMargin = Ui.dp(this, 8);
        labelParams.rightMargin = Ui.dp(this, 8);
        row.addView(sizeLabel, labelParams);
        row.addView(larger, new LinearLayout.LayoutParams(Ui.dp(this, 64), Ui.dp(this, 48)));
        return row;
    }

    private void pageReading() {
        int theme = Ui.theme(this);
        float font = readingSize();
        float spacing = lineSpacing();
        LinearLayout page = sheetPage("Chữ & giao diện", null, null);

        LinearLayout preview = Ui.column(this);
        preview.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        preview.setBackground(Ui.outlined(this, Ui.themeBackground(this), Ui.LINE, 16));
        TextView previewText = Ui.text(this, readingPreviewText(), font, Ui.themeText(this));
        previewText.setTypeface(Ui.serifTypeface(this, 500));
        previewText.setLineSpacing(0, spacing);
        previewText.setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE);
        preview.addView(previewText);
        Ui.add(page, preview, 4);

        sheetLabel(page, "Cỡ chữ");
        Ui.add(page, fontSizeRow(18, previewText), 4);

        sheetLabel(page, "Giãn dòng");
        final TextView spacingLabel = Ui.title(this,
                String.format(Locale.ROOT, "%.2f", spacing).replace('.', ','), 17);
        spacingLabel.setPadding(0, 0, 0, Ui.dp(this, 2));
        page.addView(spacingLabel);
        SeekBar spacingBar = Ui.slider(this, 1.0f, 2.0f, spacing, new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float value = 1.0f + progress * 0.01f;
                spacingLabel.setText(String.format(Locale.ROOT, "%.2f", value).replace('.', ','));
                previewText.setLineSpacing(0, value);
                getSharedPreferences("ui", 0).edit().putFloat("spacing", value).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                invalidateReaderContent();
            }
        });
        page.addView(spacingBar);

        sheetLabel(page, "Giao diện");
        settingRow(page, R.drawable.moon, "Giao diện", themeLabel(theme), v -> {
            List<String> labels = Arrays.asList("Đêm", "Đen tuyền", "Sáng", "Giấy");
            Ui.choose(this, "Giao diện", labels, theme, which -> {
                getSharedPreferences("ui", 0).edit().putInt("theme", which).apply();
                invalidateReaderContent();
                Ui.toast(this, "Đã lưu giao diện " + themeLabel(which) + ".");
                refreshSheet();
            });
        });
        addAutoFollowSetting(page);
        String closeLabel = sheetReturn == READER ? "Xem trang đọc" : "Xong";
        finishDocked(page, designButton(closeLabel, 0, 1, v -> sheetBack()));
    }

    // ---------------------------------------------------------------- api/budget

    private void pageApi() {
        LinearLayout page = sheetPage("Gemini API", "Khóa được mã hóa bằng Android Keystore, chỉ lưu trên máy này: "
                + "không vào bản sao lưu, không ghi ra log, ReadIt không đọc khóa từ tệp.\n\n"
                + "Chỉ dùng model gemini-3.5-flash-lite. Chi phí tính theo số token do Gemini trả về.");
        boolean configured = player.gemini != null && player.gemini.configured();
        sheetNote(page, configured ? "Đã lưu khóa · mã hóa trên máy." : "Cần khóa Gemini để dịch.");
        sheetLabel(page, "Khóa API");
        EditText field = Ui.field(this, "Dán khóa Gemini API", "");
        field.setSingleLine(true);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setSaveEnabled(false);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        page.addView(field);
        TextView status = Ui.text(this, "", 12.5f, Ui.RED);
        page.addView(status);
        TextView save = designButton(configured ? "Thay khóa" : "Lưu khóa", R.drawable.key, 1, v -> {
            String value = field.getText().toString().trim();
            if (value.isEmpty()) {
                field.setError("Hãy dán khóa trước.");
                status.setText("Chưa nhập khóa.");
                return;
            }
            try {
                player.gemini.save(value);
                field.setText("");
                Ui.toast(this, "Đã lưu khóa.");
                refreshSheet();
            } catch (Exception e) {
                status.setText(errorText(e));
            }
        });
        Ui.add(page, save, 12);
        if (configured) {
            Ui.add(page, designButton("Xóa khóa", R.drawable.trash, 2, v ->
                    Ui.confirm(this, "Xóa khóa Gemini?", "Dịch sẽ dừng cho đến khi bạn thêm khóa mới.",
                            "Xóa khóa", () -> {
                                try {
                                    player.gemini.save("");
                                    Ui.toast(this, "Đã xóa khóa Gemini.");
                                    refreshSheet();
                                } catch (Exception e) {
                                    Ui.toast(this, errorText(e));
                                }
                            })), 8);
        }
        finishSheet(page);
    }

    private void pageBudget() {
        Library lib = player.library;
        double budget = player.translator.budget();
        double spent = player.translator.spentThisMonth();
        Library.UsageRow usage = lib.usageSince(lib.monthStart(0));
        int cached = lib.cachedRequestsSince(lib.monthStart(0));
        LinearLayout page = sheetPage("Chi phí và hạn mức", "Giá Gemini 3.5 Flash-Lite: $0,30 mỗi triệu token "
                + "đầu vào, $2,50 mỗi triệu token đầu ra (gồm token suy nghĩ).\n\n"
                + "Mỗi đoạn được giữ chỗ chi phí trước khi gửi, nên ứng dụng dừng trước khi vượt hạn mức. "
                + "Hạn mức 0 là không giới hạn.\n\n"
                + "Tháng này: " + usage.inputTokens + " token đầu vào · " + usage.outputTokens + " token đầu ra · "
                + usage.thinkingTokens + " token suy nghĩ · " + usage.cachedTokens + " token bộ nhớ đệm · "
                + cached + " yêu cầu trúng bộ nhớ đệm.");
        sheetSection(page, "Lượt dịch trong tháng");
        TextView spentLabel = Ui.title(this, Ui.money(spent)
                + (budget > 0 ? " / " + Ui.money(budget) : " đã chi"), 24);
        page.addView(spentLabel);
        sheetSection(page, "Hạn mức hằng tháng");
        if (!Double.isFinite(budget)) {
            sheetNote(page, "Hạn mức đã lưu không hợp lệ. Dịch tạm dừng cho đến khi bạn đặt lại.");
        } else {
            sheetNote(page, "USD mỗi tháng · 0 = không giới hạn.");
        }
        EditText field = Ui.field(this, "Hạn mức USD (0 = không giới hạn)", BudgetInput.format(budget));
        field.setSingleLine(true);
        // Present a decimal keypad without letting the number key listener silently strip
        // pasted characters before the full input can be validated.
        field.setRawInputType(android.text.InputType.TYPE_CLASS_NUMBER
                | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        page.addView(field);
        TextView error = Ui.text(this, "", 12.5f, Ui.RED);
        page.addView(error);
        Ui.add(page, designButton("Lưu hạn mức", R.drawable.check_circle, 1, v -> {
            try {
                double value = BudgetInput.parse(field.getText().toString());
                player.translator.budget(value);
                Ui.toast(this, value == 0 ? "Đặt hạn mức thành không giới hạn."
                        : "Đã lưu hạn mức: " + Ui.money(value) + ".");
                refreshSheet();
            } catch (NumberFormatException e) {
                field.setError("Số không hợp lệ.");
                error.setText("Nhập số từ 0 đến 1000000, tối đa 2 số lẻ, ví dụ 1,50.");
            }
        }), 10);
        finishSheet(page);
    }

    // ---------------------------------------------------------------- glossary

    private void pageGlossary() {
        Library.BookRow book = sheetBook();
        if (book == null) {
            LinearLayout page = sheetPage("Thuật ngữ", null, null);
            sheetNote(page, "Cần nhập sách trước khi thêm thuật ngữ.");
            page.addView(designButton("Về thư viện", R.drawable.library, 1, v -> show(LIBRARY)));
            finishSheet(page);
            return;
        }
        Library lib = player.library;
        LinearLayout page = sheetPage("Thuật ngữ", "Thuật ngữ được gửi kèm Gemini mỗi lần dịch và ưu tiên hơn "
                + "lựa chọn Tên riêng trong Hồ sơ dịch.\n\nChỉ áp dụng cho đoạn dịch mới; bản dịch đã lưu giữ nguyên.");
        sheetNote(page, "Sách này · " + book.title);
        List<Library.Entry> entries = lib.glossary(book.id);
        sheetLabel(page, "Thuật ngữ của sách · " + entries.size() + " mục");
        if (entries.isEmpty()) sheetNote(page, "Chưa có thuật ngữ nào.");
        for (Library.Entry entry : entries) {
            LinearLayout row = Ui.row(this);
            row.setMinimumHeight(Ui.dp(this, 60));
            row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            LinearLayout text = Ui.column(this);
            TextView source = Ui.text(this, entry.source, 15, Ui.TEXT);
            source.setTypeface(Ui.sans(this, 700));
            source.setMaxLines(2);
            text.addView(source);
            TextView target = Ui.text(this, "→ " + entry.target, 12.5f, Ui.MUTED);
            target.setLineSpacing(0, 1.15f);
            text.addView(target);
            row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            row.addView(Ui.icon(this, R.drawable.edit, "Sửa " + entry.source, Ui.MUTED, 48, v -> {
                glossarySource = entry.source;
                glossaryTarget = entry.target;
                refreshSheet();
            }));
            row.addView(Ui.icon(this, R.drawable.trash, "Xóa " + entry.source, Ui.RED, 48, v -> {
                lib.deleteGlossary(book.id, entry.source);
                glossarySource = "";
                glossaryTarget = "";
                Ui.toast(this, "Đã xóa thuật ngữ.");
                refreshSheet();
            }));
            page.addView(row);
            addDivider(page);
        }
        sheetLabel(page, "Thêm hoặc sửa thuật ngữ");
        EditText source = Ui.field(this, "Từ gốc", glossarySource);
        page.addView(source);
        EditText target = Ui.field(this, "Dịch thành", glossaryTarget);
        page.addView(target);
        TextView error = Ui.text(this, "", 12.5f, Ui.RED);
        page.addView(error);
        Ui.add(page, designButton("Lưu thuật ngữ", R.drawable.check_circle, 1, v -> {
            String key = source.getText().toString().trim();
            String value = target.getText().toString().trim();
            if (key.isEmpty()) { source.setError("Nhập thuật ngữ gốc."); return; }
            if (value.isEmpty()) { target.setError("Nhập cách dịch."); return; }
            lib.setGlossary(book.id, key, value);
            glossarySource = key;
            glossaryTarget = value;
            Ui.toast(this, "Đã lưu thuật ngữ.");
            refreshSheet();
        }), 10);
        finishSheet(page);
    }

    // --------------------------------------------------------------- downloads

    private void pageDownloads() {
        Library lib = player.library;
        boolean wifi = getSharedPreferences("settings", 0).getBoolean("downloadWifi", true);
        boolean charging = getSharedPreferences("settings", 0).getBoolean("downloadCharging", false);
        LinearLayout page = sheetPage("Tải ngoại tuyến", "Tải chạy nền. Mặc định chỉ tải văn bản; âm thanh chỉ "
                + "được tạo khi bạn chọn Sách nói.\n\nNội dung đã có trên máy sẽ không bị tải lại.");
        sheetSection(page, "Mạng");
        page.addView(switchRow("Chỉ dùng Wi-Fi", wifi,
                value -> getSharedPreferences("settings", 0)
                        .edit().putBoolean("downloadWifi", value).apply()));
        page.addView(switchRow("Chỉ tạo âm thanh khi đang sạc", charging,
                value -> getSharedPreferences("settings", 0)
                        .edit().putBoolean("downloadCharging", value).apply()));
        sheetSection(page, "Thư viện ngoại tuyến");
        long bytes = 0;
        for (Library.BookRow book : lib.books()) bytes += lib.bookSize(book.id);
        int count = lib.books().size();
        sheetNote(page, "Đã lưu " + Ui.size(bytes) + " · " + count + " sách");
        Ui.add(page, designButton("Tạo bản tải mới", R.drawable.download, 1,
                v -> openSheet("newdownload", SETTINGS_SHEET)), 6);
        Ui.add(page, designButton("Mở hàng đợi tải xuống", R.drawable.download, 0,
                v -> show(DOWNLOADS)), 8);
        finishSheet(page);
    }

    private void pageNewDownload() {
        Library lib = player.library;
        List<Library.BookRow> books = lib.books();
        if (books.isEmpty()) {
            LinearLayout page = sheetPage("Tạo bản tải", null, null);
            sheetNote(page, "Chưa có sách để tải. Hãy nhập sách trước.");
            page.addView(designButton("Về thư viện", R.drawable.library, 1, v -> show(LIBRARY)));
            finishSheet(page);
            return;
        }
        int start = 0;
        for (int i = 0; i < books.size(); i++) if (books.get(i).id == downloadBook) start = i;
        final int initialStart = start;
        LinearLayout page = sheetPage("Tạo bản tải", null, null);
        sheetLabel(page, "Sách");
        Spinner bookSpinner = new Spinner(this);
        List<String> names = new ArrayList<>();
        for (Library.BookRow book : books) names.add(book.title);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, names) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                TextView view = convertView instanceof TextView ? (TextView) convertView
                        : Ui.text(Reader.this, "", 15, Ui.TEXT);
                view.setText(names.get(position));
                view.setTypeface(Ui.sans(Reader.this, 560));
                view.setTextColor(Ui.TEXT);
                view.setBackgroundColor(Ui.PANEL);
                view.setMaxLines(2);
                view.setSingleLine(false);
                view.setPadding(Ui.dp(Reader.this, 14), Ui.dp(Reader.this, 10),
                        Ui.dp(Reader.this, 14), Ui.dp(Reader.this, 10));
                view.setMinHeight(Ui.dp(Reader.this, 48));
                return view;
            }
            @Override public View getDropDownView(int position, View convertView, ViewGroup parent) {
                TextView view = convertView instanceof TextView ? (TextView) convertView
                        : Ui.text(Reader.this, "", 15, Ui.TEXT);
                view.setText(names.get(position));
                view.setTypeface(Ui.sans(Reader.this, 540));
                view.setPadding(Ui.dp(Reader.this, 14), Ui.dp(Reader.this, 12),
                        Ui.dp(Reader.this, 14), Ui.dp(Reader.this, 12));
                view.setMinHeight(Ui.dp(Reader.this, 48));
                view.setBackgroundColor(Ui.PANEL);
                view.setTextColor(Ui.TEXT);
                return view;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        bookSpinner.setAdapter(adapter);
        bookSpinner.setSelection(initialStart, false);
        bookSpinner.setBackground(Ui.outlined(this, Ui.PANEL, Ui.LINE, 12));
        bookSpinner.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        page.addView(bookSpinner, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        sheetLabel(page, "Nội dung");
        String[] levelLabels = {"Gốc", "Bản dịch", "Sách nói (kèm âm thanh)"};
        String[] levels = {Downloads.ORIGINAL, Downloads.TRANSLATED, Downloads.AUDIOBOOK};
        final int[] chosenLevel = {downloadLevel};
        final int[] chosenScope = {downloadScope};
        choiceRows(page, levelLabels, chosenLevel[0], index -> {
            downloadLevel = index;
            refreshSheet();
        });

        Library.BookRow selected = books.get(Math.max(0, Math.min(initialStart, books.size() - 1)));
        JSONObject settings = lib.settings(selected);
        sheetLabel(page, "Phạm vi");
        String[] scopeLabels = {"Chương này", "3 chương kế tiếp", "5 chương kế tiếp", "10 chương kế tiếp", "Cả tập"};
        // A web book imports further chapters on demand; a stored book only has what is left from here.
        boolean openEnded = !lib.nextUrl(selected.id).isEmpty();
        int left = Downloads.targetChapters(lib, selected, "next:100000").size();
        int[] scopeCounts = {1, 3, 5, 10};
        boolean[] scopeEnabled = new boolean[scopeLabels.length];
        for (int i = 0; i < scopeEnabled.length; i++)
            scopeEnabled[i] = i == 0 || i == 4 || openEnded || scopeCounts[i - 1] <= left;
        if (!scopeEnabled[chosenScope[0]]) chosenScope[0] = 4;
        choices(page, scopeLabels, chosenScope[0], scopeEnabled, index -> {
            downloadScope = index;
            refreshSheet();
        });

        String target = Language.target(settings);
        String source = Language.source(settings, sampleText(selected));
        boolean same = Language.same(source, target);
        if (!same)
            sheetNote(page, "Dịch " + viLanguage(source) + " → " + viLanguage(target) + ".");
        else
            sheetNote(page, "Sách đã ở " + viLanguage(target) + ", không cần dịch.");

        sheetLabel(page, "Mạng");
        final LinearLayout wifiRow = switchRow("Chỉ dùng Wi-Fi", downloadWifi,
                value -> downloadWifi = value);
        page.addView(wifiRow);
        final LinearLayout chargingRow = switchRow("Chỉ tạo âm thanh khi đang sạc", downloadCharging,
                value -> downloadCharging = value);
        if (chosenLevel[0] == 2) {
            page.addView(chargingRow);
            sheetNote(page, "Tạo âm thanh tốn pin. Bật để chỉ chạy khi cắm sạc.");
        }
        TextView estimate = Ui.text(this, "", 13, Ui.PEACH);
        estimate.setPadding(0, Ui.dp(this, 8), 0, 0);
        page.addView(estimate);
        TextView error = Ui.text(this, "", 12.5f, Ui.RED);
        page.addView(error);
        Runnable refresh = () -> {
            String scope = scopeValue(chosenScope[0]);
            Library.BookRow book = books.get(Math.max(0, Math.min(bookSpinner.getSelectedItemPosition(),
                    books.size() - 1)));
            double cost = Downloads.estimate(player.translator, lib, book, levels[chosenLevel[0]], scope);
            String level = levels[chosenLevel[0]];
            String audio = "";
            if (Downloads.AUDIOBOOK.equals(level)) {
                long ms = 0;
                for (Library.ChapterRow chapter : Downloads.targetChapters(lib, book, scope))
                    ms += Durations.chapter(lib, chapter);
                audio = " · ~" + Ui.size(ms / 1000 * audioBytesPerSecond()) + " · " + spanText(ms) + " âm thanh";
            }
            if (Downloads.ORIGINAL.equals(level)) estimate.setText("Miễn phí.");
            else if (Language.same(Language.source(lib.settings(book), sampleText(book)),
                    Language.target(lib.settings(book))))
                estimate.setText("Không cần dịch · miễn phí" + audio + ".");
            else estimate.setText("Ước tính ~" + Ui.money(cost) + " phí Gemini" + audio + ".");
        };
        refresh.run();
        final Runnable update = refresh;
        Ui.add(page, designButton("Bắt đầu tải", R.drawable.download, 1, v -> {
            Library.BookRow book = books.get(Math.max(0, Math.min(bookSpinner.getSelectedItemPosition(),
                    books.size() - 1)));
            String level = levels[chosenLevel[0]];
            boolean sameBook = Language.same(Language.source(lib.settings(book), sampleText(book)),
                    Language.target(lib.settings(book)));
            boolean needsKey = !Downloads.ORIGINAL.equals(level) && !sameBook;
            if (needsKey && (player.gemini == null || !player.gemini.configured())) {
                error.setText("Cần khóa Gemini: Cài đặt → Gemini API.");
                return;
            }
            downloadLevel = chosenLevel[0];
            downloadScope = chosenScope[0];
            downloadWifi = switchChecked(wifiRow);
            if (chosenLevel[0] == 2) downloadCharging = switchChecked(chargingRow);
            getSharedPreferences("settings", 0).edit()
                    .putBoolean("downloadWifi", downloadWifi)
                    .putBoolean("downloadCharging", downloadCharging).apply();
            Downloads.start(this, lib, book.id, level, scopeValue(chosenScope[0]),
                    downloadWifi, chosenLevel[0] == 2 && downloadCharging);
            show(DOWNLOADS);
            Ui.toast(this, "Đã thêm vào hàng đợi tải.");
        }), 12);
        bookSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view,
                                                int position, long id) {
                if (position < 0 || position >= books.size()) return;
                boolean changed = downloadBook != books.get(position).id;
                downloadBook = books.get(position).id;
                // Scope limits depend on the book's remaining chapters.
                if (changed) refreshSheet(); else update.run();
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });
        finishSheet(page);
    }

    // -------------------------------------------------------------------- models

    private void pageModels() {
        LinearLayout page = sheetPage("Model giọng đọc", "Tiếng Việt đọc bằng model VieNeu chạy ngay trên máy. "
                + "Ngôn ngữ khác dùng giọng đọc của Android.\n\nModel chỉ tải một lần; chạm vào model đã cài để "
                + "cập nhật hoặc gỡ. Gói ZIP được kiểm tra manifest và SHA-256 trước khi cài.");
        final LinearLayout body = Ui.column(this);
        page.addView(body);
        body.addView(Ui.text(this, "Đang tải model…", 14, Ui.MUTED));
        finishSheet(page);
        final Playback bound = player;
        if (bound == null) return;
        io(() -> {
            List<ModelStore.Pack> installed;
            List<ModelStore.Pack> catalog;
            String catalogFailure = null;
            ModelStore.Pack active = null;
            try {
                installed = bound.models.installed();
            } catch (RuntimeException e) {
                installed = Collections.emptyList();
            }
            try {
                catalog = bound.models.catalog();
            } catch (IOException e) {
                catalog = Collections.emptyList();
                catalogFailure = e.getMessage();
            }
            try {
                active = bound.models.enginePack(bound.voiceId);
            } catch (Exception ignored) { }
            final List<ModelStore.Pack> result = installed;
            final List<ModelStore.Pack> available = catalog;
            final String catalogError = catalogFailure;
            final ModelStore.Pack activePack = active;
            post(() -> {
                if (screen != SETTINGS_SHEET || !"models".equals(sheetId)) return;
                body.removeAllViews();
                if (activePack == null) {
                    sheetNote(body, "Chưa có model tiếng Việt đang dùng.");
                } else {
                    LinearLayout heading = Ui.row(this);
                    TextView name = Ui.title(this, activePack.name, 20);
                    name.setMaxLines(2);
                    heading.addView(name, new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                    heading.addView(badge("Đang dùng", 0xffbcdfc9, 0xff233830));
                    body.addView(heading);
                    long disk = bound.models.sizeOnDisk(activePack.id);
                    TextView summary = Ui.text(this, viPackKind(activePack.kind) + " · "
                            + Ui.size(disk > 0 ? disk : activePack.sizeBytes), 12.5f, Ui.MUTED);
                    summary.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
                    body.addView(summary);
                    settingRow(body, R.drawable.info, "Chi tiết kỹ thuật", "", v -> modelDetails(activePack));
                    settingRow(body, R.drawable.mic, "Chọn giọng", voiceLabel(bound.voiceId),
                            v -> openBookSheet("narrator", sheetBook(), SETTINGS_SHEET));
                }
                sheetSection(body, "Đã cài");
                if (result.isEmpty()) {
                    sheetNote(body, "Chưa cài model nào.");
                } else {
                    for (ModelStore.Pack pack : result) {
                        boolean isActive = activePack != null && activePack.id.equals(pack.id)
                                && activePack.version.equals(pack.version);
                        LinearLayout card = Ui.column(this);
                        card.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
                        LinearLayout titleRow = Ui.row(this);
                        TextView name = Ui.text(this, pack.name, 15, Ui.TEXT);
                        name.setTypeface(Ui.sans(this, 700));
                        name.setMaxLines(2);
                        titleRow.addView(name, new LinearLayout.LayoutParams(0,
                                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                        if (isActive) titleRow.addView(badge("Đang dùng", 0xffbcdfc9, 0xff233830));
                        card.addView(titleRow);
                        ModelStore.Pack update = null;
                        for (ModelStore.Pack candidate : available)
                            if (candidate.updatable && candidate.id.equals(pack.id)) update = candidate;
                        if (update != null) titleRow.addView(badge("Có bản cập nhật", Ui.PEACH, Ui.SOFT));
                        TextView meta = Ui.text(this, viPackKind(pack.kind) + " · "
                                + Ui.size(pack.sizeBytes)
                                + (pack.thirdParty ? " · Gói bên thứ ba" : ""), 12, Ui.MUTED);
                        meta.setPadding(0, Ui.dp(this, 3), 0, 0);
                        card.addView(meta);
                        card.setBackground(Ui.ripple(this, Color.TRANSPARENT, 12));
                        final ModelStore.Pack newer = update;
                        card.setOnClickListener(v -> modelMenu(pack, newer));
                        card.setContentDescription(pack.name + (isActive ? ", đang dùng" : "")
                                + (newer != null ? ", có bản cập nhật" : "") + ". Chạm để xem tùy chọn.");
                        body.addView(card);
                        addDivider(body);
                    }
                }
                List<ModelStore.Pack> installable = new ArrayList<>();
                for (ModelStore.Pack pack : available) if (!pack.installed) installable.add(pack);
                sheetSection(body, "Có thể cài thêm");
                if (catalogError != null) sheetNote(body, "Không tải được danh mục: " + catalogError);
                else if (installable.isEmpty()) sheetNote(body, "Đã cài mọi model trong danh mục.");
                for (ModelStore.Pack pack : installable) {
                    LinearLayout row = Ui.row(this);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
                    LinearLayout text = Ui.column(this);
                    TextView name = Ui.text(this, pack.name, 15, Ui.TEXT);
                    name.setTypeface(Ui.sans(this, 700));
                    name.setMaxLines(2);
                    text.addView(name);
                    TextView meta = Ui.text(this, viPackKind(pack.kind) + " · " + Ui.size(pack.sizeBytes),
                            12, Ui.MUTED);
                    meta.setPadding(0, Ui.dp(this, 3), 0, 0);
                    text.addView(meta);
                    row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                    TextView install = designButton("Cài", R.drawable.download, 0,
                            v -> Models.install(this, bound, pack));
                    install.setContentDescription("Cài " + pack.name);
                    row.addView(install);
                    body.addView(row);
                    addDivider(body);
                }
                sheetSection(body, "Nhập thủ công");
                settingRow(body, R.drawable.folder, "Nhập model từ ZIP", "", v -> {
                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                    intent.putExtra(Intent.EXTRA_MIME_TYPES,
                            new String[]{"application/zip", "application/octet-stream"});
                    startActivityForResult(intent, REQUEST_MODEL_ZIP);
                });
                settingRow(body, R.drawable.download, "Nhập từ liên kết", "", v -> Models.addFromLink(this, player));
            });
        });
    }

    /** Per-model actions: details, update when the catalog has a newer version, remove. */
    private void modelMenu(ModelStore.Pack pack, ModelStore.Pack update) {
        List<String> items = new ArrayList<>(List.of("Chi tiết kỹ thuật"));
        if (update != null) items.add("Cập nhật");
        items.add("Gỡ model");
        Ui.choose(this, pack.name, items, which -> {
            switch (items.get(which)) {
                case "Chi tiết kỹ thuật": modelDetails(pack); break;
                case "Cập nhật": Models.install(this, player, update); break;
                default: Models.confirmRemove(this, player, pack); break;
            }
        });
    }

    private void modelDetails(ModelStore.Pack pack) {
        LinearLayout body = Ui.dialogBody(this);
        if (pack.description != null && !pack.description.isEmpty() && !pack.description.equals(pack.name))
            kvBlock(body, "Mô tả", pack.description);
        kvBlock(body, "ID", pack.id);
        kvBlock(body, "Phiên bản", pack.version);
        kvBlock(body, "Loại", viPackKind(pack.kind) + " · " + pack.engine + " · " + pack.arch);
        if (pack.thirdParty) kvBlock(body, "Nguồn", "Gói bên thứ ba");
        long disk = player.models.sizeOnDisk(pack.id);
        kvBlock(body, "Dung lượng trên máy", Ui.size(disk > 0 ? disk : pack.sizeBytes));
        if ("engine".equals(pack.kind)) {
            int rate = "nano".equals(pack.engine) ? Nano.SAMPLE_RATE : Turbo.SAMPLE_RATE;
            kvBlock(body, "Tần số mẫu", (rate / 1000) + " kHz");
        }
        if (pack.license != null && !pack.license.isEmpty()) kvBlock(body, "Giấy phép", pack.license);
        if (!pack.requires.isEmpty()) kvBlock(body, "Phụ thuộc", TextUtils.join("\n", pack.requires));
        Ui.sheet(this, pack.name, body);
    }

    // -------------------------------------------------------------- book settings

    private void pageBook() {
        Library.BookRow book = sheetBook();
        if (book == null) {
            LinearLayout page = sheetPage("Cài đặt sách", null, null);
            sheetNote(page, "Sách này không còn trong thư viện.");
            page.addView(designButton("Về thư viện", R.drawable.library, 1, v -> show(LIBRARY)));
            finishSheet(page);
            return;
        }
        final Library lib = player.library;
        JSONObject settings = lib.settings(book);
        final String target = Language.target(settings);
        final String source = Language.source(settings, sampleText(book));
        final boolean same = Language.same(source, target);
        LinearLayout page = sheetPage("Cài đặt sách", "Xong", this::sheetBack);
        TextView bookTitle = Ui.serif(this, book.title, 22, Ui.TEXT);
        bookTitle.setLineSpacing(0, 1.15f);
        page.addView(bookTitle);
        if (book.author != null && !book.author.trim().isEmpty()) {
            TextView author = Ui.text(this, book.author, 12.5f, Ui.MUTED);
            author.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
            page.addView(author);
        }

        sheetSection(page, "Ngôn ngữ");
        settingRow(page, R.drawable.languages, "Ngôn ngữ",
                viLanguage(source) + " → " + viLanguage(target),
                v -> openBookSheet("languages", book, SETTINGS_SHEET));
        if (same) sheetNote(page, "Ngôn ngữ gốc và ngôn ngữ dịch trùng nhau · bỏ qua bản dịch");

        sheetSection(page, "Giọng đọc");
        if (Language.VI.equals(target)) {
            if (player.voiceList.isEmpty()) {
                sheetNote(page, "Chưa cài giọng tiếng Việt.");
                settingRow(page, R.drawable.headphone, "Quản lý model", "Chưa cài",
                        v -> openBookSheet("models", book, SETTINGS_SHEET));
            } else {
                String chosen = player.bookVoice(settings);
                settingRow(page, R.drawable.mic, "Chọn giọng đọc", voiceLabel(chosen), v -> {
                    if (player.book != null && player.book.id == book.id)
                        openBookSheet("narrator", book, SETTINGS_SHEET);
                    else Ui.toast(this, "Mở sách này để đổi giọng đọc.");
                });
                settingRow(page, R.drawable.headphone, "Model giọng đọc", activeModelName(),
                        v -> openBookSheet("models", book, SETTINGS_SHEET));
            }
        } else {
            settingRow(page, R.drawable.mic, "Giọng đọc", "Android TTS",
                    v -> openBookSheet("narrator", book, SETTINGS_SHEET));
        }

        sheetSection(page, "Chế độ đọc");
        String[] modes = {"Gốc", viLanguage(target), "Song ngữ"};
        int modeIndex = Reading.BILINGUAL.equals(settings.optString("mode", player.mode)) ? 2
                : Reading.ORIGINAL.equals(settings.optString("mode", player.mode)) ? 0 : 1;
        final int initialMode = modeIndex;
        segmented(page, modes, initialMode, index -> {
            String value = index == 0 ? Reading.ORIGINAL : index == 1 ? Reading.VIETNAMESE : Reading.BILINGUAL;
            if (player.book != null && player.book.id == book.id) player.setMode(value);
            else saveBookSetting(book, "mode", value);
            invalidateReaderContent();
            refreshSheet();
        });
        if (same && initialMode != 0)
            sheetNote(page, "Trùng ngôn ngữ gốc nên hiển thị bản gốc.");

        sheetSection(page, "Tốc độ phát");
        float speed = (float) settings.optDouble("speed", player.speed);
        final TextView speedLabel = Ui.text(this, speedText(speed), 14, Ui.PEACH);
        speedLabel.setTypeface(Ui.sans(this, 650));
        page.addView(speedLabel);
        SeekBar speedBar = Ui.slider(this, 0.5f, 2.5f, speed, new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                speedLabel.setText(speedText(0.5f + progress * 0.02f));
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                float value = 0.5f + seekBar.getProgress() * 0.02f;
                if (player.book != null && player.book.id == book.id) player.setSpeed(value);
                else saveBookSetting(book, "speed", (double) value);
            }
        });
        page.addView(speedBar);

        sheetSection(page, "Âm thanh nền");
        JSONArray music = settings.optJSONArray("music");
        int tracks = music == null ? 0 : music.length();
        sheetNote(page, tracks + " bản nhạc cho sách này.");
        page.addView(designButton("Nhạc có sẵn", R.drawable.music_note, 0, v -> {
            JSONObject current = lib.settings(book);
            List<String> values = new ArrayList<>();
            JSONArray existing = current.optJSONArray("music");
            if (existing != null) for (int i = 0; i < existing.length(); i++) values.add(existing.optString(i));
            chooseBuiltinMusic(values, selected -> {
                JSONArray list = new JSONArray();
                for (String value : selected) list.put(value);
                try {
                    lib.updateSetting(book.id, "music", list);
                    JSONObject fresh = lib.settings(book);
                    if (player.book != null && player.book.id == book.id)
                        player.setMusic(selected, fresh.optBoolean("musicLoop", true),
                                (float) fresh.optDouble("musicVolume", 0.25));
                } catch (JSONException e) {
                    Ui.toast(this, "Không thể lưu cài đặt: dữ liệu cài đặt bị lỗi.");
                    return;
                }
                Ui.toast(this, "Đã lưu danh sách nhạc nền.");
                refreshSheet();
            });
        }));
        page.addView(designButton("Thêm nhạc từ máy", R.drawable.music_note, 0, v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("audio/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            pendingMusicBook = book.id;
            startActivityForResult(intent, REQUEST_BOOK_MUSIC);
        }));
        page.addView(switchRow("Lặp lại danh sách", settings.optBoolean("musicLoop", true),
                value -> {
                    saveBookSetting(book, "musicLoop", value);
                    if (player.book != null && player.book.id == book.id) player.setMusicLoop(value);
                }));

        sheetSection(page, "Dịch & phát âm");
        settingRow(page, R.drawable.edit, "Hồ sơ dịch", profileSummary(),
                v -> openBookSheet("profile", book, SETTINGS_SHEET));
        int glossaryCount = lib.glossary(book.id).size();
        settingRow(page, R.drawable.book_open, "Thuật ngữ", glossaryCount + " mục",
                v -> openBookSheet("glossary", book, SETTINGS_SHEET));
        int nameCount = lib.ownPronunciations(book.id).size();
        settingRow(page, R.drawable.mic, "Phát âm tên riêng",
                nameCount == 0 ? "Chưa có" : nameCount + " mục",
                v -> openBookSheet("names", book, SETTINGS_SHEET));
        finishSheet(page);
    }

    private void addBookMusicUris(long bookId, List<Uri> uris) {
        if (player == null || player.library == null) return;
        Library.BookRow book = player.library.book(bookId);
        if (book == null) return;
        List<String> values = new ArrayList<>();
        JSONObject updated = player.library.settings(book);
        JSONArray existing = updated.optJSONArray("music");
        if (existing != null) for (int i = 0; i < existing.length(); i++) {
            String value = existing.optString(i);
            if (BuiltinMusic.title(Uri.parse(value)) != null) values.add(value);
        }
        for (Uri uri : uris) {
            persist(uri);
            values.add(uri.toString());
        }
        JSONArray playlist = new JSONArray();
        for (String value : values) playlist.put(value);
        try {
            player.library.updateSetting(book.id, "music", playlist);
            JSONObject fresh = player.library.settings(player.library.book(book.id));
            if (player.book != null && player.book.id == book.id)
                player.setMusic(values, fresh.optBoolean("musicLoop", true),
                        (float) fresh.optDouble("musicVolume", 0.25));
        } catch (JSONException e) {
            Ui.toast(this, "Không thể lưu cài đặt: dữ liệu cài đặt bị lỗi.");
            return;
        }
        Ui.toast(this, "Đã lưu danh sách nhạc nền.");
        refreshSheet();
    }

    private void aboutDialog() {
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = Ui.dialogBody(this);
        TextView copy = Ui.text(this, "ReadIt 1.0 · After Dark\n"
                + "Dịch bằng Gemini với khóa của bạn, đọc bằng VieNeu ngay trên máy.\n\n"
                + "Gemini là nhãn hiệu của Google. VieNeu-TTS được cấp phép theo Apache-2.0.", 14.5f, Ui.MUTED);
        copy.setLineSpacing(Ui.dp(this, 4), 1.18f);
        body.addView(copy, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView close = Ui.sheetButton(this, "Đóng", 0, Ui.STYLE_PRIMARY,
                v -> { if (ref[0] != null) ref[0].dismiss(); });
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        closeParams.topMargin = Ui.dp(this, 18);
        body.addView(close, closeParams);
        ref[0] = Ui.sheet(this, "Về ReadIt", body);
    }

    private void licensesDialog() {
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = Ui.dialogBody(this);
        TextView copy = Ui.text(this, "Be Vietnam Pro và Lora được cấp phép theo SIL Open Font License 1.1.\n\n"
                + "Bộ biểu tượng nét mảnh theo Lucide (Giấy phép ISC).\n\n"
                + "Thông báo đầy đủ nằm trong fonts/NOTICE.txt và fonts/OFL-*.txt trong ứng dụng.\n\n"
                + BuiltinMusic.credits() + "\n"
                + "Ảnh bìa và minh họa nội dung thuộc bản quyền của các chủ sở hữu tương ứng. Chúng chỉ được "
                + "tải về cho sách bạn nhập và lưu trong bộ nhớ riêng của ứng dụng.", 14, Ui.MUTED);
        copy.setLineSpacing(Ui.dp(this, 4), 1.18f);
        body.addView(copy, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView close = Ui.sheetButton(this, "Đóng", 0, Ui.STYLE_PRIMARY,
                v -> { if (ref[0] != null) ref[0].dismiss(); });
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        closeParams.topMargin = Ui.dp(this, 18);
        body.addView(close, closeParams);
        ref[0] = Ui.sheet(this, "Phông chữ, biểu tượng & giấy phép", body);
    }

    private void bookmarksForBook() {
        if (player == null) return;
        List<Library.BookRow> books = player.library.books();
        if (books.isEmpty()) { Ui.toast(this, "Hãy nhập một cuốn sách trước."); return; }
        if (player.book != null) {
            bookmarksDialog(player.book);
            return;
        }
        List<String> names = new ArrayList<>();
        for (Library.BookRow book : books) names.add(book.title);
        Ui.choose(this, "Dấu trang & ghi chú", names, which -> bookmarksDialog(books.get(which)));
    }

    // ------------------------------------------------------------------ reader menu

    private void readerMenu() {
        if (player == null || player.book == null) return;
        Library.BookRow book = player.book;
        // The timer, speed and voice already sit on the dock and player, so the menu leaves them out.
        List<String> headers = List.of("Điều hướng", screen == PLAYER ? "Nghe" : "Hiển thị", "Sách này");
        List<List<String>> groups = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        List<String> move = new ArrayList<>(List.of("Mục lục", "Dấu trang và ghi chú"));
        actions.add(this::chapterList);
        actions.add(() -> bookmarksDialog(book));
        if (player.chapterIndex > 0) {
            move.add("Chương trước");
            actions.add(() -> { player.previousChapter(); updatePlayer(); });
        }
        move.add("Chương sau");
        actions.add(() -> { player.nextChapter(); updatePlayer(); });
        groups.add(move);
        if (screen == PLAYER) {
            groups.add(List.of("Mở trang đọc", "Chế độ dịch"));
            actions.add(this::openReadAlong);
            actions.add(this::modeDialog);
        } else {
            groups.add(List.of("Chữ và giao diện", "Chế độ dịch",
                    immersive ? "Thoát toàn màn hình" : "Toàn màn hình"));
            actions.add(this::typographySheet);
            actions.add(this::modeDialog);
            actions.add(() -> applyImmersive(!immersive));
        }
        groups.add(List.of("Cài đặt sách", "Cách đọc tên riêng"));
        actions.add(() -> openBookSheet("book", book, READER));
        actions.add(() -> openBookSheet("names", book, READER));
        Ui.chooseSections(this, screen == PLAYER ? "Đang nghe" : "Đang đọc", null, headers, groups, -1,
                which -> actions.get(which).run());
    }

    private void modeDialog() {
        if (player == null) return;
        String target = targetLabel();
        if ("Vietnamese".equals(target)) target = "Tiếng Việt";
        else if ("English".equals(target)) target = "Tiếng Anh";
        else if ("Japanese".equals(target)) target = "Tiếng Nhật";
        else if ("Chinese".equals(target)) target = "Tiếng Trung";
        else if ("Korean".equals(target)) target = "Tiếng Hàn";
        List<String> items = List.of("Nguyên bản", target, "Song ngữ");
        String mode = playerMode();
        int current = Reading.BILINGUAL.equals(mode) ? 2 : Reading.VIETNAMESE.equals(mode) ? 1 : 0;
        Ui.choose(this, "Chế độ dịch", items, current, which -> {
            player.setMode(which == 0 ? Reading.ORIGINAL : which == 1 ? Reading.VIETNAMESE : Reading.BILINGUAL);
            refreshScreen();
        });
    }

    /** Long-press menu for one passage; every action targets the pressed passage, not the playhead. */
    private void passageMenu(int passage, int sentence) {
        if (player == null || player.book == null) return;
        String quote = sentenceText(passage, sentence);
        List<String> items = new ArrayList<>(List.of("Phát từ đây", "Thêm dấu trang", "Thêm ghi chú",
                "Sao chép đoạn văn"));
        if (readerNeedsTranslation) items.addAll(List.of("Dịch lại đoạn này", "Sửa bản dịch"));
        items.add("Tạo lại âm thanh đoạn này");
        Ui.choose(this, "Đoạn " + (passage + 1), quote, items, which -> {
            switch (items.get(which)) {
                case "Phát từ đây":
                    player.playFrom(passage, sentence);
                    enableReaderFollow(true);
                    break;
                case "Thêm dấu trang": addBookmark(passage, sentence, false); break;
                case "Thêm ghi chú": addBookmark(passage, sentence, true); break;
                case "Sao chép đoạn văn": copyPassage(passage); break;
                case "Dịch lại đoạn này": player.retranslate(passage); break;
                case "Sửa bản dịch": editTranslation(passage); break;
                default: player.regenerateAudio(passage); break;
            }
        });
    }

    private String sentenceText(int passage, int sentence) {
        Reading.View view = adapterPassageView(passage);
        if (view == null || sentence < 0 || sentence >= view.sentences.size()) return "";
        return view.sentences.get(sentence).text;
    }

    private void editTranslation(int passage) {
        if (player == null) return;
        String current = player.translationOf(passage);
        if (current == null) current = "";
        String target = targetLabel();
        if ("Vietnamese".equals(target)) target = "Tiếng Việt";
        else if ("English".equals(target)) target = "Tiếng Anh";
        else if ("Japanese".equals(target)) target = "Tiếng Nhật";
        else if ("Chinese".equals(target)) target = "Tiếng Trung";
        else if ("Korean".equals(target)) target = "Tiếng Hàn";
        Ui.promptQuoted(this, "Sửa bản dịch", player.original(passage), target + " cho đoạn này", current,
                true, false, "Lưu", value -> !value.isEmpty(), "Bản dịch không được để trống.", value -> {
                    player.editTranslation(passage, value);
                    invalidateReaderContent();
                });
    }

    private void addBookmark(int passage, int sentence, boolean withNote) {
        if (player == null || player.book == null || player.chapter == null) return;
        Library.BookRow book = player.book;
        Library.ChapterRow chapter = player.chapter;
        Reading.View view = safePassageView(passage);
        int offset = sentence >= 0 && sentence < view.sentences.size() ? view.sentences.get(sentence).start : 0;
        if (withNote) {
            Ui.promptQuoted(this, "Thêm ghi chú", sentenceText(passage, sentence), "Ghi chú", "", true, false,
                    "Lưu", null, null, value -> {
                        player.library.addBookmark(book.id, chapter.id, passage, sentence, offset, value);
                        updateBookmarkIcon();
                        Ui.toast(this, "Đã lưu ghi chú.");
                    });
            return;
        }
        long id = player.library.addBookmark(book.id, chapter.id, passage, sentence, offset, "");
        updateBookmarkIcon();
        Ui.snackbar(this, "Đã thêm dấu trang.", "Hoàn tác", () -> {
            player.library.deleteBookmark(id);
            updateBookmarkIcon();
        });
    }

    /** Bookmark on the passage being read, if any; the header icon toggles it. */
    private Library.Bookmark currentBookmark() {
        if (player == null || player.book == null || player.chapter == null) return null;
        for (Library.Bookmark bookmark : player.library.bookmarks(player.book.id))
            if (bookmark.chapterId == player.chapter.id && bookmark.passageIndex == player.passageIndex)
                return bookmark;
        return null;
    }

    private void toggleBookmark() {
        Library.Bookmark existing = currentBookmark();
        if (existing == null) {
            addBookmark(player.passageIndex, player.sentenceIndex, false);
            return;
        }
        player.library.deleteBookmark(existing.id);
        updateBookmarkIcon();
        Ui.snackbar(this, "Đã bỏ dấu trang.", "Hoàn tác", () -> restoreBookmark(existing));
    }

    private void restoreBookmark(Library.Bookmark bookmark) {
        player.library.addBookmark(bookmark.bookId, bookmark.chapterId, bookmark.passageIndex,
                bookmark.sentenceIndex, bookmark.charOffset, bookmark.note);
        updateBookmarkIcon();
    }

    private void updateBookmarkIcon() {
        if (readerBookmark == null) return;
        boolean marked = currentBookmark() != null;
        readerBookmarkPassage = player == null ? -1 : player.passageIndex;
        readerBookmark.setImageResource(marked ? R.drawable.bookmark : R.drawable.bookmark_outline);
        readerBookmark.setColorFilter(marked ? highlightColor() : readerInk);
        readerBookmark.setContentDescription(marked ? "Bỏ dấu trang" : "Đánh dấu");
    }

    private void copyPassage(int passage) {
        String text = safePassageView(passage).text;
        android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
        clipboard.setPrimaryClip(ClipData.newPlainText("Đoạn văn", text));
        Ui.toast(this, "Đã sao chép đoạn văn.");
    }

    private void chapterList() {
        if (player == null || player.book == null) return;
        List<Library.ChapterRow> chapters = player.library.chapters(player.book.id);
        List<String> names = new ArrayList<>(chapters.size());
        int ordinal = 0;
        long activeChapterId = player.chapter == null ? -1 : player.chapter.id;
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
                    if (!fromPlayer) readerRestoreSuppressed = true;
                    player.openChapter(chapters.get(which).id, 0, 0, 0);
                    if (!fromPlayer) show(READER);
                });
                return convertView;
            }
        });
        if (current > 0) list.setSelection(Math.max(0, current - 3));
        dialog[0] = Ui.listSheet(this, "Mục lục", list);
    }


    private void speedDialog() {
        if (player == null) return;
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = Ui.dialogBody(this);
        final TextView label = Ui.text(this, Ui.speed(player.speed), 20, Ui.PEACH);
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
                    boolean selected = Math.abs(player.speed - preset) < 0.001f;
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
        SeekBar bar = Ui.slider(this, 0.5f, 2.5f, player.speed, new SeekBar.OnSeekBarChangeListener() {
            private boolean dragging;
            private float speedValue(int progress) {
                return Math.round((0.5f + progress * 0.02f) * 20) / 20f;
            }
            private void commit(int progress) {
                if (player == null) return;
                float value = speedValue(progress);
                if (Math.abs(player.speed - value) > 0.0001f) {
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

    private void sleepDialog() {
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

    private void exportArchive() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/zip").putExtra(Intent.EXTRA_TITLE, "readit-export.zip");
        startActivityForResult(intent, REQUEST_EXPORT);
    }

    private void importArchive() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip"});
        startActivityForResult(intent, REQUEST_IMPORT);
    }

    private void runTransfer(boolean export, Uri uri) {
        if (player == null || player.library == null) return;
        final Library lib = player.library;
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

    private void bookmarksDialog(Library.BookRow book) {
        if (player == null || book == null) return;
        Library lib = player.library;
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
                readerRestoreSuppressed = true;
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
    private String bookmarkExcerpt(Library lib, Map<Long, List<String>> cache, Library.Bookmark bookmark,
                                   Library.ChapterRow chapter) {
        if (player.chapter != null && player.chapter.id == bookmark.chapterId)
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

    private void importMenu() {
        List<String> items = List.of("Từ liên kết web", "Từ tệp (EPUB, TXT, HTML)", "Dán văn bản");
        Ui.choose(this, "Nhập sách", items, which -> {
            if (which == 0) importLink(null);
            else if (which == 1) pickImportFile();
            else importPaste();
        });
    }

    private void importLink(String prefill) {
        Ui.promptAction(this, "Nhập từ liên kết", "https://…", prefill, false, false, "Nhập",
                value -> value.matches("(?i)https?://\\S+"), "Dán liên kết HTTP hoặc HTTPS.",
                value -> runImport("Đang nhập liên kết", (lib, op) -> Importer.url(lib, value,
                        (done, total, detail) -> postOperationProgress(op, activity -> {
                            if (detail != null) Ui.toast(activity, detail);
                        }), op.cancelled::get), true));
    }

    private void pickImportFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                        "text/plain", "text/html", "application/epub+zip", "application/xhtml+xml"});
        startActivityForResult(intent, REQUEST_FILE);
    }

    private void importPaste() {
        importPaste("", "");
    }

    private void importPaste(String initialTitle, String initialText) {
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

    private void runImport(String label, ImportTask task) {
        runImport(label, task, false);
    }

    private void runImport(String label, ImportTask task, boolean cancelable) {
        if (player == null || player.library == null) return;
        final Library lib = player.library;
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

    private void showImportError(Throwable error) {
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

    private void receive(Intent intent) {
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

    private void persist(Uri uri) {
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

    private void applySystemBarAppearance(boolean light) {
        if (Build.VERSION.SDK_INT < 30) return;
        WindowInsetsController controller = getWindow().getInsetsController();
        if (controller == null) return;
        int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        controller.setSystemBarsAppearance(light ? mask : 0, mask);
    }

    private void applyImmersive(boolean value) {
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
        if (screen == READER && readerChromeHidden) { toggleReaderChrome(); return; }
        if (immersive) { applyImmersive(false); return; }
        if (screen == READER) show(readerOrigin);
        else if (screen == PLAYER) show(playerOrigin);
        else if (screen == BOOK) show(bookOrigin);
        else if (screen == SETTINGS_SHEET) sheetBack();
        else if (screen == DOWNLOADS || screen == SETTINGS) show(LIBRARY);
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        chapterMetaToken++;
        downloadsMetaToken++;
        handler.removeCallbacksAndMessages(null);
        detachOperations(this);
        for (AlertDialog dialog : new ArrayList<>(progressDialogs)) dismissProgress(dialog);
        progressDialogs.clear();
        if (soundDialog != null) {
            try {
                if (soundDialog.isShowing()) soundDialog.dismiss();
            } catch (IllegalArgumentException ignored) {
                // The activity window may already be gone.
            }
            soundDialog = null;
        }
        if (player != null) player.removeListener(playerChanged);
        ioExecutor.shutdown();
        try {
            unbindService(connection);
        } catch (IllegalArgumentException ignored) {
            // Not bound.
        }
        super.onDestroy();
    }
}
