// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.widget;
public class TextView extends android.view.View {
    private CharSequence text = "";
    public TextView(android.content.Context c) { super(c); }
    public CharSequence getText() { return text; }
    public final void setText(CharSequence t) { text = t; }
    public void setTextColor(int c) {}
    public void setTextSize(int unit, float s) {}
    public void setGravity(int g) {}
    public int getGravity() { return 0; }
    public void setMaxLines(int n) {}
    public int getMaxLines() { return 0; }
    public void setMaxWidth(int n) {}
    public int getMaxWidth() { return 0; }
    public void setMinWidth(int n) {}
    public int getMinWidth() { return 0; }
    public void setSingleLine(boolean b) {}
    public boolean isSingleLine() { return false; }
}
