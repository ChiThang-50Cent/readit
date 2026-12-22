package vn.readit;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.MalformedURLException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.nio.file.FileSystemException;
import java.util.Locale;
import java.util.concurrent.TimeoutException;
import java.util.zip.ZipException;

import javax.net.ssl.SSLException;

/**
 * Stable, user-safe error codes shared by translation, narration, downloads and the reader.
 * Codes are the only error data stored or shown to the user; raw provider responses, exception
 * text and API keys never are.
 */
final class ErrorCodes {
    static final String E101 = "E101"; // network
    static final String E102 = "E102"; // key missing/invalid
    static final String E103 = "E103"; // timeout
    static final String E104 = "E104"; // monthly budget
    static final String E105 = "E105"; // malformed response/request
    static final String E106 = "E106"; // service unavailable
    static final String E107 = "E107"; // blocked by safety/policy
    static final String E108 = "E108"; // uncertain outcome (request may have been sent)
    static final String E109 = "E109"; // translation model not found
    static final String E110 = "E110"; // translation service is out of requests for now
    static final String E201 = "E201"; // model missing
    static final String E202 = "E202"; // init failure
    static final String E203 = "E203"; // synthesis failure
    static final String E204 = "E204"; // audio failure
    static final String E205 = "E205"; // invalid model pack
    static final String E206 = "E206"; // model download/verification failure
    static final String E207 = "E207"; // model pack in use / depended on
    static final String E301 = "E301"; // fetch failure
    static final String E302 = "E302"; // invalid story
    static final String E303 = "E303"; // storage failure
    static final String E999 = "E999"; // unknown

    /** Implemented by exceptions that already know their safe code. */
    interface Coded {
        String errorCode();
    }

    /** Coded IOException for callers outside translation that need a stable classification. */
    static final class Failure extends IOException implements Coded {
        final String code;

        Failure(String code, String message) {
            super(message);
            this.code = ErrorCodes.normalize(code);
        }

        Failure(String code, String message, Throwable cause) {
            super(message, cause);
            this.code = ErrorCodes.normalize(code);
        }

        @Override public String errorCode() {
            return code;
        }
    }

    private ErrorCodes() {}

    /**
     * Cached error for a translation row, or null when the row is not in an error state.
     * Legacy {@code ambiguous} rows (including pending rows rolled forward after a crash)
     * always report E108; new failures persist their own code and expect an explicit retry.
     */
    static String translation(Library.Translation row) {
        if (row == null) return null;
        String state = row.state == null ? "" : row.state.trim();
        String lower = state.toLowerCase(Locale.ROOT);
        if ("ambiguous".equals(lower)) return E108;
        String stored = normalizeOrNull(row.errorCode);
        if (lower.startsWith("failed:") || lower.startsWith("error:")) {
            String suffix = lower.substring(lower.indexOf(':') + 1);
            return normalizeOrNull(suffix) == null ? E999 : normalizeOrNull(suffix);
        }
        if ("failed".equals(lower) || "error".equals(lower)) {
            return stored == null ? E999 : stored;
        }
        if (!"pending".equals(lower) && !"done".equals(lower) && stored != null) return stored;
        return null;
    }

    /** User-facing message for a translation row error, or null when there is none. */
    static String translationMessage(Library.Translation row) {
        String code = translation(row);
        return code == null ? null : message(code);
    }

    /** Raw agreed code for any failure. Never includes untrusted exception text. */
    static String code(Throwable e) {
        if (e == null) return E999;
        // Exceptions that already classified themselves win, including nested causes.
        int depth = 0;
        for (Throwable t = e; t != null && depth++ < 16; t = nextCause(t)) {
            if (t instanceof Coded) {
                String code = normalizeOrNull(((Coded) t).errorCode());
                if (code != null) return code;
            }
        }
        // Typed failures.
        depth = 0;
        for (Throwable t = e; t != null && depth++ < 16; t = nextCause(t)) {
            String mapped = typed(t);
            if (mapped != null) return mapped;
        }
        // Actionable text from older call sites that throw plain IOException/IllegalStateException.
        depth = 0;
        for (Throwable t = e; t != null && depth++ < 16; t = nextCause(t)) {
            String mapped = fromMessage(t.getMessage());
            if (mapped != null) return mapped;
        }
        depth = 0;
        for (Throwable t = e; t != null && depth++ < 16; t = nextCause(t)) {
            if (t instanceof IOException) return E101;
        }
        return E999;
    }

    static String message(Throwable e) {
        return message(code(e));
    }

