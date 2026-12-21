package dev.grumb13.hinter.lib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DisplayHelperVideoCutoutTest {
    @Test
    fun `video display never reads or copies the phone cutout`() {
        var read = false
        val result = DisplayHelper.cutoutRequest(noCutout = true) {
            read = true
            throw AssertionError("main screen cutout must not be read for a video display")
        }
        assertNull(result.first)
        assertEquals(DisplayHelper.VIDEO_NO_CUTOUT, result.second)
        assertEquals(false, read)
    }

    @Test
    fun `other displays still ask the main screen for its cutout`() {
        val result = DisplayHelper.cutoutRequest(noCutout = false) { null to "main screen cutout" }
        assertNull(result.first)
        assertEquals("main screen cutout", result.second)
    }
}
