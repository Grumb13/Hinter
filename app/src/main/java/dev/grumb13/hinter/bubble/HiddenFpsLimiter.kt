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

    fun isCapped(pkg: String): Boolean = fpsNow.containsKey(pkg)

    fun needsRestore(pkg: String): Boolean = state().containsKey(pkg)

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
            explained.remove(pkg)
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
            if (dev.grumb13.hinter.services.commandUncertain(r)) {
                log("fps limit for $pkg uncertain; keeping restore entry")
                return
            }
            current.remove(pkg)
            persistState(current)
            log("fps limit $fps for $pkg ($why) failed (rolled back): ${oneLine(r)}")
            return
        }
        fpsNow[pkg] = fps
        explained.remove(pkg)
        log("fps limit $fps for $pkg ($why; game mode was $mode): ${oneLine(r)}")
    }

    // 1.7.0: the last diagnostic outcome explained per package this run. It only
    // suppresses a repeated identical log line; it never gates the checks or repairs.
    private val explained = HashMap<String, String>()

    private fun explain(pkg: String, key: String, line: String): String? {
        if (explained[pkg] == key) return null
        explained[pkg] = key
        return line
    }

    /**
     * 1.7.0: [pkg] drew [measured] fps while hidden, clearly above the limit this app
     * set ([LimitWatch]). When its game mode is no longer custom (Samsung's game service
     * switched it, S25 Ultra log 18/12), the limit is set again. When it still is, the
     * limit is in place but not kept: what SurfaceFlinger holds for [uid] is logged once.
     * Returns the log line, or null when there is nothing to say.
     */
    fun verify(pkg: String, measured: Double, uid: Int?): String? = synchronized(opLock) {
        val fps = fpsNow[pkg] ?: return null
        if (!isCapped(pkg)) return null
        val drew = String.format(java.util.Locale.ROOT, "%.1f", measured)
        val modes = shell("$CMD list-modes $pkg") ?: return explain(
            pkg,
            "no-connection",
            "fps limit for $pkg not checked: requested $fps fps (Hinter), reader $drew fps; no connection to Shizuku"
        )
        val mode = currentMode(modes)
            ?: return explain(
                pkg,
                "unexpected-${oneLine(modes)}",
                "fps limit for $pkg not checked: requested $fps fps (Hinter), reader $drew fps; unexpected answer: ${oneLine(modes)}"
            )
        if (mode != CUSTOM) {
            // An external change switched the mode behind Hinter's back. Save that
            // mode as the one to restore, so uncap does not put a stale older mode back.
            val current = state()
            if (current[pkg] != mode) {
                current[pkg] = mode
                persistState(current)
            }
            val r = shell("$CMD set --fps $fps $pkg")
            val failed = isSetFailed(r)
            return explain(
                pkg,
                "mode-$mode-${if (failed) "failed" else "reset"}",
                if (failed) "fps limit for $pkg: requested $fps fps (Hinter), reader $drew fps; game mode had become $mode and setting it again failed: ${oneLine(r)}"
                else "fps limit for $pkg: requested $fps fps (Hinter), reader $drew fps; game mode had become $mode (not by Hinter), so the limit is set again"
            )
        }
        val sf = if (uid != null) shell("/system/bin/dumpsys SurfaceFlinger --scheduler") else null
        // Custom mode alone does not prove that SurfaceFlinger holds the requested limit.
        // If the override table is readable and has no matching override for this uid,
        // set the limit again instead of trusting the mode string.
        if (sf != null && uid != null && GAME_OVERRIDES.containsMatchIn(sf)) {
            val held = sfOverrideFps(sf, uid)
            if (held == null || kotlin.math.abs(held - fps) > 0.5) {
                val r = shell("$CMD set --fps $fps $pkg")
                val seen = held?.let { "$it fps" } ?: "no override for uid $uid"
                val failed = isSetFailed(r)
                return explain(
                    pkg,
                    "surfaceflinger-$seen-${if (failed) "failed" else "reset"}",
                    if (failed) "fps limit for $pkg: requested $fps fps (Hinter), reader $drew fps; game mode custom but SurfaceFlinger had $seen and setting it again failed: ${oneLine(r)}"
                    else "fps limit for $pkg: requested $fps fps (Hinter), reader $drew fps; game mode custom but SurfaceFlinger had $seen (not $fps fps), so the limit is set again"
                )
            }
        }
        if (sf == null && uid != null) {
            return explain(
                pkg,
                "surfaceflinger-unread",
                "fps limit for $pkg: requested $fps fps (Hinter), reader $drew fps; game mode custom; SurfaceFlinger: not read"
            )
        }
        val summary = sfSummary(sf, uid)
        return explain(
            pkg,
            "ok-$mode-$summary",
            "fps limit for $pkg: requested $fps fps (Hinter), reader $drew fps; game mode $mode; SurfaceFlinger: $summary"
        )
    }

    /** Puts [pkg]'s previous game mode back; does nothing when this app never capped it. */
    fun uncap(pkg: String) = synchronized(opLock) {
        val current = state()
        val prev = current[pkg] ?: return
        var mode = restoreModeFor(prev)
        var r1 = shell("$CMD mode $mode $pkg")
        // 1.7.0: Samsung answered "Game mode: performance not supported by …" (18/12);
        // standard is always there.
        if (mode != "standard" && isNotSupported(r1)) {
            mode = "standard"
            r1 = shell("$CMD mode $mode $pkg")
        }
        if (isSetFailed(r1)) {
            // Kept in the list: retried on the next start or uncapAll.
            log("fps limit for $pkg not removed: ${if (r1 == null) "no connection to Shizuku" else oneLine(r1)}")
            return
        }
        // Mode restoration removes the active intervention. A failed reset
        // leaves cleanup work, not an active cap or a reason to re-verify it.
        fpsNow.remove(pkg)
        val r2 = shell("$CMD reset $pkg")
        if (isSetFailed(r2)) {
            // Reset failed or Shizuku dropped mid-command: keep entry for retry.
            log("fps limit reset for $pkg failed: ${if (r2 == null) "no connection to Shizuku" else oneLine(r2)}")
            return
        }
        current.remove(pkg)
        explained.remove(pkg)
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
        private val CURRENT_MODE = Regex("current mode:\\s*(\\w+)", RegexOption.IGNORE_CASE)

        /** The current game mode from `cmd game list-modes <pkg>`, or null. */
        fun currentMode(listModes: String?): String? =
            listModes?.takeUnless(::isSetFailed)?.let { CURRENT_MODE.find(it)?.groupValues?.get(1)?.lowercase() }

        /** `cmd game mode` refused a mode the game does not offer (now). */
        fun isNotSupported(output: String?): Boolean = output?.contains("not supported", ignoreCase = true) == true

        private val GAME_OVERRIDES = Regex("\\(uid, gameModeOverride, gameDefaultOverride\\)=([^\\n]*)")
        private val OVERRIDE_ENTRY = Regex("\\{(\\d+), ([\\d.]+) ([\\d.]+)\\}")
        private val OVERRIDE_ENABLED = Regex("enableFrameRateOverride=(\\w+)")
        private val RENDER_RATE = Regex("renderRate=([\\d.]+ Hz)")

        /**
         * 1.7.0: what `dumpsys SurfaceFlinger --scheduler` holds for [uid], in one line:
         * its Game Mode override (the limit as SurfaceFlinger applies it), whether frame-rate
         * overrides are enabled on the displays, and the render rates. Format seen on the
         * Android 17 emulator: `(uid, gameModeOverride, gameDefaultOverride)={10241, 30 0}`.
         */
        fun sfSummary(dump: String?, uid: Int?): String {
            if (dump == null || uid == null) return "not read"
            val line = GAME_OVERRIDES.find(dump)?.groupValues?.get(1)
                ?: return "no Game Mode override table (format not recognised)"
            val entry = OVERRIDE_ENTRY.findAll(line).firstOrNull { it.groupValues[1] == uid.toString() }
            val override = if (entry == null) "no override for uid $uid"
            else "override for uid $uid: ${entry.groupValues[2]} fps (game default ${entry.groupValues[3]})"
            val enabled = OVERRIDE_ENABLED.findAll(dump).map { it.groupValues[1] }.toList().distinct()
            val rates = RENDER_RATE.findAll(dump).map { it.groupValues[1] }.toList().distinct()
            return override +
                ", frame-rate override enabled: ${enabled.joinToString("/").ifEmpty { "?" }}" +
                ", render rate ${rates.joinToString("/").ifEmpty { "?" }}"
        }

        /** The game-mode frame-rate override for [uid] in a SurfaceFlinger scheduler dump, or null. */
        fun sfOverrideFps(dump: String, uid: Int): Double? {
            val line = GAME_OVERRIDES.find(dump)?.groupValues?.get(1) ?: return null
            return OVERRIDE_ENTRY.findAll(line)
                .firstOrNull { it.groupValues[1] == uid.toString() }
                ?.groupValues?.get(2)?.toDoubleOrNull()
        }

        /** `cmd game` refuses packages without android:appCategory="game". */
        fun isNotGame(output: String): Boolean = output.contains("is not of game type")

        /** Modes `cmd game mode` can set back; anything else becomes standard. */
        fun restoreModeFor(previous: String): String = if (previous in RESTORABLE) previous else "standard"

        /** True when `cmd game set --fps` could not run or reported an error. */
        fun isSetFailed(output: String?): Boolean {
            if (output == null) return true
            val trimmed = output.trim()
            return trimmed.startsWith("Error", ignoreCase = true) ||
                isNotSupported(trimmed) || trimmed.contains("permission denied", true) ||
                trimmed.contains("Exception", ignoreCase = true) ||
                trimmed.contains("Unknown command", ignoreCase = true) ||
                trimmed.contains("not of game type", ignoreCase = true) ||
                trimmed.contains("Failed", ignoreCase = true)
        }

        private fun oneLine(s: String?): String = s.orEmpty().trim().replace('\n', ' ').take(160)
    }
}
