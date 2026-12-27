// Test stand-in for the replay check, not the real class.
package com.chess.overlay

import android.app.Activity
import android.content.Context

/** The two screens the replay check leaves out. */
class MainActivity : Activity()

class OverlayTileService {
    companion object {
        const val EXTRA_START_FROM_TILE = "start_from_tile"
        fun requestRefresh(context: Context) {}
    }
}

/** Android's record of how the app ended, which the stand-in phone doesn't keep. */
object AppExits {
    fun step(context: Context, step: String) {}
    fun sinceLastLook(context: Context): List<String> = emptyList()
    fun watchCrashes(save: (String) -> Unit) {}
    fun where(e: Throwable): String = e.toString()
    fun mainThreadStuck(): String? = null
    fun memory() = org.json.JSONObject()
}
