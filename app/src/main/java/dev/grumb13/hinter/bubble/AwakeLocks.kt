package dev.grumb13.hinter.bubble

/**
 * Lab 8, anti-sleep: a screen wake lock tied to ONE bubble display keeps that
 * display's power group awake when the phone screen times out.
 *
 * Verified in source (android17-release):
 * - `cmd power set-wakelock acquire|release -d <display> <type>` creates the
 *   lock with that display id (PowerManagerShellCommand.java:198-275).
 * - The locks live in the ONE shell command object that PowerManagerService
 *   keeps (PowerManagerService.java:6324-6328), so a later `release` finds
 *   the lock an earlier `acquire` made. They also outlive this app: a crash
 *   leaves them held, so every start releases what `list` shows ([held]).
 * - A lock with a display id counts for that display's group only
 *   (PowerManagerService.java:6077-6080), and a group with a stay-awake lock
 *   does not time out (:3719-3725).
 *
 * Never on a display in the phone's own group (0): the phone screen would
 * never turn off. All bubble displays share one group, so one held lock
 * keeps every bubble display on; the lock FLAG decides who runs while locked.
 */
object AwakeLocks {
    const val TYPE = "SCREEN_BRIGHT_WAKE_LOCK"
    const val LIST = "/system/bin/cmd power set-wakelock list"

    fun acquire(displayId: Int) = "/system/bin/cmd power set-wakelock acquire -d $displayId $TYPE"
    fun release(displayId: Int) = "/system/bin/cmd power set-wakelock release -d $displayId $TYPE"

    // "Display 34, wakelock type: SCREEN_BRIGHT_WAKE_LOCK: WakeLock{1a2b3c held=true, refCount=1}"
    // 1.7.0: any letter case and spacing (a maker's build may print it differently).
    private val LINE = Regex("""display\s+(-?\d+)\s*,\s*wakelock\s+type\s*:\s*([A-Za-z_]+)\s*:.*\bheld\s*=\s*(true|false)""", RegexOption.IGNORE_CASE)

    /** Bubble displays (id > 0) whose [TYPE] lock is held, from the output of [LIST]. */
    fun held(listOutput: String?): List<Int> = listOutput.orEmpty().lineSequence()
        .mapNotNull { LINE.find(it) }
        .filter { it.groupValues[2].equals(TYPE, ignoreCase = true) && it.groupValues[3].equals("true", ignoreCase = true) }
        .map { it.groupValues[1].toInt() }
        .filter { it > 0 }
        .distinct()
        .toList()

    /** Only a bubble's own group: never the phone's (0), never an unknown one. */
    fun safeGroup(groupId: Int?): Boolean = groupId != null && groupId > 0

    /**
     * 1.6.9: Android put a bubble display in the phone screen's own power group (0).
     * Samsung One UI and the emulator do this; a Pixel gives each bubble its own group.
     * Unknown (null) is not this: it says nothing about the phone.
     */
    fun sharesPhoneGroup(groupId: Int?): Boolean = groupId == 0

    /** Whether the answer of [acquire] / [release] reports success (it prints the lock). */
    fun answered(out: String?): Boolean {
        if (out.isNullOrBlank()) return false
        val o = out.lowercase()
        return "wakelock" in o && "error" !in o && "exception" !in o && "denial" !in o && "permission" !in o
    }

    /** Returns the ids whose release was not confirmed, for the next cleanup pass. */
    fun releaseLeftovers(listed: List<Int>, live: Set<Int>, shell: (String) -> String?): List<Int> =
        listed.filter { it !in live && !answered(shell(release(it))) }

    /** Displays to lock and displays to let go, from the wanted and the held ones. */
    fun plan(wanted: Set<Int>, held: Set<Int>): Pair<Set<Int>, Set<Int>> = (wanted - held) to (held - wanted)

    /** One short line of a command's answer for the log. */
    fun oneLine(out: String?): String = when {
        out == null -> "the command did not run"
        out.isBlank() -> "no answer"
        else -> out.trim().replace(Regex("\\s+"), " ").take(140)
    }
}
