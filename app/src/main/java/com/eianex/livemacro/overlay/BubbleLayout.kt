package com.eianex.livemacro.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.LinearLayout
import kotlin.math.hypot

/**
 * The bubble's container: taps go to its buttons, but once a finger moves past the touch
 * slop the whole bubble is dragged instead.
 */
@SuppressLint("ViewConstructor")
class BubbleLayout(
    context: Context,
    private val onDragStart: () -> Unit,
    private val onDrag: (dx: Float, dy: Float) -> Unit,
    private val onDragEnd: () -> Unit,
) : LinearLayout(context) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var dragging = false

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> if (!dragging && moved(ev)) beginDrag(ev)
        }
        return dragging
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && moved(ev)) beginDrag(ev)
                if (dragging) onDrag(ev.rawX - downX, ev.rawY - downY)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) onDragEnd()
                dragging = false
            }
        }
        return true
    }

    private fun moved(ev: MotionEvent) = hypot(ev.rawX - downX, ev.rawY - downY) > slop

    private fun beginDrag(ev: MotionEvent) {
        dragging = true
        downX = ev.rawX
        downY = ev.rawY
        onDragStart()
    }
}
