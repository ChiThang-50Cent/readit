package vn.readit;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Download levels, queue helpers, cost estimates and the actual chapter pipeline. */
final class Downloads {
    static final String ORIGINAL = "original";
    static final String TRANSLATED = "translated";
    static final String AUDIOBOOK = "audiobook";
    static final String WHOLE = "whole";
    private static final int JOB_ID = 4202;

    private Downloads() {}

    static long start(android.content.Context context, Library library, long bookId, String level, String scope,
                      boolean wifiOnly, boolean charging) {
        long id = library.enqueueJob(bookId, level, scope, wifiOnly, charging);
        schedule(context, library);
        return id;
    }

    static void pause(android.content.Context context, Library library, long jobId) {
        Library.JobRow job = library.job(jobId);
        library.updateJob(jobId, "paused", job == null ? 0 : job.progress, job == null ? 0 : job.total, "Paused");
        cancel(context);
    }

    static void resume(android.content.Context context, Library library, long jobId) {
        Library.JobRow job = library.job(jobId);
        if (job == null) return;
        library.updateJob(jobId, "queued", job.progress, job.total, "Waiting");
        schedule(context, library);
    }

    static void cancel(android.content.Context context, Library library, long jobId) {
        cancel(context);
        library.deleteJob(jobId);
        schedule(context, library);
    }

