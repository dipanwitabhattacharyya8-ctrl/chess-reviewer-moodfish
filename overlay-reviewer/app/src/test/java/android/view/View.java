// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.view;
/** A view knows its window's place on screen only after a layout pass, as on Android. */
public class View {
    public static final int VISIBLE = 0, INVISIBLE = 4, GONE = 8;
    public interface OnClickListener { void onClick(View v); }
    private final android.content.Context ctx;
    private int visibility = VISIBLE;
    private android.graphics.drawable.Drawable bg;
    private ViewGroup.LayoutParams lp;
    /** Set by the window manager stand-in at layout time. */
    public int screenX, screenY, laidOutW, laidOutH;
    public int invalidations;
    public View(android.content.Context c) { ctx = c; }
    public final android.content.Context getContext() { return ctx; }
    public android.content.res.Resources getResources() { return ctx.getResources(); }
    private boolean keepScreenOn;
    public boolean getKeepScreenOn() { return keepScreenOn; }
    public void setKeepScreenOn(boolean on) { keepScreenOn = on; }
    public int getVisibility() { return visibility; }
    public void setVisibility(int v) { visibility = v; WindowManager.requestLayoutPass(); }
    public final int getWidth() { return laidOutW; }
    public final int getHeight() { return laidOutH; }
    public void getLocationOnScreen(int[] o) { o[0] = screenX; o[1] = screenY; }
    public void invalidate() { invalidations++; WindowManager.requestLayoutPass(); }
    public void setBackgroundColor(int c) {}
    public void setBackground(android.graphics.drawable.Drawable d) { bg = d; }
    public android.graphics.drawable.Drawable getBackground() { return bg; }
    public void setPadding(int l, int t, int r, int b) {}
    public void setElevation(float e) {}
    public float getElevation() { return 0; }
    public void setContentDescription(CharSequence c) {}
    public CharSequence getContentDescription() { return null; }
    public void setOnClickListener(OnClickListener l) {}
    public void setLayoutParams(ViewGroup.LayoutParams p) { lp = p; }
    public ViewGroup.LayoutParams getLayoutParams() { return lp; }
    public boolean performHapticFeedback(int k) { return true; }
    public boolean onTouchEvent(MotionEvent e) { return false; }
    protected void onDraw(android.graphics.Canvas c) {}
    /** Draws this view's window onto the screen image, clipped to the window. */
    public final void drawWindow(int[] px, int w, int h) {
        if (visibility != VISIBLE) return;
        android.graphics.Canvas c = new android.graphics.Canvas(px, w, h);
        c.clipRect(screenX, screenY, screenX + laidOutW, screenY + laidOutH);
        c.translate(screenX, screenY);
        onDraw(c);
    }
}
