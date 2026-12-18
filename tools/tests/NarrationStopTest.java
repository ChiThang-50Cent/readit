package vn.readit;

/**
 * Desktop regression test for the position reported after production stops at a passage with a
 * missing translation. Playback itself is not instantiated, so no Android service or audio is used.
 */
public final class NarrationStopTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void checkPosition(long[] actual, int passage, int sentence, long offset, String label) {
        check(actual.length == 3, label + ": expected passage/sentence/offset");
        check(actual[0] == passage, label + ": passage expected " + passage + ", got " + actual[0]);
        check(actual[1] == sentence, label + ": sentence expected " + sentence + ", got " + actual[1]);
        check(actual[2] == offset, label + ": offset expected " + offset + ", got " + actual[2]);
    }

    public static void main(String[] args) {
        checkPosition(Playback.missingPassagePosition(4, 1, 0, 0), 4, 0, 0,
                "later missing passage must stop at its start");
        checkPosition(Playback.missingPassagePosition(3, 1, 2, 1500), 3, 0, 0,
                "later missing passage must not replay the previous passage");
        checkPosition(Playback.missingPassagePosition(2, 2, 3, 700), 2, 3, 700,
                "first passage failure must keep the requested sentence and offset");
        checkPosition(Playback.missingPassagePosition(0, 0, -1, -5), 0, 0, 0,
                "invalid first position is clamped");
        System.out.println("NarrationStopTest: ALL PASS");
    }
}