    static void schedule(android.content.Context context, Library library) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        Library.JobRow next = nextQueued(library);
        if (next == null || scheduler == null) {
            cancel(context);
            return;
        }
        try {
        JobInfo.Builder builder = new JobInfo.Builder(JOB_ID,
                new android.content.ComponentName(context, SyncService.class))
                .setRequiredNetworkType(next.wifiOnly ? JobInfo.NETWORK_TYPE_UNMETERED : JobInfo.NETWORK_TYPE_ANY)
                .setRequiresCharging(next.chargingOnly)
                .setPersisted(true);
        scheduler.schedule(builder.build());
        } catch (RuntimeException e) {
            throw e;
        }
    }

    private static void cancel(android.content.Context context) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler != null) scheduler.cancel(JOB_ID);
    }

    static Library.JobRow nextQueued(Library library) {
        List<Library.JobRow> jobs = new ArrayList<>(library.jobs());
        java.util.Collections.reverse(jobs);
        for (Library.JobRow job : jobs) if (job.state.equals("queued")) return job;
        return null;
    }

    static double estimate(Translator translator, Library library, Library.BookRow book, String level, String scope) {
        if (ORIGINAL.equals(level)) return 0;
        try {
            List<Library.ChapterRow> targets = targetChapters(library, book, scope);
            double total = 0;
            for (Library.ChapterRow chapter : targets) total += translator.estimateChapter(chapter);
            return total;
        } catch (IOException e) {
            return 0;
        }
    }

    static int targetCount(Library library, Library.BookRow book, String scope) {
        List<Library.ChapterRow> chapters = library.chapters(book.id);
        if (WHOLE.equals(scope)) return Math.max(1, chapters.size());
        try {
            return Math.max(1, Integer.parseInt(scope.substring(scope.indexOf(':') + 1)));
        } catch (RuntimeException e) {
            return 1;
        }
    }

    static List<Library.ChapterRow> targetChapters(Library library, Library.BookRow book, String scope) {
        List<Library.ChapterRow> chapters = library.chapters(book.id);
        if (chapters.isEmpty()) return chapters;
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
        if (WHOLE.equals(scope)) return "Whole volume";
        int count = targetCountValue(scope);
        return "Next " + count + (count == 1 ? " chapter" : " chapters");
    }

    private static int targetCountValue(String scope) {
        try {
            return Integer.parseInt(scope.substring(scope.indexOf(':') + 1));
        } catch (RuntimeException e) {
            return 1;
        }
    }

    static String levelLabel(String level) {
        if (TRANSLATED.equals(level)) return "Translated";
        if (AUDIOBOOK.equals(level)) return "Audiobook";
        return "Original";
    }

    // ---------------------------------------------------------------- job executor

    static void process(android.content.Context context, Library library, Translator translator, ModelStore models,
                        AudioStore audio, Gemini gemini, Library.JobRow job, JobParameters parameters,
                        BooleanSupplier stopped) throws Exception {
        Library.BookRow book = library.book(job.bookId);
        if (book == null) throw new IOException("The book was deleted.");
        List<Library.ChapterRow> chapters = library.chapters(book.id);
        if (chapters.isEmpty()) throw new IOException("This book has no chapters.");
        int wanted = targetCount(library, book, job.scope);
        if (!WHOLE.equals(job.scope)) {
            for (int guard = 0; guard < 200; guard++) {
                List<Library.ChapterRow> sofar = targetChapters(library, book, job.scope);
                if (sofar.size() >= wanted) break;
                if (library.settings(book).optString("nextUrl", "").isEmpty()) break;
                if (stopped.getAsBoolean()) throw new java.util.concurrent.CancellationException();
                if (Importer.addNextChapter(library, book) == null) break;
            }
            chapters = library.chapters(book.id);
        }
        List<Library.ChapterRow> targets = targetChapters(library, book, job.scope);
        if (targets.isEmpty()) throw new IOException("There is nothing to download.");
        boolean audiobook = AUDIOBOOK.equals(job.level);
        boolean translated = TRANSLATED.equals(job.level) || audiobook;
        if (translated && !gemini.configured())
            throw new IOException("Add a Gemini API key in Settings before downloading translations.");
        Engine engine = null;
        String voiceId = null;
        if (audiobook) {
            org.json.JSONObject settings = library.settings(book);
            voiceId = settings.optString("voiceId", "");
            if (voiceId.isEmpty()) voiceId = context.getSharedPreferences("reader", 0).getString("voice", "");
            List<Voice> voices = models.voices();
            if (voiceId.isEmpty() && !voices.isEmpty()) voiceId = voices.get(0).id;
            if (voiceId.isEmpty()) throw new IOException("Install a narration model in Settings first.");
            engine = models.open(voiceId);
        }
        List<Integer> totals = new ArrayList<>();
        int total = 0;
        for (Library.ChapterRow chapter : targets) {
            int count = ORIGINAL.equals(job.level) ? 1 : translator.passages(chapter).size();
            totals.add(count);
            total += count;
        }
        library.updateJob(job.id, "running", 0, total, "Starting…");
        int done = 0;
        for (int c = 0; c < targets.size(); c++) {
            Library.ChapterRow chapter = targets.get(c);
            library.updateJob(job.id, "running", done, total, chapter.title);
            if (ORIGINAL.equals(job.level)) {
                done++;
                continue;
            }
            List<String> passages = translator.passages(chapter);
            for (int p = 0; p < passages.size(); p++) {
                if (stopped.getAsBoolean())
                    throw new java.util.concurrent.CancellationException();
                String translation = translator.existing(book, chapter, p);
                if (translation == null)
                    translation = translator.translate(book, chapter, p, stopped);
                if (audiobook) {
                    long translationRevision = revision(translator, book, chapter, p);
                    long pronunciationRevision = library.pronunciationRevision(book.id);
                    Reading.View view = Reading.build(passages.get(p), translation, Reading.VIETNAMESE);
                    for (int s = 0; s < view.sentences.size(); s++) {
                        if (stopped.getAsBoolean())
                            throw new java.util.concurrent.CancellationException();
                        audio.segment(book, chapter, p, s, view.sentences.get(s).text, translationRevision,
                                pronunciationRevision, voiceId, engine, stopped);
                    }
                }
                done++;
                library.updateJob(job.id, "running", done, total, chapter.title + " · passage " + (p + 1));
            }
        }
        library.updateJob(job.id, "done", total, total, "Complete");
    }

    private static long revision(Translator translator, Library.BookRow book, Library.ChapterRow chapter, int passage) {
        Library.Translation translation = translator.state(book, chapter, passage);
        return translation == null ? 0 : translation.revision;
    }

}
