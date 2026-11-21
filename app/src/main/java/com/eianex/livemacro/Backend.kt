package com.eianex.livemacro

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import com.eianex.livemacro.server.InputService
import rikka.shizuku.Shizuku
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Keeps track of Shizuku and the privileged [InputService] running through it. */
object Backend {
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

    enum class Status { NOT_INSTALLED, NOT_RUNNING, NO_PERMISSION, CONNECTING, READY, FAILED }

    var status = Status.NOT_RUNNING
        private set
    var error: String? = null
        private set

    @Volatile
    var service: IInputService? = null
        private set

    /** All calls into the service go through this one thread, in order. */
    val io: ExecutorService = Executors.newSingleThreadExecutor()

    val listeners = CopyOnWriteArraySet<() -> Unit>()

    private val main = Handler(Looper.getMainLooper())
    private lateinit var app: Context
    private var binding = false

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(app.packageName, InputService::class.java.name))
            .daemon(false)
            .processNameSuffix("input")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            binding = false
            if (binder == null || !binder.pingBinder()) {
                fail("Shizuku started the service but it did not respond")
                return
            }
            try {
                binder.linkToDeath({ ui { onServiceLost() } }, 0)
            } catch (_: Exception) {
            }
            val svc = IInputService.Stub.asInterface(binder)
            service = svc
            error = null
            autoGrant(svc)
            refresh()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            onServiceLost()
        }
    }

    fun init(context: Context) {
        app = context.applicationContext
        Shizuku.addBinderReceivedListenerSticky { ui { refresh() } }
        Shizuku.addBinderDeadListener { ui { onServiceLost() } }
        Shizuku.addRequestPermissionResultListener { _, _ -> ui { refresh() } }
    }

    fun ui(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    /** Re-evaluates the status and connects when possible. Call on the main thread. */
    fun refresh() {
        status = when {
            service != null -> Status.READY
            !Shizuku.pingBinder() -> if (isShizukuInstalled()) Status.NOT_RUNNING else Status.NOT_INSTALLED
            Shizuku.isPreV11() || Shizuku.getVersion() < 11 -> {
                error = "This Shizuku is too old. Please update Shizuku."
                Status.FAILED
            }
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> Status.NO_PERMISSION
            error != null && !binding -> Status.FAILED
            else -> {
                bind()
                if (error != null) Status.FAILED else Status.CONNECTING
            }
        }
        listeners.forEach { it() }
    }

    fun retry() {
        error = null
        refresh()
    }

    /** Shows Shizuku's own "allow LiveMacro?" dialog. */
    fun requestPermission(): Boolean {
        if (!Shizuku.pingBinder()) return false
        if (Shizuku.shouldShowRequestPermissionRationale()) return false // Denied for good.
        Shizuku.requestPermission(1)
        return true
    }

    fun isShizukuInstalled(): Boolean = try {
        app.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    fun shizukuLaunchIntent(): Intent? =
        app.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun bind() {
        if (binding) return
        binding = true
        try {
            Shizuku.bindUserService(args, connection)
        } catch (t: Throwable) {
            binding = false
            error = "Could not start the service: ${t.message ?: t}"
        }
    }

    private fun onServiceLost() {
        service = null
        binding = false
        refresh()
    }

    private fun fail(message: String) {
        error = message
        refresh()
    }

    /** Uses shell rights to grant our own overlay and notification permissions silently. */
    private fun autoGrant(svc: IInputService) {
        val needsOverlay = !Settings.canDrawOverlays(app)
        // Notifications need a permission only from Android 13.
        val needsNotify = Build.VERSION.SDK_INT >= 33 &&
            app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (!needsOverlay && !needsNotify) return
        io.execute {
            try {
                svc.grantPermissions(app.packageName)
            } catch (_: Exception) {
            }
            ui { listeners.forEach { it() } }
        }
    }
}
