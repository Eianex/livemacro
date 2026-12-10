package com.eianex.livemacro

import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.MenuItem
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.eianex.livemacro.shared.MacroDoc
import com.eianex.livemacro.shared.MacroText
import com.eianex.livemacro.shared.MacroTextException
import com.eianex.livemacro.shared.ParsedMacro
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.Locale
import kotlin.concurrent.thread

/** Edits a macro as plain text: one line per gesture (see [MacroText]). */
class EditorActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_ID = "id"
    }

    private lateinit var info: MacroInfo
    private lateinit var toolbar: MaterialToolbar
    private lateinit var editor: EditText
    private var original: String? = null
    private var doc: MacroDoc? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        info = MacroStore.get(intent.getStringExtra(EXTRA_ID)) ?: run {
            finish()
            return
        }
        val dp = resources.displayMetrics.density

        toolbar = MaterialToolbar(this).apply {
            title = info.name
            subtitle = "Edit as text"
            setNavigationIcon(R.drawable.ic_arrow_back)
            setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
            menu.add(0, 1, 0, "Save").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            menu.add(0, 2, 1, "Save as copy")
            menu.add(0, 10, 2, "Show positions upright (0)")
            menu.add(0, 11, 3, "Show positions turned left (90)")
            menu.add(0, 13, 4, "Show positions turned right (270)")
            menu.add(0, 3, 5, "Undo all changes")
            setOnMenuItemClickListener { onMenu(it.itemId); true }
        }

        editor = EditText(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = false
            setHorizontallyScrolling(false)
            background = null
            setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
            hint = "Loading…"
            isEnabled = false
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), 0)
            addView(barButton("Duplicate line") { duplicateLine() }, weight())
            addView(barButton("+ Tap") { insertAfterLine("tap 50 50") }, weight())
            addView(barButton("+ Swipe") { insertAfterLine("swipe 30 50 70 50 0.3") }, weight())
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(toolbar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(editor, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            insets
        }
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = confirmLeave()
        })

        load()
    }

    private fun load() {
        val id = info.id
        thread {
            val text = try {
                val d = MacroStore.readDoc(id)
                doc = d
                MacroText.format(d.gestures, d.endUs, d.rotation, d.loopFromUs)
            } catch (e: Exception) {
                null.also { runOnUiThread { toast("Couldn't open the macro: ${e.message}") } }
            }
            runOnUiThread {
                if (text == null) {
                    finish()
                } else {
                    showText(text)
                    original = text
                }
            }
        }
    }

    private fun showText(text: String) {
        editor.setText(text)
        editor.isEnabled = true
        editor.hint = null
        // Put the cursor on the first gesture, after the explanation.
        val firstGesture = Regex("(?m)^\\d").find(text)?.range?.first ?: 0
        editor.setSelection(firstGesture)
    }

    private fun isDirty() = original != null && editor.text.toString() != original

    private fun onMenu(id: Int) {
        when (id) {
            1 -> save(asCopy = false)
            2 -> save(asCopy = true)
            3 -> original?.let { showText(it) }
            10, 11, 13 -> showRotation(id - 10)
        }
    }

    /** Parses the text, or shows the problem and selects the offending line. */
    private fun parse(): ParsedMacro? = try {
        MacroText.parse(editor.text.toString())
    } catch (e: MacroTextException) {
        showError(e)
        null
    }

    private fun save(asCopy: Boolean, then: (() -> Unit)? = null) {
        val parsed = parse() ?: return
        val text = editor.text.toString()
        if (asCopy) {
            val base = doc ?: return
            val copy = base.with(
                name = "${info.name} (edited)", rotation = parsed.rotation, endUs = parsed.endUs,
                gestures = parsed.gestures, created = System.currentTimeMillis(), loopFromUs = parsed.loopFromUs,
            )
            info = MacroStore.addDoc(copy)
            doc = copy.with(name = info.name)
            MacroStore.select(info.id)
            toolbar.title = info.name
            toast("Saved as ${info.name} · ${describe(info)}")
        } else {
            val base = doc ?: return
            val updated = base.with(rotation = parsed.rotation, endUs = parsed.endUs, gestures = parsed.gestures, loopFromUs = parsed.loopFromUs)
            MacroStore.saveDoc(info.id, updated)
            doc = updated
            info = MacroStore.get(info.id) ?: info
            toast("Saved · ${describe(info)}")
        }
        original = text
        setResult(RESULT_OK)
        then?.invoke()
    }

    /** Rewrites the text with positions as seen in another screen rotation. Nothing moves on replay. */
    private fun showRotation(rotation: Int) {
        val parsed = parse() ?: return
        val pos = editor.selectionStart
        editor.setText(MacroText.format(parsed.gestures, parsed.endUs, rotation, parsed.loopFromUs))
        editor.setSelection(pos.coerceIn(0, editor.text.length))
    }

    private fun showError(e: MacroTextException) {
        val text = editor.text.toString()
        if (e.line > 0) {
            var start = 0
            repeat(e.line - 1) { start = text.indexOf('\n', start).let { if (it < 0) text.length else it + 1 } }
            val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
            editor.requestFocus()
            editor.setSelection(start.coerceAtMost(text.length), end)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(if (e.line > 0) "Problem on line ${e.line}" else "Can't save")
            .setMessage(e.message)
            .setPositiveButton("OK", null)
            .show()
    }

    // ---- Line helpers ----

    private fun currentLineBounds(): Pair<Int, Int> {
        val text = editor.text.toString()
        val pos = editor.selectionStart.coerceIn(0, text.length)
        val start = text.lastIndexOf('\n', pos - 1) + 1
        val end = text.indexOf('\n', pos).let { if (it < 0) text.length else it }
        return start to end
    }

    /** Copies the line under the cursor right below it, and puts the cursor on its time. */
    private fun duplicateLine() {
        val (start, end) = currentLineBounds()
        val line = editor.text.substring(start, end)
        if (line.isBlank()) return
        editor.text.insert(end, "\n" + line)
        editor.setSelection(end + 1)
        editor.requestFocus()
    }

    /** Adds a gesture half a second after the gesture under the cursor. */
    private fun insertAfterLine(gesture: String) {
        val (start, end) = currentLineBounds()
        val line = editor.text.substring(start, end).trim()
        val time = line.split(Regex("\\s+")).firstOrNull()?.toDoubleOrNull()?.plus(0.5) ?: 0.0
        val newLine = String.format(Locale.ROOT, "%.3f %s", time, gesture)
        val atEnd = end >= editor.text.length && line.isEmpty()
        editor.text.insert(end, if (atEnd) newLine else "\n" + newLine)
        val lineStart = if (atEnd) end else end + 1
        editor.setSelection(lineStart)
        editor.requestFocus()
    }

    private fun confirmLeave() {
        if (!isDirty()) {
            finish()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Save changes?")
            .setPositiveButton("Save") { _, _ -> save(asCopy = false) { finish() } }
            .setNegativeButton("Discard") { _, _ -> finish() }
            .setNeutralButton("Cancel", null)
            .show()
    }

    private fun barButton(label: String, onClick: () -> Unit) =
        MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = label
            isAllCaps = false
            setOnClickListener { onClick() }
        }

    private fun weight() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
