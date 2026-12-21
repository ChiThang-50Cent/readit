package vn.readit;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** In-memory cache for parsed narrator voices; invalidated whenever installed packs change. */
final class VoiceCache<T> {
    private List<T> values;

    synchronized List<T> get(Supplier<List<T>> loader) {
        if (values == null) {
            List<T> loaded = loader.get();
            values = loaded == null ? new ArrayList<>() : new ArrayList<>(loaded);
        }
        return new ArrayList<>(values);
    }

    synchronized void invalidate() {
        values = null;
    }
}
