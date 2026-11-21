package com.eianex.livemacro.shared

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** One macro inside a .livemacro file: its name and settings plus the macro body (and screenshot). */
class ArchiveEntry(
    val name: String,
    val created: Long,
    val rotation: Int,
    val data: ByteArray,
    val thumbnail: ByteArray? = null,
)

/**
 * The .livemacro file. The app stores every macro as one of these internally, and the same
 * file is what export, share and import use. A file holds one macro or many (a backup).
 *
 * Layout: "LMX1", version, count, then per macro: name, created, rotation, body, screenshot.
 */
object MacroArchive {
    const val MAGIC = 0x4C4D5831 // "LMX1"
    private const val VERSION = 1
    private const val MAX_BYTES = 64 * 1024 * 1024

    fun write(out: OutputStream, entries: List<ArchiveEntry>) {
        val d = DataOutputStream(BufferedOutputStream(out))
        d.writeInt(MAGIC)
        d.writeInt(VERSION)
        d.writeInt(entries.size)
        for (e in entries) {
            d.writeUTF(e.name)
            d.writeLong(e.created)
            d.writeInt(e.rotation)
            d.writeInt(e.data.size)
            d.write(e.data)
            val thumb = e.thumbnail
            d.writeInt(thumb?.size ?: 0)
            if (thumb != null) d.write(thumb)
        }
        d.flush()
    }

    fun read(input: InputStream): List<ArchiveEntry> {
        val d = DataInputStream(BufferedInputStream(input))
        val magic = try {
            d.readInt()
        } catch (_: IOException) {
            throw IOException("This is not a LiveMacro file")
        }
        if (magic != MAGIC) throw IOException("This is not a LiveMacro file")
        return readAfterMagic(d)
    }

    internal fun readAfterMagic(d: DataInputStream): List<ArchiveEntry> {
        val version = d.readInt()
        if (version != VERSION) throw IOException("This file is from a newer LiveMacro (format $version). Update the app.")
        val count = d.readInt()
        if (count !in 0..10_000) throw IOException("The file is damaged")
        return List(count) {
            val name = d.readUTF()
            val created = d.readLong()
            val rotation = d.readInt()
            if (rotation !in 0..3) throw IOException("The file is damaged")
            val data = readBlock(d)
            val thumb = readBlock(d).takeIf { it.isNotEmpty() }
            ArchiveEntry(name, created, rotation, data, thumb)
        }
    }

    private fun readBlock(d: DataInputStream): ByteArray {
        val size = d.readInt()
        if (size !in 0..MAX_BYTES) throw IOException("The file is damaged")
        return ByteArray(size).also { d.readFully(it) }
    }
}
