// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.os;
/** The main thread. By default a posted runnable runs at once; the replay check plugs in its own ordered queue. */
public final class Looper {
    public interface Queue { void post(Runnable r, long delayMs); void remove(Runnable r); void removeAll(); }
    private static final Looper MAIN = new Looper();
    public static volatile Queue queue = new Queue() {
        public void post(Runnable r, long delayMs) { if (delayMs <= 0) r.run(); }
        public void remove(Runnable r) {}
        public void removeAll() {}
    };
    public static Looper getMainLooper() { return MAIN; }
}
