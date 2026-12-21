package com.chess.overlay

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Quick Settings tile to start or stop the Moodfish overlay.
 * Stopping calls stopService directly; starting opens MainActivity so Android's
 * MediaProjection permission prompt can run cleanly.
 */
class OverlayTileService : TileService() {

    companion object {
        const val EXTRA_START_FROM_TILE = "start_from_qs_tile"

        fun requestRefresh(context: Context) {
            try {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, OverlayTileService::class.java)
                )
            } catch (_: Exception) {}
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        if (OverlayService.instance != null) {
            stopService(Intent(this, OverlayService::class.java))
            syncTile(activeOverride = false)
            return
        }

        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_START_FROM_TILE, true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                4011,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun syncTile(activeOverride: Boolean? = null) {
        val tile = qsTile ?: return
        val running = activeOverride ?: (OverlayService.instance != null)
        tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Moodfish"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (running) "Running" else "Off"
        }
        tile.updateTile()
    }
}
