// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.graphics;
import java.nio.Buffer;
import java.nio.ByteBuffer;
/** ARGB_8888 only. Memory order is R,G,B,A as on Android; getPixels gives 0xAARRGGBB. */
public final class Bitmap {
    public enum Config { ALPHA_8, RGB_565, ARGB_8888 }
    private int[] px;
    private final int w, h;
    /** Bytes written by whole-bitmap copies, so tests can count full-screen traffic. */
    public static long bytesMoved;
    private Bitmap(int w, int h) {
        if (w <= 0 || h <= 0) throw new IllegalArgumentException("width and height must be > 0");
        this.w = w; this.h = h; this.px = new int[w * h];
    }
    public static Bitmap createBitmap(int w, int h, Config c) { return new Bitmap(w, h); }
    public static Bitmap createBitmap(Bitmap s, int x, int y, int w, int h) {
        s.check();
        if (x < 0 || y < 0 || x + w > s.w || y + h > s.h) throw new IllegalArgumentException("outside the bitmap");
        Bitmap b = new Bitmap(w, h);
        for (int r = 0; r < h; r++) System.arraycopy(s.px, (y + r) * s.w + x, b.px, r * w, w);
        bytesMoved += 4L * w * h;
        return b;
    }
    public static Bitmap createScaledBitmap(Bitmap s, int w, int h, boolean filter) {
        Bitmap b = new Bitmap(w, h);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) b.px[y * w + x] = s.px[(y * s.h / h) * s.w + x * s.w / w];
        return b;
    }
    private void check() { if (px == null) throw new IllegalStateException("bitmap is recycled"); }
    public int getWidth() { return w; }
    public int getHeight() { return h; }
    public boolean isRecycled() { return px == null; }
    public void recycle() { px = null; }
    public Bitmap copy(Config c, boolean mutable) { check(); return createBitmap(this, 0, 0, w, h); }
    public int getPixel(int x, int y) { check(); return px[y * w + x]; }
    public void setPixel(int x, int y, int c) { check(); px[y * w + x] = c; }
    public void getPixels(int[] out, int off, int stride, int x, int y, int ww, int hh) {
        check();
        for (int r = 0; r < hh; r++) System.arraycopy(px, (y + r) * w + x, out, off + r * stride, ww);
        bytesMoved += 4L * ww * hh;
    }
    public void setPixels(int[] in, int off, int stride, int x, int y, int ww, int hh) {
        check();
        for (int r = 0; r < hh; r++) System.arraycopy(in, off + r * stride, px, (y + r) * w + x, ww);
        bytesMoved += 4L * ww * hh;
    }
    public void copyPixelsFromBuffer(Buffer src) {
        check();
        ByteBuffer b = (ByteBuffer) src;
        if (b.remaining() < px.length * 4) throw new RuntimeException("Buffer not large enough for pixels");
        java.nio.IntBuffer ib = b.slice().order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        ib.get(px);
        for (int i = 0; i < px.length; i++) px[i] = swap(px[i]);
        b.position(b.position() + px.length * 4);
        bytesMoved += 4L * px.length;
    }
    public void copyPixelsToBuffer(Buffer dst) {
        check();
        ByteBuffer b = (ByteBuffer) dst;
        int at = b.position();
        java.nio.IntBuffer ib = b.slice().order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        for (int v : px) ib.put(swap(v));
        b.position(at + px.length * 4);
    }
    /** R,G,B,A little-endian int to 0xAARRGGBB, and back. */
    public static int swap(int v) { return (v & 0xFF00FF00) | ((v & 0xFF) << 16) | ((v >>> 16) & 0xFF); }
    /** Test access. */
    public int[] raw() { check(); return px; }
}
