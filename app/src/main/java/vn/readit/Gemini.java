package vn.readit;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.security.KeyStore;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.HttpsURLConnection;

/**
 * Gemini 3.5 Flash-Lite client. The API key is entered by the user and encrypted with an
 * Android Keystore AES-GCM key; it is never written to logs or exported.
 */
final class Gemini {
    static final String MODEL = "gemini-3.5-flash-lite";
    private static final String ALIAS = "readit-gemini";
    // Structured output with paragraph-aligned strings can be slow on a bad mobile link. Give
    // the request enough time to finish once it has been paid for; cancellation still stops
    // waiting in the caller because Request runs on a worker and the future is polled.
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 120000;
    private static final int ERROR_BODY_LIMIT = 8192;
    private static final int RESPONSE_BODY_LIMIT = 2_000_000;
    // Only refusals that did no work are retried automatically: a confirmed transient 5xx, or a rate
    // limit whose announced wait is short. One initial attempt plus two bounded retries never
    // duplicates an uncertain, timed-out, auth or malformed outcome.
    static final int MAX_HTTP_ATTEMPTS = 3;
    static final long RETRY_BASE_DELAY_MS = 1000L;
    static final long RETRY_MAX_DELAY_MS = 60_000L;
    private static final long RETRY_WAIT_SLICE_MS = 50L;
    private static final Pattern RETRY_DELAY =
            Pattern.compile("\"retryDelay\"\\s*:\\s*\"([0-9]{1,12})(\\.[0-9]+)?s\"");
    private static final String ENDPOINT =
            "https://generativelanguage.googleapis.com/v1beta/models/" + MODEL + ":generateContent";

    static final class Failure extends IOException implements ErrorCodes.Coded {
        final boolean sent;
        final String code;
        /** Safe HTTP status for a confirmed response, or 0 for transport/parse failures. */
        final int httpStatus;
        /** Raw Retry-After header value for a confirmed HTTP failure; never logged. */
        final String retryAfter;
        /** Billed usage returned with a failed response (for example SAFETY or MAX_TOKENS). */
        int inputTokens, outputTokens, thinkingTokens, cachedTokens;
        boolean hasUsage;

        Failure(String message, boolean sent) {
            this(sent ? ErrorCodes.E108 : ErrorCodes.E101, message, sent, null);
        }

        Failure(String message, boolean sent, Throwable cause) {
            this(sent ? ErrorCodes.E108 : ErrorCodes.E101, message, sent, cause);
        }

        Failure(String code, String message, boolean sent) {
            this(code, message, sent, null);
        }

        Failure(String code, String message, boolean sent, Throwable cause) {
            this(code, message, sent, cause, 0, null);
        }

        Failure(String code, String message, boolean sent, Throwable cause, int httpStatus,
                String retryAfter) {
            super(message, cause);
            this.code = ErrorCodes.normalize(code);
            this.sent = sent;
            this.httpStatus = httpStatus;
            this.retryAfter = retryAfter;
        }

        @Override public String errorCode() {
            return code;
        }

        /** True only when the request may have reached the provider and been billed. */
        boolean uncertain() {
            return sent && ErrorCodes.E108.equals(code);
        }

        boolean hasUsage() {
            return hasUsage;
        }

        double usageCost() {
            return cost(inputTokens, outputTokens);
        }
    }

    static final class Reply {
        String text;
        int inputTokens, outputTokens, thinkingTokens, cachedTokens;

        /** Cost in USD at the published Flash-Lite rates: $0.30/M input, $2.50/M output incl. thinking. */
        double cost() {
            return Gemini.cost(inputTokens, outputTokens);
        }
    }

    private static double cost(int inputTokens, int outputTokens) {
        return inputTokens * 0.30 / 1_000_000.0 + outputTokens * 2.50 / 1_000_000.0;
    }

    private final SharedPreferences prefs;
    private final SharedPreferences settings;

    Gemini(Context context) {
        prefs = context.getSharedPreferences("credentials", 0);
        settings = context.getSharedPreferences("settings", 0);
    }

