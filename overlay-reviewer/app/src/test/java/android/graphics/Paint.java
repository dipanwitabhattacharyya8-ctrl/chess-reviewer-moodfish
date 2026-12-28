// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.graphics;
public class Paint {
    public static final int ANTI_ALIAS_FLAG = 1;
    public enum Style { FILL, STROKE, FILL_AND_STROKE }
    public enum Join { MITER, ROUND, BEVEL }
    public enum Align { LEFT, CENTER, RIGHT }
    private int color = 0xFF000000; private Style style = Style.FILL; private Join join = Join.MITER;
    private Align align = Align.LEFT; private float strokeWidth, textSize = 12f; private boolean bold;
    public Paint() {}
    public Paint(int flags) {}
    public int getColor() { return color; }
    public void setColor(int c) { color = c; }
    public int getAlpha() { return color >>> 24; }
    public void setAlpha(int a) { color = (color & 0xFFFFFF) | (a << 24); }
    public Style getStyle() { return style; }
    public void setStyle(Style s) { style = s; }
    public Join getStrokeJoin() { return join; }
    public void setStrokeJoin(Join j) { join = j; }
    public float getStrokeWidth() { return strokeWidth; }
    public void setStrokeWidth(float w) { strokeWidth = w; }
    public float getTextSize() { return textSize; }
    public void setTextSize(float s) { textSize = s; }
    public Align getTextAlign() { return align; }
    public void setTextAlign(Align a) { align = a; }
    public final boolean isFakeBoldText() { return bold; }
    public void setFakeBoldText(boolean b) { bold = b; }
    public float ascent() { return -0.9f * textSize; }
    public float descent() { return 0.25f * textSize; }
    private float textScaleX = 1f;
    public void setTextScaleX(float s) { textScaleX = s; }
    public float getTextScaleX() { return textScaleX; }
    public float measureText(String t) { return t.length() * 0.55f * textSize * textScaleX; }
}
