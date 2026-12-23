package replay;

/** Takes the place of kotlinx.coroutines.Dispatchers inside the app's classes: one task at a time, in order. */
public final class SimDispatchers {
    public static kotlinx.coroutines.CoroutineDispatcher getDefault() { return SimDispatcher.INSTANCE; }
    public static kotlinx.coroutines.CoroutineDispatcher getIO() { return SimDispatcher.INSTANCE; }
}
