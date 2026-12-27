// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.app;
public class PendingIntent {
    public static final int FLAG_IMMUTABLE = 1 << 26;
    public static final int FLAG_UPDATE_CURRENT = 1 << 27;
    public static PendingIntent getService(android.content.Context c, int code, android.content.Intent i, int flags) { return new PendingIntent(); }
    public static PendingIntent getActivity(android.content.Context c, int code, android.content.Intent i, int flags) { return new PendingIntent(); }
}
