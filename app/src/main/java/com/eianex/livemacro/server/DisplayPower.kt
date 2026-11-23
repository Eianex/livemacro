package com.eianex.livemacro.server

import android.annotation.SuppressLint
import android.os.Build
import android.os.IBinder
import android.view.Display

/**
 * Switches the display panel itself off or on, without putting the phone to sleep: Android
 * stays awake and unlocked, apps keep running and receiving touches, but nothing is lit.
 * This is the technique scrcpy uses for "turn screen off". It needs shell (or root) rights.
 */
object DisplayPower {
    private const val POWER_MODE_OFF = 0
    private const val POWER_MODE_NORMAL = 2

    private val surfaceControl by lazy { Class.forName("android.view.SurfaceControl") }

    /** Returns how it was done, for diagnostics. Throws with every attempt's error if nothing worked. */
    fun set(on: Boolean): String {
        val errors = StringBuilder()
        try {
            val tokens = displayTokens(errors)
            if (tokens.isNotEmpty()) {
                val m = surfaceControl.getMethod("setDisplayPowerMode", IBinder::class.java, Int::class.javaPrimitiveType)
                for (t in tokens) m.invoke(null, t, if (on) POWER_MODE_NORMAL else POWER_MODE_OFF)
                return "SurfaceControl (${tokens.size} display${if (tokens.size == 1) "" else "s"})"
            }
        } catch (t: Throwable) {
            errors.append("setDisplayPowerMode: ").append(cause(t)).append('\n')
        }
        // Newer Android versions offer a public-ish way to do the same thing.
        try {
            val dm = Class.forName("android.hardware.display.DisplayManagerGlobal").getMethod("getInstance").invoke(null)!!
            val m = dm.javaClass.methods.firstOrNull { it.name == "requestDisplayPower" && it.parameterTypes.size == 2 }
            if (m != null) {
                val arg: Any = if (m.parameterTypes[1] == Boolean::class.javaPrimitiveType) {
                    on
                } else {
                    if (on) Display.STATE_ON else Display.STATE_OFF
                }
                m.invoke(dm, Display.DEFAULT_DISPLAY, arg)
                return "DisplayManager"
            }
            errors.append("requestDisplayPower: not available\n")
        } catch (t: Throwable) {
            errors.append("requestDisplayPower: ").append(cause(t)).append('\n')
        }
        throw IllegalStateException("This phone doesn't allow switching the display off:\n$errors")
    }

    /** Tokens of the physical displays (all of them, for phones with an outer screen). */
    private fun displayTokens(errors: StringBuilder): List<IBinder> {
        // Android 10-13: SurfaceControl lists the physical displays.
        try {
            val ids = surfaceControl.getMethod("getPhysicalDisplayIds").invoke(null) as LongArray
            val get = surfaceControl.getMethod("getPhysicalDisplayToken", Long::class.javaPrimitiveType)
            val tokens = ids.toList().mapNotNull { get.invoke(null, it) as IBinder? }
            if (tokens.isNotEmpty()) return tokens
        } catch (t: Throwable) {
            errors.append("SurfaceControl ids: ").append(cause(t)).append('\n')
        }
        // Android 14+: that moved to DisplayControl, inside the system server's code.
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                val dc = displayControl()
                val ids = dc.getMethod("getPhysicalDisplayIds").invoke(null) as LongArray
                val get = dc.getMethod("getPhysicalDisplayToken", Long::class.javaPrimitiveType)
                val tokens = ids.toList().mapNotNull { get.invoke(null, it) as IBinder? }
                if (tokens.isNotEmpty()) return tokens
            } catch (t: Throwable) {
                errors.append("DisplayControl: ").append(cause(t)).append('\n')
            }
        }
        // Single built-in display.
        try {
            (surfaceControl.getMethod("getInternalDisplayToken").invoke(null) as IBinder?)?.let { return listOf(it) }
        } catch (t: Throwable) {
            errors.append("getInternalDisplayToken: ").append(cause(t)).append('\n')
        }
        return emptyList()
    }

    // Runs only in the Shizuku service process (shell or root), where hidden-API limits for apps
    // don't apply. Lint can't know that, hence the suppression.
    private val displayControlClass by lazy { loadDisplayControl() }

    @SuppressLint("BlockedPrivateApi", "DiscouragedPrivateApi", "PrivateApi")
    private fun loadDisplayControl(): Class<*> {
        val factory = Class.forName("com.android.internal.os.ClassLoaderFactory")
        val create = factory.getDeclaredMethod(
            "createClassLoader",
            String::class.java, String::class.java, String::class.java, ClassLoader::class.java,
            Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, String::class.java,
        )
        val loader = create.invoke(
            null, "/system/framework/services.jar", null, null, ClassLoader.getSystemClassLoader(), 0, true, null,
        ) as ClassLoader
        val cls = loader.loadClass("com.android.server.display.DisplayControl")
        val load = Runtime::class.java.getDeclaredMethod("loadLibrary0", Class::class.java, String::class.java)
        load.isAccessible = true
        load.invoke(Runtime.getRuntime(), cls, "android_servers")
        return cls
    }

    private fun displayControl(): Class<*> = displayControlClass

    private fun cause(t: Throwable): String {
        var c: Throwable = t
        while (c.cause != null && c !== c.cause) c = c.cause!!
        return c.toString()
    }
}
