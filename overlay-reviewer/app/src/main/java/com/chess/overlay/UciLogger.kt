package com.chess.overlay

import java.util.function.Consumer

/**
 * Every line the app has to say about itself goes through here into [Events], which live in memory. Nothing is written to a
 * file or to Android's log: until 1.6 both held every move.
 */
object UciLogger {
    /** The replay check (verification/replay) reads the lines here as they come. Nothing in the app sets it. */
    @JvmField
    @Volatile
    var tap: Consumer<String>? = null

    fun log(msg: String) {
        // Results and the engine's memory of them never reach the events, not even in debug mode.
        Events.add(AppContract.forEvents(msg))
        tap?.accept(msg)
        if (ReplayRecorder.active) ReplayRecorder.onLog(msg)
    }
}
