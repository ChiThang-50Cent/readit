package vn.readit;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.Context;

import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Runs queued download jobs with the constraints that were attached when they were scheduled. */
public final class SyncService extends JobService {
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile boolean stopped;
    private volatile long currentJob;

    @Override public boolean onStartJob(JobParameters params) {
        if (!running.compareAndSet(false, true)) return true;
        stopped = false;
        Thread thread = new Thread(() -> {
            try {
                Library library = Core.get(this).library;
                while (!stopped) {
                    Library.JobRow job = Downloads.nextQueued(library);
                    if (job == null) break;
                    currentJob = job.id;
                    try {
                        library.updateJob(job.id, "running", 0, 0, "Preparing…");
                        Core core = Core.get(this);
                        Downloads.process(this, core.library, core.translator, core.models, core.audio,
                                core.gemini, job, params, () -> stopped);
                    } catch (CancellationException e) {
                        library.updateJob(job.id, "paused", progress(library, job.id), total(library, job.id),
                                "Paused");
                    } catch (Exception e) {
                        library.updateJob(job.id, "failed", progress(library, job.id), total(library, job.id),
                                e.getMessage() == null ? "Download failed." : e.getMessage());
                    } finally {
                        currentJob = 0;
                    }
                }
                Downloads.schedule(this, Core.get(this).library);
            } finally {
                running.set(false);
                jobFinished(params, false);
            }
        }, "readit-download");
        thread.start();
        return true;
    }

    private static int progress(Library library, long id) {
        Library.JobRow job = library.job(id);
        return job == null ? 0 : job.progress;
    }

    private static int total(Library library, long id) {
        Library.JobRow job = library.job(id);
        return job == null ? 0 : job.total;
    }

    @Override public boolean onStopJob(JobParameters params) {
        stopped = true;
        Library library = Core.get(this).library;
        if (currentJob != 0) {
            Library.JobRow job = library.job(currentJob);
            if (job != null && job.state.equals("running"))
                library.updateJob(currentJob, "paused", job.progress, job.total, "Paused");
        }
        return false;
    }
}
