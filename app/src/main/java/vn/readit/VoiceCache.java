package vn.readit;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * In-memory cache for parsed narrator voices. Parsing runs outside the monitor; main-thread
 * readers use {@link #peek()} and never wait for an in-flight parse. Invalidation increments
 * the version so a parse that started before the invalidation cannot publish stale data.
 */
final class VoiceCache<T> {
    private final Object lock = new Object();
    private List<T> values;
    private long version;
    private boolean loading;
    private long loadingVersion;

    /** Non-blocking snapshot for the main thread (empty while cold or loading). */
    List<T> peek() {
        synchronized (lock) {
            return copy(values);
        }
    }

    /** Loads on a background thread; concurrent callers wait for the active load instead of re-parsing. */
    List<T> get(Supplier<List<T>> loader) {
        long myVersion;
        synchronized (lock) {
            while (values == null && loading) {
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return copy(values);
                }
            }
            if (values != null) return copy(values);
            loading = true;
            loadingVersion = version;
            myVersion = version;
        }
        List<T> loaded = null;
        RuntimeException failure = null;
        try {
            loaded = loader.get();
        } catch (RuntimeException e) {
            failure = e;
        }
        synchronized (lock) {
            if (loading && loadingVersion == myVersion) {
                loading = false;
                if (version == myVersion && failure == null) {
                    values = loaded == null ? new ArrayList<>() : new ArrayList<>(loaded);
                }
                lock.notifyAll();
            }
        }
        if (failure != null) throw failure;
        return peek();
    }

    void invalidate() {
        synchronized (lock) {
            version++;
            values = null;
            loading = false;
            lock.notifyAll();
        }
    }

    private static <T> List<T> copy(List<T> source) {
        return source == null ? new ArrayList<>() : new ArrayList<>(source);
    }
}
