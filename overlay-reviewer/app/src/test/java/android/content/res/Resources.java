// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.content.res;
public class Resources {
    public final android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
    public int statusBarHeight;
    public Resources(int w, int h, int dpi) {
        dm.widthPixels = w; dm.heightPixels = h; dm.densityDpi = dpi; dm.density = dm.scaledDensity = dpi / 160f;
        statusBarHeight = Math.round(32 * dm.density);
    }
    public android.util.DisplayMetrics getDisplayMetrics() { return dm; }
    public int getIdentifier(String name, String type, String pkg) { return name.equals("status_bar_height") ? 1 : 0; }
    public int getDimensionPixelSize(int id) { return id == 1 ? statusBarHeight : 0; }
}
