package dev.grumb13.hinter.services

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Process
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
import dev.grumb13.hinter.lib.*
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit


class RootService() : IRootService.Stub() {
    var context: Context? = null

    init {
        Log.i("RootService", "Service started! PID=${android.os.Process.myPid()} UID=${android.os.Process.myUid()}")
        // 1.7.0: HinterApplication never runs in this process, so the hidden-API exemption
        // the engine's reflection relies on (display cutout, input, groups, task moves,
        // Recents, VirtualDevice) was missing here; today it works only because the shell
        // uid is not enforced. Before any engine class loads. A failure changes nothing.
        try {
            val ok = org.lsposed.hiddenapibypass.HiddenApiBypass.addHiddenApiExemptions("")
            Log.i("RootService", "hidden API exemption: ${if (ok) "set" else "refused"}")
        } catch (t: Throwable) {
            Log.w("RootService", "hidden API exemption failed: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    constructor(context: Context) : this() {
        this.context = context
    }

    private fun requireCtx(): Context =
        context ?: throw IllegalStateException("RootService context not initialized")


    override fun executeCommand(cmd: String?): String? {
        if (cmd.isNullOrBlank()) return ""
        // Review F5: this process runs as the shell user, so only the app's own
        // command shapes run (CommandPolicy); anything else is refused and logged.
        CommandPolicy.refusal(cmd)?.let { why ->
            Log.w(TAG, "executeCommand refused ($why)")
            return "Error: $why"
        }
        val out = runCommand(cmd)
        cleanupTracker.noteCommand(CommandPolicy.tokenize(cmd), out)
        return out
    }

    /** Runs [cmd] without the CommandPolicy check: for this process's own fixed commands only. */
    private fun runCommand(cmd: String): String {
        var process: java.lang.Process? = null
        return try {
            val p = Runtime.getRuntime().exec(cmd)
            process = p
            try {
                p.outputStream.close()
            } catch (_: Exception) {
            }
            val out = StringBuffer()
            val readFailed = java.util.concurrent.atomic.AtomicBoolean()
            val outThread = Thread({
                try {
                    BufferedReader(InputStreamReader(p.inputStream)).use { r ->
                        var line: String?
                        while (r.readLine().also { line = it } != null) {
                            out.append(line).append('\n')
                        }
                    }
                } catch (_: Exception) {
                    readFailed.set(true)
                }
            }, "rootsvc-stdout-read").apply {
                isDaemon = true
                start()
            }
            // Drain stderr concurrently so commands writing lots of stderr never deadlock the pipe,
            // while keeping stdout output identical to before.
            val errorPrefix = StringBuffer()
            val errThread = Thread({
                try {
                    p.errorStream.use { es ->
                        val buf = ByteArray(1024)
                        while (true) {
                            val n = es.read(buf)
                            if (n < 0) break
                            // Only recognize known refusal categories. Never log raw stderr.
                            if (errorPrefix.length < 1024) errorPrefix.append(String(buf, 0, n, Charsets.UTF_8))
                        }
                    }
                } catch (_: Exception) {
                }
            }, "rootsvc-stderr-drain").apply {
                isDaemon = true
                start()
            }
            val finished = p.waitFor(COMMAND_TIMEOUT_SEC, TimeUnit.SECONDS)
            if (!finished) {
                p.destroyForcibly()
                try { p.inputStream.close() } catch (_: Exception) {}
                try { p.errorStream.close() } catch (_: Exception) {}
            }
            outThread.join(1000)
            errThread.join(1000)
            val status = if (finished) p.exitValue() else null
            commandOutcome(status, if (status == 0) out.toString() else "$out $errorPrefix",
                !outThread.isAlive && !errThread.isAlive && !readFailed.get())
        } catch (e: Exception) {
            "Error: " + e.message
        } finally {
            process?.let { p ->
                try { p.inputStream.close() } catch (_: Exception) {}
                try { p.errorStream.close() } catch (_: Exception) {}
                try { p.outputStream.close() } catch (_: Exception) {}
                if (p.isAlive) p.destroyForcibly()
            }
        }
    }

    override fun launchAppOnDisplay(packageName: String, displayId: Int): String =
        launchAppOnDisplayNow(packageName, displayId).also { recentsSoon(RECENTS_AFTER_LAUNCH_MS) }

    private fun launchAppOnDisplayNow(packageName: String, displayId: Int): String {
        val ctx = requireCtx()
        val cmpNm = ActivityHelper.getLauncherActivityComponentName(ctx, packageName)
            ?: return "Error: No launcher activity found for package $packageName"
        // An app that already runs elsewhere (usually in the background of the
        // main screen) is moved over first, while it is hidden: launching it
        // directly makes Android show it in front of the main screen for a
        // moment before moving it (a visible flash). If the move is refused,
        // the launch below works exactly as before.
        val running = ActivityHelper.hasTask(ctx, packageName)
        // v1.4.8 (ADD_R): a running app comes in the way Recents brings it,
        // with no animation: the move below made Android lay its grey Recents
        // background over the whole screen for half a second. Lab4: visible
        // apps too (from full screen). Lab5: a visible app first gets the
        // ordinary app under it brought forward quietly (UNDER_R), or that app
        // surfaced with the grey. Cold starts and anything refused take the
        // path below.
        val quietly = try {
            ActivityHelper.moveRunningTaskToDisplay(ctx, packageName, displayId)
        } catch (e: Throwable) {
            ActivityHelper.MoveIn(false, "ADD_R failed: ${e.javaClass.simpleName}: ${e.message}")
        }
        if (quietly != null && quietly.done) {
            return "Launched on display $displayId (${quietly.log}; no new launch)"
        }
        val moved = try {
            ActivityHelper.moveExistingTaskToDisplay(ctx, packageName, displayId)
        } catch (e: Throwable) {
            "existing task not moved: ${e.javaClass.simpleName}: ${e.message}"
        }
        // v1.4.7: the move already brings the app to the top of the display,
        // resumed and focused. A launch on top of it played Android's "open
        // app" animation (a zoom in the panel) and sent the app a new intent.
        if (moved != null && moved.startsWith("moved") && ActivityHelper.isTopOnDisplay(ctx, packageName, displayId)) {
            return "Launched on display $displayId (${listOfNotNull(quietly?.log, moved).joinToString("; ")}; on top already, no new launch)"
        }
        // An app that already runs comes forward without the "open app"
        // animation; a cold start looks as before (its splash screen stays).
        val quiet = if (running) ActivityHelper.quietLaunchOptions(ctx, displayId) else null
        var r = ActivityHelper.launchActivityOnDisplayID(cmpNm, displayId, options = quiet)
        var how: String? = if (quiet != null) "no animation" else null
        if (quiet != null && !r.startsWith("Launched")) {
            val refused = r.lineSequence().firstOrNull()?.take(120)
            r = ActivityHelper.launchActivityOnDisplayID(cmpNm, displayId)
            how = "animated (no animation refused: $refused)"
        }
        val notes = listOfNotNull(quietly?.log, moved, how)
        return if (notes.isEmpty()) r else "$r (${notes.joinToString("; ")})"
    }

    override fun moveToMainScreenInBackground(packageName: String, displayId: Int): String =
        moveToMainScreenInBackgroundNow(packageName, displayId).also { recentsSoon(RECENTS_AFTER_MOVE_MS) }

    private fun moveToMainScreenInBackgroundNow(packageName: String, displayId: Int): String {
        return try {
            // What the user sees on the main screen now goes back in front once
            // Android has put the app there (it lands in front of everything).
            val ctx = requireCtx()
            val front = ActivityHelper.frontTaskOnMainScreen(ctx, packageName)
            // Move the app over ourselves and switch back in the same instant,
            // then release the (now empty) display. When that cannot be done in
            // full, release first and park as before.
            val behind = try {
                ActivityHelper.moveToMainScreenBehind(ctx, packageName, displayId, front)
            } catch (e: Throwable) {
                ActivityHelper.MoveBehind(false, "PARK_B failed: ${e.javaClass.simpleName}: ${e.message}")
            }
            if (!behind.done) {
                try {
                    DisplayHelper.destroyVirtualDisplay(displayId)
                } finally {
                    unregisterOrientationWatch(displayId)
                }
                return "${behind.log}; old path: ${ActivityHelper.parkWhenOnMainScreen(ctx, packageName, front)}"
            }
            // v1.4.7: the display is empty now. Release it without SystemUI's
            // disconnect handling too (as the front path does), so no queued
            // display transition is left for the user's next action.
            val mode = releaseMode(ctx, displayId)
            if (!mode.safe) return "${behind.log}; ${mode.log}; display $displayId kept so nothing on it is closed"
            try {
                DisplayHelper.destroyVirtualDisplay(displayId)
            } finally {
                unregisterOrientationWatch(displayId)
            }
            "${behind.log}; ${mode.log}"
        } catch (e: Exception) {
            "Error: ${e.javaClass.simpleName}: ${e.message}"
        }
    }

    override fun moveToMainScreenInFront(packageName: String, displayId: Int): String =
        moveToMainScreenInFrontNow(packageName, displayId).also { recentsSoon(RECENTS_AFTER_MOVE_MS) }

    private fun moveToMainScreenInFrontNow(packageName: String, displayId: Int): String {
        return try {
            // The app goes to the front of the main screen the way Recents does
            // it; only then is the (now empty) display released, so Android's
            // display-disconnect handling has nothing left to put at the bottom.
            val ctx = requireCtx()
            val front = try {
                ActivityHelper.moveToMainScreenInFront(ctx, packageName, displayId)
            } catch (e: Throwable) {
                ActivityHelper.MoveFront(false, "FRONT_R failed: ${e.javaClass.simpleName}: ${e.message}")
            }
            if (!front.done) return front.log
            // v1.4.6: release the empty display without SystemUI's disconnect
            // handling, which could still put the app at the bottom. v1.4.7:
            // never release it when that would close what is still on it.
            val mode = releaseMode(ctx, displayId)
            if (!mode.safe) {
                return "${ActivityHelper.FRONT_KEEP}${front.log}; ${mode.log}; display $displayId kept so nothing on it is closed"
            }
            try {
                DisplayHelper.destroyVirtualDisplay(displayId)
            } finally {
                unregisterOrientationWatch(displayId)
            }
            "${ActivityHelper.FRONT_DONE}${front.log}; ${mode.log}; display $displayId released"
        } catch (e: Exception) {
            "Error: ${e.javaClass.simpleName}: ${e.message}"
        }
    }

    override fun releaseEmptyDisplay(displayId: Int): String =
        releaseEmptyDisplayNow(displayId).also { recentsSoon(RECENTS_AFTER_MOVE_MS) }

    private fun releaseEmptyDisplayNow(displayId: Int): String {
        return try {
            // Lab 8b: a plain release runs SystemUI's display-disconnect
            // handling, which moves every task its (possibly stale) list still
            // places on this display to the BOTTOM of the main screen - the app
            // that just moved to its new display included (lab8 log 12/12
            // 14:22). DESTROY mode skips that handling, as on the full-screen
            // path since v1.4.6; it is only set when nothing but a launcher is
            // left on the display.
            val mode = releaseMode(requireCtx(), displayId)
            if (!mode.safe) return "KEEP ${mode.log}; display $displayId kept so nothing on it is closed"
            try {
                DisplayHelper.destroyVirtualDisplay(displayId)
            } finally {
                unregisterOrientationWatch(displayId)
            }
            "DONE ${mode.log}; display $displayId released"
        } catch (e: Exception) {
            "Error: ${e.javaClass.simpleName}: ${e.message}"
        }
    }

    override fun snapshotOfFront(packageName: String): android.os.Bundle {
        val out = android.os.Bundle()
        val snap = try {
            ActivityHelper.snapshotOfFront(requireCtx(), packageName)
        } catch (e: Throwable) {
            ActivityHelper.Snapshot(null, "SNAP failed: ${e.javaClass.simpleName}: ${e.message}".take(200))
        }
        snap.buffer?.let { out.putParcelable("buffer", it) }
        out.putString("log", snap.log)
        out.putInt("colorSpace", snap.colorSpaceId)
        out.putInt("rotation", snap.rotation)
        return out
    }

    /** ActivityHelper.setDestroyOnRelease that never throws (an unexpected error leaves the mode alone). */
    private fun releaseMode(ctx: android.content.Context, displayId: Int): ActivityHelper.ReleaseMode = try {
        ActivityHelper.setDestroyOnRelease(ctx, displayId)
    } catch (e: Throwable) {
        ActivityHelper.ReleaseMode(true, "release mode unchanged (${e.javaClass.simpleName})")
    }

    override fun describeDisplayWindows(displayId: Int): String {
        val created = (DisplayHelper.creationReport(displayId)?.let { "$it | " } ?: "") +
            "${RecentsExclusion.lastLog} | "
        return try {
            created + ActivityHelper.describeDisplayWindows(displayId)
        } catch (e: Exception) {
            // Keep the creation report (VD_CUTOUT, ownFocus) even when the
            // window listing fails.
            "${created}Error: ${e.javaClass.simpleName}: ${e.message}"
        }
    }

    override fun hideTransientBars(displayId: Int): String = try {
        ActivityHelper.hideTransientBars(displayId)
        "ok"
    } catch (e: Exception) {
        val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
        "Error: ${cause.javaClass.simpleName}: ${cause.message}"
    }

    override fun grantPermissions(perms: List<String>): String {
        val ctx = requireCtx()
        return PackageManagerHelper.grantPermissions(
            ctx.packageName, perms, ctx.packageManager
        )
    }

    override fun moveTaskToBack(packageName: String): String {
        return try {
            ActivityHelper.movePackageTaskToBack(requireCtx(), packageName)
        } catch (e: Exception) {
            "Error: ${e.message}"
        }
    }

    override fun exitTasks(packageName: String): String {
        try {
            // A task hidden from Recents is invisible to removePackageTask's lookup
            // (getRecentTasks): give it back first, or Close leaves the app running.
            val recents = RecentsExclusion.giveBack(requireCtx(), packageName)
            ActivityHelper.removePackageTask(requireCtx(), packageName)
            recentsSoon(RECENTS_AFTER_MOVE_MS)
            return "success ($recents)"
        } catch (e: Exception) {
            return "Error: ${e.message}"
        }
    }

    override fun dispatchKey(keyCode: Int, action: Int, displayID: Int, metaState: Int): String {
        return try {
            DisplayHelper.injectKeyEventToDisplay(displayID, action, keyCode, metaState)
            "success"
        } catch (e: Exception) {
            e.stackTraceToString()
        }
    }

    override fun dispatch(event: MotionEvent, displayID: Int): String {
        return try {
            DisplayHelper.injectMotionEvent(event, displayID)
        } catch (e: Exception) {
            "error: ${e.javaClass.simpleName}: ${e.message}"
        }
    }

    override fun dispatchChecked(event: MotionEvent, displayID: Int, waitForResult: Boolean): String {
        return try {
            DisplayHelper.injectMotionEvent(event, displayID, waitForResult)
        } catch (e: Exception) {
            "error: ${e.javaClass.simpleName}: ${e.message}"
        }
    }

    @SuppressLint("WrongConstant")
    override fun createVirtualDisplay(name: String, width: Int, height: Int, dpi: Int, surface: Surface): Int {
        return DisplayHelper.createVirtualDisplay(requireCtx(), name, width, height, dpi, surface)
    }

    override fun resizeVirtualDisplay(displayId: Int, width: Int, height: Int, dpi: Int) {
        DisplayHelper.resizeVirtualDisplay(displayId, width, height, dpi)
    }

    override fun updateVirtualDisplaySurface(displayId: Int, surface: Surface) {
        DisplayHelper.updateVirtualDisplaySurface(displayId, surface)
    }

    override fun destroyVirtualDisplay(displayId: Int) {
        try {
            DisplayHelper.destroyVirtualDisplay(displayId)
        } finally {
            unregisterOrientationWatch(displayId)
            recentsSoon(RECENTS_AFTER_MOVE_MS)
        }
    }

    override fun destroyAllVirtualDisplays(): Int {
        return DisplayHelper.destroyAllVirtualDisplays().also {
            stopAllOrientationWatches()
            recentsSoon(RECENTS_AFTER_MOVE_MS)
        }
    }

    override fun cleanupStaleRootProcesses(): String {
        return try {
            StaleRootProcessCleanup.terminateStaleSiblings(context?.packageName)
        } catch (e: Exception) {
            "Error: ${e.javaClass.simpleName}: ${e.message}"
        }
    }

    override fun rehomeTaskDisplay(packageName: String, oldId: Int, newId: Int): Int = try {
        ActivityHelper.rehomeTaskDisplay(requireCtx(), packageName, oldId, newId)
    } catch (_: Exception) {
        -1
    }

    override fun getTopAppOnDisplay(displayId: Int): String? {
        val top = topAppOnDisplayNow(displayId)
        // An app that opened another app (or a new task) inside the bubble:
        // Recents is synced only when the top app of a display changes.
        val key = top.orEmpty()
        if (lastTopByDisplay.put(displayId, key) != key) recentsSoon(RECENTS_NOW_MS)
        return top
    }

    private fun topAppOnDisplayNow(displayId: Int): String? {
        context?.let { ctx ->
            val res = ActivityHelper.topAppOnDisplayResult(ctx, displayId)
            if (res.readable) return res.pkg
        }
        return parseTopAppOnDisplay(runCommand("dumpsys activity activities"), displayId)
    }

    // ---- Recents (RecentsExclusion) -------------------------------------------
    // Apps in a bubble stay out of the main screen's Recents (Samsung lists
    // every display there). Synced after each move in or out, again after the
    // delays (tasks settle asynchronously, a cold start takes a while), and when
    // a display's top app changes: no polling of its own.

    private val lastTopByDisplay = java.util.concurrent.ConcurrentHashMap<Int, String>()

    private fun recentsSoon(delaysMs: LongArray) {
        val ctx = context ?: return
        for (d in delaysMs) {
            try {
                watchdog.schedule(
                    {
                        val active = DisplayHelper.activeDisplayIds()
                        // Released bubble displays never come back (ids are not
                        // reused); the main screen's entry stays.
                        lastTopByDisplay.keys.removeIf { it != 0 && it !in active }
                        RecentsExclusion.sync(ctx, active)
                    },
                    d, TimeUnit.MILLISECONDS,
                )
            } catch (_: Exception) {
            }
        }
    }

    override fun updateVirtualDisplaySurfaceChecked(displayId: Int, surface: Surface): Boolean =
        DisplayHelper.updateVirtualDisplaySurface(displayId, surface)

    // ---- client watchdog (review F2) -----------------------------------------
    // This process is a Shizuku daemon: it outlives the app. When the app's
    // process dies without stopping the bubble (force-stop, crash), its wake
    // locks, 30 fps caps and virtual displays would stay until the next start.

    private val cleanupTracker = ClientCleanupTracker()
    private val watchdogLock = ClientCleanupGate()
    private var client: IBinder? = null
    private var clientDeath: IBinder.DeathRecipient? = null
    private var pendingCleanup: ScheduledFuture<*>? = null
    private var lastCleanupReport = ""
    private val watchdog = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "rootsvc-watchdog").apply { isDaemon = true }
    }

