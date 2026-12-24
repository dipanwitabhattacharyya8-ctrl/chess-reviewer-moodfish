package com.chess.overlay

import android.content.Context
import java.io.File

/**
 * AI chip files from 1.0 and 1.1 that no version since uses: the GPU context cache and the 23M graph for the AI chip
 * (about 107 MB together). They stayed in the app's files after the update; the overlay deletes them when it starts.
 */
object OldAiFiles {
    val NAMES = listOf("maia_gpu_ctx.onnx", "maia3-23m-noeinsum.graph")

    fun remove(context: Context) {
        for (name in NAMES) {
            val f = File(context.filesDir, name)
            if (!f.exists()) continue
            val bytes = f.length()
            UciLogger.init(context)
            UciLogger.log(if (f.delete()) "OLD_AI_FILE_REMOVED $name bytes=$bytes" else "OLD_AI_FILE_NOT_REMOVED $name bytes=$bytes")
        }
    }
}
