// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.graphics;
public class RectF {
    public float left, top, right, bottom;
    public RectF() {}
    public RectF(float l, float t, float r, float b) { set(l, t, r, b); }
    public void set(float l, float t, float r, float b) { left = l; top = t; right = r; bottom = b; }
    public void set(Rect r) { set(r.left, r.top, r.right, r.bottom); }
    public void setEmpty() { left = top = right = bottom = 0f; }
    public final boolean isEmpty() { return left >= right || top >= bottom; }
    public final float centerX() { return (left + right) * 0.5f; }
    public final float centerY() { return (top + bottom) * 0.5f; }
    public final float width() { return right - left; }
    public final float height() { return bottom - top; }
}
