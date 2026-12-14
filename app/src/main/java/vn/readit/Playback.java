package vn.readit;

import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.PlaybackParams;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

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
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BooleanSupplier;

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
    private static final String CHANNEL = "audio";
    private static final int NOTIFICATION = 1;
    private static final long LONG_PAUSE_MS = 60_000;

    final class Binding extends Binder {
        Playback get() { return Playback.this; }
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "readit-play"));
    private final ExecutorService synth = Executors.newSingleThreadExecutor(r -> new Thread(r, "readit-voice"));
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
    volatile String status = "";
    volatile String mode = Reading.VIETNAMESE;
    volatile String voiceId = "";
    volatile boolean playing, paused, loading;
    volatile float speed = 1f;
    volatile List<Voice> voiceList = Collections.emptyList();
    volatile int generation;
    volatile long sleepDeadline;
    volatile boolean sleepAtChapterEnd;
    Runnable listener;
    AlertDialog pendingModelDialog;

    private Shared prefs;
    private Engine engine;
    private String engineVoice;
    private AudioTrack track;
    private AudioFocusRequest focus;
    private PowerManager.WakeLock wake;
    private MediaSession session;
    private boolean resumeOnFocusGain, focusPaused;
    private long pausedAt;
    private int sleepMinutes;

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
        prefs = new Shared(this);
        Core core = Core.get(this);
        library = core.library;
        models = core.models;
        gemini = core.gemini;
        translator = core.translator;
        audio = core.audio;
        music = new Music(this);
        voiceId = prefs.string("voice", "");
        mode = Reading.mode(prefs.string("mode", Reading.VIETNAMESE));
        speed = prefs.number("speed", 1f);
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ReadIt:Narration");
        wake.setReferenceCounted(false);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(audioAttributes)
                .setOnAudioFocusChangeListener(this::onAudioFocus, ui).build();
        IntentFilter noisy = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(unplugged, noisy, RECEIVER_NOT_EXPORTED);
        else registerReceiver(unplugged, noisy);
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, "Narration",
                NotificationManager.IMPORTANCE_LOW));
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
                Phonemes.init(this);
                refreshVoiceList();
                Importer.migrateLegacy(library, this);
                Downloads.schedule(this, library);
                publish();
            } catch (IOException | RuntimeException ignored) {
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

    private void onAudioFocus(int change) {
        if (change == AudioManager.AUDIOFOCUS_LOSS
                || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            if (playing && !paused) {
                focusPaused = true;
                pause();
            }
        } else if (change == AudioManager.AUDIOFOCUS_GAIN && focusPaused) {
            focusPaused = false;
            if (playing && paused) play();
        }
    }

    void update() {
        if (listener != null) listener.run();
        updateSession();
    }

    private void publish() {
        ui.post(this::update);
    }

    // ------------------------------------------------------------------- book state

    void openBook(long bookId) {
        openBook(bookId, 0);
    }

    void openBook(long bookId, long chapterId) {
        openBook(bookId, chapterId, 0, 0, 0);
    }

    void openBook(long bookId, long chapterId, int openPassage, int openSentence, long openOffset) {
        int id = ++generation;
        worker.execute(() -> {
            loading = true;
            paused = false;
            playing = false;
            status = "Opening book…";
            publish();
            try {
                BookRow opened = library.book(bookId);
                if (opened == null) throw new IOException("This book is no longer in the library.");
                List<ChapterRow> list = library.chapters(bookId);
                if (list.isEmpty()) throw new IOException("This book has no chapters.");
                applyBookSettings(opened);
                ResumeRow resume = library.resume(bookId);
                int chapter = 0, passage = 0, sentence = 0;
                long offset = 0;
                if (chapterId != 0) {
                    for (int i = 0; i < list.size(); i++)
                        if (list.get(i).id == chapterId) {
                            chapter = i;
                            passage = openPassage;
                            sentence = openSentence;
                            offset = openOffset;
                            break;
                        }
                } else if (resume != null) {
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
                book = opened;
                chapters = list;
                chapterIndex = chapter;
                loadChapter(list.get(chapter), passage, sentence, offset);
                if (id != generation) return;
                passageIndex = Math.min(passage, Math.max(0, passages.size() - 1));
                sentenceIndex = view == null || view.sentences.isEmpty() ? 0
                        : Math.min(sentence, view.sentences.size() - 1);
                sentenceOffsetMs = offset;
                library.touchBook(bookId);
                prefs.put("lastBook", Long.toString(bookId));
                loading = false;
                status = "";
            } catch (Exception e) {
                if (id == generation) error(e);
            }
            if (id == generation) publish();
        });
    }

    void openChapter(long chapterId, int passage, int sentence, long offset) {
        int id = ++generation;
        boolean wasPlaying = playing;
        playing = false;
        paused = false;
        releaseTrack();
        worker.execute(() -> {
            try {
                loading = true;
                status = "Opening chapter…";
                publish();
                if (book == null) throw new IOException("Open a book first.");
                List<ChapterRow> list = library.chapters(book.id);
                int index = -1;
                for (int i = 0; i < list.size(); i++) if (list.get(i).id == chapterId) index = i;
                if (index < 0) throw new IOException("This chapter is no longer available.");
                chapters = list;
                chapterIndex = index;
                loadChapter(list.get(index), passage, sentence, offset);
                loading = false;
                status = "";
                if (id == generation && wasPlaying) startPlayback();
                else if (id == generation) publish();
            } catch (Exception e) {
                if (id == generation) error(e);
            }
        });
    }

    private void applyBookSettings(BookRow opened) {
        JSONObject settings = library.settings(opened);
        String chosen = settings.optString("voiceId", "");
        if (chosen.isEmpty() && !voiceId.isEmpty()) chosen = voiceId;
        if (chosen.isEmpty() && !voiceList.isEmpty()) chosen = voiceList.get(0).id;
        if (!chosen.isEmpty()) voiceId = chosen;
        mode = Reading.mode(settings.optString("mode", mode));
        speed = (float) settings.optDouble("speed", speed);
        if (speed < 0.5f || speed > 2.5f) speed = 1f;
        music.setPlaylist(strings(settings.optJSONArray("music")));
        music.setVolume((float) settings.optDouble("musicVolume", 0.25));
        music.setLoop(settings.optBoolean("musicLoop", true));
    }

    private static List<String> strings(JSONArray array) {
        List<String> values = new ArrayList<>();
        if (array != null) for (int i = 0; i < array.length(); i++) values.add(array.optString(i));
        return values;
    }

    private void loadChapter(ChapterRow value, int passage, int sentence, long offset) throws IOException {
        chapter = value;
        passages = translator.passages(value);
        passageIndex = Math.max(0, Math.min(passage, passages.size() - 1));
        sentenceIndex = Math.max(0, sentence);
        sentenceOffsetMs = Math.max(0, offset);
        positionInPassageMs = 0;
        view = buildView(passageIndex, false);
        if (view.sentences.isEmpty()) sentenceIndex = 0;
        else sentenceIndex = Math.min(sentenceIndex, view.sentences.size() - 1);
        saveResume();
    }

    /** Existing translation only unless allowNetwork; playback translates separately. */
    private Reading.View buildView(int index, boolean allowNetwork) throws IOException {
        String original = passages.get(index);
        String translation = translator.existing(book, chapter, index);
        return Reading.build(original, translation, mode);
    }

    private String translateForPlayback(int index, int gen) throws Exception {
        String translation = translator.existing(book, chapter, index);
        if (translation != null) return translation;
        if (Reading.ORIGINAL.equals(mode)) return null;
        if (!gemini.configured())
            throw new IOException("Add a Gemini API key in Settings to translate, or switch to Original mode.");
        status = "Translating…";
        publish();
        BooleanSupplier cancelled = () -> gen != generation;
        return translator.translate(book, chapter, index, cancelled);
    }

    // --------------------------------------------------------------------- playback

    void play() {
        if (book == null || loading) return;
        if (playing && !paused) return;
        if (voiceList.isEmpty()) {
            status = "Install a narration model in Settings to listen.";
            publish();
            return;
        }
        if (mode != null && !Reading.ORIGINAL.equals(mode) && !gemini.configured()) {
            String existing = book == null || chapter == null ? null
                    : translator.existing(book, chapter, passageIndex);
            if (existing == null) {
                status = "Add a Gemini API key in Settings to translate, or switch to Original mode.";
                publish();
                return;
            }
        }
        if (playing && paused) {
            if (pausedAt > 0 && System.currentTimeMillis() - pausedAt > LONG_PAUSE_MS) {
                pausedAt = 0;
                seekTo(passageIndex, sentenceIndex, 0);
                return;
            }
            paused = false;
            pausedAt = 0;
            synchronized (pauseLock) {
                if (track != null) track.play();
                pauseLock.notifyAll();
            }
            requestFocus();
            if (!wake.isHeld()) wake.acquire();
            music.play();
            music.setDucked(true);
            ensureForeground();
            publish();
            return;
        }
        startPlayback();
    }

    private void startPlayback() {
        int gen = ++generation;
        playing = true;
        paused = false;
        focusPaused = false;
        status = "";
        requestFocus();
        if (!wake.isHeld()) wake.acquire();
        music.play();
        music.setDucked(true);
        startForegroundService(new Intent(this, Playback.class).setAction(ACTION_TOGGLE));
        ensureForeground();
        publish();
        worker.execute(() -> loop(gen));
    }

    void pause() {
        if (!playing || paused) return;
        paused = true;
        pausedAt = System.currentTimeMillis();
        synchronized (pauseLock) {
            if (track != null) track.pause();
        }
        music.setDucked(false);
        music.pause();
        abandonFocus();
        if (wake.isHeld()) wake.release();
        saveResume();
        ensureForeground();
        publish();
    }

    void toggle() {
        if (playing && !paused) pause(); else play();
    }

    void stopPlayback() {
        generation++;
        synchronized (pauseLock) { pauseLock.notifyAll(); }
        playing = false;
        paused = false;
        status = "";
        releaseTrack();
        music.stop();
        abandonFocus();
        if (wake.isHeld()) wake.release();
        saveResume();
        stopForeground(STOP_FOREGROUND_REMOVE);
        session.setActive(false);
        stopSelf();
        publish();
    }

    /** Clears the current book after it is deleted from the library. */
    void closeBook() {
        generation++;
        synchronized (pauseLock) { pauseLock.notifyAll(); }
        playing = false;
        paused = false;
        book = null;
        chapters = Collections.emptyList();
        chapter = null;
        chapterIndex = -1;
        passages = Collections.emptyList();
        view = null;
        passageIndex = 0;
        sentenceIndex = 0;
        sentenceOffsetMs = 0;
        status = "";
        releaseTrack();
        music.stop();
        abandonFocus();
        if (wake.isHeld()) wake.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        if (session != null) session.setActive(false);
        prefs.put("lastBook", "");
        stopSelf();
        publish();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_NEXT.equals(action)) nextSentence();
        else if (ACTION_PREVIOUS.equals(action)) previousSentence();
        else if (ACTION_STOP.equals(action)) stopPlayback();
        else if (ACTION_TOGGLE.equals(action)) play();
        else if (ACTION_FORWARD.equals(action)) skipSeconds(30);
        else if (ACTION_BACK.equals(action)) skipSeconds(-10);
        else if (!playing) stopSelf();
        return START_NOT_STICKY;
    }

    private void loop(int gen) {
        try {
            while (gen == generation && book != null) {
                if (passages.isEmpty()) throw new IOException("This chapter has no text.");
                if (passageIndex >= passages.size()) {
                    if (!advanceChapter(gen)) break;
                    continue;
                }
                waitUnlessPaused(gen);
                String translation = translateForPlayback(passageIndex, gen);
                Reading.View current = Reading.build(passages.get(passageIndex), translation, mode);
                view = current;
                if (!status.isEmpty()) { status = ""; publish(); }
                if (current.sentences.isEmpty()) {
                    if (!advancePassage(gen)) break;
                    continue;
                }
                if (sentenceIndex >= current.sentences.size()) {
                    if (!advancePassage(gen)) break;
                    continue;
                }
                long translationRevision = translation != null && !Reading.ORIGINAL.equals(mode)
                        ? revisionOf(passageIndex) : 0;
                long pronunciationRevision = library.pronunciationRevision(book.id);
                if (voiceList.isEmpty()) throw new IOException("Install a narration model in Settings to listen.");
                Engine currentEngine = ensureEngine();
                int startSentence = sentenceIndex;
                int count = current.sentences.size();
                final int pass = passageIndex;
                Future<AudioStore.Segment> pending = synth.submit(() -> audio.segment(book, chapter, pass,
                        startSentence, current.sentences.get(startSentence).text, translationRevision,
                        pronunciationRevision, voiceId, currentEngine, () -> gen != generation));
                for (int s = startSentence; s < count && gen == generation; s++) {
                    waitUnlessPaused(gen);
                    AudioStore.Segment segment;
                    try {
                        segment = pending.get();
                    } catch (java.util.concurrent.ExecutionException e) {
                        Throwable cause = e.getCause();
                        if (cause instanceof CancellationException) throw (CancellationException) cause;
                        if (cause instanceof Exception) throw (Exception) cause;
                        throw new IOException("Could not prepare narration.", cause);
                    }
                    if (gen != generation) break;
                    if (s + 1 < count) {
                        final int next = s + 1;
                        pending = synth.submit(() -> audio.segment(book, chapter, pass, next,
                                current.sentences.get(next).text, translationRevision, pronunciationRevision,
                                voiceId, currentEngine, () -> gen != generation));
                    }
                    sentenceIndex = s;
                    publish();
                    long startOffset = s == startSentence ? sentenceOffsetMs : 0;
                    playSegment(segment, startOffset, gen);
                    if (gen != generation) break;
                    sentenceOffsetMs = 0;
                    sentenceIndex = s + 1;
                    saveResume();
                    if (s + 1 < count && gen == generation) {
                        try {
                            Thread.sleep(140);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                }
                if (gen != generation) break;
                if (sleepAtChapterEnd && passageIndex + 1 >= passages.size()) {
                    sleepAtChapterEnd = false;
                    sleepDeadline = 0;
                    ui.post(() -> {
                        pause();
                        status = "Sleep timer stopped at the end of the chapter.";
                        publish();
                    });
                    return;
                }
                if (!advancePassage(gen)) break;
            }
        } catch (CancellationException ignored) {
            // A seek, stop or new passage cancelled this loop.
        } catch (Exception e) {
            if (gen == generation) error(e);
        } finally {
            if (gen == generation) {
                playing = false;
                paused = false;
                music.setDucked(false);
                music.pause();
                abandonFocus();
                if (wake.isHeld()) wake.release();
                stopForeground(STOP_FOREGROUND_REMOVE);
                session.setActive(false);
                stopSelf();
                publish();
            }
        }
    }

    private void waitUnlessPaused(int gen) {
        synchronized (pauseLock) {
            while (paused && gen == generation) {
                try {
                    pauseLock.wait(250);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new CancellationException();
                }
            }
        }
    }

    private boolean advancePassage(int gen) throws IOException {
        if (passageIndex + 1 < passages.size()) {
            passageIndex++;
            sentenceIndex = 0;
            sentenceOffsetMs = 0;
            positionInPassageMs = 0;
            view = buildView(passageIndex, false);
            saveResume();
            publish();
            return true;
        }
        return advanceChapter(gen);
    }

    private boolean advanceChapter(int gen) throws IOException {
        if (sleepAtChapterEnd) {
            sleepAtChapterEnd = false;
            sleepDeadline = 0;
            ui.post(() -> {
                pause();
                status = "Sleep timer stopped at the end of the chapter.";
                publish();
            });
            return false;
        }
        if (chapterIndex + 1 < chapters.size()) {
            chapterIndex++;
            loadChapter(chapters.get(chapterIndex), 0, 0, 0);
            publish();
            return true;
        }
        ChapterRow next = Importer.addNextChapter(library, book);
        if (next != null) {
            chapters = library.chapters(book.id);
            chapterIndex = chapters.size() - 1;
            loadChapter(next, 0, 0, 0);
            publish();
            return true;
        }
        status = "Finished";
        return false;
    }

    private long revisionOf(int passage) {
        Translation translation = translator.state(book, chapter, passage);
        return translation == null ? 0 : translation.revision;
    }

    private Engine ensureEngine() throws IOException {
        String chosen = voiceId;
        if (chosen.isEmpty() && !voiceList.isEmpty()) chosen = voiceList.get(0).id;
        if (chosen.isEmpty()) throw new IOException("Install a narration model in Settings to listen.");
        voiceId = chosen;
        if (engine != null && chosen.equals(engineVoice) && models.isOpen(engine)) return engine;
        if (engine != null) {
            engine.close();
            engine = null;
        }
        engine = models.open(chosen);
        engineVoice = chosen;
        return engine;
    }

    private void playSegment(AudioStore.Segment segment, long startOffsetMs, int gen) throws IOException {
        Wav.Info info = Wav.read(segment.file);
        int sampleRate = info.sampleRate;
        short[] samples = info.samples;
        int start = (int) Math.max(0, Math.min(samples.length, startOffsetMs * sampleRate / 1000));
        int frames = samples.length - start;
        if (frames <= 0) return;
        AudioTrack created = new AudioTrack.Builder().setAudioAttributes(audioAttributes)
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(frames * 2).build();
        try {
            if (created.write(samples, start, frames, AudioTrack.WRITE_BLOCKING) != frames)
                throw new IOException("Could not write audio.");
            float currentSpeed = speed;
            created.setPlaybackParams(new PlaybackParams().setSpeed(currentSpeed));
            synchronized (pauseLock) {
                track = created;
                if (!paused) created.play();
            }
            long lastSave = System.currentTimeMillis();
            while (gen == generation) {
                if (paused) waitUnlessPaused(gen);
                if (gen != generation) break;
                int head = created.getPlaybackHeadPosition();
                if (head >= frames) break;
                sentenceOffsetMs = startOffsetMs + (long) head * 1000 / sampleRate;
                positionInPassageMs = positionBeforeSentence() + sentenceOffsetMs;
                if (System.currentTimeMillis() - lastSave > 3000) {
                    lastSave = System.currentTimeMillis();
                    saveResume();
                    publish();
                }
                try {
                    Thread.sleep(40);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        } finally {
            synchronized (pauseLock) {
                if (track == created) track = null;
            }
            try {
                created.stop();
            } catch (IllegalStateException ignored) {
                // Already stopped.
            }
            created.release();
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

    private void releaseTrack() {
        synchronized (pauseLock) {
            if (track != null) {
                try {
                    track.pause();
                    track.flush();
                } catch (IllegalStateException ignored) {
                    // Already released.
                }
                track.release();
                track = null;
            }
        }
    }

    private void requestFocus() {
        if (getSystemService(AudioManager.class).requestAudioFocus(focus)
                != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            status = "Audio is busy. Try again in a moment.";
        }
    }

    private void abandonFocus() {
        getSystemService(AudioManager.class).abandonAudioFocusRequest(focus);
    }

    private void error(Exception e) {
        playing = false;
        paused = false;
        releaseTrack();
        music.setDucked(false);
        music.pause();
        abandonFocus();
        if (wake.isHeld()) wake.release();
        status = e.getMessage() == null || e.getMessage().isEmpty()
                ? "Narration stopped because of an unexpected error." : e.getMessage();
        if (!(e instanceof IOException)) android.util.Log.e("ReadIt", e.getClass().getSimpleName(), e);
        stopForeground(STOP_FOREGROUND_REMOVE);
        if (session != null) session.setActive(false);
        publish();
    }

    // ----------------------------------------------------------------------- moving

    String currentTranslation() {
        if (book == null || chapter == null) return null;
        return translator.existing(book, chapter, passageIndex);
    }

    String currentOriginal() {
        return passageIndex >= 0 && passageIndex < passages.size() ? passages.get(passageIndex) : "";
    }

    void retranslateCurrent() {
        if (book == null || chapter == null) return;
        worker.execute(() -> {
            status = "Retranslating…";
            publish();
            try {
                translator.retranslate(book, chapter, passageIndex, () -> false);
                audio.invalidate(chapter.id, passageIndex);
                view = buildView(passageIndex, false);
                status = "";
                if (playing) restart(true); else publish();
            } catch (Exception e) {
                error(e);
            }
        });
    }

    void editCurrentTranslation(String text) {
        if (book == null || chapter == null) return;
        translator.edit(book, chapter, passageIndex, text);
        audio.invalidate(chapter.id, passageIndex);
        try {
            view = buildView(passageIndex, false);
        } catch (IOException ignored) {
            // Keep the old view if the text cannot be read.
        }
        if (playing) restart(true); else publish();
    }

    void regenerateCurrentAudio() {
        if (chapter == null) return;
        audio.invalidate(chapter.id, passageIndex);
        if (playing) restart(true); else {
            status = "Audio cleared for this passage. Press play to regenerate.";
            publish();
        }
    }

    private void restart(boolean auto) {
        boolean wasPlaying = playing;
        generation++;
        synchronized (pauseLock) { pauseLock.notifyAll(); }
        releaseTrack();
        playing = false;
        paused = false;
        if (auto && wasPlaying && !paused) startPlayback();
        else {
            try {
                if (chapter != null) view = buildView(passageIndex, false);
            } catch (IOException ignored) {
                // Keep the previous view.
            }
            publish();
        }
    }

    void seekTo(int passage, int sentence, long offsetMs) {
        if (book == null || chapter == null || passages.isEmpty()) return;
        passageIndex = Math.max(0, Math.min(passage, passages.size() - 1));
        sentenceIndex = Math.max(0, sentence);
        sentenceOffsetMs = Math.max(0, offsetMs);
        saveResume();
        restart(true);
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
        if (book == null) return;
        if (chapterIndex + 1 < chapters.size()) {
            openChapter(chapters.get(chapterIndex + 1).id, 0, 0, 0);
        } else {
            worker.execute(() -> {
                try {
                    ChapterRow next = Importer.addNextChapter(library, book);
                    if (next == null) {
                        status = "This is the last chapter.";
                        publish();
                        return;
                    }
                    chapters = library.chapters(book.id);
                    chapterIndex = chapters.size() - 1;
                    openChapter(next.id, 0, 0, 0);
                } catch (Exception e) {
                    error(e);
                }
            });
        }
    }

    void previousChapter() {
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
        library.setResume(currentBook.id, currentChapter.id, passageIndex, sentenceIndex, sentenceOffsetMs);
    }

    // ---------------------------------------------------------------------- settings

    void setVoice(String id) {
        if (id == null || id.equals(voiceId)) return;
        voiceId = id;
        prefs.put("voice", id);
        if (book != null) {
            JSONObject settings = library.settings(book);
            try {
                settings.put("voiceId", id);
            } catch (JSONException ignored) {
                // Keys are strings.
            }
            library.saveSettings(book, settings);
        }
        if (playing) restart(true);
        else publish();
    }

    void setMode(String value) {
        String chosen = Reading.mode(value);
        if (chosen.equals(mode)) return;
        mode = chosen;
        status = "";
        prefs.put("mode", chosen);
        if (book != null) {
            JSONObject settings = library.settings(book);
            try {
                settings.put("mode", chosen);
            } catch (JSONException ignored) {
                // Keys are strings.
            }
            library.saveSettings(book, settings);
        }
        if (playing) restart(true);
        else {
            try {
                view = buildView(passageIndex, false);
            } catch (IOException ignored) {
                // No text change.
            }
            publish();
        }
    }

    void setSpeed(float value) {
        speed = Math.max(0.5f, Math.min(2.5f, value));
        prefs.put("speed", speed);
        if (book != null) {
            JSONObject settings = library.settings(book);
            try {
                settings.put("speed", (double) speed);
            } catch (JSONException ignored) {
                // Numeric value.
            }
            library.saveSettings(book, settings);
        }
        synchronized (pauseLock) {
            if (track != null && !paused) {
                try {
                    track.setPlaybackParams(new PlaybackParams().setSpeed(speed));
                } catch (RuntimeException ignored) {
                    // Some devices reject an immediate speed change; next sentence uses the new value.
                }
            }
        }
        publish();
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
                status = "Sleep timer finished.";
                publish();
            } else {
                ui.postDelayed(this, Math.min(60_000L, Math.max(1000L, remaining)));
            }
        }
    };

    int sleepMinutes() { return sleepMinutes; }
    boolean sleepAtChapterEnd() { return sleepAtChapterEnd; }

    void setMusic(List<String> uris, boolean loop, float volume) {
        music.setPlaylist(uris);
        music.setLoop(loop);
        music.setVolume(volume);
        if (book != null) {
            JSONObject settings = library.settings(book);
            try {
                JSONArray array = new JSONArray();
                for (String uri : uris) array.put(uri);
                settings.put("music", array);
                settings.put("musicLoop", loop);
                settings.put("musicVolume", (double) volume);
            } catch (JSONException ignored) {
                // Values are primitive.
            }
            library.saveSettings(book, settings);
        }
        if (playing) {
            music.play();
            music.setDucked(!paused);
        }
    }

    // -------------------------------------------------------------------- media/UI

    void refreshVoices() {
        worker.execute(() -> {
            refreshVoiceList();
            publish();
        });
    }

    private void refreshVoiceList() {
        List<Voice> voices = models.voices();
        voiceList = voices;
        if (voiceId.isEmpty() && !voices.isEmpty()) voiceId = voices.get(0).id;
        boolean known = false;
        for (Voice voice : voices) if (voice.id.equals(voiceId)) known = true;
        if (!known && !voices.isEmpty()) voiceId = voices.get(0).id;
    }

    String voiceName(String id) {
        for (Voice voice : voiceList) if (voice.id.equals(id)) return voice.name;
        return "No narrator";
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

    private void ensureForeground() {
        Notification notification = notification();
        startForeground(NOTIFICATION, notification);
        session.setActive(true);
    }

    private Notification notification() {
        String title = book == null ? "ReadIt" : book.title;
        String text = chapter == null ? voiceName(voiceId) : chapter.title + " · " + voiceName(voiceId);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1, 2))
                .setContentIntent(PendingIntent.getActivity(this, 0,
                        new Intent(this, Reader.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                        PendingIntent.FLAG_IMMUTABLE))
                .setOngoing(playing);
        builder.addAction(action(android.R.drawable.ic_media_previous, "Previous", ACTION_PREVIOUS, 1));
        builder.addAction(action(paused ? android.R.drawable.ic_media_play : android.R.drawable.ic_media_pause,
                paused ? "Play" : "Pause", ACTION_TOGGLE, 2));
        builder.addAction(action(android.R.drawable.ic_media_next, "Next", ACTION_NEXT, 3));
        return builder.build();
    }

    private Notification.Action action(int icon, String title, String action, int code) {
        PendingIntent pending = PendingIntent.getService(this, code,
                new Intent(this, Playback.class).setAction(action), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, icon),
                title, pending).build();
    }

    private void updateSession() {
        if (book == null) return;
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, book.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, voiceName(voiceId))
                .putString(MediaMetadata.METADATA_KEY_ALBUM, chapter == null ? "" : chapter.title).build());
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
        listener = null;
        generation++;
        playing = false;
        paused = false;
        synchronized (pauseLock) { pauseLock.notifyAll(); }
        releaseTrack();
        music.close();
        abandonFocus();
        if (wake.isHeld()) wake.release();
        try {
            unregisterReceiver(unplugged);
        } catch (IllegalArgumentException ignored) {
            // Not registered.
        }
        session.release();
        worker.execute(() -> {
            if (engine != null) engine.close();
        });
        worker.shutdown();
        synth.shutdownNow();
        super.onDestroy();
    }
}
