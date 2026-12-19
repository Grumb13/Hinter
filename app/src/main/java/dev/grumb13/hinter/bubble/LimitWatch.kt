package dev.grumb13.hinter.bubble

/**
 * 1.7.0: tells when a hidden app draws clearly above the frame-rate limit Hinter set
 * on it, so the limit can be checked ([HiddenFpsLimiter.verify]). On a Galaxy S25
 * Ultra (log 18/12) Samsung's game service switched the game mode by itself, which
 * drops the custom mode and its limit: the game drew 37-48 fps against 30.
 *
 * Fed from the existing 10 s ring look (no timer of its own). One look over the
 * limit can still hold frames from before the limit, so it takes [needed] looks in
 * a row, and one check per app per [RECHECK_MS] at most. Pure, so it is unit-tested.
 */
class LimitWatch(private val needed: Int = 2) {
    private val over = HashMap<String, Int>()
    private val lastCheck = HashMap<String, Long>()

    /**
     * One look at [pkg]: it drew [fps] over the last [windowMs] while its limit is
     * [limit] (null = none known). True when the limit should be checked now.
     */
    fun onSample(pkg: String, fps: Double?, windowMs: Long, limit: Int?, now: Long): Boolean {
        if (fps == null || limit == null || windowMs < MIN_WINDOW_MS || !isOver(fps, limit)) {
            over.remove(pkg)
            return false
        }
        val n = (over[pkg] ?: 0) + 1
        over[pkg] = n
        if (n < needed) return false
        val last = lastCheck[pkg]
        if (last != null && now - last < RECHECK_MS) return false
        lastCheck[pkg] = now
        over.remove(pkg)
        return true
    }

    /** Only the apps in [pkgs] are kept (the others left the bubble). */
    fun retain(pkgs: Set<String>) {
        over.keys.retainAll(pkgs)
        lastCheck.keys.retainAll(pkgs)
    }

    companion object {
        /** Shorter looks (the panel was just closed) say too little. */
        const val MIN_WINDOW_MS = 8_000L

        /** At most one check per app per minute. */
        const val RECHECK_MS = 60_000L

        /** Clearly above [limit]: 15 % plus one frame (30 -> over 35.5; Pixel stayed at 17-30). */
        fun isOver(fps: Double, limit: Int): Boolean = fps > limit * 1.15 + 1
    }
}
