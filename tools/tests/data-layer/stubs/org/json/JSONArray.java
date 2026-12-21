package org.json;

import java.util.ArrayList;
import java.util.List;

public class JSONArray {
    private final List<Object> values = new ArrayList<>();

    public JSONArray put(Object value) {
        values.add(value == null ? JSONObject.NULL : value);
        return this;
    }

    public JSONArray put(int index, Object value) {
        while (values.size() <= index) values.add(JSONObject.NULL);
        values.set(index, value == null ? JSONObject.NULL : value);
        return this;
    }

    public int length() { return values.size(); }

    public Object opt(int index) {
        return index < 0 || index >= values.size() ? null : values.get(index);
    }

    List<Object> items() { return values; }

    @Override public String toString() {
        return JsonText.stringify(this);
    }
}
