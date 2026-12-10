package com.eianex.livemacro.shared

import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToLong

class MacroTextException(val line: Int, message: String) : Exception(message)

/** Result of parsing: separate gestures, the loop end and the rotation positions were written in. */
class ParsedMacro(val gestures: List<Gesture>, val endUs: Long, val rotation: Int, val loopFromUs: Long = -1L) {
    val macro: Macro get() = Gestures.merge(gestures, endUs, loopFromUs)
}

/**
 * The editable text form of a macro: one line per gesture.
 *
 *   1.500 tap 45.20 80.10 [hold seconds]
 *   2.000 swipe x1 y1 x2 y2 seconds
 *   3.000 path +0 45.2,80.1 +0.016 45.5,80 ... +0.85 up
 *
 * Times are seconds from the start of the macro; positions are % of the screen as seen in
 * the macro's rotation. Gestures may overlap; they become multi-finger touches on playback.
 */
object MacroText {
    private const val TAP_DEFAULT_US = 60_000L
    private val SPACES = Regex("\\s+")

    private val HEADER = """
        |# LiveMacro · one line per gesture. Times in seconds, positions in % of the screen.
        |#
        |#   1.500 tap 45.20 80.10          tap at x 45.2 %, y 80.1 %
        |#   1.500 tap 45.20 80.10 1.2      press and hold for 1.2 s
        |#   2.000 swipe 10 50 90 50 0.4    straight swipe from (10, 50) to (90, 50) in 0.4 s
        |#   3.000 path +0 45.2,80.1 +0.016 45.5,80 ... +0.85 up
        |#         a recorded drag: each +T is seconds after the line's start, then x,y
        |#         (several fingers: 1:x,y 2:x,y). "up" lifts the fingers.
        |#
        |# The first number is when the gesture starts, counted from the start of the macro.
        |# Copy a line to repeat a gesture, change its first number to move it in time,
        |# delete a line to remove it. Lines can be in any order. Use dots for decimals.
        |# x counts from the left edge, y from the top, with the screen turned as
        |# "rotation" says (0 = upright, 90 = turned left, 270 = turned right).
        |# To view another rotation use the menu; editing the number moves every gesture.
        |# "end" is when a loop starts over.
        |# "loopfrom 8.0" (optional): play everything once, then repeat only from 8.0 s to
        |# the end, forever. Delete the line to repeat the whole macro again.
        |
        |""".trimMargin()

    // ---- Gestures -> text ----

    fun format(gestures: List<Gesture>, endUs: Long, rotation: Int, loopFromUs: Long = -1L): String {
        val sb = StringBuilder(HEADER)
        sb.append('\n')
        sb.append("rotation ").append(rotation * 90).append('\n')
        sb.append("end ").append(seconds(endUs)).append('\n')
        if (loopFromUs >= 0) sb.append("loopfrom ").append(seconds(loopFromUs)).append('\n')
        sb.append('\n')
        for (g in gestures.sortedBy { it.startUs }) {
            formatGesture(sb, g, rotation)
            sb.append('\n')
        }
        return sb.toString()
    }

    fun format(m: Macro, rotation: Int): String = format(Gestures.split(m.frames), m.durationUs, rotation, m.loopFromUs)

    private fun formatGesture(sb: StringBuilder, g: Gesture, rotation: Int) {
        val p = FloatArray(2)
        if (g.kind == Gesture.Kind.TAP) {
            toPercent(g.firstX, g.firstY, rotation, p)
            sb.append(seconds(g.startUs)).append(" tap ").append(fixed2(p[0])).append(' ').append(fixed2(p[1]))
                .append(' ').append(shortSeconds(g.durationUs))
            return
        }
        val fingers = LinkedHashMap<Int, Int>() // stored id -> 1, 2, ...
        for (f in g.samples) for (id in f.ids) fingers.getOrPut(id) { fingers.size + 1 }
        sb.append(seconds(g.startUs)).append(" path")
        for (f in g.samples) {
            sb.append(" +").append(shortSeconds(f.tUs))
            if (f.size == 0) {
                sb.append(" up")
                continue
            }
            for (i in 0 until f.size) {
                toPercent(f.xs[i], f.ys[i], rotation, p)
                sb.append(' ')
                if (fingers.size > 1) sb.append(fingers[f.ids[i]]).append(':')
                sb.append(shortNumber(p[0].toDouble(), 2)).append(',').append(shortNumber(p[1].toDouble(), 2))
            }
        }
    }

