// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.content;
import java.io.File;
import java.util.HashMap;
import java.util.Map;
/** One shared fake phone: files dir, preferences, screen size. */
public class Context {
    public static final int MODE_PRIVATE = 0;
    public static final String MEDIA_PROJECTION_SERVICE = "media_projection", WINDOW_SERVICE = "window";
    /** The phone every Context in this process belongs to. */
    public static class Phone {
        public File filesDir; public android.content.res.Resources res; public android.content.res.AssetManager assets;
        public final android.content.pm.ApplicationInfo app = new android.content.pm.ApplicationInfo();
        public final Map<String, Object> services = new HashMap<>();
        public final Map<String, Object> prefs = new HashMap<>();
    }
    public static Phone phone;
    public Context getApplicationContext() { return this; }
    public File getFilesDir() { return phone.filesDir; }
    public String getPackageName() { return "com.chess.overlay"; }
    public android.content.res.Resources getResources() { return phone.res; }
    public android.content.res.AssetManager getAssets() { return phone.assets; }
    public android.content.pm.ApplicationInfo getApplicationInfo() { return phone.app; }
    public Object getSystemService(String n) { return phone.services.get(n); }
    @SuppressWarnings("unchecked") public final <T> T getSystemService(Class<T> c) { return (T) phone.services.get(c.getName()); }
    public void startActivity(Intent i) {}
    public SharedPreferences getSharedPreferences(String n, int m) {
        final Map<String, Object> p = phone.prefs;
        return new SharedPreferences() {
            public Map<String, ?> getAll() { return new java.util.HashMap<>(p); }
            public int getInt(String k, int d) { Object v = p.get(k); return v == null ? d : (Integer) v; }
            public boolean getBoolean(String k, boolean d) { Object v = p.get(k); return v == null ? d : (Boolean) v; }
            public String getString(String k, String d) { Object v = p.get(k); return v == null ? d : (String) v; }
            public Editor edit() {
                return new Editor() {
                    public Editor putInt(String k, int v) { p.put(k, v); return this; }
                    public Editor putBoolean(String k, boolean v) { p.put(k, v); return this; }
                    public Editor putString(String k, String v) { p.put(k, v); return this; }
                    public void apply() {}
                };
            }
        };
    }
}