    static String message(String code) {
        String normalized = normalize(code);
        switch (normalized) {
            case E101: return "Kiểm tra kết nối mạng.";
            case E102: return "Kiểm tra khóa Gemini trong Cài đặt.";
            case E103: return "Đã hết thời gian chờ. Thử lại.";
            case E104: return "Kiểm tra hạn mức dịch trong Cài đặt.";
            case E105: return "Không thể dịch đoạn này. Thử lại.";
            case E106: return "Tạm thời không thể dịch. Thử lại sau.";
            case E107: return "Không thể dịch đoạn này. Bạn có thể sửa thủ công.";
            case E108: return "Chưa nhận được bản dịch. Thử lại có thể tính phí.";
            case E109: return "Không tìm thấy model dịch. Cập nhật ứng dụng rồi thử lại.";
            case E110: return "Dịch vụ dịch đang hết lượt. Thử lại sau.";
            case E201: return "Cài đặt hoặc chọn model giọng đọc.";
            case E202: return "Không thể khởi động giọng đọc.";
            case E203: return "Không thể đọc đoạn này.";
            case E204: return "Không thể phát âm thanh.";
            case E205: return "Gói model không hợp lệ hoặc không tương thích.";
            case E206: return "Tệp model bị lỗi hoặc chưa tải xong. Hãy tải lại.";
            case E207: return "Không thể gỡ model đang dùng hoặc còn model phụ thuộc.";
            case E301: return "Kiểm tra liên kết và kết nối mạng.";
            case E302: return "Tệp sách không hợp lệ hoặc thiếu nội dung.";
            case E303: return "Không thể lưu. Kiểm tra dung lượng trống.";
            default: return "Đã xảy ra lỗi. Vui lòng thử lại.";
        }
    }

    /** Upper-cased known code, or E999 for null/unknown values. */
    static String normalize(String code) {
        String known = normalizeOrNull(code);
        return known == null ? E999 : known;
    }

    static String normalizeOrNull(String code) {
        if (code == null) return null;
        String upper = code.trim().toUpperCase(Locale.ROOT);
        switch (upper) {
            case E101: case E102: case E103: case E104:
            case E105: case E106: case E107: case E108: case E109: case E110:
            case E201: case E202: case E203: case E204:
            case E205: case E206: case E207:
            case E301: case E302: case E303: case E999:
                return upper;
            default:
                return null;
        }
    }

    static boolean isKnown(String code) {
        return normalizeOrNull(code) != null;
    }

    private static Throwable nextCause(Throwable t) {
        Throwable cause = t.getCause();
        return cause == t ? null : cause;
    }

    private static String typed(Throwable t) {
        if (t instanceof SocketTimeoutException || t instanceof TimeoutException
                || t.getClass().getName().endsWith("TimeoutException")) return E103;
        if (t instanceof UnknownHostException || t instanceof ConnectException
                || t instanceof NoRouteToHostException || t instanceof SSLException
                || t instanceof SocketException) return E101;
        if (t instanceof MalformedURLException || t instanceof URISyntaxException
                || t instanceof ZipException) return E302;
        String name = t.getClass().getName().toLowerCase(Locale.ROOT);
        if (name.contains("json") && (t instanceof Exception)) return E105;
        if (name.contains("sql") || t instanceof FileSystemException || t instanceof FileNotFoundException)
            return E303;
        return null;
    }

    private static String fromMessage(String raw) {
        if (raw == null) return null;
        String text = raw.toLowerCase(Locale.ROOT);
        if (text.isEmpty()) return null;
        if (text.length() >= 4 && text.charAt(0) == 'e'
                && Character.isDigit(text.charAt(1)) && Character.isDigit(text.charAt(2))
                && Character.isDigit(text.charAt(3))
                && (text.length() == 4 || !Character.isLetterOrDigit(text.charAt(4)))) {
            String prefixed = normalizeOrNull(text.substring(0, 4));
            if (prefixed != null) return prefixed;
        }
        if (contains(text, "api key", "api_key", "gemini key", "invalid key", "unauthenticated")) return E102;
        if (contains(text, "blocked", "safety", "prohibited")) return E107;
        if (contains(text, "budget reached", "usage limit")) return E104;
        if (contains(text, "quota", "rate limit", "too many requests", "resource_exhausted")) return E110;
        if (contains(text, "timed out", "timeout", "time out")) return E103;
        if (contains(text, "did not finish", "may have been sent", "uncertain")) return E108;
        if (contains(text, "malformed", "invalid translation", "wrong paragraph", "wrong number of strings",
                "empty response", "invalid json", "json")) return E105;
        if (contains(text, "temporarily unavailable", "service unavailable", "server error",
                "failed (5", "bad gateway", "overloaded")) return E106;
        if (contains(text, "storage", "disk", "no space", "database", "sqlite", "could not save")) return E303;
        if (contains(text, "model") && contains(text, "missing", "install", "not found", "unavailable")) return E201;
        if (contains(text, "initializ", "initialis", "start narration", "could not start")) return E202;
        if (contains(text, "synth", "narration failed")) return E203;
        if (contains(text, "audio", "playback", "decode", "wav")) return E204;
        if (contains(text, "fetch", "download", "http", "link", "url")) return E301;
        if (contains(text, "story", "epub", "chapter", "book")) return E302;
        if (contains(text, "network", "offline", "unreachable", "connection", "connect", "host", "socket",
                "could not reach")) return E101;
        return null;
    }

    private static boolean contains(String text, String... needles) {
        for (String needle : needles) if (text.contains(needle)) return true;
        return false;
    }
}
