package com.eianex.livemacro.server

import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import com.eianex.livemacro.IInputService
import com.eianex.livemacro.IPlaybackListener
import com.eianex.livemacro.IScreenListener
import com.eianex.livemacro.ITouchListener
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
