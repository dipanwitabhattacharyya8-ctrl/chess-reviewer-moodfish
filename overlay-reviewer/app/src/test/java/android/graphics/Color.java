// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.graphics;
public class Color {
    public static final int WHITE = 0xFFFFFFFF, BLACK = 0xFF000000, TRANSPARENT = 0;
    public static int alpha(int c) { return c >>> 24; }
    public static int red(int c) { return (c >> 16) & 0xFF; }
    public static int green(int c) { return (c >> 8) & 0xFF; }
    public static int blue(int c) { return c & 0xFF; }
    public static int rgb(int r, int g, int b) { return 0xFF000000 | (r << 16) | (g << 8) | b; }
    public static int argb(int a, int r, int g, int b) { return (a << 24) | (r << 16) | (g << 8) | b; }
}
