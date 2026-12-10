package com.eianex.livemacro.shared

import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.max

/**
 * One gesture: from the first finger touching down until the last one lifts.
 * Sample times are relative to [startUs]; the first sample has fingers down and the last
 * sample is always empty (all fingers up). Positions are natural-orientation fractions.
 * Gestures are immutable; editing creates new ones.
 */
class Gesture private constructor(@JvmField val startUs: Long, @JvmField val samples: List<Frame>) {

    enum class Kind { TAP, DRAG, MULTI }

    val durationUs: Long get() = samples.last().tUs
    val endUs: Long get() = startUs + durationUs

    val fingers: Int by lazy { samples.flatMap { it.ids.asList() }.distinct().size }

    val kind: Kind by lazy {
        when {
            fingers > 1 -> Kind.MULTI
            isStill() -> Kind.TAP
            else -> Kind.DRAG
        }
    }

    /** Where the first finger lands. */
    val firstX: Float get() = samples[0].xs[0]
    val firstY: Float get() = samples[0].ys[0]

    /** Same gesture starting at another time. */
    fun startingAt(us: Long) = Gesture(max(0L, us), samples)

    /** Same gesture moved on screen, kept entirely inside it. dx/dy are natural fractions. */
    fun movedBy(dx: Float, dy: Float): Gesture {
        var minX = 1f
        var maxX = 0f
        var minY = 1f
        var maxY = 0f
        for (f in samples) for (i in 0 until f.size) {
            minX = minOf(minX, f.xs[i]); maxX = maxOf(maxX, f.xs[i])
            minY = minOf(minY, f.ys[i]); maxY = maxOf(maxY, f.ys[i])
        }
        val cx = dx.coerceIn(-minX, 1f - maxX)
        val cy = dy.coerceIn(-minY, 1f - maxY)
        return Gesture(startUs, samples.map { f ->
            Frame(f.tUs, f.ids, FloatArray(f.size) { f.xs[it] + cx }, FloatArray(f.size) { f.ys[it] + cy })
        })
    }

    /** The fingers down [relUs] after the start, or null if the gesture isn't touching then. */
    fun sampleAt(relUs: Long): Frame? {
        if (relUs < 0 || relUs >= durationUs) return null
        var lo = 0
        var hi = samples.size - 1
        while (lo < hi) { // Last sample with tUs <= relUs.
            val mid = (lo + hi + 1) ushr 1
            if (samples[mid].tUs <= relUs) lo = mid else hi = mid - 1
        }
        return samples[lo].takeIf { it.size > 0 }
    }

    private fun isStill(): Boolean {
        val x0 = firstX
        val y0 = firstY
        return samples.all { f -> (0 until f.size).all { abs(f.xs[it] - x0) <= STILL && abs(f.ys[it] - y0) <= STILL } }
    }

    companion object {
        /** Movement below this (fraction of the screen) still counts as a tap. */
        const val STILL = 0.0025f

        /**
         * Builds a gesture from samples relative to [startUs]: drops leading empty samples,
         * shifts times so the first touch is at 0, and makes sure it ends with all fingers up.
         * Returns null if no finger ever touches.
         */
        fun of(startUs: Long, raw: List<Frame>): Gesture? {
            val first = raw.indexOfFirst { it.size > 0 }
            if (first < 0) return null
            val shift = raw[first].tUs
            val list = ArrayList<Frame>(raw.size - first + 1)
            for (i in first until raw.size) list.add(raw[i].at(raw[i].tUs - shift))
            if (list.last().size > 0) list.add(Frame.empty(list.last().tUs))
            return Gesture(max(0L, startUs + shift), list)
        }

        fun tap(startUs: Long, x: Float, y: Float, holdUs: Long = 60_000L) = Gesture(
            max(0L, startUs),
            listOf(Frame(0, intArrayOf(0), floatArrayOf(x), floatArrayOf(y)), Frame.empty(max(1L, holdUs))),
        )

        fun swipe(startUs: Long, x1: Float, y1: Float, x2: Float, y2: Float, durUs: Long): Gesture {
            val dur = max(1L, durUs)
            val steps = max(2, (dur * 120 / 1_000_000L).toInt())
            val list = ArrayList<Frame>(steps + 2)
            for (i in 0..steps) {
                val k = i.toFloat() / steps
                list.add(Frame(dur * i / steps, intArrayOf(0), floatArrayOf(x1 + (x2 - x1) * k), floatArrayOf(y1 + (y2 - y1) * k)))
            }
            list.add(Frame.empty(dur))
            return Gesture(max(0L, startUs), list)
        }
    }
}

/** Thrown by [Gestures.merge] when gestures overlap with more than 16 fingers down. */
class TooManyFingersException(val gestureIndex: Int) : IllegalArgumentException("Too many fingers on the screen at the same time")

object Gestures {
    private const val MAX_FINGERS = 16

