package dev.grumb13.hinter.bubble

import java.util.concurrent.ConcurrentHashMap

/**
 * 1.7.0 "Mute hidden apps": apps in the bubble that you are not looking at make no
 * sound. Uses the app op PLAY_AUDIO (`cmd appops`, run as shell by the Shizuku
 * process): `ignore` silences the app in Android's audio mixer at once, and `allow`
 * gives the sound back at once (emulator test 18/12; `default` after `ignore` did
 * not bring it back, so a previous `default` is restored as `allow`, which is what
 * `default` means for PLAY_AUDIO).
 *
 * The previous mode is saved ([save]) BEFORE the app is muted, so a crash or a lost
 * Shizuku connection is undone at the next start ([unmuteAll]). Android keeps the
 * app op after Hinter stops, so a leftover would keep the app silent outside Hinter.
 * An app that was already silenced by someone else is left alone.
 *
 * Thread-safe: mutations are serialized on [opLock]; meant for the shell queue.
 * [shell] returns the command's output, or null when it could not run.
 */
class HiddenAudioMuter(
    private val shell: (String) -> String?,
    private val load: () -> Map<String, String>,
    private val save: (Map<String, String>) -> Unit,
    private val log: (String) -> Unit
) {
    private val opLock = Any()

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

    fun isMuted(pkg: String): Boolean = state().containsKey(pkg)

    /** Silences [pkg]; does nothing when this app already did, or someone else did. */
    fun mute(pkg: String) = synchronized(opLock) {
        val current = state()
        if (current.containsKey(pkg)) return
        val got = shell("$CMD get $pkg $OP")
        val mode = currentMode(got)
        when {
            got == null -> {
                log("sound for $pkg not muted: no connection to Shizuku")
                return
            }
            mode == null -> {
                log("sound for $pkg not muted: unexpected answer: ${oneLine(got)}")
                return
            }
            mode == MUTED -> {
                log("sound for $pkg was already muted outside Hinter - left as it is")
                return
            }
        }
        current[pkg] = mode!!
        save(HashMap(current))
        val r = shell("$CMD set $pkg $OP $MUTED")
        if (isFailed(r)) {
            if (dev.grumb13.hinter.services.commandUncertain(r)) {
                log("sound change for $pkg uncertain; keeping restore entry")
                return
            }
            current.remove(pkg)
            save(HashMap(current))
            log("sound for $pkg not muted (rolled back): ${if (r == null) "no connection to Shizuku" else oneLine(r)}")
            return
        }
        log("sound for $pkg muted while hidden (was $mode)")
    }

    /** Gives [pkg] its sound back; does nothing when this app never muted it. */
    fun unmute(pkg: String) = synchronized(opLock) {
        val current = state()
        val prev = current[pkg] ?: return
        // A watchdog or the owner may already have changed the mode. Never
        // replay a stale journal entry over a newer, non-muted choice.
        val now = currentMode(shell("$CMD get $pkg $OP"))
        if (now == null) {
            log("sound for $pkg not checked; keeping the restore entry")
            return
        }
        if (now != MUTED || prev !in KNOWN || prev == MUTED) {
            current.remove(pkg)
            save(HashMap(current))
            log("sound for $pkg left unchanged ($now)")
            return
        }
        val mode = restoreModeFor(prev)
        val r = shell("$CMD set $pkg $OP $mode")
        if (isFailed(r)) {
            // Kept in the list: retried on the next start or unmuteAll.
            log("sound for $pkg not given back: ${if (r == null) "no connection to Shizuku" else oneLine(r)}")
            return
        }
        current.remove(pkg)
        save(HashMap(current))
        log("sound for $pkg back ($mode)")
    }

    /** Gives every app this app muted its sound back, except [keep]. */
    fun unmuteAll(keep: Set<String> = emptySet()) = synchronized(opLock) {
        state().keys.toList().filter { it !in keep }.forEach { unmute(it) }
    }

    companion object {
        private const val CMD = "/system/bin/cmd appops"
        private const val OP = "PLAY_AUDIO"
        private const val MUTED = "ignore"
        private val MODE = Regex("""\bPLAY_AUDIO\s*:\s*(\w+)(?=;|\s|$)""", RegexOption.IGNORE_CASE)

        /**
         * The mode from `cmd appops get <pkg> PLAY_AUDIO` ("PLAY_AUDIO: allow"), or null.
         * An app whose PLAY_AUDIO was never set answers "No operations." (+ "Default mode:
         * allow", emulator 19/12): that is `default`.
         */
        fun currentMode(output: String?): String? = output?.let {
            if (isFailed(it)) return null
            val modes = MODE.findAll(it).map { m -> m.groupValues[1].lowercase() }.distinct().toList()
            if (modes.isEmpty() && it.trimStart().startsWith("No operations", true)) "default"
            else modes.singleOrNull()?.takeIf { mode -> mode in KNOWN }
        }

        /** `default` and anything unknown come back as `allow` (see the class comment). */
        fun restoreModeFor(previous: String): String =
            if (previous == "default" || previous == MUTED || previous !in KNOWN) "allow" else previous

        private val KNOWN = setOf("allow", "ignore", "deny", "default", "foreground")

        /** True when the command could not run or reported an error (`Error: No UID for …`). */
        fun isFailed(output: String?): Boolean {
            if (output == null) return true
            val t = output.trim()
            return t.startsWith("Error", ignoreCase = true) || t.contains("Exception", ignoreCase = true) ||
                t.contains("permission", true) || t.contains("failed", true) ||
                t.contains("Unknown", ignoreCase = true)
        }

        private fun oneLine(s: String?): String = s.orEmpty().trim().replace('\n', ' ').take(160)
    }
}
