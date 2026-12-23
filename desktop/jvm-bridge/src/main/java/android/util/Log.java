package android.util;

public class Log {
    public static int d(String tag, String msg) { return 0; }
    public static int i(String tag, String msg) { return 0; }
    public static int w(String tag, String msg) { System.err.println("[EXT-W/" + tag + "] " + msg); return 0; }
    public static int w(String tag, Throwable tr) { System.err.println("[EXT-W/" + tag + "] " + tr); return 0; }
    public static int e(String tag, String msg) { System.err.println("[EXT-E/" + tag + "] " + msg); return 0; }
    public static int e(String tag, String msg, Throwable tr) { System.err.println("[EXT-E/" + tag + "] " + msg + " :: " + tr); return 0; }
    public static int v(String tag, String msg) { return 0; }
}
