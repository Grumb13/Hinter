package dev.grumb13.hinter.bubble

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
        assertTrue(line, line!!.contains("typical gap 16 ms"))
        assertTrue(line, line.contains("hitches (gap > 32 ms) 0"))
        assertTrue(line, line.contains("gaps > 50 ms 0"))
        assertTrue(line, line.contains("worst gap 16 ms"))
    }

    @Test
    fun steady30fps_isNotAHitch() {
        val s = FrameStats()
        s.feed(301, 33)
        val line = s.summary()!!
        assertTrue(line, line.contains("typical gap 33 ms"))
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
        assertTrue(line, line.contains("worst gap 120 ms"))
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
        assertTrue(line, line.contains("typical gap 16 ms"))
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
        s.feed(100, 16)
        s.reset()
        assertNull(s.summary())
    }
}