    override fun registerClient(token: IBinder): String {
        synchronized(watchdogLock) {
            // A dead replacement must not cancel cleanup of the previous client.
            val death = IBinder.DeathRecipient { onClientDied(token) }
            token.linkToDeath(death, 0)
            watchdogLock.next()
            pendingCleanup?.cancel(false)
            pendingCleanup = null
            val old = client
            val oldDeath = clientDeath
            if (old != null && oldDeath != null) {
                try { old.unlinkToDeath(oldDeath, 0) } catch (_: Exception) {}
            }
            client = token
            clientDeath = death
            val report = lastCleanupReport
            lastCleanupReport = ""
            return report
        }
    }

    private fun onClientDied(token: IBinder) {
        synchronized(watchdogLock) {
            if (token !== client) return
            client = null
            clientDeath = null
            // A restarted app registers again within the grace period and then
            // does its own start-up cleanup; only a gone app is cleaned up here.
            val generation = watchdogLock.next()
            pendingCleanup = try {
                watchdog.schedule({
                    watchdogLock.ifCurrent(generation) { cleanupAfterClientDeath() }
                }, CLIENT_GRACE_SEC, TimeUnit.SECONDS)
            } catch (_: Exception) {
                null
            }
        }
        Log.w(TAG, "the app process died; cleanup in ${CLIENT_GRACE_SEC} s unless it registers again")
    }

