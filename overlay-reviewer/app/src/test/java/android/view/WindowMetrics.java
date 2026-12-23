// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.view;
public final class WindowMetrics {
    private final android.graphics.Rect r;
    public WindowMetrics(android.graphics.Rect r) { this.r = r; }
    public android.graphics.Rect getBounds() { return r; }
}
