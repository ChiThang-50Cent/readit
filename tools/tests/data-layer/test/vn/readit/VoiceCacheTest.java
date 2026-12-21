package vn.readit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Desktop regression for the ModelStore voice cache invalidation semantics. */
public final class VoiceCacheTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        VoiceCache<String> cache = new VoiceCache<>();
        final int[] loads = {0};
        List<String> first = cache.get(() -> {
            loads[0]++;
            return Arrays.asList("a", "b");
        });
        check(loads[0] == 1 && first.size() == 2, "first get loads and returns values");
        first.add("mutated");
        List<String> second = cache.get(() -> {
            loads[0]++;
            return Arrays.asList("c");
        });
        check(loads[0] == 1, "cached get does not reload");
        check(second.equals(Arrays.asList("a", "b")), "caller mutation must not corrupt cached list");
        cache.invalidate();
        List<String> third = cache.get(() -> {
            loads[0]++;
            return Arrays.asList("c", "d");
        });
        check(loads[0] == 2, "invalidate forces reload");
        check(third.equals(Arrays.asList("c", "d")), "reload returns new installed voices");
        VoiceCache<String> empty = new VoiceCache<>();
        List<String> none = empty.get(ArrayList::new);
        check(none.isEmpty(), "empty loader result is cached as empty list");
        none.add("x");
        check(empty.get(() -> Arrays.asList("unexpected")).isEmpty(), "empty cache stays isolated");
        System.out.println("VoiceCacheTest: ALL PASS");
    }
}
