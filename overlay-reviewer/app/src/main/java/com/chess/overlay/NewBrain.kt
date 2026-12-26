package com.chess.overlay

import android.content.Context
import java.io.File

/**
 * The new human brain (Allie 2.2, the same as Next Move's on the PC): a native helper beside the engine, plus 0.8 GB of
 * weights that tools/push_brain.py puts into filesDir/allie over adb (they are not in the APK, so updates stay small).
 * Without the helper or the weights the app plays exactly as before.
 */
object NewBrain {
    const val HELPER = "liballie_sidecar.so"

    /** The files the helper opens, with the least size of a whole one (a copy that was cut short is not used). */
    private val FILES = mapOf("model.safetensors" to 700_000_000L, "look.safetensors" to 60_000_000L, "strength.json" to 10L)

    fun dir(context: Context): File = File(context.filesDir, "allie")

    fun isInstalled(context: Context): Boolean =
        File(context.applicationInfo.nativeLibraryDir, HELPER).isFile && filesOk(dir(context))

    /** Installed and switched on: the human levels of the next overlay start are played by it. */
    fun isOn(context: Context): Boolean = PreferencesManager.isNewBrainWanted(context) && isInstalled(context)

    /** What the screen and the game log call the way a level is played. */
    fun playStyle(context: Context, config: EngineConfig): String =
        if (!config.fullPower && isOn(context)) LABEL else config.mode.uciValue

    fun filesOk(dir: File, leastSize: (Long) -> Long = { it }): Boolean =
        FILES.all { (name, least) -> File(dir, name).let { it.isFile && it.length() >= leastSize(least) } }

    const val LABEL = "New brain"
}
