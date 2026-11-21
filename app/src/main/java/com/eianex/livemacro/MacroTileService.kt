package com.eianex.livemacro

import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.eianex.livemacro.overlay.OverlayService

/** Quick Settings tile: pull down the shade in any game and toggle the floating controls. */
class MacroTileService : TileService() {
    private val listener: () -> Unit = { update() }

    override fun onStartListening() {
        OverlayService.listeners += listener
        update()
    }

    override fun onStopListening() {
        OverlayService.listeners -= listener
    }

    @SuppressLint("StartActivityAndCollapseDeprecated") // The old call only runs below Android 14.
    override fun onClick() {
        if (OverlayService.running) {
            Controls.hide(this)
            return
        }
        if (Settings.canDrawOverlays(this)) {
            try {
                startForegroundService(Intent(this, OverlayService::class.java))
                return
            } catch (_: Exception) {
                // Background start not allowed here; go through a brief invisible activity.
            }
        }
        val intent = Intent(this, ShowControlsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun update() {
        val tile = qsTile ?: return
        tile.state = if (OverlayService.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}

/** Invisible trampoline used by the tile when a direct start isn't allowed. */
class ShowControlsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Controls.show(this)
        finish()
    }
}
