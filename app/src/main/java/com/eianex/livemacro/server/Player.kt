package com.eianex.livemacro.server

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import com.eianex.livemacro.IPlaybackListener
import com.eianex.livemacro.shared.Frame
import com.eianex.livemacro.shared.Geometry
import com.eianex.livemacro.shared.Macro
import java.util.TreeMap

/** Replays a macro as real multi-touch MotionEvents, with the recorded timing. */
class Player(
    private val macro: Macro,
    private val width: Int,
    private val height: Int,
    private val rotation: Int,
    speed: Float,
    private val loops: Int,
    private val listener: IPlaybackListener?,
    private val onDone: (Player) -> Unit,
) {
    @Volatile
    private var stopped = false
    private val speed = speed.coerceIn(0.1f, 10f)
    private val sequencer = TouchSequencer(::send)
    private var downTime = 0L
    private val tmp = FloatArray(2)

    @Volatile
    private var paused = false

    /** Time spent paused so far; the macro's clock ([now]) leaves it out. Player thread only. */
    private var pausedNs = 0L

    /** Fingers on screen when the pause began, pressed again on resume. Player thread only. */
    private var held: TreeMap<Int, FloatArray>? = null

    fun start() {
        Thread({ run() }, "macro-player").apply {
            priority = Thread.MAX_PRIORITY
            isDaemon = true
            start()
        }
    }

    fun stop() {
        stopped = true
    }

    /** Freezes playback where it is: held fingers lift, and [resume] carries on from there. */
    fun pause() {
        paused = true
    }

    fun resume() {
        paused = false
    }

    /** The macro's clock: real time minus the time spent paused. */
    private fun now() = System.nanoTime() - pausedNs

    private fun run() {
        var error: String? = null
        try {
            call { it.onStarted() }
            // Give the tap that started playback time to finish on its own.
            waitUntil(now() + 400_000_000L)
            var i = 0
            // A combination whose last step loops forever: everything once, then that part
            // again and again until stopped (the Repeat setting doesn't apply).
            val tail = macro.loopsForever
            while (!stopped && (tail || loops <= 0 || i < loops)) {
                i++
                val index = i
                call { it.onLoop(index) }
                playOnce(if (tail && i > 1) macro.loopFromUs else 0L)
            }
        } catch (t: Throwable) {
            error = t.message ?: t.toString()
        } finally {
            try {
                releaseAll()
            } catch (_: Throwable) {
            }
            onDone(this)
            val completed = !stopped && error == null
            val err = error
            call { it.onFinished(completed, err) }
        }
    }

    /** Plays the macro from [fromUs] to its end. */
    private fun playOnce(fromUs: Long = 0L) {
        val start = now()
        for (f in macro.frames) {
            if (f.tUs < fromUs) continue
            if (!waitUntil(start + ((f.tUs - fromUs) * 1000 / speed).toLong())) return
            apply(f)
        }
        releaseAll()
        waitUntil(start + ((macro.durationUs - fromUs) * 1000 / speed).toLong())
    }

    /** Sleeps until [target] (on the [now] clock), returning false if stopped meanwhile. */
    private fun waitUntil(target: Long): Boolean {
        while (!stopped) {
            if (paused) {
                holdPause()
                continue
            }
            val remaining = target - now()
            if (remaining <= 0) return true
            if (remaining > 2_000_000L) {
                Thread.sleep(minOf((remaining - 1_000_000L) / 1_000_000L, 50L))
            } else {
                Thread.yield()
            }
        }
        return false
    }

    /** Lifts every finger, waits for resume (or stop), then presses held fingers down again. */
    private fun holdPause() {
        val began = System.nanoTime()
        held = sequencer.snapshot()
        releaseAll()
        while (paused && !stopped) Thread.sleep(20)
        pausedNs += System.nanoTime() - began
        val fingers = held
        held = null
        if (!stopped && fingers != null && fingers.isNotEmpty()) sequencer.update(fingers)
    }

    private fun apply(f: Frame) {
        val target = TreeMap<Int, FloatArray>()
        for (i in 0 until f.size) {
            Geometry.toScreen(f.xs[i], f.ys[i], rotation, width, height, tmp)
            target[f.ids[i]] = floatArrayOf(
                tmp[0].coerceIn(0f, width - 1f),
                tmp[1].coerceIn(0f, height - 1f),
            )
        }
        sequencer.update(target)
    }

    private fun releaseAll() = sequencer.releaseAll()

    private fun send(action: Int, pointers: TreeMap<Int, FloatArray>) {
        if (action == MotionEvent.ACTION_DOWN) downTime = SystemClock.uptimeMillis()
        val n = pointers.size
        val props = arrayOfNulls<MotionEvent.PointerProperties>(n)
        val coords = arrayOfNulls<MotionEvent.PointerCoords>(n)
        var i = 0
        for ((id, p) in pointers) {
            props[i] = MotionEvent.PointerProperties().apply {
                this.id = id
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
            coords[i] = MotionEvent.PointerCoords().apply {
                x = p[0]
                y = p[1]
                pressure = 1f
                size = 0.05f
                touchMajor = 20f
                touchMinor = 20f
            }
            i++
        }
        val event = MotionEvent.obtain(
            downTime, SystemClock.uptimeMillis(), action, n, props, coords,
            0, 0, 1f, 1f, Injector.touchDeviceId, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        try {
            Injector.inject(event)
        } finally {
            event.recycle()
        }
    }

    private inline fun call(block: (IPlaybackListener) -> Unit) {
        val l = listener ?: return
        try {
            block(l)
        } catch (_: Exception) {
            // App went away; keep going so the gesture is finished cleanly.
        }
    }
}
