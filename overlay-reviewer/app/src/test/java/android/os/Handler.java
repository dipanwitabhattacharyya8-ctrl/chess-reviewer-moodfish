// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.os;
public class Handler {
    public Handler(Looper l) {}
    public final boolean post(Runnable r) { Looper.queue.post(r, 0); return true; }
    public final boolean postDelayed(Runnable r, long ms) { Looper.queue.post(r, ms); return true; }
    public final void removeCallbacks(Runnable r) { Looper.queue.remove(r); }
    public final void removeCallbacksAndMessages(Object token) { Looper.queue.removeAll(); }
}
