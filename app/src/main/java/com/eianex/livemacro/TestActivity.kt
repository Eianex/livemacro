package com.eianex.livemacro

import android.graphics.Color
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.eianex.livemacro.shared.Geometry
import com.google.android.material.button.MaterialButton
import java.io.File

/**
 * Self-test for the whole pipeline on this phone:
 *  1. Touch anywhere: the red dot (recorder) should sit inside the blue ring (Android).
 *  2. Record, draw, stop: the drawing is replayed by injected touches in green.
 */
class TestActivity : AppCompatActivity() {
    private enum class State { IDLE, RECORDING, REPLAYING }

    private lateinit var canvasView: TouchTestView
    private lateinit var status: TextView
    private lateinit var offsetText: TextView
    private lateinit var bar: LinearLayout
    private lateinit var recordButton: MaterialButton
    private lateinit var replayButton: MaterialButton
    private lateinit var screen: ScreenInfo

    private var state = State.IDLE
    private val testFile by lazy { File(cacheDir, "test.lmc") }

    private val monitor = object : ITouchListener.Stub() {
        override fun onFrame(ids: IntArray, xs: FloatArray, ys: FloatArray) {
            val loc = IntArray(2)
            val out = FloatArray(2)
            val s = screen
            val points = FloatArray(ids.size * 2)
            Backend.ui {
                canvasView.getLocationOnScreen(loc)
                for (i in ids.indices) {
                    Geometry.toScreen(xs[i], ys[i], s.rotation, s.width, s.height, out)
                    points[i * 2] = out[0] - loc[0]
                    points[i * 2 + 1] = out[1] - loc[1]
                }
                canvasView.setRecorderPoints(points)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        screen = ScreenInfo.current(this)
        val dp = resources.displayMetrics.density

        canvasView = TouchTestView(this)
        offsetText = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            text = "Touch anywhere"
        }
        status = TextView(this).apply {
            setTextColor(0xB3FFFFFF.toInt())
            textSize = 13f
            text = "Red dot = what LiveMacro records. Blue ring = what Android sees. They should overlap."
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (12 * dp).toInt(), (16 * dp).toInt(), 0)
            addView(offsetText)
            addView(status)
        }

        recordButton = MaterialButton(this).apply {
            text = "Record test"
            setOnClickListener { onRecordClick() }
        }
        replayButton = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Replay"
            isEnabled = testFile.exists()
            setOnClickListener { replay() }
        }
        val clear = MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = "Clear"
            setOnClickListener { canvasView.clear() }
        }
        bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xE61C1C22.toInt())
            setPadding((12 * dp).toInt(), (8 * dp).toInt(), (12 * dp).toInt(), (8 * dp).toInt())
            val lp = { LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = (6 * dp).toInt(); marginEnd = (6 * dp).toInt() } }
            addView(recordButton, lp())
            addView(replayButton, lp())
            addView(clear, lp())
        }

        val root = FrameLayout(this).apply {
            addView(canvasView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
            addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            top.setPadding(b.left + (16 * dp).toInt(), b.top + (12 * dp).toInt(), b.right + (16 * dp).toInt(), 0)
            bar.setPadding(b.left + (12 * dp).toInt(), (8 * dp).toInt(), b.right + (12 * dp).toInt(), b.bottom + (8 * dp).toInt())
            insets
        }
        setContentView(root)

        canvasView.onOffset = { d ->
            if (d != null) {
                val ok = d < 16 * dp
                offsetText.text = if (ok) "Recorder matches Android: off by %.0f px".format(d)
                else "Recorder is off by %.0f px".format(d)
                offsetText.setTextColor(if (ok) 0xFF4CD787.toInt() else 0xFFFF5A5F.toInt())
            }
        }
    }

    override fun onResume() {
        super.onResume()
        screen = ScreenInfo.current(this)
        val svc = Backend.service
        if (svc == null) {
            Toast.makeText(this, "Connect to Shizuku first", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        Backend.io.execute {
            try {
                svc.startMonitor(monitor)
            } catch (e: Exception) {
                Backend.ui { status.text = "Can't read the touchscreen: ${e.message}" }
            }
        }
    }

    override fun onPause() {
        val svc = Backend.service
        if (svc != null) {
            Backend.io.execute {
                runCatching { svc.stopMonitor() }
                if (state == State.RECORDING) runCatching { svc.cancelRecording() }
                if (state == State.REPLAYING) runCatching { svc.stopPlayback() }
            }
        }
        setState(State.IDLE)
        super.onPause()
    }

    private fun onRecordClick() {
        val svc = Backend.service ?: return
        when (state) {
            State.IDLE -> {
                canvasView.clear()
                canvasView.replaying = false
                val loc = IntArray(2)
                bar.getLocationOnScreen(loc)
                val r = Geometry.rectToNatural(
                    loc[0].toFloat(), loc[1].toFloat(), (loc[0] + bar.width).toFloat(), (loc[1] + bar.height).toFloat(),
                    screen.rotation, screen.width, screen.height,
                )
                setState(State.RECORDING)
                status.text = "Recording. Draw a few strokes, with one or two fingers, then tap Stop."
                Backend.io.execute {
                    try {
                        svc.setExcludeRect(r[0], r[1], r[2], r[3])
                        svc.startRecording()
                    } catch (e: Exception) {
                        Backend.ui {
                            status.text = "Can't record: ${e.message}"
                            setState(State.IDLE)
                        }
                    }
                }
            }
            State.RECORDING -> {
                setState(State.IDLE)
                status.text = "Saving…"
                Backend.io.execute {
                    try {
                        val b = ParcelFileDescriptor.open(
                            testFile,
                            ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or
                                ParcelFileDescriptor.MODE_TRUNCATE,
                        ).use { svc.stopRecording(it) }
                        val gestures = b.getInt("gestures")
                        Backend.ui {
                            if (gestures == 0) {
                                status.text = "Nothing was recorded. Tap Record test and draw on the dark area."
                            } else {
                                status.text = "Recorded $gestures stroke(s), ${b.getInt("frames")} touch samples."
                                replayButton.isEnabled = true
                                replay()
                            }
                        }
                    } catch (e: Exception) {
                        Backend.ui { status.text = "Recording failed: ${e.message}" }
                    }
                }
            }
            State.REPLAYING -> Unit
        }
    }

    private fun replay() {
        val svc = Backend.service ?: return
        if (state != State.IDLE || !testFile.exists()) return
        screen = ScreenInfo.current(this)
        canvasView.replaying = true
        setState(State.REPLAYING)
        status.text = "Replaying. Hands off the screen. Green should trace over blue."
        val listener = object : IPlaybackListener.Stub() {
            override fun onStarted() = Unit
            override fun onLoop(index: Int) = Unit
            override fun onFinished(completed: Boolean, error: String?) = Backend.ui {
                canvasView.replaying = false
                setState(State.IDLE)
                status.text = when {
                    error != null -> "Replay failed: $error"
                    completed -> "Replay done. If green lies on blue, LiveMacro works on this phone."
                    else -> "Replay stopped."
                }
            }
        }
        val s = screen
        Backend.io.execute {
            try {
                ParcelFileDescriptor.open(testFile, ParcelFileDescriptor.MODE_READ_ONLY).use {
                    svc.startPlayback(it, s.width, s.height, s.rotation, 1f, 1, listener)
                }
            } catch (e: Exception) {
                Backend.ui {
                    canvasView.replaying = false
                    setState(State.IDLE)
                    status.text = "Replay failed: ${e.message}"
                }
            }
        }
    }

    private fun setState(s: State) {
        state = s
        recordButton.text = if (s == State.RECORDING) "Stop" else "Record test"
        recordButton.isEnabled = s != State.REPLAYING
        replayButton.isEnabled = s == State.IDLE && testFile.exists()
    }
}