    private fun toPercent(nx: Float, ny: Float, rotation: Int, out: FloatArray) {
        Geometry.toScreen(nx, ny, rotation, 1, 1, out)
        out[0] *= 100f
        out[1] *= 100f
    }

    private fun seconds(us: Long) = String.format(Locale.ROOT, "%.3f", us / 1e6)

    private fun fixed2(v: Float) = String.format(Locale.ROOT, "%.2f", v)

    private fun shortSeconds(us: Long) = shortNumber(us / 1e6, 3)

    /** Fixed decimals without trailing zeros: 45.50 -> 45.5, 80.00 -> 80. */
    private fun shortNumber(v: Double, decimals: Int): String {
        val s = String.format(Locale.ROOT, "%.${decimals}f", v)
        return if ('.' in s) s.trimEnd('0').trimEnd('.') else s
    }

    // ---- Text -> gestures ----

    /** A parsed line, positions still in screen % (the rotation may only be known later). */
    private class RawGesture(val line: Int, val startUs: Long, val frames: List<RawFrame>)
    private class RawFrame(val relUs: Long, val ids: IntArray, val xs: FloatArray, val ys: FloatArray)

    fun parse(text: String): ParsedMacro {
        var rotation = 0
        var endUs = 0L
        var loopFromUs = -1L
        val raws = ArrayList<RawGesture>()
        text.lineSequence().forEachIndexed { index, rawLine ->
            val lineNo = index + 1
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty()) return@forEachIndexed
            val t = line.split(SPACES)
            when (t[0].lowercase(Locale.ROOT)) {
                "rotation" -> {
                    if (t.size != 2) throw MacroTextException(lineNo, "Write the rotation as: rotation 0, 90, 180 or 270")
                    rotation = when (t[1]) {
                        "0" -> 0
                        "90" -> 1
                        "180" -> 2
                        "270" -> 3
                        else -> throw MacroTextException(lineNo, "Rotation must be 0, 90, 180 or 270")
                    }
                }
                "end" -> {
                    if (t.size != 2) throw MacroTextException(lineNo, "Write the end as: end 12.5")
                    endUs = time(t[1], lineNo)
                }
                "loopfrom" -> {
                    if (t.size != 2) throw MacroTextException(lineNo, "Write it as: loopfrom 8.0")
                    loopFromUs = time(t[1], lineNo)
                }
                else -> raws.add(parseGesture(t, lineNo))
            }
        }
        if (raws.isEmpty()) throw MacroTextException(0, "There are no gestures to save")

