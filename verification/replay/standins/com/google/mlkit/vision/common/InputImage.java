// Test stand-in for the replay check, not the real class.
package com.google.mlkit.vision.common;
public class InputImage {
    public final android.graphics.Bitmap bitmap;
    private InputImage(android.graphics.Bitmap b) { bitmap = b; }
    public static InputImage fromBitmap(android.graphics.Bitmap b, int rot) { return new InputImage(b); }
}
