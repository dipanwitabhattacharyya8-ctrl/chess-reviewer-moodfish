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
    public Process start() { return new FakeEngine(); }
}
