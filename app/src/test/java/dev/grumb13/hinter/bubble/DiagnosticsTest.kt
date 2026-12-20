package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsTest {
    @Test fun noRawTouchErrorInExport() {
        assertEquals("error", TouchInjector.safeResult("error: private123"))
        assertEquals("error SecurityException", TouchInjector.safeResult("error: java.lang.SecurityException: (12,34)"))
        assertEquals("ok", TouchInjector.safeResult("ok"))
    }

    @Test fun callbackDelayExcludesOpeningTime() {
        assertTrue(Curtain.endedLine("onStop", 1295, 394, false).contains("901 ms after close request"))
        assertTrue(Curtain.endedLine("onDestroy", 100, null, false).contains("no close request"))
    }
}
