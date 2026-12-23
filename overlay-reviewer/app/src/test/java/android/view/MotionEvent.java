// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.view;
public final class MotionEvent {
    public static final int ACTION_DOWN = 0, ACTION_UP = 1, ACTION_MOVE = 2, ACTION_CANCEL = 3;
    public int getAction() { return 0; } public float getRawX() { return 0; } public float getRawY() { return 0; }
}
