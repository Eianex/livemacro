package com.eianex.livemacro

import android.app.Activity
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import com.eianex.livemacro.shared.Combine
import com.eianex.livemacro.shared.MacroDoc
import com.eianex.livemacro.shared.TooManyFingersException
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Combining and splitting macros, from the app (and from the bubble, which opens the app):
 *  - Chain: macros one after another, each once, N times or looping forever (that ends the chain).
 *  - Layer: several macros playing at the same time, merged into one.
 *  - Split: one macro into two at a gap between gestures (or at the editor's playhead).
 * The results are new macros; the originals are kept.
 */
object MacroTools {

    fun combine(a: Activity) {
        if (MacroStore.all().isEmpty()) return toast(a, "Record a macro first")
        MaterialAlertDialogBuilder(a)
            .setTitle("Combine macros")
            .setItems(
                arrayOf(
                    "One after another (chain)\nEach one once, several times or looping forever",
                    "At the same time (layer)\nMerge several macros into one",
                )
            ) { _, which -> if (which == 0) chainStep(a, ArrayList()) else layer(a) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- Chain ----

    private fun chainStep(a: Activity, steps: ArrayList<Combine.Step>) {
        val macros = MacroStore.all()
        val items = ArrayList<String>()
        val actions = ArrayList<() -> Unit>()
        if (steps.isNotEmpty()) {
            items.add("✔ Save: " + steps.joinToString(" → ") { it.label })
            actions.add { saveChain(a, steps) }
            items.add("↶ Remove last step")
            actions.add {
                steps.removeAt(steps.size - 1)
                chainStep(a, steps)
            }
        }
        for (m in macros) {
            items.add("+ ${m.name}  (${describe(m)})")
            actions.add { load(a, m) { doc -> askRepeat(a, doc, steps) } }
        }
        MaterialAlertDialogBuilder(a)
            .setTitle(if (steps.isEmpty()) "Step 1: which macro first?" else "Step ${steps.size + 1}: add another, or save")
            .setItems(items.toTypedArray()) { _, i -> actions[i]() }
            .setNegativeButton("Cancel", null)
            .setCancelable(false)
            .show()
    }

    private fun askRepeat(a: Activity, doc: MacroDoc, steps: ArrayList<Combine.Step>) {
        MaterialAlertDialogBuilder(a)
            .setTitle("How many times should ${doc.name} play?")
            .setItems(arrayOf("Once", "Several times…", "Loop forever (ends the chain)")) { _, i ->
                when (i) {
                    0 -> {
                        steps.add(Combine.Step(doc, 1))
                        chainStep(a, steps)
                    }
                    1 -> askNumber(a, "${doc.name}: how many times?", 2) { n ->
                        steps.add(Combine.Step(doc, n))
                        chainStep(a, steps)
                    }
                    else -> {
                        // Nothing after a forever step would ever play, so the chain is done.
                        steps.add(Combine.Step(doc, Combine.FOREVER))
                        saveChain(a, steps)
                    }
                }
            }
            .setNegativeButton("Back") { _, _ -> chainStep(a, steps) }
            .setCancelable(false)
            .show()
    }

    private fun saveChain(a: Activity, steps: List<Combine.Step>) {
        val name = shortName("Chain: " + steps.joinToString(" + ") { it.doc.name })
        save(a, "Saved") { Combine.chain(MacroStore.freeName(name), System.currentTimeMillis(), steps) }
    }

    // ---- Layer ----

    private fun layer(a: Activity) {
        val macros = MacroStore.all()
        if (macros.size < 2) return toast(a, "You need at least two macros")
        val checked = BooleanArray(macros.size)
        MaterialAlertDialogBuilder(a)
            .setTitle("Play these at the same time")
            .setMultiChoiceItems(macros.map { "${it.name}  (${describe(it)})" }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("Merge") { _, _ ->
                val picked = macros.filterIndexed { i, _ -> checked[i] }
                if (picked.size < 2) return@setPositiveButton toast(a, "Pick at least two macros")
                val name = shortName("Layer: " + picked.joinToString(" + ") { it.name })
                save(a, "Merged") {
                    val docs = picked.map { MacroStore.readDoc(it.id) }
                    Combine.layer(MacroStore.freeName(name), System.currentTimeMillis(), docs)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- Split ----

    /** Split from the list: pick the gap between two gestures. */
    fun split(a: Activity, m: MacroInfo) = load(a, m) { doc ->
        val starts = doc.gestures.map { it.startUs }.distinct().drop(1)
        if (starts.isEmpty()) return@load toast(a, "${doc.name} has only one gesture: nothing to split")
        val labels = starts.map { at ->
            val before = doc.gestures.count { it.startUs < at }
            "After gesture $before · at ${seconds(at)} s  ($before + ${doc.gestures.size - before})"
        }
        MaterialAlertDialogBuilder(a)
            .setTitle("Split ${doc.name} where?")
            .setItems(labels.toTypedArray()) { _, i -> split(a, doc, starts[i]) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Split at a time (the editor's playhead). Saves both parts; the original is kept. */
    fun split(a: Activity, doc: MacroDoc, atUs: Long) {
        val first = doc.gestures.count { it.startUs < atUs }
        if (first == 0 || first == doc.gestures.size) {
            return toast(a, "Put the playhead between two gestures to split there")
        }
        thread {
            val result = runCatching {
                val now = System.currentTimeMillis()
                val (p1, p2) = Combine.split(
                    doc, atUs, MacroStore.freeName("${doc.name} (part 1)"), "${doc.name} (part 2)", now,
                )
                val i1 = MacroStore.addDoc(p1)
                val i2 = MacroStore.addDoc(p2.with(name = MacroStore.freeName(p2.name)))
                MacroStore.select(i1.id)
                i1 to i2
            }
            a.runOnUiThread {
                result.onSuccess { (i1, i2) ->
                    toast(a, "Saved ${i1.name} (${describe(i1)}) and ${i2.name} (${describe(i2)}). The original is kept.")
                }.onFailure { toast(a, "Couldn't split: ${it.message}") }
            }
        }
    }

    // ---- Helpers ----

    private fun save(a: Activity, verb: String, build: () -> MacroDoc) {
        thread {
            val result = runCatching { MacroStore.addDoc(build()) }
            a.runOnUiThread {
                result.onSuccess {
                    MacroStore.select(it.id)
                    toast(a, "$verb ${it.name} · ${describe(it)}. It's selected: ▶ on the bubble plays it.")
                }.onFailure {
                    val msg = if (it is TooManyFingersException) "more than 16 fingers would touch at once" else it.message
                    toast(a, "Couldn't combine: $msg")
                }
            }
        }
    }

    private fun load(a: Activity, m: MacroInfo, then: (MacroDoc) -> Unit) {
        thread {
            val r = runCatching { MacroStore.readDoc(m.id) }
            a.runOnUiThread {
                r.onSuccess(then).onFailure { toast(a, "Couldn't open ${m.name}: ${it.message}") }
            }
        }
    }

    fun askNumber(a: Activity, title: String, initial: Int, then: (Int) -> Unit) {
        val input = EditText(a).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(initial.toString())
            setSelectAllOnFocus(true)
            setSingleLine()
        }
        val box = FrameLayout(a).apply {
            val pad = (20 * a.resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(a)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("OK") { _, _ ->
                val n = input.text.toString().toIntOrNull()
                if (n == null || n < 1) toast(a, "Type a number of times (1 or more)") else then(n.coerceAtMost(9999))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun shortName(s: String) = if (s.length <= 48) s else s.take(47) + "…"

    private fun seconds(us: Long) = String.format(Locale.ROOT, "%.2f", us / 1e6)

    private fun toast(a: Activity, s: String) = Toast.makeText(a, s, Toast.LENGTH_LONG).show()
}
