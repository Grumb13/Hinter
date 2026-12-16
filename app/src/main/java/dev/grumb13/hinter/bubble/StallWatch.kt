package dev.grumb13.hinter.bubble

/**
 * Lab 8d: notices a game that has almost stopped drawing while its display is
 * on - it hangs. Phone log 13/12 11:44: Souls drew about one frame a second
 * from the moment it was added (panel and hidden alike, display ON), and it
 * still hung on the main screen until it was restarted.
 *
 * Only apps that draw all the time are watched (games: a still menu of an
 * ordinary app legitimately draws nothing). A look counts only when it covers
 * at least [minWindowMs] and the display is on; a display that is off sleeps,
 * which is not a hang. The app counts as stuck after [stallMs] of looks under
 * [lowFps], and as running again at [healthyFps] or more. Main thread only.
 */
class StallWatch(
    private val lowFps: Double = LOW_FPS,
    private val healthyFps: Double = HEALTHY_FPS,
    private val stallMs: Long = STALL_MS,
    private val minWindowMs: Long = MIN_WINDOW_MS
) {
    enum class Verdict { OK, STALLED_NOW, STALLED, RECOVERED }

    private class Track {
        var lowSince = -1L
        var stalled = false
    }

    private val tracks = HashMap<String, Track>()

    fun isStalled(pkg: String): Boolean = tracks[pkg]?.stalled == true

    /** How long [pkg] has drawn under the low mark, in ms (0 = not low now). */
    fun lowForMs(pkg: String, now: Long): Long {
        val since = tracks[pkg]?.lowSince ?: -1L
        return if (since < 0) 0L else now - since
    }

    /**
     * One look at [pkg]: [fps] frames per second over the last [windowMs]
     * (null = not measured), [displayOn] = its display is ON, [drawsAlways] =
     * it normally draws all the time (Android counts it as a game), [now] in ms.
     */
    fun look(pkg: String, fps: Double?, windowMs: Long, displayOn: Boolean, drawsAlways: Boolean, now: Long): Verdict {
        val t = tracks.getOrPut(pkg) { Track() }
        if (!displayOn) t.lowSince = -1L
        if (fps == null || windowMs < minWindowMs || !displayOn || !drawsAlways) {
            return if (t.stalled) Verdict.STALLED else Verdict.OK
        }
        return when {
            fps >= healthyFps -> {
                t.lowSince = -1L
                if (t.stalled) {
                    t.stalled = false
                    Verdict.RECOVERED
                } else {
                    Verdict.OK
                }
            }

            fps < lowFps -> {
                if (t.lowSince < 0) t.lowSince = now
                when {
                    t.stalled -> Verdict.STALLED
                    now - t.lowSince >= stallMs -> {
                        t.stalled = true
                        Verdict.STALLED_NOW
                    }

                    else -> Verdict.OK
                }
            }

            else -> {
                // Slow, but drawing: not a hang, and not running again either.
                t.lowSince = -1L
                if (t.stalled) Verdict.STALLED else Verdict.OK
            }
        }
    }

    /** The screen went off: low stretches start over when it is back. */
    fun restartTimers() {
        tracks.values.forEach { it.lowSince = -1L }
    }

    fun forget(pkg: String) {
        tracks.remove(pkg)
    }

    companion object {
        /** Under this, a game counts as hardly drawing (Souls hung at ~1-5 fps; hidden it normally draws 30+). */
        const val LOW_FPS = 8.0
        const val HEALTHY_FPS = 15.0
        const val STALL_MS = 45_000L
        const val MIN_WINDOW_MS = 1_000L
    }
}

/** Lab 8d: the text of the "stuck probe" log line (pure, unit-tested). */
object StallProbe {
    private val INTERESTING = Regex("(?i)unity|gfx|render|gl")
    private val PROCESS_KEYS = Regex("(?i)procstate|frozen|curadj|setadj|cached|killed")

    /** The first pid in `pidof` output, or null. */
    fun pid(pidof: String?): Int? = pidof?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.toIntOrNull()

    /**
     * `ps -T -p PID -o TID,S,WCHAN,CMD`: the thread count per state, then the
     * main thread and up to [maxNamed] render threads with state and wait point.
     */
    fun threads(ps: String?, pid: Int, maxNamed: Int = 5): String {
        if (ps.isNullOrBlank()) return "threads unavailable"
        val rows = ps.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
            .map { it.split(Regex("\\s+"), limit = 4) }
            .filter { it.size >= 2 && it[0].toIntOrNull() != null }
            .toList()
        if (rows.isEmpty()) return "threads unavailable: ${ps.trim().take(80)}"
        val states = rows.groupingBy { it[1] }.eachCount().entries.sortedByDescending { it.value }
            .joinToString { "${it.key} ${it.value}" }
        fun describe(r: List<String>): String {
            val name = r.getOrNull(3) ?: "?"
            val wait = r.getOrNull(2)?.takeIf { it != "0" && it != "-" }
            return "$name ${r[1]}${wait?.let { " ($it)" } ?: ""}"
        }
        val main = rows.firstOrNull { it[0].toIntOrNull() == pid }
        val named = rows.filter { it !== main && INTERESTING.containsMatchIn(it.getOrNull(3).orEmpty()) }.take(maxNamed)
        return buildString {
            append("${rows.size} threads ($states)")
            main?.let { append("; main ").append(describe(it)) }
            if (named.isNotEmpty()) append("; ").append(named.joinToString("; ") { describe(it) })
        }
    }

    /** The state lines of `dumpsys activity processes <pkg>`, shortened. */
    fun process(dump: String?, maxLines: Int = 4): String {
        if (dump.isNullOrBlank()) return "process state unavailable"
        val lines = dump.lineSequence().map { it.trim() }
            .filter { PROCESS_KEYS.containsMatchIn(it) }
            .map { it.take(140) }
            .distinct()
            .take(maxLines)
            .toList()
        return if (lines.isEmpty()) "no state lines" else lines.joinToString(" | ")
    }
}
