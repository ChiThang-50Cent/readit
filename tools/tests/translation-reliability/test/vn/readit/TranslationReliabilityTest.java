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
        windowSavesEachPassageFromOneRequest();
        windowStopsAtPassagesItMustNotTouch();
        passageInsideWindowIsSharedNotResent();
        uncertainWindowIsResentOnlyByOneExplicitRetry();
        refusedWindowBlocksOnlyItsFirstPassage();
        refusedRetryKeepsUncertainPassages();
        exhaustedServiceStoresNoFailure();
        manualEditInsideWindowWins();
        cancelledWindowLeavesNoTrace();
        windowReservesItsWholeCost();
        damagedPassageIsRepeatedOnceAlone();
        damagedTwiceOrRetryDisabledFails();
        editOfDamagedPassageWins();
        contextReachesTranslatedPreviousChapter();
        glossaryChangeKeepsSavedTranslations();
        lostQuotesAreRestoredOnlyWhenCertain();
        garbledDetectionSparesNamesAndSounds();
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
        double firstEstimate = Translator.estimateCost(600);
        double secondEstimate = Translator.estimateCost(1800);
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

    // ------------------------------------------------------------------ windows

    private static final String GARBLED = "Mấy ngưối còn lại dỳ như thế nào, Thḑc cưống quá.";

    /** Fixture whose chapter has the given number of 600-character passages. */
    private static Fixture passages(int count) {
        Fixture f = new Fixture();
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < count; i++)
            text.append(text.length() == 0 ? "" : "\n\n").append((char) ('a' + i)).append("x".repeat(599));
        f.library.chapterText(f.chapter, text.toString());
        return f;
    }

    private static String window(Fixture f, int passage) {
        try {
            return f.translator.translateWindow(f.book, f.chapter, passage, null);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static String text(Fixture f, int passage) {
        return f.translator.existing(f.book, f.chapter, passage);
    }

    private static Thread start(Fixture f, int passage, java.util.function.BooleanSupplier cancelled,
                                boolean window, AtomicReference<Object> result) {
        Thread thread = new Thread(() -> {
            try {
                result.set(window ? f.translator.translateWindow(f.book, f.chapter, passage, cancelled)
                        : f.translator.translate(f.book, f.chapter, passage, cancelled));
            } catch (Throwable t) {
                result.set(t);
            }
        });
        thread.start();
        return thread;
    }

    private static void windowSavesEachPassageFromOneRequest() {
        Fixture f = passages(6);
        f.gemini.reply("[\"Một.\",\"Hai.\",\"Ba.\",\"Bốn.\"]");
        check("Một.".equals(window(f, 0)), "window returns its first passage");
        check(f.gemini.calls() == 1 && f.library.usageRecords == 1, "four passages cost one request");
        check("Hai.".equals(text(f, 1)) && "Ba.".equals(text(f, 2)) && "Bốn.".equals(text(f, 3)),
                "each passage is stored on its own");
        check(f.library.stored(f.chapter.id, 4) == null, "window is limited to 2400 characters");
        check("Ba.".equals(window(f, 2)), "stored passage is returned");
        check(f.gemini.calls() == 1, "stored passage needs no request");
        check(f.library.invalidatedAudioCount() == 0, "new passages have no audio to invalidate");
    }

    private static void windowStopsAtPassagesItMustNotTouch() {
        Fixture done = passages(4);
        done.library.seed(done.chapter.id, 2, "done", "Sửa tay.", null);
        done.gemini.reply("[\"Một.\",\"Hai.\"]");
        window(done, 0);
        check("Sửa tay.".equals(text(done, 2)) && text(done, 3) == null, "translated passage ends the window");

        Fixture failed = passages(4);
        failed.library.seed(failed.chapter.id, 1, "failed", null, ErrorCodes.E108);
        failed.gemini.reply("[\"Một.\"]");
        window(failed, 0);
        check("E108".equals(failed.library.stored(failed.chapter.id, 1).errorCode),
                "a passage waiting for an explicit retry is never swept into a window");
    }

    private static void passageInsideWindowIsSharedNotResent() throws Exception {
        Fixture f = passages(4);
        f.gemini.reply("[\"Một.\",\"Hai.\",\"Ba.\",\"Bốn.\"]");
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        f.gemini.delay(entered, release);
        AtomicReference<Object> owner = new AtomicReference<>(), waiter = new AtomicReference<>();
        Thread one = start(f, 0, null, true, owner);
        check(entered.await(5, TimeUnit.SECONDS), "window started");
        Thread two = start(f, 2, null, false, waiter);
        Thread.sleep(150);
        release.countDown();
        one.join(5000);
        two.join(5000);
        check("Một.".equals(owner.get()) && "Ba.".equals(waiter.get()), "both get text: " + waiter.get());
        check(f.gemini.calls() == 1, "a passage inside a running window is not paid twice");
    }

    private static void uncertainWindowIsResentOnlyByOneExplicitRetry() throws Exception {
        Fixture f = passages(4);
        f.gemini.failure("E108", true);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        f.gemini.delay(entered, release);
        AtomicReference<Object> owner = new AtomicReference<>(), waiter = new AtomicReference<>();
        Thread one = start(f, 0, null, true, owner);
        check(entered.await(5, TimeUnit.SECONDS), "window started");
        Thread two = start(f, 2, null, false, waiter);
        Thread.sleep(150);
        release.countDown();
        one.join(5000);
        two.join(5000);
        check(f.gemini.calls() == 1, "a waiter must not resend an uncertain request");
        check("E108".equals(ErrorCodes.code((Throwable) waiter.get())), "waiter sees the same error");
        for (int i = 0; i < 4; i++) {
            int passage = i;
            expectPassages("E108", () -> window(f, passage), "passage " + i + " may have been paid for");
        }
        check(f.gemini.calls() == 1, "no automatic resend from any passage");
        f.gemini.delay(null, null);
        f.gemini.reply("[\"Một.\",\"Hai.\",\"Ba.\",\"Bốn.\"]");
        check("Một.".equals(retranslatePassage(f, 0)), "explicit retry works");
        check("Bốn.".equals(text(f, 3)) && f.gemini.calls() == 2, "one retry recovers the whole group");
    }

    private static void refusedWindowBlocksOnlyItsFirstPassage() {
        Fixture f = passages(4);
        f.gemini.failure("E106", true);
        expectPassages("E106", () -> window(f, 0), "overloaded service");
        check("E106".equals(f.library.stored(f.chapter.id, 0).errorCode), "first passage keeps the error");
        for (int i = 1; i < 4; i++) check(f.library.stored(f.chapter.id, i) == null, "passage " + i + " is not blocked");
        f.gemini.reply("[\"Một.\"]");
        retranslatePassage(f, 0);
        check(f.gemini.calls() == 2 && text(f, 1) == null, "retry of one passage does not pay for its neighbours");
    }

    private static void refusedRetryKeepsUncertainPassages() {
        Fixture f = passages(3);
        f.library.seed(f.chapter.id, 0, "ambiguous", null, null);
        f.library.seed(f.chapter.id, 1, "failed", null, "E108");
        f.library.seed(f.chapter.id, 2, "failed", null, "E108");
        f.gemini.failure("E110", true);
        expectPassages("E110", () -> retranslatePassage(f, 0), "refused retry");
        for (int i = 0; i < 3; i++) check("E108".equals(ErrorCodes.translation(f.library.stored(f.chapter.id, i))),
                "passage " + i + " stays uncertain, not pending");
    }

    private static void exhaustedServiceStoresNoFailure() {
        Fixture f = passages(4);
        f.gemini.failure("E110", true);
        expectPassages("E110", () -> window(f, 0), "service out of requests");
        check(f.library.stored(f.chapter.id, 0) == null, "refused passage stays untranslated");
        f.gemini.reply("[\"Một.\",\"Hai.\",\"Ba.\",\"Bốn.\"]");
        check("Một.".equals(window(f, 0)), "works again later without an explicit retry");

        f.gemini.failure("E110", true);
        expectPassages("E110", () -> retranslatePassage(f, 1), "refused retranslation");
        check("done".equals(f.library.stored(f.chapter.id, 1).state) && "Hai.".equals(text(f, 1)),
                "refused retranslation keeps the old row");
    }

    private static void manualEditInsideWindowWins() throws Exception {
        Fixture f = passages(4);
        f.gemini.reply("[\"Một.\",\"Hai.\",\"Ba.\",\"Bốn.\"]");
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        f.gemini.delay(entered, release);
        AtomicReference<Object> owner = new AtomicReference<>();
        Thread one = start(f, 0, null, true, owner);
        check(entered.await(5, TimeUnit.SECONDS), "window started");
        f.translator.edit(f.book, f.chapter, 0, "Tay một.");
        f.translator.edit(f.book, f.chapter, 2, "Tay ba.");
        release.countDown();
        one.join(5000);
        check("Tay một.".equals(owner.get()) && "Tay một.".equals(text(f, 0)), "edit of the first passage wins");
        check("Tay ba.".equals(text(f, 2)), "edit of a later passage wins");
        check("Hai.".equals(text(f, 1)) && "Bốn.".equals(text(f, 3)), "other passages are saved");
    }

    private static void cancelledWindowLeavesNoTrace() throws Exception {
        Fixture f = passages(4);
        f.gemini.reply("[\"Một.\",\"Hai.\",\"Ba.\",\"Bốn.\"]");
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        f.gemini.delay(entered, release);
        java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        AtomicReference<Object> owner = new AtomicReference<>();
        Thread one = start(f, 0, cancelled::get, true, owner);
        check(entered.await(5, TimeUnit.SECONDS), "window started");
        cancelled.set(true);
        release.countDown();
        one.join(5000);
        check(owner.get() instanceof java.util.concurrent.CancellationException, "cancelled: " + owner.get());
        for (int i = 0; i < 4; i++) check(f.library.stored(f.chapter.id, i) == null, "no row left for " + i);
        f.gemini.delay(null, null);
        check("Một.".equals(window(f, 0)), "every claim was released");
    }

    private static void windowReservesItsWholeCost() {
        Fixture f = passages(4);
        f.context.getSharedPreferences("reader", 0).edit()
                .putString("budget", Double.toString(Translator.estimateCost(2300))).apply();
        expectPassages("E104", () -> window(f, 0), "window over budget");
        check(f.gemini.calls() == 0, "no request beyond the budget");
        check(f.library.stored(f.chapter.id, 1) == null, "later passages are not blocked by the budget");
    }

    private static void damagedPassageIsRepeatedOnceAlone() {
        Fixture f = passages(4);
        f.gemini.thenReply("[\"Một.\",\"" + GARBLED + "\",\"Ba.\",\"Bốn.\"]");
        f.gemini.thenReply("[\"Hai.\"]");
        check("Một.".equals(window(f, 0)), "good passage returned");
        check("Hai.".equals(text(f, 1)) && "Bốn.".equals(text(f, 3)), "damaged passage replaced, others kept");
        check(f.gemini.calls() == 2 && f.library.usageRecords == 2, "exactly one paid repeat");
        check(!f.gemini.prompts.get(1).contains("\"cx"), "repeat sends only the damaged passage");
    }

    private static void damagedTwiceOrRetryDisabledFails() {
        Fixture f = passages(2);
        f.gemini.reply("[\"" + GARBLED + "\",\"" + GARBLED + "\"]");
        expectPassages("E105", () -> window(f, 0), "damaged twice");
        check(f.gemini.calls() == 2, "never more than one repeat");
        check(f.library.stored(f.chapter.id, 0).text == null, "damaged text is never stored");
        check(f.library.stored(f.chapter.id, 1) == null, "one error is enough to stop");

        Fixture off = passages(1);
        off.context.getSharedPreferences("settings", 0).edit().putBoolean("autoRetryTranslation", false).apply();
        off.gemini.reply("[\"" + GARBLED + "\"]");
        expectPassages("E105", () -> window(off, 0), "retry disabled");
        check(off.gemini.calls() == 1, "the user's retry setting is respected");

        Fixture quota = passages(2);
        quota.gemini.thenReply("[\"Một.\",\"" + GARBLED + "\"]");
        quota.gemini.thenFailure("E110");
        check("Một.".equals(window(quota, 0)), "good passage survives a refused repeat");
        check(quota.library.stored(quota.chapter.id, 1) == null, "damaged passage stays untranslated");
    }

    private static void editOfDamagedPassageWins() throws Exception {
        Fixture f = passages(2);
        f.gemini.reply("[\"Một.\",\"" + GARBLED + "\"]");
        f.context.getSharedPreferences("settings", 0).edit().putBoolean("autoRetryTranslation", false).apply();
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        f.gemini.delay(entered, release);
        AtomicReference<Object> owner = new AtomicReference<>();
        Thread one = start(f, 0, null, true, owner);
        check(entered.await(5, TimeUnit.SECONDS), "window started");
        f.translator.edit(f.book, f.chapter, 1, "Tay hai.");
        release.countDown();
        one.join(5000);
        Library.Translation row = f.library.stored(f.chapter.id, 1);
        check("done".equals(row.state) && "Tay hai.".equals(row.text), "edit is not marked failed: " + row.state);
    }

    private static void contextReachesTranslatedPreviousChapter() {
        Fixture f = passages(1);
        Library.ChapterRow before = new Library.ChapterRow();
        before.id = 6;
        before.sourceRevision = "source-0";
        f.library.chapterText(before, "Earlier chapter ending.");
        f.library.previousChapter(f.chapter, before);
        f.gemini.reply("[\"Một.\"]");
        window(f, 0);
        check(!f.gemini.prompts.get(0).contains("Earlier chapter ending."), "untranslated chapter adds nothing");
        f.library.seed(before.id, 0, "done", "Kết chương trước.", null);
        retranslatePassage(f, 0);
        check(f.gemini.prompts.get(1).contains("Earlier chapter ending.")
                && f.gemini.prompts.get(1).contains("Kết chương trước."), "translated ending is sent as context");
    }

    private static void glossaryChangeKeepsSavedTranslations() {
        Fixture f = passages(4);
        f.library.seed(f.chapter.id, 0, "done", "Cũ một.", null);
        f.library.seed(f.chapter.id, 2, "done", "Cũ ba.", null);
        f.library.glossaryRevision = 1;
        check("Cũ một.".equals(text(f, 0)), "saved text stays visible");
        check("Cũ một.".equals(call(f, false)) && f.gemini.prompts.isEmpty(), "saved text is not paid for again");
        f.gemini.reply("[\"Mới hai.\"]");
        window(f, 1);
        check("Mới hai.".equals(text(f, 1)) && "Cũ ba.".equals(text(f, 2)), "a window ends at saved text");
        check(f.gemini.prompts.get(0).contains("Cũ một."), "saved text still serves as context");

        f.gemini.reply("not json");
        expectPassages(ErrorCodes.E105, () -> retranslatePassage(f, 0), "failed retranslation");
        check("Cũ một.".equals(text(f, 0)), "a failed retranslation keeps the saved text");
        f.gemini.reply("[\"Mới một.\"]");
        retranslatePassage(f, 0);
        check("Mới một.".equals(text(f, 0)), "an explicit retranslation uses the new glossary");
        f.library.glossaryRevision = 0;
        check("Cũ một.".equals(text(f, 0)), "going back restores the earlier text");
    }

    private static void lostQuotesAreRestoredOnlyWhenCertain() {
        check("“...Đồ khốn.”".equals(TranslationCheck.restoreQuotes("“…Bastard.”", "‘...Đồ khốn.’")),
                "single quotes around the whole line are replaced, not doubled");
        check("“'A' và 'B'”".equals(TranslationCheck.restoreQuotes("“'A' and 'B'”", "'A' và 'B'")),
                "quoted terms inside a line are kept");
        check("“Chào.”".equals(TranslationCheck.restoreQuotes("“Hello.”", "Chào.")), "whole spoken line");
        check("\"Chào.\"".equals(TranslationCheck.restoreQuotes("\"Hello.\"", "Chào.")), "source quote style is kept");
        for (String kept : new String[]{"“Chào.”", "\"Chào.\"", "– Chào.", "«Chào.»"})
            check(kept.equals(TranslationCheck.restoreQuotes("“Hello.”", kept)), "already marked: " + kept);
        check("Chào, anh nói.".equals(TranslationCheck.restoreQuotes("“Hello,” he said.", "Chào, anh nói.")),
                "mixed narration is left alone");
        check("A, B, C.".equals(TranslationCheck.restoreQuotes("“A,” said B, “C.”", "A, B, C.")),
                "two spoken parts are left alone");
    }

    private static void garbledDetectionSparesNamesAndSounds() {
        check(TranslationCheck.garbled("x", GARBLED), "damaged text is detected");
        check(!TranslationCheck.garbled("x", "Hừm... Ừm, Áaaaa! Đ-đúng rồi, ngoằn ngoèo, quỳnh quýt, khuỷu tay, nguệch ngoạc."),
                "sounds and rare syllables are valid");
        check(!TranslationCheck.garbled("Zoë met Zoë and Fëanor.", "Zoë gặp Zoë, rồi Zoë gặp Fëanor."),
                "names copied from the source are valid");
        check(!TranslationCheck.garbled("x", "Tiếng cóót két vang lên."), "one odd word is tolerated");
    }
}
