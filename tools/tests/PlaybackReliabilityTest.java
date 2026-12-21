package vn.readit;

import java.io.IOException;

/**
 * Desktop regression tests for Playback/SpeechStream pure helpers: bounded prefetch window,
 * error-code fallbacks and chunk position metadata. No Android service or AudioTrack is created.
 */
public final class PlaybackReliabilityTest {
    private static final int RATE = 24000;

    private static final class CodedFailure extends IOException implements ErrorCodes.Coded {
        final String code;

        CodedFailure(String code) {
            super(code);
            this.code = code;
        }

        @Override public String errorCode() {
            return code;
        }
    }

    public static void main(String[] args) {
        prefetchWindowIsBoundedToThreeAhead();
        prefetchWindowHandlesEdges();
        prefetchStopsOnErrorsAndUsesCachedTextOffline();
        explicitRetrySkipsCompletedAndPendingPassages();
        storedE106RecoversOnPlayOnly();
        resumeAfterRetryOnlyMatchesCurrentUnpausedBlockingPassage();
        narrationErrorsKeepCodedAndE20xCodes();
        narrationErrorsUseFallbackForUnclassifiedFailures();
        engineErrorsUseE201OrE202Fallbacks();
        durationsUseSplitPassages();
        waveformSpansUsePassageDurations();
        mapSeekScalesAndClampsToTargetView();
        chunkCarriesPassageStartWithoutBreakingOldSignature();
        audioFocusRulesPauseResumeAndNeverAbandonOnTransientLoss();
        autoStartOnlyWhenForegroundOrUiVisible();
        blockedResumeCarriesAcrossErrorGeneration();
        speechStreamDrainWaitsForAudioOrStall();
        asyncApplyOnlyWhenGenerationCurrent();
        destroyCancelsPendingMainApply();
        engineLeaseReleasedOnlyAfterProducerUse();
        stopRacingInstallHandleDoesNotLeakUse();
        System.out.println("PlaybackReliabilityTest: ALL PASS");
    }

    private static void prefetchWindowIsBoundedToThreeAhead() {
        check(Playback.prefetchEnd(0, 10, 3) == 3, "anchor 0 must prefetch passages 1..3");
        check(Playback.prefetchEnd(2, 10, 3) == 5, "anchor 2 must prefetch passages 3..5");
        check(Playback.prefetchEnd(8, 10, 3) == 9, "tail window must clamp at last passage");
        check(Playback.prefetchEnd(9, 10, 3) == 9, "last passage has no passage ahead");
    }

    private static void prefetchWindowHandlesEdges() {
        check(Playback.prefetchEnd(-1, 10, 3) == -1, "negative anchor is ignored");
        check(Playback.prefetchEnd(0, 0, 3) == -1, "empty chapter has no window");
        check(Playback.prefetchEnd(10, 10, 3) == -1, "out-of-range anchor is ignored");
        check(Playback.prefetchEnd(0, 10, 0) == 0, "zero ahead keeps the anchor as end");
        check(Playback.prefetchEnd(0, 10, -5) == 0, "negative ahead is clamped to the anchor");
    }

    private static void prefetchStopsOnErrorsAndUsesCachedTextOffline() {
        check(Playback.prefetchAction("failed", null, ErrorCodes.E108, true)
                == Playback.PREFETCH_STOP, "failed translation must stop prefetch");
        check(Playback.prefetchAction("ambiguous", null, ErrorCodes.E108, true)
                == Playback.PREFETCH_STOP, "legacy ambiguous must stop prefetch");
        check(Playback.prefetchAction("failed", "old text", ErrorCodes.E101, true)
                == Playback.PREFETCH_STOP, "a failed row stops even with preserved text");
        check(Playback.prefetchAction("done", "cached", null, false)
                == Playback.PREFETCH_SKIP, "cached text must be used without network");
        check(Playback.prefetchAction("failed", "cached", null, false)
                == Playback.PREFETCH_SKIP, "cached text is skipped without network");
        check(Playback.prefetchAction("", null, null, false)
                == Playback.PREFETCH_STOP, "offline missing translation must not request");
        check(Playback.prefetchAction("", null, null, true)
                == Playback.PREFETCH_TRANSLATE, "online missing translation is prefetched");
        check(Playback.prefetchAction("pending", null, null, true)
                == Playback.PREFETCH_STOP, "in-flight pending request is not duplicated");
        check(Playback.prefetchAction("failed", null, ErrorCodes.E106, true)
                == Playback.PREFETCH_STOP, "exhausted E106 must stop prefetch reattempts");
    }

