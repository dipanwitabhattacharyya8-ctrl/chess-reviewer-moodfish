// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.graphics;
/** One closed outline made of straight lines. */
public class Path {
    final java.util.ArrayList<float[]> pts = new java.util.ArrayList<>();
    public void reset() { pts.clear(); }
    public void moveTo(float x, float y) { pts.add(new float[] {x, y}); }
    public void lineTo(float x, float y) { pts.add(new float[] {x, y}); }
    public void close() {}
    public boolean isEmpty() { return pts.isEmpty(); }
}