    // Called with watchdogLock held until all old resources have been released.
    private fun cleanupAfterClientDeath() {
        if (client != null) return
        pendingCleanup = null
        val commands = cleanupTracker.cleanupCommands()
        val failed = commands.count { c ->
            val out = runCommand(c)
            out.startsWith("Error") || out.contains("Exception")
        }
        // Plain release (not DESTROY): Android moves the apps to the main screen
        // instead of closing them.
        val displays = try {
            DisplayHelper.destroyAllVirtualDisplays()
        } catch (e: Throwable) {
            Log.w(TAG, "watchdog: releasing the displays failed", e)
            -1
        }
        cleanupTracker.clear()
        stopAllOrientationWatches()
        recentsSoon(RECENTS_AFTER_MOVE_MS)
        val report = "the app stopped without turning the bubble off; ${CLIENT_GRACE_SEC} s later this undid " +
            "${commands.size} wake lock / fps cap command(s)${if (failed > 0) " ($failed failed)" else ""} " +
            "and released ${if (displays < 0) "no" else displays} virtual display(s) (their apps moved to the main screen)"
        Log.w(TAG, "watchdog: $report")
        lastCleanupReport = report
    }

    // ---- Beta3: task orientation events -------------------------------------
    // One hidden ITaskStackListener for the whole service (see
    // ActivityHelper.TaskOrientationWatcher), fanned out per watched display.
    // Nothing polls: the framework reports requested orientation changes. A
    // task that is not on a watched display is ignored. Every failure path
    // (no task read, missing framework API, dead callback) fails closed.

