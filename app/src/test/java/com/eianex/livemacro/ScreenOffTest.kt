package com.eianex.livemacro

import com.eianex.livemacro.server.DoublePress
import com.eianex.livemacro.server.TouchDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenOffTest {
    @Test
    fun twoQuickPressesWake() {
        val d = DoublePress(700_000)
        assertFalse(d.press(1_000_000))
        assertTrue(d.press(1_400_000))
        // A third press starts a new pair instead of waking again.
        assertFalse(d.press(1_500_000))
    }

    @Test
    fun slowPressesDoNot() {
        val d = DoublePress(700_000)
        assertFalse(d.press(1_000_000))
        assertFalse(d.press(2_000_000))
        assertTrue(d.press(2_300_000))
    }

    @Test
    fun findsVolumeKeyDevices() {
        val dump = """
            add device 1: /dev/input/event3
              name:     "gpio_keys"
              events:
                KEY (0001): KEY_VOLUMEDOWN        KEY_VOLUMEUP          KEY_POWER
            add device 2: /dev/input/event2
              name:     "sec_touchscreen"
              events:
                KEY (0001): KEY_HOMEPAGE          BTN_TOUCH
                ABS (0003): ABS_MT_POSITION_X     : value 0, min 0, max 1439
            add device 3: /dev/input/event5
              name:     "volume_keys"
              events:
                KEY (0001): KEY_VOLUMEUPX         KEY_VOLUMEUP
        """.trimIndent()
        assertEquals(listOf("/dev/input/event3", "/dev/input/event5"), TouchDevice.withKey(dump, "KEY_VOLUMEUP"))
        assertEquals(emptyList<String>(), TouchDevice.withKey(dump, "KEY_CAMERA"))
    }
}
