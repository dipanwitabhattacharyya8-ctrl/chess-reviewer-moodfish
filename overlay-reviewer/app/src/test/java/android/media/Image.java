// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.media;
public abstract class Image implements AutoCloseable {
    public abstract static class Plane {
        public abstract int getRowStride();
        public abstract int getPixelStride();
        public abstract java.nio.ByteBuffer getBuffer();
    }
    public abstract Plane[] getPlanes();
    public abstract int getWidth();
    public abstract int getHeight();
    public abstract long getTimestamp();
    @Override public abstract void close();
}
