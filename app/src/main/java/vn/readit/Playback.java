package vn.readit;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import vn.readit.Library.BookRow;
import vn.readit.Library.ChapterRow;
import vn.readit.Library.ResumeRow;
import vn.readit.Library.Translation;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Narration player and foreground service. Sentence-level audio is synthesized on demand,
 * cached by {@link AudioStore}, and played from local files. The reader observes this
 * service; Gemini translation happens here so downloads and playback share the same cache.
 */
public final class Playback extends Service {
    static final String ACTION_TOGGLE = "vn.readit.toggle";
    static final String ACTION_NEXT = "vn.readit.next";
    static final String ACTION_PREVIOUS = "vn.readit.previous";
    static final String ACTION_STOP = "vn.readit.stop";
    static final String ACTION_FORWARD = "vn.readit.forward";
    static final String ACTION_BACK = "vn.readit.back";
    private static final String ACTION_START = "vn.readit.start";
    private static final String CHANNEL = "audio";
    private static final int NOTIFICATION = 1;
    private static final long LONG_PAUSE_MS = 60_000;
    private static final long WAKE_TIMEOUT_MS = 15 * 60_000L;
    private static final long ENGINE_LEASE_WAIT_MS = 15_000L;

    final class Binding extends Binder {
        Playback get() { return Playback.this; }
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "readit-play"));
    private final ExecutorService prefetch = Executors.newSingleThreadExecutor(r -> new Thread(r, "readit-prefetch"));
    private final ExecutorService translateRetry = Executors.newSingleThreadExecutor(r -> new Thread(r, "readit-retry"));
    private final ExecutorService sourceExec = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "readit-source");
        thread.setDaemon(true);
        return thread;
    });
    private final ExecutorService cleanup = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "readit-release");
        thread.setDaemon(true);
        return thread;
    });
    private final ExecutorService seekExec = Executors.newSingleThreadExecutor(r -> new Thread(r, "readit-seek"));
    private final ExecutorService resumeWriter = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "readit-resume");
        thread.setDaemon(true);
        return thread;
    });
    private final ExecutorService streamCloser = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "readit-close");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicReference<SeekRequest> pendingSeek = new AtomicReference<>();
    private final AtomicReference<PositionUpdate> pendingPosition = new AtomicReference<>();
    private final AtomicBoolean positionDrainPosted = new AtomicBoolean();
    private final AtomicBoolean seekPumpRunning = new AtomicBoolean();
    private final AtomicLong seekEpoch = new AtomicLong();
    private final AtomicLong seekSerial = new AtomicLong();
    private final AtomicLong prefetchToken = new AtomicLong();
    private final AtomicBoolean publishPending = new AtomicBoolean();
    private final Object prefetchLock = new Object();
    private int prefetchLastGen = -1;
    private int prefetchLastAnchor = -1;
    private long prefetchLastToken = -1;
    // The passage that stopped narration for a missing translation. A successful manual retry
    // resumes playback only while this exact session/passage is still current and not paused.
    private volatile int blockedGen = -1;
    private volatile int blockedPassage = -1;
    private final Object pauseLock = new Object();
    private final AudioAttributes audioAttributes = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();

    Library library;
    ModelStore models;
    Gemini gemini;
    Translator translator;
    AudioStore audio;
    Music music;

    volatile BookRow book;
    volatile List<ChapterRow> chapters = Collections.emptyList();
    volatile ChapterRow chapter;
    volatile int chapterIndex = -1;
    volatile List<String> passages = Collections.emptyList();
    volatile Reading.View view;
    volatile int passageIndex, sentenceIndex;
    volatile long sentenceOffsetMs;
    volatile long positionInPassageMs;
    /** String resource of the status line, 0 for none, so it follows a language change. */
    private volatile int status;
    volatile String mode = Reading.VIETNAMESE;
    volatile String voiceId = "";
    volatile boolean playing, paused, loading;
    volatile float speed = 1f;
    volatile float narrationVolume = 1f;
    volatile boolean musicDucking = true;
    volatile List<Voice> voiceList = Collections.emptyList();
    volatile int generation;
    volatile long sleepDeadline;
    volatile boolean sleepAtChapterEnd;
    private final java.util.Set<Runnable> listeners =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());

    private Shared prefs;
    private final Object engineLock = new Object();
    private final AtomicReference<EngineHandle> engineRef = new AtomicReference<>();
    private volatile SpeechStream stream;
    private final List<SpeechStream> liveStreams = new CopyOnWriteArrayList<>();
    private AudioFocusRequest focus;
    private PowerManager.WakeLock wake;
    private long wakeRenewAt;
    private MediaSession session;
    private boolean resumeOnFocusGain, focusPaused;
    private long pausedAt;
    private int sleepMinutes;
    private volatile boolean idleReleased;
    private static final int PREFETCH_AHEAD = 3;
    private long playRequestedAt;
    private boolean firstAudioReported;
    private long lastPublishAt;
    private long lastResumeAt;
    private static final long IDLE_RELEASE_MS = 60_000;
    private boolean foreground;
    private boolean inStartCommand;
    private int visibleActivities;
    private final Application.ActivityLifecycleCallbacks activityWatcher = new Application.ActivityLifecycleCallbacks() {
        @Override public void onActivityCreated(Activity activity, Bundle state) { }
        @Override public void onActivityStarted(Activity activity) { visibleActivities++; }
        @Override public void onActivityResumed(Activity activity) { }
        @Override public void onActivityPaused(Activity activity) { }
        @Override public void onActivityStopped(Activity activity) {
            visibleActivities = Math.max(0, visibleActivities - 1);
        }
        @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
        @Override public void onActivityDestroyed(Activity activity) { }
    };
    private volatile boolean metadataDirty = true;
    private String metadataTitle, metadataArtist, metadataAlbum;
    private boolean metadataBuilt;
    private volatile boolean destroyed;
    private volatile JSONObject bookSettings;

    private record Narration(String language, String voiceId, String modelId, int sampleRate) {}

    /**
     * Reference-count gate for one engine/Narrator handle: a producer acquires a use for every
     * stream call and main retires the handle on stop; the underlying ModelStore lease or
     * SystemNarrator is released only after both happen.
     */
    static final class EngineLeaseGate {
        private int uses;
        private boolean retired;
        private boolean released;

        synchronized boolean acquireUse() {
            if (retired || released) return false;
            uses++;
            return true;
        }

        synchronized boolean retire() {
            retired = true;
            return takeIfIdle();
        }

        synchronized boolean releaseUse() {
            if (uses > 0) uses--;
            return takeIfIdle();
        }

        synchronized boolean released() {
            return released;
        }

        private boolean takeIfIdle() {
            if (retired && uses == 0 && !released) {
                released = true;
                return true;
            }
            return false;
        }
    }

    private static final class EngineHandle {
        final Engine engine;
        final String voiceId;
        final String language;
        final boolean leased;
        final EngineLeaseGate gate = new EngineLeaseGate();

        EngineHandle(Engine engine, String voiceId, String language, boolean leased) {
            this.engine = engine;
            this.voiceId = voiceId;
            this.language = language;
            this.leased = leased;
        }
    }

    private static final class PositionUpdate {
        final int gen, passage, sentence;
        final long sentenceMs, passageMs;
        final Reading.View view;
        final ChapterRow chapter;

        PositionUpdate(int gen, ChapterRow chapter, int passage, int sentence, long sentenceMs,
                       long passageMs, Reading.View view) {
            this.gen = gen;
            this.chapter = chapter;
            this.passage = passage;
            this.sentence = sentence;
            this.sentenceMs = sentenceMs;
            this.passageMs = passageMs;
            this.view = view;
        }
    }

    private record ResolvedSettings(String voiceId, String mode, float speed, List<String> music,
                                    float musicVolume, boolean musicLoop, boolean musicDucking,
                                    float narrationVolume) {}

    private static final class LoadedChapter {
        final ChapterRow chapter;
        final List<String> passages;
        final Reading.View view;
        final int passageIndex, sentenceIndex;
        final long sentenceOffsetMs, positionInPassageMs;

        LoadedChapter(ChapterRow chapter, List<String> passages, Reading.View view,
                      int passageIndex, int sentenceIndex, long sentenceOffsetMs,
                      long positionInPassageMs) {
            this.chapter = chapter;
            this.passages = passages;
            this.view = view;
            this.passageIndex = passageIndex;
            this.sentenceIndex = sentenceIndex;
            this.sentenceOffsetMs = sentenceOffsetMs;
            this.positionInPassageMs = positionInPassageMs;
        }
    }

    /** Applies a worker-computed result only when its generation is still current. */
    static boolean applyIfCurrentGeneration(int expectedGeneration, int currentGeneration, Runnable apply) {
        if (expectedGeneration != currentGeneration) return false;
        apply.run();
        return true;
    }

    /** A playback/session failure that already carries a safe user-facing error code. */
    private static final class CodedFailure extends IOException implements ErrorCodes.Coded {
        final String code;

        CodedFailure(String code) {
            this(code, null);
        }

        CodedFailure(String code, Throwable cause) {
            super(ErrorCodes.message(code), cause);
            this.code = ErrorCodes.normalize(code);
        }

        @Override public String errorCode() {
            return code;
        }
    }

    static String narrationFailureCode(Throwable e, String fallbackCode) {
        String code = ErrorCodes.code(e);
        boolean keep = code != null && (code.startsWith("E20") || ErrorCodes.E303.equals(code));
        return keep ? code : ErrorCodes.normalize(fallbackCode);
    }

    private static CodedFailure narrationFailure(Throwable e, String fallbackCode) {
        return new CodedFailure(narrationFailureCode(e, fallbackCode), e);
    }

    static String ensureEngineFailureCode(Throwable e) {
        String code = ErrorCodes.code(e);
        if (code != null && (code.startsWith("E20") || ErrorCodes.E303.equals(code))) return code;
        String text = e.getMessage() == null ? "" : e.getMessage().toLowerCase(Locale.ROOT);
        boolean missing = text.contains("voice") || text.contains("model") || text.contains("install")
                || text.contains("not found") || text.contains("missing") || text.contains("unavailable");
        return missing ? ErrorCodes.E201 : ErrorCodes.E202;
    }

    private static CodedFailure ensureEngineFailure(Throwable e) {
        return new CodedFailure(ensureEngineFailureCode(e), e);
    }

    /** Last passage index of the bounded sequential prefetch window, or -1 when empty. */
    static int prefetchEnd(int anchor, int passageCount, int ahead) {
        if (anchor < 0 || passageCount <= 0 || anchor >= passageCount) return -1;
        return Math.min(passageCount - 1, anchor + Math.max(0, ahead));
    }

    static final int PREFETCH_SKIP = 0;
    static final int PREFETCH_TRANSLATE = 1;
    static final int PREFETCH_STOP = 2;

    /**
     * Decision for one prefetch candidate. An error state (failed/ambiguous) always stops the
     * chain even when an earlier text is still cached; cached text is reused without network.
     */
    static int prefetchAction(String state, String cachedText, String errorCode, boolean network) {
        if (errorCode != null) return PREFETCH_STOP;
        if (cachedText != null) return PREFETCH_SKIP;
        if ("pending".equals(state)) return PREFETCH_STOP;
        if (!network) return PREFETCH_STOP;
        return PREFETCH_TRANSLATE;
    }

    /**
     * True when an explicit Retry must not send another request: a completed row (unless the
     * caller is the manual Retranslate action) or a request already pending for that passage.
     */
    static boolean skipExplicitRetry(Library.Translation row, boolean forceRetranslate) {
        if (row == null) return false;
        if ("pending".equals(row.state)) return true;
        if (forceRetranslate) return false;
        return "done".equals(row.state) && row.text != null;
    }

    /**
     * Only a stored E106 (confirmed transient 5xx exhausted its bounded retries) is retried
     * automatically by an explicit user Play. All other stored failures still require Retry.
     */
    static boolean recoverableOnPlay(String storedCode) {
        return ErrorCodes.E106.equals(ErrorCodes.normalizeOrNull(storedCode));
    }

    /**
     * True when a successful retry for the blocking passage may resume narration: the
     * interrupted and retried sessions are the same, the target is still the current blocking
     * passage and playback is not paused. Stop/seek/chapter changes increment generation and
     * therefore cancel this.
     */
    static boolean resumeAfterRetry(int blockedGen, int blockedPassage, int targetGen,
                                    int targetPassage, int currentGen, int currentPassage,
                                    boolean paused) {
        if (paused || blockedGen < 0 || blockedPassage < 0) return false;
        return blockedGen == targetGen && targetGen == currentGen
                && blockedPassage == targetPassage && targetPassage == currentPassage;
    }

    private void clearBlockedResume() {
        blockedGen = -1;
        blockedPassage = -1;
    }

    /** Carries a missing-translation resume marker across an error transition's generation bump. */
    static int carriedBlockedGen(int blockedGen, int blockedPassage, int previousGen, int nextGen) {
        return blockedGen == previousGen && blockedPassage >= 0 ? nextGen : blockedGen;
    }

    private static final class SeekRequest {
        final long epoch, serial;
        final float fraction;
        final BookRow book;
        final ChapterRow chapter;
        final String mode;
        final List<String> passages;

        SeekRequest(long epoch, long serial, float fraction, BookRow book, ChapterRow chapter,
                    String mode, List<String> passages) {
            this.epoch = epoch;
            this.serial = serial;
            this.fraction = fraction;
            this.book = book;
            this.chapter = chapter;
            this.mode = mode;
            this.passages = passages;
        }
    }

    /** Cancels waveform seeks: navigation, stopping, mode changes and direct seeks. */
    void invalidateSeeks() {
        seekEpoch.incrementAndGet();
        seekSerial.incrementAndGet();
        pendingSeek.set(null);
    }

    /** Small wrapper so settings read/write stays in one place. */
    private static final class Shared {
        private final android.content.SharedPreferences values;
        Shared(Context context) { values = context.getSharedPreferences("reader", 0); }
        String string(String key, String fallback) { return values.getString(key, fallback); }
        float number(String key, float fallback) { return values.getFloat(key, fallback); }
        void put(String key, String value) { values.edit().putString(key, value).apply(); }
        void put(String key, float value) { values.edit().putFloat(key, value).apply(); }
    }

    @Override public IBinder onBind(Intent intent) { return new Binding(); }

    @Override public void onCreate() {
        super.onCreate();
        live = this;
        prefs = new Shared(this);
        Core core = Core.get(this);
        library = core.library;
        models = core.models;
        models.setVoicesInvalidatedListener(() -> refreshVoices());
        gemini = core.gemini;
        translator = core.translator;
        audio = core.audio;
        music = new Music(this);
        voiceId = prefs.string("voice", "");
        mode = Reading.mode(prefs.string("mode", Reading.VIETNAMESE));
        speed = prefs.number("speed", 1f);
        narrationVolume = prefs.number("narrationVolume", 1f);
        musicDucking = prefs.number("musicDucking", 1f) > 0.5f;
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ReadIt:Narration");
        wake.setReferenceCounted(false);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(audioAttributes)
                .setOnAudioFocusChangeListener(this::onAudioFocus, ui).build();
        IntentFilter noisy = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(unplugged, noisy, RECEIVER_NOT_EXPORTED);
        else registerReceiver(unplugged, noisy);
        createChannel();
        session = new MediaSession(this, "ReadIt");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { play(); }
            @Override public void onPause() { pause(); }
            @Override public void onStop() { stopPlayback(); }
            @Override public void onSkipToNext() { nextSentence(); }
            @Override public void onSkipToPrevious() { previousSentence(); }
            @Override public void onFastForward() { skipSeconds(30); }
            @Override public void onRewind() { skipSeconds(-10); }
            @Override public void onSeekTo(long position) { skipSeconds((int) ((position - positionInPassageMs) / 1000)); }
        });
        worker.execute(() -> {
            try {
                models.importLegacyNano();
                refreshVoiceList();
                Importer.migrateLegacy(library, this);
                Downloads.schedule(this, library);
                publish();
            } catch (RuntimeException ignored) {
                // Playback reports missing voices when the user presses play.
            }
        });
        // Restore the last book for lock-screen / Bluetooth controls after a process restart.
        String lastBook = prefs.string("lastBook", "");
        if (!lastBook.isEmpty()) {
            try {
                openBook(Long.parseLong(lastBook));
            } catch (NumberFormatException ignored) {
                // A malformed bookmark is ignored.
            }
        }
        getApplicationContext().registerComponentCallbacks(memoryWatcher);
        ((Application) getApplication()).registerActivityLifecycleCallbacks(activityWatcher);
    }

    private void createChannel() {
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,
                Strings.tr(R.string.playback_channel), NotificationManager.IMPORTANCE_LOW));
    }

    /** Renames the notification channel and refreshes text shown outside the open screen. */
    void languageChanged() {
        createChannel();
        metadataDirty = true;
        if (playing) getSystemService(NotificationManager.class).notify(NOTIFICATION, notification());
        publish();
    }

    /** Word-boundary passage limit used by the prototype importer. */
    static int end(String text, int from, int limit) {
        int max = Math.min(from + limit, text.length());
        if (max == text.length()) return max;
        int space = -1;
        for (int i = max; i > from; i--) {
            if (Character.isWhitespace(text.charAt(i))) {
                if (space < 0) space = i;
                if (i > from + limit / 3 && (text.charAt(i) == '\n'
                        || ".!?…”\"".indexOf(text.charAt(i - 1)) >= 0)) return i;
            }
        }
        return space > from ? space : max - (Character.isLowSurrogate(text.charAt(max)) ? 1 : 0);
    }

    private final BroadcastReceiver unplugged = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (playing && !paused) pause();
        }
    };

    private boolean isMainThread() {
        return Looper.myLooper() == Looper.getMainLooper();
    }

    private void postError(int gen, Exception e) {
        ui.post(() -> {
            if (gen == generation) error(e);
        });
    }

    /** True when a ReadIt activity is currently visible to the user. */
    private boolean appVisible() {
        if (visibleActivities > 0) return true;
        try {
            ActivityManager manager = getSystemService(ActivityManager.class);
            if (manager != null) {
                List<ActivityManager.RunningAppProcessInfo> processes = manager.getRunningAppProcesses();
                if (processes != null) {
                    int pid = android.os.Process.myPid();
                    for (ActivityManager.RunningAppProcessInfo info : processes) {
                        if (info.pid != pid) continue;
                        return info.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
                                || info.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE;
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Fall back to the activity lifecycle counter.
        }
        return false;
    }

    /** Playback may start itself only while the service is foreground or the app is visible. */
    private boolean canAutoStart() {
        return mayAutoStart(foreground, appVisible());
    }

    static boolean mayAutoStart(boolean foreground, boolean appVisible) {
        return foreground || appVisible;
    }

    static final int FOCUS_NONE = 0;
    static final int FOCUS_PAUSE_ABANDON = 1;
    static final int FOCUS_PAUSE_KEEP = 2;
    static final int FOCUS_RESUME = 3;

    /** Audio-focus transition kept pure so the pause/abandon/resume rules are desktop-testable. */
    static int focusAction(int change, boolean playing, boolean paused, boolean focusPaused) {
        if (change == AudioManager.AUDIOFOCUS_LOSS) {
            return playing && !paused ? FOCUS_PAUSE_ABANDON : FOCUS_NONE;
        }
        if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            return playing && !paused ? FOCUS_PAUSE_KEEP : FOCUS_NONE;
        }
        if (change == AudioManager.AUDIOFOCUS_GAIN && focusPaused && playing && paused) {
            return FOCUS_RESUME;
        }
        return FOCUS_NONE;
    }

    private void onAudioFocus(int change) {
        int action = focusAction(change, playing, paused, focusPaused);
        if (action == FOCUS_PAUSE_ABANDON) {
            focusPaused = false;
            pauseInternal(true);
        } else if (action == FOCUS_PAUSE_KEEP) {
            focusPaused = true;
            pauseInternal(false);
        } else if (action == FOCUS_RESUME) {
            focusPaused = false;
            play();
        }
    }

    void update() {
        if (destroyed) return;
        for (Runnable listener : listeners) listener.run();
        updateSession();
    }

    void addListener(Runnable listener) {
        if (listener != null) listeners.add(listener);
    }

    void removeListener(Runnable listener) {
        if (listener != null) listeners.remove(listener);
    }

    // Narrow read API for screens and dialogs; they never read or write Playback fields directly.
    Library library() { return library; }
    ModelStore models() { return models; }
    Gemini gemini() { return gemini; }
    Translator translator() { return translator; }
    BookRow book() { return book; }
    List<ChapterRow> chapters() { return chapters; }
    ChapterRow chapter() { return chapter; }
    int chapterIndex() { return chapterIndex; }
    List<String> passages() { return passages; }
    int passageIndex() { return passageIndex; }
    int sentenceIndex() { return sentenceIndex; }
    String status() { int id = status; return id == 0 ? "" : Strings.tr(id); }
    String mode() { return mode; }
    String voiceId() { return voiceId; }
    List<Voice> voiceList() { return voiceList; }
    boolean playing() { return playing; }
    boolean paused() { return paused; }
    boolean loading() { return loading; }
    float speed() { return speed; }

    private final Runnable idleRelease = new Runnable() {
        @Override public void run() {
            if (playing && paused) releaseIdle();
        }
    };

    private final ComponentCallbacks2 memoryWatcher = new ComponentCallbacks2() {
        @Override public void onTrimMemory(int level) {
            if (level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
                    && level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) trimMemory();
        }
        @Override public void onLowMemory() { trimMemory(); }
        @Override public void onConfigurationChanged(Configuration newConfig) { languageChanged(); }
    };

    private void trimMemory() {
        if (!playing) return;
        if (paused) {
            releaseIdle();
            return;
        }
        SpeechStream current = stream;
        if (current != null) current.setLookaheadMs(SpeechStream.MIN_LOOKAHEAD_MS);
    }

    private void scheduleIdleRelease() {
        ui.removeCallbacks(idleRelease);
        ui.postDelayed(idleRelease, IDLE_RELEASE_MS);
    }

    private void cancelIdleRelease() {
        ui.removeCallbacks(idleRelease);
    }

    /** Drops the native narrator and every buffered sample, keeping only the reading position. */
    private void releaseIdle() {
        if (!isMainThread()) { ui.post(this::releaseIdle); return; }
        if (!playing || !paused || idleReleased) return;
        idleReleased = true;
        generation++;
        stopSession();
        releaseEngine();
        if (foreground) detachForegroundNotification();
        Log.i("ReadItLive", "released narrator and pending audio after idle");
        publish();
    }

    private void stopSession() {
        cancelPrefetch();
        stream = null;
        for (SpeechStream current : liveStreams) {
            liveStreams.remove(current);
            closeStreamAsync(current);
        }
        synchronized (pauseLock) { pauseLock.notifyAll(); }
    }

    /** Closes a stream off the main thread; after executor shutdown spawn a daemon closer. */
    private void closeStreamAsync(SpeechStream current) {
        try {
            streamCloser.execute(current::close);
        } catch (RejectedExecutionException ignored) {
            try {
                Thread closer = new Thread(current::close, "readit-close");
                closer.setDaemon(true);
                closer.start();
            } catch (RuntimeException ignoredAgain) {
                // The process is shutting down; the writer releases its own track.
            }
        }
    }

    private void releaseEngine() {
        EngineHandle current;
        synchronized (engineLock) { current = engineRef.getAndSet(null); }
        if (current != null) retireHandle(current);
    }

    private void retireHandle(EngineHandle handle) {
        if (handle.gate.retire()) scheduleRelease(handle);
    }

    private void releaseEngineUse(EngineHandle handle) {
        if (handle.gate.releaseUse()) scheduleRelease(handle);
    }

    /** Releases a retired handle on a background thread; main must never wait on ModelStore. */
    private void scheduleRelease(EngineHandle handle) {
        Runnable task = () -> {
            try {
                if (handle.leased) {
                    models.release(handle.engine);
                    models.closeIfIdle(handle.engine);
                } else {
                    handle.engine.close();
                }
            } catch (RuntimeException ignored) {
                // Store is shutting down or the engine was already closed.
            }
        };
        try {
            cleanup.execute(task);
        } catch (RejectedExecutionException ignored) {
            try {
                Thread thread = new Thread(task, "readit-release");
                thread.setDaemon(true);
                thread.start();
            } catch (RuntimeException ignoredAgain) {
                // The process is shutting down.
            }
        }
    }

    /** Coalesces bursts from audio position, prefetch and retry into one UI refresh. */
    private void publish() {
        if (!publishPending.compareAndSet(false, true)) return;
        boolean posted = ui.post(() -> {
            publishPending.set(false);
            update();
        });
        if (!posted) publishPending.set(false);
    }

    // ------------------------------------------------------------------- book state

    void openBook(long bookId) {
        openBook(bookId, 0);
    }

    /** Opens {@code chapterId} (0 = the saved chapter); the saved position wins when it is in that chapter. */
    void openBook(long bookId, long chapterId) {
        openBook(bookId, chapterId, 0, 0, 0, true);
    }

    void openBook(long bookId, long chapterId, int openPassage, int openSentence, long openOffset) {
        openBook(bookId, chapterId, openPassage, openSentence, openOffset, false);
    }

    private void openBook(long bookId, long chapterId, int openPassage, int openSentence, long openOffset,
                          boolean resumeInChapter) {
        if (!isMainThread()) {
            ui.post(() -> openBook(bookId, chapterId, openPassage, openSentence, openOffset, resumeInChapter));
            return;
        }
        int id = ++generation;
        invalidateSeeks();
        cancelIdleRelease();
        playing = false;
        paused = false;
        idleReleased = false;
        loading = true;
        status = R.string.status_opening_book;
        stopSession();
        releaseEngine();
        music.setNarrationActive(false);
        music.stop();
        abandonFocus();
        releaseWake();
        leaveForeground(false);
        if (session != null) session.setActive(false);
        publish();
        final String fallbackVoice = voiceId;
        final String fallbackMode = mode;
        final float fallbackSpeed = speed;
        final float fallbackNarrationVolume = narrationVolume;
        final boolean fallbackMusicDucking = musicDucking;
        final List<Voice> fallbackVoices = new ArrayList<>(voiceList);
        worker.execute(() -> {
            try {
                BookRow opened = library.book(bookId);
                if (opened == null) throw new IOException("This book is no longer in the library.");
                List<ChapterRow> list = library.chapters(bookId);
                if (list.isEmpty()) throw new IOException("This book has no chapters.");
                JSONObject loadedSettings = library.settings(opened);
                ResolvedSettings resolved = resolveBookSettings(loadedSettings, fallbackVoice,
                        fallbackVoices, fallbackMode, fallbackSpeed, fallbackNarrationVolume,
                        fallbackMusicDucking);
                ResumeRow resume = library.resume(bookId);
                int chapter = 0, passage = 0, sentence = 0;
                long offset = 0;
                boolean useResume = resume != null
                        && (chapterId == 0 || (resumeInChapter && resume.chapterId == chapterId));
                if (!useResume && chapterId != 0) {
                    for (int i = 0; i < list.size(); i++)
                        if (list.get(i).id == chapterId) {
                            chapter = i;
                            passage = openPassage;
                            sentence = openSentence;
                            offset = openOffset;
                            break;
                        }
                } else if (useResume) {
                    for (int i = 0; i < list.size(); i++)
                        if (list.get(i).id == resume.chapterId) {
                            chapter = i;
                            passage = resume.passageIndex;
                            sentence = resume.sentenceIndex;
                            offset = resume.msOffset;
                            break;
                        }
                }
                if (id != generation) return;
                final int targetChapter = chapter;
                final int targetPassage = passage;
                final int targetSentence = sentence;
                final long targetOffset = offset;
                LoadedChapter loaded = computeChapter(opened, list.get(targetChapter), targetPassage,
                        targetSentence, targetOffset, resolved.mode());
                if (id != generation) return;
                ui.post(() -> {
                    if (!applyIfCurrentGeneration(id, generation, () -> {
                        applyResolvedBookSettings(resolved);
                        book = opened;
                        bookSettings = loadedSettings;
                        chapters = list;
                        chapterIndex = targetChapter;
                        applyLoadedChapter(loaded);
                        passageIndex = Math.min(targetPassage, Math.max(0, passages.size() - 1));
                        sentenceIndex = view == null || view.sentences.isEmpty() ? 0
                                : Math.min(targetSentence, view.sentences.size() - 1);
                        sentenceOffsetMs = targetOffset;
                        loading = false;
                        status = 0;
                    })) return;
                    if (pendingSettingsReloads.remove(bookId)) {
                        // A settings write committed after this open read the row; apply it now.
                        reloadBookSettings();
                    }
                    publish();
                    rememberLastBook(bookId);
                });
            } catch (Exception e) {
                ui.post(() -> {
                    if (id == generation) error(e);
                });
            }
        });
    }

    void openChapter(long chapterId, int passage, int sentence, long offset) {
        if (!isMainThread()) {
            ui.post(() -> openChapter(chapterId, passage, sentence, offset));
            return;
        }
        int id = ++generation;
        invalidateSeeks();
        boolean wasPlaying = playing;
        boolean wasPaused = paused;
        playing = false;
        paused = false;
        cancelIdleRelease();
        stopSession();
        loading = true;
        status = R.string.status_opening_chapter;
        publish();
        final BookRow targetBook = book;
        final String targetMode = mode;
        worker.execute(() -> {
            try {
                if (targetBook == null) throw new IOException("Open a book first.");
                List<ChapterRow> list = library.chapters(targetBook.id);
                int index = -1;
                for (int i = 0; i < list.size(); i++) if (list.get(i).id == chapterId) index = i;
                if (index < 0) throw new IOException("This chapter is no longer available.");
                if (id != generation) return;
                final int targetIndex = index;
                LoadedChapter loaded = computeChapter(targetBook, list.get(targetIndex), passage, sentence,
                        offset, targetMode);
                if (id != generation) return;
                ui.post(() -> {
                    if (!applyIfCurrentGeneration(id, generation, () -> {
                        chapters = list;
                        chapterIndex = targetIndex;
                        applyLoadedChapter(loaded);
                        loading = false;
                        status = 0;
                    })) return;
                    if (wasPlaying && !wasPaused) startPlayback();
                    else if (wasPlaying) {
                        playing = true;
                        paused = true;
                        pausedAt = System.currentTimeMillis();
                        idleReleased = false;
                        scheduleIdleRelease();
                        publish();
                    } else publish();
                });
            } catch (Exception e) {
                ui.post(() -> {
                    if (id == generation) error(e);
                });
            }
        });
    }

    /** Voice a book narrates with: its own if still installed, else the current or first installed one. */
    String bookVoice(JSONObject settings) {
        return resolveBookSettings(settings, voiceId, new ArrayList<>(voiceList), mode, speed,
                narrationVolume, musicDucking).voiceId();
    }

    private JSONObject currentSettings() {
        BookRow current = book;
        if (current == null) return new JSONObject();
        JSONObject cached = bookSettings;
        if (cached != null) return cached;
        JSONObject loaded = library.settings(current);
        bookSettings = loaded;
        return loaded;
    }

    private void applyBookSettings(BookRow opened) {
        JSONObject settings = library.settings(opened);
        bookSettings = settings;
        ResolvedSettings resolved = resolveBookSettings(settings, voiceId,
                new ArrayList<>(voiceList), mode, speed, narrationVolume, musicDucking);
        applyResolvedBookSettings(resolved);
    }

    /** Pure settings resolution; the worker calls this without touching live session fields. */
    private ResolvedSettings resolveBookSettings(JSONObject settings, String fallbackVoice,
                                                 List<Voice> voices, String fallbackMode,
                                                 float fallbackSpeed, float fallbackNarrationVolume,
                                                 boolean fallbackMusicDucking) {
        String chosen = settings.optString("voiceId", "");
        if (!chosen.isEmpty() && !validVoice(chosen, voices)) chosen = "";
        if (chosen.isEmpty() && !fallbackVoice.isEmpty() && validVoice(fallbackVoice, voices))
            chosen = fallbackVoice;
        if (chosen.isEmpty() && !voices.isEmpty()) chosen = voices.get(0).id;
        String resolvedMode = Reading.mode(settings.has("mode")
                ? settings.optString("mode", fallbackMode) : fallbackMode);
        float resolvedSpeed = fallbackSpeed;
        if (settings.has("speed")) {
            float stored = (float) settings.optDouble("speed", fallbackSpeed);
            if (Float.isFinite(stored) && stored >= 0.5f && stored <= 2.5f) resolvedSpeed = stored;
        }
        if (!Float.isFinite(resolvedSpeed)) resolvedSpeed = 1f;
        resolvedSpeed = Math.max(0.5f, Math.min(2.5f, resolvedSpeed));
        float resolvedVolume = fallbackNarrationVolume;
        if (settings.has("narrationVolume")) {
            float stored = (float) settings.optDouble("narrationVolume", fallbackNarrationVolume);
            if (Float.isFinite(stored)) resolvedVolume = Math.max(0f, Math.min(1f, stored));
        }
        if (!Float.isFinite(resolvedVolume)) resolvedVolume = 1f;
        resolvedVolume = Math.max(0f, Math.min(1f, resolvedVolume));
        return new ResolvedSettings(chosen, resolvedMode, resolvedSpeed,
                strings(settings.optJSONArray("music")),
                (float) settings.optDouble("musicVolume", 0.25),
                settings.optBoolean("musicLoop", true),
                settings.optBoolean("musicDucking", fallbackMusicDucking),
                resolvedVolume);
    }

    private void applyResolvedBookSettings(ResolvedSettings resolved) {
        metadataDirty = true;
        if (!resolved.voiceId().isEmpty()) voiceId = resolved.voiceId();
        mode = Reading.mode(resolved.mode());
        speed = resolved.speed();
        music.setPlaylist(resolved.music());
        music.setVolume(resolved.musicVolume());
        music.setLoop(resolved.musicLoop());
        musicDucking = resolved.musicDucking();
        music.setDuckingEnabled(musicDucking);
        narrationVolume = resolved.narrationVolume();
    }

    /** A stored voice is valid when voices are known; before the first refresh keep the setting. */
    private boolean validVoice(String id) {
        return validVoice(id, voiceList);
    }

    private static boolean validVoice(String id, List<Voice> voices) {
        if (id == null || id.isEmpty()) return false;
        if (voices.isEmpty()) return true;
        for (Voice voice : voices) if (voice.id.equals(id)) return true;
        return false;
    }

    private static List<String> strings(JSONArray array) {
        List<String> values = new ArrayList<>();
        if (array != null) for (int i = 0; i < array.length(); i++) values.add(array.optString(i));
        return values;
    }

    private LoadedChapter computeChapter(BookRow targetBook, ChapterRow value, int passage, int sentence,
                                         long offset, String targetMode) throws IOException {
        List<String> loadedPassages = translator.passages(value);
        int index = Math.max(0, Math.min(passage, loadedPassages.size() - 1));
        int resolvedSentence = Math.max(0, sentence);
        long resolvedOffset = Math.max(0, offset);
        Reading.View built = passageViewFor(targetBook, value, loadedPassages, targetMode, index);
        if (built == null) throw new CodedFailure(ErrorCodes.E302);
        if (built.sentences.isEmpty()) resolvedSentence = 0;
        else resolvedSentence = Math.min(resolvedSentence, built.sentences.size() - 1);
        long position = resolvedOffset;
        for (int i = 0; i < resolvedSentence && i < built.sentences.size(); i++)
            position += estimate(built.sentences.get(i).text);
        return new LoadedChapter(value, loadedPassages, built, index, resolvedSentence,
                resolvedOffset, position);
    }

    private void applyLoadedChapter(LoadedChapter loaded) {
        clearBlockedResume();
        cancelPrefetch();
        metadataDirty = true;
        chapter = loaded.chapter;
        passages = loaded.passages;
        view = loaded.view;
        passageIndex = loaded.passageIndex;
        sentenceIndex = loaded.sentenceIndex;
        sentenceOffsetMs = loaded.sentenceOffsetMs;
        positionInPassageMs = loaded.positionInPassageMs;
        saveResume();
    }

    /** Existing translation only; never touches the network. */
    private Reading.View buildView(int index, boolean allowNetwork) throws IOException {
        Reading.View built = passageView(index);
        if (built == null) throw new CodedFailure(ErrorCodes.E302);
        return built;
    }

    /** Builds a passage view from local data only (cached translation, no network, no throws). */
    Reading.View passageView(int passage) {
        return passageViewFor(book, chapter, passages, mode, passage);
    }

    private Reading.View passageViewFor(BookRow currentBook, ChapterRow currentChapter,
                                        List<String> currentPassages, String currentMode, int passage) {
        if (currentBook == null || currentChapter == null || currentPassages == null
                || passage < 0 || passage >= currentPassages.size()) return null;
        String original = currentPassages.get(passage);
        if (original == null) original = "";
        String translation = null;
        try {
            if (!Reading.ORIGINAL.equals(currentMode)
                    && !translator.sameLanguage(currentBook, currentChapter, passage)) {
                translation = translator.existing(currentBook, currentChapter, passage);
            }
        } catch (RuntimeException ignored) {
            translation = null;
        }
        try {
            return Reading.build(original, translation, currentMode);
        } catch (RuntimeException e) {
            try {
                return Reading.build(original, null, currentMode);
            } catch (RuntimeException ignored) {
                return null;
            }
        }
    }

    /** True when the selected mode and language pair require a translation at all. */
    boolean needsTranslation() {
        BookRow currentBook = book;
        ChapterRow currentChapter = chapter;
        if (currentBook == null || currentChapter == null) return false;
        if (Reading.ORIGINAL.equals(mode)) return false;
        try {
            return !sameLanguage();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private volatile long translatingChapterId;

    /** True while {@link #translateChapter()} is working through the open chapter. */
    boolean translatingChapter() {
        ChapterRow current = chapter;
        return current != null && translatingChapterId == current.id;
    }

    /** Untranslated passages of the open chapter and their estimated Gemini cost, from local data. */
    double[] chapterTranslationGap() {
        BookRow currentBook = book;
        ChapterRow currentChapter = chapter;
        List<String> list = passages;
        int count = 0, characters = 0;
        if (currentBook == null || currentChapter == null || list == null) return new double[]{0, 0};
        for (int i = 0; i < list.size(); i++) {
            try {
                if (translator.sameLanguage(currentBook, currentChapter, i)
                        || translator.existing(currentBook, currentChapter, i) != null) continue;
            } catch (RuntimeException e) {
                continue;
            }
            count++;
            String text = list.get(i);
            characters += text == null ? 0 : text.length();
        }
        return new double[]{count, Translator.estimateCost(characters)};
    }

    /** Translates the open chapter window by window without playing; stops at the first failure. */
    void translateChapter() {
        BookRow targetBook = book;
        ChapterRow targetChapter = chapter;
        List<String> list = passages;
        if (targetBook == null || targetChapter == null || list == null || translatingChapter()) return;
        if (!gemini.configured() || !networkAvailable()) {
            status = ErrorCodes.messageId(gemini.configured() ? ErrorCodes.E101 : ErrorCodes.E102);
            publish();
            return;
        }
        BooleanSupplier cancelled = () -> book == null || chapter == null
                || book.id != targetBook.id || chapter.id != targetChapter.id;
        translatingChapterId = targetChapter.id;
        publish();
        try {
            prefetch.execute(() -> {
                try {
                    for (int i = 0; i < list.size() && !cancelled.getAsBoolean(); i++) {
                        if (translator.sameLanguage(targetBook, targetChapter, i)
                                || translator.existing(targetBook, targetChapter, i) != null) continue;
                        // A failure is stored on the passage, which then shows its own error and retry,
                        // except when the service is out of requests: nothing is stored then.
                        translator.translateWindow(targetBook, targetChapter, i, cancelled);
                        publish();
                    }
                } catch (Exception e) {
                    if (ErrorCodes.E110.equals(ErrorCodes.code(e))) ui.post(() -> {
                        if (cancelled.getAsBoolean()) return;
                        status = ErrorCodes.messageId(ErrorCodes.code(e));
                        publish();
                    });
                } finally {
                    if (translatingChapterId == targetChapter.id) translatingChapterId = 0;
                    publish();
                }
            });
        } catch (RejectedExecutionException e) {
            translatingChapterId = 0;
        }
    }

    /** Cached failure code for one passage, or null; never touches the network. */
    String passageError(int passage) {
        BookRow currentBook = book;
        ChapterRow currentChapter = chapter;
        List<String> currentPassages = passages;
        if (currentBook == null || currentChapter == null || currentPassages == null
                || passage < 0 || passage >= currentPassages.size()) return null;
        try {
            return ErrorCodes.translation(translator.state(currentBook, currentChapter, passage));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private String translateForPlayback(int index, int gen) throws Exception {
        Library.Translation cached = translator.state(book, chapter, index);
        String translation = translator.existing(book, chapter, index);
        if (translation != null) return translation;
        if (Reading.ORIGINAL.equals(mode)) return null;
        if (translator.sameLanguage(book, chapter, index)) return null;
        String cachedError = ErrorCodes.translation(cached);
        if (cachedError != null) throw new CodedFailure(cachedError);
        if (!gemini.configured()) throw new CodedFailure(ErrorCodes.E102);
        if (!networkAvailable()) throw new CodedFailure(ErrorCodes.E101);
        ui.post(() -> {
            if (gen != generation) return;
            status = R.string.status_translating;
            publish();
        });
        BooleanSupplier cancelled = () -> gen != generation;
        try {
            return translator.translate(book, chapter, index, cancelled);
        } finally {
            ui.post(() -> {
                if (gen == generation && status == R.string.status_translating) {
                    status = 0;
                    publish();
                }
            });
        }
    }

    // --------------------------------------------------------------------- playback


    void play() {
        if (!isMainThread()) { ui.post(this::play); return; }
        if (book == null || chapter == null || loading) return;
        if (playing && !paused) return;
        if (status == R.string.status_finished) {
            // Play after the last chapter ends starts that chapter again instead of doing nothing.
            status = 0;
            seekTo(0, 0, 0);
        }
        String language = narrationLanguage();
        if (Language.VI.equals(language) && voiceList.isEmpty()) {
            status = ErrorCodes.messageId(ErrorCodes.E201);
            publish();
            return;
        }
        if (mode != null && !Reading.ORIGINAL.equals(mode)
                && !translator.sameLanguage(book, chapter, passageIndex)) {
            String existing = translator.existing(book, chapter, passageIndex);
            if (existing == null) {
                Library.Translation state = translator.state(book, chapter, passageIndex);
                String code = ErrorCodes.translation(state);
                if (code != null) {
                    if (recoverableOnPlay(code)) {
                        // Explicit Play is the recovery action for an exhausted transient 5xx.
                        // One fresh bounded attempt runs; failure still shows E106 and stops.
                        if (!gemini.configured()) {
                            status = ErrorCodes.messageId(ErrorCodes.E102);
                            publish();
                            return;
                        }
                        if (!networkAvailable()) {
                            status = ErrorCodes.messageId(ErrorCodes.E101);
                            publish();
                            return;
                        }
                        retryPassageInternal(passageIndex, false, true);
                        return;
                    }
                    status = ErrorCodes.messageId(code);
                    publish();
                    return;
                }
                if (!gemini.configured()) {
                    status = ErrorCodes.messageId(ErrorCodes.E102);
                    publish();
                    return;
                }
                if (!networkAvailable()) {
                    status = ErrorCodes.messageId(ErrorCodes.E101);
                    publish();
                    return;
                }
            }
        }
        if (playing && paused) {
            cancelIdleRelease();
            SpeechStream current = stream;
            if (idleReleased || current == null
                    || (pausedAt > 0 && System.currentTimeMillis() - pausedAt > LONG_PAUSE_MS)) {
                startPlayback();
                return;
            }
            if (!requestFocus()) {
                publish();
                return;
            }
            focusPaused = false;
            paused = false;
            pausedAt = 0;
            current.resume();
            acquireWake();
            music.play();
            music.setNarrationActive(true);
            ensureForeground();
            schedulePrefetch(generation, passageIndex);
            publish();
            return;
        }
        startPlayback();
    }

    private void startPlayback() {
        if (!isMainThread()) { ui.post(this::startPlayback); return; }
        if (!requestFocus()) {
            abortPlaybackStart();
            return;
        }
        int gen = ++generation;
        clearBlockedResume();
        stopSession();
        playing = true;
        paused = false;
        idleReleased = false;
        pausedAt = 0;
        playRequestedAt = System.currentTimeMillis();
        firstAudioReported = false;
        lastPublishAt = 0;
        lastResumeAt = 0;
        status = R.string.status_preparing_voice;
        focusPaused = false;
        cancelIdleRelease();
        acquireWake();
        music.play();
        music.setNarrationActive(true);
        if (!promoteForeground()) {
            status = R.string.status_background;
            abortPlaybackStart();
            return;
        }
        publish();
        schedulePrefetch(gen, passageIndex);
        worker.execute(() -> loop(gen));
    }

    void pause() {
        if (!isMainThread()) { ui.post(this::pause); return; }
        focusPaused = false;
        pauseInternal(true);
    }

    private void pauseInternal(boolean abandonFocusOnPause) {
        if (!playing || paused) return;
        paused = true;
        pausedAt = System.currentTimeMillis();
        clearBlockedResume();
        cancelPrefetch();
        SpeechStream current = stream;
        if (current != null) current.pause();
        music.setNarrationActive(false);
        music.pause();
        if (abandonFocusOnPause) abandonFocus();
        releaseWake();
        saveResume();
        scheduleIdleRelease();
        ensureForeground();
        publish();
    }

    void toggle() {
        if (!isMainThread()) { ui.post(this::toggle); return; }
        if (playing && !paused) pause(); else play();
    }

    void stopPlayback() {
        if (!isMainThread()) { ui.post(this::stopPlayback); return; }
        generation++;
        clearBlockedResume();
        invalidateSeeks();
        cancelIdleRelease();
        synchronized (pauseLock) { pauseLock.notifyAll(); }
        focusPaused = false;
        playing = false;
        paused = false;
        idleReleased = false;
        status = 0;
        stopSession();
        releaseEngine();
        music.setNarrationActive(false);
        music.stop();
        abandonFocus();
        releaseWake();
        saveResume();
        leaveForeground(false);
        session.setActive(false);
        stopSelf();
        publish();
    }

    /** Clears the current book after it is deleted from the library. */
    void closeBook() {
        if (!isMainThread()) { ui.post(this::closeBook); return; }
        generation++;
        clearBlockedResume();
        invalidateSeeks();
        cancelIdleRelease();
        synchronized (pauseLock) { pauseLock.notifyAll(); }
        focusPaused = false;
        playing = false;
        paused = false;
        loading = false;
        idleReleased = false;
        book = null;
        metadataDirty = true;
        chapters = Collections.emptyList();
        chapter = null;
        chapterIndex = -1;
        passages = Collections.emptyList();
        view = null;
        passageIndex = 0;
        sentenceIndex = 0;
        sentenceOffsetMs = 0;
        status = 0;
        stopSession();
        releaseEngine();
        music.setNarrationActive(false);
        music.stop();
        abandonFocus();
        releaseWake();
        leaveForeground(false);
        if (session != null) session.setActive(false);
        prefs.put("lastBook", "");
        stopSelf();
        publish();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        inStartCommand = true;
        try {
            if (!foreground && action != null && !ACTION_STOP.equals(action)
                    && !ACTION_START.equals(action)) ensureForeground();
            if (ACTION_NEXT.equals(action)) nextSentence();
            else if (ACTION_PREVIOUS.equals(action)) previousSentence();
            else if (ACTION_STOP.equals(action)) stopPlayback();
            else if (ACTION_TOGGLE.equals(action)) toggle();
            else if (ACTION_FORWARD.equals(action)) skipSeconds(30);
            else if (ACTION_BACK.equals(action)) skipSeconds(-10);
            else if (ACTION_START.equals(action)) {
                // Neutral wake-up action from startPlayback(); no transition.
                if (!playing) stopSelf();
            }
            else if (!playing) stopSelf();
            if (playing && !foreground) ensureForeground();
        } finally {
            inStartCommand = false;
        }
        return START_NOT_STICKY;
    }

    private void loop(int gen) {
        Core core = Core.get(this);
        core.narrating = true;
        try {
            while (gen == generation && book != null) {
                if (passages.isEmpty()) throw new CodedFailure(ErrorCodes.E302);
                if (passageIndex >= passages.size()) {
                    advanceChapter(gen);
                    break;
                }
                String language = narrationLanguage();
                Narration narrator;
                try {
                    narrator = narration(language);
                } catch (Exception e) {
                    throw ensureEngineFailure(e);
                }
                schedulePrefetch(gen, passageIndex);
                SpeechStream session = new SpeechStream(audioAttributes, narrator.sampleRate(), speed,
                        narrationVolume, new SpeechStream.Listener() {
                    @Override public void onPosition(int passage, int sentence, long sentenceMs,
                                                     long passageMs, Reading.View playedView) {
                        postPosition(gen, passage, sentence, sentenceMs, passageMs, playedView);
                    }
                    @Override public void onError(Exception e) {
                        postError(gen, narrationFailure(e, ErrorCodes.E204));
                    }
                });
                stream = session;
                liveStreams.add(session);
                session.start();
                boolean produced;
                try {
                    produced = produceChapter(gen, session, narrator);
                    if (produced && gen == generation) session.markEnded();
                    if (!produced || !session.awaitDrained()) break;
                } finally {
                    if (stream == session) stream = null;
                    liveStreams.remove(session);
                    session.close();
                    synchronized (pauseLock) { pauseLock.notifyAll(); }
                }
                if (gen != generation) break;
                if (stopForSleepAtChapterEnd(gen)) return;
                advanceChapter(gen);
                break;
            }
        } catch (CancellationException ignored) {
            // A seek, stop, mode or voice change cancelled this session.
        } catch (Exception e) {
            postError(gen, e);
        } finally {
            core.narrating = false;
            ui.post(() -> finishPlayback(gen));
        }
    }

    private void finishPlayback(int gen) {
        if (gen != generation) return;
        if (!playing && !paused) return;
        generation++;
        playing = false;
        paused = false;
        idleReleased = false;
        loading = false;
        cancelIdleRelease();
        stopSession();
        releaseEngine();
        music.setNarrationActive(false);
        music.pause();
        abandonFocus();
        releaseWake();
        leaveForeground(false);
        session.setActive(false);
        stopSelf();
        publish();
    }

    /**
     * Produces bounded lookahead for the current chapter: one sentence at a time, into the
     * continuous PCM stream. Up to {@link #PREFETCH_AHEAD} following passages are prefetched
     * sequentially by {@link #schedulePrefetch(int, int)} as playback advances.
     */
    private boolean produceChapter(int gen, SpeechStream session, Narration narrator) throws Exception {
        String language = narrationLanguage();
        int firstPassage = passageIndex;
        int firstSentence = sentenceIndex;
        long firstOffset = sentenceOffsetMs;
        int lastProduced = -1;
        PowerManager power = getSystemService(PowerManager.class);
        long reserveMs = 0;
        for (int p = firstPassage; p < passages.size() && gen == generation; p++) {
            waitUnlessPaused(gen);
            if (session.isClosed()) throw new CancellationException();
            if (lastProduced >= 0) {
                // Never translate or produce more than one audible passage ahead of the listener.
                if (passageIndex < lastProduced && session.hasAudioFor(lastProduced)) {
                    session.allowEarlyStart();
                    session.awaitPassage(lastProduced);
                    waitUnlessPaused(gen);
                }
                if (gen != generation || session.isClosed()) throw new CancellationException();
            }
            String translation;
            try {
                translation = translateForPlayback(p, gen);
            } catch (CancellationException e) {
                throw e;
            } catch (Exception e) {
                stopAtMissingPassage(gen, session, p, firstPassage, firstSentence, firstOffset);
                throw e;
            }
            Reading.View current = Reading.build(passages.get(p), translation, mode);
            if (current.sentences.isEmpty()) continue;
            lastProduced = p;
            long translationRevision = translation != null && !Reading.ORIGINAL.equals(mode)
                    ? revisionOf(p) : 0;
            Pronunciation pronunciation = Language.VI.equals(language)
                    ? library.pronunciation(book.id) : null;
            boolean autoForeign = Language.VI.equals(language) && AutoForeignNames.supported(narrator.modelId())
                    && library.settings(book).optBoolean(AutoForeignNames.SETTING, false);
            List<AutoForeignNames.Spoken> spoken = AutoForeignNames.prepare(current, pronunciation, autoForeign,
                    name -> EnglishNamePhones.lookup(this, name));
            int start = p == firstPassage ? firstSentence : 0;
            long offset = p == firstPassage ? firstOffset : 0;
            long passageStart = 0;
            if (p == firstPassage) {
                passageStart = offset;
                for (int i = 0; i < start && i < current.sentences.size(); i++)
                    passageStart += estimate(current.sentences.get(i).text);
            }
            for (int s = start; s < current.sentences.size() && gen == generation; s++) {
                waitUnlessPaused(gen);
                if (session.isClosed()) throw new CancellationException();
                String text = current.sentences.get(s).text;
                AutoForeignNames.Spoken speech = spoken.get(s);
                long pronunciationRevision = speech.key(text);
                long sentenceOffset = s == start ? offset : 0;
                int rate = narrator.sampleRate();
                AudioStore.Segment cached = audio.existing(book, chapter, p, s, text, translationRevision,
                        pronunciationRevision, narrator.voiceId(), narrator.modelId());
                if (cached != null && cached.sampleRate == rate) {
                    try {
                        Wav.Info info = Wav.read(cached.file);
                        int skip = (int) Math.min(info.samples.length, sentenceOffset * rate / 1000);
                        short[] pcm = appendSilence(info.samples, skip, gapSamples(rate, current, s));
                        if (pcm.length > 0) {
                            Log.i("ReadItLive", "sentence p=" + p + " s=" + s + " source=download audioMs="
                                    + (pcm.length * 1000 / rate));
                            session.offer(new SpeechStream.Chunk(pcm, rate, p, s, (int) sentenceOffset, current,
                                    passageStart));
                            continue;
                        }
                    } catch (IOException ignored) {
                        // A damaged cache file falls back to in-memory synthesis.
                    }
                }
                if (reserveMs > 0) {
                    session.awaitRefill(reserveMs, power.getCurrentThermalStatus() >= PowerManager.THERMAL_STATUS_LIGHT);
                }
                waitUnlessPaused(gen);
                EngineHandle engineHandle;
                try {
                    engineHandle = ensureEngine(narrator, gen);
                } catch (Exception e) {
                    if (gen != generation || session.isClosed()) throw new CancellationException();
                    throw ensureEngineFailure(e);
                }
                try {
                    if (gen != generation || session.isClosed()) throw new CancellationException();
                    Engine currentEngine = engineHandle.engine;
                    if (!narrator.modelId().equals(currentEngine.modelId()) || rate != currentEngine.sampleRate())
                        throw new CodedFailure(ErrorCodes.E202);
                    SentenceOutput output = new SentenceOutput(session, current, rate, p, s, sentenceOffset,
                            passageStart);
                    long started = System.nanoTime();
                    try {
                        if (speech.phones().isEmpty()) currentEngine.stream(speech.text(), narrator.voiceId(),
                                () -> gen != generation || session.isClosed(), output);
                        else {
                            Log.i("ReadItLive", "automatic names p=" + p + " s=" + s
                                    + " count=" + speech.phones().size());
                            currentEngine.streamWithPhones(speech.text(), speech.phones(), narrator.voiceId(),
                                    () -> gen != generation || session.isClosed(), output);
                        }
                    } catch (CancellationException e) {
                        throw e;
                    } catch (Exception e) {
                        if (gen != generation || session.isClosed()) throw new CancellationException();
                        throw narrationFailure(e, ErrorCodes.E203);
                    }
                    long synthMs = (System.nanoTime() - started - output.waitNs) / 1_000_000;
                    long audioMs = output.generated * 1000 / rate;
                    if (audioMs > 0) {
                        reserveMs = Math.max(reserveMs * 3 / 4, Math.max(output.firstMs * 2, synthMs));
                        session.setLookaheadMs((int) Math.min(SpeechStream.MAX_LOOKAHEAD_MS,
                                (6000 + reserveMs * 2) * speed));
                        Log.i("ReadItLive", "sentence p=" + p + " s=" + s + " source=memory synthMs="
                                + synthMs + " audioMs=" + audioMs + " firstBlockMs=" + output.firstMs);
                    }
                } finally {
                    releaseEngineUse(engineHandle);
                }
            }
        }
        return gen == generation;
    }

    /**
     * A passage could not be translated. Let every chunk already queued for earlier passages play
     * out first, then position the player at the missing passage so a manual retry starts there.
     * Pause works through the stream; seek, stop or a newer generation cancels this session.
     */
    private void stopAtMissingPassage(int gen, SpeechStream session, int passage, int firstPassage,
                                      int firstSentence, long firstOffset) throws Exception {
        if (gen != generation || session.isClosed()) throw new CancellationException();
        if (session.hasAudioFor(firstPassage)) {
            session.markEnded();
            if (!session.awaitDrained() || gen != generation) throw new CancellationException();
        }
        long[] position = missingPassagePosition(passage, firstPassage, firstSentence, firstOffset);
        Reading.View rebuilt = null;
        try {
            rebuilt = buildView(passage, false);
        } catch (IOException ignored) {
            // Keep the previous view; the reading position still points at the missing passage.
        }
        Reading.View targetView = rebuilt;
        ChapterRow targetChapter = chapter;
        ui.post(() -> {
            if (gen != generation || chapter != targetChapter) return;
            blockedGen = gen;
            blockedPassage = passage;
            passageIndex = (int) position[0];
            sentenceIndex = (int) position[1];
            sentenceOffsetMs = position[2];
            if (targetView != null) view = targetView;
            positionInPassageMs = positionBeforeSentence() + sentenceOffsetMs;
            saveResume();
        });
    }

    /**
     * Playback stopped at a passage whose translation is missing. A later passage starts from its
     * beginning; when the very first passage fails, keep the sentence/offset the listener chose.
     */
    static long[] missingPassagePosition(int passage, int firstPassage, int firstSentence, long firstOffset) {
        if (passage == firstPassage)
            return new long[]{passage, Math.max(0, firstSentence), Math.max(0, firstOffset)};
        return new long[]{passage, 0, 0};
    }

    private void postPosition(int gen, int passage, int sentence, long sentenceMs, long passageMs,
                              Reading.View playedView) {
        pendingPosition.set(new PositionUpdate(gen, chapter, passage, sentence, sentenceMs, passageMs, playedView));
        if (positionDrainPosted.compareAndSet(false, true)) ui.post(this::drainPosition);
    }

    private void drainPosition() {
        PositionUpdate update = pendingPosition.getAndSet(null);
        positionDrainPosted.set(false);
        if (update != null) played(update);
        if (pendingPosition.get() != null && positionDrainPosted.compareAndSet(false, true))
            ui.post(this::drainPosition);
    }

    private void played(PositionUpdate update) {
        if (update.gen != generation || update.chapter != chapter) return;
        int gen = update.gen, passage = update.passage, sentence = update.sentence;
        long sentenceMs = update.sentenceMs, passageMs = update.passageMs;
        Reading.View playedView = update.view;
        renewWakeIfNeeded();
        int previousPassage = passageIndex;
        boolean changed = passage != passageIndex || sentence != sentenceIndex;
        passageIndex = passage;
        sentenceIndex = sentence;
        sentenceOffsetMs = Math.max(0, sentenceMs);
        positionInPassageMs = Math.max(0, passageMs);
        if (playedView != null && view != playedView) view = playedView;
        if (!firstAudioReported) {
            firstAudioReported = true;
            status = 0;
            Log.i("ReadItLive", "first audio after " + (System.currentTimeMillis() - playRequestedAt) + " ms");
            publish();
        } else if (changed || System.currentTimeMillis() - lastPublishAt >= 200) {
            lastPublishAt = System.currentTimeMillis();
            publish();
        }
        if (passage != previousPassage) schedulePrefetch(gen, passage);
        long now = System.currentTimeMillis();
        if (changed || now - lastResumeAt >= 3000) {
            lastResumeAt = now;
            saveResume();
        }
    }

    private boolean networkAvailable() {
        ConnectivityManager manager = getSystemService(ConnectivityManager.class);
        if (manager == null) return false;
        Network network = manager.getActiveNetwork();
        NetworkCapabilities capabilities = network == null ? null : manager.getNetworkCapabilities(network);
        return capabilities != null
                && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    private void cancelPrefetch() {
        prefetchToken.incrementAndGet();
        synchronized (prefetchLock) {
            prefetchLastGen = -1;
            prefetchLastAnchor = -1;
            prefetchLastToken = -1;
        }
    }

    /**
     * Queues one bounded prefetch window of up to {@link #PREFETCH_AHEAD} passages after the
     * audible anchor. Each request covers several passages, so it usually reaches past the window
     * and the next few advances need no network. Windows run sequentially on the prefetch executor;
     * a natural passage advance only queues the new tail, so in-flight work stays bounded and stale generations stop early.
     */
    private void schedulePrefetch(int gen, int anchor) {
        if (gen != generation || !playing || paused) return;
        BookRow targetBook = book;
        ChapterRow targetChapter = chapter;
        List<String> list = passages;
        if (targetBook == null || targetChapter == null || list == null || list.isEmpty()) return;
        if (anchor < 0 || anchor >= list.size()) return;
        if (Reading.ORIGINAL.equals(mode) || !gemini.configured()) return;
        int end = prefetchEnd(anchor, list.size(), PREFETCH_AHEAD);
        if (end <= anchor) return;
        String targetMode = mode;
        final int from = anchor + 1;
        synchronized (prefetchLock) {
            if (gen != generation || !playing || paused || book != targetBook || chapter != targetChapter
                    || !Objects.equals(mode, targetMode)) return;
            long token = prefetchToken.get();
            if (prefetchLastGen == gen && prefetchLastAnchor == anchor && prefetchLastToken == token) return;
            prefetchLastGen = gen;
            prefetchLastAnchor = anchor;
            prefetchLastToken = token;
            try {
                prefetch.execute(() -> runPrefetch(gen, token, targetBook, targetChapter, targetMode, from, end));
            } catch (RejectedExecutionException ignored) {
                prefetchLastGen = -1;
                prefetchLastAnchor = -1;
                prefetchLastToken = -1;
            }
        }
    }

    private boolean prefetchCurrent(int gen, long token, BookRow targetBook, ChapterRow targetChapter,
                                    String targetMode) {
        if (gen != generation || token != prefetchToken.get()) return false;
        if (!playing || paused) return false;
        if (book != targetBook || chapter != targetChapter) return false;
        return Objects.equals(mode, targetMode);
    }

    private void markPrefetchRetryable(long token) {
        synchronized (prefetchLock) {
            if (prefetchLastToken == token) {
                prefetchLastGen = -1;
                prefetchLastAnchor = -1;
                prefetchLastToken = -1;
            }
        }
    }

    private void runPrefetch(int gen, long token, BookRow targetBook, ChapterRow targetChapter,
                             String targetMode, int from, int to) {
        BooleanSupplier cancelled = () -> !prefetchCurrent(gen, token, targetBook, targetChapter, targetMode);
        try {
            // The audible passage is requested alone so narration starts early. Sharing that
            // request here gives the window behind it a translated context.
            int audible = from - 1;
            Library.Translation state = translator.state(targetBook, targetChapter, audible);
            if (translator.existing(targetBook, targetChapter, audible) == null
                    && ErrorCodes.translation(state) == null && networkAvailable()
                    && !translator.sameLanguage(targetBook, targetChapter, audible))
                translator.translate(targetBook, targetChapter, audible, cancelled);
        } catch (Exception e) {
            return;
        }
        for (int i = from; i <= to; i++) {
            if (!prefetchCurrent(gen, token, targetBook, targetChapter, targetMode)) return;
            int live = passageIndex;
            if (i <= live) continue;
            if (i > live + PREFETCH_AHEAD) return;
            try {
                if (translator.sameLanguage(targetBook, targetChapter, i)) continue;
                Library.Translation state = translator.state(targetBook, targetChapter, i);
                String existing = translator.existing(targetBook, targetChapter, i);
                String error = ErrorCodes.translation(state);
                String stateName = state == null ? "" : state.state;
                boolean needNetwork = error == null && existing == null && !"pending".equals(stateName);
                int action = prefetchAction(stateName, existing, error,
                        needNetwork && networkAvailable());
                if (action == PREFETCH_SKIP) continue;
                if (action == PREFETCH_STOP) {
                    if (error != null) {
                        // Failed or ambiguous rows stop the chain and are never auto-retried.
                        if (prefetchCurrent(gen, token, targetBook, targetChapter, targetMode)) publish();
                    } else if (!"pending".equals(stateName)) {
                        markPrefetchRetryable(token);
                    }
                    return;
                }
                if (!prefetchCurrent(gen, token, targetBook, targetChapter, targetMode)) return;
                translator.translateWindow(targetBook, targetChapter, i, cancelled);
                if (prefetchCurrent(gen, token, targetBook, targetChapter, targetMode)) publish();
            } catch (CancellationException e) {
                return;
            } catch (Exception e) {
                if (prefetchCurrent(gen, token, targetBook, targetChapter, targetMode)) publish();
                return;
            }
        }
    }

    private static final class SentenceOutput implements Engine.Output {
        final SpeechStream session;
        final Reading.View view;
        final int rate, passage, sentence;
        final long skipTo;
        final long passageStartMs;
        final long started = System.nanoTime();
        long generated, waitNs, firstMs = -1;

        SentenceOutput(SpeechStream session, Reading.View view, int rate, int passage, int sentence,
                       long offsetMs, long passageStartMs) {
            this.session = session;
            this.view = view;
            this.rate = rate;
            this.passage = passage;
            this.sentence = sentence;
            skipTo = offsetMs * rate / 1000;
            this.passageStartMs = passageStartMs;
        }

        @Override public int bufferedMs() { return session.bufferedMs(); }

        @Override public void write(float[] samples, boolean last) {
            int skip = (int) Math.min(samples.length, Math.max(0, skipTo - generated));
            int offset = (int) ((generated + skip) * 1000 / rate);
            generated += samples.length;
            if (skip == samples.length && (!last || generated <= skipTo)) return;
            short[] pcm = toPcm(samples, skip, last ? gapSamples(rate, view, sentence) : 0);
            long before = System.nanoTime();
            if (firstMs < 0) firstMs = (before - started) / 1_000_000;
            session.offer(new SpeechStream.Chunk(pcm, rate, passage, sentence, offset, view, passageStartMs));
            waitNs += System.nanoTime() - before;
        }
    }

    /** Storyteller pacing: with the ~160 ms the engines keep at the edges, 0.6 s / 0.8 s are heard. */
    private static int gapSamples(int sampleRate, Reading.View view, int sentence) {
        boolean sameParagraph = sentence + 1 < view.sentences.size()
                && view.sentences.get(sentence + 1).paragraph == view.sentences.get(sentence).paragraph;
        return sampleRate * (sameParagraph ? 440 : 620) / 1000;
    }

    private static short[] toPcm(float[] samples, int skip, int gap) {
        int count = Math.max(0, samples.length - skip);
        short[] pcm = new short[count + gap];
        for (int i = 0; i < count; i++) {
            float value = Math.max(-1f, Math.min(1f, samples[skip + i]));
            pcm[i] = (short) Math.round(value * 32767f);
        }
        return pcm;
    }

    private static short[] appendSilence(short[] samples, int skip, int gap) {
        int count = Math.max(0, samples.length - skip);
        short[] pcm = new short[count + gap];
        if (count > 0) System.arraycopy(samples, skip, pcm, 0, count);
        return pcm;
    }

    private void waitUnlessPaused(int gen) {
        synchronized (pauseLock) {
            while (paused && gen == generation && !idleReleased) {
                try {
                    pauseLock.wait(250);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new CancellationException();
                }
            }
        }
        if (gen != generation || idleReleased) throw new CancellationException();
    }

    /**
     * Sleep timer "end of chapter" is a hard stop: the loop/finally path stops the service,
     * releases audio focus/wake lock and publishes the status, so no async pause races it.
     * The worker only observes the flag; the timer state and status are cleared on main with a
     * generation check.
     */
    private boolean stopForSleepAtChapterEnd(int gen) {
        if (!sleepAtChapterEnd) return false;
        ui.post(() -> {
            if (gen != generation || !sleepAtChapterEnd) return;
            sleepAtChapterEnd = false;
            sleepDeadline = 0;
            status = R.string.status_sleep_chapter;
            publish();
        });
        return true;
    }

    /**
     * Computes the next chapter on the worker and posts the state apply plus the continuation of
     * playback to the main Handler. The worker loop always ends afterwards, so the producer never
     * blocks waiting for the main thread.
     */
    private void advanceChapter(int gen) throws IOException {
        if (stopForSleepAtChapterEnd(gen)) return;
        BookRow targetBook = book;
        if (targetBook == null) return;
        List<ChapterRow> currentChapters = chapters;
        int currentIndex = chapterIndex;
        ChapterRow next;
        List<ChapterRow> nextChapters;
        int nextIndex;
        if (currentIndex + 1 < currentChapters.size()) {
            if (stopForSleepAtChapterEnd(gen)) return;
            nextChapters = currentChapters;
            nextIndex = currentIndex + 1;
            next = currentChapters.get(nextIndex);
        } else {
            // Never request or load the next chapter if the end-of-chapter sleep timer was selected.
            if (stopForSleepAtChapterEnd(gen)) return;
            next = Importer.addNextChapter(library, targetBook);
            if (stopForSleepAtChapterEnd(gen)) return;
            if (next == null) {
                ui.post(() -> {
                    if (gen != generation) return;
                    status = R.string.status_finished;
                    publish();
                });
                return;
            }
            nextChapters = library.chapters(targetBook.id);
            nextIndex = nextChapters.size() - 1;
        }
        final List<ChapterRow> targetChapters = nextChapters;
        final int targetIndex = nextIndex;
        final String targetMode = mode;
        LoadedChapter loaded = computeChapter(targetBook, next, 0, 0, 0, targetMode);
        if (gen != generation) return;
        final LoadedChapter result = loaded;
        ui.post(() -> {
            boolean[] applied = new boolean[1];
            if (!applyIfCurrentGeneration(gen, generation, () -> {
                if (book != targetBook) return;
                chapters = targetChapters;
                chapterIndex = targetIndex;
                applyLoadedChapter(result);
                applied[0] = true;
            }) || !applied[0]) return;
            if (!playing) return;
            boolean keepPaused = paused;
            // Starting the next loop bumps generation, so this loop's posted finishPlayback()
            // is ignored; keeping the paused state starts the new chapter paused.
            startPlayback();
            if (keepPaused && playing) pause();
        });
    }

    private long revisionOf(int passage) {
        Translation translation = translator.state(book, chapter, passage);
        return translation == null ? 0 : translation.revision;
    }

    private Narration narration(String language) throws IOException {
        if (!Language.VI.equals(language))
            return new Narration(language, Language.systemVoiceId(language), Language.systemModelId(language),
                    SystemNarrator.SAMPLE_RATE);
        String chosen = voiceId;
        if (chosen.isEmpty() && !voiceList.isEmpty()) chosen = voiceList.get(0).id;
        ModelStore.Pack pack = models.enginePack(chosen);
        return new Narration(language, chosen, pack.id + "@" + pack.version,
                pack.engine.equals("nano") ? Nano.SAMPLE_RATE : Turbo.SAMPLE_RATE);
    }

    /** Actual language of the text being narrated for the current mode and book. */
    String narrationLanguage() {
        if (book == null) return Language.VI;
        JSONObject settings = currentSettings();
        String sample = "";
        if (!passages.isEmpty())
            sample = passages.get(Math.max(0, Math.min(passageIndex, passages.size() - 1)));
        return Language.narration(mode, settings, sample);
    }

    boolean sameLanguage() {
        if (book == null || chapter == null) return false;
        String sample = passages.isEmpty() ? "" : passages.get(Math.max(0, Math.min(passageIndex, passages.size() - 1)));
        JSONObject settings = currentSettings();
        return Language.same(Language.source(settings, sample), Language.target(settings));
    }

    /** Name shown in the reader and player for the effective narrator. */
    String narrationName() {
        String language = narrationLanguage();
        if (!Language.VI.equals(language)) return Strings.tr(R.string.system_voice, ReaderFormat.languageName(language));
        return voiceName(voiceId);
    }

    /** The running service instance; a replacement service created during Activity recreation takes over. */
    private static volatile Playback live;

    /** After a background settings write: reload on whichever service instance is live, regardless of host. */
    static void reloadLiveBookSettings(long bookId) {
        Playback current = live;
        if (current != null) current.reloadBookSettingsFor(bookId);
    }

    /** Reloads latest settings on the service main thread after a background write, regardless of host. */
    private void reloadBookSettingsFor(long expectedBookId) {
        if (destroyed) return;
        if (!isMainThread()) {
            ui.post(() -> reloadBookSettingsFor(expectedBookId));
            return;
        }
        // An open in flight may have read the row before this write; it re-reads when it applies.
        if (loading) pendingSettingsReloads.add(expectedBookId);
        if (book == null || book.id != expectedBookId) return;
        reloadBookSettings();
    }

    /** Books whose settings changed while an open was in flight (main thread only). */
    private final Set<Long> pendingSettingsReloads = new HashSet<>();

    /** Applies a language, mode or translation-profile change and restarts narration if needed. */
    void reloadBookSettings() {
        if (book == null) return;
        applyBookSettings(book);
        try {
            view = buildView(passageIndex, false);
            clampPositionToView();
        } catch (IOException ignored) {
            // Keep the current view.
        }
        if (playing) restart(true); else publish();
    }

    /** Pronunciation overrides are revision-keyed; drop the live session so new audio is used. */
    void onPronunciationChanged() {
        if (playing) restart(true);
        else publish();
    }

    private EngineHandle ensureEngine(Narration narrator, int gen) throws IOException {
        boolean vietnamese = Language.VI.equals(narrator.language());
        String language = narrator.language();
        String chosen = narrator.voiceId();
        EngineHandle acquired = null;
        synchronized (engineLock) {
            if (gen != generation) throw new CancellationException();
            EngineHandle current = engineRef.get();
            if (current != null && (vietnamese
                    ? current.leased && chosen.equals(current.voiceId)
                    : !current.leased && language.equals(current.language))
                    && current.gate.acquireUse()) {
                acquired = current;
            }
        }
        if (acquired != null) {
            if (!vietnamese || models.isOpen(acquired.engine)) return acquired;
            // The active ModelStore engine changed underneath the handle; drop this use and replace it.
            releaseEngineUse(acquired);
            EngineHandle removed;
            synchronized (engineLock) {
                removed = engineRef.compareAndSet(acquired, null) ? acquired : null;
            }
            if (removed != null) retireHandle(removed);
            if (gen != generation) throw new CancellationException();
        }
        EngineHandle previous;
        synchronized (engineLock) {
            if (gen != generation) throw new CancellationException();
            previous = engineRef.getAndSet(null);
        }
        if (previous != null) retireHandle(previous);
        if (gen != generation) throw new CancellationException();
        if (!vietnamese) {
            SystemNarrator opened = new SystemNarrator(this, language);
            return installHandle(new EngineHandle(opened, null, language, false), gen);
        }
        try {
            models.awaitIdle(ENGINE_LEASE_WAIT_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancellationException();
        }
        if (gen != generation) throw new CancellationException();
        Engine opened = models.openLeased(chosen);
        return installHandle(new EngineHandle(opened, chosen, null, true), gen);
    }

    private EngineHandle installHandle(EngineHandle created, int gen) {
        EngineHandle previous = null;
        boolean installed = false;
        synchronized (engineLock) {
            if (installHandleUse(created.gate, gen, generation)) {
                previous = engineRef.getAndSet(created);
                installed = true;
            }
        }
        if (!installed) {
            retireHandle(created);
            throw new CancellationException();
        }
        if (previous != null && previous != created) retireHandle(previous);
        return created;
    }

    /**
     * Atomically checks the generation and acquires the producer use for a newly installed
     * handle. A stale install acquires nothing and returns false so no use can leak.
     */
    static boolean installHandleUse(EngineLeaseGate gate, int expectedGeneration, int currentGeneration) {
        synchronized (gate) {
            if (expectedGeneration != currentGeneration) return false;
            return gate.acquireUse();
        }
    }

    private long positionBeforeSentence() {
        Reading.View current = view;
        if (current == null) return 0;
        long total = 0;
        for (int i = 0; i < sentenceIndex && i < current.sentences.size(); i++)
            total += estimate(current.sentences.get(i).text);
        return total;
    }

    private void clampPositionToView() {
        Reading.View current = view;
        if (current == null || current.sentences.isEmpty()) {
            sentenceIndex = 0;
            sentenceOffsetMs = 0;
            positionInPassageMs = 0;
            return;
        }
        if (sentenceIndex < 0 || sentenceIndex >= current.sentences.size()) sentenceIndex = 0;
        sentenceOffsetMs = Math.min(sentenceOffsetMs, estimate(current.sentences.get(sentenceIndex).text));
        positionInPassageMs = positionBeforeSentence() + sentenceOffsetMs;
    }

    private boolean requestFocus() {
        if (getSystemService(AudioManager.class).requestAudioFocus(focus)
                != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            status = R.string.status_audio_busy;
            return false;
        }
        return true;
    }

    private void abandonFocus() {
        try {
            getSystemService(AudioManager.class).abandonAudioFocusRequest(focus);
        } catch (RuntimeException ignored) {
            // Focus may already be gone.
        }
    }

    private void acquireWake() {
        long now = SystemClock.elapsedRealtime();
        if (!wake.isHeld()) wake.acquire(WAKE_TIMEOUT_MS);
        wakeRenewAt = now + WAKE_TIMEOUT_MS / 2;
    }

    private void renewWakeIfNeeded() {
        if (!playing || paused || !wake.isHeld()) return;
        long now = SystemClock.elapsedRealtime();
        if (now >= wakeRenewAt) {
            wake.acquire(WAKE_TIMEOUT_MS);
            wakeRenewAt = now + WAKE_TIMEOUT_MS / 2;
        }
    }

    private void releaseWake() {
        if (wake.isHeld()) wake.release();
        wakeRenewAt = 0;
    }

    private void abortPlaybackStart() {
        clearBlockedResume();
        cancelIdleRelease();
        cancelPrefetch();
        generation++;
        playing = false;
        paused = false;
        idleReleased = false;
        focusPaused = false;
        stopSession();
        releaseEngine();
        music.setNarrationActive(false);
        music.pause();
        abandonFocus();
        releaseWake();
        leaveForeground(false);
        if (session != null) session.setActive(false);
        stopSelf();
        publish();
    }

    private void error(Exception e) {
        if (!isMainThread()) { ui.post(() -> error(e)); return; }
        invalidateSeeks();
        int previousGen = generation;
        generation++;
        blockedGen = carriedBlockedGen(blockedGen, blockedPassage, previousGen, generation);
        loading = false;
        playing = false;
        paused = false;
        idleReleased = false;
        focusPaused = false;
        cancelIdleRelease();
        stopSession();
        releaseEngine();
        music.setNarrationActive(false);
        music.pause();
        abandonFocus();
        releaseWake();
        status = ErrorCodes.messageId(ErrorCodes.code(e));
        if (!(e instanceof IOException)) android.util.Log.e("ReadIt", ErrorCodes.code(e), e);
        leaveForeground(false);
        if (session != null) session.setActive(false);
        publish();
    }

    // ----------------------------------------------------------------------- moving

    String translationOf(int passage) {
        if (book == null || chapter == null) return null;
        return translator.existing(book, chapter, passage);
    }

    String original(int passage) {
        List<String> list = passages;
        return list != null && passage >= 0 && passage < list.size() ? list.get(passage) : "";
    }

    void retranslate(int passage) {
        retryPassageInternal(passage, true);
    }

    /**
     * Explicit retry for one passage index. Targets only that index, never changes the reading
     * position, keeps playback/settings intact, notifies the UI on success/failure, and never
     * starts another request for a passage that is already complete or pending.
     */
    void retryPassage(int passage) {
        retryPassageInternal(passage, false);
    }

    private void retryPassageInternal(int passage, boolean forceRetranslate) {
        retryPassageInternal(passage, forceRetranslate, false);
    }

    private void retryPassageInternal(int passage, boolean forceRetranslate,
                                      boolean playAfterSuccess) {
        if (!isMainThread()) {
            ui.post(() -> retryPassageInternal(passage, forceRetranslate, playAfterSuccess));
            return;
        }
        BookRow targetBook = book;
        ChapterRow targetChapter = chapter;
        List<String> list = passages;
        if (loading || targetBook == null || targetChapter == null || list == null
                || passage < 0 || passage >= list.size()) return;
        final int targetPassage = passage;
        final int targetGen = generation;
        final String targetMode = mode;
        if (translationAlreadyOwned(targetBook, targetChapter, targetPassage, forceRetranslate)) {
            boolean sameMoment = generation == targetGen && passageIndex == targetPassage
                    && Objects.equals(mode, targetMode);
            Reading.View updated = sameMoment && !forceRetranslate ? passageView(targetPassage) : null;
            finishAlreadyOwned(targetBook, targetChapter, targetPassage, targetGen, targetMode,
                    forceRetranslate, playAfterSuccess, updated);
            return;
        }
        status = R.string.status_retranslating;
        publish();
        try {
            translateRetry.execute(() -> {
                if (book != targetBook || chapter != targetChapter) return;
                // Re-check on the executor: a prefetch or earlier retry may have completed while
                // this task was queued, and an explicit retry must not issue a second paid request.
                if (translationAlreadyOwned(targetBook, targetChapter, targetPassage, forceRetranslate)) {
                    boolean sameMoment = generation == targetGen && passageIndex == targetPassage
                            && Objects.equals(mode, targetMode);
                    Reading.View updated = sameMoment && !forceRetranslate
                            ? passageView(targetPassage) : null;
                    ui.post(() -> finishAlreadyOwned(targetBook, targetChapter, targetPassage,
                            targetGen, targetMode, forceRetranslate, playAfterSuccess, updated));
                    return;
                }
                try {
                    translator.retranslate(targetBook, targetChapter, targetPassage,
                            () -> book != targetBook || chapter != targetChapter);
                } catch (CancellationException ignored) {
                    ui.post(() -> {
                        if (book == targetBook && chapter == targetChapter) {
                            if (status == R.string.status_retranslating) status = 0;
                            publish();
                        }
                    });
                    return;
                } catch (Exception e) {
                    int message = ErrorCodes.messageId(ErrorCodes.code(e));
                    ui.post(() -> {
                        if (book == targetBook && chapter == targetChapter) {
                            status = message;
                            publish();
                        }
                    });
                    return;
                }
                if (book != targetBook || chapter != targetChapter) return;
                boolean sameMoment = generation == targetGen && passageIndex == targetPassage
                        && Objects.equals(mode, targetMode);
                Reading.View updated = sameMoment ? passageView(targetPassage) : null;
                ui.post(() -> completeRetry(targetBook, targetChapter, targetPassage, targetGen,
                        targetMode, playAfterSuccess, updated));
            });
        } catch (RejectedExecutionException ignored) {
            if (status == R.string.status_retranslating) status = 0;
            publish();
        }
    }

    private boolean translationAlreadyOwned(BookRow targetBook, ChapterRow targetChapter,
                                            int targetPassage, boolean forceRetranslate) {
        Library.Translation row = null;
        try {
            row = translator.state(targetBook, targetChapter, targetPassage);
        } catch (RuntimeException ignored) {
            // If state cannot be read, keep the explicit retry path; Translator re-checks in-flight.
        }
        return skipExplicitRetry(row, forceRetranslate);
    }

    private void finishAlreadyOwned(BookRow targetBook, ChapterRow targetChapter, int targetPassage,
                                    int targetGen, String targetMode, boolean forceRetranslate,
                                    boolean playAfterSuccess, Reading.View updated) {
        if (book == targetBook && chapter == targetChapter) {
            boolean sameMoment = generation == targetGen && passageIndex == targetPassage
                    && Objects.equals(mode, targetMode);
            if (sameMoment && !forceRetranslate && updated != null) view = updated;
            if (status == R.string.status_retranslating) status = 0;
            if (playAfterSuccess && sameMoment && !playing && !paused) {
                clearBlockedResume();
                if (canAutoStart()) {
                    startPlayback();
                } else {
                    status = R.string.status_ready;
                    publish();
                }
            } else {
                publish();
            }
        }
    }

    private void completeRetry(BookRow targetBook, ChapterRow targetChapter, int targetPassage,
                               int targetGen, String targetMode, boolean playAfterSuccess,
                               Reading.View updated) {
        if (book != targetBook || chapter != targetChapter) return;
        boolean sameMoment = generation == targetGen && passageIndex == targetPassage
                && Objects.equals(mode, targetMode);
        if (!sameMoment) {
            if (status == R.string.status_retranslating) status = 0;
            publish();
            return;
        }
        if (updated != null) {
            view = updated;
            clampPositionToView();
        }
        if (status == R.string.status_retranslating) status = 0;
        boolean resume = resumeAfterRetry(blockedGen, blockedPassage, targetGen,
                targetPassage, generation, passageIndex, paused);
        if ((resume || playAfterSuccess) && !playing && !paused) {
            // Resume the narration that stopped at this passage, from the exact
            // sentence/offset saved there; lookahead is restarted by startPlayback.
            clearBlockedResume();
            if (canAutoStart()) {
                startPlayback();
            } else {
                // The service is not foreground and no UI is visible: do not start a background
                // foreground service (Android 12+ throws); wait for the user to tap Play.
                status = R.string.status_ready;
                publish();
            }
        } else if (playing) {
            restart(true);
        } else {
            publish();
        }
    }

    /**
     * Starts playback at a passage/sentence (tap-to-play). The passage index is clamped, the
     * target view is resolved locally, then the normal play checks apply before starting.
     */
    void playFrom(int passage, int sentence) {
        if (loading || book == null || chapter == null || passages.isEmpty()) return;
        int p = Math.max(0, Math.min(passage, passages.size() - 1));
        Reading.View target = passageView(p);
        int s = Math.max(0, sentence);
        if (target != null) {
            if (target.sentences.isEmpty()) s = 0;
            else if (s >= target.sentences.size()) s = target.sentences.size() - 1;
        }
        seekTo(p, s, 0);
        play();
    }

    void editTranslation(int passage, String text) {
        if (book == null || chapter == null) return;
        translator.edit(book, chapter, passage, text);
        if (passage != passageIndex) {
            publish();
            return;
        }
        try {
            view = buildView(passageIndex, false);
            clampPositionToView();
        } catch (IOException ignored) {
            // Keep the old view if the text cannot be read.
        }
        if (playing) restart(true); else publish();
    }

    void regenerateAudio(int passage) {
        if (chapter == null) return;
        audio.invalidate(chapter.id, passage, revisionOf(passage));
        if (playing && passage == passageIndex) restart(true);
        else if (!playing) {
            status = R.string.status_audio_deleted;
            publish();
        }
    }

    /** Speaks a short sample with one installed VieNeu voice, or the system voice. */
    void previewVoice(String voice, Consumer<String> done) {
        previewVoice(voice, narrationLanguage(), done);
    }

    /** Speaks a short sample in the language shown by the narrator sheet's selected book. */
    void previewVoice(String voice, String language, Consumer<String> done) {
        String chosen = language == null || language.isEmpty() ? narrationLanguage() : language;
        String sample = Language.sample(chosen);
        preview(voice, chosen, sample, done);
    }

    /** Speaks the supplied text with the effective narrator, used by name previews. */
    void previewText(String text, Consumer<String> done) {
        String language = narrationLanguage();
        String chosen = voiceId;
        preview(chosen, language, text, done);
    }

    private void preview(String voice, String language, String text, Consumer<String> done) {
        if (playing && !paused) {
            done.accept(Strings.tr(R.string.preview_pause_first));
            return;
        }
        final String finalText = text == null || text.trim().isEmpty()
                ? Language.sample(Language.VI.equals(language) ? Language.VI : language) : text.trim();
        new Thread(() -> {
            String problem = null;
            try {
                if (Language.VI.equals(language)) {
                    String chosen = voice == null || voice.isEmpty() ? voiceId : voice;
                    if (chosen.isEmpty()) throw new CodedFailure(ErrorCodes.E201);
                    Engine previewEngine;
                    try {
                        previewEngine = models.openLeased(chosen);
                    } catch (Exception e) {
                        throw ensureEngineFailure(e);
                    }
                    try {
                        float[] samples;
                        try {
                            samples = previewEngine.speak(finalText, chosen, () -> false);
                        } catch (Exception e) {
                            throw narrationFailure(e, ErrorCodes.E203);
                        }
                        try {
                            playPreview(samples, previewEngine.sampleRate());
                        } catch (Exception e) {
                            throw narrationFailure(e, ErrorCodes.E204);
                        }
                    } finally {
                        models.release(previewEngine);
                        models.closeIfIdle(previewEngine);
                    }
                } else {
                    try (SystemNarrator narrator = new SystemNarrator(this, language)) {
                        float[] samples;
                        try {
                            samples = narrator.speak(finalText, Language.systemVoiceId(language), () -> false);
                        } catch (Exception e) {
                            throw narrationFailure(e, ErrorCodes.E203);
                        }
                        try {
                            playPreview(samples, narrator.sampleRate());
                        } catch (Exception e) {
                            throw narrationFailure(e, ErrorCodes.E204);
                        }
                    } catch (Exception e) {
                        if (e instanceof ErrorCodes.Coded) throw e;
                        throw ensureEngineFailure(e);
                    }
                }
            } catch (Exception e) {
                problem = ErrorCodes.message(e);
            }
            String message = problem;
            ui.post(() -> done.accept(message));
        }, "readit-preview").start();
    }

    private void playPreview(float[] samples, int rate) throws IOException {
        if (samples == null || samples.length == 0) throw new IOException("The voice produced no audio.");
        int bytes = samples.length * 2;
        AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(audioAttributes)
                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(Math.max(4096, bytes))
                .setTransferMode(AudioTrack.MODE_STATIC).build();
        try {
            short[] pcm = new short[samples.length];
            for (int i = 0; i < samples.length; i++)
                pcm[i] = (short) Math.round(Math.max(-1f, Math.min(1f, samples[i])) * 32767f);
            if (track.write(pcm, 0, pcm.length) <= 0) throw new IOException("The preview could not be played.");
            track.play();
            try {
                Thread.sleep((long) samples.length * 1000 / Math.max(1, rate) + 120);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        } finally {
            try { track.stop(); } catch (IllegalStateException ignored) { }
            track.release();
        }
    }

    private void restart(boolean auto) {
        if (!isMainThread()) { ui.post(() -> restart(auto)); return; }
        clearBlockedResume();
        boolean wasPlaying = playing;
        boolean wasPaused = paused;
        generation++;
        invalidateSeeks();
        cancelIdleRelease();
        synchronized (pauseLock) { pauseLock.notifyAll(); }
        stopSession();
        playing = false;
        paused = false;
        if (auto && wasPlaying && !wasPaused) {
            startPlayback();
        } else if (auto && wasPlaying && wasPaused) {
            playing = true;
            paused = true;
            pausedAt = System.currentTimeMillis();
            idleReleased = false;
            scheduleIdleRelease();
            if (chapter != null) {
                Reading.View rebuilt = passageView(passageIndex);
                if (rebuilt != null) view = rebuilt;
            }
            if (foreground) ensureForeground();
            publish();
        } else {
            if (chapter != null) {
                Reading.View rebuilt = passageView(passageIndex);
                if (rebuilt != null) view = rebuilt;
            }
            publish();
        }
    }

    void seekTo(int passage, int sentence, long offsetMs) {
        if (!isMainThread()) {
            ui.post(() -> seekTo(passage, sentence, offsetMs));
            return;
        }
        invalidateSeeks();
        applySeek(passage, sentence, offsetMs);
    }

    private void applySeek(int passage, int sentence, long offsetMs) {
        if (!isMainThread()) {
            ui.post(() -> applySeek(passage, sentence, offsetMs));
            return;
        }
        if (book == null || chapter == null || passages.isEmpty()) return;
        passageIndex = Math.max(0, Math.min(passage, passages.size() - 1));
        sentenceIndex = Math.max(0, sentence);
        sentenceOffsetMs = Math.max(0, offsetMs);
        Reading.View rebuilt = passageView(passageIndex);
        if (rebuilt != null) view = rebuilt;
        if (view != null && sentenceIndex >= view.sentences.size()) sentenceIndex = 0;
        positionInPassageMs = positionBeforeSentence() + sentenceOffsetMs;
        saveResume();
        restart(true);
    }

    /**
     * Maps a waveform fraction on the seek worker. Only the latest request is kept; stale
     * completions are discarded by serial/epoch checks. One dedicated thread, never one per
     * drag, so rapid seeks cannot pile up.
     */
    void seekChapterFraction(float fraction) {
        if (passages.isEmpty() || chapter == null || book == null) return;
        long epoch = seekEpoch.get();
        long serial = seekSerial.incrementAndGet();
        SeekRequest request = new SeekRequest(epoch, serial, Math.max(0f, Math.min(1f, fraction)),
                book, chapter, mode, new ArrayList<>(passages));
        pendingSeek.set(request);
        if (seekPumpRunning.compareAndSet(false, true)) {
            try {
                seekExec.execute(this::runSeekPump);
            } catch (RejectedExecutionException ignored) {
                seekPumpRunning.set(false);
            }
        }
    }

    private void runSeekPump() {
        while (true) {
            SeekRequest request = pendingSeek.getAndSet(null);
            if (request == null) {
                seekPumpRunning.set(false);
                if (pendingSeek.get() != null && seekPumpRunning.compareAndSet(false, true)) continue;
                return;
            }
            if (request.epoch != seekEpoch.get() || request.serial != seekSerial.get()) continue;
            int[] result = mapSeek(request);
            if (result == null) continue;
            if (request.epoch != seekEpoch.get() || request.serial != seekSerial.get()) continue;
            final int passage = result[0];
            final int sentence = result[1];
            final long offset = result[2];
            ui.post(() -> {
                if (request.epoch != seekEpoch.get() || request.serial != seekSerial.get()) return;
                if (book != request.book || chapter != request.chapter) return;
                if (request.mode == null || !request.mode.equals(mode)) return;
                applySeek(passage, sentence, offset);
            });
        }
    }

    private int[] mapSeek(SeekRequest request) {
        if (request.passages.isEmpty()) return null;
        long total = 0;
        for (String passage : request.passages) total += Math.max(700, passage.length() * 55L);
        long target = (long) (total * request.fraction);
        long cursor = 0;
        for (int p = 0; p < request.passages.size(); p++) {
            if (request.epoch != seekEpoch.get() || request.serial != seekSerial.get()) return null;
            long duration = Math.max(700, request.passages.get(p).length() * 55L);
            if (target < cursor + duration || p == request.passages.size() - 1) {
                long local = Math.max(0, Math.min(duration, target - cursor));
                try {
                    Reading.View targetView = Reading.build(request.passages.get(p),
                            translator.existing(request.book, request.chapter, p), request.mode);
                    int[] position = seekPositionInView(targetView, local, duration);
                    return new int[]{p, position[0], position[1]};
                } catch (Exception ignored) {
                    // Fall back to the start of the passage.
                }
                return new int[]{p, 0, 0};
            }
            cursor += duration;
        }
        return new int[]{0, 0, 0};
    }

    static int[] seekPositionInView(Reading.View view, long localMs, long durationMs) {
        if (view == null || view.sentences == null || view.sentences.isEmpty())
            return new int[]{0, 0};
        long total = 0;
        for (Passages.Sentence sentence : view.sentences) total += estimate(sentence.text);
        long offset = 0;
        if (total > 0 && durationMs > 0) {
            double fraction = Math.max(0d, Math.min(1d, localMs / (double) durationMs));
            offset = Math.max(0, Math.min(total, Math.round(total * fraction)));
        }
        long within = 0;
        int last = view.sentences.size() - 1;
        for (int i = 0; i <= last; i++) {
            long sentenceDuration = estimate(view.sentences.get(i).text);
            if (offset < within + sentenceDuration || i == last) {
                long sentenceOffset = Math.max(0, Math.min(sentenceDuration, offset - within));
                return new int[]{i, (int) sentenceOffset};
            }
            within += sentenceDuration;
        }
        return new int[]{0, 0};
    }

    void nextSentence() {
        Reading.View current = view;
        if (current == null) return;
        if (sentenceIndex + 1 < current.sentences.size())
            seekTo(passageIndex, sentenceIndex + 1, 0);
        else if (passageIndex + 1 < passages.size())
            seekTo(passageIndex + 1, 0, 0);
        else nextChapter();
    }

    void previousSentence() {
        if (sentenceIndex > 0 && sentenceOffsetMs < 2000)
            seekTo(passageIndex, sentenceIndex - 1, 0);
        else if (sentenceOffsetMs >= 2000)
            seekTo(passageIndex, sentenceIndex, 0);
        else if (passageIndex > 0)
            seekTo(passageIndex - 1, 0, 0);
        else previousChapter();
    }

    void nextChapter() {
        if (!isMainThread()) { ui.post(this::nextChapter); return; }
        if (book == null) return;
        if (chapterIndex + 1 < chapters.size()) {
            openChapter(chapters.get(chapterIndex + 1).id, 0, 0, 0);
        } else {
            final BookRow targetBook = book;
            final int targetGen = generation;
            sourceExec.execute(() -> {
                try {
                    ChapterRow next = Importer.addNextChapter(library, targetBook);
                    if (next == null) {
                        ui.post(() -> {
                            if (book == targetBook && generation == targetGen) {
                                status = R.string.status_last_chapter;
                                publish();
                            }
                        });
                        return;
                    }
                    if (book != targetBook || generation != targetGen) return;
                    List<ChapterRow> list = library.chapters(targetBook.id);
                    ui.post(() -> {
                        if (book != targetBook || generation != targetGen) return;
                        chapters = list;
                        chapterIndex = list.size() - 1;
                        openChapter(next.id, 0, 0, 0);
                    });
                } catch (Exception e) {
                    ui.post(() -> {
                        if (book == targetBook && generation == targetGen) error(e);
                    });
                }
            });
        }
    }

    void previousChapter() {
        if (!isMainThread()) { ui.post(this::previousChapter); return; }
        if (chapterIndex > 0) openChapter(chapters.get(chapterIndex - 1).id, 0, 0, 0);
        else seekTo(0, 0, 0);
    }

    void skipSeconds(int seconds) {
        Reading.View current = view;
        if (current == null || current.sentences.isEmpty()) return;
        long now = 0;
        for (int i = 0; i < sentenceIndex && i < current.sentences.size(); i++)
            now += estimate(current.sentences.get(i).text);
        now += sentenceOffsetMs;
        long target = Math.max(0, now + seconds * 1000L);
        long cursor = 0;
        for (int i = 0; i < current.sentences.size(); i++) {
            long duration = estimate(current.sentences.get(i).text);
            if (target < cursor + duration || i == current.sentences.size() - 1) {
                seekTo(passageIndex, i, Math.min(duration, Math.max(0, target - cursor)));
                return;
            }
            cursor += duration;
        }
    }

    private static long estimate(String text) {
        return Math.max(700, text.length() * 55L);
    }

    private void saveResume() {
        BookRow currentBook = book;
        ChapterRow currentChapter = chapter;
        if (currentBook == null || currentChapter == null) return;
        final int passage = passageIndex, sentence = sentenceIndex;
        final long offset = sentenceOffsetMs;
        try {
            resumeWriter.execute(() -> {
                try {
                    library.setResume(currentBook.id, currentChapter.id, passage, sentence, offset);
                } catch (RuntimeException ignored) {
                    // Storage is closing during shutdown.
                }
            });
        } catch (RejectedExecutionException ignored) {
            // The service is shutting down.
        }
    }

    private void rememberLastBook(long bookId) {
        try {
            resumeWriter.execute(() -> {
                try {
                    library.touchBook(bookId);
                } catch (RuntimeException ignored) {
                    // Storage is closing during shutdown.
                }
                prefs.put("lastBook", Long.toString(bookId));
            });
        } catch (RejectedExecutionException ignored) {
            // The service is shutting down.
        }
    }

    void setVoice(String id) {
        if (id == null || id.isEmpty() || id.equals(voiceId)) return;
        if (!validVoice(id)) return;
        voiceId = id;
        metadataDirty = true;
        prefs.put("voice", id);
        if (book != null) updateBookSetting("voiceId", id);
        if (playing) restart(true);
        else publish();
    }

    void setMode(String value) {
        String chosen = Reading.mode(value);
        if (chosen.equals(mode)) return;
        invalidateSeeks();
        clearBlockedResume();
        mode = chosen;
        metadataDirty = true;
        status = 0;
        prefs.put("mode", chosen);
        if (book != null) updateBookSetting("mode", chosen);
        try {
            view = buildView(passageIndex, false);
            clampPositionToView();
        } catch (IOException ignored) {
            // No text change.
        }
        if (playing) restart(true); else publish();
    }

    void setSpeed(float value) {
        if (!Float.isFinite(value)) return;
        speed = Math.max(0.5f, Math.min(2.5f, value));
        prefs.put("speed", speed);
        if (book != null) updateBookSetting("speed", (double) speed);
        SpeechStream current = stream;
        if (current != null) current.setSpeed(speed);
        publish();
    }

    float narrationVolume() { return narrationVolume; }

    void setNarrationVolume(float value) {
        if (!Float.isFinite(value)) return;
        narrationVolume = Math.max(0f, Math.min(1f, value));
        prefs.put("narrationVolume", narrationVolume);
        SpeechStream current = stream;
        if (current != null) current.setVolume(narrationVolume);
        if (book != null) updateBookSetting("narrationVolume", (double) narrationVolume);
        publish();
    }

    boolean musicDucking() { return musicDucking; }

    void setMusicLoop(boolean value) {
        music.setLoop(value);
        if (book != null) updateBookSetting("musicLoop", value);
    }

    void setMusicDucking(boolean value) {
        musicDucking = value;
        prefs.put("musicDucking", value ? 1f : 0f);
        music.setDuckingEnabled(value);
        if (book != null) updateBookSetting("musicDucking", value);
        publish();
    }

    int musicTrackCount() { return music.trackCount(); }

    String musicTrackName(int index) { return music.name(index); }

    String currentMusicName() { return music.currentName(); }

    int currentMusicIndex() { return music.currentIndex(); }

    void playMusicTrack(int index) {
        if (stream == null && music.trackCount() == 0) return;
        music.playAt(index);
        music.setNarrationActive(playing && !paused);
    }

    /** Chapter timeline used by the player waveform and its time labels. */
    long chapterDurationMs() {
        long total = 0;
        for (String passage : passages) total += Durations.estimate(passage);
        return total;
    }

    long chapterPositionMs() {
        long total = 0;
        for (int i = 0; i < passageIndex && i < passages.size(); i++)
            total += Durations.estimate(passages.get(i));
        total += positionInPassageMs;
        return Math.max(0, Math.min(chapterDurationMs(), total));
    }

    void setSleepTimer(int minutes) {
        sleepMinutes = Math.max(0, minutes);
        sleepAtChapterEnd = false;
        if (sleepMinutes == 0) {
            sleepDeadline = 0;
            return;
        }
        sleepDeadline = System.currentTimeMillis() + sleepMinutes * 60_000L;
        ui.removeCallbacks(sleepCheck);
        ui.postDelayed(sleepCheck, Math.min(60_000L, sleepMinutes * 60_000L));
    }

    void setSleepAtChapterEnd(boolean value) {
        sleepAtChapterEnd = value;
        if (value) {
            sleepDeadline = 0;
            sleepMinutes = 0;
        }
    }

    private final Runnable sleepCheck = new Runnable() {
        @Override public void run() {
            if (sleepDeadline == 0) return;
            long remaining = sleepDeadline - System.currentTimeMillis();
            if (remaining <= 0) {
                sleepDeadline = 0;
                sleepMinutes = 0;
                pause();
                status = R.string.status_sleep_time;
                publish();
            } else {
                ui.postDelayed(this, Math.min(60_000L, Math.max(1000L, remaining)));
            }
        }
    };

    int sleepMinutes() { return sleepMinutes; }
    boolean sleepAtChapterEnd() { return sleepAtChapterEnd; }

    void setMusicVolume(float value) {
        if (!Float.isFinite(value)) return;
        float volume = Math.max(0f, Math.min(1f, value));
        music.setVolume(volume);
        if (book != null) updateBookSetting("musicVolume", (double) volume);
    }

    void setMusic(List<String> uris, boolean loop, float volume) {
        music.setPlaylist(uris);
        music.setLoop(loop);
        music.setVolume(volume);
        if (book != null) {
            JSONObject changes = new JSONObject();
            try {
                JSONArray array = new JSONArray();
                for (String uri : uris) array.put(uri);
                changes.put("music", array);
                changes.put("musicLoop", loop);
                changes.put("musicVolume", (double) volume);
                library.updateSettings(book.id, changes);
            } catch (JSONException ignored) {
                // Damaged settings are reported, never overwritten with defaults.
            }
        }
        if (playing) {
            music.play();
            music.setNarrationActive(playing && !paused);
        }
    }

    private void updateBookSetting(String key, Object value) {
        if (book == null) return;
        try {
            library.updateSetting(book.id, key, value);
        } catch (JSONException ignored) {
            // Damaged settings are reported, never overwritten with defaults.
        }
        JSONObject cached = bookSettings;
        if (cached != null) {
            try { cached.put(key, value); } catch (JSONException ignored) { }
        }
    }

    // -------------------------------------------------------------------- media/UI

    void refreshVoices() {
        refreshVoices(null);
    }

    /** Refreshes voices and runs {@code applied} on the main thread after applyVoices+publish. */
    void refreshVoices(Runnable applied) {
        sourceExec.execute(() -> {
            List<Voice> voices;
            try {
                voices = models.voices();
            } catch (RuntimeException e) {
                voices = Collections.emptyList();
            }
            final List<Voice> refreshed = voices;
            ui.post(() -> {
                applyVoices(refreshed);
                publish();
                if (applied != null) applied.run();
            });
        });
    }

    private void refreshVoiceList() {
        List<Voice> voices = models.voices();
        ui.post(() -> applyVoices(voices));
    }

    private void applyVoices(List<Voice> voices) {
        if (destroyed) return;
        voiceList = voices;
        metadataDirty = true;
        if (voiceId.isEmpty() && !voices.isEmpty()) voiceId = voices.get(0).id;
        boolean known = false;
        for (Voice voice : voices) if (voice.id.equals(voiceId)) known = true;
        if (!known && !voices.isEmpty()) voiceId = voices.get(0).id;
    }

    String voiceName(String id) {
        for (Voice voice : voiceList) if (voice.id.equals(id)) return voice.name;
        return Strings.tr(R.string.no_voice);
    }

    String chapterTitle() {
        return chapter == null ? "" : chapter.title;
    }

    float chapterProgress() {
        if (passages.isEmpty()) return 0;
        int count = view == null ? 1 : Math.max(1, view.sentences.size());
        double within = (sentenceIndex + 0.5) / count;
        return (float) Math.min(1, (passageIndex + within) / passages.size());
    }

    boolean canGoNextChapter() {
        return chapterIndex >= 0 && (chapterIndex + 1 < chapters.size() || book != null);
    }

    private boolean ensureForeground() {
        try {
            startForeground(NOTIFICATION, notification());
            foreground = true;
            if (session != null) session.setActive(true);
            return true;
        } catch (RuntimeException e) {
            Log.w("ReadIt", "Cannot post foreground notification", e);
            return false;
        }
    }

    private boolean promoteForeground() {
        if (foreground || inStartCommand) return ensureForeground();
        try {
            startForegroundService(new Intent(this, Playback.class).setAction(ACTION_START));
        } catch (RuntimeException e) {
            Log.w("ReadIt", "Cannot start playback service from background", e);
            return false;
        }
        return ensureForeground();
    }

    private void leaveForeground(boolean detach) {
        NotificationManager notifications = getSystemService(NotificationManager.class);
        if (detach) {
            if (notifications != null) {
                try {
                    notifications.notify(NOTIFICATION, notification());
                } catch (RuntimeException ignored) {
                    // The notification could not be refreshed; detach what is posted.
                }
            }
            if (foreground) {
                try {
                    stopForeground(STOP_FOREGROUND_DETACH);
                } catch (RuntimeException ignored) {
                    // Already detached.
                }
                foreground = false;
            }
            return;
        }
        if (foreground) {
            try {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } catch (RuntimeException ignored) {
                // Already stopped.
            }
            foreground = false;
        } else if (notifications != null) {
            try {
                notifications.cancel(NOTIFICATION);
            } catch (RuntimeException ignored) {
                // No posted notification.
            }
        }
    }

    private void detachForegroundNotification() {
        leaveForeground(true);
    }

    private Notification notification() {
        String title = book == null ? "ReadIt" : book.title;
        String narrator = book == null ? voiceName(voiceId) : narrationName();
        String text = chapter == null ? narrator : chapter.title + " · " + narrator;
        Notification.Builder builder = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1, 2))
                .setContentIntent(PendingIntent.getActivity(this, 0,
                        new Intent(this, Reader.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                        PendingIntent.FLAG_IMMUTABLE))
                .setOngoing(playing && !paused);
        builder.addAction(action(android.R.drawable.ic_media_previous, Strings.tr(R.string.previous_sentence), ACTION_PREVIOUS, 1));
        builder.addAction(action(paused ? android.R.drawable.ic_media_play : android.R.drawable.ic_media_pause,
                Strings.tr(paused ? R.string.play : R.string.pause), ACTION_TOGGLE, 2));
        builder.addAction(action(android.R.drawable.ic_media_next, Strings.tr(R.string.next_sentence), ACTION_NEXT, 3));
        builder.addAction(action(android.R.drawable.ic_menu_close_clear_cancel, Strings.tr(R.string.stop), ACTION_STOP, 4));
        return builder.build();
    }

    private Notification.Action action(int icon, String title, String action, int code) {
        PendingIntent pending = PendingIntent.getForegroundService(this, code,
                new Intent(this, Playback.class).setAction(action), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, icon),
                title, pending).build();
    }

    private void updateSession() {
        if (book == null) return;
        if (metadataDirty) {
            String title = book.title == null ? "" : book.title;
            String artist = narrationName();
            String album = chapter == null ? "" : chapter.title;
            if (!metadataBuilt || !Objects.equals(title, metadataTitle)
                    || !Objects.equals(artist, metadataArtist)
                    || !Objects.equals(album, metadataAlbum)) {
                session.setMetadata(new MediaMetadata.Builder()
                        .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                        .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                        .putString(MediaMetadata.METADATA_KEY_ALBUM, album).build());
                metadataTitle = title;
                metadataArtist = artist;
                metadataAlbum = album;
                metadataBuilt = true;
            }
            metadataDirty = false;
        }
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                | PlaybackState.ACTION_STOP | PlaybackState.ACTION_SKIP_TO_NEXT
                | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_FAST_FORWARD
                | PlaybackState.ACTION_REWIND | PlaybackState.ACTION_SEEK_TO;
        int state = !playing ? PlaybackState.STATE_STOPPED
                : paused ? PlaybackState.STATE_PAUSED : PlaybackState.STATE_PLAYING;
        session.setPlaybackState(new PlaybackState.Builder().setActions(actions)
                .setState(state, positionInPassageMs, paused ? 0f : speed).build());
        session.setActive(playing);
    }

    @Override public void onDestroy() {
        destroyed = true;
        if (live == this) live = null;
        listeners.clear();
        generation++;
        loading = false;
        playing = false;
        paused = false;
        focusPaused = false;
        idleReleased = false;
        cancelIdleRelease();
        ui.removeCallbacks(sleepCheck);
        synchronized (pauseLock) { pauseLock.notifyAll(); }
        invalidateSeeks();
        seekExec.shutdownNow();
        stopSession();
        releaseEngine();
        music.close();
        abandonFocus();
        releaseWake();
        leaveForeground(false);
        try {
            ((Application) getApplication()).unregisterActivityLifecycleCallbacks(activityWatcher);
        } catch (IllegalArgumentException ignored) {
            // Not registered.
        }
        try {
            getApplicationContext().unregisterComponentCallbacks(memoryWatcher);
        } catch (IllegalArgumentException ignored) {
            // Not registered.
        }
        try {
            unregisterReceiver(unplugged);
        } catch (IllegalArgumentException ignored) {
            // Not registered.
        }
        session.release();
        worker.shutdown();
        prefetchToken.incrementAndGet();
        prefetch.shutdownNow();
        translateRetry.shutdownNow();
        sourceExec.shutdownNow();
        resumeWriter.shutdown();
        streamCloser.shutdown();
        cleanup.shutdown();
        super.onDestroy();
    }
}
