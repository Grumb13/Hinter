package dev.grumb13.hinter.lib

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class LogExportTest {

    private val tapLine = mapOf(
        "2026-12-19 10:00:00.000|i" to "[Bubble] tap 3/40 on display 12 at (812, 2401) of 1440x3120: DOWN=ok (3 ms), UP=ok (2 ms)"
    )

    @Test
    fun individualLinesFollowTheCurrentSharingChoice() {
        val raw = tapLine.values.single()
        assertEquals("[Bubble] tap 3/40 on display 12 (1440x3120): DOWN=ok (3 ms), UP=ok (2 ms)", LogExport.forSharing(raw, false))
        assertEquals(raw, LogExport.forSharing(raw, true))
    }

    @Test
    fun tapPositionsAreLeftOutByDefault() {
        val text = LogExport.format(tapLine, "")
        assertEquals(
            "2026-12-19 10:00:00.000 I [Bubble] tap 3/40 on display 12 (1440x3120): DOWN=ok (3 ms), UP=ok (2 ms)\n",
            text
        )
    }

    @Test
    fun tapPositionsStayOnlyWhenAskedFor() {
        val text = LogExport.format(tapLine, "", tapPositions = true)
        assertEquals(
            "2026-12-19 10:00:00.000 I [Bubble] tap 3/40 on display 12 at (812, 2401) of 1440x3120: DOWN=ok (3 ms), UP=ok (2 ms)\n",
            text
        )
    }

    @Test
    fun linesAreOldestFirstWithLevelLetter() {
        val entries = linkedMapOf(
            "2026-12-10 19:41:35.000|e" to "[Bubble] second\n",
            "2026-12-10 19:41:34.452|i" to "[Session] first\n",
            "2026-12-10 19:41:36.001|d" to "third\n",
        )
        val text = LogExport.format(entries, "")
        assertEquals(
            "2026-12-10 19:41:34.452 I [Session] first\n" +
                "2026-12-10 19:41:35.000 E [Bubble] second\n" +
                "2026-12-10 19:41:36.001 D third\n",
            text,
        )
    }

    @Test
    fun multiLineMessageIsIndented() {
        val line = LogExport.lineOf("2026-12-10 19:41:34.452|e", "[Root] boom\njava.lang.X\n\tat a.b(c)\n")
        assertEquals("2026-12-10 19:41:34.452 E [Root] boom\n    java.lang.X\n    \tat a.b(c)", line)
    }

    @Test
    fun headerComesFirstThenBlankLine() {
        val text = LogExport.format(mapOf("2026-12-10 19:41:34.452|n" to "[Hinter] t\nm\n"), "Header\n")
        assertEquals("Header\n\n2026-12-10 19:41:34.452 N [Hinter] t\n    m\n", text)
    }

    @Test
    fun emptyLogGivesOnlyHeader() {
        assertEquals("Header\n\n", LogExport.format(emptyMap(), "Header"))
    }

    @Test
    fun entryReadBackFromPrefsHasNoBlankLine() {
        // Values loaded from the prefs XML end in "\n    " (seen in a v1.4.3 export).
        assertEquals(
            "2026-12-09 22:38:24.167 I [Bubble] expanded",
            LogExport.lineOf("2026-12-09 22:38:24.167|i", "[Bubble] expanded\n    "),
        )
    }

    @Test
    fun keyWithoutLevelIsKeptWhole() {
        assertEquals("odd ? x", LogExport.lineOf("odd", "x\n"))
    }

    @Test
    fun fileNameCarriesTheTime() {
        val time = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 10, 19, 41, 34) }.time
        assertEquals("Elsewhere_log_20261210_194134.txt", LogExport.fileName(time))
    }
}
