package org.json;

import java.util.ArrayList;
import java.util.List;

/** Test-only JSON array parser for string arrays (enough for Translator.validate). */
public class JSONArray {
    private final List<Object> values = new ArrayList<>();

    public JSONArray() {}

    public JSONArray(List<String> strings) {
        values.addAll(strings);
    }

    public JSONArray(String text) throws JSONException {
        parse(text);
    }

    public int length() {
        return values.size();
    }

    public Object opt(int index) {
        return index >= 0 && index < values.size() ? values.get(index) : null;
    }

    public String optString(int index, String fallback) {
        Object value = opt(index);
        return value instanceof String ? (String) value : fallback;
    }

    private void parse(String text) throws JSONException {
        if (text == null) throw new JSONException("null");
        int n = text.length();
        int i = skipSpace(text, 0);
        if (i >= n || text.charAt(i) != '[') throw new JSONException("expected [");
        i = skipSpace(text, i + 1);
        if (i < n && text.charAt(i) == ']') {
            i = skipSpace(text, i + 1);
            if (i != n) throw new JSONException("trailing text");
            return;
        }
        while (true) {
            i = skipSpace(text, i);
            if (i >= n || text.charAt(i) != '"') throw new JSONException("expected string");
            i++;
            StringBuilder out = new StringBuilder();
            boolean closed = false;
            while (i < n) {
                char ch = text.charAt(i++);
                if (ch == '"') {
                    closed = true;
                    break;
                }
                if (ch != '\\') {
                    out.append(ch);
                    continue;
                }
                if (i >= n) throw new JSONException("bad escape");
                char esc = text.charAt(i++);
                switch (esc) {
                    case '"': out.append('"'); break;
                    case '\\': out.append('\\'); break;
                    case '/': out.append('/'); break;
                    case 'b': out.append('\b'); break;
                    case 'f': out.append('\f'); break;
                    case 'n': out.append('\n'); break;
                    case 'r': out.append('\r'); break;
                    case 't': out.append('\t'); break;
                    case 'u':
                        if (i + 4 > n) throw new JSONException("bad unicode escape");
                        try {
                            out.append((char) Integer.parseInt(text.substring(i, i + 4), 16));
                        } catch (NumberFormatException e) {
                            throw new JSONException("bad unicode escape");
                        }
                        i += 4;
                        break;
                    default:
                        throw new JSONException("bad escape");
                }
            }
            if (!closed) throw new JSONException("unterminated string");
            values.add(out.toString());
            i = skipSpace(text, i);
            if (i >= n) throw new JSONException("unterminated array");
            char ch = text.charAt(i++);
            if (ch == ']') {
                i = skipSpace(text, i);
                if (i != n) throw new JSONException("trailing text");
                return;
            }
            if (ch != ',') throw new JSONException("expected , or ]");
            i = skipSpace(text, i);
        }
    }

    private static int skipSpace(String text, int index) {
        while (index < text.length() && Character.isWhitespace(text.charAt(index))) index++;
        return index;
    }

    @Override public String toString() {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) out.append(',');
            out.append('"').append(String.valueOf(values.get(i)).replace("\"", "\\\"")).append('"');
        }
        return out.append(']').toString();
    }
}
