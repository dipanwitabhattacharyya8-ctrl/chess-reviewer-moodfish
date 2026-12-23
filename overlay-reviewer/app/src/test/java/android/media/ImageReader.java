// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.media;
public class ImageReader implements AutoCloseable {
    /** Where the next captured frame comes from; null means no new frame. */
    public static volatile java.util.function.Supplier<Image> source = () -> null;
    public static ImageReader newInstance(int w, int h, int fmt, int max) { return new ImageReader(); }
    public android.view.Surface getSurface() { return new android.view.Surface(); }
    public Image acquireLatestImage() { return source.get(); }
    @Override public void close() {}
}
