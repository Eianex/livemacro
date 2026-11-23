package com.eianex.livemacro.server

import android.os.RemoteException
import com.eianex.livemacro.IScreenListener

/** Recognises two presses of a key within [windowUs]. */
class DoublePress(private val windowUs: Long = 700_000L) {
    private var last = Long.MIN_VALUE / 2

    /** Call on every key-down; returns true on the second press of a quick pair. */
    fun press(timeUs: Long): Boolean {
        val double = timeUs - last in 1..windowUs
        last = if (double) Long.MIN_VALUE / 2 else timeUs
        return double
    }
}

/**
 * Screen-off mode: the panel stays dark while everything keeps running.
 *  - Volume Up pressed twice quickly lights it again (watched on the kernel key devices, so it
 *    works with the panel off; the presses still change the volume as usual).
 *  - While active, the panel is switched off again every few seconds, because some phones
 *    turn it back on by themselves (for example when rotating).
 */
class ScreenOffController {
    @Volatile
    private var active = false
    private var listener: IScreenListener? = null
    private val keyStreams = ArrayList<EvdevStream>()
    private var watchdog: Thread? = null

    val isActive get() = active

    /** Returns whether Volume Up can wake the screen on this phone. */
    @Synchronized
    fun enable(l: IScreenListener?): Boolean {
        listener = l
        DisplayPower.set(false) // Throws if this phone can't do it.
        if (active) return keyStreams.isNotEmpty()
        active = true
        startKeyWatch()
        watchdog = Thread({
            while (active) {
                try {
                    Thread.sleep(3_000)
                } catch (_: InterruptedException) {
                    break
                }
                if (active) runCatching { DisplayPower.set(false) }
            }
        }, "screen-off-watchdog").apply {
            isDaemon = true
            start()
        }
        return keyStreams.isNotEmpty()
    }

    /** Leaves screen-off mode; [restore] lights the panel again (not wanted when the phone is asleep). */
    @Synchronized
    fun disable(reason: String, restore: Boolean = true) {
        val wasActive = active
        active = false
        watchdog?.interrupt()
        watchdog = null
        keyStreams.forEach { it.stop() }
        keyStreams.clear()
        if (restore) runCatching { DisplayPower.set(true) }
        val l = listener
        listener = null
        if (wasActive && l != null) {
            try {
                l.onScreenOn(reason)
            } catch (_: RemoteException) {
            }
        }
    }

    private fun startKeyWatch() {
        val paths = runCatching { TouchDevice.withKey("KEY_VOLUMEUP") }.getOrDefault(emptyList())
        for (path in paths) {
            val presses = DoublePress()
            val stream = EvdevStream(path) { t, type, code, value ->
                if (type == EV_KEY && code == KEY_VOLUMEUP && value == 1 && presses.press(t)) {
                    Thread { disable("volume") }.start()
                }
            }
            if (runCatching { stream.start() }.isSuccess) keyStreams.add(stream)
        }
    }

    private companion object {
        const val EV_KEY = 0x01
        const val KEY_VOLUMEUP = 115
    }
}
