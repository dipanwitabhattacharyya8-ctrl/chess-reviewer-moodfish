// Test stand-in for the replay check, not the real class.
package com.google.mlkit.vision.text;
import android.graphics.Rect;
import java.util.List;
public class Text {
    public static class Base {
        private final String text; private final Rect box;
        Base(String t, Rect b) { text = t; box = b; }
        public String getText() { return text; }
        public Rect getBoundingBox() { return box; }
    }
    public static class Element extends Base { public Element(String t, Rect b) { super(t, b); } }
    public static class Line extends Base {
        private final List<Element> e;
        public Line(String t, Rect b, List<Element> e) { super(t, b); this.e = e; }
        public List<Element> getElements() { return e; }
    }
    public static class TextBlock extends Base {
        private final List<Line> l;
        public TextBlock(String t, Rect b, List<Line> l) { super(t, b); this.l = l; }
        public List<Line> getLines() { return l; }
    }
    private final String text; private final List<TextBlock> blocks;
    public Text(String t, List<TextBlock> b) { text = t; blocks = b; }
    public String getText() { return text; }
    public List<TextBlock> getTextBlocks() { return blocks; }
}
