package com.eianex.livemacro

import com.eianex.livemacro.server.MultiTouchState
import com.eianex.livemacro.server.Recorder
import com.eianex.livemacro.server.TouchDevice
import com.eianex.livemacro.server.TouchSequencer
import com.eianex.livemacro.shared.Frame
import com.eianex.livemacro.shared.Geometry
import com.eianex.livemacro.shared.Macro
import com.eianex.livemacro.shared.MacroFormat
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.TreeMap

class CoreLogicTest {
    private val dev = TouchDevice("/dev/input/event2", "sec_touchscreen", 0, 1439, 0, 3119)

    // ---- Kernel event parsing ----

    private class Feed(dev: TouchDevice) {
        val state = MultiTouchState(dev)
        val frames = ArrayList<Frame>()
        var t = 0L
        fun abs(code: Int, value: Int) = ev(3, code, value)
        fun syn() = ev(0, 0, 0)
        private fun ev(type: Int, code: Int, value: Int) {
            state.onEvent(t, type, code, value)?.let { frames.add(it) }
        }
    }

    @Test
    fun parsesProtocolBTwoFingers() {
        val f = Feed(dev)
        // Finger A down in slot 0.
        f.abs(0x2f, 0); f.abs(0x39, 100); f.abs(0x35, 720); f.abs(0x36, 1560); f.abs(0x30, 5); f.syn()
        // Pressure-only change: must not produce a frame.
        f.t = 4; f.abs(0x30, 7); f.syn()
        // A moves, B lands in slot 1.
        f.t = 8; f.abs(0x35, 730); f.abs(0x2f, 1); f.abs(0x39, 101); f.abs(0x35, 100); f.abs(0x36, 200); f.syn()
        // A lifts (slot 0), B stays.
        f.t = 12; f.abs(0x2f, 0); f.abs(0x39, -1); f.syn()
        // B lifts.
        f.t = 16; f.abs(0x2f, 1); f.abs(0x39, -1); f.syn()

        assertEquals(4, f.frames.size)
        assertArrayEquals(intArrayOf(0), f.frames[0].ids)
        assertEquals(720.5f / 1440, f.frames[0].xs[0], 1e-6f)
        assertEquals(1560.5f / 3120, f.frames[0].ys[0], 1e-6f)
        assertArrayEquals(intArrayOf(0, 1), f.frames[1].ids)
        assertEquals(730.5f / 1440, f.frames[1].xs[0], 1e-6f)
        assertArrayEquals(intArrayOf(1), f.frames[2].ids)
        assertEquals(0, f.frames[3].size)
        assertEquals(16L, f.frames[3].tUs)
    }

    @Test
    fun ignoresContactsThatStartedBeforeReading() {
        val f = Feed(dev)
        // Slot 0 was already down when we opened the device: we only see movement and its lift.
        f.abs(0x35, 500); f.syn()
        f.abs(0x39, -1); f.syn()
        assertEquals(0, f.frames.size)
    }

    // ---- Recorder ----

    private fun frame(t: Long, vararg pts: Triple<Int, Float, Float>) =
        Frame(t, pts.map { it.first }.toIntArray(), pts.map { it.second }.toFloatArray(), pts.map { it.third }.toFloatArray())

    @Test
    fun recorderDropsBubbleTouchesAndStartsAtFirstTouch() {
        val bubble = floatArrayOf(0f, 0.3f, 0.1f, 0.4f)
        val rec = Recorder { bubble }
        // A game drag starting at t=1s.
        rec.onFrame(frame(1_000_000, Triple(0, 0.5f, 0.5f)))
        rec.onFrame(frame(1_010_000, Triple(0, 0.55f, 0.5f)))
        rec.onFrame(Frame.empty(1_020_000))
        // Dragging the bubble mid-recording: dropped.
        rec.onFrame(frame(2_000_000, Triple(0, 0.05f, 0.35f)))
        rec.onFrame(frame(2_100_000, Triple(0, 0.5f, 0.9f)))
        rec.onFrame(Frame.empty(2_200_000))
        // A second game tap.
        rec.onFrame(frame(3_000_000, Triple(1, 0.2f, 0.8f)))
        rec.onFrame(Frame.empty(3_050_000))
        // The stop tap on the bubble at t=5s: dropped, but marks the end.
        rec.onFrame(frame(5_000_000, Triple(0, 0.05f, 0.32f)))

        val m = rec.finish()
        assertEquals(2, m.gestures)
        assertEquals(5, m.frames.size)
        assertEquals(0L, m.frames[0].tUs)
        assertEquals(2_000_000L, m.frames[3].tUs)
        assertEquals(4_000_000L, m.durationUs)
    }

