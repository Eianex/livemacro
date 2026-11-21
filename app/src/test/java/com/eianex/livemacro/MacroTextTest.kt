package com.eianex.livemacro

import com.eianex.livemacro.shared.ArchiveEntry
import com.eianex.livemacro.shared.Frame
import com.eianex.livemacro.shared.Macro
import com.eianex.livemacro.shared.MacroArchive
import com.eianex.livemacro.shared.MacroText
import com.eianex.livemacro.shared.MacroTextException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class MacroTextTest {
    private fun f(t: Long, vararg p: Triple<Int, Float, Float>) =
        Frame(t, p.map { it.first }.toIntArray(), p.map { it.second }.toFloatArray(), p.map { it.third }.toFloatArray())

    private fun gestureLines(text: String) =
        text.lines().map { it.substringBefore('#').trim() }
            .filter { it.isNotEmpty() && !it.startsWith("rotation") && !it.startsWith("end") }

    @Test
    fun recordedTapBecomesOneTapLine() {
        val m = Macro(
            2_000_000,
            listOf(f(0, Triple(0, 0.452f, 0.801f)), f(4_000, Triple(0, 0.4521f, 0.8012f)), Frame.empty(83_000)),
        )
        val text = MacroText.format(m, 0)
        assertTrue(text.contains("\nrotation 0\n"))
        assertTrue(text.contains("\nend 2.000\n"))
        assertEquals(listOf("0.000 tap 45.20 80.10 0.083"), gestureLines(text))
    }

    @Test
    fun recordedDragRoundTrips() {
        val frames = listOf(
            f(1_000_000, Triple(2, 0.10f, 0.50f)),
            f(1_016_000, Triple(2, 0.20f, 0.50f)),
            f(1_033_000, Triple(2, 0.30f, 0.55f)),
            Frame.empty(1_040_000),
        )
        val text = MacroText.format(Macro(1_500_000, frames), 1)
        val parsed = MacroText.parse(text)
        assertEquals(1, parsed.rotation)
        assertEquals(1_500_000, parsed.macro.durationUs)
        val back = parsed.macro.frames
        assertEquals(4, back.size)
        for (i in frames.indices) {
            assertEquals(frames[i].tUs, back[i].tUs)
            assertEquals(frames[i].size, back[i].size)
            for (k in 0 until frames[i].size) {
                assertEquals(frames[i].xs[k], back[i].xs[k], 0.0002f)
                assertEquals(frames[i].ys[k], back[i].ys[k], 0.0002f)
            }
        }
    }

    @Test
    fun duplicatedLineWithNewTimeAddsAClick() {
        val text = """
            rotation 0
            end 1
            0.5 tap 50 50
            2.5 tap 50 50
        """.trimIndent()
        val m = MacroText.parse(text).macro
        assertEquals(2, m.gestures)
        assertEquals(500_000L, m.frames[0].tUs)
        assertEquals(2_500_000L, m.frames[2].tUs)
        // The end grows to cover the last gesture.
        assertEquals(2_560_000L, m.durationUs)
    }

    @Test
    fun linesInAnyOrderAndOverlappingBecomeMultiTouch() {
        val text = """
            1.0 tap 80 80 1
            0.0 swipe 10 10 10 90 2
        """.trimIndent()
        val m = MacroText.parse(text).macro
        // While the tap is held, two fingers are down with different ids.
        val both = m.frames.first { it.size == 2 }
        assertEquals(2, both.ids.toSet().size)
        assertEquals(1, m.gestures)
        assertEquals(0, m.frames.last().size)
    }

    @Test
    fun swipeEndsWhereItShould() {
        val m = MacroText.parse("0 swipe 0 50 100 50 0.5").macro
        val lastDown = m.frames[m.frames.size - 2]
        assertEquals(1f, lastDown.xs[0], 0.0001f)
        assertEquals(500_000L, m.frames.last().tUs)
    }

    @Test
    fun rotationIsAppliedToPositions() {
        // Turned left (90): screen top-left is the panel's bottom-left in natural orientation.
        val m = MacroText.parse("rotation 90\n0 tap 0 0").macro
        assertEquals(1f, m.frames[0].xs[0], 0.0001f)
        assertEquals(0f, m.frames[0].ys[0], 0.0001f)
    }

    @Test
    fun errorsPointAtTheLine() {
        expectError("rotation 0\n\n1.0 tap 50", 3)
        expectError("1.0 tap 50 150", 1)
        expectError("1,5 tap 50 50", 1)
        expectError("0 jump 1 2", 1)
        expectError("0 path 50,50 +0.1 up", 1)
        expectError("0 path +0.2 1,1 +0.1 up", 1)
        expectError("# nothing here", 0)
    }

    private fun expectError(text: String, line: Int) {
        try {
            MacroText.parse(text)
            fail("Expected an error for: $text")
        } catch (e: MacroTextException) {
            assertEquals(line, e.line)
        }
    }

    @Test
    fun archiveRoundTrips() {
        val entries = listOf(
            ArchiveEntry("Macro 1", 123L, 1, byteArrayOf(1, 2, 3)),
            ArchiveEntry("Boss fight ⚔", 456L, 0, ByteArray(0)),
        )
        val bytes = ByteArrayOutputStream().also { MacroArchive.write(it, entries) }.toByteArray()
        val back = MacroArchive.read(ByteArrayInputStream(bytes))
        assertEquals(2, back.size)
        assertEquals("Boss fight ⚔", back[1].name)
        assertEquals(1, back[0].rotation)
        assertArrayEquals(byteArrayOf(1, 2, 3), back[0].data)
    }
}
