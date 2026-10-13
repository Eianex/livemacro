package com.eianex.livemacro.shared

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * One touchscreen state: every finger that is down at time [tUs] (microseconds from the
 * start of the macro). An empty frame means all fingers lifted.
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

/** [durationUs] includes any idle time after the last gesture, so loops keep their rhythm. */
class Macro(@JvmField val durationUs: Long, @JvmField val frames: List<Frame>) {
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

object MacroFormat {
    private const val MAGIC = 0x4C4D4331 // "LMC1"
    private const val VERSION = 1

    fun write(out: OutputStream, m: Macro) {
        val d = DataOutputStream(BufferedOutputStream(out))
        d.writeInt(MAGIC)
        d.writeInt(VERSION)
        d.writeLong(m.durationUs)
        d.writeInt(m.frames.size)
        for (f in m.frames) {
            d.writeLong(f.tUs)
            d.writeByte(f.size)
            for (i in 0 until f.size) {
                d.writeByte(f.ids[i])
                d.writeFloat(f.xs[i])
                d.writeFloat(f.ys[i])
            }
        }
        d.flush()
    }

    fun read(input: InputStream): Macro {
        val d = DataInputStream(BufferedInputStream(input))
        if (d.readInt() != MAGIC) throw IOException("Not a LiveMacro file")
        val version = d.readInt()
        if (version != VERSION) throw IOException("Unsupported macro version $version")
        val duration = d.readLong()
        val count = d.readInt()
        val frames = ArrayList<Frame>(count)
        repeat(count) {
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
            frames.add(Frame(t, ids, xs, ys))
        }
        return Macro(duration, frames)
    }
}
