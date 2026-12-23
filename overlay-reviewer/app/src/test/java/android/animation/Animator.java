// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.animation;
public abstract class Animator {
    public interface AnimatorListener { void onAnimationStart(Animator a); void onAnimationEnd(Animator a); void onAnimationCancel(Animator a); void onAnimationRepeat(Animator a); }
    protected final java.util.List<AnimatorListener> ls = new java.util.ArrayList<>();
    public void addListener(AnimatorListener l) { ls.add(l); }
}
