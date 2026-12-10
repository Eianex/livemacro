package com.eianex.livemacro

import android.content.Context
import android.content.SharedPreferences
import com.eianex.livemacro.shared.ArchiveEntry
import com.eianex.livemacro.shared.Macro
import com.eianex.livemacro.shared.MacroArchive
import com.eianex.livemacro.shared.MacroDoc
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet

/** What the lists show about a macro, without loading it. */
class MacroInfo(
    val id: String,
    var name: String,
    val created: Long,
    var durationMs: Long,
    var gestures: Int,
    /** Screen rotation while recording; editors show positions as seen in it. */
    var rotation: Int,
)

/**
 * Saved macros. Each macro is one self-contained `<id>.livemacro` file, exactly the format
 * used for export and import. `index.json` only caches names and durations for the lists and
 * is rebuilt from the files if needed.
 */
object MacroStore {
    private lateinit var dir: File
    private lateinit var index: File
    private val items = ArrayList<MacroInfo>()

    /** Called on the main thread after any change. */
    val listeners = CopyOnWriteArraySet<() -> Unit>()

    fun init(context: Context) {
        dir = File(context.filesDir, "macros").apply { mkdirs() }
        index = File(dir, "index.json")
        load()
    }

    @Synchronized
    fun all(): List<MacroInfo> = items.sortedByDescending { it.created }

    @Synchronized
    fun get(id: String?): MacroInfo? = items.firstOrNull { it.id == id }

    fun file(id: String) = File(dir, "$id.livemacro")

    /** The macro the bubble plays: the chosen one, or else the newest. */
    fun selected(): MacroInfo? = get(Prefs.selectedId) ?: all().firstOrNull()

    fun select(id: String) {
        Prefs.selectedId = id
        changed()
    }

    // ---- Reading and writing ----

    fun readDoc(id: String): MacroDoc {
        val entry = file(id).inputStream().use { MacroArchive.read(it) }.firstOrNull()
            ?: throw IllegalStateException("The macro file is empty")
        return MacroDoc.fromEntry(entry)
    }

    /** Overwrites a macro with an edited version. */
    fun saveDoc(id: String, doc: MacroDoc) {
        writeFile(id, doc)
        synchronized(this) {
            get(id)?.let {
                it.name = doc.name
                it.durationMs = doc.durationUs / 1000
                it.gestures = doc.gestures.size
                it.rotation = doc.rotation
            }
            saveIndex()
        }
        changed()
    }

    /** Adds a macro under a new id; the name is made unique. */
    fun addDoc(doc: MacroDoc): MacroInfo {
        val info: MacroInfo
        synchronized(this) {
            val named = doc.with(name = uniqueName(doc.name.ifBlank { nextName() }))
            val id = UUID.randomUUID().toString()
            writeFile(id, named)
            info = MacroInfo(id, named.name, named.created, named.durationUs / 1000, named.gestures.size, named.rotation)
            items.add(info)
            saveIndex()
        }
        changed()
        return info
    }

    fun addRecording(macro: Macro, rotation: Int, thumbnail: ByteArray?): MacroInfo {
        val name = synchronized(this) { nextName() }
        return addDoc(MacroDoc.fromMacro(name, System.currentTimeMillis(), rotation, macro, thumbnail))
    }

    /** A name nobody uses yet, based on [base]. */
    fun freeName(base: String): String = synchronized(this) { uniqueName(base) }

    fun rename(id: String, name: String) = saveDoc(id, readDoc(id).with(name = name))

    fun duplicate(id: String): MacroInfo {
        val doc = readDoc(id)
        return addDoc(doc.with(name = "${doc.name} copy", created = System.currentTimeMillis()))
    }

    fun delete(id: String) {
        synchronized(this) {
            items.removeAll { it.id == id }
            file(id).delete()
            saveIndex()
            if (Prefs.selectedId == id) Prefs.selectedId = all().firstOrNull()?.id
        }
        changed()
    }

    // ---- Export / import ----

    fun exportEntries(ids: List<String>): List<ArchiveEntry> = ids.mapNotNull { id ->
        if (get(id) == null) null else file(id).inputStream().use { MacroArchive.read(it) }.firstOrNull()
    }

    /** Adds every macro from a .livemacro file. Returns the imported macros. */
    fun import(entries: List<ArchiveEntry>): List<MacroInfo> {
        val docs = entries.map { MacroDoc.fromEntry(it) } // Validates everything before saving anything.
        return docs.map { addDoc(it) }
    }

