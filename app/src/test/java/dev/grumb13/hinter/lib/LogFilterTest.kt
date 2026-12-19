package dev.grumb13.hinter.lib

import org.junit.Assert.assertEquals
import org.junit.Test

class LogFilterTest {
    private val logs = linkedMapOf(
        "2026-12-19 10:00:00.000|i" to "[Bubble] Souls -> panel",
        "2026-12-19 10:00:01.000|e" to "[Bubble] parking com.game failed",
        "2026-12-19 10:00:02.000|i" to "[Device] Galaxy S25 Ultra"
    )

    @Test
    fun noLevelAndNoQueryKeepsEverythingInOrder() {
        assertEquals(logs.keys.toList(), LogFilter.apply(logs, null, "").keys.toList())
    }

    @Test
    fun levelKeepsOnlyThatLevel() {
        assertEquals(listOf("2026-12-19 10:00:01.000|e"), LogFilter.apply(logs, Logging.Level.ERROR, "").keys.toList())
    }

    @Test
    fun queryIgnoresCaseAndAlsoMatchesTheTime() {
        assertEquals(listOf("2026-12-19 10:00:02.000|i"), LogFilter.apply(logs, null, "galaxy").keys.toList())
        assertEquals(listOf("2026-12-19 10:00:01.000|e"), LogFilter.apply(logs, null, "10:00:01").keys.toList())
    }

    @Test
    fun levelAndQueryTogether() {
        assertEquals(emptyList<String>(), LogFilter.apply(logs, Logging.Level.ERROR, "souls").keys.toList())
    }
}
