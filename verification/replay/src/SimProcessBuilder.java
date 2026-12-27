package replay;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Takes the place of java.lang.ProcessBuilder inside the app's classes: starts the scripted engine. */
public final class SimProcessBuilder {
    private final Map<String, String> env = new HashMap<>();
    public SimProcessBuilder(List<String> cmd) {}
    public Map<String, String> environment() { return env; }
    public SimProcessBuilder redirectErrorStream(boolean b) { return this; }
    /** Fix tests only: runs inside start(), as if something happened while the engine was being launched. */
    public static volatile Runnable onStart;
    /** The last engine started. */
    public static volatile FakeEngine last;
    public Process start() {
        FakeEngine e = new FakeEngine(env);
        last = e;
        Runnable r = onStart;
        if (r != null) { onStart = null; r.run(); }
        return e;
    }
}
