package com.eianex.livemacro

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.Choreographer
import android.view.MenuItem
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.eianex.livemacro.shared.Geometry
import com.eianex.livemacro.shared.Gesture
import com.eianex.livemacro.shared.MacroDoc
import com.eianex.livemacro.shared.TooManyFingersException
import com.eianex.livemacro.timeline.EditorModel
import com.eianex.livemacro.timeline.PhonePreviewView
import com.eianex.livemacro.timeline.TimelineView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.Locale
import kotlin.concurrent.thread

/**
 * The timeline editor. Top: a miniature of the phone showing where fingers touch at the
 * playhead. Middle: transport controls. Bottom: the timeline with one block per gesture,
 * and the actions for the selected gesture (or for adding new ones).
 */
class TimelineActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_ID = "id"
        private const val NUDGE_US = 100_000L
    }

    private lateinit var info: MacroInfo
    private var model: EditorModel? = null

    private lateinit var toolbar: MaterialToolbar
    private lateinit var preview: PhonePreviewView
    private lateinit var timeline: TimelineView
    private lateinit var timeLabel: TextView
    private lateinit var playPause: MaterialButton
    private lateinit var selectionInfo: TextView
    private lateinit var actionsNone: View
    private lateinit var actionsSelected: View

    private var undoItem: MenuItem? = null
    private var redoItem: MenuItem? = null

    /** The gesture as it was when an on-screen drag started; moves are applied to it. */
    private var dragOrigin: Gesture? = null

    private var playing = false
    private var playFromUs = 0L
    private var playStartNs = 0L
    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            val m = model ?: return
            if (!playing) return
            val us = playFromUs + (System.nanoTime() - playStartNs) / 1000
            if (us >= m.doc.durationUs) {
                m.seek(m.doc.durationUs)
                stopPreview()
                return
            }
            m.seek(us)
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private val textEditor = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        // The text editor saved changes: show them.
        if (it.resultCode == RESULT_OK) reload()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        info = MacroStore.get(intent.getStringExtra(EXTRA_ID)) ?: run {
            finish()
            return
        }
        setContentView(R.layout.activity_timeline)
        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }

        toolbar = findViewById(R.id.toolbar)
        preview = findViewById(R.id.preview)
        timeline = findViewById(R.id.timeline)
        timeLabel = findViewById(R.id.timeLabel)
        playPause = findViewById(R.id.playPause)
        selectionInfo = findViewById(R.id.selectionInfo)
        actionsNone = findViewById(R.id.actionsNone)
        actionsSelected = findViewById(R.id.actionsSelected)

        setUpToolbar()
        setUpButtons()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = confirmLeave()
        })

        selectionInfo.text = "Loading…"
        val id = info.id
        thread {
            val doc = runCatching { MacroStore.readDoc(id) }
            runOnUiThread {
                doc.onSuccess { bind(it) }.onFailure {
                    toast("Couldn't open the macro: ${it.message}")
                    finish()
                }
            }
        }
    }

    override fun onPause() {
        stopPreview()
        super.onPause()
    }

    // ---- Setup ----

    private fun setUpToolbar() {
        toolbar.title = info.name
        toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        val tint = ColorStateList.valueOf(0xE6FFFFFF.toInt())
        undoItem = toolbar.menu.add(0, 1, 0, "Undo").setIcon(R.drawable.ic_undo).apply {
            setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            iconTintList = tint
        }
        redoItem = toolbar.menu.add(0, 2, 1, "Redo").setIcon(R.drawable.ic_redo).apply {
            setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            iconTintList = tint
        }
        toolbar.menu.add(0, 3, 2, "Save").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        toolbar.menu.add(0, 4, 3, "Save as new macro")
        toolbar.menu.add(0, 5, 4, "Edit as text")
        toolbar.menu.add(0, 6, 5, "Zoom to fit")
        toolbar.menu.add(0, 7, 6, "Split here into two macros")
        toolbar.menu.add(0, 8, 7, "Loop forever from here")
        toolbar.menu.add(0, 9, 8, "Remove loop-forever point")
        toolbar.overflowIcon?.setTint(0xE6FFFFFF.toInt())
        toolbar.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> model?.undo()
                2 -> model?.redo()
                3 -> save()
                4 -> saveAsNew()
                5 -> openTextEditor()
                6 -> timeline.fitAll()
                7 -> model?.let { m -> MacroTools.split(this, m.doc, m.playheadUs) }
                8 -> model?.let { m ->
                    m.setLoopFrom(m.playheadUs)
                    toast("Plays everything once, then repeats from ${clock(m.playheadUs)} until stopped")
                }
                9 -> model?.let { m ->
                    m.setLoopFrom(-1)
                    toast("The whole macro repeats again")
                }
            }
            true
        }
    }

    private fun setUpButtons() {
        findViewById<MaterialButton>(R.id.toStart).setOnClickListener {
            stopPreview()
            model?.seek(0)
        }
        findViewById<MaterialButton>(R.id.prevGesture).setOnClickListener { jumpGesture(-1) }
        findViewById<MaterialButton>(R.id.nextGesture).setOnClickListener { jumpGesture(1) }
        playPause.setOnClickListener { if (playing) stopPreview() else startPreview() }

        findViewById<MaterialButton>(R.id.addTap).setOnClickListener { addTap(0.5f, 0.5f) }
        findViewById<MaterialButton>(R.id.addSwipe).setOnClickListener { addSwipe() }
        findViewById<MaterialButton>(R.id.insertMacro).setOnClickListener { pickMacroToInsert() }
        findViewById<MaterialButton>(R.id.endHere).setOnClickListener {
            val m = model ?: return@setOnClickListener
            m.setEnd(m.playheadUs)
            toast("Loops now start over at ${clock(m.playheadUs)}")
        }

        findViewById<MaterialButton>(R.id.earlier).setOnClickListener { nudge(-NUDGE_US) }
        findViewById<MaterialButton>(R.id.later).setOnClickListener { nudge(NUDGE_US) }
        findViewById<MaterialButton>(R.id.toPlayhead).setOnClickListener {
            val m = model ?: return@setOnClickListener
            val g = m.selected ?: return@setOnClickListener
            m.replaceGesture(g, g.startingAt(m.playheadUs))
        }
        findViewById<MaterialButton>(R.id.copyHere).setOnClickListener { copyAtPlayhead() }
        findViewById<MaterialButton>(R.id.deleteGesture).setOnClickListener {
            val m = model ?: return@setOnClickListener
            m.selected?.let { m.deleteGesture(it) }
        }
    }

    private fun bind(doc: MacroDoc) {
        val m = EditorModel(doc)
        model = m
        preview.model = m
        timeline.model = m
        preview.background = Thumbnails.decode(doc.thumbnail)
        preview.screenAspect = screenAspect(doc.rotation)
        m.onChange = { refresh() }

        preview.onTapGesture = { g -> m.select(g) }
        preview.onDragStart = { g ->
            stopPreview()
            m.select(g)
            dragOrigin = g
            m.beginLive()
        }
        preview.onDrag = { dxs, dys ->
            val origin = dragOrigin
            val current = m.selected
            if (origin != null && current != null) {
                val d = screenDeltaToNatural(dxs, dys, m.doc.rotation)
                m.replaceGesture(current, origin.movedBy(d[0], d[1]))
            }
        }
        preview.onDragEnd = {
            m.endLive()
            dragOrigin = null
        }
        preview.onLongPressEmpty = { xs, ys ->
            val n = FloatArray(2)
            Geometry.toNatural(xs, ys, m.doc.rotation, 1, 1, n)
            addTap(n[0], n[1], natural = true)
        }

        timeline.onScrub = { us -> m.seek(us) }
        timeline.onUserScroll = { stopPreview() }
        timeline.onSelect = { g ->
            m.select(g)
            // Show the selected gesture on the phone right away.
            if (g != null && (m.playheadUs < g.startUs || m.playheadUs >= g.endUs)) m.seek(g.startUs)
        }
        timeline.onMoveStart = {
            stopPreview()
            m.beginLive()
        }
        timeline.onMove = { start ->
            m.selected?.let { m.replaceGesture(it, it.startingAt(start)) }
        }
        timeline.onMoveEnd = { m.endLive() }
        timeline.onEndDragStart = {
            stopPreview()
            m.beginLive()
        }
        timeline.onEndDrag = { us -> m.setEnd(us) }
        timeline.onEndDragEnd = { m.endLive() }

        timeline.fitAll()
        refresh()
    }

    // ---- Rendering ----

    private fun refresh() {
        val m = model ?: return
        preview.invalidate()
        timeline.invalidate()
        timeLabel.text = "${clock(m.playheadUs)} / ${clock(m.doc.durationUs)}"
        toolbar.subtitle = if (m.dirty) "Timeline · unsaved changes" else "Timeline"
        undoItem?.isEnabled = m.canUndo
        undoItem?.icon?.alpha = if (m.canUndo) 255 else 80
        redoItem?.isEnabled = m.canRedo
        redoItem?.icon?.alpha = if (m.canRedo) 255 else 80

        val g = m.selected
        actionsSelected.visibility = if (g != null) View.VISIBLE else View.GONE
        actionsNone.visibility = if (g == null) View.VISIBLE else View.GONE
        selectionInfo.text = if (g == null) {
            val n = m.doc.gestures.size
            val count = if (n == 1) "1 gesture" else "$n gestures"
            "$count · tap a block or a touch to select it · long-press the phone to add a tap"
        } else {
            describeGesture(g, m.doc.rotation)
        }
    }

    private fun describeGesture(g: Gesture, rotation: Int): String {
        val p = FloatArray(2)
        Geometry.toScreen(g.firstX, g.firstY, rotation, 1, 1, p)
        val where = String.format(Locale.ROOT, "%.1f %%, %.1f %%", p[0] * 100, p[1] * 100)
        val kind = when (g.kind) {
            Gesture.Kind.TAP -> "Tap"
            Gesture.Kind.DRAG -> "Drag"
            Gesture.Kind.MULTI -> "${g.fingers}-finger gesture"
        }
        val length = String.format(Locale.ROOT, "%.2f s", g.durationUs / 1e6)
        return "$kind at $where · starts ${clock(g.startUs)} · lasts $length · drag it on the phone or in the timeline"
    }

    private fun clock(us: Long): String {
        val cs = us / 10_000
        return String.format(Locale.ROOT, "%d:%02d.%02d", cs / 6000, cs / 100 % 60, cs % 100)
    }

    // ---- Preview playback ----

    private fun startPreview() {
        val m = model ?: return
        if (m.playheadUs >= m.doc.durationUs) m.seek(0)
        timeline.stopFling()
        playing = true
        playFromUs = m.playheadUs
        playStartNs = System.nanoTime()
        playPause.setIconResource(R.drawable.ic_pause)
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopPreview() {
        if (!playing) return
        playing = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        playPause.setIconResource(R.drawable.ic_play)
    }

    private fun jumpGesture(direction: Int) {
        val m = model ?: return
        stopPreview()
        val t = m.playheadUs
        val target = if (direction > 0) {
            m.doc.gestures.firstOrNull { it.startUs > t }
        } else {
            m.doc.gestures.lastOrNull { it.startUs < t }
        } ?: return
        m.seek(target.startUs)
        m.select(target)
    }

    // ---- Edits ----

    private fun addTap(x: Float, y: Float, natural: Boolean = false) {
        val m = model ?: return
        stopPreview()
        val n = FloatArray(2)
        if (natural) {
            n[0] = x
            n[1] = y
        } else {
            Geometry.toNatural(x, y, m.doc.rotation, 1, 1, n)
        }
        m.addGestures(listOf(Gesture.tap(m.playheadUs, n[0], n[1])))
        toast("Tap added. Drag it on the phone to place it.")
    }

    private fun addSwipe() {
        val m = model ?: return
        stopPreview()
        val a = FloatArray(2)
        val b = FloatArray(2)
        Geometry.toNatural(0.3f, 0.5f, m.doc.rotation, 1, 1, a)
        Geometry.toNatural(0.7f, 0.5f, m.doc.rotation, 1, 1, b)
        m.addGestures(listOf(Gesture.swipe(m.playheadUs, a[0], a[1], b[0], b[1], 300_000L)))
        toast("Swipe added. Drag it on the phone to place it.")
    }

    private fun nudge(deltaUs: Long) {
        val m = model ?: return
        val g = m.selected ?: return
        val moved = g.startingAt(g.startUs + deltaUs)
        m.replaceGesture(g, moved)
        if (m.playheadUs < moved.startUs || m.playheadUs >= moved.endUs) m.seek(moved.startUs)
    }

    private fun copyAtPlayhead() {
        val m = model ?: return
        val g = m.selected ?: return
        val t = m.playheadUs
        // On top of itself a copy would be invisible: put it right after the original instead.
        val start = if (t >= g.startUs && t < g.endUs) g.endUs + 200_000L else t
        val copy = g.startingAt(start)
        m.addGestures(listOf(copy), copy)
        m.seek(copy.startUs)
        toast("Copied to ${clock(copy.startUs)}")
    }

    private fun pickMacroToInsert() {
        val m = model ?: return
        val others = MacroStore.all().filter { it.id != info.id }
        if (others.isEmpty()) {
            toast("There's no other macro to insert")
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Insert at ${clock(m.playheadUs)}")
            .setItems(others.map { "${it.name}  ·  ${describe(it)}" }.toTypedArray()) { _, which ->
                val other = others[which]
                val at = m.playheadUs
                thread {
                    val doc = runCatching { MacroStore.readDoc(other.id) }
                    runOnUiThread {
                        doc.onSuccess { d ->
                            if (d.gestures.isEmpty()) return@onSuccess
                            val first = d.gestures.first().startUs
                            val shifted = d.gestures.map { it.startingAt(at + it.startUs - first) }
                            m.addGestures(shifted, shifted.first())
                            toast("Inserted ${other.name}: ${shifted.size} gestures")
                        }.onFailure { toast("Couldn't read ${other.name}: ${it.message}") }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- Saving ----

    /** Checks the macro can be played; selects the problem gesture if not. */
    private fun validate(doc: MacroDoc): Boolean {
        try {
            doc.toMacro()
            return true
        } catch (e: TooManyFingersException) {
            model?.select(doc.gestures.getOrNull(e.gestureIndex))
            MaterialAlertDialogBuilder(this)
                .setTitle("Can't save yet")
                .setMessage("Too many gestures overlap here (more than 16 fingers at once). Move or delete the selected one.")
                .setPositiveButton("OK", null)
                .show()
            return false
        }
    }

    private fun save(then: (() -> Unit)? = null) {
        val m = model ?: return
        val doc = m.doc
        if (!validate(doc)) return
        val id = info.id
        thread {
            val result = runCatching { MacroStore.saveDoc(id, doc) }
            runOnUiThread {
                result.onSuccess {
                    m.markSaved(doc)
                    setResult(RESULT_OK)
                    toast("Saved")
                    then?.invoke()
                }.onFailure { toast("Couldn't save: ${it.message}") }
            }
        }
    }

    private fun saveAsNew() {
        val m = model ?: return
        if (!validate(m.doc)) return
        val input = EditText(this).apply {
            setText("${info.name} (edited)")
            setSelectAllOnFocus(true)
            setSingleLine()
        }
        val box = FrameLayout(this).apply {
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Save as a new macro")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { "${info.name} (edited)" }
                val doc = m.doc.with(name = name, created = System.currentTimeMillis())
                thread {
                    val result = runCatching { MacroStore.addDoc(doc) }
                    runOnUiThread {
                        result.onSuccess { newInfo ->
                            // Keep editing the new macro; the original stays as it was.
                            info = newInfo
                            MacroStore.select(newInfo.id)
                            toolbar.title = newInfo.name
                            m.markSaved(doc, newInfo.name)
                            setResult(RESULT_OK)
                            toast("Saved as ${newInfo.name}")
                        }.onFailure { toast("Couldn't save: ${it.message}") }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openTextEditor() {
        val m = model ?: return
        val open = {
            textEditor.launch(Intent(this, EditorActivity::class.java).putExtra(EditorActivity.EXTRA_ID, info.id))
        }
        if (!m.dirty) {
            open()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Save changes first?")
            .setMessage("The text editor works on the saved macro.")
            .setPositiveButton("Save") { _, _ -> save { open() } }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun reload() {
        val m = model ?: return
        val id = info.id
        thread {
            val doc = runCatching { MacroStore.readDoc(id) }.getOrNull() ?: return@thread
            runOnUiThread {
                info = MacroStore.get(id) ?: info
                toolbar.title = info.name
                m.reset(doc)
                preview.background = Thumbnails.decode(doc.thumbnail)
            }
        }
    }

    private fun confirmLeave() {
        val m = model
        if (m == null || !m.dirty) {
            finish()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Save changes?")
            .setPositiveButton("Save") { _, _ -> save { finish() } }
            .setNegativeButton("Discard") { _, _ -> finish() }
            .setNeutralButton("Cancel", null)
            .show()
    }

    // ---- Helpers ----

    /** A drag on screen (fractions of the screen as shown) as a move in natural fractions. */
    private fun screenDeltaToNatural(dx: Float, dy: Float, rotation: Int): FloatArray {
        val a = FloatArray(2)
        val o = FloatArray(2)
        Geometry.toNatural(dx, dy, rotation, 1, 1, a)
        Geometry.toNatural(0f, 0f, rotation, 1, 1, o)
        return floatArrayOf(a[0] - o[0], a[1] - o[1])
    }

    /** Width / height of this phone's screen when turned as in [rotation]. */
    private fun screenAspect(rotation: Int): Float {
        val s = ScreenInfo.current(this)
        val short = minOf(s.width, s.height).toFloat()
        val long = maxOf(s.width, s.height).toFloat()
        return if (rotation % 2 == 1) long / short else short / long
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
