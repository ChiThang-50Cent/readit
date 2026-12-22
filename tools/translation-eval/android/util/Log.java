package android.util;

public final class Log {
    public static int w(String tag, String message) {
        System.out.println("  " + message);
        return 0;
    }
}
