package com.eianex.livemacro.shared

/**
 * Building new macros out of existing ones: chain them one after another (each step played once,
 * N times or forever), layer them so they play at the same time, or split one in two. The
 * results are ordinary macros: every gesture stays a separate piece you can still edit.
 */
object Combine {
    /** Repeat count for a step that loops forever. Only the last step of a chain can do that. */
    const val FOREVER = 0

    class Step(val doc: MacroDoc, val repeat: Int) {
        val label: String
            get() = "${doc.name} " + when (repeat) {
                FOREVER -> "↻"
                1 -> "×1"
                else -> "×$repeat"
            }
    }

    /** How long one pass of [doc] lasts (at least 1 ms, so empty macros still move time on). */
    private fun length(doc: MacroDoc): Long = maxOf(1_000L, doc.durationUs)

    /**
     * Steps one after another. A step repeated N times is laid out N times in a row, keeping
     * each pass's rhythm (its loop end). A FOREVER step ends the chain: playback plays everything
     * once and then repeats that step until stopped. If the last step is itself a macro with a
     * loop-forever part, that part keeps looping.
     */
    fun chain(name: String, created: Long, steps: List<Step>): MacroDoc {
        require(steps.isNotEmpty()) { "Pick at least one macro" }
        val out = ArrayList<Gesture>()
        var offset = 0L
        var loopFrom = -1L
        for ((index, step) in steps.withIndex()) {
            val doc = step.doc
            val len = length(doc)
            val passes = if (step.repeat == FOREVER) 1 else step.repeat.coerceAtLeast(1)
            for (pass in 0 until passes) {
                if (step.repeat == FOREVER) loopFrom = offset
                for (g in doc.gestures) out.add(g.startingAt(g.startUs + offset))
                val lastPass = index == steps.size - 1 && pass == passes - 1
                if (lastPass && step.repeat != FOREVER && doc.loopsForever) loopFrom = offset + doc.loopFromUs
                offset += len
            }
            if (step.repeat == FOREVER) break // Later steps could never play.
        }
        val first = steps.first().doc
        return MacroDoc(name, created, first.rotation, offset, out, first.thumbnail, loopFrom)
    }

    /** All macros start together and play at the same time (their touches become multi-finger). */
    fun layer(name: String, created: Long, docs: List<MacroDoc>): MacroDoc {
        require(docs.isNotEmpty()) { "Pick at least one macro" }
        val all = docs.flatMap { it.gestures }
        Gestures.merge(all, 0L) // Throws TooManyFingersException if it can't be played.
        val first = docs.first()
        return MacroDoc(name, created, first.rotation, docs.maxOf { it.durationUs }, all, first.thumbnail)
    }

    /**
     * Splits [doc] at [atUs]: gestures starting before it go to the first part (which lasts until
     * [atUs], keeping the pause before the cut), the rest to the second part, moved so it starts
     * at 0. Playing part 1 then part 2 gives back the original.
     */
    fun split(doc: MacroDoc, atUs: Long, name1: String, name2: String, created: Long): Pair<MacroDoc, MacroDoc> {
        val a = doc.gestures.filter { it.startUs < atUs }
        val b = doc.gestures.filter { it.startUs >= atUs }
        require(a.isNotEmpty() && b.isNotEmpty()) { "Both parts need at least one gesture" }
        val loop1 = if (doc.loopFromUs in 0 until atUs) doc.loopFromUs else -1L
        val loop2 = if (doc.loopFromUs >= atUs) doc.loopFromUs - atUs else -1L
        val p1 = MacroDoc(name1, created, doc.rotation, atUs, a, doc.thumbnail, loop1)
        val p2 = MacroDoc(
            name2, created + 1, doc.rotation, maxOf(0L, doc.durationUs - atUs),
            b.map { it.startingAt(it.startUs - atUs) }, doc.thumbnail, loop2,
        )
        return p1 to p2
    }
}
