package dev.grumb13.hinter.bubble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LimitWatchTest {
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
