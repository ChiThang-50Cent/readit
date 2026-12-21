package org.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Tiny test-only JSON parser/serializer backing the org.json and android.util shims. */
public final class JsonText {
    private final String text;
    private int at;

    private JsonText(String text) {
        this.text = text;
    }

    public static Object parse(String text) throws JSONException {
        JsonText parser = new JsonText(text == null ? "" : text);
        parser.skipSpace();
        Object value = parser.value();
        parser.skipSpace();
        if (parser.at != parser.text.length()) throw new JSONException("Trailing JSON data");
        return value;
    }

    private void skipSpace() {
        while (at < text.length() && Character.isWhitespace(text.charAt(at))) at++;
    }

    private Object value() throws JSONException {
        skipSpace();
        if (at >= text.length()) throw new JSONException("Unexpected end of JSON");
        char ch = text.charAt(at);
        if (ch == '{') return object();
        if (ch == '[') return array();
        if (ch == '"') return string();
        if (ch == 't') { expect("true"); return Boolean.TRUE; }
        if (ch == 'f') { expect("false"); return Boolean.FALSE; }
        if (ch == 'n') { expect("null"); return null; }
        return number();
    }

    private void expect(String word) throws JSONException {
        if (!text.startsWith(word, at)) throw new JSONException("Invalid JSON token");
        at += word.length();
    }

    private Map<String, Object> object() throws JSONException {
        Map<String, Object> map = new LinkedHashMap<>();
        at++;
        skipSpace();
        if (at < text.length() && text.charAt(at) == '}') { at++; return map; }
        while (true) {
            skipSpace();
            if (at >= text.length() || text.charAt(at) != '"') throw new JSONException("Expected object key");
            String key = string();
            skipSpace();
            if (at >= text.length() || text.charAt(at) != ':') throw new JSONException("Expected ':'");
            at++;
            map.put(key, value());
            skipSpace();
            if (at >= text.length()) throw new JSONException("Unterminated object");
            char ch = text.charAt(at++);
            if (ch == '}') return map;
            if (ch != ',') throw new JSONException("Expected ',' or '}'");
        }
    }

    private List<Object> array() throws JSONException {
        List<Object> list = new ArrayList<>();
        at++;
        skipSpace();
        if (at < text.length() && text.charAt(at) == ']') { at++; return list; }
        while (true) {
            list.add(value());
            skipSpace();
            if (at >= text.length()) throw new JSONException("Unterminated array");
            char ch = text.charAt(at++);
            if (ch == ']') return list;
            if (ch != ',') throw new JSONException("Expected ',' or ']'");
        }
    }

    private String string() throws JSONException {
        StringBuilder out = new StringBuilder();
        at++;
        while (at < text.length()) {
            char ch = text.charAt(at++);
            if (ch == '"') return out.toString();
            if (ch != '\\') { out.append(ch); continue; }
            if (at >= text.length()) throw new JSONException("Unterminated escape");
            char escape = text.charAt(at++);
            switch (escape) {
                case '"': out.append('"'); break;
                case '\\': out.append('\\'); break;
                case '/': out.append('/'); break;
                case 'b': out.append('\b'); break;
                case 'f': out.append('\f'); break;
                case 'n': out.append('\n'); break;
                case 'r': out.append('\r'); break;
                case 't': out.append('\t'); break;
                case 'u':
                    if (at + 4 > text.length()) throw new JSONException("Bad unicode escape");
                    out.append((char) Integer.parseInt(text.substring(at, at + 4), 16));
                    at += 4;
                    break;
                default: throw new JSONException("Bad escape");
            }
        }
        throw new JSONException("Unterminated string");
    }

    private Number number() throws JSONException {
        int start = at;
        if (at < text.length() && (text.charAt(at) == '-' || text.charAt(at) == '+')) at++;
        boolean decimal = false;
        while (at < text.length()) {
            char ch = text.charAt(at);
            if (Character.isDigit(ch)) { at++; continue; }
            if (ch == '.' || ch == 'e' || ch == 'E' || ch == '-' || ch == '+') {
                decimal = decimal || ch == '.' || ch == 'e' || ch == 'E';
                at++;
                continue;
            }
            break;
        }
        String raw = text.substring(start, at);
        try {
            return decimal ? Double.valueOf(raw) : Long.valueOf(raw);
        } catch (NumberFormatException e) {
            throw new JSONException("Bad number: " + raw);
        }
    }

    public static String stringify(Object value) {
        StringBuilder out = new StringBuilder();
        write(out, value);
        return out.toString();
    }

    private static void write(StringBuilder out, Object value) {
        if (value == null || value == JSONObject.NULL) {
            out.append("null");
        } else if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            out.append('{');
            boolean first = true;
            for (Map.Entry<String, Object> entry : object.entries().entrySet()) {
                if (!first) out.append(',');
                first = false;
                writeString(out, entry.getKey());
                out.append(':');
                write(out, entry.getValue());
            }
            out.append('}');
        } else if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            out.append('[');
            boolean first = true;
            for (Object item : array.items()) {
                if (!first) out.append(',');
                first = false;
                write(out, item);
            }
            out.append(']');
        } else if (value instanceof Map) {
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                if (!first) out.append(',');
                first = false;
                writeString(out, String.valueOf(entry.getKey()));
                out.append(':');
                write(out, entry.getValue());
            }
            out.append('}');
        } else if (value instanceof List) {
            out.append('[');
            boolean first = true;
            for (Object item : (List<?>) value) {
                if (!first) out.append(',');
                first = false;
                write(out, item);
            }
            out.append(']');
        } else if (value instanceof String) {
            writeString(out, (String) value);
        } else if (value instanceof Boolean) {
            out.append(value.toString());
        } else if (value instanceof Number) {
            Number number = (Number) value;
            if (value instanceof Double || value instanceof Float) {
                double d = number.doubleValue();
                if (Double.isNaN(d) || Double.isInfinite(d)) out.append("null");
                else if (d == Math.rint(d) && Math.abs(d) < 1e15) out.append((long) d).append(".0");
                else out.append(d);
            } else out.append(number.longValue());
        } else {
            writeString(out, value.toString());
        }
    }

    private static void writeString(StringBuilder out, String value) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            switch (ch) {
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\b': out.append("\\b"); break;
                case '\f': out.append("\\f"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                default:
                    if (ch < 0x20) out.append(String.format("\\u%04x", (int) ch));
                    else out.append(ch);
            }
        }
        out.append('"');
    }
}
