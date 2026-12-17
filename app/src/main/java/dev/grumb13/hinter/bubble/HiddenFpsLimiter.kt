package dev.grumb13.hinter.bubble

/**
 * Caps games in the bubble at a frame rate with Android's Game Mode (`cmd game`,
 * run as shell by the Shizuku process), and puts their previous game mode back
 * when the limit no longer applies, they go to full screen, or they are closed.
 * Which limit applies is decided by [FpsPolicy] (1.6.5: hidden, screen off, hot;
 * [FPS] is only the default). A game keeps running while capped; it only draws
 * fewer frames.
 *
 * The previous mode is saved ([save]) BEFORE the cap is set, so a crash or a
 * lost Shizuku connection can always be undone later ([uncapAll] at start).
 * Apps Android does not count as games (manifest appCategory) and games that
 * already use a custom game mode are left alone.
 *
 * Thread-safe: mutations are serialized on [opLock] so a late [cap] on the io
 * thread can never race [uncapAll] during service shutdown.
 * [shell] returns the command's output, or null when it could not run.
 */
import java.util.concurrent.ConcurrentHashMap

class HiddenFpsLimiter(
    private val shell: (String) -> String?,
    private val load: () -> Map<String, String>,
    private val save: (Map<String, String>) -> Unit,
    private val log: (String) -> Unit,
    private val supported: () -> Boolean = { true }
) {
    private val opLock = Any()

    // Packages already reported as "not a game" this run (logged once).
    private val notGames = HashSet<String>()

    // Thread-safe in-memory mirror of persisted capped packages so main-thread
    // ring ticks never re-parse SharedPreferences or race with io writes.
    @Volatile
    private var cache: ConcurrentHashMap<String, String>? = null

    private fun state(): ConcurrentHashMap<String, String> {
        cache?.let { return it }
        return synchronized(this) {
            cache ?: ConcurrentHashMap<String, String>().apply {
                putAll(load())
                cache = this
            }
        }
    }

    private fun persistState(map: ConcurrentHashMap<String, String>) {
        save(HashMap(map))
    }

    fun isCapped(pkg: String): Boolean = state().containsKey(pkg)

    // 1.6.5: the limit set per capped package in this run. Unknown after a restart
    // (the cap came from an earlier run), so the next [cap] sets it again.
    private val fpsNow = ConcurrentHashMap<String, Int>()

    /** The limit this app set on [pkg] in this run, or null (none, or not known yet). */
    fun limitOf(pkg: String): Int? = if (isCapped(pkg)) fpsNow[pkg] else null

    /**
     * Limits [pkg] to [fps]. When this app already capped it, only the number
     * changes (the saved previous game mode stays). [why] is for the log.
     */
    fun cap(pkg: String, fps: Int = FPS, why: String = "hidden") = synchronized(opLock) {
        if (!supported()) {
            log("fps limit for $pkg not set: requires Android 13+")
            return
        }
        if (pkg in notGames) return
        val current = state()
        if (current.containsKey(pkg)) {
            val before = fpsNow[pkg]
            if (before == fps) return
            val r = shell("$CMD set --fps $fps $pkg")
            if (isSetFailed(r)) {
                log("fps limit for $pkg not changed to $fps ($why): ${if (r == null) "no connection to Shizuku" else oneLine(r)}")
                return
            }
            fpsNow[pkg] = fps
            log("fps limit for $pkg ${before ?: "?"} -> $fps ($why)")
            return
        }
        val modes = shell("$CMD list-modes $pkg")
        val mode = currentMode(modes)
        when {
            modes == null -> {
                log("fps limit for $pkg not set: no connection to Shizuku")
                return
            }
            isNotGame(modes) -> {
                notGames += pkg
                log("fps limit: Android does not count $pkg as a game - it keeps full speed")
                return
            }
            mode == null -> {
                log("fps limit for $pkg not set: unexpected answer: ${oneLine(modes)}")
                return
            }
            mode == CUSTOM -> {
                log("fps limit for $pkg not set: it already uses a custom game mode")
                return
            }
        }
        current[pkg] = mode!!
        persistState(current)
        val r = shell("$CMD set --fps $fps $pkg")
        if (isSetFailed(r)) {
            current.remove(pkg)
            persistState(current)
            log("fps limit $fps for $pkg ($why) failed (rolled back): ${oneLine(r)}")
            return
        }
        fpsNow[pkg] = fps
        log("fps limit $fps for $pkg ($why; game mode was $mode): ${oneLine(r)}")
    }

    /** Puts [pkg]'s previous game mode back; does nothing when this app never capped it. */
    fun uncap(pkg: String) = synchronized(opLock) {
        val current = state()
        val prev = current[pkg] ?: return
        val mode = restoreModeFor(prev)
        val r1 = shell("$CMD mode $mode $pkg")
        if (isSetFailed(r1)) {
            // Kept in the list: retried on the next start or uncapAll.
            log("fps limit for $pkg not removed: ${if (r1 == null) "no connection to Shizuku" else oneLine(r1)}")
            return
        }
        val r2 = shell("$CMD reset $pkg")
        if (isSetFailed(r2)) {
            // Reset failed or Shizuku dropped mid-command: keep entry for retry.
            log("fps limit reset for $pkg failed: ${if (r2 == null) "no connection to Shizuku" else oneLine(r2)}")
            return
        }
        current.remove(pkg)
        fpsNow.remove(pkg)
        persistState(current)
        log("fps limit removed for $pkg (game mode $mode): ${oneLine(r1)}${if (oneLine(r2).isNotEmpty()) "; ${oneLine(r2)}" else ""}")
    }

    /** Removes every cap this app set, except for [keep]. */
    fun uncapAll(keep: Set<String> = emptySet()) = synchronized(opLock) {
        state().keys.toList().filter { it !in keep }.forEach { uncap(it) }
    }

    companion object {
        const val FPS = 30
        private const val CMD = "/system/bin/cmd game"
        private const val CUSTOM = "custom"
        private val RESTORABLE = setOf("standard", "performance", "battery")
        private val CURRENT_MODE = Regex("current mode: (\\w+)")

        /** The current game mode from `cmd game list-modes <pkg>`, or null. */
        fun currentMode(listModes: String?): String? =
            listModes?.let { CURRENT_MODE.find(it)?.groupValues?.get(1) }

        /** `cmd game` refuses packages without android:appCategory="game". */
        fun isNotGame(output: String): Boolean = output.contains("is not of game type")

        /** Modes `cmd game mode` can set back; anything else becomes standard. */
        fun restoreModeFor(previous: String): String = if (previous in RESTORABLE) previous else "standard"

        /** True when `cmd game set --fps` could not run or reported an error. */
        fun isSetFailed(output: String?): Boolean {
            if (output == null) return true
            val trimmed = output.trim()
            return trimmed.startsWith("Error", ignoreCase = true) ||
                trimmed.contains("Exception", ignoreCase = true) ||
                trimmed.contains("Unknown command", ignoreCase = true) ||
                trimmed.contains("not of game type", ignoreCase = true) ||
                trimmed.contains("Failed", ignoreCase = true)
        }

        private fun oneLine(s: String?): String = s.orEmpty().trim().replace('\n', ' ').take(160)
    }
}
