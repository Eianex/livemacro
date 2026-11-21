package com.eianex.livemacro.timeline

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.eianex.livemacro.shared.Frame
import com.eianex.livemacro.shared.Geometry
import com.eianex.livemacro.shared.Gesture
import kotlin.math.hypot

/**
 * A miniature of the phone screen at the playhead: the game screenshot behind, a dot for every
 * finger touching at that moment with the trail it has drawn so far, and the full path of the
 * selected gesture. Touches can be dragged to move a gesture on screen; a long press on an
 * empty spot adds a tap there.
 */
class PhonePreviewView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var model: EditorModel? = null
    var background: Bitmap? = null
        set(v) {
            field = v
            invalidate()
        }

    /** Width / height of the screen as it was turned while recording. */
    var screenAspect = 9f / 19.5f
        set(v) {
            field = v
            invalidate()
        }

    /** A gesture starts being dragged on screen. */
    var onDragStart: ((Gesture) -> Unit)? = null

    /** Total drag since the start, in fractions of the screen as shown (not natural). */
    var onDrag: ((dxScreen: Float, dyScreen: Float) -> Unit)? = null
    var onDragEnd: (() -> Unit)? = null
    var onTapGesture: ((Gesture?) -> Unit)? = null

    /** Long press on an empty spot, position in fractions of the screen as shown. */
    var onLongPressEmpty: ((xScreen: Float, yScreen: Float) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val screen = RectF()
    private val bezel = RectF()
    private val tmp = FloatArray(2)

    private val bezelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0C0C10.toInt() }
    private val bezelStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = 0xFF3A3A44.toInt()
    }
    private val screenPaint = Paint().apply { color = 0xFF1A1A22.toInt() }
    private val gridPaint = Paint().apply {
        color = 0x14FFFFFF
        strokeWidth = 1f
    }
    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 150 }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val futurePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        pathEffect = DashPathEffect(floatArrayOf(6 * density, 5 * density), 0f)
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x99FFFFFF.toInt()
        textSize = 12 * density
        textAlign = Paint.Align.CENTER
    }

    // ---- Layout ----

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = computeFrame()

    private fun computeFrame() {
        val pad = 14 * density
        val bez = 7 * density
        val aspect = background?.let { it.width.toFloat() / it.height } ?: screenAspect
        val availW = width - 2 * (pad + bez)
        val availH = height - 2 * (pad + bez)
        if (availW <= 0 || availH <= 0) return
        var sw = availW
        var sh = sw / aspect
        if (sh > availH) {
            sh = availH
            sw = sh * aspect
        }
        val left = (width - sw) / 2
        val top = (height - sh) / 2
        screen.set(left, top, left + sw, top + sh)
        bezel.set(screen.left - bez, screen.top - bez, screen.right + bez, screen.bottom + bez)
    }

    // ---- Drawing ----

    private fun toView(f: Frame, i: Int, out: FloatArray) = toView(f.xs[i], f.ys[i], out)

    private fun toView(nx: Float, ny: Float, out: FloatArray) {
        val rotation = model?.doc?.rotation ?: 0
        Geometry.toScreen(nx, ny, rotation, 1, 1, out)
        out[0] = screen.left + out[0] * screen.width()
        out[1] = screen.top + out[1] * screen.height()
    }

    override fun onDraw(canvas: Canvas) {
        computeFrame()
        val corner = 14 * density
        canvas.drawRoundRect(bezel, corner + 6 * density, corner + 6 * density, bezelPaint)
        canvas.drawRoundRect(bezel, corner + 6 * density, corner + 6 * density, bezelStroke)
        canvas.save()
        val clip = Path().apply { addRoundRect(screen, corner, corner, Path.Direction.CW) }
        canvas.clipPath(clip)
        canvas.drawRect(screen, screenPaint)
        val bmp = background
        if (bmp != null) {
            canvas.drawBitmap(bmp, null, screen, imagePaint)
        } else {
            for (k in 1 until 10) {
                val x = screen.left + screen.width() * k / 10
                val y = screen.top + screen.height() * k / 10
                canvas.drawLine(x, screen.top, x, screen.bottom, gridPaint)
                canvas.drawLine(screen.left, y, screen.right, y, gridPaint)
            }
        }

        val m = model
        if (m != null) {
            val t = m.playheadUs
            val sel = m.selected
            if (sel != null) drawFullPath(canvas, sel)
            val active = m.activeAt(t)
            for (g in active) drawActive(canvas, g, t, g === sel)
            if (active.isEmpty() && sel == null && m.doc.gestures.isEmpty()) {
                canvas.drawText("Long-press here to add a tap", screen.centerX(), screen.centerY(), labelPaint)
            }
        }
        canvas.restore()
    }

    /** The selected gesture's whole path, dashed, with a ring where it starts. */
    private fun drawFullPath(canvas: Canvas, g: Gesture) {
        futurePaint.color = ACCENT and 0x99FFFFFF.toInt()
        for (path in fingerPaths(g, g.durationUs)) canvas.drawPath(path, futurePaint)
        toView(g.firstX, g.firstY, tmp)
        ringPaint.color = ACCENT
        canvas.drawCircle(tmp[0], tmp[1], 12 * density, ringPaint)
    }

    private fun drawActive(canvas: Canvas, g: Gesture, t: Long, selected: Boolean) {
        val rel = t - g.startUs
        val color = if (selected) ACCENT else WHITE
        trailPaint.color = color and 0xB3FFFFFF.toInt()
        for (path in fingerPaths(g, rel)) canvas.drawPath(path, trailPaint)
        val f = g.sampleAt(rel) ?: return
        dotPaint.color = color
        ringPaint.color = color and 0x66FFFFFF.toInt()
        for (i in 0 until f.size) {
            toView(f, i, tmp)
            canvas.drawCircle(tmp[0], tmp[1], 9 * density, dotPaint)
            canvas.drawCircle(tmp[0], tmp[1], 16 * density, ringPaint)
        }
    }

    /** One path per finger, from the gesture's start up to [untilRel]. */
    private fun fingerPaths(g: Gesture, untilRel: Long): Collection<Path> {
        val paths = HashMap<Int, Path>()
        for (f in g.samples) {
            if (f.tUs > untilRel) break
            for (i in 0 until f.size) {
                toView(f, i, tmp)
                val p = paths[f.ids[i]]
                if (p == null) paths[f.ids[i]] = Path().apply { moveTo(tmp[0], tmp[1]) } else p.lineTo(tmp[0], tmp[1])
            }
        }
        return paths.values
    }

    // ---- Touch ----

    private var dragTarget: Gesture? = null
    private var dragging = false
    private var downX = 0f
    private var downY = 0f
    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop

    private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            onTapGesture?.invoke(hitTest(e.x, e.y))
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            if (dragging || hitTest(e.x, e.y) != null || !screen.contains(e.x, e.y)) return
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onLongPressEmpty?.invoke((e.x - screen.left) / screen.width(), (e.y - screen.top) / screen.height())
        }
    })

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                dragging = false
                dragTarget = hitTest(e.x, e.y)
                if (dragTarget != null) parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val target = dragTarget
                if (target != null) {
                    if (!dragging && hypot(e.x - downX, e.y - downY) > slop) {
                        dragging = true
                        // Stop the long-press timer: this touch is a drag now.
                        val cancel = MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }
                        detector.onTouchEvent(cancel)
                        cancel.recycle()
                        onDragStart?.invoke(target)
                    }
                    if (dragging) onDrag?.invoke((e.x - downX) / screen.width(), (e.y - downY) / screen.height())
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) onDragEnd?.invoke()
                val wasDragging = dragging
                dragging = false
                dragTarget = null
                if (wasDragging) return true
            }
        }
        if (!dragging) detector.onTouchEvent(e)
        return true
    }

    /** The gesture under (x, y): a finger at the playhead, or a point of the selected path. */
    private fun hitTest(x: Float, y: Float): Gesture? {
        val m = model ?: return null
        val reach = 28 * density
        var best: Gesture? = null
        var bestD = reach
        for (g in m.activeAt()) {
            val f = g.sampleAt(m.playheadUs - g.startUs) ?: continue
            for (i in 0 until f.size) {
                toView(f, i, tmp)
                val d = hypot(tmp[0] - x, tmp[1] - y)
                if (d < bestD) {
                    bestD = d
                    best = g
                }
            }
        }
        if (best != null) return best
        val sel = m.selected ?: return null
        for (f in sel.samples) for (i in 0 until f.size) {
            toView(f, i, tmp)
            if (hypot(tmp[0] - x, tmp[1] - y) < reach * 0.8f) return sel
        }
        return null
    }

    companion object {
        const val ACCENT = 0xFFFF5A5F.toInt()
        const val WHITE = 0xFFFFFFFF.toInt()
    }
}
