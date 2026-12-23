// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.graphics;
/** Draws smooth-edged shapes straight onto an opaque screen image, so tests can compare what two versions put on screen. */
public class Canvas {
    private interface Shape { /** Distance to the edge in pixels, negative inside. */ double dist(double x, double y); }
    private final int[] px; private final int w, h;
    private int cl, ct, cr, cb; private float tx, ty;
    public Canvas(Bitmap b) { this(b.raw(), b.getWidth(), b.getHeight()); }
    public Canvas(int[] px, int w, int h) { this.px = px; this.w = w; this.h = h; cr = w; cb = h; }
    public void translate(float dx, float dy) { tx += dx; ty += dy; }
    /** In screen coordinates; call before translate. */
    public boolean clipRect(int l, int t, int r, int b) { cl = Math.max(cl, l); ct = Math.max(ct, t); cr = Math.min(cr, r); cb = Math.min(cb, b); return cl < cr && ct < cb; }
    public void drawColor(int c) { throw new UnsupportedOperationException("not needed by the tests"); }
    public void drawBitmap(Bitmap b, float x, float y, Paint p) { throw new UnsupportedOperationException("not needed by the tests"); }

    private void paint(double l, double t, double r, double b, Paint p, Shape s) {
        final boolean stroke = p.getStyle() == Paint.Style.STROKE;
        final double half = p.getStrokeWidth() / 2.0;
        final double grow = (stroke ? half : 0) + 1;
        final int c = p.getColor(); final double alpha = (c >>> 24) / 255.0;
        final int x0 = Math.max(cl, (int) Math.floor(l + tx - grow)), x1 = Math.min(cr, (int) Math.ceil(r + tx + grow));
        final int y0 = Math.max(ct, (int) Math.floor(t + ty - grow)), y1 = Math.min(cb, (int) Math.ceil(b + ty + grow));
        for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) {
            double d = s.dist(x + 0.5 - tx, y + 0.5 - ty);
            if (stroke) d = Math.abs(d) - half;
            final double a = Math.max(0, Math.min(1, 0.5 - d)) * alpha;
            if (a <= 0) continue;
            final int o = px[y * w + x];
            px[y * w + x] = 0xFF000000 | (mix(o >> 16, c >> 16, a) << 16) | (mix(o >> 8, c >> 8, a) << 8) | mix(o, c, a);
        }
    }
    private static int mix(int a, int b, double t) { return (int) Math.round((a & 255) * (1 - t) + (b & 255) * t); }

    public void drawRoundRect(RectF r, float rx, float ry, Paint p) {
        final double cx = r.centerX(), cy = r.centerY(), hw = r.width() / 2.0 - rx, hh = r.height() / 2.0 - rx;
        paint(r.left, r.top, r.right, r.bottom, p, (x, y) -> {
            final double qx = Math.abs(x - cx) - hw, qy = Math.abs(y - cy) - hh;
            return Math.hypot(Math.max(qx, 0), Math.max(qy, 0)) + Math.min(Math.max(qx, qy), 0) - rx;
        });
    }
    public void drawCircle(float cx, float cy, float r, Paint p) { paint(cx - r, cy - r, cx + r, cy + r, p, (x, y) -> Math.hypot(x - cx, y - cy) - r); }
    public void drawPath(Path path, Paint p) {
        // Snapped to 1/64 px on the screen, about what real drawing engines keep, so float noise doesn't show.
        final double[][] q = new double[path.pts.size()][];
        for (int i = 0; i < q.length; i++) { final float[] a = path.pts.get(i); q[i] = new double[] { Math.rint((a[0] + (double) tx) * 64) / 64 - tx, Math.rint((a[1] + (double) ty) * 64) / 64 - ty }; }
        double l = 1e9, t = 1e9, r = -1e9, b = -1e9;
        for (double[] a : q) { l = Math.min(l, a[0]); r = Math.max(r, a[0]); t = Math.min(t, a[1]); b = Math.max(b, a[1]); }
        paint(l, t, r, b, p, (x, y) -> {
            double best = 1e18; boolean in = false;
            for (int i = 0, j = q.length - 1; i < q.length; j = i++) {
                final double ax = q[j][0], ay = q[j][1], ex = q[i][0] - ax, ey = q[i][1] - ay;
                final double len = ex * ex + ey * ey;
                final double k = len == 0 ? 0 : Math.max(0, Math.min(1, ((x - ax) * ex + (y - ay) * ey) / len));
                best = Math.min(best, Math.hypot(x - ax - k * ex, y - ay - k * ey));
                if ((q[i][1] > y) != (ay > y) && x < (ax - q[i][0]) * (y - q[i][1]) / (ay - q[i][1]) + q[i][0]) in = !in;
            }
            return in ? -best : best;
        });
    }
    /** Not real letters: a fixed pattern of small blocks per character. */
    public void drawText(String s, float x, float y, Paint p) {
        final float tw = p.measureText(s), cw = tw / s.length(), size = p.getTextSize();
        final float left = p.getTextAlign() == Paint.Align.CENTER ? x - tw / 2f : x;
        for (int i = 0; i < s.length(); i++) {
            final int bits = s.charAt(i) * 0x9E3779B1;
            for (int k = 0; k < 15; k++) if (((bits >>> k) & 1) != 0) {
                final float bx = left + i * cw + (k % 3) * cw / 4f, by = y - size * 0.7f + (k / 3) * size * 0.14f;
                drawRoundRect(new RectF(bx, by, bx + cw / 4f, by + size * 0.14f), 0, 0, p);
            }
        }
    }
}
