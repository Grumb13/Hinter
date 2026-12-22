package dev.grumb13.hinter.bubble

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Frame pacing of the panel while one app is shown: the moments frames reached
 * the panel, summed up as ONE log line when the panel closes, so nothing is
 * written to disk while playing.
 *
 * A hitch is a gap of more than twice the typical (median) gap, so a game that
 * runs steadily at 30 or 60 fps shows no hitches. Gaps also include moments
 * where the game drew nothing new (a still menu), so read hitches together
 * with what was on screen.
 *
 * 1.7.1: the report separates three measurements instead of mixing them:
 * - "callback gaps": time between SurfaceTexture callback arrivals (what the
 *   panel's main thread saw, including delivery');
 * - "composed timestamp gaps": time between the composed frame timestamps the
 *   game/compositor stamped on the frames (game or compositor production);
 * - "delivery (callback - composed)": how long after composing the callback ran
 *   (compositor or Hinter's main thread was busy).
 * "longest gaps" lists the five callback gaps over 50 ms with their time and
 * composed timestamp gap, so a hitch can be matched to what happened. The
 * timestamp is only trusted for the delivery figure when it lies within
 * [MAX_DELAY_MS] before the callback (same clock).
 */
class FrameStats {
    // Histogram of gaps in whole ms; the last bucket holds MAX_BUCKET ms or more.
    private val gapsMs = IntArray(MAX_BUCKET + 1)
    private var firstNs = 0L
    private var lastNs = 0L
    private var frames = 0
    private var worstMs = 0L

    // Game side: gaps between the times the frames were made.
    private var lastMadeNs = 0L
    private var madeGaps = 0
    private var madeOver50 = 0
    private var madeWorstMs = 0L

    // Delivery delay (arrival - made) in whole ms, for frames whose times share a clock.
    private val delayMs = IntArray(MAX_BUCKET + 1)
    private var delays = 0
    private var delayWorstMs = 0L

    // The longest arrival gaps over 50 ms, longest first: gap, arrival time, game-side gap (-1 unknown).
    private val topGapMs = LongArray(TOP_GAPS)
    private val topEndNs = LongArray(TOP_GAPS)
    private val topMadeMs = LongArray(TOP_GAPS)
    private var topCount = 0

    /**
     * A frame reached the panel at [nowNs] (System.nanoTime). [madeNs] is when the
     * game made it (SurfaceTexture.getTimestamp), or 0 when unknown.
     */
    fun onFrame(nowNs: Long, madeNs: Long = 0L) {
        var madeGap = -1L
        if (madeNs > 0L) {
            if (lastMadeNs > 0L && madeNs > lastMadeNs) {
                madeGap = (madeNs - lastMadeNs) / 1_000_000L
                madeGaps++
                if (madeGap > 50) madeOver50++
                if (madeGap > madeWorstMs) madeWorstMs = madeGap
            }
            lastMadeNs = madeNs
            val delay = nowNs - madeNs
            if (delay >= 0L && delay <= MAX_DELAY_MS * 1_000_000L) {
                val d = delay / 1_000_000L
                delayMs[d.coerceAtMost(MAX_BUCKET.toLong()).toInt()]++
                delays++
                if (d > delayWorstMs) delayWorstMs = d
            }
        }
        if (frames > 0) {
            val gap = (nowNs - lastNs) / 1_000_000L
            if (gap < 0) return
            gapsMs[gap.coerceAtMost(MAX_BUCKET.toLong()).toInt()]++
            if (gap > worstMs) worstMs = gap
            if (gap > 50) noteLongGap(gap, nowNs, madeGap)
        } else {
            firstNs = nowNs
        }
        lastNs = nowNs
        frames++
    }

    /** Keeps the [TOP_GAPS] longest gaps, longest first. */
    private fun noteLongGap(gap: Long, endNs: Long, madeGap: Long) {
        if (topCount == TOP_GAPS && gap <= topGapMs[TOP_GAPS - 1]) return
        var i = if (topCount < TOP_GAPS) topCount++ else TOP_GAPS - 1
        while (i > 0 && topGapMs[i - 1] < gap) {
            topGapMs[i] = topGapMs[i - 1]
            topEndNs[i] = topEndNs[i - 1]
            topMadeMs[i] = topMadeMs[i - 1]
            i--
        }
        topGapMs[i] = gap
        topEndNs[i] = endNs
        topMadeMs[i] = madeGap
    }

    /**
     * One line, or null when too few frames arrived to say anything (unless a
     * trailing silence of at least [MIN_TRAILING_FREEZE_MS] occurred after at
     * least one frame, so a freeze right after launch/reparent is still logged).
     * With [wallNowMs] (System.currentTimeMillis at [nowNs]) each long gap also
     * names its time of day.
     */
    fun summary(wallNowMs: Long? = null, nowNs: Long = lastNs): String? {
        val trailingMs = if (frames > 0 && nowNs > lastNs) (nowNs - lastNs) / 1_000_000L else 0L
        if (frames < MIN_FRAMES) {
            if (frames > 0 && trailingMs >= MIN_TRAILING_FREEZE_MS) {
                return "$frames frames before trailing silence $trailingMs ms"
            }
            return null
        }
        val gaps = frames - 1
        val typical = percentile(gapsMs, gaps, 50)
        // p95/p99 show slow stretches the median hides; a screen switching
        // between 120 and 60 Hz makes 17 ms gaps "hitches" against an 8 ms
        // median, so read hitches together with these and the > 50 ms count.
        val p95 = percentile(gapsMs, gaps, 95)
        val p99 = percentile(gapsMs, gaps, 99)
        val hitchOver = maxOf(typical * 2, MIN_HITCH_MS)
        var hitches = 0
        var over50 = 0
        for (ms in gapsMs.indices) {
            if (ms > hitchOver) hitches += gapsMs[ms]
            if (ms > 50) over50 += gapsMs[ms]
        }
        val secs = (lastNs - firstNs) / 1e9
        val fps = if (secs > 0) gaps / secs else 0.0
        val line = StringBuilder(
            String.format(
                Locale.ROOT,
                "%d frames in %.1f s (%.1f fps), callback gaps: typical %d ms, p95 %d ms, p99 %d ms, hitches (gap > %d ms) %d, gaps > 50 ms %d, worst %d ms",
                frames, secs, fps, typical, p95, p99, hitchOver, hitches, over50, worstMs
            )
        )
        if (madeGaps > 0) {
            line.append("; composed timestamp gaps: > 50 ms ").append(madeOver50).append(", worst ").append(madeWorstMs).append(" ms")
            if (delays > 0) {
                line.append("; delivery (callback - composed): p50 ").append(percentile(delayMs, delays, 50))
                    .append(" ms, p95 ").append(percentile(delayMs, delays, 95))
                    .append(" ms, max ").append(delayWorstMs).append(" ms")
            } else {
                line.append("; delivery (callback - composed): n/a")
            }
        }
        if (topCount > 0) {
            val clock = wallNowMs?.let { SimpleDateFormat("HH:mm:ss", Locale.ROOT) }
            line.append("; longest gaps: ")
            for (i in 0 until topCount) {
                if (i > 0) line.append(", ")
                line.append(topGapMs[i]).append(" ms at ")
                if (clock != null) {
                    val wall = wallNowMs - (nowNs - topEndNs[i]) / 1_000_000L
                    line.append(clock.format(Date(wall))).append(' ')
                }
                line.append(String.format(Locale.ROOT, "+%.1f s", (topEndNs[i] - firstNs) / 1e9))
                if (topMadeMs[i] >= 0) line.append(" (composed ").append(topMadeMs[i]).append(" ms)")
            }
        }
        if (trailingMs > 50L) {
            line.append("; trailing silence ").append(trailingMs).append(" ms")
        }
        return line.toString()
    }

    fun reset() {
        gapsMs.fill(0)
        firstNs = 0L
        lastNs = 0L
        frames = 0
        worstMs = 0L
        lastMadeNs = 0L
        madeGaps = 0
        madeOver50 = 0
        madeWorstMs = 0L
        delayMs.fill(0)
        delays = 0
        delayWorstMs = 0L
        topCount = 0
    }

    private fun percentile(hist: IntArray, total: Int, p: Int): Int {
        val target = (total.toLong() * p + 99) / 100
        var acc = 0L
        for (ms in hist.indices) {
            acc += hist[ms]
            if (acc >= target) return ms
        }
        return MAX_BUCKET
    }

    companion object {
        const val MAX_BUCKET = 1000
        const val MIN_FRAMES = 30
        const val MIN_HITCH_MS = 4
        /** How many of the longest gaps the line lists. */
        const val TOP_GAPS = 5
        /**
         * A made-to-arrival delay longer than this (or negative) means the two times use
         * different clocks. Generous on purpose: a real stall of several seconds must count.
         */
        const val MAX_DELAY_MS = 60_000L
        /** Trailing silence after < MIN_FRAMES that is still reported as a likely freeze. */
        const val MIN_TRAILING_FREEZE_MS = 500L
    }
}