    private class OrientationWatch(
        val displayId: Int,
        val listener: IOrientationListener,
        val binder: IBinder,
        val death: IBinder.DeathRecipient
    ) {
        @Volatile var lastTopActivity: String? = null
    }

    private val orientationLock = Any()
    private val orientationWatchers = HashMap<Int, OrientationWatch>()
    private val orientationWatcher = ActivityHelper.TaskOrientationWatcher()
    private var orientationThread: HandlerThread? = null
    private var orientationHandler: Handler? = null
    private var stackCheckRunnable: Runnable? = null

    private fun ensureOrientationHandlerLocked(): Handler? {
        orientationHandler?.let { return it }
        return try {
            val thread = HandlerThread("rootsvc-orientation", Process.THREAD_PRIORITY_BACKGROUND)
            thread.start()
            val handler = Handler(thread.looper)
            orientationThread = thread
            orientationHandler = handler
            stackCheckRunnable = Runnable { deliverTopActivities() }
            handler
        } catch (t: Throwable) {
            Log.w(TAG, "orientation handler unavailable: ${t.javaClass.simpleName}: ${t.message}")
            null
        }
    }

    private fun stopOrientationThreadIfIdleLocked() {
        if (orientationWatchers.isNotEmpty()) return
        orientationHandler?.removeCallbacksAndMessages(null)
        orientationHandler = null
        stackCheckRunnable = null
        orientationThread?.quitSafely()
        orientationThread = null
    }

