// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.animation;
/** Jumps to the end value when its time is up. */
public class ValueAnimator extends Animator {
    public interface AnimatorUpdateListener { void onAnimationUpdate(ValueAnimator a); }
    private final java.util.List<AnimatorUpdateListener> us = new java.util.ArrayList<>();
    private float value, end; private long dur; private boolean running;
    private final Runnable finish = () -> { if (!running) return; running = false; value = end;
        for (AnimatorUpdateListener u : us) u.onAnimationUpdate(this); for (AnimatorListener l : ls) l.onAnimationEnd(this); };
    public static ValueAnimator ofFloat(float... v) { ValueAnimator a = new ValueAnimator(); a.value = v[0]; a.end = v[v.length - 1]; return a; }
    public ValueAnimator setDuration(long d) { dur = d; return this; }
    public long getDuration() { return dur; }
    public void addUpdateListener(AnimatorUpdateListener l) { us.add(l); }
    public Object getAnimatedValue() { return value; }
    public void start() { running = true; android.os.Looper.queue.post(finish, dur); }
    public void cancel() { if (!running) return; running = false; android.os.Looper.queue.remove(finish);
        for (AnimatorListener l : ls) { l.onAnimationCancel(this); l.onAnimationEnd(this); } }
}
