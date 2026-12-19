package dev.grumb13.hinter.lib

import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceCheckTest {

    @Test
    fun shizukuNames() {
        assertEquals("Shizuku as shell (adb) v13", DeviceCheck.shizukuName(2000, 13))
        assertEquals("Shizuku as root v13", DeviceCheck.shizukuName(0, 13))
        assertEquals("Shizuku as uid 1000", DeviceCheck.shizukuName(1000, null))
        assertEquals("Shizuku not connected", DeviceCheck.shizukuName(null, 13))
    }

    @Test
    fun hiddenMethodsAllFoundOrNamed() {
        val total = DeviceCheck.HIDDEN_METHODS.size
        assertEquals(emptyList<String>(), DeviceCheck.missingMethods { _, _ -> true })
        assertEquals("all $total found (app process only)", DeviceCheck.hiddenSummary(emptyList(), total))
        val missing = DeviceCheck.missingMethods { cls, m -> !(cls.endsWith("VirtualDisplayConfig\$Builder") && m == "setDisplayCutout") }
        assertEquals(listOf("VirtualDisplayConfig.Builder.setDisplayCutout"), missing)
        assertEquals(
            "${total - 1} of $total found, missing VirtualDisplayConfig.Builder.setDisplayCutout (app process only)",
            DeviceCheck.hiddenSummary(missing, total)
        )
    }

    @Test
    fun gameModeAnswers() {
        assertEquals("needs Android 13", DeviceCheck.gameModeName(31, null))
        assertEquals("no answer", DeviceCheck.gameModeName(37, null))
        assertEquals("available", DeviceCheck.gameModeName(37, "dev.grumb13.hinter is not of game type\n"))
        // The same answer with an "Error:" in front still proves that the command exists.
        assertEquals("available", DeviceCheck.gameModeName(37, "Error: package dev.grumb13.hinter is not of game type\n"))
        assertEquals("missing", DeviceCheck.gameModeName(37, "cmd: Can't find service: game"))
        assertEquals("refused (Error: command not allowed: /system/bin/cmd)",
            DeviceCheck.gameModeName(37, "Error: command not allowed: /system/bin/cmd\n"))
    }

    @Test
    fun navigationNames() {
        assertEquals("3 buttons", DeviceCheck.navigationName(0))
        assertEquals("2 buttons", DeviceCheck.navigationName(1))
        assertEquals("gestures", DeviceCheck.navigationName(2))
        assertEquals("unknown", DeviceCheck.navigationName(null))
    }

    @Test
    fun screenText() {
        assertEquals(
            "screen 1440x3120 @560 dpi (display size 100 %), text 1.30x, cutout yes, 60/120 Hz, bottom inset 63 px",
            DeviceCheck.screenText(1440, 3120, 560, 560, 1.3f, true, listOf(120f, 60.000004f, 120f), 63)
        )
        assertEquals(
            "screen 1080x2340 @480 dpi (display size 114 %), text 1.00x, cutout unknown, ? Hz, bottom inset unknown",
            DeviceCheck.screenText(1080, 2340, 480, 420, 1f, null, emptyList(), null)
        )
    }
}
