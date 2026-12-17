package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TapProbeTest {
    @Test
    fun line_withoutOptIn_hasNoPosition() {
        val probe = TouchInjector.TapProbe(3, 7, null, null, "1080x2400")
        probe.down = "ok (2 ms)"
        val line = probe.line("UP", "ok (3 ms)")
        assertEquals("tap 3/40 on display 7 (1080x2400): DOWN=ok (2 ms), UP=ok (3 ms)", line)
        assertFalse(line.contains(" at ("))
    }

    @Test
    fun line_withOptIn_hasDisplayPosition() {
        val probe = TouchInjector.TapProbe(1, 2, 10, 20, "1080x2400")
        assertEquals(
            "tap 1/40 on display 2 at (10, 20) of 1080x2400: DOWN=not sent, CANCEL=failed",
            probe.line("CANCEL", "failed")
        )
    }
}
