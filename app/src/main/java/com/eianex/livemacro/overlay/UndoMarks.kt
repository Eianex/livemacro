package com.eianex.livemacro.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import androidx.core.animation.doOnEnd

/**
 * What undo shows on screen, in red, on a window that lets every touch through:
 *  - an undone tap: a red ✕ where it was (the tap is not repeated);
 *  - an undone drag: its path drawn backwards in step with the reverse drag being performed.
 */
class UndoMarks(private val context: Context, private val wm: WindowManager) {

    /** One finger's reversed track in screen pixels, with times (ms from the start of the reverse drag). */
    class Track(val ts: LongArray, val xs: FloatArray, val ys: FloatArray)

    fun showTap(x: Float, y: Float) {
        val view = MarkView(context, tap = floatArrayOf(x, y), tracks = emptyList(), durationMs = 0)
        show(view, startDelayMs = 0, runMs = 0)
    }

    /** [startDelayMs]: when the reverse drag starts (the service waits for the undo tap to finish). */
    fun showDrag(tracks: List<Track>, durationMs: Long, startDelayMs: Long) {
        if (tracks.isEmpty()) return
        val view = MarkView(context, tap = null, tracks = tracks, durationMs = durationMs)
        show(view, startDelayMs, durationMs)
    }

    private fun show(view: MarkView, startDelayMs: Long, runMs: Long) {
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= 30) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        try {
            wm.addView(view, lp)
        } catch (_: Exception) {
            return // Cosmetic only.
        }
        val draw = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = runMs.coerceAtLeast(1L)
            startDelay = startDelayMs
            interpolator = LinearInterpolator()
            addUpdateListener { view.progress = it.animatedValue as Float; view.invalidate() }
        }
        draw.doOnEnd {
            view.animate().alpha(0f).setStartDelay(500).setDuration(500).withEndAction {
                runCatching { wm.removeView(view) }
            }.start()
        }
        draw.start()
    }

    private class MarkView(
        context: Context,
        private val tap: FloatArray?,
        private val tracks: List<Track>,
        private val durationMs: Long,
    ) : View(context) {
        var progress = 0f
        private val density = resources.displayMetrics.density
        private val red = 0xFFFF3B3B.toInt()
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCE53935.toInt() }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3 * density
            color = 0xFFFFFFFF.toInt()
        }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 7 * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = red
            alpha = 210
        }
        private val cross = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5 * density
            strokeCap = Paint.Cap.ROUND
            color = 0xFFFFFFFF.toInt()
        }
        private val loc = IntArray(2)

        override fun onDraw(canvas: Canvas) {
            // Points are in screen pixels; this window may not start exactly at the screen's corner.
            getLocationOnScreen(loc)
            canvas.translate(-loc[0].toFloat(), -loc[1].toFloat())
            val r = 26 * density
            if (tap != null) {
                canvas.drawCircle(tap[0], tap[1], r, fill)
                canvas.drawCircle(tap[0], tap[1], r, ring)
                val c = r * 0.45f
                canvas.drawLine(tap[0] - c, tap[1] - c, tap[0] + c, tap[1] + c, cross)
                canvas.drawLine(tap[0] - c, tap[1] + c, tap[0] + c, tap[1] - c, cross)
                return
            }
            val now = (progress * durationMs).toLong()
            for (t in tracks) {
                if (t.ts.isEmpty()) continue
                val path = Path()
                path.moveTo(t.xs[0], t.ys[0])
                var hx = t.xs[0]
                var hy = t.ys[0]
                for (i in 1 until t.ts.size) {
                    if (t.ts[i] > now) break
                    path.lineTo(t.xs[i], t.ys[i])
                    hx = t.xs[i]
                    hy = t.ys[i]
                }
                // The whole original path, faint, so you see what is being undone.
                val ghost = Path()
                ghost.moveTo(t.xs[0], t.ys[0])
                for (i in 1 until t.ts.size) ghost.lineTo(t.xs[i], t.ys[i])
                line.alpha = 70
                canvas.drawPath(ghost, line)
                line.alpha = 220
                canvas.drawPath(path, line)
                canvas.drawCircle(hx, hy, r * 0.8f, fill)
                canvas.drawCircle(hx, hy, r * 0.8f, ring)
            }
        }
    }
}
