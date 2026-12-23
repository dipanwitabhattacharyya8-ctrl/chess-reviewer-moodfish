// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.media.projection;
public final class MediaProjectionManager {
    public MediaProjection getMediaProjection(int code, android.content.Intent data) { return new MediaProjection(); }
}