    private static void storedE106RecoversOnPlayOnly() {
        check(Playback.recoverableOnPlay(ErrorCodes.E106),
                "stored E106 recovers on explicit user Play");
        check(Playback.recoverableOnPlay("e106"), "stored code is normalized");
        for (String code : new String[]{ErrorCodes.E101, ErrorCodes.E102, ErrorCodes.E103,
                ErrorCodes.E104, ErrorCodes.E105, ErrorCodes.E107, ErrorCodes.E108, ErrorCodes.E999,
                null, "", "unknown"}) {
            check(!Playback.recoverableOnPlay(code),
                    "only E106 may recover on Play, not " + code);
        }
    }

    private static void resumeAfterRetryOnlyMatchesCurrentUnpausedBlockingPassage() {
        check(Playback.resumeAfterRetry(4, 7, 4, 7, 4, 7, false),
                "matching current blocking passage resumes");
        check(!Playback.resumeAfterRetry(4, 7, 4, 7, 4, 7, true),
                "paused playback must not resume");
        check(!Playback.resumeAfterRetry(4, 7, 4, 8, 4, 8, false),
                "retry of another passage must not resume");
        check(!Playback.resumeAfterRetry(4, 7, 4, 7, 4, 8, false),
                "user moved to another passage must cancel resume");
        check(!Playback.resumeAfterRetry(4, 7, 5, 7, 5, 7, false),
                "retry from a newer session must not resume the old one");
        check(!Playback.resumeAfterRetry(4, 7, 4, 7, 5, 7, false),
                "stop/seek generation change cancels resume");
        check(!Playback.resumeAfterRetry(-1, -1, 4, 7, 4, 7, false),
                "no blocked passage marker means no resume");
        check(!Playback.resumeAfterRetry(4, -1, 4, 7, 4, 7, false),
                "missing blocked passage index means no resume");
    }

    private static void explicitRetrySkipsCompletedAndPendingPassages() {
        check(Playback.skipExplicitRetry(translation("done", "finished"), false),
                "Retry must not re-request a completed passage");
        check(!Playback.skipExplicitRetry(translation("done", "finished"), true),
                "manual Retranslate action still allows a fresh request");
        check(!Playback.skipExplicitRetry(translation("done", null), false),
                "a broken done row without text may be retried");
        check(!Playback.skipExplicitRetry(translation("failed", "old text"), false),
                "a failed row with preserved text can be explicitly retried");
        check(!Playback.skipExplicitRetry(translation("failed", null), false),
                "a failed row without text can be explicitly retried");
        check(!Playback.skipExplicitRetry(translation("ambiguous", null), false),
                "legacy ambiguous can be explicitly retried");
        check(Playback.skipExplicitRetry(translation("pending", "old text"), false),
                "Retry must not duplicate an in-flight request");
        check(Playback.skipExplicitRetry(translation("pending", null), true),
                "manual retranslate must not duplicate an in-flight request");
        check(!Playback.skipExplicitRetry(null, false),
                "missing row has nothing completed to skip");
    }

    private static Library.Translation translation(String state, String text) {
        Library.Translation row = new Library.Translation();
        row.state = state;
        row.text = text;
        return row;
    }

    private static void narrationErrorsKeepCodedAndE20xCodes() {
        check(ErrorCodes.E203.equals(Playback.narrationFailureCode(
                new CodedFailure(ErrorCodes.E203), ErrorCodes.E204)),
                "an exception that already carries E203 must keep it");
        check(ErrorCodes.E204.equals(Playback.narrationFailureCode(
                new IOException("AudioTrack write failed: -6"), ErrorCodes.E203)),
                "audio failures must map to E204");
        check(ErrorCodes.E303.equals(Playback.narrationFailureCode(
                new IOException("sqlite storage failure"), ErrorCodes.E203)),
                "storage failures keep E303 instead of being masked as synthesis");
    }

