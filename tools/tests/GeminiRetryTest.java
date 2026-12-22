package vn.readit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Desktop regression for Gemini's bounded HTTP retry policy. Uses the real pure retry helper
 * only; no network, key, context or Android runtime is touched.
 */
public final class GeminiRetryTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static Gemini.Failure httpFailure(int status, String retryAfter) {
        String code = Gemini.classifyHttpStatus(status, "");
        return new Gemini.Failure(code, ErrorCodes.message(code), true, null, status, retryAfter);
    }

    public static void main(String[] args) throws Exception {
        onlyConfirmedTransient5xxIsRetryable();
        retriesAtMostTwiceWithExponentialBackoff();
        retryAfterIsParsedAndBounded();
        rateLimitWaitsOnlyWhenTheServiceReopensSoon();
        succeedsAfterTransientAndRetryAfterFailures();
        cancellationPreventsAndInterruptsRetries();
        nontransientAndTransportFailuresAreNotRetried();
        logsOnlySafeStatusAndAttempt();
        System.out.println("GeminiRetryTest: ALL PASS");
    }

    private static void onlyConfirmedTransient5xxIsRetryable() {
        check(Gemini.retryableHttpFailure(httpFailure(500, null)), "HTTP 500 is transient");
        check(Gemini.retryableHttpFailure(httpFailure(502, null)), "HTTP 502 is transient");
        check(Gemini.retryableHttpFailure(httpFailure(503, null)), "HTTP 503 is transient");
        check(!Gemini.retryableHttpFailure(httpFailure(504, null)), "HTTP 504 maps to timeout E103");
        check(!Gemini.retryableHttpFailure(httpFailure(408, null)), "HTTP 408 maps to timeout E103");
        check(!Gemini.retryableHttpFailure(httpFailure(429, null)), "HTTP 429 without an announced wait is not retried");
        check(!Gemini.retryableHttpFailure(httpFailure(401, null)), "HTTP 401 auth E102 is not retried");
        check(!Gemini.retryableHttpFailure(httpFailure(400, "blocked by safety")),
                "HTTP 400 safety E107 is not retried");
        check(!Gemini.retryableHttpFailure(new Gemini.Failure(ErrorCodes.E108, "uncertain", true)),
                "E108 uncertain is not retried");
        check(!Gemini.retryableHttpFailure(new Gemini.Failure(ErrorCodes.E103, "timeout", false)),
                "E103 timeout is not retried");
        check(!Gemini.retryableHttpFailure(new Gemini.Failure(ErrorCodes.E105, "malformed", true)),
                "E105 malformed is not retried");
        check(!Gemini.retryableHttpFailure(new Gemini.Failure(ErrorCodes.E106, "unconfirmed", true)),
                "E106 without a confirmed HTTP status is not retried");
    }

    private static void retriesAtMostTwiceWithExponentialBackoff() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        List<Long> sleeps = new ArrayList<>();
        List<String> logs = new ArrayList<>();
        try {
            Gemini.withHttpRetry(() -> {
                calls.incrementAndGet();
                throw httpFailure(503, null);
            }, null, sleeps::add, (status, attempt, max) -> logs.add(Gemini.httpFailureLog(status, attempt, max)));
            throw new AssertionError("three 503s must fail");
        } catch (Gemini.Failure failure) {
            check(ErrorCodes.E106.equals(failure.code), "final failure keeps E106");
        }
        check(calls.get() == 3, "one initial attempt plus two retries, got " + calls.get());
        check(sleeps.equals(Arrays.asList(1000L, 2000L)),
                "exponential backoff expected 1000,2000 got " + sleeps);
        check(logs.equals(Arrays.asList(
                "Gemini HTTP 503 attempt 1/3",
                "Gemini HTTP 503 attempt 2/3",
                "Gemini HTTP 503 attempt 3/3")), "status/attempt log lines: " + logs);
    }

    private static void retryAfterIsParsedAndBounded() {
        check(Gemini.retryDelayMs(0, null) == 1000L, "first retry default");
        check(Gemini.retryDelayMs(1, null) == 2000L, "second retry default");
        check(Gemini.retryDelayMs(0, " 5 ") == 5000L, "Retry-After seconds override backoff");
        check(Gemini.retryDelayMs(1, "0") == 0L, "Retry-After zero is respected");
        check(Gemini.retryDelayMs(1, "nonsense") == 2000L, "invalid Retry-After falls back");
        check(Gemini.retryDelayMs(0, "99999") == Gemini.RETRY_MAX_DELAY_MS,
                "huge Retry-After is capped");
        long epoch = 1445412480000L; // Wed, 21 Oct 2015 07:28:00 GMT
        check(Gemini.parseRetryAfterMs("Wed, 21 Oct 2015 07:28:00 GMT", epoch - 2500L) == 2500L,
                "HTTP-date Retry-After is parsed relative to now");
        check(Gemini.parseRetryAfterMs("Wed, 21 Oct 2015 07:28:00 GMT", epoch + 5000L) == 0L,
                "past HTTP-date clamps to zero");
    }

    private static void rateLimitWaitsOnlyWhenTheServiceReopensSoon() throws Exception {
        String minute = "{\"error\":{\"details\":[{\"@type\":\"RetryInfo\",\"retryDelay\": \"23.4s\"}]}}";
        String day = "{\"error\":{\"details\":[{\"@type\":\"RetryInfo\",\"retryDelay\": \"80710s\"}]}}";
        check("24".equals(Gemini.bodyRetryAfter(minute)), "fractional wait rounds up");
        check(Gemini.bodyRetryAfter("{}") == null, "no announced wait");
        check(Gemini.retryableHttpFailure(httpFailure(429, "60")), "a wait of one minute is accepted");
        check(!Gemini.retryableHttpFailure(httpFailure(429, "61")), "a longer wait is not");
        check(!Gemini.retryableHttpFailure(httpFailure(429, Gemini.bodyRetryAfter(day))), "a used-up day is not");
        check(!Gemini.retryableHttpFailure(httpFailure(429, "9".repeat(40))), "absurd wait does not overflow");

        AtomicInteger calls = new AtomicInteger();
        List<Long> sleeps = new ArrayList<>();
        String result = Gemini.withHttpRetry(() -> {
            if (calls.incrementAndGet() == 1) throw httpFailure(429, Gemini.bodyRetryAfter(minute));
            return "ok";
        }, null, sleeps::add, null);
        check("ok".equals(result) && sleeps.equals(Arrays.asList(24000L)), "waits as announced: " + sleeps);
    }

    private static void succeedsAfterTransientAndRetryAfterFailures() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        List<Long> sleeps = new ArrayList<>();
        String result = Gemini.withHttpRetry(() -> {
            int call = calls.incrementAndGet();
            if (call == 1) throw httpFailure(503, "3");
            if (call == 2) throw httpFailure(500, "0");
            return "ok";
        }, null, sleeps::add, null);
        check("ok".equals(result), "third attempt succeeds");
        check(calls.get() == 3, "expected three attempts");
        check(sleeps.equals(Arrays.asList(3000L)), "Retry-After=3 and 0 should sleep only once, got " + sleeps);

        AtomicInteger twoCalls = new AtomicInteger();
        List<Long> twoSleeps = new ArrayList<>();
        String second = Gemini.withHttpRetry(() -> {
            if (twoCalls.incrementAndGet() == 1) throw httpFailure(502, null);
            return "recovered";
        }, null, twoSleeps::add, null);
        check("recovered".equals(second), "second attempt can succeed");
        check(twoCalls.get() == 2 && twoSleeps.equals(Arrays.asList(1000L)),
                "one transient retry sleeps once, calls=" + twoCalls.get() + " sleeps=" + twoSleeps);
    }

    private static void cancellationPreventsAndInterruptsRetries() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        AtomicBoolean cancelled = new AtomicBoolean(true);
        List<Long> sleeps = new ArrayList<>();
        try {
            Gemini.withHttpRetry(() -> {
                calls.incrementAndGet();
                return "never";
            }, cancelled::get, sleeps::add, null);
            throw new AssertionError("cancelled request must not start");
        } catch (CancellationException expected) {
            // expected
        }
        check(calls.get() == 0 && sleeps.isEmpty(), "cancelled before first attempt");

        AtomicInteger waitCalls = new AtomicInteger();
        AtomicBoolean cancelDuringWait = new AtomicBoolean(false);
        seenCatching(() -> Gemini.withHttpRetry(() -> {
            waitCalls.incrementAndGet();
            throw httpFailure(503, null);
        }, cancelDuringWait::get, delay -> cancelDuringWait.set(true), null), CancellationException.class,
                "cancellation during backoff wait");

        AtomicBoolean interrupted = new AtomicBoolean(false);
        Thread.currentThread().interrupt();
        try {
            Gemini.withHttpRetry(() -> {
                throw httpFailure(503, null);
            }, null, delay -> {
                throw new InterruptedException();
            }, null);
            throw new AssertionError("interrupted wait must cancel");
        } catch (CancellationException expected) {
            interrupted.set(true);
        } finally {
            boolean flag = Thread.interrupted();
            check(flag, "interrupted sleep keeps the interrupt flag");
        }
        check(interrupted.get(), "interruption maps to cancellation");
    }

    private static void nontransientAndTransportFailuresAreNotRetried() throws Exception {
        checkNoRetry(httpFailure(503, null), 3, "503 is retried");
        checkNoRetry(new Gemini.Failure(ErrorCodes.E108, "uncertain", true), 1, "E108 not retried");
        checkNoRetry(new Gemini.Failure(ErrorCodes.E103, "timeout", true), 1, "E103 not retried");
        checkNoRetry(new Gemini.Failure(ErrorCodes.E104, "quota", true), 1, "E104 not retried");
        checkNoRetry(new Gemini.Failure(ErrorCodes.E105, "malformed", true), 1, "E105 not retried");
        checkNoRetry(new Gemini.Failure(ErrorCodes.E107, "blocked", true), 1, "E107 not retried");
        checkNoRetry(new Gemini.Failure(ErrorCodes.E101, "offline", false), 1, "E101 not retried");

        AtomicInteger calls = new AtomicInteger();
        try {
            Gemini.withHttpRetry(() -> {
                calls.incrementAndGet();
                throw new IllegalStateException("unexpected");
            }, null, delay -> { throw new AssertionError("must not sleep"); }, null);
            throw new AssertionError("unexpected failure must propagate");
        } catch (IllegalStateException expected) {
            // expected
        }
        check(calls.get() == 1, "non-Failure exception is not retried");
    }

    private static void checkNoRetry(Gemini.Failure failure, int expectedCalls, String label) throws Exception {
        AtomicInteger calls = new AtomicInteger();
        List<Long> sleeps = new ArrayList<>();
        try {
            Gemini.withHttpRetry(() -> {
                calls.incrementAndGet();
                throw failure;
            }, null, sleeps::add, null);
            throw new AssertionError(label + ": expected failure");
        } catch (Gemini.Failure actual) {
            check(actual == failure, label + ": same failure propagates");
        }
        check(calls.get() == expectedCalls, label + ": expected calls " + expectedCalls + ", got " + calls.get());
        check(sleeps.size() == expectedCalls - 1, label + ": unexpected sleeps " + sleeps);
    }

    private static void logsOnlySafeStatusAndAttempt() {
        String line = Gemini.httpFailureLog(503, 2, Gemini.MAX_HTTP_ATTEMPTS);
        check(line.equals("Gemini HTTP 503 attempt 2/3"), "safe log line: " + line);
        check(!line.contains("key") && !line.contains("body") && !line.contains("book"),
                "log line only contains status and attempt");
    }

    private static void seenCatching(ThrowingRunnable action, Class<? extends Throwable> type, String label) {
        try {
            action.run();
        } catch (Throwable t) {
            if (type.isInstance(t)) return;
            throw new AssertionError(label + ": wrong exception " + t, t);
        }
        throw new AssertionError(label + ": expected " + type.getSimpleName());
    }

    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