    /** Event-driven, coalesced: a burst of stack changes reads the top activity once. */
    private fun scheduleTopActivityCheck() {
        val h = synchronized(orientationLock) { orientationHandler } ?: return
        val r = synchronized(orientationLock) { stackCheckRunnable } ?: return
        try {
            h.removeCallbacks(r)
            h.post(r)
        } catch (_: Throwable) {
        }
    }

    override fun watchOrientation(displayId: Int, listener: IOrientationListener?): Boolean {
        if (listener == null) return unregisterOrientationWatch(displayId)
        if (displayId < 0 || context == null) return false
        synchronized(orientationLock) {
            val handler = ensureOrientationHandlerLocked() ?: return false
            val binder = try {
                listener.asBinder()
            } catch (_: Throwable) {
                null
            }
            if (binder == null || !binder.isBinderAlive) {
                stopOrientationThreadIfIdleLocked()
                return false
            }
            val death = IBinder.DeathRecipient {
                handler.post { removeOrientationWatchIfSame(displayId, binder) }
            }
            try {
                binder.linkToDeath(death, 0)
            } catch (_: Throwable) {
                stopOrientationThreadIfIdleLocked()
                return false
            }
            val replacing = orientationWatchers.containsKey(displayId)
            if (!replacing && orientationWatchers.isEmpty()) {
                val started = try {
                    orientationWatcher.start(
                        onChange = { taskId, orientation ->
                            val h = synchronized(orientationLock) { orientationHandler }
                            h?.post { deliverOrientationEvent(taskId, orientation) }
                        },
                        onStackChanged = { scheduleTopActivityCheck() }
                    )
                } catch (_: Throwable) {
                    false
                }
                if (!started) {
                    try { binder.unlinkToDeath(death, 0) } catch (_: Throwable) {}
                    stopOrientationThreadIfIdleLocked()
                    Log.w(TAG, "orientation watch refused for display $displayId")
                    return false
                }
            }
            val old = orientationWatchers.put(displayId, OrientationWatch(displayId, listener, binder, death))
            if (old != null) {
                try { old.binder.unlinkToDeath(old.death, 0) } catch (_: Throwable) {}
            }
            Log.i(TAG, "orientation watch ${if (replacing) "replaced" else "started"} for display $displayId")
            // Establish the initial top activity (not a poll; one read per new watch).
            scheduleTopActivityCheck()
            return true
        }
    }

