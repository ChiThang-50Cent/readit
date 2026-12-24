package vn.readit;

import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

/** Test-only Strings that reads the real string resources, without Android. Run from the repo root. */
final class Strings {
    private static String language = "vi";
    private static final Map<String, Map<String, String>> TEXT = new HashMap<>();

    static void use(String value) { language = value; }

    static Locale locale() { return Locale.forLanguageTag(language); }

    static String tr(int id, Object... args) {
        return format("string:" + name(R.string.class, id), args);
    }

    static String trCount(int id, int count, Object... more) {
        Object[] args = new Object[more.length + 1];
        args[0] = count;
        System.arraycopy(more, 0, args, 1, more.length);
        String quantity = count == 1 && language.equals("en") ? "one" : "other";
        return format("plurals:" + name(R.plurals.class, id) + ":" + quantity, args);
    }

    private static String format(String key, Object... args) {
        String text = TEXT.computeIfAbsent(language, Strings::load).get(key);
        if (text == null) throw new AssertionError("missing " + language + " text: " + key);
        return args.length == 0 ? text : String.format(locale(), text, args);
    }

    private static String name(Class<?> type, int id) {
        try {
            for (Field field : type.getFields()) if (field.getInt(null) == id) return field.getName();
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
        throw new AssertionError("unknown resource " + id);
    }

    private static Map<String, String> load(String language) {
        Map<String, String> out = new HashMap<>();
        File folder = new File("app/src/main/res/values" + (language.equals("en") ? "" : "-" + language));
        try {
            for (File file : folder.listFiles((dir, name) -> name.startsWith("strings"))) {
                Element root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
                        .getDocumentElement();
                NodeList strings = root.getElementsByTagName("string");
                for (int i = 0; i < strings.getLength(); i++) {
                    Element item = (Element) strings.item(i);
                    out.put("string:" + item.getAttribute("name"), unescape(item.getTextContent()));
                }
                NodeList items = root.getElementsByTagName("item");
                for (int i = 0; i < items.getLength(); i++) {
                    Element item = (Element) items.item(i);
                    out.put("plurals:" + ((Element) item.getParentNode()).getAttribute("name") + ":"
                            + item.getAttribute("quantity"), unescape(item.getTextContent()));
                }
            }
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        return out;
    }

    private static String unescape(String text) {
        return text.trim().replace("\\n", "\n").replace("\\'", "'").replace("\\\"", "\"");
    }
}
