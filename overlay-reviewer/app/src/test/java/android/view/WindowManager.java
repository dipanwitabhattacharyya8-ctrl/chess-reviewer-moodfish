// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.view;
/** Adding or updating a window only takes effect at the next layout pass, as on Android. */
public class WindowManager {
    public static class LayoutParams extends ViewGroup.LayoutParams {
        public static final int TYPE_APPLICATION_OVERLAY = 2038, FLAG_NOT_FOCUSABLE = 8, FLAG_NOT_TOUCHABLE = 16,
            FLAG_LAYOUT_IN_SCREEN = 256, FLAG_LAYOUT_NO_LIMITS = 512, LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES = 1;
        public int x, y, gravity, layoutInDisplayCutoutMode, type, flags, format;
        public LayoutParams(int w, int h, int type, int flags, int format) {
            super(w, h); this.type = type; this.flags = flags; this.format = format;
        }
    }
    private static WindowManager self;
    private final int w, h;
    public final java.util.LinkedHashMap<View, LayoutParams> windows = new java.util.LinkedHashMap<>();
    private boolean passQueued;
    public int layoutUpdates;
    public WindowManager(int w, int h) { this.w = w; this.h = h; self = this; }
    static void requestLayoutPass() {
        final WindowManager m = self;
        if (m == null || m.passQueued) return;
        m.passQueued = true;
        android.os.Looper.queue.post(() -> { m.passQueued = false; m.layoutPass(); }, 0);
    }
    public void layoutPass() {
        for (java.util.Map.Entry<View, LayoutParams> e : windows.entrySet()) {
            View v = e.getKey(); LayoutParams p = e.getValue();
            if (v.getVisibility() == View.GONE) continue;
            int ww = p.width == -1 ? w : p.width == -2 ? (int) (170 * v.getResources().getDisplayMetrics().density) : p.width;
            int hh = p.height == -1 ? h : p.height == -2 ? (int) (32 * v.getResources().getDisplayMetrics().density) : p.height;
            v.laidOutW = ww; v.laidOutH = hh;
            v.screenX = (p.gravity & 7) == 1 ? (w - ww) / 2 + p.x : p.x;
            v.screenY = (p.gravity & 112) == 80 ? h - hh - p.y : p.y;
        }
    }
    public void addView(View v, ViewGroup.LayoutParams p) { windows.put(v, (LayoutParams) p); requestLayoutPass(); }
    public void updateViewLayout(View v, ViewGroup.LayoutParams p) {
        if (!windows.containsKey(v)) throw new IllegalArgumentException("not attached");
        windows.put(v, (LayoutParams) p); layoutUpdates++; requestLayoutPass();
    }
    public void removeView(View v) { windows.remove(v); }
    /** The app's part of the screen, smaller than it in split screen; null for all of it. */
    public android.graphics.Rect current;
    public WindowMetrics getCurrentWindowMetrics() { return current != null ? new WindowMetrics(current) : getMaximumWindowMetrics(); }
    public WindowMetrics getMaximumWindowMetrics() { return new WindowMetrics(new android.graphics.Rect(0, 0, w, h)); }
    public Display getDefaultDisplay() { return new Display(); }
}
