package com.eianex.livemacro.server

import android.os.Process
import com.eianex.livemacro.shared.Frame
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Reads raw events from one kernel input device without grabbing it, so the events still
 * reach Android as usual. [onEvent] gets (time in µs, type, code, value) on a background thread.
 */
class EvdevStream(private val path: String, private val onEvent: (Long, Int, Int, Int) -> Unit) {
    @Volatile
    private var running = false
    private var channel: FileChannel? = null
    private var thread: Thread? = null

    fun start() {
        val ch = try {
            FileInputStream(path).channel
        } catch (e: Exception) {
            throw IllegalStateException("Cannot read $path: ${e.message}")
        }
        channel = ch
        running = true
        thread = Thread({ loop(ch) }, "evdev:$path").also {
            it.isDaemon = true
            it.start()
        }
    }

    fun stop() {
        running = false
        thread?.interrupt()
        try {
            channel?.close()
        } catch (_: Exception) {
        }
    }

    private fun loop(ch: FileChannel) {
        // struct input_event: timeval (2 longs) + u16 type + u16 code + s32 value.
        val eventSize = if (Process.is64Bit()) 24 else 16
        val buf = ByteBuffer.allocateDirect(eventSize * 128).order(ByteOrder.nativeOrder())
        try {
            while (running) {
                buf.clear()
                if (ch.read(buf) <= 0) break
                buf.flip()
                while (buf.remaining() >= eventSize) {
                    val sec: Long
                    val usec: Long
                    if (eventSize == 24) {
                        sec = buf.long
                        usec = buf.long
                    } else {
                        sec = buf.int.toLong()
                        usec = buf.int.toLong()
                    }
                    val type = buf.short.toInt() and 0xffff
                    val code = buf.short.toInt() and 0xffff
                    val value = buf.int
                    if (running) onEvent(sec * 1_000_000L + usec, type, code, value)
                }
            }
        } catch (_: Exception) {
            // Closed or interrupted by stop().
        } finally {
            try {
                ch.close()
            } catch (_: Exception) {
            }
        }
    }
}

/**
 * Reads the touchscreen's kernel event stream without grabbing it, so every touch still
 * reaches Android and the game as usual. Each finished report becomes one [Frame] with
 * absolute kernel timestamps and natural-orientation fractions.
 */
class EvdevReader(device: TouchDevice, sink: (Frame) -> Unit) {
    private val state = MultiTouchState(device)
    private val stream = EvdevStream(device.path) { t, type, code, value ->
        state.onEvent(t, type, code, value)?.let(sink)
    }

    fun start() = stream.start()

    fun stop() = stream.stop()
}

/** Linux multi-touch protocol B: slots, tracking ids, positions, SYN_REPORT. */
internal class MultiTouchState(private val dev: TouchDevice) {
    private val tracking = IntArray(MAX_SLOTS) { -1 }
    private val rawX = IntArray(MAX_SLOTS) { UNKNOWN }
    private val rawY = IntArray(MAX_SLOTS) { UNKNOWN }
    private var slot = 0
    private var dropped = false
    private var last: Frame? = null

    fun onEvent(timeUs: Long, type: Int, code: Int, value: Int): Frame? {
        when (type) {
            EV_ABS -> when (code) {
                ABS_MT_SLOT -> slot = value
                ABS_MT_TRACKING_ID -> if (slot in 0 until MAX_SLOTS) tracking[slot] = value
                ABS_MT_POSITION_X -> if (slot in 0 until MAX_SLOTS) rawX[slot] = value
                ABS_MT_POSITION_Y -> if (slot in 0 until MAX_SLOTS) rawY[slot] = value
            }
            EV_SYN -> when (code) {
                SYN_REPORT -> {
                    if (dropped) {
                        dropped = false
                        return null
                    }
                    return emit(timeUs)
                }
                SYN_DROPPED -> dropped = true
            }
        }
        return null
    }

    private fun emit(timeUs: Long): Frame? {
        var n = 0
        for (s in 0 until MAX_SLOTS) if (isDown(s)) n++
        val ids = IntArray(n)
        val xs = FloatArray(n)
        val ys = FloatArray(n)
        var i = 0
        for (s in 0 until MAX_SLOTS) {
            if (!isDown(s)) continue
            ids[i] = s
            xs[i] = dev.normX(rawX[s])
            ys[i] = dev.normY(rawY[s])
            i++
        }
        val f = Frame(timeUs, ids, xs, ys)
        val prev = last
        // Pressure-only reports change nothing we replay; skip them.
        if (prev == null && n == 0) return null
        if (prev != null && prev.samePointers(f)) return null
        last = f
        return f
    }

    private fun isDown(s: Int) = tracking[s] >= 0 && rawX[s] != UNKNOWN && rawY[s] != UNKNOWN

    companion object {
        const val MAX_SLOTS = 16
        const val UNKNOWN = Int.MIN_VALUE
        const val EV_SYN = 0x00
        const val EV_ABS = 0x03
        const val SYN_REPORT = 0x00
        const val SYN_DROPPED = 0x03
        const val ABS_MT_SLOT = 0x2f
        const val ABS_MT_POSITION_X = 0x35
        const val ABS_MT_POSITION_Y = 0x36
        const val ABS_MT_TRACKING_ID = 0x39
    }
}
