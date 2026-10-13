package com.eianex.livemacro.server

import com.eianex.livemacro.shared.Frame
import com.eianex.livemacro.shared.Macro

/**
 * Collects frames into gestures. A gesture that starts inside the exclude rectangle
 * (the floating controls: dragging them, tapping stop) is dropped as a whole, so the
 * saved macro contains only what happened in the game.
 */
class Recorder(private val excludeRect: () -> FloatArray?) {
    private val frames = ArrayList<Frame>()
    private var t0 = -1L
    private var lastCount = 0
    private var dropping = false
    private var lastDroppedStart = -1L

    @Synchronized
    fun onFrame(f: Frame) {
        val n = f.size
        if (lastCount == 0 && n > 0) {
            val r = excludeRect()
            dropping = r != null && (0 until n).any { i ->
                f.xs[i] >= r[0] && f.xs[i] <= r[2] && f.ys[i] >= r[1] && f.ys[i] <= r[3]
            }
            if (dropping) {
                lastDroppedStart = f.tUs
            } else if (t0 < 0) {
                t0 = f.tUs // The macro starts at the first real touch.
            }
        }
        if ((lastCount > 0 || n > 0) && !dropping && t0 >= 0) {
            frames.add(f.at(f.tUs - t0))
        }
        lastCount = n
    }

    @Synchronized
    fun finish(): Macro {
        // A gesture still held when recording stopped is released at its last position.
        if (lastCount > 0 && !dropping && frames.isNotEmpty()) {
            frames.add(Frame.empty(frames.last().tUs))
        }
        val lastFrame = frames.lastOrNull()?.tUs ?: 0L
        // Keep the pause between the last gesture and the stop tap, so loops keep their rhythm.
        val stopTap = if (t0 >= 0 && lastDroppedStart >= 0) lastDroppedStart - t0 else -1L
        val duration = if (stopTap > lastFrame) stopTap else lastFrame
        return Macro(duration, ArrayList(frames))
    }
}
