package vn.readit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Desktop regression for the ModelStore voice cache concurrency/invalidation semantics. */
public final class VoiceCacheTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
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

        // Invalidate while another thread's load is parsing: stale data must not be published.
        VoiceCache<String> stale = new VoiceCache<>();
        final CountDownLatch staleStarted = new CountDownLatch(1);
        final CountDownLatch staleRelease = new CountDownLatch(1);
        final AtomicReference<List<String>> staleResult = new AtomicReference<>();
        final int[] staleLoads = {0};
        Thread staleLoader = new Thread(() -> staleResult.set(stale.get(() -> {
            if (++staleLoads[0] > 1) return Arrays.asList("fresh");
            staleStarted.countDown();
            try {
                staleRelease.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return Arrays.asList("stale");
        })), "voice-cache-test-invalidate");
        staleLoader.start();
        check(staleStarted.await(2, TimeUnit.SECONDS), "stale loader started");
        stale.invalidate();
        staleRelease.countDown();
        staleLoader.join(5000);
        check(!staleLoader.isAlive(), "stale loader finished");
        check(staleLoads[0] == 2, "load invalidated during parse is retried");
        check(Arrays.asList("fresh").equals(staleResult.get()),
                "background caller gets the post-invalidation list, never the stale or an empty one");
        check(stale.peek().equals(Arrays.asList("fresh")), "only the fresh list is published");

        // A main-thread reader must not wait for an in-flight background load.
        VoiceCache<String> slow = new VoiceCache<>();
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        Thread loader = new Thread(() -> slow.get(() -> {
            started.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return Arrays.asList("loaded");
        }), "voice-cache-test-loader");
        loader.start();
        check(started.await(2, TimeUnit.SECONDS), "background loader started");
        long begin = System.nanoTime();
        List<String> visible = slow.peek();
        long elapsedMs = (System.nanoTime() - begin) / 1_000_000L;
        check(elapsedMs < 500, "reader must not block while another thread loads");
        check(visible.isEmpty(), "cold reader sees empty snapshot while loading");
        release.countDown();
        loader.join(5000);
        check(!loader.isAlive(), "background loader finished");
        check(slow.peek().equals(Arrays.asList("loaded")), "background load publishes after completion");

        System.out.println("VoiceCacheTest: ALL PASS");
    }
}
