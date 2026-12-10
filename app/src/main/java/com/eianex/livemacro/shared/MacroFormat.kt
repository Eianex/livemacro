package com.eianex.livemacro.shared

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * One touchscreen state: every finger that is down at time [tUs] (microseconds). An empty
 * frame means all fingers lifted. In a [Macro] times are from the macro's start; in a
 * [Gesture] they are from the gesture's start.
 */
class Frame(
    @JvmField val tUs: Long,
    @JvmField val ids: IntArray,
    @JvmField val xs: FloatArray,
    @JvmField val ys: FloatArray,
) {
    val size: Int get() = ids.size

    fun at(t: Long) = Frame(t, ids, xs, ys)

    fun samePointers(o: Frame): Boolean =
        ids.contentEquals(o.ids) && xs.contentEquals(o.xs) && ys.contentEquals(o.ys)

    companion object {
        val EMPTY_INTS = IntArray(0)
        val EMPTY_FLOATS = FloatArray(0)
        fun empty(t: Long) = Frame(t, EMPTY_INTS, EMPTY_FLOATS, EMPTY_FLOATS)
    }
}

/**
 * A macro as one merged touch stream, ready to replay. [durationUs] includes any idle time
 * after the last gesture, so loops keep their rhythm. [loopFromUs] >= 0 means: play everything
 * once, then repeat only the part from [loopFromUs] to the end, forever (a combined macro whose
 * last step loops forever). -1 = repeat the whole macro as the Repeat setting says.
 */
class Macro(
    @JvmField val durationUs: Long,
    @JvmField val frames: List<Frame>,
    @JvmField val loopFromUs: Long = -1L,
) {
    val loopsForever: Boolean get() = loopFromUs in 0 until durationUs

    /** A gesture is everything between the first finger going down and the last one lifting. */
    val gestures: Int
        get() {
            var n = 0
            var prev = 0
            for (f in frames) {
                if (prev == 0 && f.size > 0) n++
                prev = f.size
            }
            return n
        }
}

/**
 * Binary macro bodies.
 *  - "LMC1": a merged touch stream ([Macro]). The recorder hands recordings over in this form.
 *  - "LMC2": separate gestures, as the app keeps them. Stored inside .livemacro files.
 */
object MacroFormat {
    private const val FRAMES_MAGIC = 0x4C4D4331 // "LMC1"
    private const val GESTURES_MAGIC = 0x4C4D4332 // "LMC2"
    private const val VERSION = 1

    // ---- LMC1: merged frames ----

    fun write(out: OutputStream, m: Macro) {
        val d = DataOutputStream(BufferedOutputStream(out))
        d.writeInt(FRAMES_MAGIC)
        d.writeInt(VERSION)
        d.writeLong(m.durationUs)
        d.writeInt(m.frames.size)
        for (f in m.frames) writeFrame(d, f)
        d.flush()
    }

    fun read(input: InputStream): Macro {
        val d = DataInputStream(BufferedInputStream(input))
        if (d.readInt() != FRAMES_MAGIC) throw IOException("Not a LiveMacro recording")
        return readFramesAfterMagic(d)
    }

    // ---- LMC2: gestures ----

    fun bodyBytes(endUs: Long, gestures: List<Gesture>, loopFromUs: Long = -1L): ByteArray {
        val bytes = ByteArrayOutputStream()
        val d = DataOutputStream(BufferedOutputStream(bytes))
        d.writeInt(GESTURES_MAGIC)
        d.writeInt(VERSION)
        d.writeLong(endUs)
        d.writeInt(gestures.size)
        for (g in gestures) {
            d.writeLong(g.startUs)
            d.writeInt(g.samples.size)
            for (f in g.samples) writeFrame(d, f)
        }
        // Optional trailer (added in 1.1): the loop-forever point. Older readers ignore it.
        if (loopFromUs >= 0) d.writeLong(loopFromUs)
        d.flush()
        return bytes.toByteArray()
    }

    /** A stored body with everything in it. */
    class Body(val endUs: Long, val gestures: List<Gesture>, val loopFromUs: Long)

    fun readBodyFull(data: ByteArray): Body {
        val d = DataInputStream(ByteArrayInputStream(data))
        if (d.readInt() != GESTURES_MAGIC) throw IOException("Unknown macro data")
        val (end, gestures) = readGesturesAfterMagic(d)
        val loopFrom = if (d.available() >= 8) d.readLong() else -1L
        return Body(end, gestures, loopFrom)
    }

    /** Reads a stored body: loop end and gestures. */
    fun readBody(data: ByteArray): Pair<Long, List<Gesture>> {
        val d = DataInputStream(ByteArrayInputStream(data))
        if (d.readInt() != GESTURES_MAGIC) throw IOException("Unknown macro data")
        return readGesturesAfterMagic(d)
    }

    /**
     * Reads a raw recording (the test screen's) or a whole .livemacro file as a merged touch
     * stream for playback. Used by the privileged service.
     */
    fun readAny(input: InputStream): Macro {
        val d = DataInputStream(BufferedInputStream(input))
        return when (d.readInt()) {
            FRAMES_MAGIC -> readFramesAfterMagic(d)
            MacroArchive.MAGIC -> {
                val entry = MacroArchive.readAfterMagic(d).firstOrNull() ?: throw IOException("The file has no macros")
                val b = readBodyFull(entry.data)
                Gestures.merge(b.gestures, b.endUs, b.loopFromUs)
            }
            else -> throw IOException("Not a LiveMacro file")
        }
    }

    // ---- Shared pieces ----

    private fun readFramesAfterMagic(d: DataInputStream): Macro {
        checkVersion(d)
        val duration = d.readLong()
        val count = d.readInt()
        if (count < 0) throw IOException("Damaged macro")
        val frames = ArrayList<Frame>(count)
        repeat(count) { frames.add(readFrame(d)) }
        return Macro(duration, frames)
    }

    private fun readGesturesAfterMagic(d: DataInputStream): Pair<Long, List<Gesture>> {
        checkVersion(d)
        val end = d.readLong()
        val count = d.readInt()
        if (count < 0) throw IOException("Damaged macro")
        val gestures = ArrayList<Gesture>(count)
        repeat(count) {
            val start = d.readLong()
            val n = d.readInt()
            if (n < 0) throw IOException("Damaged macro")
            val samples = List(n) { readFrame(d) }
            Gesture.of(start, samples)?.let { gestures.add(it) }
        }
        return end to gestures
    }

    private fun checkVersion(d: DataInputStream) {
        val v = d.readInt()
        if (v != VERSION) throw IOException("This macro is from a newer LiveMacro (version $v). Update the app.")
    }

    private fun writeFrame(d: DataOutputStream, f: Frame) {
        d.writeLong(f.tUs)
        d.writeByte(f.size)
        for (i in 0 until f.size) {
            d.writeByte(f.ids[i])
            d.writeFloat(f.xs[i])
            d.writeFloat(f.ys[i])
        }
    }

    private fun readFrame(d: DataInputStream): Frame {
        val t = d.readLong()
        val n = d.readUnsignedByte()
        val ids = IntArray(n)
        val xs = FloatArray(n)
        val ys = FloatArray(n)
        for (i in 0 until n) {
            ids[i] = d.readUnsignedByte()
            xs[i] = d.readFloat()
            ys[i] = d.readFloat()
        }
        return Frame(t, ids, xs, ys)
    }
}
