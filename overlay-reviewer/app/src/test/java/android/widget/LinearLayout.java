// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.widget;
public class LinearLayout extends android.view.ViewGroup {
    public static final int HORIZONTAL = 0, VERTICAL = 1;
    public static class LayoutParams extends android.view.ViewGroup.MarginLayoutParams { public LayoutParams(int w, int h) { super(w, h); } }
    public LinearLayout(android.content.Context c) { super(c); }
    public void setOrientation(int o) {}
    public int getOrientation() { return 0; }
    public void setGravity(int g) {}
    public int getGravity() { return 0; }
}
