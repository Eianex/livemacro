package com.eianex.livemacro

import com.eianex.livemacro.shared.Combine
import com.eianex.livemacro.shared.Gesture
import com.eianex.livemacro.shared.MacroDoc
import com.eianex.livemacro.shared.MacroFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CombineTest {
    private fun doc(name: String, endUs: Long, vararg startsUs: Long) =
        MacroDoc(name, 0, 0, endUs, startsUs.map { Gesture.tap(it, 0.5f, 0.5f) }, null)

    @Test
    fun chainLaysOutRepeatsInOrder() {
        val a = doc("A", 1_000_000, 0, 500_000)
        val b = doc("B", 2_000_000, 100_000)
        val c = Combine.chain("C", 1, listOf(Combine.Step(a, 2), Combine.Step(b, 1)))
        assertEquals(listOf(0L, 500_000L, 1_000_000L, 1_500_000L, 2_100_000L), c.gestures.map { it.startUs })
        assertEquals(4_000_000L, c.endUs)
        assertEquals(-1L, c.loopFromUs)
    }

    @Test
    fun foreverStepEndsTheChainAndLoops() {
        val a = doc("A", 1_000_000, 0)
        val b = doc("B", 2_000_000, 0)
        val c = Combine.chain("C", 1, listOf(Combine.Step(a, 1), Combine.Step(b, Combine.FOREVER), Combine.Step(a, 3)))
        assertEquals(2, c.gestures.size)
        assertEquals(1_000_000L, c.loopFromUs)
        assertEquals(3_000_000L, c.endUs)
        assertTrue(c.toMacro().loopsForever)
    }

    @Test
    fun loopFromSurvivesTheFile() {
        val c = Combine.chain("C", 1, listOf(Combine.Step(doc("A", 1_000_000, 0), 1), Combine.Step(doc("B", 1_000_000, 0), 0)))
        val back = MacroDoc.fromEntry(c.toEntry())
        assertEquals(1_000_000L, back.loopFromUs)
        // Files without the trailer still read, with no loop-forever part.
        val plain = MacroFormat.readBodyFull(MacroFormat.bodyBytes(5, c.gestures))
        assertEquals(-1L, plain.loopFromUs)
    }

    @Test
    fun splitThenChainGivesTheOriginalBack() {
        val d = doc("D", 3_000_000, 0, 1_000_000, 2_000_000)
        val (p1, p2) = Combine.split(d, 1_000_000, "1", "2", 0)
        assertEquals(1, p1.gestures.size)
        assertEquals(listOf(0L, 1_000_000L), p2.gestures.map { it.startUs })
        val again = Combine.chain("X", 0, listOf(Combine.Step(p1, 1), Combine.Step(p2, 1)))
        assertEquals(d.gestures.map { it.startUs }, again.gestures.map { it.startUs })
        assertEquals(d.durationUs, again.durationUs)
    }

    @Test
    fun layerPlaysTogether() {
        val l = Combine.layer("L", 0, listOf(doc("A", 1_000_000, 0), doc("B", 2_000_000, 0)))
        assertEquals(2, l.gestures.size)
        assertEquals(2_000_000L, l.durationUs)
        assertEquals(1, l.toMacro().gestures) // Two simultaneous taps = one two-finger gesture.
    }
}