        val n = FloatArray(2)
        val gestures = raws.map { r ->
            val frames = r.frames.map { f ->
                val xs = FloatArray(f.ids.size)
                val ys = FloatArray(f.ids.size)
                for (i in f.ids.indices) {
                    Geometry.toNatural(f.xs[i] / 100f, f.ys[i] / 100f, rotation, 1, 1, n)
                    xs[i] = n[0].coerceIn(0f, 1f)
                    ys[i] = n[1].coerceIn(0f, 1f)
                }
                Frame(f.relUs, f.ids, xs, ys)
            }
            Gesture.of(r.startUs, frames) ?: throw MacroTextException(r.line, "This gesture never touches the screen")
        }
        try {
            Gestures.merge(gestures, endUs) // Rejects impossible combinations now, with a line number.
        } catch (e: TooManyFingersException) {
            throw MacroTextException(raws[e.gestureIndex].line, e.message ?: "Too many fingers")
        }
        return ParsedMacro(gestures, endUs, rotation, loopFromUs)
    }

    private fun parseGesture(t: List<String>, line: Int): RawGesture {
        val start = time(t[0], line)
        val kind = t.getOrNull(1)?.lowercase(Locale.ROOT)
            ?: throw MacroTextException(line, "Missing the gesture after the time: tap, swipe or path")
        val frames = when (kind) {
            "tap" -> {
                if (t.size !in 4..5) throw MacroTextException(line, "A tap is: TIME tap X Y, or TIME tap X Y SECONDS to hold")
                val x = percent(t[2], line)
                val y = percent(t[3], line)
                val hold = if (t.size == 5) time(t[4], line) else TAP_DEFAULT_US
                if (hold <= 0) throw MacroTextException(line, "The hold time must be more than 0")
                listOf(RawFrame(0, intArrayOf(1), floatArrayOf(x), floatArrayOf(y)), up(hold))
            }
            "swipe" -> {
                if (t.size != 7) throw MacroTextException(line, "A swipe is: TIME swipe X1 Y1 X2 Y2 SECONDS")
                val x1 = percent(t[2], line)
                val y1 = percent(t[3], line)
                val x2 = percent(t[4], line)
                val y2 = percent(t[5], line)
                val dur = time(t[6], line)
                if (dur <= 0) throw MacroTextException(line, "The swipe needs a duration above 0")
                val steps = max(2, (dur * 120 / 1_000_000L).toInt())
                val list = ArrayList<RawFrame>()
                for (i in 0..steps) {
                    val k = i.toFloat() / steps
                    list.add(RawFrame(dur * i / steps, intArrayOf(1), floatArrayOf(x1 + (x2 - x1) * k), floatArrayOf(y1 + (y2 - y1) * k)))
                }
                list.add(up(dur))
                list
            }
            "path" -> parsePath(t, line)
            else -> throw MacroTextException(line, "Unknown gesture \"${t[1]}\". Use tap, swipe or path")
        }
        return RawGesture(line, start, frames)
    }

    private fun parsePath(t: List<String>, line: Int): List<RawFrame> {
        val frames = ArrayList<RawFrame>()
        var rel = -1L
        val ids = ArrayList<Int>()
        val xs = ArrayList<Float>()
        val ys = ArrayList<Float>()
        fun flush() {
            if (rel < 0) return
            frames.add(RawFrame(rel, ids.toIntArray(), xs.toFloatArray(), ys.toFloatArray()))
            ids.clear()
            xs.clear()
            ys.clear()
        }
        for (i in 2 until t.size) {
            val tok = t[i]
            if (tok.startsWith("+")) {
                flush()
                val next = time(tok.substring(1), line)
                if (next < rel) throw MacroTextException(line, "Times inside a path must not go backwards (+${tok.substring(1)})")
                rel = next
                continue
            }
            if (rel < 0) throw MacroTextException(line, "A path must start with a time like +0")
            if (tok.equals("up", ignoreCase = true)) continue
            val id: Int
            val xy: String
            val colon = tok.indexOf(':')
            if (colon >= 0) {
                id = tok.substring(0, colon).toIntOrNull()?.takeIf { it in 1..10 }
                    ?: throw MacroTextException(line, "\"$tok\": the finger number before : must be 1 to 10")
                xy = tok.substring(colon + 1)
            } else {
                id = 1
                xy = tok
            }
            val parts = xy.split(',')
            if (parts.size != 2) throw MacroTextException(line, "\"$tok\" is not a position like 45.2,80.1")
            if (id in ids) throw MacroTextException(line, "Finger $id appears twice at the same time")
            ids.add(id)
            xs.add(percent(parts[0], line))
            ys.add(percent(parts[1], line))
        }
        flush()
        if (frames.all { it.ids.isEmpty() }) throw MacroTextException(line, "This path has no positions")
        if (frames.last().ids.isNotEmpty()) frames.add(up(frames.last().relUs))
        return frames
    }

    private fun up(relUs: Long) = RawFrame(relUs, IntArray(0), FloatArray(0), FloatArray(0))

    private fun time(s: String, line: Int): Long {
        val v = s.toDoubleOrNull()
        if (v == null || v < 0 || v > 86_400) throw MacroTextException(line, "\"$s\" is not a time in seconds, like 1.25")
        return (v * 1e6).roundToLong()
    }

    private fun percent(s: String, line: Int): Float {
        val v = s.toFloatOrNull()
        if (v == null || v < -0.5f || v > 100.5f) throw MacroTextException(line, "\"$s\" is not a position in %, from 0 to 100")
        return v.coerceIn(0f, 100f)
    }
}
