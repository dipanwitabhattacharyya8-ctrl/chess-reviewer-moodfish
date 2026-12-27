package com.chess.overlay

import android.content.Context
import java.io.File

/**
 * The battery savings, on unless a hidden file `battery_off` is in the app's files folder when the overlay starts (to
 * compare the two, or if a saving ever misbehaves):
 *
 *     adb shell run-as com.chess.overlay touch files/battery_off
 *     adb shell run-as com.chess.overlay rm files/battery_off
 *
 * They never change during a session. Off, the app reads the screen as 1.3.0 did.
 */
data class BatterySwitches(
    /** C1: read the whole screen for a game result only when something new is on it, not every 3 s. */
    val resultTextOnlyWhenNew: Boolean = false,
    /** C10: the arrow's window covers the board, not the whole screen. */
    val boardSizedArrowWindow: Boolean = false,
    /** C2 and C3: read the board and cut the clock strips straight from the captured picture, without copying it. */
    val readCaptureInPlace: Boolean = false
) {
    val anyOn: Boolean get() = this != BatterySwitches()

    companion object {
        const val OFF_FILE = "battery_off"

        @Volatile
        var current = BatterySwitches()
            private set

        fun load(context: Context): BatterySwitches {
            val on = !File(context.filesDir, OFF_FILE).exists()
            return BatterySwitches(resultTextOnlyWhenNew = on, boardSizedArrowWindow = on, readCaptureInPlace = on).also { current = it }
        }
    }
}
