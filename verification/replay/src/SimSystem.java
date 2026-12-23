package replay;

/** Takes the place of java.lang.System inside the app's classes: same calls, virtual clock. */
public final class SimSystem {
    public static long currentTimeMillis() { return Sim.INSTANCE.getNow(); }
    public static long nanoTime() { return Sim.INSTANCE.getNow() * 1_000_000L; }
    public static void arraycopy(Object a, int i, Object b, int j, int n) { System.arraycopy(a, i, b, j, n); }
    public static void loadLibrary(String n) { throw new UnsatisfiedLinkError(n); }
    public static void load(String n) { throw new UnsatisfiedLinkError(n); }
    public static String getProperty(String n) { return System.getProperty(n); }
}
