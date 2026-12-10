package com.eianex.livemacro

import com.eianex.livemacro.server.Recorder
import com.eianex.livemacro.shared.ArchiveEntry
import com.eianex.livemacro.shared.Frame
import com.eianex.livemacro.shared.Gesture
import com.eianex.livemacro.shared.Gestures
import com.eianex.livemacro.shared.Macro
import com.eianex.livemacro.shared.MacroArchive
import com.eianex.livemacro.shared.MacroDoc
import com.eianex.livemacro.shared.MacroFormat
import com.eianex.livemacro.timeline.EditorModel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class ModelTest {
    private fun f(t: Long, vararg p: Triple<Int, Float, Float>) =
        Frame(t, p.map { it.first }.toIntArray(), p.map { it.second }.toFloatArray(), p.map { it.third }.toFloatArray())

    private val bubble = floatArrayOf(0f, 0.3f, 0.1f, 0.4f)
    private fun bubbleTap(rec: Recorder, t: Long) {
        rec.onFrame(f(t, Triple(0, 0.05f, 0.35f)))
        rec.onFrame(Frame.empty(t + 50_000))
    }

    // ---- Pause ----

    @Test
    fun pauseCutsThePausedTimeOut() {
        val rec = Recorder { bubble }
        rec.onFrame(f(1_000_000, Triple(0, 0.5f, 0.5f)))
        rec.onFrame(Frame.empty(1_100_000))
        bubbleTap(rec, 2_000_000) // Pause tap.
        rec.pause()
        rec.onFrame(f(3_000_000, Triple(0, 0.6f, 0.6f))) // Ignored while paused.
        rec.onFrame(Frame.empty(3_200_000))
        bubbleTap(rec, 10_000_000) // Resume tap.
        rec.resume()
        rec.onFrame(f(11_000_000, Triple(0, 0.7f, 0.7f)))
        rec.onFrame(Frame.empty(11_080_000))
        bubbleTap(rec, 12_000_000) // Stop tap.

        val m = rec.finish()
        assertEquals(2, m.gestures)
        assertEquals(4, m.frames.size)
        // 1 s from the first gesture to the pause tap, then 1 s from resume to the next gesture.
        assertEquals(2_000_000L, m.frames[2].tUs)
        assertEquals(0.7f, m.frames[2].xs[0], 0f)
        assertEquals(3_000_000L, m.durationUs)
    }

    @Test
    fun pauseReleasesAHeldGestureAndStopWhilePausedEndsAtThePause() {
        val rec = Recorder { bubble }
        rec.onFrame(f(1_000_000, Triple(0, 0.5f, 0.5f)))
        rec.onFrame(f(1_500_000, Triple(0, 0.6f, 0.5f)))
        // Second finger taps pause while the first is still held.
        rec.onFrame(f(2_000_000, Triple(0, 0.6f, 0.5f), Triple(1, 0.05f, 0.35f)))
        rec.pause()
        rec.onFrame(f(2_500_000, Triple(0, 0.65f, 0.5f)))
        rec.onFrame(Frame.empty(2_600_000))
        val m = rec.finish()
        assertEquals(1, m.gestures)
        assertEquals(0, m.frames.last().size)
        assertTrue(m.frames.none { it.size > 0 && it.xs.any { x -> x == 0.65f } })
    }

    @Test
    fun undoWhilePausedRemovesGesturesAndRewindsTime() {
        val rec = Recorder { bubble }
        rec.onFrame(f(1_000_000, Triple(0, 0.5f, 0.5f))) // Gesture 1 at 0 s.
        rec.onFrame(Frame.empty(1_100_000))
        rec.onFrame(f(3_000_000, Triple(0, 0.2f, 0.5f))) // Gesture 2 (a drag) at 2 s.
        rec.onFrame(f(3_200_000, Triple(0, 0.8f, 0.5f)))
        rec.onFrame(Frame.empty(3_300_000))
        bubbleTap(rec, 4_000_000) // Pause tap.
        rec.pause()
        assertEquals(2, rec.gestureCount())
        val undone = rec.undoLast()!!
        assertEquals(Gesture.Kind.DRAG, undone.kind)
        assertEquals(1, rec.gestureCount())
        bubbleTap(rec, 20_000_000) // Resume tap.
        rec.resume()
        rec.onFrame(f(20_500_000, Triple(0, 0.7f, 0.7f))) // Gesture 3, 0.5 s after resuming.
        rec.onFrame(Frame.empty(20_550_000))
        bubbleTap(rec, 21_000_000)
        val m = rec.finish()
        assertEquals(2, m.gestures)
        // The timeline went back to where the undone drag started (2 s), then +0.5 s.
        assertEquals(2_500_000L, m.frames[2].tUs)
        assertEquals(3_000_000L, m.durationUs)
    }

    @Test
    fun undoEverythingStartsOverAtTheNextTouch() {
        val rec = Recorder { bubble }
        rec.onFrame(f(1_000_000, Triple(0, 0.5f, 0.5f)))
        rec.onFrame(Frame.empty(1_100_000))
        bubbleTap(rec, 2_000_000)
        rec.pause()
        assertEquals(Gesture.Kind.TAP, rec.undoLast()!!.kind)
        assertEquals(null, rec.undoLast())
        bubbleTap(rec, 5_000_000)
        rec.resume()
        rec.onFrame(f(6_000_000, Triple(0, 0.3f, 0.3f)))
        rec.onFrame(Frame.empty(6_100_000))
        val m = rec.finish()
        assertEquals(1, m.gestures)
        assertEquals(0L, m.frames[0].tUs)
    }

    // ---- Gestures and documents ----

    @Test
    fun overlappingGesturesStaySeparateWhenStored() {
        val drag = Gesture.swipe(0, 0.1f, 0.1f, 0.1f, 0.9f, 2_000_000)
        val tap = Gesture.tap(1_000_000, 0.8f, 0.8f, 500_000)
        val doc = MacroDoc("Test", 1L, 1, 3_000_000, listOf(tap, drag), byteArrayOf(9, 9))
        val back = MacroDoc.fromEntry(doc.toEntry())
        assertEquals(2, back.gestures.size)
        assertEquals(Gesture.Kind.DRAG, back.gestures[0].kind)
        assertEquals(Gesture.Kind.TAP, back.gestures[1].kind)
        assertEquals(1, back.rotation)
        assertArrayEquals(byteArrayOf(9, 9), back.thumbnail)
        // Merged for playback they become one two-finger touch.
        assertEquals(1, back.toMacro().gestures)
    }

    @Test
    fun splitAndMergeRoundTrip() {
        val frames = listOf(
            f(100, Triple(3, 0.1f, 0.1f)), f(200, Triple(3, 0.2f, 0.1f)), Frame.empty(300),
            f(1_000, Triple(0, 0.5f, 0.5f)), Frame.empty(1_050),
        )
        val gestures = Gestures.split(frames)
        assertEquals(2, gestures.size)
        assertEquals(100L, gestures[0].startUs)
        assertEquals(200L, gestures[0].durationUs)
        val merged = Gestures.merge(gestures, 5_000)
        assertEquals(5_000L, merged.durationUs)
        assertEquals(frames.map { it.tUs }, merged.frames.map { it.tUs })
    }

    @Test
    fun readAnyPlaysAWholeLivemacroFile() {
        val doc = MacroDoc("X", 0, 0, 0, listOf(Gesture.tap(500_000, 0.5f, 0.5f)), null)
        val bytes = ByteArrayOutputStream().also { MacroArchive.write(it, listOf(doc.toEntry())) }.toByteArray()
        val m = MacroFormat.readAny(ByteArrayInputStream(bytes))
        assertEquals(2, m.frames.size)
        assertEquals(500_000L, m.frames[0].tUs)
        // Raw recordings (the test screen's) play too.
        val old = ByteArrayOutputStream().also { MacroFormat.write(it, Macro(9, listOf(f(0, Triple(0, 0f, 0f)), Frame.empty(9)))) }
        assertEquals(2, MacroFormat.readAny(ByteArrayInputStream(old.toByteArray())).frames.size)
    }

    @Test
    fun movingKeepsTheGestureOnScreen() {
        val g = Gesture.swipe(0, 0.8f, 0.5f, 0.9f, 0.5f, 100_000)
        val moved = g.movedBy(0.5f, -0.1f)
        val maxX = moved.samples.flatMap { it.xs.asList() }.max()
        assertEquals(1f, maxX, 1e-6f)
        assertEquals(0.4f, moved.firstY, 1e-6f)
        assertEquals(0L, g.startingAt(-5).startUs)
        assertNull(g.sampleAt(100_000))
        assertEquals(1, g.sampleAt(50_000)!!.size)
    }

    // ---- Editor history ----

    @Test
    fun editorUndoRedoAndLiveDrags() {
        val tap = Gesture.tap(0, 0.5f, 0.5f)
        val m = EditorModel(MacroDoc("E", 0, 0, 1_000_000, listOf(tap), null))
        assertFalse(m.canUndo)

        // A drag is many updates but one undo step.
        m.select(tap)
        m.beginLive()
        repeat(5) { i -> m.selected?.let { m.replaceGesture(it, tap.startingAt(i * 1000L)) } }
        m.endLive()
        assertEquals(4000L, m.doc.gestures[0].startUs)
        assertTrue(m.dirty)

        m.undo()
        assertSame(tap, m.doc.gestures[0])
        assertFalse(m.canUndo)
        m.redo()
        assertEquals(4000L, m.doc.gestures[0].startUs)

        m.deleteGesture(m.doc.gestures[0])
        assertEquals(0, m.doc.gestures.size)
        assertNull(m.selected)
        m.markSaved()
        assertFalse(m.dirty)
    }

    @Test
    fun archiveKeepsScreenshots() {
        val e = ArchiveEntry("A", 1, 0, byteArrayOf(1), byteArrayOf(7, 8))
        val bytes = ByteArrayOutputStream().also { MacroArchive.write(it, listOf(e)) }.toByteArray()
        assertArrayEquals(byteArrayOf(7, 8), MacroArchive.read(ByteArrayInputStream(bytes)).single().thumbnail)
    }
}
