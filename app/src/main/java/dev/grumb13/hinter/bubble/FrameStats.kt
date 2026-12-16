package dev.grumb13.hinter.bubble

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
 */
class FrameStats {
    // Histogram of gaps in whole ms; the last bucket holds MAX_BUCKET ms or more.
    private val gapsMs = IntArray(MAX_BUCKET + 1)
    private var firstNs = 0L
    private var lastNs = 0L
    private var frames = 0
    private var worstMs = 0L

    /** A frame reached the panel at [nowNs] (System.nanoTime). */
    fun onFrame(nowNs: Long) {
        if (frames > 0) {
            val gap = (nowNs - lastNs) / 1_000_000L
            if (gap < 0) return
            gapsMs[gap.coerceAtMost(MAX_BUCKET.toLong()).toInt()]++
            if (gap > worstMs) worstMs = gap
        } else {
            firstNs = nowNs
        }
        lastNs = nowNs
        frames++
    }

    /** One line, or null when too few frames arrived to say anything. */
    fun summary(): String? {
        if (frames < MIN_FRAMES) return null
        val gaps = frames - 1
        val typical = percentile(gaps, 50)
        // p95/p99 show slow stretches the median hides; a screen switching
        // between 120 and 60 Hz makes 17 ms gaps "hitches" against an 8 ms
        // median, so read hitches together with these and the > 50 ms count.
        val p95 = percentile(gaps, 95)
        val p99 = percentile(gaps, 99)
        val hitchOver = maxOf(typical * 2, MIN_HITCH_MS)
        var hitches = 0
        var over50 = 0
        for (ms in gapsMs.indices) {
            if (ms > hitchOver) hitches += gapsMs[ms]
            if (ms > 50) over50 += gapsMs[ms]
        }
        val secs = (lastNs - firstNs) / 1e9
        val fps = if (secs > 0) gaps / secs else 0.0
        return String.format(
            Locale.ROOT,
            "%d frames in %.1f s (%.1f fps), typical gap %d ms, p95 %d ms, p99 %d ms, hitches (gap > %d ms) %d, gaps > 50 ms %d, worst gap %d ms",
            frames, secs, fps, typical, p95, p99, hitchOver, hitches, over50, worstMs
        )
    }

    fun reset() {
        gapsMs.fill(0)
        firstNs = 0L
        lastNs = 0L
        frames = 0
        worstMs = 0L
    }

    private fun percentile(total: Int, p: Int): Int {
        val target = (total.toLong() * p + 99) / 100
        var acc = 0L
        for (ms in gapsMs.indices) {
            acc += gapsMs[ms]
            if (acc >= target) return ms
        }
        return MAX_BUCKET
    }

    companion object {
        const val MAX_BUCKET = 1000
        const val MIN_FRAMES = 30
        const val MIN_HITCH_MS = 4
    }
}
