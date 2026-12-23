// Test stand-in for the replay check, not the real class.
package com.google.mlkit.vision.text;
public class TextRecognition {
    public static volatile TextRecognizer shared;
    public static TextRecognizer getClient(TextRecognizerOptionsInterface o) { return shared; }
}
