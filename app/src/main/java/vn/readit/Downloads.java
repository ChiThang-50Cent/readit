package vn.readit;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Download levels, queue helpers, cost estimates and the actual chapter pipeline. */
final class Downloads {
    static final String ORIGINAL = "original";
    static final String TRANSLATED = "translated";
    static final String AUDIOBOOK = "audiobook";
    static final String WHOLE = "whole";
    private static final int JOB_ID = 4202;
    private static final long RETRY_LATER_MS = 60_000;
    private static final java.util.concurrent.ExecutorService SCHEDULER =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    static final String JOB_EXTRA = "downloadId";
    // Stored as job details, so a language change also applies to saved jobs. See detailText.
    static final String PREPARING = "#preparing", STARTING = "#starting", WAIT_RESUME = "#wait-resume",
            WAIT_NETWORK = "#wait-network", WAIT_COOL = "#wait-cool", WAIT_LISTENING = "#wait-listening";
    private static final String PAUSED = "#paused", QUEUED = "#queued", DONE = "#done", PASSAGE = "#passage:";

    private Downloads() {}

    static long start(android.content.Context context, Library library, long bookId, String level, String scope,
                      boolean wifiOnly, boolean charging) {
        long id = library.enqueueJob(bookId, level, scope, wifiOnly, charging);
        schedule(context, library);
        return id;
    }

    static synchronized void pause(android.content.Context context, Library library, long jobId) {
        Library.JobRow job = library.job(jobId);
        library.updateJob(jobId, "paused", job == null ? 0 : job.progress, job == null ? 0 : job.total, PAUSED);
        cancel(context, jobId);
    }

    static synchronized void resume(android.content.Context context, Library library, long jobId) {
        Library.JobRow job = library.job(jobId);
        if (job == null) return;
        library.updateJob(jobId, "queued", job.progress, job.total, QUEUED);
        schedule(context, library);
    }

    static synchronized void cancel(android.content.Context context, Library library, long jobId) {
        cancel(context, jobId);
        library.deleteJob(jobId);
        schedule(context, library);
    }

    static void schedule(android.content.Context context, Library library) {
        android.content.Context app = context.getApplicationContext();
        SCHEDULER.execute(() -> scheduleNow(app, library));
    }

    /**
     * Checks a download again in a minute after it had to wait for the phone to cool or narration to
     * end. JobScheduler's own retry doubles its delay each time, long after the reason has passed.
     * Call before jobFinished: scheduling the same id replaces the running job, so a persisted job
     * always exists.
     */
    static void retryLater(android.content.Context context, Library library, long jobId) {
        android.content.Context app = context.getApplicationContext();
        JobScheduler scheduler = app.getSystemService(JobScheduler.class);
        Library.JobRow job = library.job(jobId);
        if (scheduler == null || job == null) return;
        JobInfo info = jobInfo(app, library, job).setMinimumLatency(RETRY_LATER_MS).build();
        synchronized (Downloads.class) {
            Library.JobRow current = library.job(jobId);
            if (current != null && current.state.equals("queued")) scheduler.schedule(info);
        }
    }

    /**
     * Called after JobScheduler stopped a job for reaching its execution timeout. The DB row is
     * requeued and a fresh job is scheduled so it does not inherit the previous backoff delay.
     */
    static void requeueAfterStop(android.content.Context context, Library library, long jobId) {
        android.content.Context app = context.getApplicationContext();
        SCHEDULER.execute(() -> {
            JobScheduler scheduler = app.getSystemService(JobScheduler.class);
            if (scheduler != null) scheduler.cancel(schedulerId(jobId));
            boolean shouldSchedule = false;
            synchronized (Downloads.class) {
                Library.JobRow job = library.job(jobId);
                if (job == null) return;
                if (job.state.equals("running")) {
                    library.updateJob(jobId, "queued", job.progress, job.total, WAIT_RESUME);
                    shouldSchedule = true;
                } else if (job.state.equals("queued")) {
                    shouldSchedule = true;
                }
            }
            if (shouldSchedule) scheduleNow(app, library);
        });
    }

    private static void scheduleNow(android.content.Context app, Library library) {
        JobScheduler scheduler = app.getSystemService(JobScheduler.class);
        if (scheduler == null) return;
        for (Library.JobRow job : library.jobs()) {
            if (!job.state.equals("queued")) continue;
            int id = schedulerId(job.id);
            if (scheduler.getPendingJob(id) != null) continue;
            JobInfo info = jobInfo(app, library, job).build();
            synchronized (Downloads.class) {
                Library.JobRow current = library.job(job.id);
                if (current != null && current.state.equals("queued")
                        && scheduler.getPendingJob(id) == null)
                    scheduler.schedule(info);
            }
        }
    }

