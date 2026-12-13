package com.eianex.livemacro.server

import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import com.eianex.livemacro.IInputService
import com.eianex.livemacro.IPlaybackListener
import com.eianex.livemacro.IScreenListener
import com.eianex.livemacro.ITouchListener
import com.eianex.livemacro.shared.Frame
import com.eianex.livemacro.shared.Gesture
import com.eianex.livemacro.shared.Gestures
import com.eianex.livemacro.shared.MacroFormat
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Shizuku user service: runs in its own process with shell (ADB) privileges, which is
 * what allows reading the touchscreen without blocking it and injecting touches back.
 */
class InputService : IInputService.Stub() {
    private val lock = Any()
    private var device: TouchDevice? = null
    private var recorder: Recorder? = null
    private var recordReader: EvdevReader? = null
    private var player: Player? = null
    private var monitor: EvdevReader? = null
    private val screenOff = ScreenOffController()

    @Volatile
    private var exclude: FloatArray? = null

    override fun destroy() {
        synchronized(lock) {
            recordReader?.stop()
            monitor?.stop()
            player?.stop()
        }
        // Never leave the panel dark when the service goes away.
        if (screenOff.isActive) screenOff.disable("service stopped")
        exitProcess(0)
    }

    override fun probe(): Bundle = guard {
        val b = Bundle()
        try {
            val dev = device()
            FileInputStream(dev.path).close() // Proves we may read it.
            b.putBoolean("ok", true)
            b.putString("name", dev.name)
            b.putString("path", dev.path)
            b.putString("rangeX", "${dev.minX}..${dev.maxX}")
            b.putString("rangeY", "${dev.minY}..${dev.maxY}")
        } catch (e: Exception) {
            b.putBoolean("ok", false)
            b.putString("error", e.message ?: e.toString())
        }
        b
    }

    override fun grantPermissions(packageName: String) = guard {
        run("appops", "set", packageName, "SYSTEM_ALERT_WINDOW", "allow")
        run("pm", "grant", packageName, "android.permission.POST_NOTIFICATIONS")
    }

    override fun setExcludeRect(left: Float, top: Float, right: Float, bottom: Float) {
        exclude = floatArrayOf(left, top, right, bottom)
    }

    override fun startRecording() = guard {
        synchronized(lock) {
            check(player == null) { "Stop playback first" }
            recordReader?.stop()
            val rec = Recorder { exclude }
            val reader = EvdevReader(device()) { rec.onFrame(it) }
            reader.start()
            recorder = rec
            recordReader = reader
        }
    }

    override fun stopRecording(output: ParcelFileDescriptor): Bundle = guard {
        val rec: Recorder
        val reader: EvdevReader
        synchronized(lock) {
            rec = recorder ?: throw IllegalStateException("Not recording")
            reader = recordReader!!
            recorder = null
            recordReader = null
        }
        // Let the lift of the stop tap arrive, so it is recognised and dropped.
        Thread.sleep(150)
        reader.stop()
        val macro = rec.finish()
        output.use { pfd ->
            FileOutputStream(pfd.fileDescriptor).let { MacroFormat.write(it, macro) }
        }
        Bundle().apply {
            putInt("gestures", macro.gestures)
            putInt("frames", macro.frames.size)
            putLong("durationUs", macro.durationUs)
        }
    }

    override fun cancelRecording() {
        synchronized(lock) {
            recordReader?.stop()
            recordReader = null
            recorder = null
        }
    }

    override fun startPlayback(
        input: ParcelFileDescriptor,
        width: Int,
        height: Int,
        rotation: Int,
        speed: Float,
        loops: Int,
        listener: IPlaybackListener?,
    ) = guard {
        val macro = input.use { pfd -> MacroFormat.readAny(FileInputStream(pfd.fileDescriptor)) }
        Injector.check()
        synchronized(lock) {
            check(recorder == null) { "Stop recording first" }
            player?.stop()
            val p = Player(macro, width, height, rotation, speed, loops, listener) { done ->
                synchronized(lock) { if (player === done) player = null }
            }
            player = p
            p.start()
        }
    }

    override fun stopPlayback() {
        synchronized(lock) { player?.stop() }
    }

    override fun pausePlayback() {
        synchronized(lock) { player?.pause() }
    }