    // ---- Internals ----

    private fun writeFile(id: String, doc: MacroDoc) {
        val tmp = File(dir, "$id.tmp")
        tmp.outputStream().use { MacroArchive.write(it, listOf(doc.toEntry())) }
        val target = file(id)
        if (!tmp.renameTo(target)) {
            target.delete()
            tmp.renameTo(target)
        }
    }

    private fun nextName(): String {
        val used = items.mapNotNull { Regex("^Macro (\\d+)$").find(it.name)?.groupValues?.get(1)?.toIntOrNull() }
        return "Macro ${(used.maxOrNull() ?: 0) + 1}"
    }

    private fun uniqueName(base: String): String {
        val names = items.map { it.name }.toSet()
        if (base !in names) return base
        var n = 2
        while ("$base ($n)" in names) n++
        return "$base ($n)"
    }

    private fun changed() = Backend.ui { listeners.forEach { it() } }

    private fun load() {
        items.clear()
        val known = HashSet<String>()
        var repaired = false
        if (index.exists()) {
            try {
                val arr = JSONArray(index.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val id = o.getString("id")
                    val info = MacroInfo(
                        id, o.getString("name"), o.getLong("created"), o.getLong("durationMs"), o.getInt("gestures"),
                        o.getInt("rotation"),
                    )
                    if (!file(id).exists()) {
                        repaired = true
                        continue
                    }
                    items.add(info)
                    known.add(id)
                }
            } catch (_: Exception) {
            }
        }
        // Files the index doesn't know about (for example after a crash) are picked up again.
        dir.listFiles { f -> f.name.endsWith(".livemacro") }?.forEach { f ->
            val id = f.name.removeSuffix(".livemacro")
            if (id in known) return@forEach
            try {
                val doc = readDoc(id)
                items.add(MacroInfo(id, doc.name, doc.created, doc.durationUs / 1000, doc.gestures.size, doc.rotation))
                repaired = true
            } catch (_: Exception) {
            }
        }
        if (repaired) saveIndex()
    }

    private fun saveIndex() {
        val arr = JSONArray()
        for (m in items) {
            arr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("name", m.name)
                    .put("created", m.created)
                    .put("durationMs", m.durationMs)
                    .put("gestures", m.gestures)
                    .put("rotation", m.rotation)
            )
        }
        val tmp = File(dir, "index.json.tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(index)) {
            index.delete()
            tmp.renameTo(index)
        }
    }
}

object Prefs {
    private lateinit var sp: SharedPreferences

    fun init(context: Context) {
        sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    }

    var selectedId: String?
        get() = sp.getString("selected", null)
        set(v) = sp.edit().putString("selected", v).apply()

    /** How playback repeats: 1 = once, N > 1 = N times, 0 = loop until stopped. */
    var repeat: Int
        get() = sp.getInt("repeat", if (sp.getBoolean("loop", false)) 0 else 1)
        set(v) = sp.edit().putInt("repeat", v.coerceAtLeast(0)).apply()

    /** The count used when "N×" is chosen (kept while switching to Once or Loop). */
    var repeatCount: Int
        get() = sp.getInt("repeatCount", 3)
        set(v) = sp.edit().putInt("repeatCount", v.coerceIn(2, 9999)).apply()

    var loop: Boolean
        get() = repeat == 0
        set(v) { repeat = if (v) 0 else 1 }

    var speed: Float
        get() = sp.getFloat("speed", 1f)
        set(v) = sp.edit().putFloat("speed", v).apply()

    /** Turn the screen off automatically while a macro plays (and back on when it ends). */
    var screenOffWhilePlaying: Boolean
        get() = sp.getBoolean("screenOffWhilePlaying", false)
        set(v) = sp.edit().putBoolean("screenOffWhilePlaying", v).apply()

    var bubbleX: Int
        get() = sp.getInt("bubbleX", -1)
        set(v) = sp.edit().putInt("bubbleX", v).apply()

    var bubbleY: Int
        get() = sp.getInt("bubbleY", -1)
        set(v) = sp.edit().putInt("bubbleY", v).apply()
}

fun formatDuration(ms: Long): String {
    val totalSec = (ms + 500) / 1000
    return "%d:%02d".format(totalSec / 60, totalSec % 60)
}

fun describe(m: MacroInfo): String {
    val g = if (m.gestures == 1) "1 gesture" else "${m.gestures} gestures"
    return "${formatDuration(m.durationMs)} · $g"
}
