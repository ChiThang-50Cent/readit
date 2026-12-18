package vn.readit;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Desktop regression test for the SpeechStream startup gate. Runs against the real class without an
 * Android device: no writer thread is started, so no AudioTrack is ever created.
 */
public final class SpeechStartTest {
    private static final int RATE = 24000;

    public static void main(String[] args) throws Exception {
        shortPassagesNeedEarlyStart();
        longPrebufferStartsWithoutEarlyStart();
        endedShortAudioStartsAndKeepsQueue();
        offerAfterCloseThrows();
        closeWakesBlockedOffer();
        trimKeepsQueuedSpeech();
        closeCancelsPassageWait();
        System.out.println("SpeechStartTest: ALL PASS");
    }

    /**
     * Two 100ms passages (200ms) are below the 1100ms startup prebuffer. Before allowEarlyStart()
     * the writer would wait for more audio while the producer waits on playback progress: the exact
     * short-passage startup deadlock.
     */
    private static void shortPassagesNeedEarlyStart() {
        SpeechStream session = newStream();
        try {
            session.offer(chunk(0, 100));
            session.offer(chunk(1, 100));
            check(!session.startupReady(), "200ms queued must stay below the 1100ms startup prebuffer");
            check(session.bufferedMs() == 200, "queued ms expected 200, got " + session.bufferedMs());

            session.allowEarlyStart();
            check(session.startupReady(), "allowEarlyStart() must open the startup wait");

            check(session.hasAudioFor(0), "passage 0 was offered audio");
            check(session.hasAudioFor(1), "passage 1 was offered audio");
            check(!session.hasAudioFor(2), "passage 2 must not report audio yet");

            boolean readyBefore = session.startupReady();
            int queuedBefore = session.bufferedMs();
            session.offer(new SpeechStream.Chunk(new short[0], RATE, 2, 0, 0, null));
            check(session.startupReady() == readyBefore,
                    "an empty chunk must not change startupReady()");
            check(session.bufferedMs() == queuedBefore,
                    "an empty chunk must not change queued accounting");
            check(!session.hasAudioFor(2), "an empty chunk must not mark passage 2 audible");

            System.out.println("PASS shortPassagesNeedEarlyStart: 200ms blocked, early start opened,"
                    + " empty chunk ignored");
        } finally {
            session.close();
        }
    }

    private static void longPrebufferStartsWithoutEarlyStart() {
        SpeechStream session = newStream();
        try {
            session.offer(chunk(0, 1200));
            check(session.startupReady(), "1200ms queued must pass the 1100ms startup prebuffer");
            System.out.println("PASS longPrebufferStartsWithoutEarlyStart: 1200ms queued starts");
        } finally {
            session.close();
        }
    }

    /**
     * When a later passage cannot be translated, the producer marks the stream ended before
     * draining the already queued short passage. Ended must open the startup gate even though the
     * 200ms queue is below START_BUFFER_MS, and the queued chunk must stay intact.
     */
    private static void endedShortAudioStartsAndKeepsQueue() {
        SpeechStream session = newStream();
        try {
            session.offer(chunk(0, 200));
            check(!session.startupReady(), "200ms queued must wait before ended");
            session.markEnded();
            check(session.startupReady(), "ended must open the startup wait for short queued audio");
            check(session.hasAudioFor(0), "ended short audio must remain available until drained");
            check(session.bufferedMs() == 200, "ended must not drop queued audio");
            System.out.println("PASS endedShortAudioStartsAndKeepsQueue: short queued audio starts on ended");
        } finally {
            session.close();
        }
    }

    private static void offerAfterCloseThrows() {
        SpeechStream session = newStream();
        session.close();
        try {
            session.offer(chunk(0, 800));
            throw new AssertionError("offer() after close() must throw CancellationException");
        } catch (CancellationException expected) {
            System.out.println("PASS offerAfterCloseThrows");
        }
    }

    /** A producer parked on the lookahead cap must be released by close(), not hang forever. */
    private static void closeWakesBlockedOffer() throws Exception {
        SpeechStream session = newStream();
        for (int i = 0; i < 6; i++) session.offer(chunk(0, 2000)); // 12000ms == default lookahead
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch attempting = new CountDownLatch(1);
        Thread producer = new Thread(() -> {
            try {
                attempting.countDown();
                session.offer(chunk(1, 800));
                failure.set(new AssertionError("blocked offer() returned without being cancelled"));
            } catch (CancellationException expected) {
                // close() must surface as cancellation.
            } catch (Throwable t) {
                failure.set(t);
            }
        }, "test-producer");
        producer.setDaemon(true);
        producer.start();
        attempting.await();
        Thread.sleep(150);
        check(producer.isAlive(), "offer() must block while the queue is at the lookahead cap");
        session.close();
        producer.join(2000);
        check(!producer.isAlive(), "close() must wake a blocked offer()");
        check(failure.get() == null, "blocked offer() failed: " + failure.get());
        System.out.println("PASS closeWakesBlockedOffer");
    }

    private static void trimKeepsQueuedSpeech() {
        SpeechStream session = newStream();
        try {
            session.offer(chunk(0, 6000));
            session.offer(chunk(1, 5000));
            session.setLookaheadMs(SpeechStream.MIN_LOOKAHEAD_MS);
            check(session.bufferedMs() == 11000 && session.hasAudioFor(1),
                    "reducing lookahead must not discard unheard sentences");
        } finally {
            session.close();
        }
    }

    private static void closeCancelsPassageWait() throws Exception {
        SpeechStream session = newStream();
        session.offer(chunk(1, 100));
        session.allowEarlyStart();
        CountDownLatch waiting = new CountDownLatch(1);
        AtomicReference<Throwable> result = new AtomicReference<>();
        Thread producer = new Thread(() -> {
            waiting.countDown();
            try {
                session.awaitPassage(1);
            } catch (CancellationException e) {
                result.set(e);
            }
        });
        producer.setDaemon(true);
        producer.start();
        waiting.await();
        session.close();
        producer.join(2000);
        check(result.get() instanceof CancellationException, "seek must cancel the passage wait");
    }

    private static SpeechStream newStream() {
        return new SpeechStream(null, RATE, 1f, 1f, null);
    }

    private static SpeechStream.Chunk chunk(int passageIndex, int durationMs) {
        return new SpeechStream.Chunk(new short[RATE * durationMs / 1000], RATE,
                passageIndex, 0, 0, null);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