    private static void narrationErrorsUseFallbackForUnclassifiedFailures() {
        check(ErrorCodes.E203.equals(Playback.narrationFailureCode(
                new IOException("opaque synthesis failure"), ErrorCodes.E203)),
                "unclassified stream failures fall back to E203");
        check(ErrorCodes.E204.equals(Playback.narrationFailureCode(
                new RuntimeException("opaque"), ErrorCodes.E204)),
                "unclassified track failures fall back to E204");
        check(ErrorCodes.E999.equals(Playback.narrationFailureCode(
                new RuntimeException("opaque"), "not-a-code")),
                "an invalid fallback normalizes to E999 rather than raw text");
    }

    private static void engineErrorsUseE201OrE202Fallbacks() {
        check(ErrorCodes.E201.equals(Playback.ensureEngineFailureCode(
                new IOException("Voice not installed: turbo/voice"))),
                "missing voice/install must map to E201");
        check(ErrorCodes.E202.equals(Playback.ensureEngineFailureCode(
                new IOException("Could not start narration."))),
                "engine initialization failures must map to E202");
        check(ErrorCodes.E202.equals(Playback.ensureEngineFailureCode(
                new IOException("opaque init failure"))),
                "unclassified engine failures fall back to E202");
        check(ErrorCodes.E303.equals(Playback.ensureEngineFailureCode(
                new IOException("sqlite disk failure"))),
                "storage failures keep E303");
        check(ErrorCodes.E203.equals(Playback.ensureEngineFailureCode(
                new CodedFailure(ErrorCodes.E203))),
                "a pre-classified E20x code is preserved");
    }

    private static void durationsUseSplitPassages() {
        String longWord = "a".repeat(655);
        check(Durations.textDuration(longWord) == 35750 + 700,
                "long word splits into two passages for duration, got " + Durations.textDuration(longWord));
        String text = "a".repeat(300) + "\n\n" + "a".repeat(300) + "\n\n" + "a".repeat(300);
        check(Passages.split(text).size() == 2, "three paragraphs group into two passages");
        long firstPassage = Durations.textDuration(Passages.split(text).get(0));
        check(firstPassage == 33110,
                "first passage groups the first two paragraphs including separator, got " + firstPassage);
        check(Durations.positionInChapter(text, 1, 0, 0) == firstPassage,
                "resume passage index counts split passages");
        check(Durations.positionInChapter(text, 1, 0, 500) == firstPassage + 500,
                "resume offset is kept inside the indexed passage");
        check(Durations.positionInChapter(text, 0, 1, 0) == 16500,
                "sentence index counts sentences inside one split passage");
    }

    private static void mapSeekScalesAndClampsToTargetView() {
        String original = "a".repeat(100);
        Reading.View shortView = Reading.build(original, "Ngắn.", Reading.VIETNAMESE);
        int sentenceMs = 700;
        int[] end = Playback.seekPositionInView(shortView, 5500, 5500);
        check(end[0] == 0 && end[1] == sentenceMs,
                "short translated passage clamps offset to last sentence: " + end[0] + "," + end[1]);
        int[] over = Playback.seekPositionInView(shortView, 99999, 5500);
        check(over[0] == 0 && over[1] == sentenceMs,
                "oversized local offset clamps to last sentence: " + over[0] + "," + over[1]);
        int[] start = Playback.seekPositionInView(shortView, 0, 5500);
        check(start[0] == 0 && start[1] == 0, "zero fraction maps to sentence start");

        Reading.View two = Reading.build(original, "Một câu dài hơn. Hai câu dài hơn.",
                Reading.VIETNAMESE);
        long first = Math.max(700, "Một câu dài hơn.".length() * 55L);
        long second = Math.max(700, "Hai câu dài hơn.".length() * 55L);
        long scaled = Math.round((first + second) * 0.5);
        int[] middle = Playback.seekPositionInView(two, 5500, 11000);
        if (scaled < first) {
            check(middle[0] == 0 && middle[1] == scaled, "half fraction stays in first sentence");
        } else {
            check(middle[0] == 1 && middle[1] == scaled - first,
                    "half fraction scales to translated sentence timeline");
        }
    }

