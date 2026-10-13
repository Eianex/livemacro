package com.eianex.livemacro

import android.content.Context
import android.content.Intent
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.net.Uri
import android.provider.Settings
import android.view.Display
import android.widget.Toast
import com.eianex.livemacro.overlay.OverlayService

/** The display as it is right now: real size in the current rotation, and that rotation. */
class ScreenInfo(val width: Int, val height: Int, val rotation: Int) {
    companion object {
        fun current(context: Context): ScreenInfo {
            val d = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            val p = Point()
            @Suppress("DEPRECATION")
            d.getRealSize(p)
            return ScreenInfo(p.x, p.y, d.rotation)
        }
    }
}

/** Showing and hiding the floating controls, from anywhere (app, tile, notification). */
object Controls {
    fun show(caller: Context) {
        // The caller may be a short-lived activity; the async path below outlives it.
        val context = caller.applicationContext
        if (Settings.canDrawOverlays(context)) {
            start(context)
            return
        }
        val svc = Backend.service
        if (svc == null) {
            openOverlaySettings(context)
            return
        }
        // Shizuku can grant "display over other apps" without a trip to Settings.
        Backend.io.execute {
            try {
                svc.grantPermissions(context.packageName)
            } catch (_: Exception) {
            }
            Backend.ui {
                if (Settings.canDrawOverlays(context)) start(context) else openOverlaySettings(context)
            }
        }
    }

    fun hide(context: Context) {
        context.stopService(Intent(context, OverlayService::class.java))
    }

    private fun start(context: Context) {
        try {
            context.startForegroundService(Intent(context, OverlayService::class.java))
        } catch (e: Exception) {
            Toast.makeText(context, "Couldn't show the controls: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun openOverlaySettings(context: Context) {
        Toast.makeText(context, "Allow LiveMacro to display over other apps", Toast.LENGTH_LONG).show()
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
