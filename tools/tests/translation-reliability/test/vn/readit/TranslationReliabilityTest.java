package vn.readit;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Focused desktop regression for Translator's passage state machine. Uses the real
 * Translator/ErrorCodes/Passages sources with small in-memory Library/Gemini stubs so no
 * Android runtime, network, key or Gemini request is involved.
 */
public final class TranslationReliabilityTest {
    private static final String SOURCE = "First paragraph.\n\nSecond paragraph.";
    private static final String OLD = "[\"Cũ.\",\"Đoạn cũ.\"]";
    private static final String NEW = "[\"Mới.\",\"Đoạn mới.\"]";

    private static final class Fixture {
        final Context context = new Context();
        final Library library = new Library();
        final Gemini gemini = new Gemini();
        final Translator translator = new Translator(context, library, gemini);
        final Library.BookRow book = new Library.BookRow();
        final Library.ChapterRow chapter = new Library.ChapterRow();

        Fixture() {
            book.id = 1;
            chapter.id = 7;
            chapter.sourceRevision = "source-1";
            library.chapterText(chapter, SOURCE);
        }
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static Translator.PassagesException expectPassages(String code, Runnable action, String label) {
        try {
            action.run();
        } catch (RuntimeException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            if (cause instanceof Translator.PassagesException) {
                Translator.PassagesException problem = (Translator.PassagesException) cause;
                check(code.equals(problem.code), label + ": expected " + code + ", got " + problem.code);
                check(ErrorCodes.message(code).equals(problem.getMessage()),
                        label + ": exception message must be minimal: " + problem.getMessage());
                return problem;
            }
            throw new AssertionError(label + ": wrong exception " + cause, cause);
        }
        throw new AssertionError(label + ": expected failure " + code);
    }

