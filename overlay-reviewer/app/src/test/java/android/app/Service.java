// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.app;
public abstract class Service extends android.content.Context {
    public static final int START_NOT_STICKY = 2;
    public void onCreate() {}
    public int onStartCommand(android.content.Intent i, int f, int id) { return 0; }
    public void onDestroy() {}
    public abstract android.os.IBinder onBind(android.content.Intent i);
    public final void startForeground(int id, Notification n) {}
    public final void startForeground(int id, Notification n, int t) {}
    public final void stopSelf() {}
    protected void dump(java.io.FileDescriptor fd, java.io.PrintWriter w, String[] args) {}
}