    private static void waveformSpansUsePassageDurations() {
        java.util.List<String> passages = java.util.List.of("a".repeat(100), "b".repeat(300));
        int[] first = Waveform.passageBarSpan(passages, 0, 40);
        check(first[0] == 0 && first[1] == 10,
                "first passage covers its 25% duration span: " + first[0] + "," + first[1]);
        int[] second = Waveform.passageBarSpan(passages, 1, 40);
        check(second[0] == 10 && second[1] == 40,
                "second passage starts at first span end: " + second[0] + "," + second[1]);
    }

    private static void chunkCarriesPassageStartWithoutBreakingOldSignature() {
        short[] pcm = new short[RATE / 10];
        SpeechStream.Chunk old = new SpeechStream.Chunk(pcm, RATE, 2, 1, 350, null);
        check(old.passageStartMs == 350, "old constructor defaults passage start to sentence offset");
        check(old.bytes() == pcm.length * 2, "chunk byte count");
        check(old.durationMs() == 100, "chunk duration");
        SpeechStream.Chunk explicit = new SpeechStream.Chunk(pcm, RATE, 2, 1, 350, null, 1200);
        check(explicit.passageStartMs == 1200, "new constructor carries the passage start offset");
    }

    private static void audioFocusRulesPauseResumeAndNeverAbandonOnTransientLoss() {
        int loss = android.media.AudioManager.AUDIOFOCUS_LOSS;
        int transientLoss = android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT;
        int duck = android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK;
        int gain = android.media.AudioManager.AUDIOFOCUS_GAIN;
        check(Playback.focusAction(loss, true, false, false) == Playback.FOCUS_PAUSE_ABANDON,
                "permanent focus loss pauses and abandons focus");
        check(Playback.focusAction(loss, true, true, false) == Playback.FOCUS_NONE,
                "permanent loss while already paused does nothing");
        check(Playback.focusAction(transientLoss, true, false, false) == Playback.FOCUS_PAUSE_KEEP,
                "transient focus loss pauses but keeps focus for GAIN");
        check(Playback.focusAction(duck, true, false, false) == Playback.FOCUS_PAUSE_KEEP,
                "duck loss pauses while keeping the focus request");
        check(Playback.focusAction(transientLoss, true, true, false) == Playback.FOCUS_NONE,
                "transient loss while paused must not overwrite pause state");
        check(Playback.focusAction(gain, true, true, true) == Playback.FOCUS_RESUME,
                "GAIN resumes a focus-paused session");
        check(Playback.focusAction(gain, true, true, false) == Playback.FOCUS_NONE,
                "GAIN without a focus pause must not resume a user pause");
        check(Playback.focusAction(gain, true, false, true) == Playback.FOCUS_NONE,
                "GAIN while playing must not start another session");
        check(Playback.focusAction(gain, false, false, true) == Playback.FOCUS_NONE,
                "GAIN after stop must not resume");
    }

    private static void autoStartOnlyWhenForegroundOrUiVisible() {
        check(Playback.mayAutoStart(true, false), "foreground service may auto-start");
        check(Playback.mayAutoStart(false, true), "visible UI may auto-start");
        check(Playback.mayAutoStart(true, true), "foreground service with visible UI may auto-start");
        check(!Playback.mayAutoStart(false, false),
                "background service with no visible UI must publish ready instead of auto-starting");
    }

    private static void blockedResumeCarriesAcrossErrorGeneration() {
        check(Playback.carriedBlockedGen(5, 3, 5, 6) == 6,
                "missing passage marker follows the generation bump of error()");
        check(Playback.carriedBlockedGen(4, 3, 5, 6) == 4,
                "stale marker must not be rewritten");
        check(Playback.carriedBlockedGen(5, -1, 5, 6) == 5,
                "no blocked passage keeps the marker inactive");
    }

