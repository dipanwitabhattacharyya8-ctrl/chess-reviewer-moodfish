// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.content;
public class Intent {
    public static final int FLAG_ACTIVITY_NEW_TASK = 0x10000000, FLAG_ACTIVITY_SINGLE_TOP = 0x20000000, FLAG_ACTIVITY_CLEAR_TOP = 0x04000000;
    private final java.util.Map<String, Object> x = new java.util.HashMap<>();
    public Intent() {}
    public Intent(Context c, Class<?> k) {}
    public Intent addFlags(int f) { return this; }
    private String action;
    public Intent setAction(String a) { action = a; return this; }
    public String getAction() { return action; }
    public Intent putExtra(String k, int v) { x.put(k, v); return this; }
    public Intent putExtra(String k, boolean v) { x.put(k, v); return this; }
    public Intent putExtra(String k, Object v) { x.put(k, v); return this; }
    public int getIntExtra(String k, int d) { Object v = x.get(k); return v == null ? d : (Integer) v; }
    public boolean getBooleanExtra(String k, boolean d) { Object v = x.get(k); return v == null ? d : (Boolean) v; }
    public String getStringExtra(String k) { Object v = x.get(k); return v == null ? null : v.toString(); }
    @SuppressWarnings("unchecked") public <T> T getParcelableExtra(String k) { return (T) x.get(k); }
    @SuppressWarnings("unchecked") public <T> T getParcelableExtra(String k, Class<T> c) { return (T) x.get(k); }
}
