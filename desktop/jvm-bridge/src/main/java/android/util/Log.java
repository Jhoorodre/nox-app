package android.util;

import java.io.PrintWriter;
import java.io.StringWriter;

public final class Log {
    public static final int VERBOSE = 2;
    public static final int DEBUG = 3;
    public static final int INFO = 4;
    public static final int WARN = 5;
    public static final int ERROR = 6;
    public static final int ASSERT = 7;

    private Log() {}

    public static int v(String tag, String msg) { return 0; }
    public static int v(String tag, String msg, Throwable tr) { return 0; }
    public static int d(String tag, String msg) { return 0; }
    public static int d(String tag, String msg, Throwable tr) { return 0; }
    public static int i(String tag, String msg) { return 0; }
    public static int i(String tag, String msg, Throwable tr) { return 0; }
    public static int w(String tag, String msg) { System.err.println("[EXT-W/" + tag + "] " + msg); return 0; }
    public static int w(String tag, String msg, Throwable tr) { System.err.println("[EXT-W/" + tag + "] " + msg + " :: " + tr); return 0; }
    public static int w(String tag, Throwable tr) { System.err.println("[EXT-W/" + tag + "] " + tr); return 0; }
    public static int e(String tag, String msg) { System.err.println("[EXT-E/" + tag + "] " + msg); return 0; }
    public static int e(String tag, String msg, Throwable tr) { System.err.println("[EXT-E/" + tag + "] " + msg + " :: " + tr); return 0; }
    public static int wtf(String tag, String msg) { System.err.println("[EXT-WTF/" + tag + "] " + msg); return 0; }
    public static int wtf(String tag, Throwable tr) { System.err.println("[EXT-WTF/" + tag + "] " + tr); return 0; }
    public static int wtf(String tag, String msg, Throwable tr) { System.err.println("[EXT-WTF/" + tag + "] " + msg + " :: " + tr); return 0; }
    public static boolean isLoggable(String tag, int level) { return level >= WARN; }
    public static int println(int priority, String tag, String msg) {
        if (priority >= WARN) System.err.println("[EXT-" + priority + "/" + tag + "] " + msg);
        return 0;
    }
    public static String getStackTraceString(Throwable tr) {
        if (tr == null) return "";
        StringWriter sw = new StringWriter();
        tr.printStackTrace(new PrintWriter(sw));
        return sw.toString();
    }
}
