// Test stand-in for the replay check, not the real class.
package androidx.core.app;
public class NotificationCompat {
    public static final int PRIORITY_LOW = -1, PRIORITY_HIGH = 1;
    public static class BigTextStyle {
        public BigTextStyle bigText(CharSequence s) { return this; }
    }
    public static class Builder {
        public Builder(android.content.Context c, String id) {}
        public Builder setContentTitle(CharSequence s) { return this; }
        public Builder setContentText(CharSequence s) { return this; }
        public Builder setSmallIcon(int i) { return this; }
        public Builder setPriority(int p) { return this; }
        public Builder setAutoCancel(boolean b) { return this; }
        public Builder setOnlyAlertOnce(boolean b) { return this; }
        public Builder setStyle(BigTextStyle s) { return this; }
        public Builder setTimeoutAfter(long ms) { return this; }
        public Builder setContentIntent(android.app.PendingIntent i) { return this; }
        public Builder addAction(int icon, CharSequence title, android.app.PendingIntent i) { return this; }
        public android.app.Notification build() { return new android.app.Notification(); }
    }
}
