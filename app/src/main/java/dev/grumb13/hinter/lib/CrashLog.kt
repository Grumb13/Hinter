package dev.grumb13.hinter.lib

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.core.content.edit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lab 8c: why the app stopped. The lab8b log shows a restart (15:08:22
 * "Attempting to start RootService" with no "bubble shut down" before it)
 * that nothing in the log explains.
 *
 * - [install]: an uncaught exception is written to the log, to disk at once,
 *   before Android's own handler ends the process.
 * - [logLastExits]: at start, Android's record of the app's last stops
 *   (ApplicationExitInfo, Android 11+): crash, killed for memory, killed by
 *   the system, force stop, update... Each stop is logged once.
 */
object CrashLog {
    private const val TAG = "Crash"
    private const val PREFS = "crashlog"
    private const val KEY_SEEN = "lastExitLogged"

    @Volatile
    private var installed = false

    fun install(ctx: Context) {
        if (installed) return
        installed = true
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            try {
                Logging(app).saveNow(Logging.Level.ERROR, TAG, ExitText.crash(thread.name, e))
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, e)
        }
    }

    fun logLastExits(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val log = Logging(ctx.applicationContext)
        try {
            val am = ctx.getSystemService(ActivityManager::class.java) ?: return
            val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val seen = prefs.getLong(KEY_SEEN, 0L)
            val exits = am.getHistoricalProcessExitReasons(ctx.packageName, 0, MAX_EXITS)
                .filter { it.timestamp > seen }
                .sortedBy { it.timestamp }
            if (exits.isEmpty()) return
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT)
            exits.forEach { x ->
                log.i(
                    ExitText.exit(
                        fmt.format(Date(x.timestamp)), x.reason, x.status, x.importance,
                        x.description, x.pss / 1024
                    ),
                    TAG
                )
            }
            prefs.edit { putLong(KEY_SEEN, exits.last().timestamp) }
        } catch (e: Exception) {
            log.i("why the app stopped last time: unavailable (${e.javaClass.simpleName}: ${e.message})", TAG)
        }
    }

    private const val MAX_EXITS = 5
}

/** Lab 8c: the log text of [CrashLog] (pure, unit-tested). */
object ExitText {
    private const val MAX_TRACE_LINES = 40

    fun crash(thread: String, e: Throwable): String {
        val trace = e.stackTraceToString().lineSequence().take(MAX_TRACE_LINES).joinToString("\n")
        return "the app crashed (thread $thread): $trace"
    }

    /** One line per stop; [pssMb] 0 = unknown. */
    fun exit(time: String, reason: Int, status: Int, importance: Int, description: String?, pssMb: Long): String =
        buildString {
            append("the app stopped at $time: ${reasonName(reason)}")
            if (reason == REASON_SIGNALED) append(" (signal $status)")
            if (reason == REASON_EXIT_SELF) append(" (status $status)")
            description?.takeIf { it.isNotBlank() }?.let { append(" - ").append(it.trim()) }
            append("; it was ${importanceName(importance)}")
            if (pssMb > 0) append(", $pssMb MB")
        }

    // ApplicationExitInfo.REASON_* (API 30+, written out so this runs on the JVM).
    private const val REASON_EXIT_SELF = 1
    private const val REASON_SIGNALED = 2

    fun reasonName(reason: Int): String = when (reason) {
        0 -> "unknown reason"
        1 -> "it exited by itself"
        2 -> "killed by a signal"
        3 -> "killed for low memory"
        4 -> "CRASH (Java)"
        5 -> "CRASH (native)"
        6 -> "ANR (not responding)"
        7 -> "failed to start"
        8 -> "a permission changed"
        9 -> "killed for using too much (CPU/battery)"
        10 -> "stopped by the user (force stop or swiped away)"
        11 -> "stopped by the user (restricted)"
        12 -> "a process it depends on died"
        13 -> "killed by the system"
        14 -> "frozen"
        15 -> "the app's state changed (disabled)"
        16 -> "the app was updated"
        else -> "reason $reason"
    }

    // ActivityManager.RunningAppProcessInfo.IMPORTANCE_*.
    fun importanceName(importance: Int): String = when (importance) {
        100 -> "in front"
        125 -> "a foreground service"
        200 -> "visible"
        230 -> "perceptible"
        300 -> "a service"
        325 -> "in front, screen off"
        350 -> "a heavy app"
        400 -> "cached"
        1000 -> "gone"
        else -> "importance $importance"
    }
}
