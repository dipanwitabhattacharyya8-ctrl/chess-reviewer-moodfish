// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.media.projection;
public final class MediaProjection {
    public static volatile boolean fail = false;
    public abstract static class Callback { public void onStop() {} }
    public void registerCallback(Callback c, android.os.Handler h) {}
    public void unregisterCallback(Callback c) {}
    public android.hardware.display.VirtualDisplay createVirtualDisplay(String n, int w, int h, int dpi, int flags,
        android.view.Surface s, android.hardware.display.VirtualDisplay.Callback c, android.os.Handler hd) {
        if (fail) throw new SecurityException("the permission was taken back");
        return new android.hardware.display.VirtualDisplay();
    }
    public void stop() {}
}
