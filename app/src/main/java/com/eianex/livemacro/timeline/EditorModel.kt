package com.eianex.livemacro.timeline

import com.eianex.livemacro.shared.Gesture
import com.eianex.livemacro.shared.MacroDoc

/**
 * Everything the timeline editor is working on: the macro, the selected gesture, the playhead,
 * and undo/redo history. Gestures are immutable, so every change produces a new document and
 * history is just a list of earlier documents.
 */
class EditorModel(initial: MacroDoc) {
    var doc: MacroDoc = initial
        private set
    var selected: Gesture? = null
        private set
    var playheadUs: Long = 0
        private set
    var dirty = false
        private set

    private val undoStack = ArrayDeque<MacroDoc>()
    private val redoStack = ArrayDeque<MacroDoc>()
    private var liveChange = false

    /** Called after any change, with whether the document itself changed. */
    var onChange: ((docChanged: Boolean) -> Unit)? = null

    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    // ---- Selection and playhead ----

    fun select(g: Gesture?) {
        selected = g?.takeIf { it in doc.gestures }
        onChange?.invoke(false)
    }

    fun seek(us: Long) {
        playheadUs = us.coerceIn(0L, maxPlayhead())
        onChange?.invoke(false)
    }

    fun maxPlayhead(): Long = maxOf(doc.durationUs, 1_000_000L)

    /** Gestures touching the screen at the playhead. */
    fun activeAt(us: Long = playheadUs): List<Gesture> = doc.gestures.filter { us >= it.startUs && us < it.endUs }

    // ---- Edits ----

    /** One undoable change. [selectAfter] picks the gesture to select in the new document. */
    fun edit(newDoc: MacroDoc, selectAfter: Gesture? = selected) {
        if (!liveChange) pushUndo()
        apply(newDoc, selectAfter)
    }

    /** Starts a continuous change (a drag): history records only the state before it. */
    fun beginLive() {
        pushUndo()
        liveChange = true
    }

    fun endLive() {
        liveChange = false
    }

    fun replaceGesture(old: Gesture, new: Gesture) {
        val list = doc.gestures.map { if (it === old) new else it }
        edit(doc.with(gestures = list), new)
    }

    fun addGestures(added: List<Gesture>, select: Gesture? = added.firstOrNull()) {
        edit(doc.with(gestures = doc.gestures + added), select)
    }

    fun deleteGesture(g: Gesture) {
        edit(doc.with(gestures = doc.gestures.filter { it !== g }), null)
    }

    fun setEnd(us: Long) {
        edit(doc.with(endUs = maxOf(0L, us)))
    }

    /** -1 removes the loop-forever point. */
    fun setLoopFrom(us: Long) {
        edit(doc.with(loopFromUs = if (us < 0) -1L else us))
    }

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(doc)
        apply(prev, selected)
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(doc)
        apply(next, selected)
    }

    /**
     * After [saved] was written. Edits made while saving stay (and stay unsaved); [newName]
     * renames the document being edited, for "save as new".
     */
    fun markSaved(saved: MacroDoc = doc, newName: String? = null) {
        if (doc === saved) dirty = false
        if (newName != null) {
            val wasDirty = dirty
            val sel = selected
            doc = doc.with(name = newName)
            selected = sel?.takeIf { it in doc.gestures }
            dirty = wasDirty
        }
        onChange?.invoke(true)
    }

    fun reset(newDoc: MacroDoc) {
        undoStack.clear()
        redoStack.clear()
        doc = newDoc
        selected = null
        dirty = false
        playheadUs = playheadUs.coerceIn(0L, maxPlayhead())
        onChange?.invoke(true)
    }

    private fun pushUndo() {
        undoStack.addLast(doc)
        while (undoStack.size > 200) undoStack.removeFirst()
        redoStack.clear()
    }

    private fun apply(newDoc: MacroDoc, selectAfter: Gesture?) {
        doc = newDoc
        selected = selectAfter?.takeIf { it in newDoc.gestures }
        dirty = true
        playheadUs = playheadUs.coerceIn(0L, maxPlayhead())
        onChange?.invoke(true)
    }
}
