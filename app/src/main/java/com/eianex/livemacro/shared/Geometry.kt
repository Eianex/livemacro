package com.eianex.livemacro.shared

import android.view.Surface

/**
 * Macros store positions as fractions (0..1) of the touch panel in the phone's natural
 * (portrait) orientation. That keeps them valid across screen-resolution settings
 * (FHD+/QHD+) and rotations; they are mapped to pixels only when needed.
 */
object Geometry {

    /** Natural fractions -> pixels on the display as currently rotated (w x h). */
    fun toScreen(nx: Float, ny: Float, rotation: Int, w: Int, h: Int, out: FloatArray) {
        val x: Float
        val y: Float
        when (rotation) {
            Surface.ROTATION_90 -> { x = ny; y = 1f - nx }
            Surface.ROTATION_180 -> { x = 1f - nx; y = 1f - ny }
            Surface.ROTATION_270 -> { x = 1f - ny; y = nx }
            else -> { x = nx; y = ny }
        }
        out[0] = x * w
        out[1] = y * h
    }

    /** Pixels on the display as currently rotated -> natural fractions. */
    fun toNatural(sx: Float, sy: Float, rotation: Int, w: Int, h: Int, out: FloatArray) {
        val x = sx / w
        val y = sy / h
        when (rotation) {
            Surface.ROTATION_90 -> { out[0] = 1f - y; out[1] = x }
            Surface.ROTATION_180 -> { out[0] = 1f - x; out[1] = 1f - y }
            Surface.ROTATION_270 -> { out[0] = y; out[1] = 1f - x }
            else -> { out[0] = x; out[1] = y }
        }
    }

    /** Screen rectangle -> natural-fraction rectangle [left, top, right, bottom]. */
    fun rectToNatural(l: Float, t: Float, r: Float, b: Float, rotation: Int, w: Int, h: Int): FloatArray {
        val a = FloatArray(2)
        val c = FloatArray(2)
        toNatural(l, t, rotation, w, h, a)
        toNatural(r, b, rotation, w, h, c)
        return floatArrayOf(minOf(a[0], c[0]), minOf(a[1], c[1]), maxOf(a[0], c[0]), maxOf(a[1], c[1]))
    }
}
