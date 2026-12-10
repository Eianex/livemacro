package com.eianex.livemacro.server

import com.eianex.livemacro.shared.Frame
import com.eianex.livemacro.shared.Gesture
import com.eianex.livemacro.shared.Gestures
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

    /** Position in the macro's timeline where recording stopped for the pause (-1: nothing yet). */
    private var pausePos = -1L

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
        pausePos = if (t0 >= 0) maxOf(0L, pauseMark - t0 - pausedTotal) else -1L
    }

    @Synchronized
    fun resume() {
        if (!paused) return
        paused = false
        val resumeMark = controlTapTime()
        // The macro continues from pausePos (moved back by any undo while paused).
        if (t0 >= 0 && pausePos >= 0) pausedTotal = maxOf(0L, resumeMark - t0 - pausePos)
    }

    /** Gestures recorded so far (for the bubble's counter). */
    @Synchronized
    fun gestureCount(): Int {
        var n = 0
        var prev = 0
        for (f in frames) {
            if (prev == 0 && f.size > 0) n++
            prev = f.size
        }
        return n
    }

    /**
     * While paused: removes the last recorded gesture and returns it (null if there is none).
     * The timeline goes back to where that gesture started, so after resuming the next gesture
     * follows the previous one as if the undone gesture had never happened.
     */
    @Synchronized
    fun undoLast(): Gesture? {
        if (!paused || frames.isEmpty()) return null
        var end = frames.size - 1
        while (end >= 0 && frames[end].size > 0) end-- // The closing (empty) frame.
        if (end < 0) return null
        var start = end - 1
        if (start < 0) {
            frames.removeAt(end)
            return null
        }
        while (start > 0 && frames[start - 1].size > 0) start--
        val removed = ArrayList(frames.subList(start, frames.size))
        frames.subList(start, frames.size).clear()
        val g = Gestures.split(removed).firstOrNull()
        if (frames.isEmpty()) {
            // Everything undone: the macro starts again at the next real touch.
            t0 = -1L
            pausedTotal = 0L
            pausePos = -1L
        } else {
            pausePos = removed.first().tUs
        }
        return g
    }

    val isPaused: Boolean
        @Synchronized get() = paused

    @Synchronized
    fun finish(): Macro {
        releaseHeldGesture()
        val lastFrame = frames.lastOrNull()?.tUs ?: 0L
        if (t0 < 0) return Macro(0, ArrayList(frames))
        // Keep the pause between the last gesture and the stop (or pause) tap, so loops keep their rhythm.
        val end = if (paused) maxOf(pausePos, 0L) else controlTapTime() - t0 - pausedTotal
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
