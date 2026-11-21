package com.eianex.livemacro.timeline

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import com.eianex.livemacro.shared.Gesture
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/**
 * Video-editor style timeline. The playhead stays in the middle and the gestures scroll
 * under it: drag to scrub, fling, pinch to zoom. Each gesture is a block (taps are short,
 * drags as long as they last; overlapping ones stack in lanes). Tap a block to select it,
 * then drag it to move it in time. The red marker is where a loop starts over; drag its
 * handle on the ruler to change it.
 */
class TimelineView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var model: EditorModel? = null

    var onScrub: ((Long) -> Unit)? = null
    var onUserScroll: (() -> Unit)? = null
    var onSelect: ((Gesture?) -> Unit)? = null
    var onMoveStart: ((Gesture) -> Unit)? = null
    var onMove: ((newStartUs: Long) -> Unit)? = null
    var onMoveEnd: (() -> Unit)? = null
    var onEndDragStart: (() -> Unit)? = null
    var onEndDrag: ((Long) -> Unit)? = null
    var onEndDragEnd: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val rulerH = 26 * density
    private val minBlock = 10 * density

    /** Zoom: pixels per second. */
    private var pxPerSec = 0f
    private var fitPending = true

    private val bg = Paint().apply { color = 0xFF15151B.toInt() }
    private val outside = Paint().apply { color = 0x66000000 }
    private val tickPaint = Paint().apply {
        color = 0x55FFFFFF
        strokeWidth = 1f * density
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x99FFFFFF.toInt()
        textSize = 10.5f * density
    }
    private val blockPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blockText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xE6000000.toInt()
        textSize = 11 * density
        isFakeBoldText = true
    }
    private val selectedStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        color = 0xFFFFFFFF.toInt()
    }
    private val endPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFF5A5F.toInt()
        strokeWidth = 1.5f * density
        pathEffect = DashPathEffect(floatArrayOf(5 * density, 4 * density), 0f)
    }
    private val endHandle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF5A5F.toInt() }
    private val playheadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        strokeWidth = 2f * density
    }
    private val rect = RectF()

    // ---- Geometry ----

    private fun xOf(us: Long): Float {
        val m = model ?: return 0f
        return width / 2f + (us - m.playheadUs) / 1e6f * pxPerSec
    }

    private fun dxToUs(dx: Float): Long = (dx / pxPerSec * 1e6).toLong()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (fitPending && w > 0) fitAll()
    }

    /** Zooms so the whole macro fits in the view. */
    fun fitAll() {
        val m = model ?: return
        if (width == 0) {
            fitPending = true
            return
        }
        fitPending = false
        val seconds = max(m.doc.durationUs / 1e6f, 2f)
        pxPerSec = (width * 0.45f / seconds).coerceIn(MIN_ZOOM * density, MAX_ZOOM * density)
        invalidate()
    }

    private class Layout(val gestures: List<Gesture>, val lanes: IntArray, val laneCount: Int)

    private fun layoutLanes(gs: List<Gesture>): Layout {
        val minUs = dxToUs(minBlock)
        val laneEnds = ArrayList<Long>()
        val lanes = IntArray(gs.size)
        for ((i, g) in gs.withIndex()) {
            val visEnd = max(g.endUs, g.startUs + minUs)
            var lane = laneEnds.indexOfFirst { it <= g.startUs }
            if (lane < 0) {
                lane = laneEnds.size
                laneEnds.add(visEnd)
            } else {
                laneEnds[lane] = visEnd
            }
            lanes[i] = lane
        }
        return Layout(gs, lanes, max(1, laneEnds.size))
    }

    private fun laneHeight(laneCount: Int) = minOf(34 * density, (height - rulerH - 8 * density) / laneCount)

    private fun blockRect(g: Gesture, lane: Int, laneH: Float, out: RectF) {
        val left = xOf(g.startUs)
        val right = max(xOf(g.endUs), left + minBlock)
        val top = rulerH + 4 * density + lane * laneH
        out.set(left, top + 2 * density, right, top + laneH - 2 * density)
    }

    // ---- Drawing ----

    override fun onDraw(canvas: Canvas) {
        val m = model ?: return
        if (pxPerSec <= 0f) fitAll()
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bg)

        val duration = m.doc.durationUs
        val x0 = xOf(0)
        val xEnd = xOf(duration)
        if (x0 > 0) canvas.drawRect(0f, 0f, x0, height.toFloat(), outside)
        if (xEnd < width) canvas.drawRect(xEnd, 0f, width.toFloat(), height.toFloat(), outside)

        drawRuler(canvas, m)

        val layout = layoutLanes(m.doc.gestures)
        val laneH = laneHeight(layout.laneCount)
        val corner = 6 * density
        for ((i, g) in layout.gestures.withIndex()) {
            blockRect(g, layout.lanes[i], laneH, rect)
            if (rect.right < 0 || rect.left > width) continue
            val selected = g === m.selected
            blockPaint.color = colorOf(g.kind) and (if (selected) 0xFFFFFFFF.toInt() else 0xCCFFFFFF.toInt())
            canvas.drawRoundRect(rect, corner, corner, blockPaint)
            if (selected) canvas.drawRoundRect(rect, corner, corner, selectedStroke)
            val label = labelOf(g)
            if (rect.width() > blockText.measureText(label) + 10 * density && laneH > 18 * density) {
                canvas.drawText(label, rect.left + 5 * density, rect.centerY() + 4 * density, blockText)
            }
        }

        // Loop end marker with a handle on the ruler.
        val end = m.doc.endUs
        val xe = xOf(end)
        if (xe in -20f..width + 20f) {
            canvas.drawLine(xe, rulerH, xe, height.toFloat(), endPaint)
            val handle = Path().apply {
                moveTo(xe - 7 * density, 4 * density)
                lineTo(xe + 7 * density, 4 * density)
                lineTo(xe, rulerH - 2 * density)
                close()
            }
            canvas.drawPath(handle, endHandle)
        }

        // Playhead.
        val cx = width / 2f
        canvas.drawLine(cx, 0f, cx, height.toFloat(), playheadPaint)
        val head = Path().apply {
            moveTo(cx - 6 * density, 0f)
            lineTo(cx + 6 * density, 0f)
            lineTo(cx, 9 * density)
            close()
        }
        canvas.drawPath(head, playheadPaint)
    }

    private fun drawRuler(canvas: Canvas, m: EditorModel) {
        val minStepPx = 64 * density
        val step = STEPS.firstOrNull { it * pxPerSec >= minStepPx } ?: STEPS.last()
        val decimals = when {
            step >= 1 -> 0
            step >= 0.1 -> 1
            else -> 2
        }
        val visStart = (m.playheadUs / 1e6) - (width / 2f) / pxPerSec
        val visEnd = visStart + width / pxPerSec
        var k = floor(visStart / step).toLong()
        val last = ceil(visEnd / step).toLong()
        while (k <= last) {
            val sec = k * step
            if (sec >= 0) {
                val x = xOf((sec * 1e6).toLong())
                canvas.drawLine(x, rulerH - 8 * density, x, rulerH, tickPaint)
                canvas.drawText(String.format(Locale.ROOT, "%.${decimals}fs", sec), x + 3 * density, rulerH - 11 * density, textPaint)
                val xm = xOf(((sec + step / 2) * 1e6).toLong())
                canvas.drawLine(xm, rulerH - 4 * density, xm, rulerH, tickPaint)
            }
            k++
        }
        canvas.drawLine(0f, rulerH, width.toFloat(), rulerH, tickPaint)
    }

    private fun labelOf(g: Gesture) = when (g.kind) {
        Gesture.Kind.TAP -> "Tap"
        Gesture.Kind.DRAG -> "Drag"
        Gesture.Kind.MULTI -> "${g.fingers} fingers"
    }

    // ---- Touch ----

    private enum class Mode { NONE, SCROLL, MOVE, END }

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val scroller = OverScroller(context)
    private var velocity: VelocityTracker? = null
    private var mode = Mode.NONE
    private var pending = Mode.NONE
    private var downX = 0f
    private var startPlayhead = 0L
    private var hitBlock: Gesture? = null
    private var origStart = 0L
    private var origEnd = 0L
    private var scaling = false

    private val scale = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            scaling = true
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            pxPerSec = (pxPerSec * detector.scaleFactor).coerceIn(MIN_ZOOM * density, MAX_ZOOM * density)
            invalidate()
            return true
        }
    })

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val m = model ?: return false
        scale.onTouchEvent(e)
        if (scale.isInProgress || e.pointerCount > 1) {
            finishMode()
            mode = Mode.NONE
            pending = Mode.NONE
            return true
        }
        if (velocity == null) velocity = VelocityTracker.obtain()
        velocity?.addMovement(e)

        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                parent?.requestDisallowInterceptTouchEvent(true)
                scaling = false
                downX = e.x
                startPlayhead = m.playheadUs
                hitBlock = blockAt(e.x, e.y)
                pending = when {
                    e.y < rulerH + 6 * density && abs(e.x - xOf(m.doc.endUs)) < 16 * density -> Mode.END
                    hitBlock != null && hitBlock === m.selected -> Mode.MOVE
                    else -> Mode.SCROLL
                }
                mode = Mode.NONE
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - downX
                if (mode == Mode.NONE && abs(dx) > slop && !scaling) {
                    mode = pending
                    when (mode) {
                        Mode.MOVE -> m.selected?.let {
                            origStart = it.startUs
                            onMoveStart?.invoke(it)
                        }
                        Mode.END -> {
                            origEnd = m.doc.endUs
                            onEndDragStart?.invoke()
                        }
                        Mode.SCROLL -> onUserScroll?.invoke()
                        Mode.NONE -> Unit
                    }
                }
                when (mode) {
                    Mode.SCROLL -> onScrub?.invoke(startPlayhead - dxToUs(dx))
                    Mode.MOVE -> {
                        var start = max(0L, origStart + dxToUs(dx))
                        // Snap to the playhead, which makes lining gestures up easy.
                        if (abs(xOf(start) - width / 2f) < 8 * density) start = m.playheadUs
                        onMove?.invoke(start)
                    }
                    Mode.END -> {
                        var end = max(0L, origEnd + dxToUs(dx))
                        if (abs(xOf(end) - width / 2f) < 8 * density) end = m.playheadUs
                        onEndDrag?.invoke(end)
                    }
                    Mode.NONE -> Unit
                }
            }
            MotionEvent.ACTION_UP -> {
                when (mode) {
                    Mode.NONE -> if (!scaling) onSelect?.invoke(hitBlock)
                    Mode.SCROLL -> {
                        val v = velocity
                        v?.computeCurrentVelocity(1000)
                        val vx = v?.xVelocity ?: 0f
                        if (abs(vx) > ViewConfiguration.get(context).scaledMinimumFlingVelocity) {
                            val px = (m.playheadUs / 1e6f * pxPerSec).toInt()
                            val maxPx = (m.maxPlayhead() / 1e6f * pxPerSec).toInt()
                            scroller.fling(px, 0, -vx.toInt(), 0, 0, maxPx, 0, 0)
                            postInvalidateOnAnimation()
                        }
                    }
                    else -> finishMode()
                }
                mode = Mode.NONE
                velocity?.recycle()
                velocity = null
            }
            MotionEvent.ACTION_CANCEL -> {
                finishMode()
                mode = Mode.NONE
                velocity?.recycle()
                velocity = null
            }
        }
        return true
    }

    private fun finishMode() {
        when (mode) {
            Mode.MOVE -> onMoveEnd?.invoke()
            Mode.END -> onEndDragEnd?.invoke()
            else -> Unit
        }
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            onScrub?.invoke((scroller.currX / pxPerSec * 1e6).toLong())
            postInvalidateOnAnimation()
        }
    }

    fun stopFling() = scroller.forceFinished(true)

    private fun blockAt(x: Float, y: Float): Gesture? {
        val m = model ?: return null
        val layout = layoutLanes(m.doc.gestures)
        val laneH = laneHeight(layout.laneCount)
        val slack = 6 * density
        for ((i, g) in layout.gestures.withIndex()) {
            blockRect(g, layout.lanes[i], laneH, rect)
            if (x >= rect.left - slack && x <= rect.right + slack && y >= rect.top && y <= rect.bottom) return g
        }
        return null
    }

    companion object {
        private const val MIN_ZOOM = 4f // dp per second
        private const val MAX_ZOOM = 6000f
        private val STEPS = doubleArrayOf(0.01, 0.02, 0.05, 0.1, 0.2, 0.5, 1.0, 2.0, 5.0, 10.0, 15.0, 30.0, 60.0, 120.0, 300.0, 600.0)

        fun colorOf(kind: Gesture.Kind) = when (kind) {
            Gesture.Kind.TAP -> 0xFF4D9BFF.toInt()
            Gesture.Kind.DRAG -> 0xFF4CD787.toInt()
            Gesture.Kind.MULTI -> 0xFFB48CFF.toInt()
        }
    }
}
