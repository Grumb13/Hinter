package dev.grumb13.hinter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IntMapPrefsTest {

    @Test
    fun round_trip() {
        val input = linkedMapOf("com.a" to 30, "com.b" to 0, "com.c" to 60)
        assertEquals(input, Prefs.parseIntMap(Prefs.formatIntMap(input)))
    }

    @Test
    fun bad_lines_are_skipped() {
        assertEquals(mapOf("com.a" to 15), Prefs.parseIntMap("com.a=15\n=30\ncom.b=x\nnoequals\n"))
        assertTrue(Prefs.parseIntMap(null).isEmpty())
        assertTrue(Prefs.parseIntMap("  ").isEmpty())
    }
}