    private static JobInfo.Builder jobInfo(android.content.Context app, Library library, Library.JobRow job) {
        boolean network;
        try {
            network = needsNetwork(library, Core.get(app).translator, job);
        } catch (IOException e) {
            // Let the worker report the actual error.
            network = false;
        }
        android.os.PersistableBundle extras = new android.os.PersistableBundle();
        extras.putLong(JOB_EXTRA, job.id);
        return new JobInfo.Builder(schedulerId(job.id),
                new android.content.ComponentName(app, SyncService.class))
                .setRequiredNetworkType(network
                        ? (job.wifiOnly ? JobInfo.NETWORK_TYPE_UNMETERED : JobInfo.NETWORK_TYPE_ANY)
                        : JobInfo.NETWORK_TYPE_NONE)
                .setRequiresCharging(job.chargingOnly)
                .setBackoffCriteria(60000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .setExtras(extras)
                .setPersisted(true);
    }

    private static int schedulerId(long id) {
        return Math.toIntExact(JOB_ID + id);
    }

    private static void cancel(android.content.Context context, long id) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler != null) scheduler.cancel(schedulerId(id));
    }

    private static boolean needsNetwork(Library library, Translator translator, Library.JobRow job)
            throws IOException {
        Library.BookRow book = library.book(job.bookId);
        if (book == null) return false;
        List<Library.ChapterRow> targets = targetChapters(library, book, job.scope);
        org.json.JSONObject settings = library.settings(book);
        if (!WHOLE.equals(job.scope) && targets.size() < targetCount(library, book, job.scope)
                && Book.allowedNextUrl(book.source, library.nextUrl(book.id))) return true;
        if (ORIGINAL.equals(job.level) || targets.isEmpty()) return false;
        List<String> first = translator.passages(targets.get(0));
        if (Language.same(Language.source(settings, first.isEmpty() ? "" : first.get(0)),
                Language.target(settings))) return false;
        for (Library.ChapterRow chapter : targets) {
            List<String> passages = translator.passages(chapter);
            for (int p = 0; p < passages.size(); p++)
                if (translator.existing(book, chapter, p) == null) return true;
        }
        return false;
    }

    static boolean networkAllowed(android.content.Context context, Library.JobRow job) {
        android.net.ConnectivityManager manager = context.getSystemService(android.net.ConnectivityManager.class);
        if (manager == null) return false;
        android.net.Network network = manager.getActiveNetwork();
        android.net.NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
        return capabilities != null
                && capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                && (!job.wifiOnly || capabilities.hasCapability(
                        android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED));
    }

    static final class NetworkDeferred extends Exception {}

    static double estimate(Translator translator, Library library, Library.BookRow book, String level, String scope) {
        if (ORIGINAL.equals(level)) return 0;
        try {
            List<Library.ChapterRow> targets = targetChapters(library, book, scope);
            if (targets.isEmpty()) return 0;
            org.json.JSONObject settings = library.settings(book);
            List<String> passages = translator.passages(targets.get(0));
            String sample = passages.isEmpty() ? "" : passages.get(0);
            if (Language.same(Language.source(settings, sample), Language.target(settings))) return 0;
            double total = 0;
            for (Library.ChapterRow chapter : targets) total += translator.estimateChapter(chapter);
            return total;
        } catch (IOException e) {
            return 0;
        }
    }

    /** Scope prefix for a single chapter, e.g. {@code chapter:42}. */
    static final String CHAPTER = "chapter:";

    static String chapterScope(long chapterId) {
        return CHAPTER + chapterId;
    }

    static int targetCount(Library library, Library.BookRow book, String scope) {
        List<Library.ChapterRow> chapters = library.chapters(book.id);
        if (WHOLE.equals(scope)) return Math.max(1, chapters.size());
        if (scope.startsWith(CHAPTER)) return 1;
        try {
            return Math.max(1, Integer.parseInt(scope.substring(scope.indexOf(':') + 1)));
        } catch (RuntimeException e) {
            return 1;
        }
    }

    static List<Library.ChapterRow> targetChapters(Library library, Library.BookRow book, String scope) {
        List<Library.ChapterRow> chapters = library.chapters(book.id);
        if (chapters.isEmpty()) return chapters;
        if (scope.startsWith(CHAPTER)) {
            for (Library.ChapterRow chapter : chapters)
                if (scope.equals(chapterScope(chapter.id))) return Collections.singletonList(chapter);
            return Collections.emptyList();
        }
        int start = 0;
        Library.ResumeRow resume = library.resume(book.id);
        if (resume != null) for (int i = 0; i < chapters.size(); i++)
            if (chapters.get(i).id == resume.chapterId) { start = i; break; }
        if (WHOLE.equals(scope)) return chapters;
        int count = targetCount(library, book, scope);
        int end = Math.min(chapters.size(), start + count);
        return chapters.subList(start, end);
    }

    static String scopeLabel(String scope) {
        if (WHOLE.equals(scope)) return Strings.tr(R.string.scope_whole);
        if (scope.startsWith(CHAPTER)) return Strings.trCount(R.plurals.chapters, 1);
        int count = targetCountValue(scope);
        return count == 1 ? Strings.tr(R.string.scope_current) : Strings.trCount(R.plurals.scope_next, count);
    }

    /** Display text of a stored job detail: a code, a chapter title, or text saved by version 1.2. */
    static String detailText(String detail) {
        String value = detail == null ? "" : detail.trim();
        if (ErrorCodes.isKnown(value)) return ErrorCodes.message(value);
        if (value.startsWith(PASSAGE)) {
            int end = value.indexOf(':', PASSAGE.length());
            return Strings.tr(R.string.job_passage, value.substring(end + 1),
                    Integer.parseInt(value.substring(PASSAGE.length(), end)));
        }
        switch (value) {
            case PREPARING: return Strings.tr(R.string.job_preparing);
            case STARTING: return Strings.tr(R.string.reader_starting);
            case WAIT_RESUME: return Strings.tr(R.string.job_wait_resume);
            case WAIT_NETWORK: return Strings.tr(R.string.job_wait_network);
            case WAIT_COOL: return Strings.tr(R.string.job_wait_cool);
            case WAIT_LISTENING: return Strings.tr(R.string.job_wait_listening);
            case PAUSED: return Strings.tr(R.string.job_paused);
            case QUEUED: return Strings.tr(R.string.job_queued);
            case DONE: return Strings.tr(R.string.job_done);
            default: return value;
        }
    }

    private static int targetCountValue(String scope) {
        try {
            return Integer.parseInt(scope.substring(scope.indexOf(':') + 1));
        } catch (RuntimeException e) {
            return 1;
        }
    }

    static String levelLabel(String level) {
        if (TRANSLATED.equals(level)) return Strings.tr(R.string.level_translated);
        if (AUDIOBOOK.equals(level)) return Strings.tr(R.string.level_audiobook);
        return Strings.tr(R.string.level_original);
    }

    // ---------------------------------------------------------------- job executor

    static void process(android.content.Context context, Library library, Translator translator, ModelStore models,
                        AudioStore audio, Gemini gemini, Library.JobRow job,
                        BooleanSupplier stopped) throws Exception {
        Library.BookRow book = library.book(job.bookId);
        if (book == null) throw new ErrorCodes.Failure(ErrorCodes.E302, ErrorCodes.message(ErrorCodes.E302));
        List<Library.ChapterRow> chapters = library.chapters(book.id);
        if (chapters.isEmpty()) throw new ErrorCodes.Failure(ErrorCodes.E302, ErrorCodes.message(ErrorCodes.E302));
        int wanted = targetCount(library, book, job.scope);
        if (!WHOLE.equals(job.scope)) {
            for (int guard = 0; guard < 200; guard++) {
                List<Library.ChapterRow> sofar = targetChapters(library, book, job.scope);
                if (sofar.size() >= wanted) break;
                // A stored next link is page-chosen data: only fetch HTTPS in the same site and
                // never a loopback/private/link-local target.
                if (!Book.allowedNextUrl(book.source, library.nextUrl(book.id))) break;
                if (stopped.getAsBoolean()) throw new java.util.concurrent.CancellationException();
                if (!networkAllowed(context, job)) throw new NetworkDeferred();
                if (Importer.addNextChapter(library, book) == null) break;
            }
        }
        List<Library.ChapterRow> targets = targetChapters(library, book, job.scope);
        if (targets.isEmpty())
            throw new ErrorCodes.Failure(ErrorCodes.E302, ErrorCodes.message(ErrorCodes.E302));
        boolean audiobook = AUDIOBOOK.equals(job.level);
        org.json.JSONObject settings = library.settings(book);
        String target = Language.target(settings);
        List<String> firstPassages = translator.passages(targets.get(0));
        String sample = firstPassages.isEmpty() ? "" : firstPassages.get(0);
        String source = Language.source(settings, sample);
        boolean sameLanguage = Language.same(source, target);
        Engine engine = null;
        String voiceId = null;
        String modelId = null;
        if (audiobook) {
            if (Language.VI.equals(target)) {
                voiceId = settings.optString("voiceId", "");
                if (voiceId.isEmpty()) voiceId = context.getSharedPreferences("reader", 0).getString("voice", "");
                List<Voice> voices = models.voices();
                if (voiceId.isEmpty() && !voices.isEmpty()) voiceId = voices.get(0).id;
                if (voiceId.isEmpty())
                    throw new ErrorCodes.Failure(ErrorCodes.E201, ErrorCodes.message(ErrorCodes.E201));
                ModelStore.Pack pack = models.enginePack(voiceId);
                modelId = pack.id + "@" + pack.version;
            } else {
                voiceId = Language.systemVoiceId(target);
                modelId = Language.systemModelId(target);
            }
        }
        try {
            int total = 0;
            for (Library.ChapterRow chapter : targets) {
                int count = ORIGINAL.equals(job.level) ? 1 : translator.passages(chapter).size();
                total += count;
            }
            updateRunning(library, job.id, 0, total, STARTING);
            int done = 0;
            for (int c = 0; c < targets.size(); c++) {
                Library.ChapterRow chapter = targets.get(c);
                if (stopped.getAsBoolean()) throw new java.util.concurrent.CancellationException();
                updateRunning(library, job.id, done, total, chapter.title);
                if (ORIGINAL.equals(job.level)) {
                    done++;
                    continue;
                }
                List<String> passages = translator.passages(chapter);
                for (int p = 0; p < passages.size(); p++) {
                    if (stopped.getAsBoolean())
                        throw new java.util.concurrent.CancellationException();
                    String translation = sameLanguage ? null : translator.existing(book, chapter, p);
                    if (translation == null && !sameLanguage) {
                        if (!networkAllowed(context, job)) throw new NetworkDeferred();
                        if (!gemini.configured())
                            throw new ErrorCodes.Failure(ErrorCodes.E102, ErrorCodes.message(ErrorCodes.E102));
                        translation = translator.translateWindow(book, chapter, p, stopped);
                    }
                    if (audiobook) {
                        long translationRevision = sameLanguage ? 0 : revision(translator, book, chapter, p);
                        Pronunciation pronunciation = Language.VI.equals(target) ? library.pronunciation(book.id) : null;
                        Reading.View view = Reading.build(passages.get(p), translation, Reading.VIETNAMESE);
                        boolean autoForeign = Language.VI.equals(target) && AutoForeignNames.supported(modelId)
                                && settings.optBoolean(AutoForeignNames.SETTING, false);
                        List<AutoForeignNames.Spoken> speech = AutoForeignNames.prepare(view, pronunciation,
                                autoForeign, name -> EnglishNamePhones.lookup(context, name));
                        for (int s = 0; s < view.sentences.size(); s++) {
                            if (stopped.getAsBoolean())
                                throw new java.util.concurrent.CancellationException();
                            String text = view.sentences.get(s).text;
                            AutoForeignNames.Spoken spoken = speech.get(s);
                            long pronunciationRevision = spoken.key(text);
                            if (audio.existing(book, chapter, p, s, text, translationRevision,
                                    pronunciationRevision, voiceId, modelId) != null) continue;
                            if (engine == null) engine = Language.VI.equals(target)
                                    ? models.openLeased(voiceId) : new SystemNarrator(context, target);
                            audio.segment(book, chapter, p, s, text, spoken, translationRevision,
                                    pronunciationRevision, voiceId, engine, stopped);
                        }
                    }
                    done++;
                    updateRunning(library, job.id, done, total, PASSAGE + (p + 1) + ":" + chapter.title);
                }
            }
            synchronized (Downloads.class) {
                Library.JobRow current = library.job(job.id);
                if (stopped.getAsBoolean() || current == null || !current.state.equals("running"))
                    throw new java.util.concurrent.CancellationException();
                library.updateJob(job.id, "done", total, total, DONE);
            }
        } finally {
            if (engine instanceof SystemNarrator) {
                engine.close();
            } else if (engine != null) {
                models.release(engine);
                models.closeIfIdle(engine);
            }
        }
    }

    private static synchronized void updateRunning(Library library, long id, int progress, int total, String detail) {
        Library.JobRow current = library.job(id);
        if (current == null || !current.state.equals("running"))
            throw new java.util.concurrent.CancellationException();
        library.updateJob(id, "running", progress, total, detail);
    }

    private static long revision(Translator translator, Library.BookRow book, Library.ChapterRow chapter, int passage) {
        Library.Translation translation = translator.state(book, chapter, passage);
        return translation == null ? 0 : translation.revision;
    }

}
