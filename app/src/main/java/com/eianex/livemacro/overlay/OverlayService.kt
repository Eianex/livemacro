package com.eianex.livemacro.overlay

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.animation.doOnEnd
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.eianex.livemacro.Backend
import com.eianex.livemacro.IInputService
import com.eianex.livemacro.IPlaybackListener
import com.eianex.livemacro.IScreenListener
import com.eianex.livemacro.MacroInfo
import com.eianex.livemacro.MacroStore
import com.eianex.livemacro.MainActivity
import com.eianex.livemacro.Prefs
import com.eianex.livemacro.R
import com.eianex.livemacro.ScreenInfo
import com.eianex.livemacro.Thumbnails
import com.eianex.livemacro.describe
import com.eianex.livemacro.shared.Geometry
import com.eianex.livemacro.shared.MacroFormat
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.max
import kotlin.math.min

/**
 * The floating controls: a small draggable pill with record, play and a menu.
 * Everything else on screen keeps receiving touches normally.
 */
class OverlayService : Service() {
    companion object {
        @Volatile
        var running = false
            private set

        /** Called on the main thread when the controls appear or disappear. */
        val listeners = CopyOnWriteArraySet<() -> Unit>()

        const val ACTION_HIDE = "com.eianex.livemacro.HIDE"
        private const val CHANNEL = "controls"
        private const val NOTIFICATION_ID = 1

        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val DIM = 0x99FFFFFF.toInt()
        private const val RED = 0xFFFF5A5F.toInt()
        private const val GREEN = 0xFF4CD787.toInt()
        private const val AMBER = 0xFFFFB020.toInt()

        /** Lets the bubble sit next to a camera cutout; "always" exists from Android 11. */
        private val CUTOUT_MODE = if (Build.VERSION.SDK_INT >= 30) {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        private const val SURFACE = 0xEB1C1C22.toInt()
    }

    private enum class Mode { IDLE, RECORDING, PAUSED, SAVING, PLAYING, PLAY_PAUSED }

    private lateinit var wm: WindowManager
    private lateinit var bubble: BubbleLayout
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var recBtn: ImageView
    private lateinit var playBtn: ImageView
    private lateinit var moreBtn: ImageView
    private lateinit var undoBtn: ImageView
    private lateinit var playPauseBtn: ImageView
    private lateinit var undoMarks: UndoMarks

    /** Gestures recorded so far (polled from the service while recording). */
    private var recordedGestures = 0
    private var undoBusyUntil = 0L
    private lateinit var label: TextView

    private var panel: View? = null
    private var panelClosedAt = 0L
    private var mode = Mode.IDLE
    private var modeSince = 0L
    private var loopIndex = 0
    private var playingLoopsForever = false
    private var playedMs = 0L // Playback time before the current stretch (pauses excluded).
    private var playingSince = 0L
    private var recordRotation = 0
    private var recordedMs = 0L // Recording time before the current stretch (pauses excluded).
    private var recordingSince = 0L

    @Volatile
    private var pendingThumbnail: ByteArray? = null

    /** Screen-off mode: the panel is dark while everything keeps running. */
    private var screenIsOff = false

    /** Screen-off was switched on by playback starting, so playback ending lights it again. */
    private var screenOffByPlayback = false

    private val screenListener = object : IScreenListener.Stub() {
        override fun onScreenOn(reason: String?) = Backend.ui { onScreenRestored() }
    }

    /** Pressing the power button really sleeps the phone: leave screen-off mode then. */
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_SCREEN_OFF || !screenIsOff) return
            // Android handles the panel from here; only leave screen-off mode.
            val svc = Backend.service
            onScreenRestored()
            if (svc != null) Backend.io.execute { runCatching { svc.forgetScreenOff() } }
        }
    }
    private var playbackGeneration = 0
    private var dragStartX = 0
    private var dragStartY = 0
    private var snapAnim: ValueAnimator? = null
    private val handler = Handler(Looper.getMainLooper())

    private val backendListener: () -> Unit = { onBackendChanged() }

    private val ticker = object : Runnable {
        private var lastPoll = 0L
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            if ((mode == Mode.RECORDING || mode == Mode.PAUSED) && now - lastPoll >= 1000) {
                lastPoll = now
                val svc = Backend.service
                if (svc != null) Backend.io.execute {
                    val n = runCatching { svc.recordedGestures() }.getOrNull()
                    if (n != null) Backend.ui { recordedGestures = n }
                }
            }
            updateLabel()
            if (mode != Mode.IDLE && mode != Mode.SAVING) handler.postDelayed(this, 250)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WindowManager::class.java)
        createChannel()
        goForeground()
        try {
            addBubble()
        } catch (e: Exception) {
            toast("Couldn't show the controls: ${e.message}")
            stopSelf()
            return
        }
        running = true
        Backend.listeners += backendListener
        ContextCompat.registerReceiver(
            this, screenReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        listeners.forEach { it() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_HIDE) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        Backend.listeners -= backendListener
        runCatching { unregisterReceiver(screenReceiver) }
        turnScreenOn()
        handler.removeCallbacksAndMessages(null)
        val svc = Backend.service
        if (svc != null) {
            if (mode == Mode.RECORDING || mode == Mode.PAUSED) Backend.io.execute { runCatching { svc.cancelRecording() } }
            if (mode == Mode.PLAYING || mode == Mode.PLAY_PAUSED) {
                Backend.io.execute { runCatching { svc.stopPlayback() } }
            }
        }
        closePanel()
        if (::bubble.isInitialized && bubble.isAttachedToWindow) runCatching { wm.removeView(bubble) }
        running = false
        listeners.forEach { it() }
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!::bubble.isInitialized) return
        closePanel()
        // Wait for the rotation to settle before measuring the screen.
        handler.postDelayed({
            clamp()
            applyLayout()
            if (mode == Mode.RECORDING || mode == Mode.PAUSED) pushExcludeRect()
        }, 300)
    }

    // ---- Bubble ----

    private fun addBubble() {
        bubble = BubbleLayout(
            this,
            onDragStart = {
                snapAnim?.cancel()
                closePanel()
                dragStartX = params.x
                dragStartY = params.y
            },
            onDrag = { dx, dy ->
                params.x = dragStartX + dx.toInt()
                params.y = dragStartY + dy.toInt()
                clamp()
                applyLayout()
            },
            onDragEnd = { snapToEdge() },
        )
        bubble.orientation = LinearLayout.VERTICAL
        bubble.gravity = Gravity.CENTER_HORIZONTAL
        bubble.setPadding(dp(4), dp(6), dp(4), dp(4))
        bubble.elevation = dp(6).toFloat()

        recBtn = iconButton(R.drawable.ic_record, "Record") { onRecordTap() }
        playBtn = iconButton(R.drawable.ic_play, "Play") { onPlayTap() }
        moreBtn = iconButton(R.drawable.ic_more, "Macros and options") { togglePanel() }
        undoBtn = iconButton(R.drawable.ic_undo, "Undo the last gesture") { onUndoTap() }.apply {
            visibility = View.GONE
            setColorFilter(RED)
        }
        playPauseBtn = iconButton(R.drawable.ic_pause, "Pause playback") { onPlayPauseTap() }.apply {
            visibility = View.GONE
        }
        undoMarks = UndoMarks(this, wm)
        label = TextView(this).apply {
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(DIM)
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(14))
        }
        bubble.addView(recBtn)
        bubble.addView(playBtn)
        bubble.addView(playPauseBtn)
        bubble.addView(undoBtn)
        bubble.addView(moreBtn)
        bubble.addView(label)

        val screen = ScreenInfo.current(this)
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = CUTOUT_MODE
            x = Prefs.bubbleX.takeIf { it >= 0 } ?: 0
            y = Prefs.bubbleY.takeIf { it >= 0 } ?: (screen.height / 3)
        }
        render()
        wm.addView(bubble, params)
        bubble.post {
            clamp()
            applyLayout()
        }
    }

    private fun iconButton(icon: Int, description: String, onClick: () -> Unit) = ImageView(this).apply {
        setImageResource(icon)
        contentDescription = description
        scaleType = ImageView.ScaleType.CENTER
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        background = RippleDrawable(
            ColorStateList.valueOf(0x40FFFFFF),
            null,
            GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(WHITE) },
        )
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun bubbleBackground(stroke: Int): Drawable = GradientDrawable().apply {
        cornerRadius = dp(26).toFloat()
        setColor(SURFACE)
        setStroke(dp(if (stroke == 0) 1 else 2), if (stroke == 0) 0x26FFFFFF else stroke)
    }

    private fun bubbleWidth() = bubble.width.takeIf { it > 0 } ?: dp(52)
    private fun bubbleHeight() = bubble.height.takeIf { it > 0 } ?: dp(156)

    private fun clamp() {
        val s = ScreenInfo.current(this)
        params.x = params.x.coerceIn(0, max(0, s.width - bubbleWidth()))
        params.y = params.y.coerceIn(0, max(0, s.height - bubbleHeight()))
    }

    private fun applyLayout() {
        if (bubble.isAttachedToWindow) runCatching { wm.updateViewLayout(bubble, params) }
    }

    private fun snapToEdge() {
        val s = ScreenInfo.current(this)
        val w = bubbleWidth()
        val target = if (params.x + w / 2 < s.width / 2) 0 else s.width - w
        snapAnim = ValueAnimator.ofInt(params.x, target).apply {
            duration = 180
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                params.x = it.animatedValue as Int
                applyLayout()
            }
            doOnEnd {
                Prefs.bubbleX = params.x
                Prefs.bubbleY = params.y
                if (mode == Mode.RECORDING || mode == Mode.PAUSED) pushExcludeRect()
            }
            start()
        }
    }

    /** The bubble's area (with margin) in natural-orientation fractions, for the recorder to ignore. */
    private fun excludeRect(): FloatArray {
        val s = ScreenInfo.current(this)
        val loc = IntArray(2)
        bubble.getLocationOnScreen(loc)
        val pad = dp(12).toFloat()
        val left = min(params.x, loc[0]) - pad
        val top = min(params.y, loc[1]) - pad
        val right = max(params.x, loc[0]) + bubbleWidth() + pad
        val bottom = max(params.y, loc[1]) + bubbleHeight() + pad
        return Geometry.rectToNatural(left, top, right, bottom, s.rotation, s.width, s.height)
    }

    private fun pushExcludeRect() {
        val svc = Backend.service ?: return
        val r = excludeRect()
        Backend.io.execute { runCatching { svc.setExcludeRect(r[0], r[1], r[2], r[3]) } }
    }

    // ---- Recording ----

    private fun onRecordTap() {
        when (mode) {
            Mode.IDLE -> startRecording()
            Mode.RECORDING, Mode.PAUSED -> stopRecording()
            else -> Unit
        }
    }

    private fun startRecording() {
        val svc = requireService() ?: return
        closePanel()
        val r = excludeRect()
        recordRotation = ScreenInfo.current(this).rotation
        recordedMs = 0
        recordedGestures = 0
        recordingSince = SystemClock.elapsedRealtime()
        pendingThumbnail = null
        setMode(Mode.RECORDING)
        Backend.io.execute {
            try {
                svc.setExcludeRect(r[0], r[1], r[2], r[3])
                svc.startRecording()
            } catch (e: Exception) {
                Backend.ui {
                    toast("Can't record: ${e.message}")
                    setMode(Mode.IDLE)
                }
                return@execute
            }
            // A picture of the game for the editor's phone preview.
            pendingThumbnail = Thumbnails.capture(svc, cacheDir)
        }
    }

    private fun pauseRecording() {
        val svc = Backend.service ?: return
        recordedMs += SystemClock.elapsedRealtime() - recordingSince
        setMode(Mode.PAUSED)
        Backend.io.execute { runCatching { svc.pauseRecording() } }
    }

    private fun resumeRecording() {
        val svc = Backend.service ?: return
        recordingSince = SystemClock.elapsedRealtime()
        setMode(Mode.RECORDING)
        Backend.io.execute { runCatching { svc.resumeRecording() } }
    }

    /**
     * ↶ while paused: removes the last recorded gesture. A tap is shown as a red ✕ (not tapped
     * again); a drag is drawn in red and performed backwards, so the game undoes it too.
     * Can be pressed again and again.
     */
    private fun onUndoTap() {
        if (mode != Mode.PAUSED) return
        val now = SystemClock.elapsedRealtime()
        if (now < undoBusyUntil) return // The previous reverse drag is still running.
        val svc = Backend.service ?: return
        val s = ScreenInfo.current(this)
        undoBusyUntil = now + 400
        Backend.io.execute {
            val result = runCatching { svc.undoLastGesture(s.width, s.height, s.rotation) }
            Backend.ui {
                val b = result.getOrElse {
                    toast("Can't undo: ${it.message}")
                    return@ui
                }
                recordedGestures = b.getInt("remaining")
                val kind = b.getString("kind") ?: "none"
                if (kind == "none") {
                    toast("Nothing left to undo")
                    updateLabel()
                    return@ui
                }
                val ts = b.getLongArray("t") ?: LongArray(0)
                val ids = b.getIntArray("id") ?: IntArray(0)
                val xs = b.getFloatArray("x") ?: FloatArray(0)
                val ys = b.getFloatArray("y") ?: FloatArray(0)
                val p = FloatArray(2)
                if (kind == "tap") {
                    if (xs.isNotEmpty()) {
                        Geometry.toScreen(xs[0], ys[0], s.rotation, s.width, s.height, p)
                        undoMarks.showTap(p[0], p[1])
                    }
                } else {
                    val tracks = ids.distinct().map { id ->
                        val idx = ids.indices.filter { ids[it] == id }
                        val tx = FloatArray(idx.size)
                        val ty = FloatArray(idx.size)
                        idx.forEachIndexed { k, i ->
                            Geometry.toScreen(xs[i], ys[i], s.rotation, s.width, s.height, p)
                            tx[k] = p[0]
                            ty[k] = p[1]
                        }
                        UndoMarks.Track(LongArray(idx.size) { ts[idx[it]] }, tx, ty)
                    }
                    val dur = b.getLong("durationMs")
                    // The service starts the reverse drag 0.4 s after the undo tap.
                    undoMarks.showDrag(tracks, dur, 400)
                    undoBusyUntil = SystemClock.elapsedRealtime() + 400 + dur + 150
                }
                toast(if (kind == "tap") "Tap undone" else "Drag undone (dragged back)")
                updateLabel()
            }
        }
    }

    private fun stopRecording() {
        val svc = Backend.service
        if (svc == null) {
            setMode(Mode.IDLE)
            return
        }
        setMode(Mode.SAVING)
        Backend.io.execute {
            val tmp = File(cacheDir, "recording.lmc")
            try {
                ParcelFileDescriptor.open(
                    tmp,
                    ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or
                        ParcelFileDescriptor.MODE_TRUNCATE,
                ).use { svc.stopRecording(it) }
                val macro = tmp.inputStream().use { MacroFormat.read(it) }
                val info = if (macro.gestures == 0) null else MacroStore.addRecording(macro, recordRotation, pendingThumbnail)
                Backend.ui {
                    if (info == null) {
                        toast("Nothing was recorded")
                    } else {
                        MacroStore.select(info.id)
                        toast("Saved ${info.name} · ${describe(info)}")
                    }
                    setMode(Mode.IDLE)
                }
            } catch (e: Exception) {
                Backend.ui {
                    toast("Recording failed: ${e.message}")
                    setMode(Mode.IDLE)
                }
            } finally {
                tmp.delete()
                pendingThumbnail = null
            }
        }
    }

    // ---- Playback ----

    /** The middle button: play/stop when idle or playing, pause/resume while recording. */
    private fun onPlayTap() {
        when (mode) {
            Mode.IDLE -> startPlayback()
            Mode.PLAYING, Mode.PLAY_PAUSED -> stopPlayback()
            Mode.RECORDING -> pauseRecording()
            Mode.PAUSED -> resumeRecording()
            else -> Unit
        }
    }

    private fun startPlayback() {
        val svc = requireService() ?: return
        val macro = MacroStore.selected() ?: run {
            toast("Record a macro first: tap ●")
            return
        }
        closePanel()
        val s = ScreenInfo.current(this)
        val loops = Prefs.repeat // 1 once, N times, 0 until stopped.
        val speed = Prefs.speed
        val generation = ++playbackGeneration
        val listener = object : IPlaybackListener.Stub() {
            override fun onStarted() = Unit

            override fun onLoop(index: Int) = Backend.ui {
                if (generation == playbackGeneration) {
                    loopIndex = index
                    updateLabel()
                }
            }

            override fun onFinished(completed: Boolean, error: String?) = Backend.ui {
                if (generation != playbackGeneration) return@ui
                if (error != null) toast("Playback stopped: $error")
                if (mode == Mode.PLAYING || mode == Mode.PLAY_PAUSED) setMode(Mode.IDLE)
                if (screenOffByPlayback) turnScreenOn()
            }
        }
        loopIndex = 0
        playingLoopsForever = false
        playedMs = 0
        playingSince = SystemClock.elapsedRealtime()
        setMode(Mode.PLAYING)
        if (Prefs.screenOffWhilePlaying) turnScreenOff(byPlayback = true)
        Backend.io.execute {
            // A combination whose last step loops forever: show ↻ instead of k/N.
            val forever = runCatching { MacroStore.readDoc(macro.id).loopsForever }.getOrDefault(false)
            Backend.ui { if (generation == playbackGeneration) playingLoopsForever = forever }
            try {
                ParcelFileDescriptor.open(MacroStore.file(macro.id), ParcelFileDescriptor.MODE_READ_ONLY).use {
                    svc.startPlayback(it, s.width, s.height, s.rotation, speed, loops, listener)
                }
            } catch (e: Exception) {
                Backend.ui {
                    toast("Can't play: ${e.message}")
                    if (generation == playbackGeneration) setMode(Mode.IDLE)
                }
            }
        }
    }

    /** ❚❚ next to ■ while playing: freezes the macro where it is; ▶ carries on from there. */
    private fun onPlayPauseTap() {
        val svc = Backend.service ?: return
        when (mode) {
            Mode.PLAYING -> {
                playedMs += SystemClock.elapsedRealtime() - playingSince
                setMode(Mode.PLAY_PAUSED)
                Backend.io.execute { runCatching { svc.pausePlayback() } }
            }
            Mode.PLAY_PAUSED -> {
                playingSince = SystemClock.elapsedRealtime()
                setMode(Mode.PLAYING)
                Backend.io.execute { runCatching { svc.resumePlayback() } }
            }
            else -> Unit
        }
    }

    private fun stopPlayback() {
        val svc = Backend.service
        playbackGeneration++
        setMode(Mode.IDLE)
        if (svc != null) Backend.io.execute { runCatching { svc.stopPlayback() } }
        if (screenOffByPlayback) turnScreenOn()
    }

    // ---- Screen-off mode ----

    private fun turnScreenOff(byPlayback: Boolean = false) {
        val svc = requireService() ?: return
        if (screenIsOff) return
        closePanel()
        screenIsOff = true
        screenOffByPlayback = byPlayback
        // Android must not go to sleep by itself (it would lock the phone and pause the game).
        setKeepScreenOn(true)
        updateNotification()
        if (!byPlayback) toast("Screen going dark. Press Volume Up twice to light it again.")
        handler.postDelayed({
            if (!screenIsOff) return@postDelayed
            Backend.io.execute {
                try {
                    svc.setScreenOff(true, screenListener)
                } catch (e: Exception) {
                    Backend.ui {
                        screenIsOff = false
                        screenOffByPlayback = false
                        setKeepScreenOn(false)
                        updateNotification()
                        toast("Can't turn the screen off: ${e.message}")
                    }
                }
            }
        }, if (byPlayback) 600L else 1800L)
    }

    private fun turnScreenOn() {
        if (!screenIsOff) return
        val svc = Backend.service
        onScreenRestored()
        if (svc != null) Backend.io.execute { runCatching { svc.setScreenOff(false, null) } }
    }

    private fun onScreenRestored() {
        if (!screenIsOff) return
        screenIsOff = false
        screenOffByPlayback = false
        setKeepScreenOn(false)
        updateNotification()
    }

    private fun setKeepScreenOn(on: Boolean) {
        if (!::params.isInitialized) return
        params.flags = if (on) {
            params.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        } else {
            params.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
        }
        applyLayout()
    }

    // ---- State ----

    private fun requireService(): IInputService? {
        Backend.service?.let { return it }
        if (Backend.status == Backend.Status.NOT_RUNNING) {
            toast("Start Shizuku first")
            Backend.shizukuLaunchIntent()?.let { runCatching { startActivity(it) } }
        } else {
            toast("LiveMacro isn't connected to Shizuku yet")
            openApp()
        }
        return null
    }

    private fun onBackendChanged() {
        if (Backend.service == null && screenIsOff) {
            // The service is gone; the power button brings the panel back.
            onScreenRestored()
        }
        if (Backend.service == null && mode != Mode.IDLE) {
            toast("Shizuku stopped")
            setMode(Mode.IDLE)
        } else {
            render()
        }
    }

    private fun setMode(m: Mode) {
        mode = m
        modeSince = SystemClock.elapsedRealtime()
        render()
        // The undo button changes the bubble's size: keep it on screen and out of the recording.
        bubble.post {
            clamp()
            applyLayout()
            if (mode == Mode.RECORDING || mode == Mode.PAUSED) pushExcludeRect()
        }
        handler.removeCallbacks(ticker)
        if (m != Mode.IDLE && m != Mode.SAVING) handler.post(ticker)
        updateNotification()
    }

    private fun render() {
        val ready = Backend.service != null
        val idleAlpha = if (ready) 1f else 0.45f
        undoBtn.visibility = if (mode == Mode.PAUSED) View.VISIBLE else View.GONE
        val playing = mode == Mode.PLAYING || mode == Mode.PLAY_PAUSED
        playPauseBtn.visibility = if (playing) View.VISIBLE else View.GONE
        when (mode) {
            Mode.IDLE -> {
                recBtn.setImageResource(R.drawable.ic_record)
                playBtn.setImageResource(R.drawable.ic_play)
                recBtn.alpha = idleAlpha
                playBtn.alpha = idleAlpha
                moreBtn.alpha = 1f
                bubble.background = bubbleBackground(0)
            }
            Mode.RECORDING -> {
                recBtn.setImageResource(R.drawable.ic_stop_red)
                recBtn.alpha = 1f
                playBtn.setImageResource(R.drawable.ic_pause)
                playBtn.alpha = 1f
                moreBtn.alpha = 0.25f
                bubble.background = bubbleBackground(RED)
            }
            Mode.PAUSED -> {
                recBtn.setImageResource(R.drawable.ic_stop_red)
                recBtn.alpha = 1f
                playBtn.setImageResource(R.drawable.ic_resume)
                playBtn.alpha = 1f
                moreBtn.alpha = 0.25f
                bubble.background = bubbleBackground(AMBER)
            }
            Mode.SAVING -> {
                recBtn.alpha = 0.5f
                playBtn.alpha = 0.25f
                moreBtn.alpha = 0.25f
            }
            Mode.PLAYING -> {
                playBtn.setImageResource(R.drawable.ic_stop)
                playBtn.alpha = 1f
                recBtn.alpha = 0.25f
                moreBtn.alpha = 0.25f
                playPauseBtn.setImageResource(R.drawable.ic_pause)
                playPauseBtn.contentDescription = "Pause playback"
                bubble.background = bubbleBackground(GREEN)
            }
            Mode.PLAY_PAUSED -> {
                playBtn.setImageResource(R.drawable.ic_stop)
                playBtn.alpha = 1f
                recBtn.alpha = 0.25f
                moreBtn.alpha = 0.25f
                playPauseBtn.setImageResource(R.drawable.ic_play)
                playPauseBtn.contentDescription = "Resume playback"
                bubble.background = bubbleBackground(AMBER)
            }
        }
        updateLabel()
    }

    private fun updateLabel() {
        when (mode) {
            Mode.RECORDING -> {
                label.setTextColor(RED)
                val ms = recordedMs + SystemClock.elapsedRealtime() - recordingSince
                label.text = "%d:%02d·%d".format(ms / 60000, ms / 1000 % 60, recordedGestures)
            }
            Mode.PAUSED -> {
                label.setTextColor(AMBER)
                // Blink, so a paused recording is hard to miss.
                label.text = if (SystemClock.elapsedRealtime() / 500 % 2 == 0L) "paused" else "$recordedGestures ↶"
            }
            Mode.PLAYING -> {
                label.setTextColor(GREEN)
                val rep = Prefs.repeat
                val ms = playedMs + SystemClock.elapsedRealtime() - playingSince
                label.text = when {
                    rep == 0 || playingLoopsForever -> "↻$loopIndex"
                    rep > 1 -> "$loopIndex/$rep"
                    else -> "%d:%02d".format(ms / 60000, ms / 1000 % 60)
                }
            }
            Mode.PLAY_PAUSED -> {
                label.setTextColor(AMBER)
                label.text = "paused"
            }
            Mode.SAVING -> {
                label.setTextColor(DIM)
                label.text = "…"
            }
            Mode.IDLE -> {
                label.setTextColor(DIM)
                val speed = Prefs.speed
                val parts = ArrayList<String>()
                if (speed != 1f) parts.add(speedLabel(speed))
                when (val rep = Prefs.repeat) {
                    0 -> parts.add("↻")
                    1 -> Unit
                    else -> parts.add("${rep}×")
                }
                label.text = parts.joinToString(" ")
            }
        }
    }

    // ---- Menu panel ----

    private fun togglePanel() {
        if (mode != Mode.IDLE) return
        if (panel != null) {
            closePanel()
            return
        }
        // This tap may be the same one that just closed the panel from outside.
        if (SystemClock.uptimeMillis() - panelClosedAt < 500) return
        openPanel()
    }

    private fun openPanel() {
        val s = ScreenInfo.current(this)
        val width = min(dp(272), s.width - bubbleWidth() - dp(16))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(SURFACE)
                setStroke(dp(1), 0x26FFFFFF)
            }
            elevation = dp(8).toFloat()
        }

        root.addView(sectionTitle("Macros"))
        val macros = MacroStore.all()
        val selected = MacroStore.selected()?.id
        if (macros.isEmpty()) {
            root.addView(text("Nothing yet. Tap ●, play your game, then tap ■.", 13f, DIM).apply {
                setPadding(0, dp(4), 0, dp(10))
            })
        } else {
            val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            for (m in macros) list.addView(macroRow(m, m.id == selected))
            val scroll = ScrollView(this).apply {
                isVerticalFadingEdgeEnabled = true
                addView(list)
            }
            root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, min(macros.size * dp(52), dp(236))))
        }

        root.addView(divider())
        val count = Prefs.repeatCount
        root.addView(optionRow("Repeat", segmented(listOf("Once" to 1, "$count×" to count, "Loop" to 0), Prefs.repeat) {
            Prefs.repeat = it
            updateLabel()
        }))
        root.addView(optionRow("Times for N×", stepper(count) { n ->
            Prefs.repeatCount = n
            if (Prefs.repeat > 1) Prefs.repeat = n
            updateLabel()
            // Rebuild so the N× chip shows the new number.
            closePanel()
            panelClosedAt = 0
            openPanel()
        }))
        root.addView(optionRow("Speed", segmented(listOf("½×" to 0.5f, "1×" to 1f, "2×" to 2f), Prefs.speed) {
            Prefs.speed = it
            updateLabel()
        }))
        root.addView(optionRow("Screen while playing", segmented(listOf("On" to false, "Off" to true), Prefs.screenOffWhilePlaying) {
            Prefs.screenOffWhilePlaying = it
        }))
        root.addView(wideButton("Combine macros…") {
            closePanel()
            openApp(MainActivity.ACTION_COMBINE)
        })
        root.addView(wideButton("Split selected macro…") {
            closePanel()
            openApp(MainActivity.ACTION_SPLIT)
        })
        root.addView(divider())
        root.addView(wideButton("Turn screen off") { turnScreenOff() })
        root.addView(text("Volume Up twice lights it again.", 12f, DIM).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        })
        root.addView(divider())

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        actions.addView(textButton("Open app") {
            closePanel()
            openApp()
        })
        actions.addView(textButton("Hide") {
            closePanel()
            stopSelf()
        })
        root.addView(actions)

        root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(s.height, View.MeasureSpec.AT_MOST),
        )
        // In landscape the menu can be taller than the screen: then it scrolls.
        val h = min(root.measuredHeight, s.height - dp(16))
        val container = ScrollView(this).apply {
            background = root.background
            elevation = root.elevation
            clipToOutline = true
            isVerticalScrollBarEnabled = false
            setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                    closePanel()
                    true
                } else {
                    false
                }
            }
            addView(root)
        }
        root.background = null
        root.elevation = 0f
        val bw = bubbleWidth()
        val onLeft = params.x + bw / 2 < s.width / 2
        val lp = WindowManager.LayoutParams(
            width,
            h,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = CUTOUT_MODE
            x = (if (onLeft) params.x + bw + dp(8) else params.x - width - dp(8)).coerceAtLeast(0)
            y = params.y.coerceIn(0, max(0, s.height - h))
            windowAnimations = android.R.style.Animation_Dialog
        }
        try {
            wm.addView(container, lp)
            panel = container
        } catch (e: Exception) {
            toast("Couldn't open the menu: ${e.message}")
        }
    }

    private fun closePanel() {
        val p = panel ?: return
        panel = null
        panelClosedAt = SystemClock.uptimeMillis()
        runCatching { wm.removeView(p) }
    }

    private fun macroRow(m: MacroInfo, selected: Boolean): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(10), 0)
            minimumHeight = dp(48)
            val shape = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(if (selected) 0x33FF5A5F else 0x00000000)
            }
            background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), shape, shape)
            setOnClickListener {
                MacroStore.select(m.id)
                closePanel()
                toast("${m.name} selected")
            }
        }
        row.addView(View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (selected) RED else 0x33FFFFFF)
            }
        }, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(12) })
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(text(m.name, 15f, WHITE).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        texts.addView(text(describe(m), 12f, DIM))
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(2), 0, dp(2))
            addView(row)
        }
    }

    private fun <T> segmented(options: List<Pair<String, T>>, current: T, onPick: (T) -> Unit): View {
        val group = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val chips = ArrayList<TextView>()
        fun paint(value: T) {
            options.forEachIndexed { i, (_, v) ->
                val on = v == value
                chips[i].setTextColor(if (on) WHITE else DIM)
                chips[i].background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(if (on) 0x40FFFFFF else 0x00000000)
                }
            }
        }
        for ((title, value) in options) {
            val chip = text(title, 13f, DIM).apply {
                gravity = Gravity.CENTER
                minWidth = dp(44)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                setOnClickListener {
                    onPick(value)
                    paint(value)
                }
            }
            chips.add(chip)
            group.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(4)
            })
        }
        paint(current)
        return group
    }

    private fun optionRow(title: String, control: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(44)
        addView(text(title, 14f, WHITE), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(control)
    }

    private fun sectionTitle(s: String) = text(s.uppercase(), 11f, DIM).apply {
        letterSpacing = 0.08f
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(2), 0, 0, dp(6))
    }

    private fun divider() = View(this).apply {
        background = ColorDrawable(0x1FFFFFFF)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            topMargin = dp(6)
            bottomMargin = dp(6)
        }
    }

    private fun wideButton(s: String, onClick: () -> Unit) = text(s, 14f, WHITE).apply {
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(dp(12), dp(11), dp(12), dp(11))
        val shape = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(0x2EFFFFFF)
        }
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), shape, shape)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
        }
        setOnClickListener { onClick() }
    }

    private fun textButton(s: String, onClick: () -> Unit) = text(s, 14f, RED).apply {
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, ColorDrawable(WHITE))
        setOnClickListener { onClick() }
    }

    private fun text(s: String, sizeSp: Float, color: Int) = TextView(this).apply {
        text = s
        textSize = sizeSp
        setTextColor(color)
    }

    private fun speedLabel(v: Float) = when (v) {
        0.5f -> "½×"
        2f -> "2×"
        else -> "${v}×"
    }

    // ---- Notification ----

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Floating controls", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            }
        )
    }

    private fun buildNotification(): Notification {
        val text = when {
            screenIsOff -> "Screen is off. Press Volume Up twice to light it again."
            else -> modeText()
        }
        return buildNotification(text)
    }

    private fun modeText(): String = when (mode) {
            Mode.RECORDING -> "Recording. ❚❚ pauses, ■ saves."
            Mode.PAUSED -> "Recording paused. ▶ continues, ■ saves."
            Mode.PLAYING -> "Playing ${MacroStore.selected()?.name ?: "macro"}"
            Mode.PLAY_PAUSED -> "Playback paused. ▶ continues, ■ stops."
            else -> "Floating controls are on"
        }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val hide = PendingIntent.getService(
            this, 1, Intent(this, OverlayService::class.java).setAction(ACTION_HIDE), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle("LiveMacro")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, "Hide controls", hide)
            .build()
    }

    private fun goForeground() {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    private fun updateNotification() {
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification()) }
    }

    // ---- Helpers ----

    private fun openApp(action: String? = null) {
        runCatching {
            val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (action != null) i.setAction(action).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            startActivity(i)
        }
    }

    /** − N + for the repeat count. */
    private fun stepper(value: Int, onChange: (Int) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun chip(s: String, delta: Int) = text(s, 16f, WHITE).apply {
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minWidth = dp(36)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(0x2EFFFFFF)
            }
            setOnClickListener {
                val step = if (value >= 20) 5 else 1
                onChange((value + delta * step).coerceIn(2, 9999))
            }
        }
        row.addView(chip("−", -1))
        row.addView(text("$value", 14f, WHITE).apply {
            gravity = Gravity.CENTER
            minWidth = dp(40)
        })
        row.addView(chip("+", 1))
        return row
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()
}
