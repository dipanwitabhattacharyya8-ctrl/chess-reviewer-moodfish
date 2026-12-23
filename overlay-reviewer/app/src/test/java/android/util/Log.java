// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.util;
public final class Log {
    /** Set by a test that wants to see log lines: (tag, message). */
    public static volatile java.util.function.BiConsumer<String, String> sink;
    private static int out(String tag, String msg) {
        java.util.function.BiConsumer<String, String> s = sink;
        if (s != null) s.accept(tag, msg);
        return 0;
    }
    public static int d(String t, String m) { return out(t, m); }
    public static int i(String t, String m) { return out(t, m); }
    public static int w(String t, String m) { return out(t, m); }
    public static int w(String t, String m, Throwable e) { return out(t, m + " " + e); }
    public static int e(String t, String m) { return out(t, m); }
    public static int e(String t, String m, Throwable e) { return out(t, m + " " + e); }
}
