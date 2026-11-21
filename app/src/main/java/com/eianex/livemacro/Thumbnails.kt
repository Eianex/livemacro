package com.eianex.livemacro

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import java.io.ByteArrayOutputStream
import java.io.File

/** Screenshots stored with macros, so the editor can show the game behind the touches. */
object Thumbnails {
    private const val MAX_SIDE = 960

    /** Takes a screenshot through Shizuku and returns it as a small JPEG, or null if it fails. */
    fun capture(svc: IInputService, cacheDir: File): ByteArray? {
        val png = File(cacheDir, "screen.png")
        return try {
            ParcelFileDescriptor.open(
                png,
                ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE,
            ).use { svc.captureScreen(it) }
            shrink(png)
        } catch (_: Exception) {
            null
        } finally {
            png.delete()
        }
    }

    private fun shrink(png: File): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(png.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val bmp = BitmapFactory.decodeFile(png.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
        bmp.recycle()
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray?): Bitmap? =
        bytes?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
}
