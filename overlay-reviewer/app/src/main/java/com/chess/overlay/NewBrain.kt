package com.chess.overlay

import android.content.Context
import java.io.File

/**
 * The new human brain (Allie, the same as Next Move's on the PC): a native helper beside the engine, plus 0.8 GB of weights
 * in filesDir/allie, from a brain file or from tools/push_brain.py. Without them the engine's stand-in plays.
 * What counts as whole is [EngineStore.brainId]'s business.
 */
object NewBrain {
    const val HELPER = "liballie_sidecar.so"
    const val LABEL = "New brain"

    fun dir(context: Context): File = File(context.filesDir, "allie")
}