    @Test
    fun recorderReleasesHeldGestureOnStop() {
        val rec = Recorder { null }
        rec.onFrame(frame(10, Triple(0, 0.5f, 0.5f)))
        rec.onFrame(frame(20, Triple(0, 0.6f, 0.5f)))
        val m = rec.finish()
        assertEquals(3, m.frames.size)
        assertEquals(0, m.frames.last().size)
        assertEquals(10L, m.durationUs)
    }

    // ---- Geometry ----

    @Test
    fun geometryRoundTripsInEveryRotation() {
        val out = FloatArray(2)
        val back = FloatArray(2)
        for (rot in 0..3) {
            val w = if (rot % 2 == 0) 1080 else 2340
            val h = if (rot % 2 == 0) 2340 else 1080
            Geometry.toScreen(0.2f, 0.7f, rot, w, h, out)
            Geometry.toNatural(out[0], out[1], rot, w, h, back)
            assertEquals(0.2f, back[0], 1e-5f)
            assertEquals(0.7f, back[1], 1e-5f)
        }
    }

    @Test
    fun geometryMatchesAndroidRotations() {
        val out = FloatArray(2)
        // Natural top-left corner, phone turned left (ROTATION_90): ends up bottom-left.
        Geometry.toScreen(0f, 0f, 1, 2340, 1080, out)
        assertEquals(0f, out[0], 0f); assertEquals(1080f, out[1], 0f)
        // Phone turned right (ROTATION_270): natural top-left ends up top-right.
        Geometry.toScreen(0f, 0f, 3, 2340, 1080, out)
        assertEquals(2340f, out[0], 0f); assertEquals(0f, out[1], 0f)
    }

    // ---- File format ----

    @Test
    fun macroFileRoundTrips() {
        val m = Macro(
            123_456,
            listOf(frame(0, Triple(0, 0.1f, 0.2f)), frame(500, Triple(0, 0.1f, 0.25f), Triple(3, 0.9f, 0.9f)), Frame.empty(900)),
        )
        val bytes = ByteArrayOutputStream().also { MacroFormat.write(it, m) }.toByteArray()
        val r = MacroFormat.read(ByteArrayInputStream(bytes))
        assertEquals(m.durationUs, r.durationUs)
        assertEquals(3, r.frames.size)
        assertArrayEquals(intArrayOf(0, 3), r.frames[1].ids)
        assertEquals(0.9f, r.frames[1].ys[1], 0f)
    }

    // ---- Event sequencing ----

    @Test
    fun sequencerProducesRealTouchscreenActions() {
        val log = ArrayList<String>()
        val seq = TouchSequencer { action, ptrs -> log.add("$action:${ptrs.keys}") }
        fun state(vararg ids: Pair<Int, Float>) = TreeMap<Int, FloatArray>().apply {
            for ((id, x) in ids) put(id, floatArrayOf(x, 0f))
        }
        seq.update(state(0 to 1f))                 // DOWN
        seq.update(state(0 to 2f))                 // MOVE
        seq.update(state(0 to 2f, 1 to 5f))        // POINTER_DOWN index 1
        seq.update(state(1 to 6f))                 // POINTER_UP index 0, then MOVE
        seq.update(state())                        // UP
        assertEquals(
            listOf("0:[0]", "2:[0]", "261:[0, 1]", "6:[0, 1]", "2:[1]", "1:[1]"),
            log,
        )
        seq.releaseAll()
        assertEquals(6, log.size)
    }
}
