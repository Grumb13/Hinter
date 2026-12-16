package dev.grumb13.hinter

import dev.grumb13.hinter.bubble.PanelSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Verifies per-app panel size map serialization used by N2. */
class PanelSizePrefsTest {

    @Test
    fun roundTripsPerAppSizesIndependently() {
        val input = mapOf(
            "com.example.game" to PanelSize.LARGE,
            "com.example.chat" to PanelSize.COMPACT,
            "com.example.browser" to PanelSize.NORMAL
        )
        val encoded = Prefs.formatPanelSizes(input)
        assertEquals(input, Prefs.parsePanelSizes(encoded))
    }

    @Test
    fun ignoresMalformedAndUnknownEntries() {
        val raw = "\n=compact\ncom.bad=huge\nnoequals\ncom.good=normal\n"
        val parsed = Prefs.parsePanelSizes(raw)
        assertEquals(mapOf("com.good" to PanelSize.NORMAL), parsed)
    }

    @Test
    fun blankInputReturnsEmptyMap() {
        assertTrue(Prefs.parsePanelSizes(null).isEmpty())
        assertTrue(Prefs.parsePanelSizes("   \n  ").isEmpty())
    }
}
