package android.util;

import org.json.JSONException;
import org.json.JsonText;

import java.io.Closeable;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Test-only JsonReader shim mirroring the subset of android.util.JsonReader used by BackupFormat. */
public class JsonReader implements Closeable {
    private static final class Token {
        final JsonToken type;
        final Object value;

        Token(JsonToken type, Object value) {
            this.type = type;
            this.value = value;
        }
    }

    private final Reader in;
    private final List<Token> tokens = new ArrayList<>();
    private int index;
    private boolean parsed;
    private IOException parseError;

    public JsonReader(Reader in) {
        this.in = in;
    }

    private void ensureParsed() throws IOException {
        if (parsed) {
            if (parseError != null) throw parseError;
            return;
        }
        parsed = true;
        try {
            StringBuilder raw = new StringBuilder();
            char[] buffer = new char[4096];
            for (int n; (n = in.read(buffer)) != -1; ) raw.append(buffer, 0, n);
            flatten(JsonText.parse(raw.toString()));
            tokens.add(new Token(JsonToken.END_DOCUMENT, null));
        } catch (IOException e) {
            parseError = e;
            throw e;
        } catch (JSONException e) {
            parseError = new IOException("Malformed JSON", e);
            throw parseError;
        }
    }

    private void flatten(Object value) {
        if (value instanceof Map) {
            tokens.add(new Token(JsonToken.BEGIN_OBJECT, null));
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                tokens.add(new Token(JsonToken.NAME, String.valueOf(entry.getKey())));
                flatten(entry.getValue());
            }
            tokens.add(new Token(JsonToken.END_OBJECT, null));
        } else if (value instanceof List) {
            tokens.add(new Token(JsonToken.BEGIN_ARRAY, null));
            for (Object item : (List<?>) value) flatten(item);
            tokens.add(new Token(JsonToken.END_ARRAY, null));
        } else if (value instanceof String) {
            tokens.add(new Token(JsonToken.STRING, value));
        } else if (value instanceof Boolean) {
            tokens.add(new Token(JsonToken.BOOLEAN, value));
        } else if (value instanceof Number) {
            tokens.add(new Token(JsonToken.NUMBER, value));
        } else {
            tokens.add(new Token(JsonToken.NULL, null));
        }
    }

    private Token current() throws IOException {
        ensureParsed();
        if (index >= tokens.size()) throw new IOException("Unexpected end of JSON");
        return tokens.get(index);
    }

    public JsonToken peek() throws IOException {
        return current().type;
    }

    public void setLenient(boolean lenient) {}

    public boolean isLenient() { return false; }

    public void beginObject() throws IOException {
        expect(JsonToken.BEGIN_OBJECT);
        index++;
    }

    public void endObject() throws IOException {
        expect(JsonToken.END_OBJECT);
        index++;
    }

    public void beginArray() throws IOException {
        expect(JsonToken.BEGIN_ARRAY);
        index++;
    }

    public void endArray() throws IOException {
        expect(JsonToken.END_ARRAY);
        index++;
    }

    private void expect(JsonToken type) throws IOException {
        if (current().type != type) throw new IOException("Expected " + type + " but was " + current().type);
    }

    public boolean hasNext() throws IOException {
        JsonToken type = current().type;
        return type != JsonToken.END_OBJECT && type != JsonToken.END_ARRAY && type != JsonToken.END_DOCUMENT;
    }

    public String nextName() throws IOException {
        expect(JsonToken.NAME);
        return (String) tokens.get(index++).value;
    }

    public String nextString() throws IOException {
        Token token = current();
        if (token.type != JsonToken.STRING && token.type != JsonToken.NUMBER)
            throw new IOException("Expected string but was " + token.type);
        index++;
        return String.valueOf(token.value);
    }

    public int nextInt() throws IOException {
        return (int) nextLong();
    }

    public long nextLong() throws IOException {
        Token token = current();
        if (token.type != JsonToken.NUMBER) throw new IOException("Expected number but was " + token.type);
        index++;
        return ((Number) token.value).longValue();
    }

    public double nextDouble() throws IOException {
        Token token = current();
        if (token.type != JsonToken.NUMBER) throw new IOException("Expected number but was " + token.type);
        index++;
        return ((Number) token.value).doubleValue();
    }

    public boolean nextBoolean() throws IOException {
        Token token = current();
        if (token.type != JsonToken.BOOLEAN) throw new IOException("Expected boolean but was " + token.type);
        index++;
        return (Boolean) token.value;
    }

    public void nextNull() throws IOException {
        expect(JsonToken.NULL);
        index++;
    }

    public void skipValue() throws IOException {
        JsonToken type = current().type;
        if (type != JsonToken.BEGIN_OBJECT && type != JsonToken.BEGIN_ARRAY) {
            index++;
            return;
        }
        int depth = 0;
        do {
            type = current().type;
            if (type == JsonToken.BEGIN_OBJECT || type == JsonToken.BEGIN_ARRAY) depth++;
            else if (type == JsonToken.END_OBJECT || type == JsonToken.END_ARRAY) depth--;
            index++;
        } while (depth > 0);
    }

    @Override public void close() throws IOException {
        in.close();
    }
}