    /** Null-listener path: removes the watch for [displayId]; safe to call twice. */
    private fun unregisterOrientationWatch(displayId: Int): Boolean {
        synchronized(orientationLock) {
            val old = orientationWatchers.remove(displayId)
            if (old != null) {
                try { old.binder.unlinkToDeath(old.death, 0) } catch (_: Throwable) {}
            }
            if (orientationWatchers.isEmpty()) {
                try { orientationWatcher.stop() } catch (_: Throwable) {}
                stopOrientationThreadIfIdleLocked()
            }
            Log.i(TAG, "orientation watch removed for display $displayId (${if (old != null) "was active" else "none"})")
            return true
        }
    }

    private fun removeOrientationWatchIfSame(displayId: Int, binder: IBinder) {
        synchronized(orientationLock) {
            val current = orientationWatchers[displayId] ?: return
            if (current.binder !== binder) return
            orientationWatchers.remove(displayId)
            try { current.binder.unlinkToDeath(current.death, 0) } catch (_: Throwable) {}
            if (orientationWatchers.isEmpty()) {
                try { orientationWatcher.stop() } catch (_: Throwable) {}
                stopOrientationThreadIfIdleLocked()
            }
            Log.i(TAG, "orientation watch removed for display $displayId (callback gone)")
        }
    }

