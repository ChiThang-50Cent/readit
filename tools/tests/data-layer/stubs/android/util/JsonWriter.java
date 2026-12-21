package android.util;

import java.io.Closeable;
import java.io.Flushable;
import java.io.IOException;
import java.io.Writer;
import java.util.ArrayDeque;
import java.util.Deque;

/** Test-only JsonWriter shim mirroring the subset of android.util.JsonWriter used by BackupFormat. */
public class JsonWriter implements Closeable, Flushable {
    private final Writer out;
    private final StringBuilder buffer = new StringBuilder();
    private final Deque<Boolean> first = new ArrayDeque<>();
    private boolean expectValue;
    private boolean rootWritten;

    public JsonWriter(Writer out) {
        this.out = out;
    }

    public JsonWriter setIndent(String indent) {
        return this;
    }

    public JsonWriter beginObject() throws IOException {
        beforeValue();
        buffer.append('{');
        first.addLast(true);
        return this;
    }

    public JsonWriter endObject() throws IOException {
        if (first.isEmpty() || expectValue) throw new IOException("Unexpected endObject");
        first.removeLast();
        buffer.append('}');
        return this;
    }

    public JsonWriter beginArray() throws IOException {
        beforeValue();
        buffer.append('[');
        first.addLast(true);
        return this;
    }

    public JsonWriter endArray() throws IOException {
        if (first.isEmpty() || expectValue) throw new IOException("Unexpected endArray");
        first.removeLast();
        buffer.append(']');
        return this;
    }

    public JsonWriter name(String name) throws IOException {
        if (first.isEmpty() || expectValue) throw new IOException("Unexpected name");
        if (!first.peekLast()) buffer.append(',');
        first.removeLast();
        first.addLast(false);
        quote(name);
        buffer.append(':');
        expectValue = true;
        return this;
    }

    public JsonWriter value(String value) throws IOException {
        if (value == null) return nullValue();
        beforeValue();
        quote(value);
        return this;
    }

    public JsonWriter value(boolean value) throws IOException {
        beforeValue();
        buffer.append(value);
        return this;
    }

    public JsonWriter value(long value) throws IOException {
        beforeValue();
        buffer.append(value);
        return this;
    }

    public JsonWriter value(double value) throws IOException {
        if (Double.isNaN(value) || Double.isInfinite(value)) throw new IOException("Invalid number");
        beforeValue();
        buffer.append(value);
        return this;
    }

    public JsonWriter nullValue() throws IOException {
        beforeValue();
        buffer.append("null");
        return this;
    }

    private void beforeValue() throws IOException {
        if (expectValue) {
            expectValue = false;
            return;
        }
        if (first.isEmpty()) {
            if (rootWritten) throw new IOException("JSON value already written");
            rootWritten = true;
            return;
        }
        if (!first.peekLast()) buffer.append(',');
        first.removeLast();
        first.addLast(false);
    }

    private void quote(String value) {
        buffer.append('"');
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            switch (ch) {
                case '"': buffer.append("\\\""); break;
                case '\\': buffer.append("\\\\"); break;
                case '\b': buffer.append("\\b"); break;
                case '\f': buffer.append("\\f"); break;
                case '\n': buffer.append("\\n"); break;
                case '\r': buffer.append("\\r"); break;
                case '\t': buffer.append("\\t"); break;
                default:
                    if (ch < 0x20) buffer.append(String.format("\\u%04x", (int) ch));
                    else buffer.append(ch);
            }
        }
        buffer.append('"');
    }

    @Override public void flush() throws IOException {
        out.write(buffer.toString());
        buffer.setLength(0);
        out.flush();
    }

    @Override public void close() throws IOException {
        flush();
        out.close();
    }
}
