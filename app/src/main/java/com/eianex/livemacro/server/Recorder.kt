package com.eianex.livemacro.server

import com.eianex.livemacro.shared.Frame
import com.eianex.livemacro.shared.Macro

/**
 * Collects frames into gestures. A gesture that starts inside the exclude rectangle
 * (the floating controls: dragging them, tapping pause or stop) is dropped as a whole, so the
 * saved macro contains only what happened in the game.
 *
 * While paused nothing is recorded, and the paused time is cut out of the timeline: the macro
 * continues right where it left off. Pause and resume points come from the kernel timestamps
 * of the taps on the bubble that triggered them, so the cut is exact.
 */
class Recorder(private val excludeRect: () -> FloatArray?) {
    private val frames = ArrayList<Frame>()
    private var t0 = -1L
    private var lastCount = 0
    private var dropping = false
    private var lastDroppedStart = -1L
    private var lastKept = -1L
    private var lastEvent = -1L

    private var paused = false
    private var pauseMark = -1L
    private var pausedTotal = 0L

    @Synchronized
    fun onFrame(f: Frame) {
        lastEvent = f.tUs
        val n = f.size
        if (lastCount == 0 && n > 0) {
            val r = excludeRect()
            val onBubble = r != null && (0 until n).any { i ->
                f.xs[i] >= r[0] && f.xs[i] <= r[2] && f.ys[i] >= r[1] && f.ys[i] <= r[3]
            }
            when {
                onBubble -> {
                    dropping = true
                    lastDroppedStart = f.tUs
                }
                paused -> dropping = true // Touches while paused are not part of the macro.
                else -> {
                    dropping = false
                    if (t0 < 0) t0 = f.tUs // The macro starts at the first real touch.
                }
            }
        }
        if ((lastCount > 0 || n > 0) && !dropping && t0 >= 0) {
            frames.add(f.at(f.tUs - t0 - pausedTotal))
            lastKept = f.tUs
        }
        lastCount = n
    }

    @Synchronized
    fun pause() {
        if (paused) return
        paused = true
        releaseHeldGesture()
        pauseMark = controlTapTime()
    }

    @Synchronized
    fun resume() {
        if (!paused) return
        paused = false
        val resumeMark = controlTapTime()
        if (t0 >= 0 && pauseMark >= t0) pausedTotal += maxOf(0L, resumeMark - pauseMark)
    }

    val isPaused: Boolean
        @Synchronized get() = paused

    @Synchronized
    fun finish(): Macro {
        releaseHeldGesture()
        val lastFrame = frames.lastOrNull()?.tUs ?: 0L
        if (t0 < 0) return Macro(0, ArrayList(frames))
        // Keep the pause between the last gesture and the stop (or pause) tap, so loops keep their rhythm.
        val endAbs = if (paused) pauseMark else controlTapTime()
        val end = endAbs - t0 - pausedTotal
        return Macro(maxOf(end, lastFrame), ArrayList(frames))
    }

    /** A kept gesture still held is released at its last position. */
    private fun releaseHeldGesture() {
        if (lastCount > 0 && !dropping && frames.isNotEmpty() && frames.last().size > 0) {
            frames.add(Frame.empty(frames.last().tUs))
            dropping = true // The rest of this touch is not recorded.
        }
    }

    /** When the user tapped the bubble for the current pause/resume/stop, or the latest event. */
    private fun controlTapTime(): Long =
        if (lastDroppedStart >= 0 && lastDroppedStart >= lastKept) lastDroppedStart else maxOf(lastEvent, lastKept)
}
