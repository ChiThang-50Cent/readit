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
    private static final String WAIT_COOL = "Đang chờ máy nguội bớt";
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
        boolean retry = false, later = false;
        Library.JobRow job = null;
        try {
            synchronized (Downloads.class) {
                job = library.job(id);
                if (stopped.get() || job == null
                        || !(job.state.equals("queued") || job.state.equals("running"))) return;
                String wait = waitReason(core, job);
                if (wait != null) {
                    library.updateJob(id, "queued", job.progress, job.total, wait);
                    later = true;
                    return;
                }
                library.updateJob(id, "running", job.progress, job.total, "Đang chuẩn bị…");
            }
            Library.JobRow active = job;
            Downloads.process(this, library, core.translator, core.models, core.audio,
                    core.gemini, job, () -> stopped.get() || waitReason(core, active) != null);
        } catch (Downloads.NetworkDeferred e) {
            requeue(library, id, "Đang chờ kết nối mạng");
            retry = true;
        } catch (CancellationException e) {
            String wait = stopped.get() ? null : waitReason(core, job);
            requeue(library, id, wait == null ? "Đang chờ tiếp tục" : wait);
            later = true;
        } catch (Exception e) {
            synchronized (Downloads.class) {
                Library.JobRow current = library.job(id);
                if (current != null && current.state.equals("running")) {
                    if (stopped.get() || hot()) {
                        library.updateJob(id, "queued", current.progress, current.total,
                                stopped.get() ? "Đang chờ tiếp tục" : WAIT_COOL);
                        later = true;
                    } else {
                        library.updateJob(id, "failed", current.progress, current.total, ErrorCodes.message(e));
                    }
                }
            }
        } finally {
            stops.remove(params.getJobId(), stopped);
            if (!stopped.get()) {
                if (later) Downloads.retryLater(this, library, id);
                jobFinished(params, retry);
            }
        }
    }

    /** Why this download must wait for now, or null when it may run. */
    private String waitReason(Core core, Library.JobRow job) {
        if (hot()) return WAIT_COOL;
        return core.narrating && Downloads.AUDIOBOOK.equals(job.level) ? "Đang chờ bạn nghe xong" : null;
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
