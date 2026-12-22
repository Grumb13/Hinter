package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameStatsTest {

    private val ms = 1_000_000L

    /** Feeds [count] frames [gapMs] apart, starting at [startNs]; returns the time of the last frame. */
    private fun FrameStats.feed(count: Int, gapMs: Long, startNs: Long = 0L): Long {
        var t = startNs
        repeat(count) {
            onFrame(t)
            t += gapMs * ms
        }
        return t - gapMs * ms
    }

    /** Like [feed], but each frame was made by the game [delayMs] before it reached the panel. */
    private fun FrameStats.feedProduced(count: Int, gapMs: Long, delayMs: Long, startNs: Long): Long {
        var t = startNs
        repeat(count) {
            onFrame(t, t - delayMs * ms)
            t += gapMs * ms
        }
        return t - gapMs * ms
    }

    @Test
    fun tooFewFrames_noSummary() {
        val s = FrameStats()
        s.feed(FrameStats.MIN_FRAMES - 1, 16)
        assertNull(s.summary())
    }

    @Test
    fun steady60fps_noHitches() {
        val s = FrameStats()
        s.feed(601, 16)
        val line = s.summary()
        assertNotNull(line)
        assertTrue(line, line!!.contains("callback gaps: typical 16 ms"))
        assertTrue(line, line.contains("hitches (gap > 32 ms) 0"))
        assertTrue(line, line.contains("gaps > 50 ms 0"))
        assertTrue(line, line.contains("worst 16 ms"))
    }

    @Test
    fun steady30fps_isNotAHitch() {
        val s = FrameStats()
        s.feed(301, 33)
        val line = s.summary()!!
        assertTrue(line, line.contains("callback gaps: typical 33 ms"))
        assertTrue(line, line.contains("hitches (gap > 66 ms) 0"))
    }

    @Test
    fun oneLongGap_isCounted() {
        val s = FrameStats()
        val last = s.feed(300, 16)
        s.feed(300, 16, startNs = last + 120 * ms)
        val line = s.summary()!!
        assertTrue(line, line.contains("hitches (gap > 32 ms) 1"))
        assertTrue(line, line.contains("gaps > 50 ms 1"))
        assertTrue(line, line.contains("worst 120 ms"))
    }

    @Test
    fun slowStretch_showsInP95_notInMedian() {
        val s = FrameStats()
        // 90 gaps of 16 ms, then 10 gaps of 40 ms (a slow stretch).
        var t = s.feed(91, 16)
        repeat(10) {
            t += 40 * ms
            s.onFrame(t)
        }
        val line = s.summary()!!
        assertTrue(line, line.contains("callback gaps: typical 16 ms"))
        assertTrue(line, line.contains("p95 40 ms"))
        assertTrue(line, line.contains("p99 40 ms"))
        assertTrue(line, line.contains("gaps > 50 ms 0"))
    }

    @Test
    fun steady60fps_percentilesEqualTypical() {
        val s = FrameStats()
        s.feed(201, 16)
        val line = s.summary()!!
        assertTrue(line, line.contains("p95 16 ms, p99 16 ms"))
    }

    @Test
    fun reset_startsOver() {
        val s = FrameStats()
        s.feedProduced(100, 16, 4, 1_000 * ms)
        s.reset()
        assertNull(s.summary())
        s.feed(100, 16)
        assertFalse(s.summary()!!.contains("delivery (callback - composed)"))
    }

    // 1.6.4: when the game made each frame (SurfaceTexture timestamp) next to when it reached the panel.

    @Test
    fun withoutProducerTimes_noNewParts() {
        val s = FrameStats()
        s.feed(601, 16)
        val line = s.summary()!!
        assertFalse(line, line.contains("composed timestamp gaps"))
        assertFalse(line, line.contains("delivery (callback - composed)"))
    }

    @Test
    fun gameSideGap_isNamedAsTheGame() {
        val s = FrameStats()
        val start = 1_000 * ms
        val last = s.feedProduced(300, 16, 4, start)
        // The game itself made nothing for 400 ms; every frame still arrives 4 ms after it was made.
        s.feedProduced(300, 16, 4, last + 400 * ms)
        val line = s.summary()!!
        assertTrue(line, line.contains("composed timestamp gaps: > 50 ms 1, worst 400 ms"))
        assertTrue(line, line.contains("delivery (callback - composed): p50 4 ms, p95 4 ms, max 4 ms"))
        assertTrue(line, line.contains("longest gaps: 400 ms at +5.2 s (composed 400 ms)"))
    }

    @Test
    fun deliveryGap_isNamedAsDelivery() {
        val s = FrameStats()
        val start = 1_000 * ms
        var t = s.feedProduced(300, 16, 4, start)
        // The game kept its 16 ms pace, but this frame reached the panel 300 ms after the previous one.
        val made = t - 4 * ms + 16 * ms
        t += 300 * ms
        s.onFrame(t, made)
        s.feedProduced(100, 16, (t - made) / ms, t + 16 * ms)
        val line = s.summary()!!
        assertTrue(line, line.contains("composed timestamp gaps: > 50 ms 0, worst 16 ms"))
        assertTrue(line, line.contains("max 288 ms"))
        assertTrue(line, line.contains("longest gaps: 300 ms at +5.1 s (composed 16 ms)"))
    }

    @Test
    fun implausibleProducerClock_saysNotAvailable() {
        val s = FrameStats()
        var t = 5_000 * ms
        repeat(100) {
            // A timestamp from another clock: far ahead of the arrival time.
            s.onFrame(t, t + 9_000_000 * ms)
            t += 16 * ms
        }
        assertTrue(s.summary()!!.contains("delivery (callback - composed): n/a"))
    }

    @Test
    fun longestGaps_keepsTheFiveWorstOver50ms_withWallClock() {
        val s = FrameStats()
        var t = s.feed(50, 16)
        for (g in listOf(60L, 900L, 70L, 300L, 55L, 80L, 120L, 40L)) {
            t += g * ms
            s.onFrame(t)
            t = s.feed(10, 16, t + 16 * ms)
        }
        val line = s.summary(wallNowMs = 1_000_000L, nowNs = t)!!
        val list = line.substringAfter("longest gaps: ")
        val shown = Regex("""(\d+) ms at """).findAll(list).map { it.groupValues[1].toInt() }.toList()
        assertEquals(listOf(900, 300, 120, 80, 70), shown)
        assertTrue(line, Regex("""900 ms at \d\d:\d\d:\d\d \+[\d.]+ s""").containsMatchIn(line))
    }

    @Test
    fun stallOfSeveralSeconds_stillCountsAsDelivery() {
        val s = FrameStats()
        var t = s.feedProduced(100, 16, 4, 1_000 * ms)
        val made = t - 4 * ms + 16 * ms
        t += 8_500 * ms
        s.onFrame(t, made)
        assertTrue(s.summary()!!.contains("max 8488 ms"))
    }

    @Test
    fun noGapOver50ms_noLongestList() {
        val s = FrameStats()
        s.feed(601, 16)
        assertFalse(s.summary()!!.contains("longest gaps"))
    }

    @Test
    fun trailingSilence_afterSteadyPlay_isReported() {
        val s = FrameStats()
        val last = s.feed(100, 16)
        val line = s.summary(nowNs = last + 2_400 * ms)!!
        assertTrue(line, line.contains("trailing silence 2400 ms"))
    }

    @Test
    fun trailingSilence_afterFewFrames_stillReportsFreeze() {
        val s = FrameStats()
        val last = s.feed(5, 16)
        val line = s.summary(nowNs = last + 1_800 * ms)
        assertNotNull(line)
        assertTrue(line!!, line.contains("5 frames before trailing silence 1800 ms"))
    }

    @Test
    fun noTrailingSilence_whenClosedPromptly() {
        val s = FrameStats()
        val last = s.feed(100, 16)
        val line = s.summary(nowNs = last + 20 * ms)!!
        assertFalse(line, line.contains("trailing silence"))
    }
}
