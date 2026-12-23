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
