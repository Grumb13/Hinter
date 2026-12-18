package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatusAppTest {
    @Test
    fun `nothing measured shows no number`() {
        assertNull(StatusApp.roundFps(null))
        assertNull(StatusApp.roundFps(Double.NaN))
        assertNull(StatusApp.roundFps(Double.POSITIVE_INFINITY))
        assertNull(StatusApp.roundFps(-1.0))
    }

    @Test
    fun `measured rates round to whole frames`() {
        assertEquals(60, StatusApp.roundFps(59.6))
        assertEquals(29, StatusApp.roundFps(29.4))
        assertEquals(0, StatusApp.roundFps(0.2))
    }

    @Test
    fun `a row is rebuilt only when what it shows changes`() {
        val a = StatusApp("com.habby.souls", "Souls", null, 30, true, 30)
        assertEquals(a.shown, a.copy().shown)
        assertNotEquals(a.shown, a.copy(fps = 29).shown)
        assertNotEquals(a.shown, a.copy(capped = false, limit = null).shown)
    }
}
