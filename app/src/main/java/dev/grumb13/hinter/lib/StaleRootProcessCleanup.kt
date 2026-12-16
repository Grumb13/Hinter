package dev.grumb13.hinter.lib

import android.os.Process
import android.system.Os
import android.system.OsConstants
import android.util.Log
import java.io.File

/**
 * Terminates stale sibling `:rootsvc` Shizuku user-service daemons left behind
 * by an earlier APK version after an in-place package update.
 *
 * Because Shizuku keys daemon instances by `versionCode`, upgrading the app
 * while a bubble is open kills the app process (`killDueToPackageUpdate`) and
 * spawns a new `:rootsvc` for the new `versionCode`, leaving the previous
 * version's `:rootsvc` alive with any virtual displays it created still pinned
 * in Android's DisplayManagerService. Killing exact-name sibling `:rootsvc`
 * processes (never `myPid`, never a different flavor such as `.lab:rootsvc`)
 * triggers binder death cleanup in `DisplayManagerService` immediately.
 */
object StaleRootProcessCleanup {
    const val ROOT_PROCESS_SUFFIX = ":rootsvc"
    private const val TAG = "StaleRootCleanup"
    private const val TERM_WAIT_STEPS = 10
    private const val KILL_WAIT_STEPS = 5
    private const val POLL_STEP_MS = 30L

    /** Extracts the primary argv[0] token from a `/proc/<pid>/cmdline` payload. */
    internal fun normalizeCmdline(raw: String?): String =
        raw?.substringBefore('\u0000')?.trim().orEmpty()

    /**
     * Pure selector for stale sibling `:rootsvc` PIDs.
     * Refuses to match anything unless [myProcessName] ends with `:rootsvc`.
     */
    internal fun findSiblingRootPids(
        myPid: Int,
        myProcessName: String,
        entries: Sequence<Pair<Int, String?>>
    ): List<Int> {
        val target = normalizeCmdline(myProcessName)
        if (!target.endsWith(ROOT_PROCESS_SUFFIX)) return emptyList()
        return entries
            .mapNotNull { (pid, cmdline) ->
                if (pid > 0 && pid != myPid && normalizeCmdline(cmdline) == target) pid else null
            }
            .distinct()
            .sorted()
            .toList()
    }

    /** Reads `/proc/<pid>/cmdline` safely, returning null when unreadable or gone. */
    private fun readCmdline(file: File): String? = try {
        if (!file.isFile) null else file.readBytes().toString(Charsets.UTF_8)
    } catch (_: Throwable) {
        null
    }

    /** Live entry point called inside `RootService` (runs in the Shizuku shell/root UID). */
    fun terminateStaleSiblings(packageName: String?): String {
        val myPid = Process.myPid()
        val selfName = normalizeCmdline(readCmdline(File("/proc/self/cmdline")))
            .ifEmpty { packageName?.let { "$it$ROOT_PROCESS_SUFFIX" }.orEmpty() }
        val report = cleanupSiblings(
            myPid = myPid,
            myProcessName = selfName,
            procDir = File("/proc"),
            sendSignal = { pid, sig -> Os.kill(pid, sig) },
            termSignal = OsConstants.SIGTERM,
            killSignal = OsConstants.SIGKILL
        )
        if (report.isNotEmpty()) {
            Log.i(TAG, "$selfName (pid=$myPid): $report")
        }
        return report
    }

    /** Testable core routine with injectable `/proc` scan, signal sender, liveness check, and sleep. */
    internal fun cleanupSiblings(
        myPid: Int,
        myProcessName: String,
        procDir: File = File("/proc"),
        sendSignal: (pid: Int, signal: Int) -> Unit,
        termSignal: Int = 15,
        killSignal: Int = 9,
        isAlive: (pid: Int) -> Boolean = { pid -> File(procDir, pid.toString()).exists() },
        sleep: (Long) -> Unit = Thread::sleep
    ): String {
        val procEntries = procDir.listFiles()?.asSequence()?.mapNotNull { dir ->
            val pid = dir.name.toIntOrNull() ?: return@mapNotNull null
            if (pid <= 0 || pid == myPid) return@mapNotNull null
            pid to readCmdline(File(dir, "cmdline"))
        } ?: emptySequence()

        val stalePids = findSiblingRootPids(myPid, myProcessName, procEntries)
        if (stalePids.isEmpty()) return ""

        return terminatePids(
            stalePids = stalePids,
            sendSignal = sendSignal,
            termSignal = termSignal,
            killSignal = killSignal,
            isAlive = isAlive,
            sleep = sleep
        )
    }

    internal fun terminatePids(
        stalePids: List<Int>,
        sendSignal: (pid: Int, signal: Int) -> Unit,
        termSignal: Int = 15,
        killSignal: Int = 9,
        isAlive: (pid: Int) -> Boolean,
        sleep: (Long) -> Unit = Thread::sleep
    ): String {
        if (stalePids.isEmpty()) return ""
        val remaining = stalePids.toMutableList()
        for (pid in remaining) {
            try {
                sendSignal(pid, termSignal)
            } catch (_: Throwable) {
            }
        }
        waitForExit(remaining, TERM_WAIT_STEPS, isAlive, sleep)
        if (remaining.isNotEmpty()) {
            for (pid in remaining) {
                try {
                    sendSignal(pid, killSignal)
                } catch (_: Throwable) {
                }
            }
            waitForExit(remaining, KILL_WAIT_STEPS, isAlive, sleep)
        }
        val terminated = stalePids.filter { it !in remaining }
        return buildString {
            if (terminated.isNotEmpty()) {
                append("terminated ${terminated.size} stale root process(es) [pid=${terminated.joinToString(",")}]")
            }
            if (remaining.isNotEmpty()) {
                if (isNotEmpty()) append("; ")
                append("still alive: [pid=${remaining.joinToString(",")}]")
            }
        }
    }

    private fun waitForExit(
        remaining: MutableList<Int>,
        steps: Int,
        isAlive: (Int) -> Boolean,
        sleep: (Long) -> Unit
    ) {
        repeat(steps) {
            remaining.removeAll { pid -> !isAlive(pid) }
            if (remaining.isEmpty()) return
            try {
                sleep(POLL_STEP_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
        remaining.removeAll { pid -> !isAlive(pid) }
    }
}