    /** Splits a recorded touch stream (absolute times) into gestures. */
    fun split(frames: List<Frame>): List<Gesture> {
        val out = ArrayList<Gesture>()
        var cur: ArrayList<Frame>? = null
        var start = 0L
        fun close() {
            val c = cur ?: return
            Gesture.of(start, c.map { it.at(it.tUs - start) })?.let { out.add(it) }
            cur = null
        }
        for (f in frames) {
            val c = cur
            if (c == null) {
                if (f.size == 0) continue
                start = f.tUs
                cur = arrayListOf(f)
            } else {
                c.add(f)
                if (f.size == 0) close()
            }
        }
        close()
        return out
    }

    /**
     * Merges gestures (in any order, possibly overlapping) into the single multi-finger touch
     * stream that playback injects. Overlapping gestures get distinct finger slots.
     */
    fun merge(gestures: List<Gesture>, endUs: Long, loopFromUs: Long = -1L): Macro {
        val order = gestures.indices.sortedBy { gestures[it].startUs }

        val slotMaps = arrayOfNulls<Map<Int, Int>>(gestures.size)
        for ((pos, gi) in order.withIndex()) {
            val g = gestures[gi]
            val busy = HashSet<Int>()
            for (p in 0 until pos) {
                val other = order[p]
                if (gestures[other].endUs > g.startUs) busy.addAll(slotMaps[other]!!.values)
            }
            val map = HashMap<Int, Int>()
            var next = 0
            for (f in g.samples) for (id in f.ids) {
                if (id in map) continue
                while (next in busy) next++
                if (next >= MAX_FINGERS) throw TooManyFingersException(gi)
                map[id] = next++
            }
            slotMaps[gi] = map
        }

        class Event(val abs: Long, val pos: Int, val fi: Int)
        val events = ArrayList<Event>()
        for ((pos, gi) in order.withIndex()) {
            val g = gestures[gi]
            for ((fi, f) in g.samples.withIndex()) events.add(Event(g.startUs + f.tUs, pos, fi))
        }
        events.sortWith(compareBy<Event>({ it.abs }, { it.pos }, { it.fi }))

        val current = arrayOfNulls<TreeMap<Int, FloatArray>>(order.size)
        val frames = ArrayList<Frame>(events.size)
        var last: Frame? = null
        for (e in events) {
            val gi = order[e.pos]
            val f = gestures[gi].samples[e.fi]
            val map = slotMaps[gi]!!
            val state = TreeMap<Int, FloatArray>()
            for (i in 0 until f.size) state[map.getValue(f.ids[i])] = floatArrayOf(f.xs[i], f.ys[i])
            current[e.pos] = state
            val all = TreeMap<Int, FloatArray>()
            for (s in current) if (s != null) all.putAll(s)
            val points = all.values.toList()
            val frame = Frame(e.abs, all.keys.toIntArray(), FloatArray(points.size) { points[it][0] }, FloatArray(points.size) { points[it][1] })
            val prev = last
            if (prev == null && frame.size == 0) continue
            if (prev != null && prev.samePointers(frame)) continue
            frames.add(frame)
            last = frame
        }
        return Macro(max(endUs, frames.lastOrNull()?.tUs ?: 0L), frames, loopFromUs)
    }
}

/**
 * A complete macro as the app edits and stores it: gestures as separate, movable pieces,
 * plus its name, the screen rotation it was recorded in and an optional screenshot.
 */
class MacroDoc(
    val name: String,
    val created: Long,
    val rotation: Int,
    /** When a loop starts over. Never earlier than the last gesture's end in practice. */
    val endUs: Long,
    gestures: List<Gesture>,
    /** JPEG of the screen when recording started, for the editor's phone preview. */
    val thumbnail: ByteArray?,
    /**
     * -1, or where the "loop forever" part starts: playback plays the whole macro once and then
     * repeats only [loopFromUs]..end until stopped (a combination whose last step loops forever).
     */
    val loopFromUs: Long = -1L,
) {
    val gestures: List<Gesture> = gestures.sortedBy { it.startUs }

    val durationUs: Long get() = max(endUs, gestures.maxOfOrNull { it.endUs } ?: 0L)

    fun toMacro(): Macro = Gestures.merge(gestures, endUs, loopFromUs)

    val loopsForever: Boolean get() = loopFromUs in 0 until durationUs

    fun with(
        name: String = this.name,
        rotation: Int = this.rotation,
        endUs: Long = this.endUs,
        gestures: List<Gesture> = this.gestures,
        thumbnail: ByteArray? = this.thumbnail,
        created: Long = this.created,
        loopFromUs: Long = this.loopFromUs,
    ) = MacroDoc(name, created, rotation, endUs, gestures, thumbnail, loopFromUs)

    fun toEntry() = ArchiveEntry(name, created, rotation, MacroFormat.bodyBytes(endUs, gestures, loopFromUs), thumbnail)

    companion object {
        fun fromMacro(name: String, created: Long, rotation: Int, macro: Macro, thumbnail: ByteArray?) =
            MacroDoc(name, created, rotation, macro.durationUs, Gestures.split(macro.frames), thumbnail)

        fun fromEntry(e: ArchiveEntry): MacroDoc {
            val b = MacroFormat.readBodyFull(e.data)
            return MacroDoc(e.name, e.created, e.rotation, b.endUs, b.gestures, e.thumbnail, b.loopFromUs)
        }
    }
}
