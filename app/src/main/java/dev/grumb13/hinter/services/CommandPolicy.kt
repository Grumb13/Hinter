package dev.grumb13.hinter.services

/**
 * The shell commands RootService.executeCommand runs. The root process runs as the
 * shell user, so executeCommand must not be a general exec for whatever holds its
 * binder: only the fixed command shapes the app itself sends pass, and every
 * argument is checked (package names, numbers, fixed words).
 *
 * Shapes (argv, split on whitespace as Runtime.exec(String) does):
 * - /system/bin/dumpsys display | power | window displays | activity activities
 * - /system/bin/dumpsys activity processes <pkg>
 * - /system/bin/dumpsys SurfaceFlinger --scheduler (1.7.0: is a frame-rate limit in place)
 * - /system/bin/pidof <pkg>
 * - /system/bin/ps -T -p <pid> -o TID,S,WCHAN,CMD
 * - /system/bin/cmd game list-modes|reset <pkg>
 * - /system/bin/cmd game set --fps <n> <pkg>
 * - /system/bin/cmd game mode standard|performance|battery <pkg>
 * - /system/bin/cmd power set-wakelock list
 * - /system/bin/cmd power set-wakelock acquire|release -d <display> SCREEN_BRIGHT_WAKE_LOCK
 * - /system/bin/cmd power wakeup --display-id <display>
 * - /system/bin/am force-stop <pkg>
 * - /system/bin/cmd appops get <pkg> PLAY_AUDIO (1.7.0: Mute hidden apps)
 * - /system/bin/cmd appops set <pkg> PLAY_AUDIO allow|ignore|deny|foreground
 *
 * Display ids must be bubble displays (> 0), never the phone's own screen.
 * A new command in the app needs its shape here, or it is refused (and logged).
 */
internal object CommandPolicy {
    private val PKG = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    private val WHITESPACE = Regex("\\s+")
    private val GAME_MODES = setOf("standard", "performance", "battery")
    private val AUDIO_MODES = setOf("allow", "ignore", "deny", "foreground")
    private const val AUDIO_OP = "PLAY_AUDIO"
    private const val WAKE_LOCK_TYPE = "SCREEN_BRIGHT_WAKE_LOCK"

    /** Splits [cmd] the way Runtime.exec(String) does (on whitespace). */
    fun tokenize(cmd: String): List<String> = cmd.trim().split(WHITESPACE).filter { it.isNotEmpty() }

    /** Null when [cmd] may run; otherwise the reason (names only the program, never the arguments). */
    fun refusal(cmd: String): String? {
        val argv = tokenize(cmd)
        if (argv.isEmpty()) return "empty command"
        return if (allowed(argv)) null else "command not allowed: ${argv[0]}"
    }

    internal fun allowed(a: List<String>): Boolean = when (a[0]) {
        "/system/bin/dumpsys" -> dumpsys(a)
        "/system/bin/pidof" -> a.size == 2 && pkg(a[1])
        "/system/bin/ps" -> a.size == 6 && a[1] == "-T" && a[2] == "-p" && positive(a[3]) &&
            a[4] == "-o" && a[5] == "TID,S,WCHAN,CMD"
        "/system/bin/cmd" -> cmd(a)
        "/system/bin/am" -> a.size == 3 && a[1] == "force-stop" && pkg(a[2])
        else -> false
    }

    private fun dumpsys(a: List<String>): Boolean = when (a.size) {
        2 -> a[1] == "display" || a[1] == "power"
        3 -> (a[1] == "window" && a[2] == "displays") || (a[1] == "activity" && a[2] == "activities") ||
            (a[1] == "SurfaceFlinger" && a[2] == "--scheduler")
        4 -> a[1] == "activity" && a[2] == "processes" && pkg(a[3])
        else -> false
    }

    private fun cmd(a: List<String>): Boolean = when (a.getOrNull(1)) {
        "game" -> when (a.getOrNull(2)) {
            "list-modes", "reset" -> a.size == 4 && pkg(a[3])
            "set" -> a.size == 6 && a[3] == "--fps" && positive(a[4]) && pkg(a[5])
            "mode" -> a.size == 5 && a[3] in GAME_MODES && pkg(a[4])
            else -> false
        }
        "power" -> when (a.getOrNull(2)) {
            "set-wakelock" -> when (a.getOrNull(3)) {
                "list" -> a.size == 4
                "acquire", "release" -> a.size == 7 && a[4] == "-d" && positive(a[5]) && a[6] == WAKE_LOCK_TYPE
                else -> false
            }
            "wakeup" -> a.size == 5 && a[3] == "--display-id" && positive(a[4])
            else -> false
        }
        "appops" -> when (a.getOrNull(2)) {
            "get" -> a.size == 5 && pkg(a[3]) && a[4] == AUDIO_OP
            "set" -> a.size == 6 && pkg(a[3]) && a[4] == AUDIO_OP && a[5] in AUDIO_MODES
            else -> false
        }
        else -> false
    }

    private fun pkg(s: String) = PKG.matches(s)

    private fun positive(s: String) = (s.toIntOrNull() ?: 0) > 0
}
