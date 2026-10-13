package com.eianex.livemacro

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot

/**
 * Draws three things on top of each other:
 *  - the trails of touches as Android delivers them (blue live, green during replay),
 *  - a ring under each finger as Android sees it,
 *  - a red dot where LiveMacro's recorder sees each finger.
 * If the red dots sit inside the rings, recording is accurate. If the green replay
 * trails cover the blue ones, playback is accurate.
 */
@SuppressLint("ViewConstructor")
class TouchTestView(context: Context) : View(context) {
    var replaying = false

    /** Distance in px between Android's touch and the recorder's, or null when unknown. */
    var onOffset: ((Float?) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val strokes = ArrayList<Pair<Path, Paint>>()
    private val active = HashMap<Int, Path>()
    private val touches = HashMap<Int, PointF>()
    private var recorder = FloatArray(0)

    private val livePaint = strokePaint(0xFF4D9BFF.toInt())
    private val replayPaint = strokePaint(0xFF4CD787.toInt())
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        color = 0xFF4D9BFF.toInt()
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF5A5F.toInt() }

    private fun strokePaint(c: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = c
        alpha = 200
    }

    fun clear() {
        strokes.clear()
        active.clear()
        invalidate()
    }

    /** Recorder positions as x,y pairs in this view's coordinates. */
    fun setRecorderPoints(points: FloatArray) {
        recorder = points
        reportOffset()
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val path = Path().apply { moveTo(e.getX(i), e.getY(i)) }
                active[e.getPointerId(i)] = path
                strokes.add(path to if (replaying) replayPaint else livePaint)
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.pointerCount) {
                    val path = active[e.getPointerId(i)] ?: continue
                    for (h in 0 until e.historySize) path.lineTo(e.getHistoricalX(i, h), e.getHistoricalY(i, h))
                    path.lineTo(e.getX(i), e.getY(i))
                }
            }
        }
        touches.clear()
        val lifting = when (e.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> e.actionIndex
            MotionEvent.ACTION_CANCEL -> -2
            else -> -1
        }
        if (lifting != -2) {
            for (i in 0 until e.pointerCount) {
                if (i == lifting) {
                    active.remove(e.getPointerId(i))
                    continue
                }
                touches[e.getPointerId(i)] = PointF(e.getX(i), e.getY(i))
            }
        } else {
            active.clear()
        }
        reportOffset()
        invalidate()
        return true
    }

    private fun reportOffset() {
        val t = touches.values.firstOrNull()
        if (t == null || recorder.isEmpty() || replaying) return
        var best = Float.MAX_VALUE
        var i = 0
        while (i + 1 < recorder.size) {
            best = minOf(best, hypot(recorder[i] - t.x, recorder[i + 1] - t.y))
            i += 2
        }
        onOffset?.invoke(best)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(0xFF111116.toInt())
        for ((path, paint) in strokes) canvas.drawPath(path, paint)
        for (p in touches.values) canvas.drawCircle(p.x, p.y, 28 * density, ringPaint)
        var i = 0
        while (i + 1 < recorder.size) {
            canvas.drawCircle(recorder[i], recorder[i + 1], 7 * density, dotPaint)
            i += 2
        }
    }
}
