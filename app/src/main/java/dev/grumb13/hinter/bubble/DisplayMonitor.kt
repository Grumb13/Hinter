package dev.grumb13.hinter.bubble

import android.app.KeyguardManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.Surface
import dev.grumb13.hinter.R
import dev.grumb13.hinter.lib.MediaCore
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Monitors the main and bubble virtual displays: tracks ON/OFF state changes,
 * wakes bubble displays turned off by Android, diagnoses black/stalled panels,
 * tracks panel frame-rate stats, and feeds [StallWatch].
 */
internal class DisplayMonitor(
    private val ctx: Context,
    private val main: Handler,
    private val core: () -> MediaCore?,
    private val isRunning: () -> Boolean,
    private val isShutDown: () -> Boolean,
    private val shownKey: () -> String?,
    private val panelSurface: () -> Surface?,
    private val isFpsCapped: (String) -> Boolean,
    private val shellOrNull: (String) -> String?,
    private val anyAwake: () -> Boolean,
    private val isAwake: (String) -> Boolean,
    private val onDisplayRemovedForAwake: (Int) -> Unit,
    private val onPhoneScreenOff: (what: String, displayStates: String) -> Unit,
    private val onThermalChanged: () -> Unit,
    private val onScreenCameOn: () -> Unit,
    private val onResumeRings: () -> Unit,
    private val onRefreshRings: () -> Unit,
    private val onEnsureHandle: (why: String) -> Unit,
    private val log: (String) -> Unit,
    private val toast: (String) -> Unit
) {
    private val diagIo: ExecutorService = Executors.newSingleThreadExecutor()
    private val wakeIo: ExecutorService = Executors.newSingleThreadExecutor()
    val wakeExecutor: Executor get() = wakeIo

    private val displayManager: DisplayManager? = ctx.getSystemService(DisplayManager::class.java)
    private val keyguard: KeyguardManager? = ctx.getSystemService(KeyguardManager::class.java)

    private val wakeBudget = BubbleWake.Budget()
    private val stallWatch = StallWatch()
    private val gameApps = HashMap<String, Boolean>()
    private val displayStates = HashMap<Int, Int>()
    private val panelStarts = HashMap<String, PanelStart>()

    private var diagsLogged = 0
    private var displayWatchOn = false
    private var mainState: Int? = null

    var phoneOff = false
        private set

    private val mainOffCheck = Runnable {
        if (!phoneOff && BubbleWake.needsWake(stateOf(Display.DEFAULT_DISPLAY))) {
            phoneScreenOff("screen off (seen on the main display - Android sent no screen off)")
        }
    }

    private val mainOnCheck = Runnable {
        val s = stateOf(Display.DEFAULT_DISPLAY)
        if (phoneOff && s != null && !BubbleWake.needsWake(s)) {
            phoneScreenOn("screen on (seen on the main display - Android sent no screen on)")
        }
    }

    private val afterUnlock = Runnable {
        if (isShutDown() || !isRunning() || stateOf(Display.DEFAULT_DISPLAY) != Display.STATE_ON || isLocked()) return@Runnable
        wakeOffDisplays("the phone was unlocked")
        onEnsureHandle("the unlock")
    }

    private val displayWatch = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}

        override fun onDisplayRemoved(displayId: Int) {
            displayStates.remove(displayId)
            wakeBudget.forget(displayId)
            onDisplayRemovedForAwake(displayId)
        }

        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) return onMainDisplayChanged()
            val key = keyOfDisplay(displayId) ?: return
            val state = stateOf(displayId) ?: return
            val before = displayStates.put(displayId, state)
            if (before == null || before == state) return
            log("bubble display $displayId ($key): ${DisplayDiag.stateName(before)} -> ${DisplayDiag.stateName(state)}")
            onRefreshRings()
            if (state == Display.STATE_OFF) main.postDelayed({
                if (keyOfDisplay(displayId) == key && stateOf(displayId) == Display.STATE_OFF) {
                    diagnoseDisplay(key, displayId, "turned off")
                    when (BubbleWake.autoWake(stateOf(Display.DEFAULT_DISPLAY), isLocked(), isAwake(key))) {
                        BubbleWake.AutoWake.PHONE_IN_USE ->
                            wakeDisplay(key, displayId, "it turned off while the phone is in use", auto = true)
                        BubbleWake.AutoWake.ANTI_SLEEP ->
                            wakeDisplay(key, displayId, "anti-sleep is on and the wake lock did not hold it", auto = true)
                        BubbleWake.AutoWake.WAIT_FOR_UNLOCK -> {}
                    }
                }
            }, OFF_DIAG_DELAY_MS)
        }
    }

    /**
     * Logs every state change of the bubble displays (ON/OFF). Android 16+
     * delivers display STATE changes only when asked with EVENT_TYPE_DISPLAY_STATE.
     */
    fun watchDisplays() {
        watchThermal()
        if (displayWatchOn) return
        val dm = displayManager ?: return
        mainState = stateOf(Display.DEFAULT_DISPLAY)
        phoneOff = BubbleWake.needsWake(mainState)
        val onMain = Executor { r -> main.post(r) }
        displayWatchOn = try {
            if (Build.VERSION.SDK_INT >= 36) {
                dm.registerDisplayListener(
                    onMain,
                    DisplayManager.EVENT_TYPE_DISPLAY_ADDED or DisplayManager.EVENT_TYPE_DISPLAY_CHANGED or
                        DisplayManager.EVENT_TYPE_DISPLAY_REMOVED or DisplayManager.EVENT_TYPE_DISPLAY_STATE,
                    displayWatch
                )
            } else {
                dm.registerDisplayListener(displayWatch, main)
            }
            true
        } catch (e: Throwable) {
            log("display state watch: ${e.javaClass.simpleName}: ${e.message} - plain listener instead")
            try {
                dm.registerDisplayListener(displayWatch, main)
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    fun onScreenOff() = phoneScreenOff("screen off")

    private fun phoneScreenOff(what: String) {
        main.removeCallbacks(mainOffCheck)
        main.removeCallbacks(afterUnlock)
        if (phoneOff) return
        phoneOff = true
        stallWatch.restartTimers()
        onPhoneScreenOff(what, bubbleDisplayStates())
    }

    fun onScreenOn() = phoneScreenOn("screen on")

    private fun phoneScreenOn(what: String) {
        main.removeCallbacks(mainOnCheck)
        phoneOff = false
        // 1.6.5 (78): also while locked - Android's power-key bar comes with the screen.
        onScreenCameOn()
        val locked = isLocked()
        if (locked && !anyAwake()) {
            log("$what${bubbleDisplayStates()} - locked: the bubble displays wake after the unlock")
            return
        }
        onResumeRings()
        log("$what${bubbleDisplayStates()}")
        wakeOffDisplays("the phone screen came on", onlyAwake = locked)
        onEnsureHandle("the screen came on")
    }

    fun onUnlocked() {
        main.removeCallbacks(mainOnCheck)
        phoneOff = false
        val states = bubbleDisplayStates()
        if (states.isNotEmpty()) log("unlocked$states")
        onResumeRings()
        main.removeCallbacks(afterUnlock)
        main.postDelayed(afterUnlock, UNLOCK_SETTLE_MS)
    }

    fun isLocked(): Boolean = try {
        keyguard?.isKeyguardLocked == true
    } catch (_: Exception) {
        false
    }

    private fun onMainDisplayChanged() {
        val state = stateOf(Display.DEFAULT_DISPLAY) ?: return
        val before = mainState
        mainState = state
        if (before == null || BubbleWake.needsWake(state) == BubbleWake.needsWake(before)) return
        if (BubbleWake.needsWake(state)) {
            main.removeCallbacks(mainOnCheck)
            main.postDelayed(mainOffCheck, MAIN_DISPLAY_GRACE_MS)
        } else {
            main.removeCallbacks(mainOffCheck)
            main.postDelayed(mainOnCheck, MAIN_DISPLAY_GRACE_MS)
        }
    }

    fun recordDisplayState(id: Int) {
        stateOf(id)?.let { displayStates[id] = it }
    }

    fun onDisplayRehomed(oldId: Int, newId: Int, key: String) {
        displayStates.remove(oldId)
        forgetStall(key)
        recordDisplayState(newId)
        logDisplayGroup(key, newId)
    }

    fun keyOfDisplay(id: Int): String? =
        core()?.virtualDisplayIds?.entries?.firstOrNull { it.value == id }?.key

    internal data class DisplaySnapshot(val state: Int, val refreshRate: Float)

    /** Reads both state and refresh rate of [id] in a single DisplayManager Binder call. */
    fun displayInfo(id: Int): DisplaySnapshot? = try {
        displayManager?.getDisplay(id)?.let { DisplaySnapshot(it.state, it.refreshRate) }
    } catch (_: Exception) {
        null
    }

    /** 1.7.0: [id]'s size now (width to height), as the app process sees it, or null. */
    fun sizeOf(id: Int): Pair<Int, Int>? = try {
        displayManager?.getDisplay(id)?.mode?.let { it.physicalWidth to it.physicalHeight }
    } catch (_: Exception) {
        null
    }

    fun stateOf(id: Int): Int? = try {
        displayManager?.getDisplay(id)?.state
    } catch (_: Exception) {
        null
    }

    fun bubbleDisplayStates(): String {
        val ids = core()?.virtualDisplayIds?.values?.sorted() ?: return ""
        return formatBubbleStates(ids.map { id -> id to (stateOf(id)?.let { DisplayDiag.stateName(it) } ?: "?") })
    }

    fun allDisplays(): String = try {
        displayManager?.displays?.joinToString { d ->
            "${d.displayId}${if (d.displayId == Display.DEFAULT_DISPLAY) "" else " " + d.name} ${DisplayDiag.stateName(d.state)}"
        } ?: "?"
    } catch (e: Exception) {
        "? (${e.javaClass.simpleName})"
    }

    fun logDisplayGroup(key: String, id: Int) {
        try {
            diagIo.execute {
                val info = shellOrNull("/system/bin/dumpsys display")?.let { DisplayDiag.display(it, id) }
                main.post { log("display $id ($key): ${info?.text(id) ?: "not found in dumpsys display"}") }
            }
        } catch (_: Exception) {
        }
    }

    fun diagnoseDisplay(key: String, id: Int, why: String) {
        if (diagsLogged >= MAX_DISPLAY_DIAGS) return
        diagsLogged++
        val appState = stateOf(id)?.let { DisplayDiag.stateName(it) } ?: "not visible to the app"
        val surface = if (shownKey() != key) "parked" else panelSurface()?.let { if (it.isValid) "valid" else "INVALID" } ?: "none"
        val displays = allDisplays()
        try {
            diagIo.execute {
                val win = shellOrNull("/system/bin/dumpsys window displays")
                val disp = shellOrNull("/system/bin/dumpsys display")
                val pow = shellOrNull("/system/bin/dumpsys power")
                val act = shellOrNull("/system/bin/dumpsys activity activities")
                val info = disp?.let { DisplayDiag.display(it, id) }
                val line = buildString {
                    append("display $id ($key) $why: app sees $appState, panel surface $surface")
                    append("; wm: ").append(win?.let { DisplayDiag.sleep(it, id) } ?: "dumpsys window unavailable")
                    append("; dm: ").append(info?.text(id) ?: if (disp == null) "dumpsys display unavailable" else "not in dumpsys display")
                    append("; power: ").append(pow?.let { DisplayDiag.power(it, info?.groupId) } ?: "dumpsys power unavailable")
                    if (act == null) {
                        append("; activities unavailable")
                    } else {
                        append("; resumed there: ${DisplayDiag.resumed(act, id) ?: "none"}")
                        append("; tasks there: ${MainScreenOrder.rootTasks(act, id).ifEmpty { listOf("none") }.joinToString()}")
                    }
                    append("; displays: $displays")
                }
                main.post { log(line) }
            }
        } catch (_: Exception) {
        }
    }

    fun wakeOffDisplays(why: String, onlyAwake: Boolean = false) {
        val ids = core()?.virtualDisplayIds ?: return
        ids.entries.toList().forEach { (key, id) ->
            if (!onlyAwake || isAwake(key)) wakeDisplay(key, id, why)
        }
    }

    fun wakeDisplay(key: String, id: Int, why: String, auto: Boolean = false) {
        val before = stateOf(id)
        if (before == null || !BubbleWake.needsWake(before)) return
        val beforeName = DisplayDiag.stateName(before)
        if (auto && !wakeBudget.take(id, SystemClock.uptimeMillis())) {
            log("bubble display $id ($key) keeps turning off - not woken again for now ($why)")
            return
        }
        try {
            wakeIo.execute {
                val t0 = SystemClock.uptimeMillis()
                // A wake request may have sat behind other work since the unlock.
                if (!isAwake(key) && (stateOf(Display.DEFAULT_DISPLAY) != Display.STATE_ON || isLocked())) {
                    return@execute
                }
                val out = shellOrNull(BubbleWake.command(id))
                val ms = SystemClock.uptimeMillis() - t0
                main.postDelayed({
                    if (core()?.virtualDisplayIds?.get(key) != id) return@postDelayed
                    val after = stateOf(id)?.let { DisplayDiag.stateName(it) } ?: "not visible to the app"
                    val said = when {
                        out == null -> "; the command did not run"
                        out.isNotBlank() -> "; it said: ${out.trim().take(160)}"
                        else -> ""
                    }
                    log("bubble display $id ($key) woken ($why): $beforeName -> $after " +
                        "$WAKE_CHECK_MS ms after the command (it took $ms ms)$said")
                }, WAKE_CHECK_MS)
            }
        } catch (_: Exception) {
        }
    }

    // ---- Stall watch & panel stats -----------------------------------------

    fun watchStall(s: BubbleSession, id: Int?, state: Int?, rate: Pair<Double, Long>?, now: Long) {
        if (id == null) return
        val verdict = stallWatch.look(
            s.pkg, rate?.first, rate?.second ?: 0L, state == Display.STATE_ON, isGame(s.pkg), now
        )
        when (verdict) {
            StallWatch.Verdict.STALLED_NOW -> onStalled(s, id, rate?.first, now)
            StallWatch.Verdict.RECOVERED ->
                log("${s.pkg} draws again (${String.format(Locale.ROOT, "%.1f", rate?.first ?: 0.0)} fps) - no longer stuck")
            else -> {}
        }
    }

    fun isStalled(pkg: String): Boolean = stallWatch.isStalled(pkg)

    fun forgetStall(pkg: String) = stallWatch.forget(pkg)

    private fun onStalled(s: BubbleSession, id: Int, fps: Double?, now: Long) {
        val secs = stallWatch.lowForMs(s.pkg, now) / 1000
        log(
            "${s.pkg} seems stuck: under ${StallWatch.LOW_FPS.toInt()} fps for $secs s with its display $id on " +
                "(last look ${String.format(Locale.ROOT, "%.1f", fps ?: 0.0)} fps) - restart offered in the bar"
        )
        toast(ctx.getString(R.string.bubble_stuck_toast, s.label))
        probeStall(s.pkg)
        diagnoseDisplay(s.pkg, id, "seems stuck")
    }

    private fun probeStall(pkg: String) {
        try {
            diagIo.execute {
                val pid = StallProbe.pid(shellOrNull("/system/bin/pidof $pkg"))
                val threads = pid?.let { StallProbe.threads(shellOrNull("/system/bin/ps -T -p $it -o TID,S,WCHAN,CMD"), it) }
                    ?: "no process"
                val proc = StallProbe.process(shellOrNull("/system/bin/dumpsys activity processes $pkg"))
                val mode = shellOrNull("/system/bin/cmd game list-modes $pkg")?.trim()?.replace('\n', ' ')?.take(160)
                main.post { log("$pkg stuck probe: pid ${pid ?: "?"}; $threads; process: $proc; game mode: ${mode ?: "?"}") }
            }
        } catch (_: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    private fun isGame(pkg: String): Boolean = isFpsCapped(pkg) || gameApps.getOrPut(pkg) {
        try {
            val ai = ctx.packageManager.getApplicationInfo(pkg, 0)
            ai.category == ApplicationInfo.CATEGORY_GAME || (ai.flags and ApplicationInfo.FLAG_IS_GAME) != 0
        } catch (_: Exception) {
            false
        }
    }

    fun notePanelStart(key: String) {
        val id = core()?.virtualDisplayIds?.get(key) ?: return
        val (d0, vd) = refreshRates(id)
        panelStarts[key] = PanelStart(id, d0, vd)
    }

    fun onPanelStats(key: String, summary: String) {
        val start = panelStarts.remove(key)
        val (d0, vd) = refreshRates(core()?.virtualDisplayIds?.get(key) ?: start?.display)
        val pm = ctx.getSystemService(PowerManager::class.java)
        val saver = if (pm?.isPowerSaveMode == true) "on" else "off"
        val thermal = pm?.currentThermalStatus ?: -1
        log(
            "panel $key: $summary; refresh start->end: screen ${formatHz(start?.screenHz)}->${formatHz(d0)}, " +
                "bubble display ${formatHz(start?.displayHz)}->${formatHz(vd)}; battery saver $saver; thermal status $thermal" +
                "; thermal headroom ${thermalHeadroom(pm)}"
        )
    }

    /**
     * 1.6.4: how close the phone is to slowing down for heat, forecast 10 s ahead
     * (1.0 = it starts throttling). One call when a panel closes; Android rate-limits
     * it and answers NaN when asked too often or when the phone does not report it.
     */
    private fun thermalHeadroom(pm: PowerManager?): String {
        if (pm == null || Build.VERSION.SDK_INT < 30) return "n/a"
        val h = try {
            pm.getThermalHeadroom(10)
        } catch (_: Exception) {
            Float.NaN
        }
        return if (h.isNaN()) "n/a" else String.format(Locale.ROOT, "%.2f", h)
    }

    private var thermalListener: PowerManager.OnThermalStatusChangedListener? = null
    private var lastThermal: Int? = null

    /** 1.6.5: the last thermal status Android reported (-1 before the first). Main thread. */
    val thermalStatus: Int get() = lastThermal ?: -1

    /**
     * 1.6.4: logs the phone's thermal status when Android reports a change (it calls
     * back; nothing is polled). Hitches in the panel roughly tripled at status 1
     * (light) in Marco's log of 17/12, so the log has to show when that began.
     */
    private fun watchThermal() {
        if (thermalListener != null) return
        val pm = ctx.getSystemService(PowerManager::class.java) ?: return
        val l = PowerManager.OnThermalStatusChangedListener { status ->
            val before = lastThermal
            lastThermal = status
            if (before == null) {
                log("thermal status $status (${thermalName(status)}) when the bubble started")
            } else if (before != status) {
                log("thermal status $before -> $status (${thermalName(status)})")
            }
            if (before != status) onThermalChanged()
        }
        try {
            pm.addThermalStatusListener({ r -> main.post(r) }, l)
            thermalListener = l
        } catch (e: Exception) {
            log("thermal watch not available: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun unwatchThermal() {
        val l = thermalListener ?: return
        thermalListener = null
        lastThermal = null
        try {
            ctx.getSystemService(PowerManager::class.java)?.removeThermalStatusListener(l)
        } catch (_: Exception) {
        }
    }

    fun refreshRates(id: Int?): Pair<Float?, Float?> {
        val dm = displayManager
        val d0 = dm?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate
        val vd = id?.let { dm?.getDisplay(it)?.refreshRate }
        return d0 to vd
    }

    fun shutdownExecutors(awaitWakeMs: Long = 400L) {
        diagIo.shutdownNow()
        wakeIo.shutdown()
        if (awaitWakeMs > 0L) {
            try {
                if (!wakeIo.awaitTermination(awaitWakeMs, TimeUnit.MILLISECONDS)) {
                    wakeIo.shutdownNow()
                }
            } catch (_: InterruptedException) {
                wakeIo.shutdownNow()
                Thread.currentThread().interrupt()
            }
        } else {
            wakeIo.shutdownNow()
        }
    }

    fun unregisterWatch() {
        unwatchThermal()
        if (displayWatchOn) {
            displayWatchOn = false
            try {
                displayManager?.unregisterDisplayListener(displayWatch)
            } catch (_: Exception) {
            }
        }
        displayStates.clear()
        panelStarts.clear()
    }

    private class PanelStart(val display: Int, val screenHz: Float?, val displayHz: Float?)

    companion object {
        /** PowerManager.THERMAL_STATUS_* as a word for the log. */
        fun thermalName(status: Int): String = when (status) {
            0 -> "none"
            1 -> "light"
            2 -> "moderate"
            3 -> "severe"
            4 -> "critical"
            5 -> "emergency"
            6 -> "shutdown"
            else -> "unknown"
        }

        const val MAX_DISPLAY_DIAGS = 8
        const val OFF_DIAG_DELAY_MS = 500L
        const val WAKE_CHECK_MS = 300L
        const val UNLOCK_SETTLE_MS = 500L
        const val MAIN_DISPLAY_GRACE_MS = 400L

        internal fun formatHz(rate: Float?): String =
            if (rate == null) "?" else String.format(Locale.ROOT, "%.0f Hz", rate)

        internal fun formatBubbleStates(states: List<Pair<Int, String>>): String {
            if (states.isEmpty()) return ""
            return states.joinToString(prefix = " (bubble displays: ", postfix = ")") { (id, name) ->
                "$id $name"
            }
        }
    }
}