    private fun stopAllOrientationWatches() {
        synchronized(orientationLock) {
            for (watch in orientationWatchers.values) {
                try { watch.binder.unlinkToDeath(watch.death, 0) } catch (_: Throwable) {}
            }
            orientationWatchers.clear()
            try { orientationWatcher.stop() } catch (_: Throwable) {}
            stopOrientationThreadIfIdleLocked()
        }
    }

    private fun deliverOrientationEvent(taskId: Int, orientation: Int) {
        val ctx = context ?: return
        val tasks = ActivityHelper.taskDisplays(ctx) ?: return
        val watched = synchronized(orientationLock) {
            if (orientationWatchers.isEmpty()) return
            orientationWatchers.keys.toSet()
        }
        val displayId = OrientationEventFilter.targetDisplay(taskId, tasks, watched) ?: return
        val watch = synchronized(orientationLock) { orientationWatchers[displayId] } ?: return
        try {
            watch.listener.onOrientation(displayId, orientation)
        } catch (e: Throwable) {
            Log.w(TAG, "orientation callback for display $displayId failed: ${e.javaClass.simpleName}")
            removeOrientationWatchIfSame(displayId, watch.binder)
        }
    }

    /**
     * Beta4: on an event-driven stack change, read the watched display's top
     * activity and notify only when it changed. No polling; the stack callback
     * is coalesced on [orientationHandler]. A missing/unreadable top fails closed.
     */
    private fun deliverTopActivities() {
        val ctx = context ?: return
        val displays = synchronized(orientationLock) {
            if (orientationWatchers.isEmpty()) return
            orientationWatchers.keys.toList()
        }
        for (displayId in displays) {
            val top = ActivityHelper.topActivityOnDisplayResult(ctx, displayId)
            if (!top.readable) continue
            val pkg = top.packageName ?: continue
            val activity = top.activityName ?: continue
            val key = "$pkg/$activity"
            val watch = synchronized(orientationLock) { orientationWatchers[displayId] } ?: continue
            if (watch.lastTopActivity == key) continue
            watch.lastTopActivity = key
            try {
                watch.listener.onTopActivity(displayId, pkg, activity)
            } catch (e: Throwable) {
                Log.w(TAG, "top-activity callback for display $displayId failed: ${e.javaClass.simpleName}")
                removeOrientationWatchIfSame(displayId, watch.binder)
            }
        }
    }

