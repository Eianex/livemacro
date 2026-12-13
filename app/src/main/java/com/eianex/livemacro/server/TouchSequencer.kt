package com.eianex.livemacro.server

import java.util.TreeMap

/**
 * Turns successive "which fingers are where" states into the MotionEvent action sequence a
 * real touchscreen produces: lifts first (at their last position), then one MOVE for all
 * moved fingers, then new fingers. [emit] receives the action and the pointers (sorted by id)
 * that the event must carry.
 */
class TouchSequencer(private val emit: (action: Int, pointers: TreeMap<Int, FloatArray>) -> Unit) {
    private val down = TreeMap<Int, FloatArray>()

    val isDown: Boolean get() = down.isNotEmpty()

    /** A copy of the fingers down right now (id → position). */
    fun snapshot(): TreeMap<Int, FloatArray> =
        TreeMap<Int, FloatArray>().also { for ((id, p) in down) it[id] = p.copyOf() }

    fun update(target: TreeMap<Int, FloatArray>) {
        for (id in down.keys.toList()) {
            if (id !in target) lift(id)
        }
        var moved = false
        for ((id, p) in target) {
            val cur = down[id] ?: continue
            if (cur[0] != p[0] || cur[1] != p[1]) {
                cur[0] = p[0]
                cur[1] = p[1]
                moved = true
            }
        }
        if (moved) emit(ACTION_MOVE, down)
        for ((id, p) in target) {
            if (id in down) continue
            down[id] = floatArrayOf(p[0], p[1])
            emit(if (down.size == 1) ACTION_DOWN else pointerAction(ACTION_POINTER_DOWN, id), down)
        }
    }

    fun releaseAll() {
        for (id in down.keys.toList()) lift(id)
    }

    private fun lift(id: Int) {
        emit(if (down.size == 1) ACTION_UP else pointerAction(ACTION_POINTER_UP, id), down)
        down.remove(id)
    }

    private fun pointerAction(base: Int, id: Int) = base or (down.headMap(id).size shl POINTER_INDEX_SHIFT)

    companion object {
        // Same values as MotionEvent's constants; kept here so this class is plain Kotlin.
        const val ACTION_DOWN = 0
        const val ACTION_UP = 1
        const val ACTION_MOVE = 2
        const val ACTION_POINTER_DOWN = 5
        const val ACTION_POINTER_UP = 6
        const val POINTER_INDEX_SHIFT = 8
    }
}
