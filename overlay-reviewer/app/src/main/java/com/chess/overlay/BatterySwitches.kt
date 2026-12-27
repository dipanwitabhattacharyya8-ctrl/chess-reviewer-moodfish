package com.chess.overlay

import android.content.Context
import java.io.File

/**
 * Hidden switches for the 1.4 battery work, all off unless a file with that name exists in the app's files folder when
 * the overlay starts (same idea as `pin_slower_cores`):
 *
 *     adb shell run-as com.chess.overlay touch files/battery_c1
 *     adb shell run-as com.chess.overlay rm files/battery_c1
 *
 * With every switch off the app runs 1.3.0's code paths. They never change during a session.
 */
data class BatterySwitches(
    /** C1: read the whole screen for a game result only when something new is on it, not every 3 s. */
    val resultTextOnlyWhenNew: Boolean = false,
    /** C9 batched the writes to the log file. There is no log file any more, so it changes nothing; the switch file may stay. */
    val bufferedLog: Boolean = false,
    /** C10: the arrow's window covers the board, not the whole screen. */
    val boardSizedArrowWindow: Boolean = false,
    /** C2 and C3: read the board and cut the clock strips straight from the captured picture, without copying it. */
    val readCaptureInPlace: Boolean = false
) {
    val anyOn: Boolean get() = this != BatterySwitches()

    companion object {
        const val C1_FILE = "battery_c1"
        const val C9_FILE = "battery_c9"
        const val C10_FILE = "battery_c10"
        const val C2C3_FILE = "battery_c2c3"

        @Volatile
        var current = BatterySwitches()
            private set

        fun load(context: Context): BatterySwitches {
            fun on(name: String) = File(context.filesDir, name).exists()
            return BatterySwitches(
                resultTextOnlyWhenNew = on(C1_FILE),
                bufferedLog = on(C9_FILE),
                boardSizedArrowWindow = on(C10_FILE),
                readCaptureInPlace = on(C2C3_FILE)
            ).also { current = it }
        }
    }
}
