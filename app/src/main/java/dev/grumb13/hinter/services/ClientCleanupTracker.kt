package dev.grumb13.hinter.services

import dev.grumb13.hinter.bubble.AwakeLocks
import dev.grumb13.hinter.bubble.HiddenAudioMuter
import dev.grumb13.hinter.bubble.HiddenFpsLimiter

/**
 * Root-process bookkeeping for the client watchdog (review F2): what the app has
 * changed in the system through executeCommand and not yet undone. When the app's
 * process dies without stopping the bubble, [cleanupCommands] undoes it.
 *
 * Tracked from the commands themselves (CommandPolicy shapes), so the app sends
 * nothing extra:
 * - `cmd power set-wakelock acquire|release -d N …`: the bubble-display wake locks held.
 * - `cmd game list-modes <pkg>`: the game mode a later cap has to restore.
 * - `cmd game set --fps N <pkg>` / `cmd game reset <pkg>`: the 30 fps caps in force.
 *
 * Thread-safe: executeCommand runs on several binder threads.
 */
internal class ClientCleanupTracker {
    private val lock = Any()
    private val wakeLocks = LinkedHashSet<Int>()
    private val lastMode = HashMap<String, String>()
    private val capped = LinkedHashMap<String, String>()
    private val lastAudio = HashMap<String, String>()
    private val muted = LinkedHashMap<String, String>()

    /** Records [argv] (already allowed by CommandPolicy) after it ran with [output]. */
    fun noteCommand(argv: List<String>, output: String?) {
        if (argv.getOrNull(0) != "/system/bin/cmd") return
        synchronized(lock) {
            when {
                argv.getOrNull(1) == "appops" && argv.getOrNull(4) == "PLAY_AUDIO" -> {
                    val pkg = argv[3]
                    when (argv[2]) {
                        "get" -> {
                            lastAudio.remove(pkg)
                            val mode = HiddenAudioMuter.currentMode(output) ?: return
                            if (mode != "ignore") {
                                muted.remove(pkg)
                                lastAudio[pkg] = mode
                            }
                        }
                        "set" -> {
                            val before = lastAudio.remove(pkg)
                            if (HiddenAudioMuter.isFailed(output)) return
                            if (argv[5] != "ignore") muted.remove(pkg)
                            else if (before != null) muted.putIfAbsent(pkg, HiddenAudioMuter.restoreModeFor(before))
                        }
                    }
                }
                output == null || output.startsWith("Error", true) -> return
                argv.getOrNull(1) == "power" && argv.getOrNull(2) == "set-wakelock" -> {
                    val id = argv.getOrNull(5)?.toIntOrNull() ?: return
                    when (argv.getOrNull(3)) {
                        "acquire" -> if (AwakeLocks.answered(output)) wakeLocks += id
                        "release" -> wakeLocks -= id
                    }
                }
                argv.getOrNull(1) == "game" -> {
                    val pkg = argv.last()
                    when (argv.getOrNull(2)) {
                        "list-modes" -> HiddenFpsLimiter.currentMode(output)?.let { lastMode[pkg] = it }
                        "set" -> if (!HiddenFpsLimiter.isSetFailed(output)) {
                            capped.putIfAbsent(pkg, HiddenFpsLimiter.restoreModeFor(lastMode[pkg] ?: "standard"))
                        }
                        "reset" -> if (!HiddenFpsLimiter.isSetFailed(output)) {
                            capped.remove(pkg)
                            lastMode.remove(pkg)
                        }
                    }
                }
            }
        }
    }

    /** Undo only changes still owned by this client. */
    fun cleanupCommands(): List<String> = synchronized(lock) {
        wakeLocks.map { AwakeLocks.release(it) } +
            muted.map { (pkg, mode) -> "/system/bin/cmd appops set $pkg PLAY_AUDIO $mode" } +
            capped.flatMap { (pkg, mode) -> listOf("$GAME mode $mode $pkg", "$GAME reset $pkg") }
    }

    /** Forgets everything (after a cleanup ran). */
    fun clear() = synchronized(lock) {
        wakeLocks.clear()
        lastMode.clear()
        capped.clear()
        lastAudio.clear()
        muted.clear()
    }

    private companion object {
        const val GAME = "/system/bin/cmd game"
    }
}
