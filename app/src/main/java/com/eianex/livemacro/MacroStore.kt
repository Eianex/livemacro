package com.eianex.livemacro

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet

class MacroInfo(
    val id: String,
    var name: String,
    val created: Long,
    val durationMs: Long,
    val gestures: Int,
)

/** Saved macros: one binary file each, plus a small JSON index with names. */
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

    fun newId(): String = UUID.randomUUID().toString()

    fun file(id: String) = File(dir, "$id.lmc")

    fun add(id: String, durationMs: Long, gestures: Int): MacroInfo {
        val info: MacroInfo
        synchronized(this) {
            info = MacroInfo(id, nextName(), System.currentTimeMillis(), durationMs, gestures)
            items.add(info)
            save()
        }
        changed()
        return info
    }

    fun rename(id: String, name: String) {
        synchronized(this) {
            get(id)?.name = name
            save()
        }
        changed()
    }

    fun delete(id: String) {
        synchronized(this) {
            items.removeAll { it.id == id }
            file(id).delete()
            save()
            if (Prefs.selectedId == id) Prefs.selectedId = all().firstOrNull()?.id
        }
        changed()
    }

    /** The macro the bubble plays: the chosen one, or else the newest. */
    fun selected(): MacroInfo? = get(Prefs.selectedId) ?: all().firstOrNull()

    fun select(id: String) {
        Prefs.selectedId = id
        changed()
    }

    private fun nextName(): String {
        val used = items.mapNotNull { Regex("^Macro (\\d+)$").find(it.name)?.groupValues?.get(1)?.toIntOrNull() }
        return "Macro ${(used.maxOrNull() ?: 0) + 1}"
    }

    private fun changed() = Backend.ui { listeners.forEach { it() } }

    private fun load() {
        items.clear()
        if (!index.exists()) return
        try {
            val arr = JSONArray(index.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getString("id")
                if (!file(id).exists()) continue
                items.add(
                    MacroInfo(id, o.getString("name"), o.getLong("created"), o.getLong("durationMs"), o.getInt("gestures"))
                )
            }
        } catch (_: Exception) {
        }
    }

    private fun save() {
        val arr = JSONArray()
        for (m in items) {
            arr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("name", m.name)
                    .put("created", m.created)
                    .put("durationMs", m.durationMs)
                    .put("gestures", m.gestures)
            )
        }
        val tmp = File(dir, "index.json.tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(index)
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

    var loop: Boolean
        get() = sp.getBoolean("loop", false)
        set(v) = sp.edit().putBoolean("loop", v).apply()

    var speed: Float
        get() = sp.getFloat("speed", 1f)
        set(v) = sp.edit().putFloat("speed", v).apply()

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