    private static String call(Fixture f, boolean retry) {
        try {
            return retry
                    ? f.translator.retranslate(f.book, f.chapter, 0, null)
                    : f.translator.translate(f.book, f.chapter, 0, null);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static void main(String[] args) throws Exception {
        malformedSingleRequestAndCachedBlock();
        uncertainFailurePreservesDoneTextAndExplicitRetryWorks();
        presendFailurePersistsAndBlocksAutoRetry();
        legacyAmbiguousBlocksWithoutRequest();
        inFlightRequestsAreDeduplicated();
        ownerCancellationDoesNotCancelWaiter();
        budgetFailureMakesNoRequest();
        failedReservationDoesNotConsumeAnotherReservation();
        storedE106RecoversOnlyOnExplicitRetry();
        cancelledRetryRestoresPreviousTranslation();
        System.out.println("TranslationReliabilityTest: ALL PASS");
    }

    private static void malformedSingleRequestAndCachedBlock() {
        Fixture f = new Fixture();
        f.gemini.reply("[\"only one\"]");
        expectPassages("E105", () -> call(f, false), "malformed count");
        check(f.gemini.calls() == 1, "malformed response must issue exactly one request, got " + f.gemini.calls());
        Library.Translation failed = f.library.stored(f.chapter.id, 0);
        check("failed".equals(failed.state), "failed state persisted");
        check("E105".equals(failed.errorCode), "safe code persisted");
        check(failed.text == null, "no text fabricated from malformed response");
        check("E105".equals(ErrorCodes.translation(failed)), "row maps to E105");

        expectPassages("E105", () -> call(f, false), "auto retry blocked");
        check(f.gemini.calls() == 1, "auto retry must not call Gemini, got " + f.gemini.calls());

        f.gemini.reply(NEW);
        String text = call(f, true);
        check("Mới.\n\nĐoạn mới.".equals(text), "explicit retranslate returns new text");
        check(f.gemini.calls() == 2, "explicit retranslate issues exactly one new request, got " + f.gemini.calls());
        Library.Translation done = f.library.stored(f.chapter.id, 0);
        check("done".equals(done.state) && "Mới.\n\nĐoạn mới.".equals(done.text), "done persisted");
        check(done.errorCode == null, "done clears error code");
        check("Mới.\n\nĐoạn mới.".equals(f.translator.existing(f.book, f.chapter, 0)), "existing sees done");
    }

    private static void uncertainFailurePreservesDoneTextAndExplicitRetryWorks() {
        Fixture f = new Fixture();
        f.gemini.reply(OLD);
        String oldText = call(f, false);
        check("Cũ.\n\nĐoạn cũ.".equals(oldText), "initial translation");
        long oldRevision = f.library.stored(f.chapter.id, 0).revision;
        check(f.gemini.calls() == 1, "one request for first translation");
        check(f.library.invalidatedAudioCount() == 0, "no audio invalidated on first translation");

        f.gemini.failure("E108", true);
        expectPassages("E108", () -> call(f, true), "uncertain retranslate");
        check(f.gemini.calls() == 2, "uncertain failure sends one request, got " + f.gemini.calls());
        Library.Translation failed = f.library.stored(f.chapter.id, 0);
        check("failed".equals(failed.state), "uncertain failure persisted as failed");
        check("E108".equals(failed.errorCode), "uncertain code E108 persisted");
        check("Cũ.\n\nĐoạn cũ.".equals(failed.text), "old done text preserved offline");
        check(failed.revision == oldRevision, "old revision preserved for audio/text identity");
        check("Cũ.\n\nĐoạn cũ.".equals(f.translator.existing(f.book, f.chapter, 0)),
                "existing returns preserved text");
        check("E108".equals(ErrorCodes.translation(f.translator.state(f.book, f.chapter, 0))),
                "cached error still exposed");

        check("Cũ.\n\nĐoạn cũ.".equals(call(f, false)), "auto path returns preserved text");
        check(f.gemini.calls() == 2, "auto path after uncertain failure must not call Gemini");
        check(f.library.invalidatedAudioCount() == 0, "failed retranslate keeps old audio revision");

        f.gemini.reply(NEW);
        String newText = call(f, true);
        check("Mới.\n\nĐoạn mới.".equals(newText), "explicit retry after uncertain failure works, got: " + newText);
        check(f.gemini.calls() == 3, "explicit retry sends exactly one new request");
        Library.Translation done = f.library.stored(f.chapter.id, 0);
        check("done".equals(done.state) && done.revision > oldRevision, "new revision installed");
        check(f.library.invalidatedAudioRevisions().contains(oldRevision),
                "old audio invalidated only after success");
    }

    private static void presendFailurePersistsAndBlocksAutoRetry() {
        Fixture f = new Fixture();
        f.gemini.failure("E102", false);
        expectPassages("E102", () -> call(f, false), "missing key");
        check(f.gemini.calls() == 1, "pre-send failure made one attempt");
        Library.Translation failed = f.library.stored(f.chapter.id, 0);
        check("failed".equals(failed.state) && "E102".equals(failed.errorCode), "E102 persisted");
        check(failed.text == null, "no text on first-attempt failure");
        expectPassages("E102", () -> call(f, false), "cached E102 blocks auto retry");
        check(f.gemini.calls() == 1, "auto retry after pre-send failure makes no new request");
        check(f.translator.existing(f.book, f.chapter, 0) == null, "no existing text");

        f.gemini.reply(NEW);
        check("Mới.\n\nĐoạn mới.".equals(call(f, true)), "explicit retry works after pre-send failure");
        check(f.gemini.calls() == 2, "explicit retry sends one request");
    }

    private static void legacyAmbiguousBlocksWithoutRequest() {
        Fixture f = new Fixture();
        f.library.seed(f.chapter.id, 0, "ambiguous", null, null);
        f.gemini.reply(NEW);
        expectPassages("E108", () -> call(f, false), "legacy ambiguous");
        check(f.gemini.calls() == 0, "legacy ambiguous blocks auto request");
        check("E108".equals(ErrorCodes.translation(f.translator.state(f.book, f.chapter, 0))),
                "legacy ambiguous maps to E108");
        check("Mới.\n\nĐoạn mới.".equals(call(f, true)), "explicit retranslate of legacy ambiguous works");
        check(f.gemini.calls() == 1, "legacy explicit retranslate sends one request");
    }

    private static void inFlightRequestsAreDeduplicated() throws Exception {
        Fixture f = new Fixture();
        f.gemini.reply(NEW);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        f.gemini.delay(entered, release);
        AtomicReference<String> first = new AtomicReference<>();
        AtomicReference<Throwable> firstError = new AtomicReference<>();
        Thread one = new Thread(() -> {
            try {
                first.set(call(f, false));
            } catch (Throwable t) {
                firstError.set(t);
            }
        }, "translate-one");
        one.start();
        check(entered.await(5, TimeUnit.SECONDS), "first request started");
        AtomicReference<String> second = new AtomicReference<>();
        AtomicReference<Throwable> secondError = new AtomicReference<>();
        Thread two = new Thread(() -> {
            try {
                second.set(call(f, false));
            } catch (Throwable t) {
                secondError.set(t);
            }
        }, "translate-two");
        two.start();
        Thread.sleep(150);
        release.countDown();
        one.join(5000);
        two.join(5000);
        check(firstError.get() == null, "first request failed: " + firstError.get());
        check(secondError.get() == null, "second request failed: " + secondError.get());
        check(f.gemini.calls() == 1, "concurrent identical requests must share one Gemini call, got "
                + f.gemini.calls());
        check(first.get() != null && first.get().equals(second.get()), "both callers get the same text");
    }

    private static void budgetFailureMakesNoRequest() {
        Fixture f = new Fixture();
        SharedPreferences.Editor edit = f.context.getSharedPreferences("reader", 0).edit();
        edit.putString("budget", "0.000001");
        edit.apply();
        f.gemini.reply(NEW);
        expectPassages("E104", () -> call(f, false), "budget reached");
        check(f.gemini.calls() == 0, "budget failure must not call Gemini");
        Library.Translation failed = f.library.stored(f.chapter.id, 0);
        check("failed".equals(failed.state) && "E104".equals(failed.errorCode), "budget failure persisted E104");
        check(failed.text == null, "budget failure has no text");
        edit = f.context.getSharedPreferences("reader", 0).edit();
        edit.putString("budget", "0");
        edit.apply();
        check("Mới.\n\nĐoạn mới.".equals(call(f, true)), "raising budget allows explicit retry");
        check(f.gemini.calls() == 1, "explicit retry after budget change sends one request");
    }

    private static void ownerCancellationDoesNotCancelWaiter() throws Exception {
        Fixture f = new Fixture();
        f.gemini.reply(NEW);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        f.gemini.delay(entered, release);
        java.util.concurrent.atomic.AtomicBoolean ownerCancelled =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        AtomicReference<Throwable> ownerError = new AtomicReference<>();
        Thread owner = new Thread(() -> {
            try {
                f.translator.translate(f.book, f.chapter, 0, ownerCancelled::get);
            } catch (Throwable t) {
                ownerError.set(t);
            }
        }, "translation-owner");
        owner.start();
        check(entered.await(5, TimeUnit.SECONDS), "owner request started");
        AtomicReference<String> waiterResult = new AtomicReference<>();
        AtomicReference<Throwable> waiterError = new AtomicReference<>();
        Thread waiter = new Thread(() -> {
            try {
                waiterResult.set(f.translator.translate(f.book, f.chapter, 0, null));
            } catch (Throwable t) {
                waiterError.set(t);
            }
        }, "translation-waiter");
        waiter.start();
        Thread.sleep(150);
        ownerCancelled.set(true);
        release.countDown();
        owner.join(5000);
        waiter.join(5000);
        check(ownerError.get() instanceof java.util.concurrent.CancellationException,
                "cancelled owner surfaces cancellation, got " + ownerError.get());
        check(waiterError.get() == null, "waiter must succeed, got " + waiterError.get());
        check("Mới.\n\nĐoạn mới.".equals(waiterResult.get()),
                "waiter retries as new owner, got " + waiterResult.get());
        check("done".equals(f.library.stored(f.chapter.id, 0).state), "waiter persists done row");
    }

    private static void failedReservationDoesNotConsumeAnotherReservation() throws Exception {
        Fixture f = new Fixture();
        String source = "a".repeat(600) + "\n\n" + "b".repeat(600);
        f.library.chapterText(f.chapter, source);
        double firstEstimate = f.translator.estimate(f.book, f.chapter, 0);
        double secondEstimate = f.translator.estimate(f.book, f.chapter, 1);
        check(firstEstimate > 0 && secondEstimate > 0, "positive passage estimates");
        SharedPreferences.Editor edit = f.context.getSharedPreferences("reader", 0).edit();
        edit.putString("budget", Double.toString(firstEstimate + secondEstimate / 2.0));
        edit.apply();
        f.gemini.reply("[\"Cũ.\"]");
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        f.gemini.delay(entered, release);
        AtomicReference<Throwable> firstError = new AtomicReference<>();
        Thread first = new Thread(() -> {
            try {
                f.translator.translate(f.book, f.chapter, 0, null);
            } catch (Throwable t) {
                firstError.set(t);
            }
        }, "first-translation");
        first.start();
        try {
            check(entered.await(5, TimeUnit.SECONDS), "first translation started");
            f.gemini.delay(null, null);
            expectPassages("E104", () -> retranslatePassage(f, 1), "second translation exceeds budget");
            expectPassages("E104", () -> retranslatePassage(f, 1),
                    "failed reserve must keep the first reservation");
            check(f.gemini.calls() == 1, "budget failures must not call Gemini, got " + f.gemini.calls());
        } finally {
            release.countDown();
            first.join(5000);
        }
        check(!first.isAlive(), "first translation finished");
        check(firstError.get() == null, "first translation succeeded: " + firstError.get());
    }

    private static String retranslatePassage(Fixture f, int passage) {
        try {
            return f.translator.retranslate(f.book, f.chapter, passage, null);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static void storedE106RecoversOnlyOnExplicitRetry() {
        Fixture f = new Fixture();
        f.library.seed(f.chapter.id, 0, "failed", null, ErrorCodes.E106);
        f.gemini.reply(NEW);
        expectPassages("E106", () -> call(f, false), "stored E106 blocks automatic request");
        check(f.gemini.calls() == 0, "non-retry call must not resend stored E106");
        check(f.translator.existing(f.book, f.chapter, 0) == null, "no fabricated text for E106");
        check("Mới.\n\nĐoạn mới.".equals(call(f, true)),
                "explicit retry recovers stored E106");
        check(f.gemini.calls() == 1, "explicit retry sends exactly one request");
        Library.Translation done = f.library.stored(f.chapter.id, 0);
        check("done".equals(done.state) && done.errorCode == null, "recovered row is done");

        Fixture preserved = new Fixture();
        preserved.gemini.reply(OLD);
        check("Cũ.\n\nĐoạn cũ.".equals(call(preserved, false)), "initial prior translation");
        long oldRevision = preserved.library.stored(preserved.chapter.id, 0).revision;
        preserved.gemini.failure("E106", true);
        expectPassages("E106", () -> call(preserved, true), "E106 retranslate fails");
        check("Cũ.\n\nĐoạn cũ.".equals(call(preserved, false)),
                "non-retry returns preserved prior text without request");
        check(preserved.gemini.calls() == 2, "preserved text path makes no extra request");
        Library.Translation failed = preserved.library.stored(preserved.chapter.id, 0);
        check("failed".equals(failed.state) && ErrorCodes.E106.equals(failed.errorCode),
                "E106 persisted");
        check(failed.revision == oldRevision && "Cũ.\n\nĐoạn cũ.".equals(failed.text),
                "prior text and revision preserved after E106");
        preserved.gemini.reply(NEW);
        check("Mới.\n\nĐoạn mới.".equals(call(preserved, true)), "explicit retry after E106 works");
        check(preserved.gemini.calls() == 3, "successful retry one new request");
        check(preserved.library.invalidatedAudioRevisions().contains(oldRevision),
                "old audio invalidated only after successful retry");
    }

    private static void cancelledRetryRestoresPreviousTranslation() throws Exception {
        Fixture f = new Fixture();
        f.gemini.reply(OLD);
        check("Cũ.\n\nĐoạn cũ.".equals(call(f, false)), "initial translation");
        long oldRevision = f.library.stored(f.chapter.id, 0).revision;
        f.gemini.reply(NEW);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        f.gemini.delay(entered, release);
        java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean(false);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread thread = new Thread(() -> {
            try {
                f.translator.retranslate(f.book, f.chapter, 0, cancelled::get);
            } catch (Throwable t) {
                failure.set(t);
            }
        }, "retry-cancel");
        thread.start();
        check(entered.await(5, TimeUnit.SECONDS), "retry request started");
        cancelled.set(true);
        release.countDown();
        thread.join(5000);
        check(failure.get() instanceof java.util.concurrent.CancellationException,
                "cancelled retry surfaces cancellation, got " + failure.get());
        Library.Translation restored = f.library.stored(f.chapter.id, 0);
        check("done".equals(restored.state) && "Cũ.\n\nĐoạn cũ.".equals(restored.text),
                "cancelled retry restores prior done state");
        check(restored.revision == oldRevision, "cancelled retry preserves prior revision");
        check(restored.errorCode == null, "cancelled retry leaves no error code");
        check(f.gemini.calls() == 2, "cancelled retry made one new request");
    }
}