    boolean configured() {
        return prefs.contains("ciphertext");
    }

    private static SecretKey secret() throws Exception {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        if (keyStore.containsAlias(ALIAS)) {
            try {
                SecretKey existing = (SecretKey) keyStore.getKey(ALIAS, null);
                if (existing != null) return existing;
            } catch (Exception ignored) {
                // The key may be invalidated or corrupt; drop it so a fresh key can be generated.
            }
            keyStore.deleteEntry(ALIAS);
        }
        KeyGenerator generator = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes("GCM").setEncryptionPaddings("NoPadding").build());
        return generator.generateKey();
    }

    private static void deleteAlias() {
        try {
            KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
            keyStore.load(null);
            if (keyStore.containsAlias(ALIAS)) keyStore.deleteEntry(ALIAS);
        } catch (Exception ignored) {
            // Clearing credentials should still clear local preferences.
        }
    }

    private void discardCredentials() {
        deleteAlias();
        prefs.edit().clear().apply();
    }

    void save(String key) throws Exception {
        if (key.isEmpty()) {
            discardCredentials();
            return;
        }
        if (!key.matches("[!-~]+")) throw new IllegalArgumentException("Invalid key");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, secret());
        byte[] data = cipher.doFinal(key.getBytes(StandardCharsets.UTF_8));
        prefs.edit().putString("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP))
                .putString("ciphertext", Base64.encodeToString(data, Base64.NO_WRAP)).apply();
    }

    private String key() throws Exception {
        if (!configured()) throw new IOException("Add your Gemini API key in Settings to translate.");
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, secret(),
                    new GCMParameterSpec(128, Base64.decode(prefs.getString("iv", ""), Base64.NO_WRAP)));
            return new String(cipher.doFinal(Base64.decode(prefs.getString("ciphertext", ""), Base64.NO_WRAP)),
                    StandardCharsets.UTF_8);
        } catch (Exception e) {
            // Without the Keystore key the ciphertext can never be decrypted; clear it so Settings
            // reports the key as missing and the user can enter a new one.
            discardCredentials();
            throw e;
        }
    }

    private static JSONObject content(String text) throws Exception {
        return new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", text)));
    }

    Reply generate(String system, String user, JSONObject schema) throws Exception {
        return generate(system, user, schema, null);
    }

    Reply generate(String system, String user, JSONObject schema, BooleanSupplier cancelled)
            throws Exception {
        if (!configured()) throw new Failure(ErrorCodes.E102, ErrorCodes.message(ErrorCodes.E102), false);
        String key;
        try {
            key = key();
        } catch (Exception e) {
            // Missing/undecryptable key never leaves the device.
            throw new Failure(ErrorCodes.E102, ErrorCodes.message(ErrorCodes.E102), false, e);
        }
        return request(key, system, user, schema, cancelled);
    }

    private Reply request(String key, String system, String user, JSONObject schema,
                          BooleanSupplier cancelled) throws Exception {
        JSONObject generation = new JSONObject()
                .put("thinkingConfig", new JSONObject().put("thinkingLevel", "MINIMAL"));
        if (schema != null) {
            generation.put("responseMimeType", "application/json");
            generation.put("responseSchema", schema);
        }
        JSONObject body = new JSONObject()
                .put("systemInstruction", content(system))
                .put("contents", new JSONArray().put(content(user).put("role", "user")))
                .put("generationConfig", generation);
        if (!settings.getBoolean("autoRetryTranslation", true)) {
            throwIfCancelled(cancelled);
            return sendOnce(key, body);
        }
        // The request body is built once; each retry sends the same planned request, never a
        // duplicate from a separate caller (Translator still coalesces identical in-flight work).
        return withHttpRetry(() -> sendOnce(key, body), cancelled,
                delay -> sleepCancellable(delay, cancelled), Gemini::logHttpFailure);
    }

    private static Reply sendOnce(String key, JSONObject body) throws Exception {
        HttpsURLConnection connection = null;
        boolean sent = false;
        try {
            connection = (HttpsURLConnection) new URL(ENDPOINT).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("x-goog-api-key", key);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            OutputStream out = connection.getOutputStream();
            // From here on the request body may reach the provider. Any transport failure is
            // therefore uncertain and must not be retried silently.
            sent = true;
            try (OutputStream stream = out) {
                stream.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int status = connection.getResponseCode();
            if (status != 200) {
                String error = "";
                try {
                    error = readLimited(connection.getErrorStream(), ERROR_BODY_LIMIT);
                } catch (IOException ignored) {
                    // The HTTP status still classifies the failure safely.
                }
                String code = classifyHttpStatus(status, error);
                String retryAfter = connection.getHeaderField("Retry-After");
                if (retryAfter == null) retryAfter = bodyRetryAfter(error);
                throw new Failure(code, ErrorCodes.message(code), true, null, status, retryAfter);
            }
            String json = readLimited(connection.getInputStream(), RESPONSE_BODY_LIMIT);
            Reply reply;
            try {
                reply = parse(json);
            } catch (JSONException e) {
                throw new Failure(ErrorCodes.E105, ErrorCodes.message(ErrorCodes.E105), true, e);
            }
            return reply;
        } catch (Failure e) {
            throw e;
        } catch (IOException e) {
            String code;
            if (sent) code = ErrorCodes.E108;
            else if (isTimeout(e)) code = ErrorCodes.E103;
            else code = ErrorCodes.E101;
            throw new Failure(code, ErrorCodes.message(code), sent, e);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    interface RetryAttempt<T> {
        T run() throws Exception;
    }

    interface RetrySleeper {
        void sleep(long delayMs) throws InterruptedException;
    }

    interface RetryLog {
        void httpFailure(int status, int attempt, int maxAttempts);
    }

    /**
     * Runs one logical request with at most two automatic retries, and only for failures accepted
     * by {@link #retryableHttpFailure}. Waits are cancellable and bounded.
     */
    static <T> T withHttpRetry(RetryAttempt<T> attempt, BooleanSupplier cancelled,
                               RetrySleeper sleeper, RetryLog log) throws Exception {
        for (int attemptNumber = 1; ; attemptNumber++) {
            throwIfCancelled(cancelled);
            try {
                return attempt.run();
            } catch (Failure failure) {
                if (failure.httpStatus > 0 && log != null)
                    log.httpFailure(failure.httpStatus, attemptNumber, MAX_HTTP_ATTEMPTS);
                if (!retryableHttpFailure(failure) || attemptNumber >= MAX_HTTP_ATTEMPTS)
                    throw failure;
                long delay = retryDelayMs(attemptNumber - 1, failure.retryAfter);
                throwIfCancelled(cancelled);
                if (delay > 0 && sleeper != null) {
                    try {
                        sleeper.sleep(delay);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new CancellationException();
                    }
                }
                throwIfCancelled(cancelled);
            }
        }
    }

    /**
     * True for a confirmed transient 5xx (E106), and for a rate limit (E110) when the service says
     * it reopens within {@link #RETRY_MAX_DELAY_MS}. A longer or missing wait means the quota is
     * used up. Limits themselves are never assumed; they differ by plan, model and provider.
     */
    static boolean retryableHttpFailure(Failure failure) {
        if (failure == null || !failure.sent) return false;
        int status = failure.httpStatus;
        if (ErrorCodes.E110.equals(failure.code)) {
            long wait = retryAfterMs(failure.retryAfter, System.currentTimeMillis());
            return status > 0 && wait >= 0 && wait <= RETRY_MAX_DELAY_MS;
        }
        if (!ErrorCodes.E106.equals(failure.code)) return false;
        return status >= 500 && status <= 599 && status != 504;
    }

    /** Delay before retry {@code retryIndex} (0-based): Retry-After if valid, else exponential. */
    static long retryDelayMs(int retryIndex, String retryAfter) {
        long exponential = RETRY_BASE_DELAY_MS;
        for (int i = 0; i < retryIndex && exponential < RETRY_MAX_DELAY_MS; i++)
            exponential = Math.min(RETRY_MAX_DELAY_MS, exponential * 2);
        long header = parseRetryAfterMs(retryAfter, System.currentTimeMillis());
        long delay = header >= 0 ? header : exponential;
        return Math.max(0, Math.min(delay, RETRY_MAX_DELAY_MS));
    }

    /** Parses Retry-After seconds or an HTTP-date into a bounded delay, or -1 when invalid. */
    static long parseRetryAfterMs(String header, long nowMs) {
        return Math.min(RETRY_MAX_DELAY_MS, retryAfterMs(header, nowMs));
    }

    /** The announced wait without an upper bound, or -1 when missing or invalid. */
    private static long retryAfterMs(String header, long nowMs) {
        if (header == null) return -1;
        String value = header.trim();
        if (value.matches("[0-9]+")) return value.length() > 12 ? Long.MAX_VALUE : Long.parseLong(value) * 1000L;
        try {
            long at = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toInstant().toEpochMilli();
            return Math.max(0, at - nowMs);
        } catch (DateTimeParseException e) {
            return -1;
        }
    }

    /** Gemini sends its wait in the error body ("retryDelay": "23.4s"); returned as whole seconds. */
    static String bodyRetryAfter(String errorBody) {
        Matcher delay = RETRY_DELAY.matcher(errorBody);
        return delay.find() ? Long.toString(Long.parseLong(delay.group(1)) + (delay.group(2) == null ? 0 : 1)) : null;
    }

    private static void throwIfCancelled(BooleanSupplier cancelled) {
        if (cancelled != null && cancelled.getAsBoolean()) throw new CancellationException();
    }

    private static void sleepCancellable(long delayMs, BooleanSupplier cancelled)
            throws InterruptedException {
        long deadline = System.nanoTime() + delayMs * 1_000_000L;
        while (true) {
            throwIfCancelled(cancelled);
            long remaining = (deadline - System.nanoTime() + 999_999L) / 1_000_000L;
            if (remaining <= 0) return;
            Thread.sleep(Math.min(remaining, RETRY_WAIT_SLICE_MS));
        }
    }

    /** Safe log line: HTTP status and attempt only (never key, body, prompt or book). */
    static String httpFailureLog(int status, int attempt, int maxAttempts) {
        return "Gemini HTTP " + status + " attempt " + attempt + "/" + maxAttempts;
    }

    private static void logHttpFailure(int status, int attempt, int maxAttempts) {
        Log.w("ReadIt", httpFailureLog(status, attempt, maxAttempts));
    }

    private static Reply parse(String json) throws JSONException, Failure {
        JSONObject response = new JSONObject(json);
        Reply reply = new Reply();
        JSONObject usage = response.optJSONObject("usageMetadata");
        if (usage != null) {
            reply.inputTokens = usage.optInt("promptTokenCount", 0);
            reply.outputTokens = usage.optInt("candidatesTokenCount", 0);
            reply.thinkingTokens = usage.optInt("thoughtsTokenCount", 0);
            reply.cachedTokens = usage.optInt("cachedContentTokenCount", 0);
            // Thinking tokens are billed as output for Flash-Lite.
            reply.outputTokens += reply.thinkingTokens;
        }
        JSONObject feedback = response.optJSONObject("promptFeedback");
        if (feedback != null) {
            String blockReason = feedback.optString("blockReason", "");
            if (!blockReason.isEmpty() && !"BLOCK_REASON_UNSPECIFIED".equals(blockReason))
                throw withUsage(new Failure(ErrorCodes.E107, ErrorCodes.message(ErrorCodes.E107), true), reply);
        }
        JSONArray candidates = response.optJSONArray("candidates");
        JSONObject best = candidates == null ? null : candidates.optJSONObject(0);
        if (best == null)
            throw withUsage(new Failure(ErrorCodes.E105, ErrorCodes.message(ErrorCodes.E105), true), reply);
        String finishReason = best.optString("finishReason", "");
        String finishCode = finishErrorCode(finishReason);
        if (finishCode != null)
            throw withUsage(new Failure(finishCode, ErrorCodes.message(finishCode), true), reply);
        JSONObject content = best.optJSONObject("content");
        JSONArray parts = content == null ? null : content.optJSONArray("parts");
        StringBuilder text = new StringBuilder();
        if (parts != null) for (int i = 0; i < parts.length(); i++) {
            JSONObject part = parts.optJSONObject(i);
            if (part != null && !part.optBoolean("thought")) text.append(part.optString("text", ""));
        }
        reply.text = text.toString().trim();
        if (reply.text.isEmpty())
            throw withUsage(new Failure(ErrorCodes.E105, ErrorCodes.message(ErrorCodes.E105), true), reply);
        return reply;
    }

    private static Failure withUsage(Failure failure, Reply reply) {
        if (reply.inputTokens > 0 || reply.outputTokens > 0 || reply.cachedTokens > 0) {
            failure.inputTokens = reply.inputTokens;
            failure.outputTokens = reply.outputTokens;
            failure.thinkingTokens = reply.thinkingTokens;
            failure.cachedTokens = reply.cachedTokens;
            failure.hasUsage = true;
        }
        return failure;
    }

    /** Maps a Gemini finishReason to a safe code; STOP/unspecified returns null. */
    static String finishErrorCode(String finishReason) {
        if (finishReason == null) return null;
        String value = finishReason.trim().toUpperCase(Locale.ROOT);
        if (value.isEmpty() || "STOP".equals(value) || "FINISH_REASON_UNSPECIFIED".equals(value))
            return null;
        switch (value) {
            case "SAFETY":
            case "RECITATION":
            case "BLOCKLIST":
            case "PROHIBITED_CONTENT":
            case "SPII":
            case "IMAGE_SAFETY":
            case "IMAGE_PROHIBITED_CONTENT":
            case "IMAGE_RECITATION":
                return ErrorCodes.E107;
            case "MAX_TOKENS":
            case "MALFORMED_FUNCTION_CALL":
            case "UNEXPECTED_TOOL_CALL":
            default:
                return ErrorCodes.E105;
        }
    }

    /** Maps a non-200 HTTP status and a bounded error body to a safe code. Never returns the body. */
    static String classifyHttpStatus(int status, String errorBody) {
        String text = errorBody == null ? "" : errorBody.toLowerCase(Locale.ROOT);
        if (status == 429 || text.contains("resource_exhausted") || text.contains("rate limit")
                || text.contains("quota")) return ErrorCodes.E110;
        if (status == 408 || status == 504 || text.contains("timeout")) return ErrorCodes.E103;
        if (status == 401 || text.contains("unauthenticated")) return ErrorCodes.E102;
        if (status == 403) {
            if (text.contains("blocked") || text.contains("prohibited") || text.contains("safety"))
                return ErrorCodes.E107;
            return ErrorCodes.E102;
        }
        if (status == 400) {
            if (text.contains("api_key") || text.contains("api key") || text.contains("invalid key"))
                return ErrorCodes.E102;
            if (text.contains("blocked") || text.contains("prohibited") || text.contains("safety"))
                return ErrorCodes.E107;
            return ErrorCodes.E105;
        }
        if (status == 404) return ErrorCodes.E109;
        if (status >= 500) return ErrorCodes.E106;
        if (status >= 400) return ErrorCodes.E105;
        return ErrorCodes.E999;
    }

    static boolean isTimeout(Throwable error) {
        for (Throwable t = error; t != null; ) {
            if (t instanceof SocketTimeoutException || t instanceof TimeoutException
                    || t.getClass().getName().endsWith("TimeoutException")) return true;
            Throwable cause = t.getCause();
            if (cause == t) break;
            t = cause;
        }
        return false;
    }

    private static String readLimited(InputStream in, int limit) throws IOException {
        if (in == null) return "";
        StringBuilder out = new StringBuilder();
        char[] buffer = new char[2048];
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            int count;
            while (out.length() < limit && (count = reader.read(buffer, 0, Math.min(buffer.length,
                    limit - out.length()))) >= 0) {
                out.append(buffer, 0, count);
            }
        }
        return out.toString();
    }

    static String money(double value) {
        return String.format(Locale.ROOT, "$%.4f", value);
    }
}