    private static void speechStreamDrainWaitsForAudioOrStall() {
        check(SpeechStream.audioDrained(100, 100, 0), "head at written frame is drained");
        check(SpeechStream.audioDrained(120, 100, 0), "head past written frame is drained");
        check(!SpeechStream.audioDrained(50, 100, 2000),
                "audio still progressing within the 2s grace is not drained");
        check(SpeechStream.audioDrained(50, 100, 2001),
                "stalled playback head ends the stream after the 2s grace");
    }

    private static void asyncApplyOnlyWhenGenerationCurrent() {
        int[] applied = {0};
        check(!Playback.applyIfCurrentGeneration(3, 4, () -> applied[0]++),
                "a stale worker result must not apply after a newer generation starts");
        check(applied[0] == 0, "the stale apply callback must not run");
        check(Playback.applyIfCurrentGeneration(4, 4, () -> applied[0]++),
                "the current generation applies in its main-thread step");
        check(applied[0] == 1, "the current apply callback runs exactly once");
    }

    private static void destroyCancelsPendingMainApply() {
        int[] applied = {0};
        int generation = 12;
        check(Playback.applyIfCurrentGeneration(12, generation, () -> applied[0]++),
                "a pending chapter apply runs while its generation is current");
        check(applied[0] == 1, "current apply runs exactly once");
        // onDestroy bumps generation before the posted main-thread apply can run.
        int destroyedGeneration = generation + 1;
        check(!Playback.applyIfCurrentGeneration(12, destroyedGeneration, () -> applied[0]++),
                "onDestroy's generation bump must cancel a pending posted apply");
        check(applied[0] == 1, "a pending apply after destroy must not touch playback state");
    }

    private static void engineLeaseReleasedOnlyAfterProducerUse() {
        Playback.EngineLeaseGate busy = new Playback.EngineLeaseGate();
        check(busy.acquireUse(), "a producer can acquire a fresh engine handle");
        check(busy.acquireUse(), "nested producer uses are reference counted");
        check(!busy.retire(), "main retiring the handle must wait for producer uses");
        check(!busy.released(), "underlying lease stays open while a producer still uses the engine");
        check(!busy.acquireUse(), "a retired handle cannot be acquired for new work");
        check(!busy.releaseUse(), "dropping one of two uses does not release yet");
        check(!busy.released(), "lease is still held by the remaining use");
        check(busy.releaseUse(), "dropping the last use releases the retired lease exactly once");
        check(busy.released(), "lease release is observable after producer exit");
        check(!busy.releaseUse(), "an extra release does not release twice");
        check(!busy.retire(), "an extra retire does not release twice");

        Playback.EngineLeaseGate idle = new Playback.EngineLeaseGate();
        check(idle.retire(), "retiring an idle handle releases it immediately");
        check(idle.released(), "idle retire marks the lease released");
        check(!idle.acquireUse(), "a retired idle handle cannot be re-acquired");
    }

    private static void stopRacingInstallHandleDoesNotLeakUse() {
        Playback.EngineLeaseGate stale = new Playback.EngineLeaseGate();
        check(!Playback.installHandleUse(stale, 5, 6),
                "an install whose generation was superseded acquires no producer use");
        check(stale.retire(), "a stale installed handle retires and releases its lease immediately");
        check(stale.released(), "stale install leaves no leaked use behind");

        Playback.EngineLeaseGate raced = new Playback.EngineLeaseGate();
        check(Playback.installHandleUse(raced, 7, 7),
                "a current-generation install acquires one producer use");
        // Stop bumps the generation and retires the handle while the producer still holds its use.
        check(!raced.retire(), "stop cannot release the lease while the installed use is held");
        boolean cancelled = 7 != 8;
        if (cancelled) check(raced.releaseUse(), "producer finally releases the install use on stop");
        check(cancelled && raced.released(), "stop racing install releases the model lease exactly once");
        check(!raced.releaseUse(), "no second release occurs after the race");
        check(!raced.acquireUse(), "the stopped handle cannot be acquired again");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
