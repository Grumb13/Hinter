package dev.grumb13.hinter.bubble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LimitWatchTest {
    @Test fun verificationUsesWholeWindow() {
        val w = LimitWatch(needed = 1)
        var reported = 0.0
        assertFalse(w.onSample("g", 60.0, 6000, 30, 6000))
        assertTrue(w.onSample("g", 20.0, 2000, 30, 8000) { reported = it })
        org.junit.Assert.assertEquals(50.0, reported, 0.001)
    }

    @Test
    fun openPanelCombinesTwoSecondSamplesWithoutMixingLimits() {
        val w = LimitWatch()
        repeat(7) { assertFalse(w.onSample("g", 48.0, 2000, 30, it * 2000L)) }
        repeat(7) { assertFalse(w.onSample("g", 48.0, 2000, 15, 14000L + it * 2000L)) }
        assertTrue(w.onSample("g", 48.0, 2000, 15, 28000))
        assertFalse(w.onSample("g", 48.0, 10000, 15, 38000))
        assertFalse(w.onSample("g", 48.0, 10000, 15, 48000))
    }

    @Test
    fun weightsByTimeAndForgetsPartialWindowWhenShown() {
        val w = LimitWatch(needed = 1)
        assertFalse(w.onSample("g", 90.0, 1000, 30, 1000))
        assertFalse(w.onSample("g", 20.0, 7000, 30, 8000))
        assertFalse(w.onSample("g", 50.0, 6000, 30, 14000))
        assertFalse(w.onSample("g", null, 0, null, 15000))
        assertFalse(w.onSample("g", 50.0, 2000, 30, 17000))
        assertTrue(w.onSample("g", 50.0, 6000, 30, 23000))
    }

    @Test
    fun pauseDropsTheHalfWindowAndTheOverCount() {
        val w = LimitWatch(needed = 2)
        assertFalse(w.onSample("g", 50.0, 8000, 30, 8000))
        assertFalse(w.onSample("g", 50.0, 6000, 30, 14000))
        // Shown in the panel or its display went off: nothing hidden to judge.
        w.pause("g")
        assertFalse(w.onSample("g", 50.0, 2000, 30, 16000))
        assertFalse(w.onSample("g", 50.0, 8000, 30, 24000))
        assertTrue(w.onSample("g", 50.0, 8000, 30, 32000))
    }

    @Test
    fun twoLooksOverTheLimit_thenOneCheckPerMinute() {
        val w = LimitWatch()
        assertFalse(w.onSample("g", 47.0, 10_000, 30, 0))
        assertTrue(w.onSample("g", 47.0, 10_000, 30, 10_000))
        assertFalse(w.onSample("g", 47.0, 10_000, 30, 20_000))
        assertFalse(w.onSample("g", 47.0, 10_000, 30, 30_000))
        // Still over the limit all along: the next check comes a minute after the last.
        assertTrue(w.onSample("g", 47.0, 10_000, 30, 70_000))
        assertFalse(w.onSample("g", 47.0, 10_000, 30, 80_000))
    }

    @Test
    fun aLookAtOrNearTheLimit_startsCountingAgain() {
        val w = LimitWatch()
        assertFalse(w.onSample("g", 47.0, 10_000, 30, 0))
        assertFalse(w.onSample("g", 29.8, 10_000, 30, 10_000))
        assertFalse(w.onSample("g", 47.0, 10_000, 30, 20_000))
        assertTrue(w.onSample("g", 47.0, 10_000, 30, 30_000))
    }

    @Test
    fun changedLimit_canBeCheckedWithoutTheOldCooldown() {
        val w = LimitWatch(needed = 1)
        assertTrue(w.onSample("g", 47.0, 8_000, 30, 0))
        assertFalse(w.onSample("g", 47.0, 8_000, 30, 8_000))
        // New limit (15) is a new verification subject, not the old 30 fps cooldown.
        assertTrue(w.onSample("g", 33.6, 8_000, 15, 16_000))
    }

    @Test
    fun pauseStartsANewHiddenPeriodWithoutTheOldCooldown() {
        val w = LimitWatch(needed = 1)
        assertTrue(w.onSample("g", 47.0, 8_000, 30, 0))
        w.pause("g")
        assertTrue(w.onSample("g", 47.0, 8_000, 30, 16_000))
    }

    @Test
    fun limitRemoved_clearsCooldownForTheNextCap() {
        val w = LimitWatch(needed = 1)
        assertTrue(w.onSample("g", 47.0, 8_000, 30, 0))
        assertFalse(w.onSample("g", null, 0, null, 8_000))
        assertTrue(w.onSample("g", 47.0, 8_000, 30, 16_000))
    }

    @Test
    fun shortLooks_noLimit_orNoNumber_neverCount() {
        val w = LimitWatch()
        repeat(3) { assertFalse(w.onSample("g", 47.0, 5_000, 30, it * 10_000L)) }
        repeat(3) { assertFalse(w.onSample("g", 47.0, 10_000, null, it * 10_000L)) }
        repeat(3) { assertFalse(w.onSample("g", null, 10_000, 30, it * 10_000L)) }
    }

    @Test
    fun thresholds() {
        assertFalse(LimitWatch.isOver(35.5, 30))
        assertTrue(LimitWatch.isOver(37.1, 30))
        assertFalse(LimitWatch.isOver(18.2, 15))
        assertTrue(LimitWatch.isOver(21.2, 15))
    }

    @Test
    fun retain_forgetsAppsThatLeft() {
        val w = LimitWatch()
        assertFalse(w.onSample("g", 47.0, 10_000, 30, 0))
        w.retain(emptySet())
        assertFalse(w.onSample("g", 47.0, 10_000, 30, 10_000))
        assertTrue(w.onSample("g", 47.0, 10_000, 30, 20_000))
    }
}
