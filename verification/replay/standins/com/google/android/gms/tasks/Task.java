// Test stand-in for the replay check, not the real class.
package com.google.android.gms.tasks;
/** Finishes after its caller has added the listeners: listeners run from the main queue, as with ML Kit. */
public class Task<T> {
    private final T result; private final Exception error; private final long delayMs;
    public Task(T result, Exception error, long delayMs) { this.result = result; this.error = error; this.delayMs = delayMs; }
    public Task<T> addOnSuccessListener(OnSuccessListener<? super T> l) {
        if (error == null) android.os.Looper.queue.post(() -> l.onSuccess(result), delayMs); return this; }
    public Task<T> addOnFailureListener(OnFailureListener l) {
        if (error != null) android.os.Looper.queue.post(() -> l.onFailure(error), delayMs); return this; }
}
