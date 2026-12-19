package dev.grumb13.hinter.lib

import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayHelperInsetsFlagTest {
    @Test
    fun `missing AOSP flag class is reported as absent, not an error`() {
        val companion = DisplayHelper::class.java.getField("Companion").get(null)
        val method = companion.javaClass.getDeclaredMethod("insetsFlagState")
        method.isAccessible = true
        assertEquals("absent", method.invoke(companion))
    }
}
