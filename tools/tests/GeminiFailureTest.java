package vn.readit;

/**
 * Desktop regression test for Gemini failure classification. No network, context or key is
 * touched; only the pure classification helpers are exercised.
 */
public final class GeminiFailureTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void checkStatus(String expected, int status, String body) {
        String actual = Gemini.classifyHttpStatus(status, body);
        check(expected.equals(actual), "HTTP " + status + ": expected " + expected + ", got " + actual);
    }

    public static void main(String[] args) {
        // HTTP status classification.
        checkStatus("E104", 429, "");
        checkStatus("E104", 429, "RESOURCE_EXHAUSTED quota");
        checkStatus("E102", 401, "");
        checkStatus("E102", 403, "PERMISSION_DENIED");
        checkStatus("E107", 403, "request blocked by safety");
        checkStatus("E102", 400, "API_KEY_INVALID");
        checkStatus("E102", 400, "API key not valid");
        checkStatus("E107", 400, "blocked by safety");
        checkStatus("E105", 400, "Invalid JSON payload");
        checkStatus("E103", 408, "");
        checkStatus("E103", 504, "");
        checkStatus("E109", 404, "model not found");
        checkStatus("E106", 500, "internal");
        checkStatus("E106", 503, "overloaded");
        checkStatus("E105", 413, "too large");
        checkStatus("E999", 200, "");

        // finishReason classification.
        check(Gemini.finishErrorCode("STOP") == null, "STOP is complete");
        check(Gemini.finishErrorCode("") == null, "missing finishReason is accepted");
        check("E107".equals(Gemini.finishErrorCode("SAFETY")), "SAFETY blocked");
        check("E107".equals(Gemini.finishErrorCode("PROHIBITED_CONTENT")), "prohibited blocked");
        check("E107".equals(Gemini.finishErrorCode("RECITATION")), "recitation blocked");
        check("E105".equals(Gemini.finishErrorCode("MAX_TOKENS")), "truncated output malformed");
        check("E105".equals(Gemini.finishErrorCode("MALFORMED_FUNCTION_CALL")), "malformed function");

        // Failure carries both `sent` and a stable raw code; uncertain is only E108 after send.
        Gemini.Failure retryable = new Gemini.Failure("E101", "offline", false);
        check(!retryable.uncertain(), "pre-send network failure is not uncertain");
        check("E101".equals(ErrorCodes.code(retryable)), "network failure code");
        Gemini.Failure timeout = new Gemini.Failure("E103", "timeout", false);
        check(!timeout.uncertain(), "connect timeout before writing is not uncertain");
        Gemini.Failure uncertain = new Gemini.Failure("E108", "uncertain", true);
        check(uncertain.uncertain(), "post-send failure is uncertain");
        check("E108".equals(ErrorCodes.code(uncertain)), "uncertain failure code");
        Gemini.Failure quota = new Gemini.Failure("E104", "quota", true);
        check(quota.sent && !quota.uncertain(), "429 was sent but outcome is not uncertain");
        check("E104".equals(ErrorCodes.code(quota)), "quota failure code");
        check(Gemini.isTimeout(new java.net.SocketTimeoutException("read timed out")), "socket timeout");
        check(!Gemini.isTimeout(new java.io.IOException("offline")), "plain io is not timeout");

        System.out.println("GeminiFailureTest: ALL PASS");
    }
}