    companion object {
        private const val TAG = "RootService"
        private const val COMMAND_TIMEOUT_SEC = 30L
        /** How long a dead app gets to come back before the watchdog cleans up after it. */
        private const val CLIENT_GRACE_SEC = 10L
        private val RECENTS_NOW_MS = longArrayOf(0L)
        private val RECENTS_AFTER_LAUNCH_MS = longArrayOf(0L, 400L, 1_500L, 4_000L)
        private val RECENTS_AFTER_MOVE_MS = longArrayOf(0L, 500L, 2_000L)
        private val DISPLAY_REGEX = Regex("Display #(\\d+)")
        private val RESUMED_PKG_REGEX = Regex("u\\d+ ([a-zA-Z0-9._]+)/")

        internal fun parseTopAppOnDisplay(dumpsysOutput: String?, displayId: Int): String? {
            if (dumpsysOutput == null) return null
            var currentDisplay = -1
            for (line in dumpsysOutput.lineSequence()) {
                val dispMatch = DISPLAY_REGEX.find(line)
                if (dispMatch != null) {
                    currentDisplay = dispMatch.groupValues[1].toIntOrNull() ?: -1
                }
                if (currentDisplay == displayId &&
                    (line.contains("mResumedActivity:") || line.contains("topResumedActivity="))
                ) {
                    val pkgMatch = RESUMED_PKG_REGEX.find(line)
                    if (pkgMatch != null) {
                        return pkgMatch.groupValues[1]
                    }
                }
            }
            return null
        }
    }
}

/** Registration and cleanup share this monitor; stale scheduled jobs are harmless. */
internal class ClientCleanupGate {
    private var generation = 0L

    @Synchronized fun next(): Long = ++generation

    @Synchronized fun ifCurrent(expected: Long, cleanup: () -> Unit) {
        if (generation == expected) cleanup()
    }
}
