package com.eianex.livemacro.server

import android.os.IBinder
import android.view.InputDevice
import android.view.InputEvent
import java.lang.reflect.Method

/** Injects input events system-wide, the way `adb shell input` does. */
object Injector {
    private const val MODE_ASYNC = 0

    private val target: Pair<Any, Method> by lazy { resolve() }

    /** Real touchscreen id, so injected events look like they came from the panel. */
    val touchDeviceId: Int by lazy {
        try {
            InputDevice.getDeviceIds().firstOrNull { id ->
                val d = InputDevice.getDevice(id)
                d != null && !d.isVirtual && d.supportsSource(InputDevice.SOURCE_TOUCHSCREEN)
            } ?: 0
        } catch (_: Throwable) {
            0
        }
    }

    /** Resolves the injection method up front so playback fails fast with a clear message. */
    fun check() {
        target
    }

    fun inject(event: InputEvent): Boolean {
        val (obj, m) = target
        return m.invoke(obj, event, MODE_ASYNC) as Boolean
    }

    private fun resolve(): Pair<Any, Method> {
        val errors = StringBuilder()
        // 1. IInputManager straight from ServiceManager: present on every recent Android.
        try {
            val binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java)
                .invoke(null, "input") as IBinder
            val im = Class.forName("android.hardware.input.IInputManager\$Stub")
                .getMethod("asInterface", IBinder::class.java)
                .invoke(null, binder)!!
            val m = im.javaClass.getMethod(
                "injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType
            )
            return im to m
        } catch (t: Throwable) {
            errors.append("IInputManager: ").append(t).append('\n')
        }
        // 2. Android 14+: InputManagerGlobal.
        try {
            val cls = Class.forName("android.hardware.input.InputManagerGlobal")
            val im = cls.getMethod("getInstance").invoke(null)!!
            val m = cls.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
            return im to m
        } catch (t: Throwable) {
            errors.append("InputManagerGlobal: ").append(t).append('\n')
        }
        // 3. Older: InputManager.getInstance().
        try {
            val cls = Class.forName("android.hardware.input.InputManager")
            val im = cls.getMethod("getInstance").invoke(null)!!
            val m = cls.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
            return im to m
        } catch (t: Throwable) {
            errors.append("InputManager: ").append(t)
        }
        throw IllegalStateException("No way to inject input:\n$errors")
    }
}
