package com.eianex.livemacro.server

import java.util.concurrent.TimeUnit

/** The kernel touchscreen node and the raw coordinate range it reports. */
class TouchDevice(
    val path: String,
    val name: String,
    val minX: Int,
    val maxX: Int,
    val minY: Int,
    val maxY: Int,
) {
    // Same mapping Android's InputReader uses: raw value -> fraction of the panel.
    fun normX(raw: Int): Float = ((raw - minX + 0.5f) / (maxX - minX + 1)).coerceIn(0f, 1f)
    fun normY(raw: Int): Float = ((raw - minY + 0.5f) / (maxY - minY + 1)).coerceIn(0f, 1f)

    companion object {
        private val ADD = Regex("add device \\d+:\\s*(\\S+)")
        private val NAME = Regex("name:\\s*\"(.*)\"")
        private val RANGE = Regex("min (-?\\d+), max (-?\\d+)")
        private val WORD_BREAK = Regex("[^A-Z0-9_]+")

        private class Candidate(val path: String) {
            var name = ""
            var x: IntArray? = null
            var y: IntArray? = null
            var direct = false

            fun score(): Int {
                val n = name.lowercase()
                var s = 0
                if (direct) s += 4
                if ("touchscreen" in n) s += 2
                if ("touch" in n) s += 1
                if ("pen" in n || "stylus" in n || "wacom" in n || "virtual" in n || "pad" in n) s -= 10
                return s
            }
        }

        /** What `getevent -pl` (available to the shell user) says about every input device. */
        private fun describeDevices(): String {
            val proc = ProcessBuilder("getevent", "-pl").redirectErrorStream(true).start()
            return try {
                proc.inputStream.bufferedReader().readText()
            } finally {
                if (!proc.waitFor(5, TimeUnit.SECONDS)) proc.destroy()
            }
        }

        /** Paths of the input devices that have the given key, like "KEY_VOLUMEUP". */
        fun withKey(key: String): List<String> = withKey(describeDevices(), key)

        /** Same, from `getevent -pl` output. */
        fun withKey(description: String, key: String): List<String> {
            val out = ArrayList<String>()
            var path: String? = null
            for (line in description.lineSequence()) {
                val add = ADD.find(line)
                if (add != null) {
                    path = add.groupValues[1]
                    continue
                }
                val p = path ?: continue
                if (p !in out && line.split(WORD_BREAK).contains(key)) out.add(p)
            }
            return out
        }

        /** Which device is the touchscreen, and its coordinate range. */
        fun find(): TouchDevice {
            val text = describeDevices()

            val all = ArrayList<Candidate>()
            var cur: Candidate? = null
            for (line in text.lineSequence()) {
                val add = ADD.find(line)
                if (add != null) {
                    cur = Candidate(add.groupValues[1]).also { all.add(it) }
                    continue
                }
                val c = cur ?: continue
                NAME.find(line)?.let { c.name = it.groupValues[1] }
                if ("INPUT_PROP_DIRECT" in line) c.direct = true
                val range = RANGE.find(line) ?: continue
                val r = intArrayOf(range.groupValues[1].toInt(), range.groupValues[2].toInt())
                if ("ABS_MT_POSITION_X" in line) c.x = r
                if ("ABS_MT_POSITION_Y" in line) c.y = r
            }

            val best = all.filter { it.x != null && it.y != null }.maxByOrNull { it.score() }
                ?: throw IllegalStateException(
                    if (all.isEmpty()) "getevent found no input devices" else "No multi-touch screen found"
                )
            val x = best.x!!
            val y = best.y!!
            return TouchDevice(best.path, best.name, x[0], x[1], y[0], y[1])
        }
    }
}
