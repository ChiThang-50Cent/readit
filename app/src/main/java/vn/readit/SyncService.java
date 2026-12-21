package vn.readit;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.os.PowerManager;

import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Runs each download under its own scheduler constraints, one at a time. */
public final class SyncService extends JobService {
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private final ConcurrentHashMap<Integer, AtomicBoolean> stops = new ConcurrentHashMap<>();

    @Override public boolean onStartJob(JobParameters params) {
        AtomicBoolean stopped = new AtomicBoolean();
        stops.put(params.getJobId(), stopped);
        WORKER.execute(() -> runJob(params, stopped));
        return true;
    }

    private void runJob(JobParameters params, AtomicBoolean stopped) {
        Core core = Core.get(this);
        Library library = core.library;
        long id = params.getExtras().getLong(Downloads.JOB_EXTRA, 0);
        boolean retry = false;
        try {
            Library.JobRow job;
            synchronized (Downloads.class) {
                job = library.job(id);
                if (stopped.get() || job == null
                        || !(job.state.equals("queued") || job.state.equals("running"))) return;
                if (hot() || (core.narrating && Downloads.AUDIOBOOK.equals(job.level))) {
                    if (job.state.equals("running"))
                        library.updateJob(id, "queued", job.progress, job.total, "Đang chờ tiếp tục");
                    retry = true;
                    return;
                }
                library.updateJob(id, "running", job.progress, job.total, "Đang chuẩn bị…");
            }
            boolean audio = Downloads.AUDIOBOOK.equals(job.level);
            Downloads.process(this, library, core.translator, core.models, core.audio,
                    core.gemini, job, () -> stopped.get() || (audio && core.narrating) || hot());
        } catch (Downloads.NetworkDeferred e) {
            requeue(library, id, "Đang chờ kết nối mạng");
            retry = true;
        } catch (CancellationException e) {
            requeue(library, id, "Đang chờ tiếp tục");
            retry = true;
        } catch (Exception e) {
            synchronized (Downloads.class) {
                Library.JobRow job = library.job(id);
                if (job != null && job.state.equals("running")) {
                    if (stopped.get() || hot()) {
                        library.updateJob(id, "queued", job.progress, job.total, "Đang chờ tiếp tục");
                        retry = true;
                    } else {
                        library.updateJob(id, "failed", job.progress, job.total, ErrorCodes.message(e));
                    }
                }
            }
        } finally {
            stops.remove(params.getJobId(), stopped);
            if (!stopped.get()) jobFinished(params, retry);
        }
    }

    private void requeue(Library library, long id, String detail) {
        synchronized (Downloads.class) {
            Library.JobRow job = library.job(id);
            if (job != null && job.state.equals("running"))
                library.updateJob(id, "queued", job.progress, job.total, detail);
        }
    }

    // Engine cancellation is checked several times per frame. Avoid a Binder call on each check.
    private long nextThermalCheck;
    private boolean tooHot;

    private boolean hot() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now >= nextThermalCheck) {
            tooHot = getSystemService(PowerManager.class).getCurrentThermalStatus()
                    >= PowerManager.THERMAL_STATUS_MODERATE;
            nextThermalCheck = now + 1000;
        }
        return tooHot;
    }

    @Override public boolean onStopJob(JobParameters params) {
        AtomicBoolean stopped = stops.get(params.getJobId());
        if (stopped != null) stopped.set(true);
        if (android.os.Build.VERSION.SDK_INT >= 31
                && params.getStopReason() == JobParameters.STOP_REASON_TIMEOUT) {
            long id = params.getExtras() == null ? 0 : params.getExtras().getLong(Downloads.JOB_EXTRA, 0);
            if (id > 0) {
                final android.content.Context app = getApplicationContext();
                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                    Core core = Core.get(app);
                    Downloads.requeueAfterStop(app, core.library, id);
                }, 250L);
            }
            // Do not let JobScheduler apply its growing exponential backoff to a fresh run.
            return false;
        }
        return true;
    }
}
