package vn.readit;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.concurrent.TimeoutException;

/**
 * Desktop regression test for ErrorCodes classification, persistence mapping and safe messages.
 * Compile with a stub or real Library.Translation; no Android runtime or network is used.
 */
public final class ErrorCodesTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void checkCode(String expected, Throwable error, String label) {
        String actual = ErrorCodes.code(error);
        check(expected.equals(actual), label + ": expected " + expected + ", got " + actual);
        check(actual.matches("E[0-9]{3}"), label + ": raw code only, got " + actual);
    }

    private static Library.Translation row(String state, String text, String errorCode) {
        Library.Translation row = new Library.Translation();
        row.state = state;
        row.text = text;
        row.errorCode = errorCode;
        return row;
    }

    public static void main(String[] args) {
        // Translation row mapping.
        check(ErrorCodes.translation(null) == null, "null row has no error");
        check(ErrorCodes.translation(row("done", "translated", null)) == null, "done row has no error");
        check(ErrorCodes.translation(row("pending", null, null)) == null, "pending row has no error");
        check("E108".equals(ErrorCodes.translation(row("ambiguous", null, null))),
                "legacy ambiguous row must report E108");
        check("E108".equals(ErrorCodes.translation(row("ambiguous", "old manual", null))),
                "legacy ambiguous row with preserved text still reports E108");
        check("E101".equals(ErrorCodes.translation(row("failed", null, "E101"))),
                "new failed row keeps its stored code");
        check("E105".equals(ErrorCodes.translation(row("failed", "old manual", "E105"))),
                "new failed row with preserved text keeps its code");
        check("E999".equals(ErrorCodes.translation(row("failed", null, null))),
                "failed row without a code falls back to E999");
        check("E104".equals(ErrorCodes.translation(row("failed", null, "e104"))),
                "stored code is normalized");
        check("E108".equals(ErrorCodes.translation(row("failed", null, "E108"))),
                "uncertain new failure reports E108");
        check("E102".equals(ErrorCodes.translation(row("failed:E102", null, null))),
                "encoded failed state is accepted defensively");
        check(ErrorCodes.translationMessage(row("done", "x", null)) == null,
                "no message for a done row");
        check(ErrorCodes.message(ErrorCodes.E108).equals(ErrorCodes.translationMessage(row("ambiguous", null, null))),
                "legacy ambiguous message matches E108");

        // General failure classification, always a raw code.
        checkCode("E999", null, "null");
        checkCode("E999", new RuntimeException("unexpected"), "unknown runtime");
        checkCode("E101", new UnknownHostException("example.invalid"), "unknown host");
        checkCode("E101", new IOException("offline"), "plain network io");
        checkCode("E101", new IOException("connection reset"), "connection reset");
        checkCode("E103", new SocketTimeoutException("read timed out"), "socket timeout");
        checkCode("E103", new TimeoutException("slow"), "timeout");
        checkCode("E105", new IllegalArgumentException("malformed JSON"), "malformed json message");
        checkCode("E108", new IOException("Translation may have been sent but did not finish. Retry this passage."),
                "uncertain message");
        checkCode("E106", new IOException("Gemini is temporarily unavailable"), "service unavailable");
        checkCode("E107", new IOException("blocked by safety policy"), "blocked");
        checkCode("E110", new IOException("quota exceeded"), "quota");
        checkCode("E104", new IOException("monthly budget reached"), "budget");
        checkCode("E102", new IOException("Add a Gemini API key in Settings"), "missing key message");
        checkCode("E201", new IOException("The narration model is missing"), "model missing");
        checkCode("E202", new IOException("Could not start narration"), "init");
        checkCode("E203", new IOException("Narration failed for this passage"), "synthesis");
        checkCode("E204", new IOException("Could not play the audio"), "audio");
        checkCode("E301", new IOException("Could not load the story. Check the link and connection."), "fetch");
        checkCode("E302", new IOException("This story is invalid or incomplete."), "invalid story");
        checkCode("E303", new IOException("No space left on storage"), "storage");
        checkCode("E102", new IOException("invalid key"), "invalid key");
        checkCode("E203", new IOException("E203 synthesis failed"), "prefixed code in message");

        // Coded exceptions keep their raw code, even through a wrapper cause.
        checkCode("E105", new ErrorCodes.Failure("E105", "minimal"), "ErrorCodes.Failure");
        checkCode("E105", new ErrorCodes.Failure("E105", "minimal"), "ErrorCodes.Failure again");
        checkCode("E104", new IOException("wrapper", new ErrorCodes.Failure("E104", "quota")),
                "coded cause is unwrapped");
        checkCode("E108", new Gemini.Failure("E108", "uncertain", true), "Gemini uncertain");
        checkCode("E109", new Gemini.Failure("E109", "translation model not found", true),
                "Gemini translation model missing");
        checkCode("E101", new Gemini.Failure("E101", "offline", false), "Gemini pre-send network");
        checkCode("E103", new Gemini.Failure("E103", "timeout", false), "Gemini pre-send timeout");
        checkCode("E105", new Translator.PassagesException("E105", "minimal"), "Translator coded exception");
        checkCode("E999", new Translator.PassagesException("legacy message only"), "legacy exception code");

        // Messages are short, single-line, English and never echo raw provider output.
        String[] all = {
                ErrorCodes.E101, ErrorCodes.E102, ErrorCodes.E103, ErrorCodes.E104, ErrorCodes.E110,
                ErrorCodes.E105, ErrorCodes.E106, ErrorCodes.E107, ErrorCodes.E108, ErrorCodes.E109,
                ErrorCodes.E201, ErrorCodes.E202, ErrorCodes.E203, ErrorCodes.E204,
                ErrorCodes.E205, ErrorCodes.E206, ErrorCodes.E207,
                ErrorCodes.E301, ErrorCodes.E302, ErrorCodes.E303, ErrorCodes.E999};
        for (String code : all) {
            String message = ErrorCodes.message(code);
            check(message != null && !message.isEmpty(), code + " needs a message");
            check(!message.contains("\n") && !message.contains("http") && message.length() <= 110,
                    code + " message must be minimal: " + message);
            check(ErrorCodes.isKnown(code), code + " is known");
            check(code.equals(ErrorCodes.normalize(code)), code + " normalizes");
        }
        check(ErrorCodes.message("not-a-code").equals(ErrorCodes.message(ErrorCodes.E999)),
                "unknown code maps to E999 message");
        check(ErrorCodes.message("e101").equals(ErrorCodes.message(ErrorCodes.E101)),
                "messages accept lower-case codes");
        System.out.println("ErrorCodesTest: ALL PASS");
    }
}