    override fun resumePlayback() {
        synchronized(lock) { player?.resume() }
    }

    override fun startMonitor(listener: ITouchListener) = guard {
        synchronized(lock) {
            monitor?.stop()
            var reader: EvdevReader? = null
            reader = EvdevReader(device()) { f ->
                try {
                    listener.onFrame(f.ids, f.xs, f.ys)
                } catch (_: RemoteException) {
                    reader?.stop()
                }
            }
            reader.start()
            monitor = reader
        }
    }

    override fun stopMonitor() {
        synchronized(lock) {
            monitor?.stop()
            monitor = null
        }
    }

    override fun pauseRecording() {
        synchronized(lock) { recorder }?.pause()
    }

    override fun resumeRecording() {
        synchronized(lock) { recorder }?.resume()
    }

    override fun captureScreen(output: ParcelFileDescriptor) = guard {
        output.use { pfd ->
            val proc = ProcessBuilder("screencap", "-p").start()
            FileOutputStream(pfd.fileDescriptor).let { out ->
                proc.inputStream.copyTo(out)
                out.flush()
            }
            proc.waitFor(10, TimeUnit.SECONDS)
        }
        Unit
    }

    override fun setScreenOff(off: Boolean, listener: IScreenListener?): Boolean = guard {
        if (off) {
            screenOff.enable(listener)
        } else {
            screenOff.disable("app")
            true
        }
    }

    override fun forgetScreenOff() {
        screenOff.disable("sleep", restore = false)
    }

    override fun undoLastGesture(width: Int, height: Int, rotation: Int): Bundle = guard {
        val rec = synchronized(lock) { recorder } ?: throw IllegalStateException("Not recording")
        val g = rec.undoLast()
        val b = Bundle()
        b.putInt("remaining", rec.gestureCount())
        if (g == null) {
            b.putString("kind", "none")
            return@guard b
        }
        b.putString("kind", g.kind.name.lowercase())
        b.putLong("durationMs", g.durationUs / 1000)
        val back = reversed(g)
        val ts = ArrayList<Long>()
        val ids = ArrayList<Int>()
        val xs = ArrayList<Float>()
        val ys = ArrayList<Float>()
        for (f in back.samples) for (i in 0 until f.size) {
            ts.add(f.tUs / 1000); ids.add(f.ids[i]); xs.add(f.xs[i]); ys.add(f.ys[i])
        }
        b.putLongArray("t", ts.toLongArray())
        b.putIntArray("id", ids.toIntArray())
        b.putFloatArray("x", xs.toFloatArray())
        b.putFloatArray("y", ys.toFloatArray())
        if (g.kind != Gesture.Kind.TAP) {
            // Drag it back for real: the game follows, just like it followed the original.
            Injector.check()
            val macro = Gestures.merge(listOf(back), back.durationUs)
            Player(macro, width, height, rotation, 1f, 1, null) { }.start()
        }
        b
    }

    override fun recordedGestures(): Int = synchronized(lock) { recorder }?.gestureCount() ?: 0

    /** The same gesture played from its end to its start, with the same timing. */
    private fun reversed(g: Gesture): Gesture {
        val s = g.samples
        val d = g.durationUs
        val out = ArrayList<Frame>(s.size)
        // Sample i holds during [t_i, t_i+1); backwards it holds during [d - t_i+1, d - t_i).
        for (i in s.size - 2 downTo 0) if (s[i].size > 0) out.add(s[i].at(d - s[i + 1].tUs))
        out.add(Frame.empty(d))
        return Gesture.of(0L, out) ?: g
    }

    private fun device(): TouchDevice = synchronized(lock) {
        device ?: TouchDevice.find().also { device = it }
    }

    private fun run(vararg cmd: String) {
        try {
            val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
            p.inputStream.readBytes()
            p.waitFor(5, TimeUnit.SECONDS)
        } catch (_: Exception) {
        }
    }

    /** Only some exception types cross Binder; report everything else as IllegalStateException. */
    private inline fun <T> guard(block: () -> T): T {
        try {
            return block()
        } catch (e: IllegalStateException) {
            throw e
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Throwable) {
            throw IllegalStateException(e.message ?: e.toString())
        }
    }
}
