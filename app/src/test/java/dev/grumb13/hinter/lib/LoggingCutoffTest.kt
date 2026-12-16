package dev.grumb13.hinter.lib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The cutoff for "clear logs older than N days". The old expression was computed in
 * 32-bit Int, so at 25 days it wrapped to a negative number and every log counted as
 * older than the cutoff - the Clear button then wiped the whole log.
 */
class LoggingCutoffTest {
    private val dayMs = 24L * 60L * 60L * 1000L
    private val now = 1_800_000_000_000L

    @Test
    fun thirtyDaysLandsInThePastAndNotInTheFuture() {
        val cutoff = Logging.cutoffFor(now, 30)
        assertEquals(now - 30 * dayMs, cutoff)
        assertTrue("30 days must reach back, not forward", cutoff < now)
    }

    @Test
    fun everyDayCountStaysInThePast() {
        // 0 days means "no cutoff at all", so the bound is <=, not <.
        for (days in intArrayOf(0, 1, 7, 24, 25, 30, 365, 1000)) {
            val cutoff = Logging.cutoffFor(now, days)
            assertTrue("days=$days must not overflow into the future", cutoff <= now)
            assertEquals("days=$days", now - days * dayMs, cutoff)
        }
    }
}
