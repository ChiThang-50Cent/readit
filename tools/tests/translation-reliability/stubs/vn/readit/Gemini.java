package vn.readit;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Scriptable Gemini stand-in that counts paid requests and never touches a network. */
final class Gemini {
    static final String MODEL = "gemini-3.5-flash-lite";

    static final class Failure extends IOException implements ErrorCodes.Coded {
        final boolean sent;
        final String code;
        int inputTokens, outputTokens, thinkingTokens, cachedTokens;

        Failure(String code, String message, boolean sent) {
            super(message);
            this.code = code;
            this.sent = sent;
        }

        @Override public String errorCode() {
            return code;
        }

        boolean hasUsage() {
            return false;
        }

        double usageCost() {
            return 0;
        }
    }

    static final class Reply {
        String text;
        int inputTokens = 10, outputTokens = 5, thinkingTokens, cachedTokens;

        double cost() {
            return 0.0001;
        }
    }

    private int calls;
    /** Replies used before {@link #next}, one per request. */
    private final java.util.ArrayDeque<Object> queue = new java.util.ArrayDeque<>();
    /** User prompt of every request, in order. */
    final java.util.List<String> prompts = new java.util.ArrayList<>();
    private Object next;
    private CountDownLatch entered;
    private CountDownLatch release;

    synchronized void reset() {
        next = null;
        entered = null;
        release = null;
    }

    synchronized void resetCalls() {
        calls = 0;
    }

    synchronized int calls() {
        return calls;
    }

    synchronized void reply(String text) {
        Reply reply = new Reply();
        reply.text = text;
        next = reply;
    }

    synchronized void thenReply(String text) {
        Reply reply = new Reply();
        reply.text = text;
        queue.add(reply);
    }

    synchronized void thenFailure(String code) {
        queue.add(new Failure(code, ErrorCodes.message(code), true));
    }

    synchronized void failure(String code, boolean sent) {
        next = new Failure(code, ErrorCodes.message(code), sent);
    }

    synchronized void delay(CountDownLatch entered, CountDownLatch release) {
        this.entered = entered;
        this.release = release;
    }

    Reply generate(String system, String user, Object schema) throws Exception {
        return generate(system, user, schema, null);
    }

    Reply generate(String system, String user, Object schema,
                   java.util.function.BooleanSupplier cancelled) throws Exception {
        if (cancelled != null && cancelled.getAsBoolean())
            throw new java.util.concurrent.CancellationException();
        Object result;
        CountDownLatch waitEntered;
        CountDownLatch waitRelease;
        synchronized (this) {
            calls++;
            prompts.add(user);
            result = queue.isEmpty() ? next : queue.poll();
            waitEntered = entered;
            waitRelease = release;
        }
        if (waitEntered != null) {
            waitEntered.countDown();
            waitRelease.await(5, TimeUnit.SECONDS);
        }
        if (cancelled != null && cancelled.getAsBoolean())
            throw new java.util.concurrent.CancellationException();
        if (result instanceof Failure) throw (Failure) result;
        if (result instanceof Reply) return (Reply) result;
        throw new Failure(ErrorCodes.E108, ErrorCodes.message(ErrorCodes.E108), true);
    }

    static String money(double value) {
        return String.format(java.util.Locale.ROOT, "$%.4f", value);
    }
}
