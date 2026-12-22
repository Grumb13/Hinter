package dev.grumb13.hinter.bubble

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.hardware.HardwareBuffer
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.grumb13.hinter.MainActivity
import dev.grumb13.hinter.Prefs
import dev.grumb13.hinter.R
import dev.grumb13.hinter.lib.AwakeDisplayName
import dev.grumb13.hinter.lib.DummyKeepAlive
import dev.grumb13.hinter.lib.ImageReaderConsumer
import dev.grumb13.hinter.lib.Logging
import dev.grumb13.hinter.lib.MediaCore
import dev.grumb13.hinter.lib.PackageManagerHelper
import dev.grumb13.hinter.model.AppItem
import dev.grumb13.hinter.services.ExtendService
import dev.grumb13.hinter.services.IOrientationListener
import dev.grumb13.hinter.services.IRootService
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Preserve playing limits across the empty panel between two cards. */
internal class ClosingFpsGate {
    private var active: Any? = null
    fun start(): Any = Any().also { active = it }
    fun finish(token: Any): Boolean {
        if (active !== token) return false
        active = null
        return true
    }
    fun defer(shown: String?): Boolean = active != null && shown == null
}

/**
 * The bubble's state machine (collapsed / expanded / picking) and the ONLY
 * code that re-points a virtual display's output (MediaCore.updateSurface).
 *
 * Output rule: the app shown in the panel renders into the panel's surface;
 * every other app renders into its own keep-alive consumer. The previous owner
 * is always parked BEFORE the next one takes the panel, and the shown app is
 * parked BEFORE the expanded window is removed.
 */
class BubbleController(
    private val ctx: Context,
    private val host: Host
) : SidebarHandleWindow.Listener, ExpandedWindow.Listener {

    interface Host {
        fun onSessionCountChanged(count: Int)
        fun onTurnOffRequested()
    }

    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val logging = Logging(ctx.applicationContext)
    private val main = Handler(Looper.getMainLooper())

    // Slow binder work (dumpsys, app lists) runs on its own thread; touch
    // injection runs on TouchInjector's dedicated input thread.
    private val io = Executors.newSingleThreadExecutor()

    // Fire-and-forget shell work (30 fps caps, window dumps) gets its own thread, so
    // a slow `cmd game` or dumpsys (up to the root process's 30 s command timeout)
    // never holds back the session moves queued on [io]. Single-threaded, so a cap
    // and its removal for one app still run in the order they were queued.
    private val shellIo = Executors.newSingleThreadExecutor()

    // Loading every app's icon takes a while: it runs on its own thread so it
    // never delays session work on [io], and the result is kept for the
    // service's lifetime so the picker opens with the list at once.
    private val appsIo = Executors.newSingleThreadExecutor()
    private var appCache: List<AppItem>? = null

    // Screenshots are encoded and written here (a full-size PNG takes a moment).
    private val saveIo = Executors.newSingleThreadExecutor()

    // Lab: the main screen's front app is read when the picker opens (dumpsys
    // is far too slow to ask at the tap), so adding that very app can start the
    // panel as the whole screen. Own thread: io may be busy with other work.
    private val probeIo = Executors.newSingleThreadExecutor()
    private var frontOnMain: String? = null
    private var frontProbeGen = 0

    private val prefs = Prefs(ctx.applicationContext)
    private var look = prefs.look
    private var palette = LookAndroid.palette(ctx, look)
    private val stripeAppColors = HashMap<String, Int?>()

    // Caps games hidden in the bubble at 30 fps (main screen setting). Runs on io.
    private val fpsLimiter = HiddenFpsLimiter(
        shell = { cmd ->
            try {
                ExtendService.svc?.executeCommand(cmd)
            } catch (_: Exception) {
                null
            }
        },
        load = { prefs.fpsCapped },
        save = { prefs.fpsCapped = it },
        log = { msg -> main.post { log(msg) } },
        supported = { Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU }
    )

    // 1.7.0: "Mute hidden apps" (Settings → Panel). Runs on shellIo like the limits.
    private val audioMuter = HiddenAudioMuter(
        shell = { cmd ->
            try {
                ExtendService.svc?.executeCommand(cmd)
            } catch (_: Exception) {
                null
            }
        },
        load = { prefs.mutedApps },
        save = { prefs.mutedApps = it },
        log = { msg -> main.post { log(msg) } }
    )

    /** 1.7.0: this phone can do "Steady performance" (Android has the mode and the window attribute). */
    private val steadySupported: Boolean by lazy { PanelPower.steadyAvailable(ctx) }

    private val registry = SessionRegistry<BubbleSession> { it.pkg }

    // Lab 8: the sidebar's handle in the screen edge replaces the collapsed bubble.
    // 1.7.0: a var - made again when the screen's density changes ([rebuildWindows]).
    private var handle = newHandle()

    private fun newHandle() = SidebarHandleWindow(ctx, wm, this).also {
        it.centreFraction = prefs.sidebarCentre
        it.centreLandscape = prefs.sidebarCentreLand
        it.onRight = prefs.sidebarOnRight
        it.applyLook(look, palette)
        it.trace = { msg -> log(msg) }
    }

    // Lab 8: the bar alone hides itself after a while without a touch (lab
    // 8b: how long is a setting, "never" included).
    private var barHideSeconds = 0
    private val barHide = Runnable {
        // 1.6.7: not while an app's menu is open on the bar; its next touch arms the timer again.
        if (expanded.isAppMenuOpen) return@Runnable
        if (expanded.isShowing && expanded.inBar && !fullScreenHandoff.isBusy) {
            log("bar hidden after $barHideSeconds s without a touch")
            collapse()
        }
    }

    // Lab 8: the rings in the bar and the stripes in the handle (main thread).
    private var rings: Map<String, RingState> = emptyMap()
    /** The last sampled reader fps per app; a UI-driven pass reuses it (see [refreshRings]). */
    private var lastFps: Map<String, Double?> = emptyMap()
    // 1.6.9: what each app draws now for the Status card - the panel's rate for the shown app,
    // the keep-alive reader's for the others. Written only on the 10 s ring look.
    private var statusFps: Map<String, Double?> = emptyMap()

    /** 1.6.9: the Status tab listens while it is on screen; called after every ring pass (no timer of its own). */
    var onStatusChanged: (() -> Unit)? = null
    private val ringTick = object : Runnable {
        override fun run() {
            // Lab 8c: nothing to show with the phone screen off or 0 apps - rests until active.
            if (isShutDown || !running || displayMonitor.phoneOff || registry.isEmpty) return
            refreshRings(sampleFps = true)
            // 1.6.6: the safety net for Android's bar over the shown app (every 2 s, panel open only).
            sweepBars()
            scheduleRingTick()
        }
    }

    /** Schedules [ringTick] only when there is at least one session and the phone screen is on. */
    private fun scheduleRingTick() {
        main.removeCallbacks(ringTick)
        if (!isShutDown && running && !displayMonitor.phoneOff && !registry.isEmpty) {
            main.postDelayed(ringTick, if (expanded.isShowing) RING_TICK_MS else RING_IDLE_TICK_MS)
        }
    }

    // Sessions whose keep-alive teardown is deferred by 1.2 s after closeApp/closeAll;
    // drained in shutdown() so ImageReader/Surface can never leak.
    private val stopping = HashSet<BubbleSession>()

    // Debounces `cmd game set --fps N` (and, 1.7.0, the hidden mute) after parking so
    // EGL surface swaps settle and rapid bubble switches never ping-pong Game Mode or sound.
    /** Pending per-app hidden-FPS caps (debounced so quick close/reopen avoids Game Mode flapping). */
    private val pendingFpsCaps = HashMap<String, Runnable>()
    /** Pending per-app hidden mutes (short delay so quick switch back never mutes). */
    private val pendingMutes = HashMap<String, Runnable>()

    // 1.6.5: "pkg#display" whose "windows on display" line was logged in this bubble run,
    // and how many per app (main thread).
    private val windowsLogged = HashSet<String>()
    private val windowsLogCount = HashMap<String, Int>()

    // T9: atomic addApp guard (prevents double-tap ghost sessions & stray curtains).
    private var pendingAddPkg: String? = null
    private var addGeneration = 0
    // T11: single tracked overlay confirmation dialog, dismissed on collapse/screen-off/teardown.
    private var activeDialog: AlertDialog? = null
    // 1.7.0: a var - made again when the screen's density changes ([rebuildWindows]).
    // Every collaborator reaches it through a lambda, so they follow the new one.
    private val blackHintShown = mutableSetOf<String>()
    private var expanded = newExpanded()

    private fun newExpanded() = ExpandedWindow(ctx, wm, this).also { w ->
        w.applyLook(look, palette)
        w.trace = { log(it) }
        // A black intro is not evidence of DRM. Never move or restart the app automatically.
        w.drewOnlyBlack = { key ->
            if (shownKey == key && isGameApp(key) == false && blackHintShown.add(key)) {
                toast(ctx.getString(R.string.bubble_black_video_hint))
            }
        }
        w.drewNothing = { key ->
            core?.virtualDisplayIds?.get(key)?.let { id ->
                displayMonitor.diagnoseDisplay(key, id, "drew nothing")
                val state = displayMonitor.stateOf(id)
                if (state == Display.STATE_ON) {
                    val s = registry.get(key)
                    if (s != null && !fullScreenHandoff.isBusy && awakeManager.recoverDisplay(s)) {
                        log("$key drew nothing while display $id is already ON - moving to a fresh display")
                    }
                } else {
                    displayMonitor.wakeDisplay(key, id, "the panel got no picture")
                }
            }
        }
    }

    private var shownKey: String? = null
    private var panelSurface: Surface? = null
    private var pickerOpen = false
    // Beta3: task-orientation requests for the shown non-game (main thread only).
    private val orientationPolicy = AutoOrientationPolicy()
    private var orientationListener: IOrientationListener? = null
    private var orientationListenerDisplayId: Int? = null
    // Option A: bounded async confirmation of manual orientation changes. Every
    // later manual/reset/session/display change bumps the sequence, so stale
    // checks fail closed before and after the off-main window diagnostic.
    private var manualOrientationSeq = 0L
    private val pendingManualOrientationChecks = ArrayList<Runnable>()
    /** One-shot refresh of an open app menu when rejected-manual lock evidence expires. */
    private var appMenuLockExpiry: Runnable? = null

    private data class ManualOrientationCheckState(
        val seq: Long,
        val pkg: String,
        val session: BubbleSession,
        val sessionId: Long,
        val displayId: Int,
        /** Top-activity key observed when the manual attempt started; null = unknown. */
        val activity: String?,
        val wanted: DisplaySpec,
        val landscape: Boolean,
        val attempt: Int = 0,
        val letterboxConfirmations: Int = 0,
        val startedAtMs: Long = SystemClock.uptimeMillis()
    )
    // Apps whose close is still clearing their tasks on io (main thread only).
    private val pendingExit = HashSet<String>()
    // Written on main, read from io/wakeIo tasks (rehome poll, moveToFront wait).
    @Volatile
    private var running = false
    @Volatile
    private var isShutDown = false
    // No display may be created between a connect and start(): the connect's orphan
    // sweep (destroyAllVirtualDisplays) would release it. False until start(), and
    // again from the moment the root process is lost.
    private var engineSettled = false
    private var appsGeneration = 0

    // T26: extracted focused collaborators (display monitoring, anti-sleep, touch injection, full-screen handoff).
    private val displayMonitor: DisplayMonitor = DisplayMonitor(
        ctx = ctx,
        main = main,
        core = { core },
        isRunning = { running },
        isShutDown = { isShutDown },
        shownKey = { shownKey },
        panelSurface = { panelSurface },
        isFpsCapped = { fpsLimiter.isCapped(it) },
        shellOrNull = ::shellOrNull,
        anyAwake = { awakeManager.anyAwake() },
        isAwake = { prefs.isAwake(it) },
        onDisplayRemovedForAwake = {
            awakeManager.onDisplayRemoved(it)
            forgetDisplay(it)
        },
        onPhoneScreenOff = { what, states ->
            splitReaderWindows(off = true)
            dismissActiveDialog()
            main.removeCallbacks(ringTick)
            handle.cancelGesture()
            if (expanded.isShowing) {
                log("$what - collapsing$states")
                collapse()
            } else {
                log("$what$states")
            }
            // 1.6.5: "Screen off" limit for the moon apps (phoneOff is already true).
            // The moon setting counts, not whether its wake lock was taken.
            if (registry.ordered().any { prefs.isAwake(it.pkg) && FpsPolicy.screenOffLowers(prefs.fpsLimit(FpsPolicy.Kind.HIDDEN, it.pkg), prefs.fpsLimit(FpsPolicy.Kind.SCREEN_OFF, it.pkg)) }) {
                reapplyFpsLimits()
            }
        },
        onThermalChanged = { onThermalChanged() },
        onScreenCameOn = {
            splitReaderWindows(off = false)
            onScreenCameOnForBars()
        },
        onResumeRings = ::resumeRings,
        onRefreshRings = { refreshRings() },
        onEnsureHandle = ::ensureHandle,
        log = ::log,
        toast = ::toast
    )

    private val awakeManager: AwakeManager = AwakeManager(
        ctx = ctx,
        main = main,
        prefs = prefs,
        registry = registry,
        wakeIo = displayMonitor.wakeExecutor,
        runIo = ::runIo,
        shellOrNull = ::shellOrNull,
        core = { core },
        isShutDown = { isShutDown },
        shownKey = { shownKey },
        hideSystemDecors = ::shouldHideSystemDecors,
        dropCutout = ::shouldDropCutout,
        homePackages = { homePackages },
        endGesture = { touchInjector.endGesture(it) },
        coverContent = { expanded.coverContent() },
        parkForRehome = { key -> park(key, hidden = key != shownKey) },
        setAwakeSwitch = { on, animate -> expanded.setAwake(on, animate = animate) },
        reshowIfVisible = { s ->
            if (shownKey == s.pkg && expanded.isShowing && !pickerOpen && !expanded.inBar) {
                showSession(s)
            }
        },
        refreshRings = { refreshRings() },
        onDisplayRehomed = { oldId, newId, key ->
            displayMonitor.onDisplayRehomed(oldId, newId, key)
            main.post {
                invalidateManualOrientationCheck()
                if (key == shownKey) startOrientationWatch(key)
            }
        },
        logWindowsOn = ::logWindowsOn,
        relaunchOnDisplay = ::relaunchOnDisplay,
        log = ::log
    )

    private val touchInjector: TouchInjector = TouchInjector(
        postMain = { main.post(it) },
        displayForKey = { key -> if (key == shownKey) core?.virtualDisplayIds?.get(key) else null },
        sizeLabelForKey = { key ->
            val spec = registry.get(key)?.spec
            "${spec?.width}x${spec?.height}"
        },
        dispatchEvent = { event, id, checked ->
            val svc = ExtendService.svc
            when {
                svc == null -> "not sent: not connected to Shizuku"
                checked -> svc.dispatchChecked(event, id, true)
                else -> svc.dispatch(event, id)
            }
        },
        log = ::log,
        logPositions = { prefs.logTapPositions }
    )

    private val fullScreenHandoff: FullScreenHandoff = FullScreenHandoff(
        ctx = ctx,
        main = main,
        registry = registry,
        core = { core },
        isRunning = { running },
        isShutDown = { isShutDown },
        isExpandedShowing = { expanded.isShowing },
        isExpandedHiding = { expanded.isHiding },
        shownKey = { shownKey },
        clearShownIfMatches = { key ->
            if (shownKey == key) {
                detachOrientationWatch(restore = false, why = "the app left the bubble")
                shownKey = null
                panelSurface = null
            }
        },
        clearPickerOpen = { pickerOpen = false },
        endGesture = { touchInjector.endGesture(it) },
        parkForMove = { key -> park(key, hidden = false) },
        removeFpsLimit = ::removeFpsLimit,
        forgetStall = { displayMonitor.forgetStall(it) },
        stopKeepAlive = ::stopKeepAlive,
        zoomToFull = { onDone -> expanded.zoomToFull(onDone) },
        dropCard = { expanded.dropCard() },
        hideExpandedNow = { expanded.hideNow() },
        showHandlePopped = {
            handle.show()
            refreshRings()
            handle.pop()
        },
        updateCount = ::updateCount,
        collapse = ::collapse,
        afterBackgroundMove = ::afterBackgroundMove,
        runIo = ::runIo,
        log = ::log,
        toast = ::toast
    )

    val sessionCount: Int get() = registry.size

    private val core: MediaCore? get() = MediaCore.mInstance

    private val homePackage: String? by lazy {
        try {
            ctx.packageManager.resolveActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0
            )?.activityInfo?.packageName
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Lab 7b: every home screen that can be on top of a bubble display. A
     * bubble display does not get the phone's home app (bitpit.launcher) but
     * the SECONDARY home: the default home's own SECONDARY_HOME activity, else
     * the package in config_secondaryHomePackage (RootWindowContainer.java
     * resolveSecondaryHomeActivity) - on a Pixel the Pixel launcher's
     * SecondaryDisplayLauncher. The check knew only the phone's home app, so a
     * game that went to the back of its display left the bubble showing that
     * launcher with nothing bringing the game back.
     */
    private val homePackages: Set<String> by lazy {
        val homes = LinkedHashSet<String>()
        homePackage?.let { homes += it }
        secondaryHomeFromConfig()?.let { homes += it }
        try {
            ctx.packageManager.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_SECONDARY_HOME), 0
            ).forEach { homes += it.activityInfo.packageName }
        } catch (_: Exception) {
        }
        log("home screens on bubble displays: $homes")
        homes
    }

    @SuppressLint("DiscouragedApi")
    private fun secondaryHomeFromConfig(): String? = try {
        val res = Resources.getSystem()
        val id = res.getIdentifier("config_secondaryHomePackage", "string", "android")
        if (id == 0) null else res.getString(id).takeIf { it.isNotBlank() }
    } catch (_: Exception) {
        null
    }

    // ---- lifecycle (called by ExtendService) --------------------------------

    /** Shows the collapsed bubble. Idempotent: runs on every root-service connect. */
    fun start() {
        lastScreen = screenKey()
        builtMeasure = measureKey()
        if (isShutDown) {
            // A controller of a stopped service must never come back: its bubble
            // would be a stale second bubble (where it was last dropped).
            log("start ignored - this bubble was already shut down")
            return
        }
        running = true
        engineSettled = true
        applyLook(say = false)
        // T8: always initialise display watching, leftover wake-lock cleanup and
        // stale FPS-cap cleanup before returning early when expanded is already showing.
        displayMonitor.watchDisplays()
        awakeManager.releaseLeftoverAwake()
        val keep = registry.ordered().map { it.pkg }.toSet()
        runShell { fpsLimiter.uncapAll(keep) }
        // 1.7.0: Android keeps an app muted after Hinter stops; give leftovers their sound back.
        runShell { audioMuter.unmuteAll(keep) }
        if (appCache == null) refreshApps(null)
        if (expanded.isShowing) return
        val wasShowing = handle.isShowing
        if (!handle.show()) {
            fail("The sidebar could not be shown: ${handle.lastError}")
            return
        }
        refreshRings()
        if (!wasShowing) {
            log("sidebar shown (${registry.size} apps)")
            if (prefs.logTapPositions) log("tap positions are logged (troubleshooting setting, off when the bubble stops)")
        }
        scheduleRingTick()
    }

    /** Service teardown: windows go, dialogs close, executors stop before wake-lock/FPS cleanup. */
    fun shutdown() {
        isShutDown = true
        running = false
        detachOrientationWatch(restore = false, why = "the bubble shut down")
        // 1.7.0: like closeAll - the shown app's display leaves the panel's surface
        // before the panel goes, so it never draws into an abandoned one.
        shownKey?.let { park(it, hidden = false) }
        shownKey = null
        panelSurface = null
        pickerOpen = false
        dismissActiveDialog()
        cancelPendingAdd("the bubble shut down")
        cancelAllPendingFpsCaps()
        fullScreenHandoff.resetState()
        expanded.hideNow()
        handle.hide()
        main.removeCallbacksAndMessages(null)
        io.shutdown()
        shellIo.shutdown()
        // Share 400 ms with wakeIo as well: a cap still queued must not run after the
        // cleanup below has removed every cap.
        val ioDeadline = SystemClock.uptimeMillis() + 400L
        // 1.6.7: true when shellIo did not stop in time. A cap() already running cannot be
        // interrupted and may save its cap only after fpsCapped is read below.
        var shellIoLate = false
        for (ex in listOf(io, shellIo)) {
            try {
                val left = (ioDeadline - SystemClock.uptimeMillis()).coerceAtLeast(0L)
                if (!ex.awaitTermination(left, TimeUnit.MILLISECONDS)) {
                    if (ex === shellIo) shellIoLate = true
                    ex.shutdownNow()
                }
            } catch (_: InterruptedException) {
                if (ex === shellIo) shellIoLate = true
                ex.shutdownNow()
                Thread.currentThread().interrupt()
            }
        }
        touchInjector.shutdown()
        appsIo.shutdownNow()
        probeIo.shutdownNow()
        // Wait briefly for any in-flight wakeIo task to finish before releasing held wake locks.
        displayMonitor.shutdownExecutors(awaitWakeMs = (ioDeadline - SystemClock.uptimeMillis()).coerceAtLeast(0L))
        registry.ordered().forEach {
            displayMonitor.forgetStall(it.pkg)
            stopKeepAlive(it)
        }
        registry.clear()
        stopping.toList().forEach { stopKeepAlive(it) }
        stopping.clear()
        // A move to full screen still queued on io never runs after shutdownNow.
        fullScreenHandoff.clearMoving()
        displayMonitor.unregisterWatch()
        saveIo.shutdown()
        // Release anti-sleep wake locks and 30 fps caps on a bounded helper thread so
        // shutdown never hangs the main thread if Shizuku shell IPC is slow.
        expanded.setPanelPower(0f, false)
        val needsCleanup = awakeManager.anyAwake() || prefs.fpsCapped.isNotEmpty() || prefs.mutedApps.isNotEmpty() || shellIoLate
        if (needsCleanup) {
            val cleanupThread = Thread({
                try { awakeManager.releaseAllAwake("the bubble shut down", sweep = true) } catch (_: Throwable) {}
                // uncapAll() takes the limiter's lock, so it waits for a cap() still running
                // on the late shellIo and then removes that cap too.
                try { if (shellIoLate || prefs.fpsCapped.isNotEmpty()) fpsLimiter.uncapAll() } catch (_: Throwable) {}
                try { if (shellIoLate || prefs.mutedApps.isNotEmpty()) audioMuter.unmuteAll() } catch (_: Throwable) {}
            }, "bubble-shutdown-cleanup").apply {
                isDaemon = true
                start()
            }
            // 1.7.0: joined by awaitCleanup(), while the service releases the displays at
            // the same time (a wake lock is released by display id, the display may be gone:
            // PowerManagerShellCommand.java:213-256), instead of one wait after the other.
            shutdownCleanup = cleanupThread
        } else {
            awakeManager.releaseAllAwake("the bubble shut down")
        }
        // The troubleshooting opt-in lasts one bubble run, so it is never left on by accident.
        if (prefs.logTapPositions) {
            prefs.logTapPositions = false
            log("tap positions are no longer logged (switched off with the bubble)")
        }
        log("bubble shut down")
    }

    private var shutdownCleanup: Thread? = null

    /**
     * 1.7.0: waits for [shutdown]'s cleanup (wake locks, fps limits, sound) until
     * [deadline] (uptime ms). The service unbinds - and Shizuku removes the root
     * process - right after, so the commands get that long; it ends as soon as they do.
     */
    fun awaitCleanup(deadline: Long) {
        val t = shutdownCleanup ?: return
        shutdownCleanup = null
        try { t.join((deadline - SystemClock.uptimeMillis()).coerceAtLeast(1L)) } catch (_: InterruptedException) {}
        if (t.isAlive) {
            log("wake-lock / fps-cap / sound cleanup still running when the wait ended - leftovers are cleared at the next start")
        }
    }

    /** Stops every app in the bubble (main screen "turn off"). */
    fun closeAll() {
        val all = registry.ordered()
        log("closing all ${all.size} apps")
        dismissActiveDialog()
        cancelPendingAdd("all apps closed")
        cancelAllPendingFpsCaps()
        awakeManager.clearRecoveryHistory()
        touchInjector.endGesture("all apps closed")
        fullScreenHandoff.resetState(finishPendingMoves = true)
        detachOrientationWatch(restore = false, why = "all apps closed")
        // T8: park the shown app and stop every display BEFORE tearing down the panel surface.
        shownKey?.let { park(it, hidden = false) }
        all.forEach { s ->
            displayMonitor.forgetStall(s.pkg)
            removeFpsLimit(s.pkg)
            stopAppAndDisplay(s.pkg)
            stopping += s
            main.postDelayed({ stopKeepAlive(s) }, 1200)
        }
        if (expanded.isShowing) {
            shownKey = null
            panelSurface = null
            expanded.hideNow()
        }
        registry.clear()
        shownKey = null
        pickerOpen = false
        updateCount()
        awakeManager.syncAwake("all apps closed")
    }

    /** The root process died: every display is gone with it. */
    fun onEngineLost() {
        val had = registry.size
        engineSettled = false
        detachOrientationWatch(restore = false, why = "the root process was lost")
        dismissActiveDialog()
        cancelPendingAdd("the root process was lost")
        cancelAllPendingFpsCaps()
        fullScreenHandoff.resetState()
        fullScreenHandoff.clearMoving()
        awakeManager.onEngineLost()
        if (expanded.isShowing) {
            shownKey = null
            panelSurface = null
            expanded.hideNow()
            if (running) handle.show()
        }
        registry.ordered().forEach {
            displayMonitor.forgetStall(it.pkg)
            stopKeepAlive(it)
        }
        registry.clear()
        stopping.toList().forEach { stopKeepAlive(it) }
        stopping.clear()
        shownKey = null
        pickerOpen = false
        // The displays died with the root process: nothing to cancel on.
        touchInjector.resetGesture()
        // Every display died with the root process; no removal event comes for them.
        bottomBarCheckedAt.clear()
        bottomBarHiddenLogged.clear()
        powerKeyBarDisplays.clear()
        barHideFailLogged.clear()
        // 1.7.0: no game in the panel any more - the window must not keep 60 Hz/Steady.
        refreshPlayingLimits()
        refreshPanelPower()
        updateCount()
        if (had > 0) {
            log("root process lost - $had apps removed from the bubble")
            toast("Lost the connection to Shizuku. The bubble was emptied.")
        }
    }

    fun onScreenOff() = displayMonitor.onScreenOff()

    /** Lab 7b: whether the bubble displays come back on with the main screen. */
    fun onScreenOn() = displayMonitor.onScreenOn()

    fun onUnlocked() {
        displayMonitor.onUnlocked()
        if (orientationPolicy.clearLockEvidence()) {
            log("orientation lock evidence cleared: screen unlocked")
            shownKey?.let { refreshOpenAppMenu(it) }
        }
    }

    /** Lab 8c: the rings and stripes are read again (the screen is on). */
    private fun resumeRings() {
        if (isShutDown || !running) return
        refreshRings()
        scheduleRingTick()
        // 1.6.5: the screen is on again - the "Screen off" limit gives way to "Hidden games".
        // 1.6.7: also with a limit set but none recorded yet - after a quick screen off/on a
        // screen-off cap could still wait on shellIo, and nothing would replace it.
        if (anyFpsLimitSetting() || registry.ordered().any { fpsLimiter.isCapped(it.pkg) || fpsLimiter.needsRestore(it.pkg) }) reapplyFpsLimits()
    }

    /**
     * Lab 8c: the sidebar's handle must be on the screen whenever the bar is
     * closed (after the 15:25 freeze it was gone). Shows it again, and says so.
     */
    private fun ensureHandle(why: String) {
        if (isShutDown || !running || expanded.isShowing || handle.isShowing) return
        if (handle.show()) {
            refreshRings()
            log("sidebar was gone after $why - shown again")
        } else {
            log("sidebar was gone after $why and could not be shown: ${handle.lastError}")
        }
    }

    fun onSystemDialogsClosed(reason: String?) {
        // Lab 3: the user left what is in front (home swipe/key, recents). A
        // move to full screen in progress must not bring its app forward again
        // after this (the first home swipe re-opened the app).
        if (reason == "homekey" || reason == "recentapps") fullScreenHandoff.onUserLeft()
        if (expanded.isShowing && (reason == "homekey" || reason == "recentapps")) {
            log("system dialogs closed ($reason) - collapsing")
            collapse()
        }
    }

    /** 1.7.0: the phone screen's size (short x long side) and density at the last look. */
    private var lastScreen: String? = null
    // 1.7.0: the density/text size the sidebar and panel were made with; set only once
    // they really are (a give-up no longer makes the next change look like no change).
    private var builtMeasure: String? = null
    private var rebuildTries = 0
    private var rebuildWhy = ""
    private val rebuildRetry = Runnable { rebuildWindows(rebuildWhy) }

    private fun measureKey(): String =
        "${ctx.resources.displayMetrics.densityDpi} dpi, text ${ctx.resources.configuration.fontScale}x"

    private fun screenKey(): String {
        val s = OverlayWindows.screenSize(wm)
        return "${minOf(s.x, s.y)}x${maxOf(s.x, s.y)} @${ctx.resources.displayMetrics.densityDpi} dpi"
    }

    fun onConfigurationChanged() {
        // 1.7.0: folding, or a new resolution / display size (Samsung's screen
        // resolution, Android's display size). The windows below lay out again for the
        // new screen; the apps already in the bubble keep their display until they
        // leave it, new ones get the new size (specFor reads the screen at each add).
        val now = screenKey()
        val before = lastScreen
        lastScreen = now
        if (before != null && before != now && !isShutDown) {
            log("main screen changed: $before -> $now; ${registry.size} app(s) in the bubble keep their display, new ones get the new size")
        }
        applyLook(say = false)
        val measure = measureKey()
        val measuredIn = builtMeasure
        if (measuredIn != null && measuredIn != measure && !isShutDown) {
            rebuildTries = 0
            rebuildWindows("$measuredIn -> $measure")
            return
        }
        handle.reclamp()
        if (expanded.isShowing) expanded.relayout()
    }

    /**
     * 1.7.0: the windows keep the pixel sizes they were made with. After a new
     * density (Android's display size, Samsung's screen resolution) or text size
     * the bar ran past the screen edge and the sidebar's icons went oval until
     * Hinter was restarted (emulator: 1440x3120 @560 -> 1080x2340 @450). Make the
     * sidebar and the panel again, as a restart would. The apps keep running in
     * their displays; an open panel is closed first, so its app is parked.
     */
    private fun rebuildWindows(why: String) {
        if (isShutDown) return
        main.removeCallbacks(rebuildRetry)
        if (expanded.isShowing || fullScreenHandoff.isBusy || pendingAddPkg != null) {
            // Closed once; a panel opened again meanwhile is left alone.
            if (rebuildTries == 0 && expanded.isShowing && !expanded.isHiding && !fullScreenHandoff.isBusy) collapse()
            if (++rebuildTries <= REBUILD_TRIES) {
                rebuildWhy = why
                main.postDelayed(rebuildRetry, REBUILD_RETRY_MS)
            } else {
                log("sidebar and panel not made again for the new screen ($why): the panel stayed busy - trying again when the sidebar opens")
            }
            return
        }
        rebuildTries = 0
        builtMeasure = measureKey()
        handle.hide()
        expanded.hideNow()
        handle = newHandle()
        expanded = newExpanded()
        // The panel is closed here, so the sidebar belongs on screen whenever the bubble runs
        // (a collapse that ends later shows the new handle too; show() is idempotent).
        if (running && !handle.show()) {
            fail("The sidebar could not be shown: ${handle.lastError}")
            return
        }
        refreshRings()
        log("sidebar and panel made again for the new screen ($why)")
    }

    // ---- expand / collapse --------------------------------------------------

    /** Lab 8: opens the bar alone (bar mode); an app or the picker opens from it. */
    private fun expand(): Boolean {
        if (expanded.isShowing) {
            if (!expanded.isHiding || fullScreenHandoff.isFullHandoff) return true
            // Swiped again while the bar is still closing: finish that close now (the
            // handle is back) and open from it, instead of ignoring the swipe.
            expanded.finishHide()
            if (expanded.isShowing) return true
        }
        // 1.7.0: a rebuild that gave up (the panel stayed busy) is done now, at a calm moment.
        if (builtMeasure != null && builtMeasure != measureKey() && !fullScreenHandoff.isBusy && pendingAddPkg == null) {
            rebuildTries = 0
            rebuildWindows("$builtMeasure -> ${measureKey()}, late")
        }
        expanded.alignRight = handle.onRight
        expanded.anchorY = handle.centreY()
        expanded.setRow(registry.ordered())
        refreshOwnChoices()
        refreshRings()
        // The bar grows out of the handle, which stays a moment under it
        // (the expanded window is on top and takes every touch meanwhile).
        if (!expanded.show(from = handle.box(), barOnly = true)) {
            fail("The sidebar could not open: ${expanded.lastError}")
            return false
        }
        main.postDelayed({
            if (expanded.isShowing && !expanded.isHiding) handle.hide()
        }, BUBBLE_HANDOFF_MS)
        log("bar opened")
        armBarHide()
        scheduleRingTick()
        return true
    }

    private fun collapse() {
        dismissActiveDialog()
        if (!expanded.isShowing) return
        // Lab: during the handoff to full screen the app has already left; only
        // the full-size card is left to go (at once, it is the app's own picture).
        if (fullScreenHandoff.isFullHandoff) {
            fullScreenHandoff.endFullHandoff("the bubble was closed")
            return
        }
        fullScreenHandoff.interruptZoom()
        touchInjector.endGesture("the panel closed")
        cancelPendingAdd("the panel closed")
        main.removeCallbacks(barHide)
        // Park the shown app while the window (and its surface) still exists.
        shownKey?.let { park(it) }
        shownKey = null
        pickerOpen = false
        detachOrientationWatch(restore = true, why = "the panel closed")
        // Lab 8: the bar (and a panel, if open) slides back into the handle,
        // which shows again as it arrives and gives a little bounce.
        expanded.hide(
            to = handle.box(),
            onLand = {
                if (running) {
                    handle.show()
                    refreshRings()
                    handle.pop()
                }
            },
            onRemoved = {
                if (running) {
                    handle.show()
                    refreshRings()
                }
                scheduleRingTick()
            }
        )
        log("collapsed")
        scheduleRingTick()
    }

    /**
     * Lab 8: the panel closes into its app's place in the bar; the bar stays
     * and hides itself after a while without a touch (the setting).
     */
    private fun toBar() {
        dismissActiveDialog()
        if (!expanded.isShowing || expanded.inBar) return
        if (fullScreenHandoff.isBusy || registry.isEmpty) return collapse()
        touchInjector.endGesture("the panel closed")
        cancelPendingAdd("the panel closed")
        shownKey?.let { park(it) }
        shownKey = null
        pickerOpen = false
        detachOrientationWatch(restore = true, why = "the panel closed to the bar")
        expanded.closeToBar()
        log("panel closed - the bar stays")
        refreshRings()
        armBarHide()
    }

    private fun armBarHide() {
        main.removeCallbacks(barHide)
        barHideSeconds = prefs.sidebarHideSeconds
        if (barHideSeconds > 0) main.postDelayed(barHide, barHideSeconds * 1000L)
    }

    /**
     * Lab 8b: the main screen changed the sidebar settings. The handle moves
     * at once; an open bar keeps its place until it opens next time. [say] =
     * write the new settings to the log (not on every step of a slider).
     */
    fun onSidebarSettingsChanged(say: Boolean) {
        val right = prefs.sidebarOnRight
        val centre = prefs.sidebarCentre
        val centreLand = prefs.sidebarCentreLand
        if (handle.onRight != right || handle.centreFraction != centre || handle.centreLandscape != centreLand) {
            handle.onRight = right
            handle.centreFraction = centre
            handle.centreLandscape = centreLand
            handle.reclamp()
        }
        if (expanded.isShowing && expanded.inBar) armBarHide()
        if (say) {
            val hide = prefs.sidebarHideSeconds
            log(
                String.format(
                    Locale.ROOT, "sidebar settings: %s edge, at %.0f %% of the screen height, the bar hides %s",
                    if (right) "right" else "left", centre * 100, if (hide > 0) "after $hide s" else "never"
                )
            )
        }
    }

    /** 1.6.6: Settings → Panel changed (read where it is used; only logged here). */
    fun onPanelSettingsChanged() {
        log("panel settings: an app going to the background ${if (prefs.dragAwayShowsNext) "shows the next app" else "closes the panel"}")
    }

    /** Lab 9: apply appearance changes from Settings immediately, without rebuilding the bubble. */
    fun onLookSettingsChanged(say: Boolean) = applyLook(say)

    private fun applyLook(say: Boolean) {
        look = prefs.look
        palette = LookAndroid.palette(ctx, look)
        handle.applyLook(look, palette)
        expanded.applyLook(look, palette)
        refreshRings()
        if (say) log("look updated: ${look.describe()}")
    }

    private fun select(key: String, checkAlive: Boolean) {
        val s = registry.get(key) ?: return
        if (pendingAddPkg != null) cancelPendingAdd("switched to $key")
        pickerOpen = false
        val prev = shownKey
        if (prev == key && panelSurface != null) return
        if (prev != null && prev != key) {
            touchInjector.endGesture("switched to another app")
            park(prev)
        }
        shownKey = key
        if (prev != null && prev != key) detachOrientationWatch(restore = true, why = "switched to $key")
        registry.markShown(key)
        // 1.6.5: full speed when shown, unless "When the phone is hot" applies.
        cancelPendingFpsCap(key)
        applyFpsLimit(key, shown = true)
        applySound(key, shown = true)
        hideBarsOnShow(key)
        main.removeCallbacks(barHide)
        expanded.setAwake(prefs.isAwake(key))
        expanded.setAwakeAvailable(!awakeManager.sharesPhoneGroup)
        showSession(s)
        expanded.setRestartVisible(displayMonitor.isStalled(key))
        if (checkAlive) verifyAlive(s)
        checkBottomBar(key)
        refreshPlayingLimits()
        refreshPanelPower()
    }

    private fun openPicker() {
        if (!expanded.isShowing && !expand()) return
        main.removeCallbacks(barHide)
        touchInjector.endGesture("the app picker opened")
        shownKey?.let { park(it) }
        shownKey = null
        detachOrientationWatch(restore = true, why = "the app picker opened")
        pickerOpen = true
        expanded.showPicker(full = registry.isFull, panelSize = prefs.pickerPanelSize)
        if (!registry.isFull) {
            probeFront()
            loadApps()
        }
    }

    /** Lab: reads the main screen's front app on [probeIo] into [frontOnMain] (null until known). */
    private fun probeFront() {
        val gen = ++frontProbeGen
        frontOnMain = null
        expanded.picker.setCurrentApp(null)
        try {
            probeIo.execute {
                val top = ExtendService.svc?.let { fullScreenHandoff.topOnMainScreen(it) }
                main.post {
                    if (gen == frontProbeGen) {
                        frontOnMain = top
                        updatePickerCurrentApp()
                    }
                }
            }
        } catch (_: Exception) {
            // Executor already shut down (service stopping).
        }
    }

    private fun updatePickerCurrentApp() {
        if (!pickerOpen) return
        val pkg = frontOnMain
        if (pkg == null || pkg == ctx.packageName || pkg in homePackages || registry.get(pkg) != null) {
            expanded.picker.setCurrentApp(null)
            return
        }
        val item = appCache?.firstOrNull { it.packageName == pkg }
        expanded.picker.setCurrentApp(item)
    }

    // ---- output routing -----------------------------------------------------

    /**
     * Points [key]'s display at its keep-alive consumer (reader, else the dummy
     * surface). [hidden]: the app stays in the bubble out of sight, so the
     * 30 fps setting applies; false when it is on its way out (full screen, close).
     */
    private fun park(key: String, hidden: Boolean = true) {
        val s = registry.get(key) ?: return
        if (shownKey == key) {
            panelSurface = null
            expanded.freezePanelStats()
        }
        // 1.7.0: after the caller has cleared shownKey (collapse, picker, switch) -
        // also when parking fails below, so 60 Hz, Steady and the playing limits
        // never stay set for a game that left the panel.
        main.post {
            refreshPlayingLimits()
            refreshPanelPower()
        }
        val c = core ?: return
        if (!c.virtualDisplayIds.containsKey(key)) return
        var ka = s.keepAlive
        if (ka == null) {
            ka = try {
                ImageReaderConsumer(s.spec.width, s.spec.height, key)
            } catch (e: Exception) {
                log("keep-alive reader for $key failed: ${e.javaClass.simpleName}: ${e.message} - using the dummy surface")
                null
            }
        }
        try {
            repointSurface(c, key, ka?.surface ?: DummyKeepAlive.shared)?.let { error(it) }
            s.keepAlive = ka
            log("$key -> keep-alive (${if (ka == null) "dummy" else "reader"})")
            // The hidden fps limit and the hidden mute, both a moment later.
            if (hidden) scheduleFpsCap(key) else cancelPendingFpsCap(key)
        } catch (e: Exception) {
            ka?.stop()
            s.keepAlive = null
            log("parking $key failed: ${e.javaClass.simpleName}: ${e.message}")
            try {
                c.updateSurface(key, DummyKeepAlive.shared)
            } catch (_: Exception) {
            }
            toast("${s.label} may stop drawing in the background: ${e.javaClass.simpleName}")
        }
    }

    /**
     * MediaCore.updateSurface through the checked root-process call (review E8):
     * returns why nothing was re-pointed, or null when it was. Throws like
     * updateSurface when the app knows no display for [key].
     */
    private fun repointSurface(c: MediaCore, key: String, surface: Surface): String? {
        val id = c.virtualDisplayIds[key] ?: throw RuntimeException("Virtual display for $key not found")
        val svc = ExtendService.svc ?: return "not connected to Shizuku"
        return if (svc.updateVirtualDisplaySurfaceChecked(id, surface)) null
        else {
            // Only a definitive negative reply invalidates the mapping, not an IPC failure.
            c.virtualDisplayIds.remove(key, id)
            "display $id is gone in the root process"
        }
    }

    private fun stopKeepAlive(s: BubbleSession) {
        stopping -= s
        limitWatch.pause(s.pkg)
        val ka = s.keepAlive
        if (ka is ImageReaderConsumer) {
            ka.changeSegment(null)?.let { log("${s.pkg} $it") }
            val (ms, fps) = ka.rate()
            if (ms >= 5000) {
                log(String.format(Locale.ROOT, "%s hidden %d s: reader average %.1f fps (whole period; %s)",
                    s.pkg, ms / 1000, fps, fpsSettingsText()))
            }
        }
        ka?.stop()
        s.keepAlive = null
    }

    private fun scheduleFpsCap(key: String) {
        cancelPendingFpsCap(key)
        // 1.7.0: an app whose last reset failed still gets the (cheap) undo, so it is tried again.
        val fps = anyFpsLimitSetting() || fpsLimiter.isCapped(key) || fpsLimiter.needsRestore(key)
        // 1.7.0: Mute hidden apps waits a short moment, so a quick switch back (or a panel
        // picture that comes straight back, with the app still shown) never mutes it.
        val mute = prefs.toggleFor(AppToggle.MUTE, key)
        if (fps) {
            val task = Runnable {
                pendingFpsCaps.remove(key)
                if (isShutDown) return@Runnable
                if (registry.get(key) == null || shownKey == key) return@Runnable
                applyFpsLimit(key, shown = false)
            }
            pendingFpsCaps[key] = task
            main.postDelayed(task, HIDDEN_FPS_CAP_DELAY_MS)
        }
        if (mute) {
            val muteTask = Runnable {
                pendingMutes.remove(key)
                if (isShutDown) return@Runnable
                if (registry.get(key) == null || shownKey == key) return@Runnable
                applySound(key, shown = false)
            }
            pendingMutes[key] = muteTask
            main.postDelayed(muteTask, HIDDEN_MUTE_DELAY_MS)
        }
    }

    /** 1.6.5: true when a Settings → Performance row sets a limit. */
    private fun anyFpsLimitSetting(): Boolean =
        fpsLimitSupported && (FpsPolicy.Kind.entries.any { prefs.fpsRow(it).on } || prefs.anyAppFpsLimit())

    /** Android's Game Mode frame-rate override needs Android 13; below it Hinter sets no limit at all. */
    private val fpsLimitSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /**
     * 1.6.5: queues on shellIo the limit [FpsPolicy] gives [pkg] now, or its
     * removal. [shown]: [pkg] is in the open panel. Main thread.
     */
    private fun applyFpsLimit(pkg: String, shown: Boolean) {
        // 1.6.7: the app's own choices from its menu win over Settings.
        val hidden = prefs.fpsLimit(FpsPolicy.Kind.HIDDEN, pkg)
        val off = prefs.fpsLimit(FpsPolicy.Kind.SCREEN_OFF, pkg)
        val phoneOff = displayMonitor.phoneOff
        val awake = prefs.isAwake(pkg)
        // 1.7.0: "While you play" - another game is shown in the panel.
        val game = if (shown) null else gameInPanel()
        val playing = if (game != null && game != pkg) prefs.fpsLimit(FpsPolicy.Kind.PLAYING, pkg) else null
        val fps = if (!fpsLimitSupported) null
        else FpsPolicy.target(shown, hidden, off, prefs.fpsLimit(FpsPolicy.Kind.HOT, pkg), phoneOff, awake, displayMonitor.thermalStatus, playing)
        val reader = if (shown) null else registry.get(pkg)?.keepAlive as? ImageReaderConsumer
        if (fps != null) {
            val why = FpsPolicy.reason(shown, phoneOff, awake, hidden, off, playing)
            runShell {
                fpsLimiter.cap(pkg, fps, why)
                if (reader != null) main.post { markReader(pkg, reader, displayMonitor.phoneOff) }
            }
        } else {
            // 1.6.7: always queued. A cap may still wait on shellIo (behind a slow dumpsys)
            // and is not in fpsCapped yet; queued after it, the removal runs after it.
            // uncap() returns at once for an app without a limit.
            runShell {
                fpsLimiter.uncap(pkg)
                if (reader != null) main.post { markReader(pkg, reader, displayMonitor.phoneOff) }
            }
        }
    }

    /** 1.7.0: the game shown in the panel now, or null ("While you play" applies to the others). */
    private fun gameInPanel(): String? =
        shownKey?.takeIf { expanded.isShowing && !pickerOpen && isGameApp(it) == true }

    /** 1.7.0: the game [refreshPlayingLimits] last applied "While you play" for (null = none). */
    private var playingFor: String? = null

    /**
     * 1.7.0: a game came into the panel or left it - the other hidden apps get the
     * limit that applies now. Apps still waiting for their hidden limit are left to
     * that wait, which reads the same state when it runs. Main thread.
     */
    private fun refreshPlayingLimits() {
        if (isShutDown || !running || !fpsLimitSupported) return
        if (closingFps.defer(shownKey)) return
        val game = gameInPanel()
        if (game == playingFor) return
        playingFor = game
        registry.ordered().forEach { s ->
            if (s.pkg != shownKey && !pendingFpsCaps.containsKey(s.pkg)) applyFpsLimit(s.pkg, shown = false)
        }
    }

    /** 1.7.0: hidden apps that draw clearly above their limit ([refreshRings] feeds it). Main thread. */
    private val limitWatch = LimitWatch()

    /** 1.7.0: [pkg] draws clearly above its limit - check it on shellIo ([HiddenFpsLimiter.verify]). */
    private fun checkFpsLimit(pkg: String, measured: Double) {
        val expected = fpsLimiter.limitOf(pkg) ?: return
        runShell {
            if (fpsLimiter.limitOf(pkg) == expected) {
                val uid = try { ctx.packageManager.getApplicationInfo(pkg, 0).uid } catch (_: Exception) { null }
                fpsLimiter.verify(pkg, measured, uid)?.let { line -> main.post { log(line) } }
            }
        }
    }

    private fun splitReaderWindows(off: Boolean) {
        registry.ordered().forEach { session ->
            limitWatch.pause(session.pkg)
            markReader(session.pkg, session.keepAlive as? ImageReaderConsumer, off)
        }
    }

    private fun markReader(pkg: String, reader: ImageReaderConsumer?, off: Boolean) {
        if (reader == null || registry.get(pkg)?.keepAlive !== reader) return
        val limit = fpsLimiter.limitOf(pkg)?.toString() ?: "none"
        val label = "requested cap $limit, screen ${if (off) "off" else "on"}"
        reader.changeSegment(label)?.let { log("$pkg $it") }
    }

    /** 1.6.5: every app in the bubble gets the limit that applies now (settings, screen or heat changed). */
    private fun reapplyFpsLimits() {
        if (isShutDown || !running) return
        playingFor = gameInPanel()
        cancelAllPendingFpsCaps()
        val shown = if (expanded.isShowing && !pickerOpen) shownKey else null
        registry.ordered().forEach { s -> applyFpsLimit(s.pkg, shown = s.pkg == shown) }
    }

    /** 1.6.5: the phone's thermal status changed - only the shown app's limit depends on it. */
    private fun onThermalChanged() {
        if (isShutDown || !running) return
        val key = shownKey ?: return
        if (!expanded.isShowing || pickerOpen) return
        if (prefs.fpsLimit(FpsPolicy.Kind.HOT, key) == null && !fpsLimiter.isCapped(key)) return
        hotRelease?.let { main.removeCallbacks(it) }
        hotRelease = null
        if (displayMonitor.thermalStatus < FpsPolicy.HOT_FROM_STATUS && fpsLimiter.isCapped(key)) {
            // 1.6.7: cooled down - full speed again only after HOT_RELEASE_MS without heat,
            // so a status flapping around LIGHT does not switch the game's rate (and two
            // `cmd game` calls) on every change. A new heat report cancels the wait.
            val r = Runnable {
                hotRelease = null
                if (isShutDown || !running || shownKey != key || !expanded.isShowing || pickerOpen) return@Runnable
                applyFpsLimit(key, shown = true)
            }
            hotRelease = r
            main.postDelayed(r, HOT_RELEASE_MS)
            return
        }
        applyFpsLimit(key, shown = true)
    }

    /** 1.6.7: the pending "cooled down" removal of the shown app's heat limit, or null. */
    private var hotRelease: Runnable? = null

    private fun cancelPendingFpsCap(key: String) {
        pendingFpsCaps.remove(key)?.let { main.removeCallbacks(it) }
        pendingMutes.remove(key)?.let { main.removeCallbacks(it) }
    }

    private fun cancelAllPendingFpsCaps() {
        pendingFpsCaps.values.forEach { main.removeCallbacks(it) }
        pendingFpsCaps.clear()
        pendingMutes.values.forEach { main.removeCallbacks(it) }
        pendingMutes.clear()
    }

    /**
     * Queues removing [pkg]'s 30 fps limit. Also queued while a cap may still be
     * waiting on shellIo (the setting is on), so the removal always runs after it.
     */
    private fun removeFpsLimit(pkg: String) {
        cancelPendingFpsCap(pkg)
        // 1.6.7: always queued (see applyFpsLimit); a no-op for an app without a limit.
        runShell { fpsLimiter.uncap(pkg) }
        // 1.7.0: the app leaves the bubble (full screen, close): its sound comes back.
        runShell { audioMuter.unmute(pkg) }
    }

    /**
     * 1.7.0: [pkg] is silent while hidden when "Mute hidden apps" (or its own choice)
     * says so. Always queued, like the limits: a mute still waiting on shellIo is
     * undone by the unmute queued after it. Main thread.
     */
    private fun applySound(pkg: String, shown: Boolean) {
        val mute = !shown && registry.get(pkg) != null && prefs.toggleFor(AppToggle.MUTE, pkg)
        runShell { if (mute) audioMuter.mute(pkg) else audioMuter.unmute(pkg) }
    }

    /** 1.7.0: the app shown in the open panel, or null. */
    private fun shownInPanel(): String? = shownKey?.takeIf { expanded.isShowing && !pickerOpen }

    /** 1.7.0 Settings → Panel → Mute hidden apps changed: every app gets it now. */
    fun onSoundSettingsChanged() {
        if (isShutDown) return
        log("panel settings: hidden apps ${if (prefs.muteHidden) "are muted" else "keep their sound"}")
        val shown = shownInPanel()
        registry.ordered().forEach { applySound(it.pkg, shown = it.pkg == shown) }
    }

    /**
     * 1.7.0: what the panel window asks Android for now - "60 Hz while you play" and
     * "Steady performance while you play", only while a game is shown ([PanelPower]).
     */
    private fun refreshPanelPower() {
        if (isShutDown) return
        val game = gameInPanel()
        val (hz, steady) = PanelPower.want(
            game,
            sixty = game != null && prefs.toggleFor(AppToggle.SIXTY, game),
            steady = game != null && steadySupported && prefs.toggleFor(AppToggle.STEADY, game)
        )
        expanded.setPanelPower(hz, steady)?.let { log("panel window: $it" + (game?.let { g -> " ($g in the panel)" } ?: "")) }
    }

    /** 1.7.0 Settings → Performance → 60 Hz / Steady performance changed. */
    fun onPanelPowerSettingsChanged() {
        if (isShutDown) return
        log("performance settings: 60 Hz in the panel ${if (prefs.sixtyWhilePlaying) "on" else "off"}, " +
            "steady performance in the panel ${if (prefs.steadyWhilePlaying) "on" else "off"}${if (steadySupported) "" else " (not supported here)"}")
        refreshPanelPower()
    }

    /** 1.7.0: whether this phone can do "Steady performance" (Settings greys the row out otherwise). */
    fun isSteadySupported(): Boolean = steadySupported

    /** Settings' "Log tap positions": restart the tap log so the next taps are logged. Main thread. */
    fun onTapPositionLoggingChanged(on: Boolean) {
        if (isShutDown) return
        if (on) touchInjector.restartTapLog()
        log(if (on) "tap positions are logged (troubleshooting setting, off when the bubble stops)"
            else "tap positions are no longer logged")
    }

    /** 1.6.5 Settings → Performance changed: every app gets its new limit now. */
    fun onFpsSettingsChanged() {
        if (isShutDown) return
        log("performance settings: ${fpsSettingsText()}")
        reapplyFpsLimits()
    }

    private fun fpsSettingsText(): String {
        fun v(kind: FpsPolicy.Kind) = FpsPolicy.describe(prefs.fpsRow(kind).limit)
        val own = registry.ordered().count { prefs.hasOwnChoices(it.pkg) }
        return "hidden games ${v(FpsPolicy.Kind.HIDDEN)}, another game open ${v(FpsPolicy.Kind.PLAYING)}, screen off ${v(FpsPolicy.Kind.SCREEN_OFF)}, when hot ${v(FpsPolicy.Kind.HOT)}" +
            ", resolution in the bubble ${prefs.bubbleScalePercent} %" +
            if (own > 0) "; $own app(s) in the bubble with own choices" else ""
    }

    /** 1.6.7: one entry per app in the bubble for the Status orb; true = it has a frame-rate limit now. */
    fun statusDots(): List<Boolean> = if (isShutDown) emptyList() else registry.ordered().map { fpsLimiter.isCapped(it.pkg) }

    /** 1.6.9: one row per app in the bubble for the Status card "In the bubble now". */
    fun statusApps(): List<StatusApp> = if (isShutDown) emptyList() else registry.ordered().map { s ->
        StatusApp(s.pkg, s.label, s.icon, StatusApp.roundFps(statusFps[s.pkg]), fpsLimiter.isCapped(s.pkg), fpsLimiter.limitOf(s.pkg))
    }

    /** 1.6.7: [pkg]'s own choices changed in its menu: it gets its new limit now. */
    fun onAppFpsChanged(pkg: String) {
        if (isShutDown || registry.get(pkg) == null) return
        fun v(kind: FpsPolicy.Kind) = prefs.appFps(kind, pkg)?.let { if (it == FpsPolicy.APP_OFF) "off" else "$it fps" } ?: "settings"
        log("own choices for $pkg: hidden ${v(FpsPolicy.Kind.HIDDEN)}, another game open ${v(FpsPolicy.Kind.PLAYING)}, screen off ${v(FpsPolicy.Kind.SCREEN_OFF)}, when hot ${v(FpsPolicy.Kind.HOT)}")
        cancelPendingFpsCap(pkg)
        applyFpsLimit(pkg, shown = pkg == shownKey && expanded.isShowing && !pickerOpen)
    }

    override fun onPanelSurface(key: String, surface: Surface) {
        if (key != shownKey) {
            log("stale panel surface for $key ignored")
            return
        }
        val s = registry.get(key) ?: return
        val c = core
        if (c == null || ExtendService.svc == null || !engineSettled) {
            fail("Not connected to Shizuku yet. Try again in a moment.")
            if (c?.virtualDisplayIds?.get(key) == null) dropSession(s, destroyDisplay = false)
            else collapse()
            return
        }
        panelSurface = surface
        cancelPendingFpsCap(key)
        // 1.7.0: the picture came back for the shown app: it must have its sound
        // (a no-op, without any shell call, when Hinter did not mute it).
        applySound(key, shown = true)
        if (c.virtualDisplayIds.containsKey(key)) {
            val displayId = c.virtualDisplayIds[key]
            try {
                val miss = repointSurface(c, key, surface)
                if (miss != null) {
                    log("$key -> panel NOT done: $miss")
                    toast("Could not show ${s.label}: $miss")
                    if (!c.virtualDisplayIds.containsKey(key)) dropSession(s, destroyDisplay = false)
                    else collapse()
                    return
                }
                log("$key -> panel")
                // Lab 7c: the last chance before a black panel.
                displayId?.let { id -> displayMonitor.wakeDisplay(key, id, "opening the panel") }
                if (displayId != null) expanded.onAppReattached(key, s.sessionId, displayId)
                // Only now is the keep-alive consumer free: after a failed
                // switch the display still draws into it.
                stopKeepAlive(s)
                displayMonitor.notePanelStart(key)
                startOrientationWatch(key)
            } catch (e: Exception) {
                log("showing $key failed: ${e.javaClass.simpleName}: ${e.message}")
                toast("Could not show ${s.label}: ${e.javaClass.simpleName}")
                collapse()
            }
            return
        }
        val awake = prefs.isAwake(key)
        val hideDecors = shouldHideSystemDecors(key)
        val noCutout = shouldDropCutout(key)
        // Create synchronously while the Surface is owned; launch separately below.
        val createStart = SystemClock.uptimeMillis()
        try {
            // Lab 8 / v1.5.6: anti-sleep requests ALWAYS_UNLOCKED; non-game apps omit
            // system decorations (flag 512) when enabled so Android's taskbar stays hidden
            // while games keep flag 512 for smooth 60 fps frame pacing.
            c.setupVirtualDisplay(ctx, key, surface, s.spec.width, s.spec.height, s.spec.densityDpi,
                displayName = AwakeDisplayName.of(key, awake, hideDecors, noCutout))
        } catch (e: Exception) {
            log("creating the display for $key threw ${e.javaClass.simpleName}: ${e.message}")
        }
        val createMs = SystemClock.uptimeMillis() - createStart
        val id = c.virtualDisplayIds[key]
        if (id == null) {
            fail("Could not create a screen for ${s.label}.")
            dropSession(s, destroyDisplay = false)
        } else {
            val state = displayMonitor.stateOf(id)
            displayMonitor.recordDisplayState(id)
            log("display $id created for $key: ${s.spec.width}x${s.spec.height} @${s.spec.densityDpi}dpi, " +
                "state ${state?.let { DisplayDiag.stateName(it) } ?: "not visible to the app"}" +
                (if (awake) ", anti-sleep on (lock flag asked)" else "") +
                (if (hideDecors) ", system bar hidden (non-game)" else "") +
                (if (noCutout) ", phone cutout not copied (video)" else "") +
                "; create took $createMs ms")
            val service = ExtendService.svc
            // Track the launch's identity/lifecycle so the panel's cover does not
            // time out and reveal an app whose launch is still queued behind io work.
            expanded.onAppLaunchQueued(key, s.sessionId, id)
            val queued = runIo {
                if (c.virtualDisplayIds[key] != id || ExtendService.svc !== service) {
                    main.post { expanded.onAppLaunchFinished(key, s.sessionId, id) }
                    return@runIo
                }
                main.post { expanded.onAppLaunchStarted(key, s.sessionId, id) }
                val start = SystemClock.uptimeMillis()
                val result = try {
                    service?.launchAppOnDisplay(key, id)
                } catch (e: Exception) {
                    "Error: ${e.javaClass.simpleName}"
                }
                val elapsed = SystemClock.uptimeMillis() - start
                main.post {
                    if (isShutDown || registry.get(key) !== s || core !== c ||
                        c.virtualDisplayIds[key] != id || ExtendService.svc !== service) {
                        expanded.onAppLaunchFinished(key, s.sessionId, id)
                        return@post
                    }
                    log("launch $key on display $id took $elapsed ms: ${ExtendService.shortError(result)}")
                    if (result?.startsWith("Launched") != true) {
                        toast(ctx.getString(R.string.service_launch_failed, key, ExtendService.shortError(result)))
                        expanded.onAppLaunchFinished(key, s.sessionId, id)
                    } else {
                        expanded.onAppPlaced(key, s.sessionId, id)
                    }
                    main.postDelayed({
                        if (!isShutDown && registry.get(key) === s && core?.virtualDisplayIds?.get(key) == id) {
                            if (shownKey == key) verifyAlive(s)
                            logWindowsOn(key, id)
                        }
                    }, 2500)
                }
            }
            if (!queued) expanded.onAppLaunchFinished(key, s.sessionId, id)
            if (awake) awakeManager.syncAwake("$key got its display")
            // Lab 7c: born into a sleeping group (12/12 08:01, unproven) - wake it.
            displayMonitor.wakeDisplay(key, id, "it was created off")
            displayMonitor.logDisplayGroup(key, id)
            displayMonitor.notePanelStart(key)
            startOrientationWatch(key)
        }
    }

    override fun onPanelSurfaceGone(key: String, surface: Surface) {
        if (isShutDown) return
        if (surface === panelSurface) {
            log("panel surface lost while $key was shown - parking it")
            touchInjector.endGesture("the panel surface was lost")
            park(key)
        }
    }

    override fun onPanelTouch(key: String, event: MotionEvent) {
        // Read before the injector takes (and recycles) the event.
        val ended = event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL
        touchInjector.onPanelTouch(key, event)
        if (ended) scheduleBarSweep()
    }

    /** Frame pacing of the panel for one showing of [key] (logged when it closes). */
    override fun onPanelStats(key: String, summary: String) =
        displayMonitor.onPanelStats(key, summary)

    // ---- sessions -----------------------------------------------------------

    private fun cancelPendingAdd(why: String) {
        val hadPending = pendingAddPkg != null
        addGeneration++
        pendingAddPkg = null
        fullScreenHandoff.closeCurtain(why)
        if (hadPending && !isShutDown && expanded.isShowing && !expanded.isHiding && !expanded.inBar) {
            expanded.restoreAfterAdd()
        }
    }

    private fun showOverlayDialog(dialog: AlertDialog) {
        dismissActiveDialog()
        activeDialog = dialog
        dialog.setOnDismissListener {
            if (activeDialog === dialog) activeDialog = null
        }
        dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        dialog.show()
    }

    private fun dismissActiveDialog() {
        val d = activeDialog ?: return
        activeDialog = null
        try {
            if (d.isShowing) d.dismiss()
        } catch (_: Exception) {
        }
    }

    private fun addApp(item: AppItem) {
        if (!engineSettled || core == null || ExtendService.svc == null) {
            fail("Not connected to Shizuku yet. Try again in a moment.")
            return
        }
        if (item.packageName in pendingExit) {
            // Its close is still clearing its tasks on io: add it once that is done,
            // so the close can never remove the app's new run.
            log("${item.packageName} is still closing - adding it right after")
            if (!runIo { main.post { if (!isShutDown) addApp(item) } }) pendingExit.remove(item.packageName)
            return
        }
        if (pendingAddPkg != null) {
            log("ignoring duplicate add of ${item.packageName} while $pendingAddPkg is still being added")
            return
        }
        if (registry.contains(item.packageName)) {
            select(item.packageName, checkAlive = true)
            return
        }
        if (registry.isFull) {
            expanded.picker.showFull()
            return
        }
        val spec = specFor(item.packageName)
        val s = BubbleSession(item.packageName, item.appName, item.image, spec)
        pendingAddPkg = item.packageName
        val gen = ++addGeneration
        log("adding ${item.packageName}: ${spec.width}x${spec.height} @${spec.densityDpi}dpi")
        // Lab: was this app the one in front on the main screen (read as the
        // picker opened)? Then the panel starts as the whole screen and settles
        // into its place; otherwise it opens out of the app's icon in the row.
        val front = frontOnMain
        val wasInFront = front == item.packageName
        // v1.4.7 / Lab 3: cover the main screen only when the app was in front (or unknown).
        val covered = front == null || wasInFront
        var coverKind = if (covered) "black" else "off"
        val start = Runnable {
            // T9: commit to registry atomically only if this add is still current and picker is still open.
            val stillValid = gen == addGeneration && !isShutDown && expanded.isShowing && pickerOpen &&
                engineSettled && core != null && ExtendService.svc != null && !registry.contains(s.pkg) && !registry.isFull
            if (stillValid) {
                pendingAddPkg = null
                // v1.4.7: supersede any in-flight move to full screen for this package.
                fullScreenHandoff.markSuperseded(s.pkg)
                registry.add(s)
                expanded.setRow(registry.ordered())
                refreshOwnChoices()
                updateCount()
                // Lab7: the curtain goes once the app shows in its panel, behind
                // the still-closed cover; only then does the card settle.
                if (Curtain.isOpen) expanded.settleGate = { go -> fullScreenHandoff.closeCurtain("${s.pkg} shows in the bubble", go) }
                select(s.pkg, checkAlive = false)
                val how = if (wasInFront && expanded.zoomFromFull()) {
                    "from full screen"
                } else {
                    expanded.growFromRow(s.pkg)
                    "out of the row"
                }
                log("${s.pkg}: the panel opens $how (in front when the picker opened: ${front ?: "unknown"}; cover $coverKind)")
            } else {
                if (gen != addGeneration) return@Runnable
                if (pendingAddPkg == s.pkg) pendingAddPkg = null
                fullScreenHandoff.closeCurtain("the add was dropped")
                expanded.restoreAfterAdd()
            }
        }
        if (wasInFront) {
            expanded.fadeForAdd(COVER_FADE_MS)
            snapshotOf(item.packageName) { snap ->
                val picture = snap.picture
                val spare = snap.spare
                val stillActive = gen == addGeneration && !isShutDown && expanded.isShowing && pickerOpen
                if (!stillActive) {
                    picture?.recycle()
                    spare?.recycle()
                    if (gen == addGeneration) {
                        if (pendingAddPkg == s.pkg) pendingAddPkg = null
                        expanded.restoreAfterAdd()
                    }
                    log("${s.pkg}: snapshot arrived after add was cancelled")
                    return@snapshotOf
                }
                coverKind = if (picture != null) "picture of the app" else "black"
                expanded.coverMainScreen(picture, COVER_FADE_MS)
                log("${s.pkg}: cover = $coverKind (${snap.how})")
                val coverFullAt = SystemClock.uptimeMillis() + COVER_FADE_MS + COVER_LEAD_MS
                val screen = OverlayWindows.screenSize(wm)
                val plan = CurtainPlan.use(
                    wasInFront = true,
                    hasPicture = picture != null && spare != null,
                    screenShape = CardMorph.sameShape(spec.width, spec.height, screen.x, screen.y),
                    alreadyOpen = Curtain.isOpen
                )
                if (plan.curtain && spare != null) {
                    fullScreenHandoff.openCurtain(s.pkg, spare) { main.postAtTime(start, coverFullAt) }
                } else {
                    spare?.recycle()
                    log("${s.pkg}: no curtain (${plan.why})")
                    main.postDelayed(start, COVER_FADE_MS + COVER_LEAD_MS)
                }
            }
        } else {
            expanded.fadeForAdd(COVER_FADE_MS, withRow = false)
            if (covered) {
                expanded.coverMainScreen(null, COVER_FADE_MS)
                main.postDelayed(start, COVER_FADE_MS + COVER_LEAD_MS)
            } else {
                main.postDelayed(start, COVER_FADE_MS)
            }
        }
    }

    /**
     * Lab6: a picture of [pkg] as it is in front of the main screen (its task
     * snapshot, read on [probeIo]). [done] runs on the main thread with the
     * picture (null = use black) and how it went, after [SNAP_WAIT_MS] at the
     * latest - a late picture is dropped.
     */
    private fun snapshotOf(pkg: String, done: (Snap) -> Unit) {
        val svc = ExtendService.svc ?: return done(Snap(null, null, "SNAP not used: service not connected"))
        var answered = false
        val t0 = SystemClock.uptimeMillis()
        val timeout = Runnable {
            if (!answered) {
                answered = true
                done(Snap(null, null, "SNAP not used: no answer within $SNAP_WAIT_MS ms"))
            }
        }
        main.postDelayed(timeout, SNAP_WAIT_MS)
        // Read on the main thread; the snapshot itself is read on probeIo.
        val size = OverlayWindows.screenSize(wm)
        try {
            probeIo.execute {
                val snap = readSnapshot(svc, pkg, size)
                main.post {
                    val ms = SystemClock.uptimeMillis() - t0
                    if (answered) {
                        snap.picture?.recycle()
                        snap.spare?.recycle()
                        log("$pkg: the picture came too late ($ms ms): ${snap.how}")
                    } else {
                        answered = true
                        main.removeCallbacks(timeout)
                        done(Snap(snap.picture, snap.spare, "${snap.how}; $ms ms in all"))
                    }
                }
            }
        } catch (_: Exception) {
            // Executor already shut down (service stopping).
            main.removeCallbacks(timeout)
            if (!answered) {
                answered = true
                done(Snap(null, null, "SNAP not used: service stopping"))
            }
        }
    }

    /**
     * Lab6: the app's picture for the cover and how it went. Lab7: [spare] is
     * a second bitmap on the same buffer, for the curtain (no copy; each holds
     * the buffer, so either can be let go first).
     */
    private class Snap(val picture: Bitmap?, val spare: Bitmap?, val how: String)

    /** Lab6: [svc]'s snapshot of [pkg] as bitmaps (none when missing or unusable) and what happened. */
    private fun readSnapshot(svc: IRootService, pkg: String, size: android.graphics.Point): Snap {
        val b = try {
            svc.snapshotOfFront(pkg)
        } catch (e: Exception) {
            return Snap(null, null, "SNAP failed: ${e.javaClass.simpleName}: ${e.message}")
        } ?: return Snap(null, null, "SNAP: no answer")
        b.classLoader = HardwareBuffer::class.java.classLoader
        val how = b.getString("log") ?: "SNAP: ?"
        val buf = try {
            if (Build.VERSION.SDK_INT >= 33) b.getParcelable("buffer", HardwareBuffer::class.java)
            else @Suppress("DEPRECATION") b.getParcelable<HardwareBuffer>("buffer")
        } catch (e: Exception) {
            null
        } ?: return Snap(null, null, how)
        try {
            val rotation = b.getInt("rotation", -1)
            val screen = ctx.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation
            if (rotation >= 0 && screen != null && rotation != screen) {
                return Snap(null, null, "$how; not used: taken at rotation $rotation, the screen is at $screen")
            }
            // Lab6b: the cover stretches the picture over the whole screen - only
            // a picture of the screen's shape may (a cropped one would be distorted).
            if (!CardMorph.sameShape(buf.width, buf.height, size.x, size.y)) {
                return Snap(null, null, "$how; not used: ${buf.width}x${buf.height} is not the screen's shape (${size.x}x${size.y})")
            }
            val id = b.getInt("colorSpace", -1)
            val space = ColorSpace.Named.values().map { ColorSpace.get(it) }.firstOrNull { it.id == id }
                ?: ColorSpace.get(ColorSpace.Named.SRGB)
            val bitmap = try {
                Bitmap.wrapHardwareBuffer(buf, space)
            } catch (e: Exception) {
                null
            }
            val spare = if (bitmap == null) null else try {
                Bitmap.wrapHardwareBuffer(buf, space)
            } catch (e: Exception) {
                null
            }
            return if (bitmap == null) Snap(null, null, "$how; not used: could not be shown") else Snap(bitmap, spare, how)
        } finally {
            // Each bitmap keeps its own hold on the buffer; always release the client handle.
            buf.close()
        }
    }

    /**
     * The screen's own size and density, matching tablet/landscape orientation when appropriate.
     * 1.7.0: the app's own Orientation (its menu) wins when [own].
     */
    private fun specFor(pkg: String, own: Boolean = true): DisplaySpec = scaledForBubble(pkg, fullSpecFor(pkg, own))

    /** [specFor] before "Resolution in the bubble" (which keeps the shape). */
    private fun fullSpecFor(pkg: String, own: Boolean): DisplaySpec {
        val screen = OverlayWindows.screenSize(wm)
        val dpi = ctx.resources.displayMetrics.densityDpi
        val pm = ctx.packageManager
        val orientation = try {
            pm.getLaunchIntentForPackage(pkg)?.resolveActivityInfo(pm, 0)?.screenOrientation ?: -1
        } catch (_: Exception) {
            -1
        }
        return DisplaySpec.forActivity(
            screen.x,
            screen.y,
            dpi,
            orientation,
            ctx.resources.configuration.smallestScreenWidthDp
        ).let { auto ->
            val chosen = if (own) prefs.appLandscape(pkg) else null
            if (chosen == null || chosen == auto.isLandscape) auto
            else DisplaySpec.forScreen(screen.x, screen.y, dpi, chosen)
        }
    }

    /**
     * "Resolution in the bubble" - the app's own choice from its menu, else
     * Settings ([Prefs.bubbleScaleFor]). Decided when the app is added. Only for apps
     * Android 17 will not relaunch on a density change after a display move: category
     * GAME (the only category its display compat mode covers), or an app whose EVERY
     * activity handles density itself (the launcher alone was not enough - the
     * activity after a splash screen often does not).
     */
    @Suppress("DEPRECATION")
    private fun scaledForBubble(pkg: String, full: DisplaySpec): DisplaySpec {
        val percent = prefs.bubbleScaleFor(pkg)
        if (percent >= 100) return full
        val eligible = try {
            val pm = ctx.packageManager
            val ai = pm.getApplicationInfo(pkg, 0)
            ai.category == ApplicationInfo.CATEGORY_GAME || run {
                val activities = pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES).activities
                !activities.isNullOrEmpty() && activities.all { (it.configChanges and ActivityInfo.CONFIG_DENSITY) != 0 }
            }
        } catch (_: Exception) {
            false
        }
        if (!eligible) {
            log("resolution in the bubble $percent %: $pkg keeps 100 % (not a game - it would restart when going full screen)")
            return full
        }
        val s = DisplayScale.scaled(full, percent)
        if (s == null) {
            log("resolution in the bubble $percent %: no density keeps $pkg's size in dp on ${full.width}x${full.height} @${full.densityDpi} - keeps 100 %")
            return full
        }
        log("resolution in the bubble $percent % for $pkg: ${full.width}x${full.height} @${full.densityDpi} -> ${s.width}x${s.height} @${s.densityDpi}")
        return s
    }

    private fun confirmClose(key: String) {
        val s = registry.get(key) ?: return
        try {
            val dialog = MaterialAlertDialogBuilder(ctx)
                .setTitle(ctx.getString(R.string.bubble_close_confirm_title, s.label))
                .setMessage(R.string.bubble_close_confirm_message)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.bubble_close) { _, _ -> closeApp(key) }
                .create()
            showOverlayDialog(dialog)
        } catch (e: Exception) {
            fail("Could not ask before closing: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /**
     * Stops [pkg]'s app and releases its display without binder calls on the main
     * thread. Same order as MediaCore.stopVirtualDisplay: the display id is detached
     * at once (here, on main, so a quick re-add gets a new display), the app's tasks
     * are cleared, and the display is released 250 ms later. [addApp] waits for the
     * task clearing of an app that is still in [pendingExit].
     */
    private fun stopAppAndDisplay(pkg: String) {
        val c = core ?: return
        val id = c.virtualDisplayIds.remove(pkg)
        val owner = ExtendService.svc
        pendingExit += pkg
        val queued = runIo {
            val r = try {
                owner?.takeIf { it === ExtendService.svc }?.exitTasks(pkg)
            } catch (e: Exception) {
                "Error: ${e.javaClass.simpleName}: ${e.message}"
            }
            main.post {
                pendingExit.remove(pkg)
                logging.i("exitTasks $pkg: $r", "Session")
                if (id != null && owner != null) main.postDelayed({ runIo { releaseStoppedDisplay(owner, id) } }, STOP_RELEASE_DELAY_MS)
            }
        }
        if (!queued) {
            // io is shutting down: the service's teardown releases every display.
            pendingExit.remove(pkg)
            log("stop $pkg not queued (the bubble is stopping)")
        }
    }

    private fun releaseStoppedDisplay(owner: IRootService, id: Int) {
        try {
            owner.destroyVirtualDisplay(id)
        } catch (e: Exception) {
            main.post { log("releasing display $id failed: ${e.javaClass.simpleName}: ${e.message}") }
        }
    }

    private fun closeApp(key: String) {
        if (awakeManager.isRehoming(key)) {
            log("close ignored for $key while anti-sleep display move is in progress")
            return
        }
        val s = registry.get(key) ?: return
        log("closing $key")
        dropSession(s, destroyDisplay = true, stopApp = true)
    }

    /**
     * Removes [s] from the bubble. [destroyDisplay] releases its display
     * ([stopApp] first clears the app's task); then the panel moves on to the
     * next app, or the bubble collapses when it is empty.
     */
    private fun dropSession(s: BubbleSession, destroyDisplay: Boolean, stopApp: Boolean = false) {
        val wasShown = shownKey == s.pkg
        if (shownKey == s.pkg) {
            touchInjector.endGesture("the app was closed")
            // Park first, so the app's closing (its task removed, the display's
            // launcher showing) is drawn into the keep-alive reader, not into the
            // panel while it fades out or switches to the next app.
            if (destroyDisplay) park(s.pkg, hidden = false)
        }
        removeFpsLimit(s.pkg)
        registry.remove(s.pkg)
        displayMonitor.forgetStall(s.pkg)
        awakeManager.forgetRecovery(s.pkg)
        if (shownKey == s.pkg) {
            shownKey = null
            panelSurface = null
        }
        if (wasShown) detachOrientationWatch(restore = false, why = "the app was closed")
        if (destroyDisplay) {
            try {
                if (stopApp) stopAppAndDisplay(s.pkg) else core?.fullScreen(s.pkg)
            } catch (e: Exception) {
                log("releasing ${s.pkg} failed: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        stopping += s
        main.postDelayed({ stopKeepAlive(s) }, 1200)
        updateCount()
        // 1.7.0: the shown app left without park() (no display release): drop its
        // 60 Hz/Steady and the playing limits; showing the next app sets them again.
        if (wasShown && !destroyDisplay) main.post {
            refreshPlayingLimits()
            refreshPanelPower()
        }
        if (expanded.isShowing) {
            // Lab 2: the shown app was closed and others stay: its card (still
            // its last picture, the app is parked) fades out first, then the
            // next app fades in. The last app still collapses into the bubble.
            if (wasShown && registry.mostRecent() != null && closeToNext(s.pkg)) {
                log("${s.pkg} closed: its card fades out before the next app shows")
                return
            }
            expanded.setRow(registry.ordered())
            refreshOwnChoices()
            val next = registry.mostRecent()
            if (next == null) collapse() else select(next.pkg, checkAlive = false)
        }
    }

    /**
     * 1.6.6: [key] left the open panel for the background (dragged to the bottom, or Hide).
     * As before the panel closes, unless Settings asks for the next app: then the app the
     * panel showed fades out like a closed one and the next fades in (an app dragged from
     * the bar while another was shown just leaves the row).
     */
    private fun afterBackgroundMove(key: String, wasShown: Boolean, rowDrop: Boolean) {
        val next = registry.mostRecent()
        val showNext = prefs.dragAwayShowsNext
        if ((!rowDrop && !showNext) || next == null || expanded.isHiding) {
            collapse()
            return
        }
        if (rowDrop && wasShown && !showNext) {
            expanded.setRow(registry.ordered(), animate = true)
            refreshOwnChoices()
            toBar()
            return
        }
        if (!wasShown) {
            expanded.setRow(registry.ordered(), animate = true)
            refreshOwnChoices()
            expanded.restoreAfterRowDrop()
            if (expanded.inBar) armBarHide()
            log("$key went to the background - the panel stays")
            // 1.6.7: an open picker still said "the bubble is full" (or listed the app as
            // in the bubble), and + did nothing while it was open: show it again.
            if (pickerOpen) {
                pickerOpen = false
                openPicker()
            }
            return
        }
        log("$key went to the background - ${next.pkg} takes the panel")
        // 1.6.7: the reveal after the close-out (revealCard -> settled) brings back the card
        // AND the bar the drag faded out. A separate bar fade here showed the bar under a
        // still invisible card for about 300 ms.
        if (closeToNext(key)) return
        expanded.setRow(registry.ordered())
        refreshOwnChoices()
        select(next.pkg, checkAlive = false)
        expanded.restoreAfterRowDrop()
    }

    private val closingFps = ClosingFpsGate()

    private fun closeToNext(key: String): Boolean {
        val token = closingFps.start()
        val started = expanded.closeOut(key, onCancel = {
            if (closingFps.finish(token)) main.post { refreshPlayingLimits() }
        }) {
            if (closingFps.finish(token)) {
                afterCloseOut(key)
                refreshPlayingLimits()
            }
        }
        if (!started) closingFps.finish(token)
        return started
    }

    /** Lab 2: the closed app's card is gone; the row closes up and the next app fades in. */
    private fun afterCloseOut(closed: String) {
        if (!expanded.isShowing || expanded.isHiding) return
        val next = registry.mostRecent()
        expanded.setRow(registry.ordered(), animate = next != null)
        refreshOwnChoices()
        if (next == null) {
            collapse()
            return
        }
        select(next.pkg, checkAlive = false)
        expanded.revealCard()
        log("$closed gone from the panel: ${next.pkg} fades in")
    }

    /** An app that quit itself leaves the launcher (home) on its display. */
    private fun verifyAlive(s: BubbleSession) {
        val id = core?.virtualDisplayIds?.get(s.pkg) ?: return
        whenAppLeftDisplay(s, id) {
            // Since Android 12, Back on a root activity only moves the task to the
            // back - the app is usually still running. Bring it to the front of its
            // display again (a real quit cold-starts it); only a failed launch
            // removes it from the bubble.
            relaunchOnDisplay(s, id)
        }
    }

    /**
     * Diagnosis for something drawn over an app in the panel (a blurred area,
     * buttons that don't react): logs every window on its display with type,
     * frame and visibility.
     */
    private fun logWindowsOn(key: String, id: Int) {
        // 1.6.5: it printed the same ~30 times in one log, and each dump costs Android
        // 30-100 ms. 1.6.7: once per display (a moon switch or a fresh display is new
        // evidence - the line shows Shell pulling a game off its new display), and at
        // most 3 displays per app per bubble start.
        if (!windowsLogged.add("$key#$id")) return
        val n = (windowsLogCount[key] ?: 0) + 1
        windowsLogCount[key] = n
        if (n > 3) return
        runShell {
            val r = try {
                ExtendService.svc?.describeDisplayWindows(id)
            } catch (e: Exception) {
                "Error: ${e.javaClass.simpleName}: ${e.message}"
            }
            main.post { log("windows on display $id ($key): $r") }
        }
    }

    private fun shellOrNull(cmd: String): String? = try {
        ExtendService.svc?.executeCommand(cmd)
    } catch (_: Exception) {
        null
    }

    /** Runs [then] on the main thread when [s] is no longer on top of display [id] (launcher shown instead). */
    private fun whenAppLeftDisplay(s: BubbleSession, id: Int, then: () -> Unit) {
        val homes = homePackages
        runIo {
            if (core?.virtualDisplayIds?.get(s.pkg) != id) return@runIo
            val top = try {
                ExtendService.svc?.getTopAppOnDisplay(id)
            } catch (_: Exception) {
                null
            }
            main.post {
                if (registry.get(s.pkg) !== s || core?.virtualDisplayIds?.get(s.pkg) != id) return@post
                when {
                    top == s.pkg -> {}
                    // Lab 7b: nothing resumed - the display sleeps (see the
                    // "display N ... drew nothing" line) or the app is still starting.
                    top == null -> log("${s.pkg} check on display $id: nothing is resumed there")
                    top in homes || top == ctx.packageName -> {
                        log("${s.pkg} left display $id (it now shows $top)")
                        then()
                    }
                    // Another app on top (a sign-in, an ad, a browser the game
                    // opened): left as it is, but said.
                    else -> log("${s.pkg} check on display $id: $top is on top - left as it is")
                }
            }
        }
    }

    private fun relaunchOnDisplay(s: BubbleSession, id: Int) {
        runIo {
            if (core?.virtualDisplayIds?.get(s.pkg) != id) return@runIo
            val r = try {
                ExtendService.svc?.launchAppOnDisplay(s.pkg, id)
            } catch (e: Exception) {
                "Error: ${e.javaClass.simpleName}: ${e.message}"
            }
            main.post {
                if (registry.get(s.pkg) !== s || core?.virtualDisplayIds?.get(s.pkg) != id) return@post
                // launchAppOnDisplay returns "Launched on display N" on success
                // and a stack trace (not "Error: ...") on failure.
                if (r == null || !r.startsWith("Launched")) {
                    log("relaunching ${s.pkg} on display $id failed: $r - removing it")
                    toast(ctx.getString(R.string.bubble_reopen_failed, s.label, ExtendService.shortError(r)))
                    dropSession(s, destroyDisplay = true)
                } else {
                    log("${s.pkg} brought back to the front of display $id")
                }
            }
        }
    }

    /**
     * Fills the picker: from the cached list at once when there is one, then
     * re-reads the installed apps in the background and updates the picker only
     * if apps were installed or removed meanwhile.
     */
    private fun loadApps() {
        val gen = ++appsGeneration
        val cached = appCache
        if (cached != null) showApps(gen, cached)
        refreshApps { fresh ->
            if (cached == null || fresh.map { it.packageName } != cached.map { it.packageName }) showApps(gen, fresh)
        }
    }

    private fun showApps(gen: Int, apps: List<AppItem>) {
        if (gen != appsGeneration || !pickerOpen) return
        val inBubble = registry.ordered().map { it.pkg }.toSet()
        expanded.picker.setApps(apps.filter { it.packageName !in inBubble })
        updatePickerCurrentApp()
    }

    /** Reads the launchable apps (with icons) on [appsIo] into [appCache]; [then] runs on the main thread. */
    private fun refreshApps(then: ((List<AppItem>) -> Unit)?) {
        val pm = ctx.packageManager
        val own = ctx.packageName
        try {
            appsIo.execute {
                val t0 = SystemClock.elapsedRealtime()
                val apps = try {
                    PackageManagerHelper.getLaunchableApps(pm)
                        .filter { it.packageName != own }
                        .distinctBy { it.packageName }
                        .sortedBy { it.appName.lowercase() }
                } catch (e: Exception) {
                    main.post { log("loading apps failed: ${e.javaClass.simpleName}: ${e.message}") }
                    null
                }
                val ms = SystemClock.elapsedRealtime() - t0
                main.post {
                    if (apps != null) {
                        if (appCache == null) log("app list loaded: ${apps.size} apps in $ms ms")
                        appCache = apps
                    }
                    then?.invoke(apps ?: appCache ?: emptyList())
                }
            }
        } catch (_: Exception) {
            // Executor already shut down (service stopping).
        }
    }

    // ---- collapsed bubble callbacks -----------------------------------------

    // ---- Lab 8: the handle -----------------------------------------------------

    override fun onHandleOpen() {
        // The handle shows again while the bar is still sliding into it (and
        // stays a moment under a bar that is opening): not a new open.
        if (expanded.isShowing) return
        if (registry.isEmpty) {
            openPicker()
            return
        }
        expand()
    }

    override fun onHandleMoved(centreFraction: Float, landscape: Boolean) {
        if (landscape) prefs.sidebarCentreLand = centreFraction else prefs.sidebarCentre = centreFraction
        log(String.format(Locale.ROOT, "handle moved to %.0f %% of the screen height (%s)", centreFraction * 100, if (landscape) "landscape" else "portrait"))
    }

    // ---- expanded window callbacks ------------------------------------------

    /** A tap outside the panel follows the saved look; outside the bar alone always closes. */
    override fun onOutsideTap() {
        when (LookRules.outsideTap(expanded.inBar, look.outside)) {
            OutsideTapAction.COLLAPSE -> collapse()
            OutsideTapAction.TO_BAR -> toBar()
        }
    }

    override fun onRowTap(key: String) {
        main.removeCallbacks(barHide)
        when {
            // From the bar alone: the panel opens out of the app's ring.
            expanded.inBar -> select(key, checkAlive = true)
            key == shownKey && !pickerOpen -> toBar()
            else -> select(key, checkAlive = true)
        }
    }

    override fun onSettingsTap() {
        log("settings opened from the bar")
        collapse()
        try {
            ctx.startActivity(
                Intent(ctx, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_DESTINATION, R.id.nav_settings)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            )
        } catch (e: Exception) {
            fail(ctx.getString(R.string.bubble_settings_failed, e.javaClass.simpleName))
        }
    }

    override fun onInteraction() {
        if (expanded.inBar) armBarHide()
    }

    /**
     * Lab 8: the anti-sleep switch of the shown app. The switch lights up at
     * once; the app then moves to a new display with (or without) the lock
     * flag, which only exists at creation. No message: the light is the answer,
     * and it goes back if the move fails.
     */
    override fun onAwakeTap() {
        val key = shownKey ?: return
        val s = registry.get(key) ?: return
        awakeManager.toggleAwake(s)
    }

    override fun onPlusTap() {
        if (!pickerOpen) openPicker()
    }

    override fun onRowDropped(key: String) {
        if (awakeManager.isRehoming(key)) {
            log("full-screen drop ignored for $key while anti-sleep display move is in progress")
            return
        }
        fullScreenHandoff.sendToFullScreen(key, rowDrop = true)
    }

    override fun onBackKey(action: Int) {
        // Lab: nothing to go back to while the panel hands over to full screen.
        if (fullScreenHandoff.isBusy) return
        // Lab 8: Back with the bar alone closes it.
        if (expanded.inBar) {
            if (action == KeyEvent.ACTION_UP) collapse()
            return
        }
        if (pickerOpen) {
            if (action == KeyEvent.ACTION_UP) {
                val s = registry.mostRecent()
                if (s != null) select(s.pkg, checkAlive = false) else collapse()
            }
            return
        }
        val key = shownKey ?: return
        val id = core?.virtualDisplayIds?.get(key) ?: return
        touchInjector.runInput {
            try {
                ExtendService.svc?.dispatchKey(KeyEvent.KEYCODE_BACK, action, id, 0)
            } catch (e: Exception) {
                main.post { log("back to $key failed: ${e.javaClass.simpleName}: ${e.message}") }
            }
        }
        if (action == KeyEvent.ACTION_UP) {
            // Native bubbles collapse when Back leaves the app's root. Here that
            // shows as the launcher on the app's display: collapse, and put the
            // app back in front so the next open shows it again.
            val s = registry.get(key) ?: return
            main.postDelayed({
                if (shownKey != key || core?.virtualDisplayIds?.get(key) != id) return@postDelayed
                whenAppLeftDisplay(s, id) {
                    if (core?.virtualDisplayIds?.get(key) != id) return@whenAppLeftDisplay
                    log("Back left $key's root - collapsing like a native bubble")
                    relaunchOnDisplay(s, id)
                    if (shownKey == key) collapse()
                }
            }, 700)
        }
    }

    override fun onFullScreenTap() {
        val key = shownKey ?: return
        if (awakeManager.isRehoming(key)) {
            log("full screen ignored for $key while anti-sleep display move is in progress")
            return
        }
        fullScreenHandoff.sendToFullScreen(key, foreground = true)
    }

    override fun onBackgroundTap() {
        val key = shownKey ?: return
        if (awakeManager.isRehoming(key)) {
            log("background move ignored for $key while anti-sleep display move is in progress")
            return
        }
        fullScreenHandoff.sendToFullScreen(key)
    }

    // ---- 1.6.7: an app's own menu (the dock's App button, or a long press in the sidebar) ----

    private fun appMenuState(pkg: String, withSize: Boolean, nowMs: Long): AppMenuState? {
        val s = registry.get(pkg) ?: return null
        val game = isGameApp(pkg)
        return AppMenuState(
            pkg = pkg,
            label = s.label,
            icon = s.icon,
            panelSize = if (withSize) prefs.appPanelSize(pkg) else null,
            global = FpsPolicy.Kind.entries.associateWith { prefs.fpsRow(it) },
            own = FpsPolicy.Kind.entries.associateWith { prefs.appFps(it, pkg) },
            showScale = game != false,
            globalScale = prefs.bubbleScalePercent,
            ownScale = prefs.appScale(pkg),
            toggles = buildMap {
                // 60 Hz and Steady act only while a game is shown, so only games get them.
                if (game == true) {
                    put(AppToggle.SIXTY, ToggleChoice(prefs.sixtyWhilePlaying, prefs.appToggle(AppToggle.SIXTY, pkg), PanelPower.canCapRefreshRate))
                    put(AppToggle.STEADY, ToggleChoice(prefs.steadyWhilePlaying, prefs.appToggle(AppToggle.STEADY, pkg), steadySupported))
                }
                put(AppToggle.MUTE, ToggleChoice(prefs.muteHidden, prefs.appToggle(AppToggle.MUTE, pkg)))
            },
            landscape = s.spec.isLandscape,
            ownOrientation = prefs.appLandscape(pkg) != null,
            lockedLandscape = orientationPolicy.lockedLandscape(pkg, nowMs)
        )
    }

    /** The apps with own choices get a dot on their ring (and the App button for the shown one). */
    private fun refreshOwnChoices() {
        expanded.setOwnChoices(registry.ordered().filter { prefs.hasOwnChoices(it.pkg) }.mapTo(HashSet()) { it.pkg })
    }

    override fun onAppMenuTap() {
        val key = shownKey ?: return
        orientationPolicy.cancelTryAnyway()
        if (expanded.hideAppMenu()) {
            cancelAppMenuLockExpiry()
            return
        }
        val now = SystemClock.uptimeMillis()
        val state = appMenuState(key, withSize = true, nowMs = now) ?: return
        expanded.showAppMenu(state, anchorKey = null)
        scheduleAppMenuLockExpiry(key, now)
    }

    override fun onRowLongPress(key: String) {
        orientationPolicy.cancelTryAnyway()
        val now = SystemClock.uptimeMillis()
        val state = appMenuState(key, withSize = false, nowMs = now) ?: return
        expanded.showAppMenu(state, anchorKey = key)
        scheduleAppMenuLockExpiry(key, now)
    }

    override fun onAppMenuPick(pkg: String, kind: FpsPolicy.Kind, value: Int?) {
        prefs.setAppFps(kind, pkg, value)
        onAppFpsChanged(pkg)
        afterAppMenuChange(pkg)
    }

    override fun onAppMenuPanelSize(pkg: String, size: PanelSize) {
        prefs.setAppPanelSize(pkg, size)
        if (pkg == shownKey) expanded.setPanelSize(size)
        log("panel size for $pkg -> ${size.key}")
        afterAppMenuChange(pkg)
    }

    override fun onAppMenuScale(pkg: String, value: Int?) {
        prefs.setAppScale(pkg, value)
        log("own resolution for $pkg: ${value?.let { "$it %" } ?: "settings (${prefs.bubbleScalePercent} %)"}, from the next time it is added")
        afterAppMenuChange(pkg)
    }

    override fun onAppMenuReset(pkg: String) {
        invalidateManualOrientationCheck()
        if (orientationPolicy.clearLockEvidence(pkg)) log("orientation lock evidence cleared: reset in the app menu")
        prefs.clearAppFps(pkg)
        prefs.setAppScale(pkg, null)
        AppToggle.entries.forEach { prefs.setAppToggle(it, pkg, null) }
        val ownOrientation = prefs.appLandscape(pkg) != null
        if (ownOrientation) {
            detachOrientationWatch(restore = false, why = "orientation reset in the app menu", onlyPkg = pkg)
        }
        prefs.setAppLandscape(pkg, null)
        onAppFpsChanged(pkg)
        applySound(pkg, shown = pkg == shownInPanel())
        refreshPanelPower()
        // Back to what its manifest asks for (non-games only; games keep their
        // last actual runtime orientation and are never restored to a baseline).
        if (ownOrientation && isGameApp(pkg) != true) rotate(pkg, manifestLandscape(pkg))
        if (pkg == shownKey) startOrientationWatch(pkg)
        afterAppMenuChange(pkg)
    }

    override fun onAppMenuToggle(pkg: String, toggle: AppToggle, value: Boolean?) {
        prefs.setAppToggle(toggle, pkg, value)
        log("own choice for $pkg: ${toggle.name.lowercase(Locale.ROOT)} ${value?.let { if (it) "on" else "off" } ?: "follows settings"}")
        when (toggle) {
            AppToggle.MUTE -> applySound(pkg, shown = pkg == shownInPanel())
            AppToggle.SIXTY, AppToggle.STEADY -> refreshPanelPower()
        }
        afterAppMenuChange(pkg)
    }

    override fun onAppMenuOrientation(pkg: String, landscape: Boolean) {
        // Beta9 live-evidence preflight: revalidate the current screen for every manual tap.
        // A tap on the locked shape must not disable automatic follow and disarms any offer.
        val now = SystemClock.uptimeMillis()
        if (orientationPolicy.lockedLandscape(pkg, now) == landscape) {
            orientationPolicy.cancelTryAnyway(pkg)
            return
        }
        when (val preflight = orientationPolicy.preflightManual(pkg, landscape, now)) {
            is ManualOrientationDecision.Locked -> {
                val label = registry.get(pkg)?.label ?: pkg
                val locked = ctx.getString(if (preflight.landscape) R.string.app_menu_landscape else R.string.app_menu_portrait)
                val wanted = ctx.getString(if (landscape) R.string.app_menu_landscape else R.string.app_menu_portrait)
                log("manual orientation for $pkg to ${if (landscape) "landscape" else "portrait"} kept at ${preflight.landscape}: current screen evidence locks it; tap again to try anyway")
                toast(ctx.getString(R.string.bubble_orientation_try_anyway, label, locked, wanted))
                return
            }
            is ManualOrientationDecision.Bypass -> {
                log("manual orientation for $pkg to ${if (landscape) "landscape" else "portrait"}: trying anyway after the screen held ${preflight.landscape}; using normal bounded confirmation")
            }
            ManualOrientationDecision.Proceed -> {}
        }
        // Scope any later rejected-attempt evidence to this exact screen before
        // the watch is detached for the manual attempt.
        val id = core?.virtualDisplayIds?.get(pkg)
        val watch = orientationPolicy.watch()?.takeIf { it.pkg == pkg && it.displayId == id }
        val screenSession = registry.get(pkg)?.sessionId ?: 0L
        val screenActivity = watch?.lastActivity
        // Any manual attempt is newer evidence than a prior lock.
        orientationPolicy.clearLockEvidence(pkg)
        // A manual choice cancels an older pending confirmation and detaches
        // only the watch belonging to this app, never another app's watch.
        invalidateManualOrientationCheck()
        // 1.7.0: remembered only when the display turned (or already had that shape).
        if (rotate(pkg, landscape)) {
            // Listener events are posted to main; keep the existing watch if resize fails.
            detachOrientationWatch(restore = false, why = "manual orientation chosen for $pkg", onlyPkg = pkg)
            prefs.setAppLandscape(pkg, landscape)
            // Games keep being watched even with a manual preference: genuine
            // runtime orientation requests still win. Non-games wait for the
            // bounded window-shape confirmation before automatic resumes.
            if (isGameApp(pkg) == true && pkg == shownKey) startOrientationWatch(pkg)
            scheduleManualOrientationCheck(pkg, landscape, screenSession, screenActivity)
        } else registry.get(pkg)?.let { toast("${it.label} could not be turned now") }
        afterAppMenuChange(pkg)
    }


    // ---- Beta3: task orientation requests ------------------------------------

    /**
     * Starts observing orientation requests of [pkg] while it is the shown app.
     * Shown non-games with a manual preference stay on the manual engine; shown
     * games are always watched because explicit runtime orientation requests win
     * over a manual preference and never restore a manifest baseline. Only the
     * main thread calls this.
     */
    private fun startOrientationWatch(pkg: String) {
        if (isShutDown || !running) return
        if (pkg != shownKey || !expanded.isShowing || expanded.isHiding || pickerOpen || fullScreenHandoff.isBusy) return
        val existing = orientationPolicy.watch()
        val game = isGameApp(pkg)
        if (game == null) {
            if (existing?.pkg == pkg) detachOrientationWatch(restore = false, why = "unknown app type", onlyPkg = pkg)
            log("auto orientation: $pkg kind unknown - not watched")
            return
        }
        val manual = prefs.appLandscape(pkg)
        if (!game && manual != null) {
            if (existing?.pkg == pkg) {
                detachOrientationWatch(restore = false, why = "manual orientation wins", onlyPkg = pkg)
            }
            log("auto orientation: $pkg has its own orientation choice - manual preference wins")
            return
        }
        val displayId = core?.virtualDisplayIds?.get(pkg) ?: return
        if (existing != null && existing.pkg == pkg && existing.displayId == displayId && existing.isGame == game) return
        if (existing != null && existing.pkg == pkg && existing.isGame == game) {
            // Anti-sleep moved the display: keep the temporary state and watchdog on the new id.
            unregisterOrientationListener(existing)
            val rebound = orientationPolicy.rebindDisplay(existing.generation, displayId) ?: return
            if (registerOrientationListener(rebound)) {
                log("auto orientation: $pkg followed to display $displayId")
            } else {
                orientationPolicy.end(rebound.generation, restore = false)
            }
            return
        }
        if (existing != null && existing.pkg == pkg) {
            detachOrientationWatch(restore = false, why = "app kind changed", onlyPkg = pkg)
        }
        if (existing != null) detachOrientationWatch(restore = true, why = "another app is shown")
        val s = registry.get(pkg) ?: return
        val start = orientationPolicy.begin(
            pkg = pkg,
            displayId = displayId,
            game = game,
            manualLandscape = manual,
            baselineLandscape = manifestLandscape(pkg),
            currentLandscape = s.spec.isLandscape,
            sessionId = s.sessionId
        )
        when (start) {
            is WatchStart.Started -> {
                if (registerOrientationListener(start.watch)) {
                    if (start.watch.isGame) {
                        log("auto orientation: watching runtime orientation for game $pkg on display $displayId")
                    } else {
                        log("auto orientation: watching task orientation for $pkg on display $displayId")
                    }
                } else {
                    orientationPolicy.end(start.watch.generation, restore = false)
                }
            }
            is WatchStart.Skipped -> log("auto orientation: $pkg not watched (${start.reason.name.lowercase(Locale.ROOT)})")
        }
    }

    /** Registers the backend watch; false keeps the existing orientation engine. */
    private fun registerOrientationListener(watch: OrientationWatch): Boolean {
        val listener = object : IOrientationListener.Stub() {
            override fun onOrientation(displayId: Int, orientation: Int) {
                main.post { onTaskOrientation(watch.generation, watch.pkg, displayId, orientation) }
            }

            override fun onTopActivity(displayId: Int, packageName: String, activityName: String) {
                main.post {
                    onTaskTopActivity(watch.generation, watch.pkg, displayId, packageName, activityName)
                }
            }
        }
        val svc = ExtendService.svc
        val accepted = try {
            svc != null && svc.watchOrientation(watch.displayId, listener)
        } catch (e: Exception) {
            log("orientation watch for ${watch.pkg} failed: ${e.javaClass.simpleName}: ${e.message}")
            false
        }
        if (!accepted) {
            val why = if (svc == null) "not connected to Shizuku" else "the service refused"
            log("orientation watch unavailable for ${watch.pkg} on display ${watch.displayId} ($why) - fallback to the existing orientation engine")
            return false
        }
        orientationListener = listener
        orientationListenerDisplayId = watch.displayId
        return true
    }

    private fun unregisterOrientationListener(@Suppress("UNUSED_PARAMETER") watch: OrientationWatch? = null) {
        val id = orientationListenerDisplayId
        val listener = orientationListener
        orientationListener = null
        orientationListenerDisplayId = null
        if (id == null || listener == null) return
        try {
            val removed = ExtendService.svc?.watchOrientation(id, null)
            if (removed == false) log("orientation watch for display $id was not removed by the service")
        } catch (e: Exception) {
            log("orientation watch for display $id could not be removed: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /**
     * Stops watching the current app. [restore] true (panel closed or switched)
     * puts an automatic temporary shape back to its manifest baseline; false is
     * used for close/shutdown and manual choices.
     */
    private fun detachOrientationWatch(restore: Boolean, why: String, onlyPkg: String? = null) {
        val active = orientationPolicy.watch()
        if (onlyPkg != null && active?.pkg != onlyPkg) return
        invalidateManualOrientationCheck()
        if (active == null) {
            if (orientationListener != null) unregisterOrientationListener()
            return
        }
        unregisterOrientationListener(active)
        when (val end = orientationPolicy.end(active.generation, restore)) {
            is WatchEnd.Restore -> {
                log("auto orientation: ${end.pkg} left the panel ($why) - restoring ${if (end.landscape) "landscape" else "portrait"}")
                restoreTemporaryOrientation(end)
            }
            is WatchEnd.Stopped -> {
                val detail = when (end.reason) {
                    OrientationSkip.RESTORE_DISABLED -> "restore not needed"
                    OrientationSkip.NO_TEMPORARY_CHANGE -> "no temporary change"
                    OrientationSkip.GAME_KEEPS_SHAPE -> "game keeps its runtime shape"
                    else -> end.reason.name.lowercase(Locale.ROOT)
                }
                log("auto orientation: stopped watching ${end.pkg} ($why; $detail)")
            }
            WatchEnd.None -> {}
        }
    }

    /** Puts a temporary automatic turn back to the manifest shape. Never writes Prefs. */
    private fun restoreTemporaryOrientation(end: WatchEnd.Restore) {
        if (isShutDown) return
        if (isGameApp(end.pkg) == true) {
            log("auto orientation: ${end.pkg} is a game - runtime shape kept, no baseline restore")
            return
        }
        if (prefs.appLandscape(end.pkg) != null) {
            log("auto orientation: ${end.pkg} now has a manual choice - temporary shape not restored")
            return
        }
        if (registry.get(end.pkg) == null) return
        val svc = ExtendService.svc
        val displayId = core?.virtualDisplayIds?.get(end.pkg)
        if (svc == null || displayId == null) {
            log("auto orientation: ${end.pkg} temporary shape not restored - its display is gone")
            return
        }
        if (awakeManager.isRehoming(end.pkg) || fullScreenHandoff.isBusy) {
            log("auto orientation: ${end.pkg} temporary shape not restored - the app is moving")
            return
        }
        val restored = rotate(end.pkg, end.landscape, auto = true)
        if (restored) {
            log("auto orientation: ${end.pkg} display $displayId restored to ${if (end.landscape) "landscape" else "portrait"}")
        } else {
            log("auto orientation: ${end.pkg} temporary shape could not be restored")
        }
    }

    /** Binder callback posted to main: validate the watch, then turn through the existing rotate engine. */
    private fun onTaskOrientation(generation: Long, pkg: String, displayId: Int, orientation: Int) {
        if (isShutDown) return
        val watch = orientationPolicy.watch()
        if (watch == null) {
            log("orientation request for $pkg display $displayId ignored: no watch is active")
            return
        }
        if (watch.generation != generation || watch.displayId != displayId || watch.pkg != pkg) {
            log("stale orientation request for $pkg display $displayId ignored (watching ${watch.pkg} display ${watch.displayId})")
            return
        }
        if (watch.pkg != shownKey || !expanded.isShowing || expanded.isHiding || pickerOpen) {
            log("orientation request for ${watch.pkg} ignored: it is no longer shown")
            detachOrientationWatch(restore = true, why = "the app is no longer shown")
            return
        }
        if (!watch.isGame && prefs.appLandscape(watch.pkg) != null) {
            log("orientation request for ${watch.pkg} ignored: manual orientation wins")
            detachOrientationWatch(restore = false, why = "manual orientation wins", onlyPkg = watch.pkg)
            return
        }
        if (awakeManager.isRehoming(watch.pkg) || fullScreenHandoff.isBusy) {
            log("orientation request for ${watch.pkg} ignored: the app is moving")
            return
        }
        val lockedBefore = orientationPolicy.lockedLandscape(watch.pkg, SystemClock.uptimeMillis())
        val step = orientationPolicy.onOrientation(generation, displayId, orientation, SystemClock.uptimeMillis())
        when (step) {
            is OrientationStep.Ignored -> log(
                "orientation request for ${watch.pkg} (display $displayId, orientation $orientation) ignored: ${step.reason.name.lowercase(Locale.ROOT)}"
            )
            is OrientationStep.Turn -> {
                val ok = try {
                    rotate(step.watch.pkg, step.landscape, auto = true)
                } catch (e: Exception) {
                    log("auto orientation for ${step.watch.pkg} failed: ${e.javaClass.simpleName}: ${e.message}")
                    false
                }
                orientationPolicy.onTurnResult(generation, ok, SystemClock.uptimeMillis())
                if (ok) {
                    log("auto orientation: ${step.watch.pkg} requested ${if (step.landscape) "landscape" else "portrait"} (display $displayId, orientation $orientation)")
                } else {
                    log("auto orientation: ${step.watch.pkg} request could not be applied (display $displayId, orientation $orientation)")
                }
            }
        }
        if (lockedBefore != orientationPolicy.lockedLandscape(watch.pkg, SystemClock.uptimeMillis())) refreshOpenAppMenu(watch.pkg)
    }

    /**
     * Beta4: event-driven top activity change on the watched display. On Pixel
     * (e.g. Netflix) Back from a landscape video activity to a portrait home
     * activity sends no orientation request; the stack change + top activity
     * identifies the return. Same validation and filters as [onTaskOrientation]:
     * games and manual preferences are never touched.
     */
    private fun onTaskTopActivity(
        generation: Long,
        pkg: String,
        displayId: Int,
        topPackage: String,
        topActivity: String
    ) {
        if (isShutDown) return
        val watch = orientationPolicy.watch() ?: return
        if (watch.generation != generation || watch.displayId != displayId || watch.pkg != pkg) return
        if (topPackage != watch.pkg || topActivity.isEmpty()) return
        if (watch.pkg != shownKey || !expanded.isShowing || expanded.isHiding || pickerOpen) {
            log("top activity for ${watch.pkg} ignored: it is no longer shown")
            detachOrientationWatch(restore = true, why = "the app is no longer shown")
            return
        }
        if (!watch.isGame && prefs.appLandscape(watch.pkg) != null) {
            log("top activity for ${watch.pkg} ignored: manual orientation wins")
            detachOrientationWatch(restore = false, why = "manual orientation wins", onlyPkg = watch.pkg)
            return
        }
        if (awakeManager.isRehoming(watch.pkg) || fullScreenHandoff.isBusy) {
            log("top activity for ${watch.pkg} ignored: the app is moving")
            return
        }
        val declared = declaredOrientation(watch.pkg, topActivity)
        val step = orientationPolicy.onTopActivity(
            generation, displayId, topPackage, topActivity, declared
        )
        when (step) {
            is OrientationStep.Ignored -> {
                if (step.reason != OrientationSkip.SAME_ACTIVITY) {
                    log(
                        "top activity ${topActivity.substringAfterLast('.')} for ${watch.pkg} " +
                            "(display $displayId, orientation $declared) ignored: ${step.reason.name.lowercase(Locale.ROOT)}"
                    )
                }
            }
            is OrientationStep.Turn -> {
                val ok = try {
                    rotate(step.watch.pkg, step.landscape, auto = true)
                } catch (e: Exception) {
                    log("auto orientation for ${step.watch.pkg} failed: ${e.javaClass.simpleName}: ${e.message}")
                    false
                }
                orientationPolicy.onTurnResult(generation, ok, SystemClock.uptimeMillis())
                if (ok) {
                    log(
                        "auto orientation: ${step.watch.pkg} top activity ${topActivity.substringAfterLast('.')} " +
                            "turned display $displayId to ${if (step.landscape) "landscape" else "portrait"}"
                    )
                } else {
                    log(
                        "auto orientation: ${step.watch.pkg} top activity could not be applied " +
                            "(display $displayId, orientation $declared)"
                    )
                }
            }
        }
        val changed = when (step) {
            is OrientationStep.Turn -> true
            is OrientationStep.Ignored ->
                step.reason != OrientationSkip.SAME_ACTIVITY && step.reason != OrientationSkip.GAME
        }
        if (changed) refreshOpenAppMenu(watch.pkg)
    }

    /** Declared screenOrientation of one activity, or UNSPECIFIED when it cannot be read. */
    private fun declaredOrientation(pkg: String, activity: String): Int = try {
        val full = when {
            activity.startsWith(".") -> pkg + activity
            !activity.contains('.') -> "$pkg.$activity"
            else -> activity
        }
        ctx.packageManager.getActivityInfo(ComponentName(pkg, full), 0).screenOrientation
    } catch (_: Exception) {
        ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    /**
     * 1.7.0 Orientation: turns [pkg]'s display now, through the existing resize of the
     * display (no new display, the app keeps running; it sees a screen of the other
     * shape, like a phone turned on its side). The panel gets a fresh picture of the
     * new size, a hidden app a new keep-alive reader. Main thread.
     */
    private fun rotate(pkg: String, landscape: Boolean, auto: Boolean = false): Boolean {
        invalidateManualOrientationCheck()
        val s = registry.get(pkg) ?: return false
        if (s.spec.isLandscape == landscape) return true
        val c = core
        val id = c?.virtualDisplayIds?.get(pkg)
        val svc = ExtendService.svc
        if (c == null || id == null || svc == null) {
            log("orientation of $pkg not changed: ${if (svc == null) "no connection to Shizuku" else "its display is gone"}")
            return false
        }
        if (awakeManager.isRehoming(pkg) || fullScreenHandoff.isBusy) {
            log("orientation of $pkg not changed: the app is moving")
            return false
        }
        val turned = DisplaySpec(s.spec.height, s.spec.width, s.spec.densityDpi)
        val shown = pkg == shownKey && panelSurface != null
        try {
            if (shown) {
                touchInjector.endGesture("the app turned")
                // The old panel picture goes with its TextureView; the display draws into
                // the dummy meanwhile, so the panel's loss is not taken for a lost panel.
                repointSurface(c, pkg, DummyKeepAlive.shared)?.let { reason ->
                    log("orientation of $pkg not changed: $reason")
                    return false
                }
                panelSurface = null
            }
            svc.resizeVirtualDisplay(id, turned.width, turned.height, turned.densityDpi)
        } catch (e: Exception) {
            log("turning $pkg failed: ${e.javaClass.simpleName}: ${e.message}")
            if (shown) select(pkg, checkAlive = false)
            return false
        }
        val before = s.spec
        s.spec = turned
        log("$pkg ${if (auto) "auto-turned" else "turned"} to ${if (landscape) "landscape" else "portrait"}: display $id now ${turned.width}x${turned.height}")
        repicture(s, shown)
        // 1.7.0: the resize answers nothing and does nothing when the helper process no
        // longer holds the display - look at its size once the change has reached us.
        main.postDelayed({ checkTurn(pkg, id, turned, before, auto) }, TURN_CHECK_MS)
        return true
    }

    /** After [s]'s size changed: a fresh panel picture, or a hidden app's reader of the new size. */
    private fun showSession(s: BubbleSession) {
        val rotate = prefs.videoMode == VideoMode.ROTATE_WITHIN_PANEL && isGameApp(s.pkg) == false
        expanded.showApp(s, prefs.appPanelSize(s.pkg), rotate)
    }

    private fun repicture(s: BubbleSession, shown: Boolean) {
        if (shown) {
            showSession(s)
        } else if (s.keepAlive != null) {
            // A hidden app draws into a reader of the old size: give it one of the new size.
            val old = s.keepAlive
            s.keepAlive = null
            park(s.pkg)
            old?.stop()
        }
    }

    private fun checkTurn(pkg: String, id: Int, wanted: DisplaySpec, before: DisplaySpec, auto: Boolean = false) {
        val s = registry.get(pkg) ?: return
        if (s.spec != wanted || core?.virtualDisplayIds?.get(pkg) != id) return
        val size = displayMonitor.sizeOf(id)
        when (TurnCheck.result(wanted, before, size)) {
            TurnCheck.Result.TOOK -> {}
            TurnCheck.Result.UNKNOWN -> log("turning $pkg not confirmed: display $id is ${size?.let { "${it.first}x${it.second}" } ?: "not readable"}")
            TurnCheck.Result.DID_NOT -> {
                invalidateManualOrientationCheck()
                log("${if (auto) "auto-turning" else "turning"} $pkg did not take: display $id is still ${before.width}x${before.height} - back to that")
                s.spec = before
                orientationPolicy.onShapeChanged(pkg, id, before.isLandscape, SystemClock.uptimeMillis())
                if (auto) refreshOpenAppMenu(pkg)
                // Remember the shape it really has (none = what its manifest asks for).
                // Automatic turns never write a manual preference.
                if (!auto && prefs.appLandscape(pkg) == wanted.isLandscape) {
                    prefs.setAppLandscape(pkg, before.isLandscape.takeUnless { it == manifestLandscape(pkg) })
                    if (pkg == shownKey && prefs.appLandscape(pkg) == null) startOrientationWatch(pkg)
                    afterAppMenuChange(pkg)
                }
                val shown = pkg == shownKey && panelSurface != null
                if (shown) {
                    touchInjector.endGesture("the turn was undone")
                    val failure = try {
                        val engine = core ?: error("engine disconnected")
                        repointSurface(engine, pkg, DummyKeepAlive.shared)
                    } catch (e: Exception) { e.javaClass.simpleName }
                    if (failure != null) {
                        log("could not restore $pkg after rotation: $failure")
                        collapse()
                        return
                    }
                    panelSurface = null
                }
                repicture(s, shown)
                if (!auto) toast("${s.label} could not be turned")
            }
        }
    }

    /** 1.7.0: the orientation [pkg]'s manifest asks for in the bubble (what [specFor] gives without an own choice). */
    // 1.7.0: the shape only - no "resolution in the bubble" log line or package scan per Reset.
    private fun manifestLandscape(pkg: String): Boolean = fullSpecFor(pkg, own = false).isLandscape

    // ---- Option A: manual orientation confirmation ---------------------------

    /** Cancels pending manual-orientation checks; any older callback becomes stale. */
    private fun invalidateManualOrientationCheck() {
        manualOrientationSeq++
        if (pendingManualOrientationChecks.isEmpty()) return
        pendingManualOrientationChecks.forEach { main.removeCallbacks(it) }
        pendingManualOrientationChecks.clear()
    }

    /**
     * Starts a bounded asynchronous confirmation after a manual orientation
     * choice. Only manual changes schedule this; automatic turns never do.
     */
    private fun scheduleManualOrientationCheck(
        pkg: String,
        landscape: Boolean,
        sessionId: Long = 0L,
        activity: String? = null
    ) {
        val s = registry.get(pkg) ?: return
        val id = core?.virtualDisplayIds?.get(pkg) ?: return
        if (s.spec.isLandscape != landscape) return
        postManualOrientationCheck(
            ManualOrientationCheckState(
                seq = manualOrientationSeq,
                pkg = pkg,
                session = s,
                sessionId = sessionId,
                displayId = id,
                activity = activity,
                wanted = s.spec,
                landscape = landscape
            ),
            MANUAL_CHECK_FIRST_DELAY_MS
        )
    }

    private fun manualCheckCurrent(state: ManualOrientationCheckState): Boolean {
        if (isShutDown || !running) return false
        if (state.seq != manualOrientationSeq) return false
        if (registry.get(state.pkg) !== state.session) return false
        if (core?.virtualDisplayIds?.get(state.pkg) != state.displayId) return false
        if (state.session.spec != state.wanted) return false
        if (prefs.appLandscape(state.pkg) != state.landscape) return false
        if (awakeManager.isRehoming(state.pkg) || fullScreenHandoff.isBusy) return false
        return true
    }

    private fun postManualOrientationCheck(state: ManualOrientationCheckState, delayMs: Long) {
        if (!manualCheckCurrent(state)) return
        lateinit var runnable: Runnable
        runnable = Runnable {
            pendingManualOrientationChecks.remove(runnable)
            if (!manualCheckCurrent(state)) return@Runnable
            val queued = runShell {
                val readStart = SystemClock.uptimeMillis()
                val output = try {
                    ExtendService.svc?.describeDisplayWindows(state.displayId)
                } catch (e: Exception) {
                    "Error: ${e.javaClass.simpleName}: ${e.message}"
                }
                val readMs = SystemClock.uptimeMillis() - readStart
                main.post {
                    if (!manualCheckCurrent(state)) return@post
                    log("manual orientation ${state.pkg} check ${state.attempt + 1}: window read ${readMs} ms, elapsed ${SystemClock.uptimeMillis() - state.startedAtMs} ms")
                    onManualOrientationCheckResult(state, output)
                }
            }
            if (!queued) log("manual orientation check for ${state.pkg} could not be queued")
        }
        pendingManualOrientationChecks.add(runnable)
        main.postDelayed(runnable, delayMs)
    }

    private fun onManualOrientationCheckResult(state: ManualOrientationCheckState, output: String?) {
        val w = state.wanted.width
        val h = state.wanted.height
        when (val result = OrientationWindowCheck.evaluate(output ?: "", state.landscape, w, h)) {
            is OrientationWindowCheck.Result.Matches -> {
                val f = result.frame
                log(
                    "manual orientation of ${state.pkg} confirmed on display ${state.displayId}: " +
                        "app window ${f.width}x${f.height} matches ${if (state.landscape) "landscape" else "portrait"} ${w}x$h"
                )
            }
            is OrientationWindowCheck.Result.Letterboxed -> {
                val f = result.frame
                val confirmations = state.letterboxConfirmations + 1
                log(
                    "manual orientation check for ${state.pkg} on display ${state.displayId}: " +
                        "app window ${f.name} [${f.left},${f.top}][${f.right},${f.bottom}] " +
                        "(${f.width}x${f.height}) is letterboxed inside ${w}x$h " +
                        "(check $confirmations/$MANUAL_CHECK_CONFIRMATIONS)"
                )
                if (confirmations >= MANUAL_CHECK_CONFIRMATIONS) {
                    rejectManualOrientation(state, f)
                } else {
                    continueManualOrientationCheck(
                        state.copy(attempt = state.attempt + 1, letterboxConfirmations = confirmations),
                        "letterboxed"
                    )
                }
            }
            OrientationWindowCheck.Result.Unknown -> {
                log(
                    "manual orientation check for ${state.pkg} on display ${state.displayId} " +
                        "(try ${state.attempt + 1}/$MANUAL_CHECK_ATTEMPTS): no readable app window"
                )
                continueManualOrientationCheck(state.copy(attempt = state.attempt + 1), "no readable app window")
            }
        }
    }

    private fun continueManualOrientationCheck(next: ManualOrientationCheckState, why: String) {
        if (next.attempt >= MANUAL_CHECK_ATTEMPTS) {
            log(
                "manual orientation check for ${next.pkg} ended without a verdict after " +
                    "$MANUAL_CHECK_ATTEMPTS checks ($why) - keeping the manual choice"
            )
            return
        }
        if (!manualCheckCurrent(next)) return
        postManualOrientationCheck(next, MANUAL_CHECK_RETRY_MS)
    }

    /** The app window refused the turned shape: drop the preference and restore its shape. */
    private fun rejectManualOrientation(state: ManualOrientationCheckState, frame: OrientationWindowCheck.WindowFrame) {
        if (!manualCheckCurrent(state)) return
        invalidateManualOrientationCheck()
        val matching = frame.isLandscape
        val label = state.session.label
        prefs.setAppLandscape(state.pkg, null)
        log(
            "manual orientation of ${state.pkg} rejected: its window stays " +
                "${if (matching) "landscape" else "portrait"} " +
                "[${frame.left},${frame.top}][${frame.right},${frame.bottom}] " +
                "(${frame.width}x${frame.height}) inside display ${state.displayId} " +
                "${state.wanted.width}x${state.wanted.height} - restoring matching shape and resuming automatic orientation"
        )
        val restored = rotate(state.pkg, matching, auto = true)
        if (!restored) {
            log("manual orientation of ${state.pkg}: could not restore ${if (matching) "landscape" else "portrait"}")
        }
        afterAppMenuChange(state.pkg)
        toastShort(
            ctx.getString(
                R.string.bubble_orientation_kept,
                label,
                ctx.getString(if (matching) R.string.app_menu_landscape else R.string.app_menu_portrait)
            )
        )
        if (state.pkg == shownKey) startOrientationWatch(state.pkg)
        // Beta9: a confirmed refusal is live evidence for this exact screen and
        // direction for 10 s (monotonic). It is never persisted and games never lock.
        val activity = state.activity
        if (activity == null) {
            log("manual orientation of ${state.pkg}: no top activity was known - not inferring an orientation lock")
        } else if (orientationPolicy.recordRejectedManual(
                pkg = state.pkg,
                sessionId = state.sessionId,
                displayId = state.displayId,
                activity = activity,
                landscape = matching,
                nowMs = SystemClock.uptimeMillis()
            )
        ) {
            log(
                "orientation lock evidence: ${state.pkg} refused ${if (state.landscape) "landscape" else "portrait"} " +
                    "on display ${state.displayId}; locking ${if (matching) "landscape" else "portrait"} for " +
                    "${AutoOrientationPolicy.REJECTED_LOCK_TTL_MS} ms on this screen"
            )
            refreshOpenAppMenu(state.pkg)
        }
    }

    private fun afterAppMenuChange(pkg: String) {
        refreshOwnChoices()
        refreshOpenAppMenu(pkg)
    }

    /** Beta9: keeps an open menu's live lock state in sync (including expiry). */
    private fun refreshOpenAppMenu(pkg: String) {
        if (!expanded.isAppMenuOpen || expanded.appMenuPkg != pkg) return
        val now = SystemClock.uptimeMillis()
        appMenuState(pkg, withSize = expanded.appMenuHasSize, nowMs = now)?.let { expanded.updateAppMenu(it) }
        scheduleAppMenuLockExpiry(pkg, now)
    }

    private fun cancelAppMenuLockExpiry() {
        appMenuLockExpiry?.let { main.removeCallbacks(it) }
        appMenuLockExpiry = null
    }

    /**
     * One-shot, event-driven refresh when time-scoped rejected-manual evidence
     * expires while the menu is open. Live runtime locks have no expiry and no timer.
     */
    private fun scheduleAppMenuLockExpiry(pkg: String, nowMs: Long) {
        cancelAppMenuLockExpiry()
        if (!expanded.isAppMenuOpen || expanded.appMenuPkg != pkg) return
        val expiresAt = orientationPolicy.lock(pkg, nowMs)?.expiresAtMs ?: return
        val delay = (expiresAt - nowMs).coerceAtLeast(1L)
        lateinit var runnable: Runnable
        runnable = Runnable {
            appMenuLockExpiry = null
            if (isShutDown) return@Runnable
            if (expanded.isAppMenuOpen && expanded.appMenuPkg == pkg) refreshOpenAppMenu(pkg)
        }
        appMenuLockExpiry = runnable
        main.postDelayed(runnable, delay)
    }

    override fun onPickerSizeSelected(size: PanelSize) {
        prefs.pickerPanelSize = size
        expanded.setPickerPanelSize(size)
        log("picker panel size -> ${size.key}")
    }

    override fun onCloseTap() {
        val key = shownKey ?: return
        confirmClose(key)
    }

    /** Saves what the panel shows, at the display's full resolution, to Pictures/Screenshots. */
    override fun onScreenshotTap() {
        val key = shownKey ?: return
        val s = registry.get(key) ?: return
        val bmp = expanded.panel.capture()
        if (bmp == null) {
            toast(ctx.getString(R.string.bubble_screenshot_not_ready))
            return
        }
        expanded.flashContent()
        val size = "${bmp.width}x${bmp.height}"
        try {
            saveIo.execute {
                val err = try {
                    ScreenshotSaver.save(ctx.applicationContext, bmp, s.label)
                    null
                } catch (e: Exception) {
                    "${e.javaClass.simpleName}: ${e.message}"
                } finally {
                    bmp.recycle()
                }
                main.post {
                    if (err == null) {
                        // v1.4.8: no toast - it covered the bottom of the screen;
                        // the white flash over the panel already confirms it.
                        log("screenshot of $key saved ($size)")
                    } else {
                        fail("The screenshot could not be saved: $err")
                    }
                }
            }
        } catch (_: Exception) {
            bmp.recycle()
        }
    }

    override fun onPick(item: AppItem) = addApp(item)

    // ---- helpers ------------------------------------------------------------

    private fun updateCount() {
        refreshRings()
        host.onSessionCountChanged(registry.size)
        awakeManager.syncAwake("the bubble's apps changed")
        scheduleRingTick()
    }

    // ---- Lab 8: rings and stripes -----------------------------------------------

    /** Reads how every app runs now and shows it in the bar's rings and the handle's stripes. */
    private fun refreshRings(sampleFps: Boolean = false) {
        val c = core
        val showing = expanded.isShowing && !expanded.inBar && !pickerOpen
        val now = SystemClock.uptimeMillis()
        val sessions = registry.ordered()
        val sampled = HashMap<String, Double?>()
        val statusSampled = HashMap<String, Double?>()
        rings = sessions.associate { s ->
            val id = c?.virtualDisplayIds?.get(s.pkg)
            val shown = showing && s.pkg == shownKey
            // Lab 8d: the reader is looked at even while the app is shown, so its
            // next look after a park covers only hidden time (no false "stuck").
            val reader = s.keepAlive as? ImageReaderConsumer
            // Only the 10 s timer tick reads the frame counters. A UI-driven pass (open,
            // close, a slider) reuses the last measurement: reading them there consumed
            // the window, which is what made the rings blink to 0 fps on every open.
            val readerFps = if (sampleFps) reader?.recentFps() else lastFps[s.pkg]
            val fps = if (shown) null else readerFps
            val info = id?.let { displayMonitor.displayInfo(it) }
            val state = info?.state
            val rate = if (sampleFps) {
                if (shown) expanded.panel.recentRate() else readerFps?.let { it to (reader?.lastWindowMs ?: 0L) }
            } else null
            if (sampleFps) {
                displayMonitor.watchStall(s, id, state, rate, now)
                sampled[s.pkg] = readerFps
                statusSampled[s.pkg] = if (shown) rate?.first else readerFps
                // 1.7.0: a hidden app clearly above the limit Hinter set (Samsung, 18/12).
                // The watch keeps its own 8 s window across the 2 s open-panel ticks;
                // time shown or with the display off is no hidden time, so it starts over.
                if (shown || state != Display.STATE_ON) limitWatch.pause(s.pkg)
                else limitWatch.onSample(s.pkg, readerFps, reader?.lastWindowMs ?: 0L, fpsLimiter.limitOf(s.pkg), now) {
                    checkFpsLimit(s.pkg, it)
                }
            }
            val hz = info?.refreshRate ?: 60f
            s.pkg to SidebarRing.of(
                shown, state, fps, fpsLimiter.isCapped(s.pkg), hz, prefs.isAwake(s.pkg), displayMonitor.isStalled(s.pkg)
            )
        }
        if (sampleFps) {
            lastFps = sampled
            statusFps = statusSampled
            limitWatch.retain(sampled.keys)
        }
        if (expanded.isShowing) {
            expanded.setRings(rings)
            expanded.setRestartVisible(showing && shownKey?.let { displayMonitor.isStalled(it) } == true)
        }
        stripeAppColors.keys.retainAll(sessions.map { it.pkg }.toSet())
        val appColors = if (look.stripeColor == StripeColor.APP) sessions.map { s ->
            if (!stripeAppColors.containsKey(s.pkg)) stripeAppColors[s.pkg] = LookAndroid.appColor(s.icon)
            stripeAppColors[s.pkg]
        } else List(sessions.size) { null }
        handle.setStripes(LookRules.stripes(sessions.map { rings[it.pkg] }, appColors, look, palette))
        onStatusChanged?.invoke()
    }

    override fun onRestartTap() {
        val key = shownKey ?: return
        val s = registry.get(key) ?: return
        try {
            val dialog = MaterialAlertDialogBuilder(ctx)
                .setTitle(ctx.getString(R.string.bubble_restart_confirm_title, s.label))
                .setMessage(R.string.bubble_restart_confirm_message)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.bubble_restart) { _, _ -> restartApp(key) }
                .create()
            showOverlayDialog(dialog)
        } catch (e: Exception) {
            fail("Could not ask before restarting: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /**
     * Stops [key] (`am force-stop`, as the shell) and starts it again on the
     * same bubble display, which stays - the panel and the keep-alive reader
     * keep their place. Only after the user confirmed it.
     */
    private fun restartApp(key: String) {
        val s = registry.get(key) ?: return
        val id = core?.virtualDisplayIds?.get(key) ?: return
        log("restarting $key on display $id (it seemed stuck)")
        displayMonitor.forgetStall(key)
        refreshRings()
        runIo {
            if (core?.virtualDisplayIds?.get(key) != id) return@runIo
            val out = shellOrNull("/system/bin/am force-stop $key")
            main.post {
                if (registry.get(key) !== s || core?.virtualDisplayIds?.get(key) != id) return@post
                val said = when {
                    out == null -> " (the stop command did not run)"
                    out.isNotBlank() -> ": ${out.trim().take(120)}"
                    else -> ""
                }
                log("$key stopped$said - starting it again on display $id")
                main.postDelayed({
                    if (registry.get(key) === s && core?.virtualDisplayIds?.get(key) == id) {
                        relaunchOnDisplay(s, id)
                    }
                }, RESTART_RELAUNCH_MS)
            }
        }
    }

    /** Returns true when [pkg] is a regular non-game app and the user opted to hide its system taskbar. */
    private fun shouldHideSystemDecors(pkg: String): Boolean =
        prefs.hideNonGameSystemBar && isGameApp(pkg) == false

    /**
     * Beta5: whether [pkg]'s bubble display must not inherit the phone's camera
     * cutout. Android's own app category names video/streaming apps
     * ([ApplicationInfo.CATEGORY_VIDEO]); a non-game whose manifest leaves the
     * category undefined is treated as video when it can open video playback.
     * Games and every other app keep the cutout as before. No package list.
     */
    private fun shouldDropCutout(pkg: String): Boolean = try {
        val pm = ctx.packageManager
        val info = pm.getApplicationInfo(pkg, 0)
        @Suppress("DEPRECATION")
        val game = info.category == ApplicationInfo.CATEGORY_GAME ||
            (info.flags and ApplicationInfo.FLAG_IS_GAME) != 0
        val category = when (info.category) {
            ApplicationInfo.CATEGORY_VIDEO -> CutoutPolicy.Category.VIDEO
            ApplicationInfo.CATEGORY_UNDEFINED -> CutoutPolicy.Category.UNDEFINED
            else -> CutoutPolicy.Category.OTHER
        }
        CutoutPolicy.dropPhoneCutout(
            CutoutPolicy.AppTraits(
                game = game,
                category = category,
                handlesVideo = category == CutoutPolicy.Category.UNDEFINED && handlesVideo(pm, pkg),
                autoVideoEligible = !game
            )
        )
    } catch (_: Exception) {
        false
    }

    /** Whether [pkg] has an activity that opens video playback (ACTION_VIEW with a video MIME type). */
    private fun handlesVideo(pm: PackageManager, pkg: String): Boolean = try {
        pm.queryIntentActivities(
            Intent(Intent.ACTION_VIEW).addCategory(Intent.CATEGORY_DEFAULT).setType("video/*").setPackage(pkg),
            0
        ).isNotEmpty()
    } catch (_: Exception) {
        false
    }

    /** Cached manifest game-flag per package (main thread only; avoids repeated PackageManager Binder IPC). */
    private val gameAppCache = HashMap<String, Boolean>()

    /** Whether [pkg]'s manifest calls it a game; null when Android does not know the package. */
    private fun isGameApp(pkg: String): Boolean? {
        gameAppCache[pkg]?.let { return it }
        return try {
            val info = ctx.packageManager.getApplicationInfo(pkg, 0)
            @Suppress("DEPRECATION")
            val isGame = info.category == ApplicationInfo.CATEGORY_GAME || (info.flags and ApplicationInfo.FLAG_IS_GAME) != 0
            gameAppCache[pkg] = isGame
            isGame
        } catch (_: Exception) {
            null
        }
    }

    /** Display id -> uptime of its last bottom-bar check (main thread only). */
    private val bottomBarCheckedAt = HashMap<Int, Long>()
    /** Displays whose hidden bar was already logged once (main thread only). */
    private val bottomBarHiddenLogged = HashSet<Int>()

    /** 1.6.5 (78): bubble displays that may show Android's power-key bar (main thread). */
    private val powerKeyBarDisplays = HashSet<Int>()

    /** 1.6.5 (78): the phone screen came on - every bubble display may now show the power-key bar. */
    private fun onScreenCameOnForBars() {
        if (isShutDown || !running) return
        core?.virtualDisplayIds?.values?.let { powerKeyBarDisplays.addAll(it) }
    }

    /**
     * 1.6.5 (78): Android's power-key "panic" gesture. Power off and on within a few
     * seconds while an app hides the navigation bar shows the bar on EVERY display
     * (WindowManagerService.java:3675, DisplayPolicy.java:3100-3123 and :2889-2907),
     * and only the main screen hides it again: on a bubble display Android's taskbar
     * stayed over the game (Marco 17/12, without the moon). The first time the panel
     * shows an app after the screen came on, the bar is hidden at once and again a
     * moment later (it can come with the app's next layout). Hiding does nothing when
     * no bar shows (InsetsPolicy.java:294-297).
     */
    private fun hideBarsOnShow(key: String) {
        val id = core?.virtualDisplayIds?.get(key) ?: return
        val afterPowerKey = powerKeyBarDisplays.remove(id)
        // 1.6.6: Marco wants Android's bar never to show in the bubble, and it also came
        // without the power key (17/12 20:15 and 20:48, ShowingTransientControlTarget).
        // So every showing hides it, not only the first one after the screen came on.
        if (shouldHideSystemDecors(key)) return
        BAR_HIDE_ON_SHOW_MS.forEachIndexed { i, delay ->
            main.postDelayed({
                if (isShutDown || core?.virtualDisplayIds?.get(key) != id) return@postDelayed
                hideTransientBarsOn(id, key, if (i == 0 && afterPowerKey) "power key: the screen came on" else null)
            }, delay)
        }
    }

    /** 1.6.6: a touch in the panel ended; Android may have shown its bar for it (a swipe from the edge). */
    private var barSweepPending = false
    private val barSweep = Runnable {
        barSweepPending = false
        sweepBars()
    }

    /** At most one sweep per [BAR_SWEEP_AFTER_TOUCH_MS], however fast the taps come. */
    private fun scheduleBarSweep() {
        if (barSweepPending || isShutDown) return
        barSweepPending = true
        main.postDelayed(barSweep, BAR_SWEEP_AFTER_TOUCH_MS)
    }

    /**
     * 1.6.6: hides Android's bar over the app the open panel shows. Cheap: Android does
     * nothing when no bar shows (InsetsPolicy.java:294-297), and it only runs while the
     * panel is open (touch ends, the 2 s ring look), never while collapsed or screen off.
     */
    private fun sweepBars() {
        if (isShutDown || !running || !expanded.isShowing || expanded.isHiding || expanded.inBar || pickerOpen) return
        val key = shownKey ?: return
        if (shouldHideSystemDecors(key)) return
        val id = core?.virtualDisplayIds?.get(key) ?: return
        hideTransientBarsOn(id, key, null)
    }

    /** Displays whose failed bar hide was logged already (main thread), so a sweep never floods the log. */
    private val barHideFailLogged = HashSet<Int>()
    /** Displays with a transient-bar hide IPC already queued/running on [shellIo]. */
    private val barHideInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()

    /** 1.7.0: display [id] is gone (ids only grow): drop what the bar checks kept for it. */
    private fun forgetDisplay(id: Int) {
        bottomBarCheckedAt.remove(id)
        bottomBarHiddenLogged.remove(id)
        powerKeyBarDisplays.remove(id)
        barHideFailLogged.remove(id)
        barHideInFlight.remove(id)
    }

    /** Hides transient bars on display [id] on [shellIo]; logs when [why] is set, or the first failure per display. */
    private fun hideTransientBarsOn(id: Int, key: String, why: String?) {
        if (why == null && !barHideInFlight.add(id)) return
        if (why != null) barHideInFlight.add(id)
        val queued = runShell {
            try {
                val r = try {
                    ExtendService.svc?.hideTransientBars(id) ?: "no connection to Shizuku"
                } catch (e: Exception) {
                    "Error: ${e.javaClass.simpleName}: ${e.message}"
                }
                if (why == null && r == "ok") return@runShell
                main.post {
                    if (why == null && !barHideFailLogged.add(id)) return@post
                    log("bottom bar on display $id ($key): hide Android's temporary bar (${why ?: "again"}): $r")
                }
            } finally {
                barHideInFlight.remove(id)
            }
        }
        if (!queued) barHideInFlight.remove(id)
    }

    /**
     * 1.6.3 diagnosis: a game keeps Android's Taskbar on its display and normally hides
     * it by going full-screen, yet on 17/12 it stayed over Souls. When a game's panel
     * opens, read the bar's state once [BOTTOM_BAR_CHECK_DELAY_MS] later: logged once per
     * display while hidden, and every time it shows (with who keeps it on and the tasks
     * there). At most one check per display per [BOTTOM_BAR_CHECK_EVERY_MS], on [shellIo].
     */
    private fun checkBottomBar(key: String) {
        if (isGameApp(key) != true) return
        main.postDelayed({
            if (shownKey != key || !expanded.isShowing) return@postDelayed
            val id = core?.virtualDisplayIds?.get(key) ?: return@postDelayed
            val now = SystemClock.uptimeMillis()
            val last = bottomBarCheckedAt[id]
            if (last != null && now - last < BOTTOM_BAR_CHECK_EVERY_MS) return@postDelayed
            bottomBarCheckedAt[id] = now
            runShell {
                // A diagnosis must never take the app down: any failure becomes a log line.
                val win: String?
                val state: TaskbarDiag.State?
                val tasks: String?
                try {
                    win = shellOrNull("/system/bin/dumpsys window displays")
                    state = win?.let { TaskbarDiag.section(it, id) }?.let { TaskbarDiag.parse(it) }
                    tasks = if (state?.shown == true) {
                        shellOrNull("/system/bin/dumpsys activity activities")
                            ?.let { TaskbarDiag.tasks(it, id).ifEmpty { listOf("none") }.joinToString() }
                            ?: "activities unavailable"
                    } else null
                } catch (t: Throwable) {
                    main.post { log("bottom bar on display $id ($key): check failed - ${t.javaClass.simpleName}: ${t.message}") }
                    return@runShell
                }
                main.post {
                    val line = when {
                        win == null -> "bottom bar on display $id ($key): dumpsys window unavailable"
                        state == null -> "bottom bar on display $id ($key): display not in dumpsys window"
                        state.shown == true ->
                            "bottom bar SHOWN on display $id ($key): ${TaskbarDiag.describe(state)}; tasks there: $tasks"
                        bottomBarHiddenLogged.add(id) ->
                            "bottom bar on display $id ($key): hidden - ${TaskbarDiag.describe(state)} " +
                                "(later checks log only when it shows)"
                        else -> null
                    }
                    if (line != null) log(line)
                    // 1.6.5 (78): a bar Android showed for a moment (power key, a swipe) that
                    // stays: on a bubble display nothing else hides it again.
                    if (state != null && TaskbarDiag.isTransient(state) && shownKey == key) {
                        hideTransientBarsOn(id, key, "it still showed")
                    }
                }
            }
        }, BOTTOM_BAR_CHECK_DELAY_MS)
    }

    /** Queues [block] on [io]; false when it could not be queued (service stopping). */
    private fun runIo(block: () -> Unit): Boolean {
        return try {
            io.execute(block)
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Queues fire-and-forget shell work on [shellIo]; false when it could not be queued. */
    private fun runShell(block: () -> Unit): Boolean {
        return try {
            shellIo.execute(block)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun log(msg: String) = logging.i(msg, TAG)

    private fun toast(msg: String) {
        main.post { Toast.makeText(ctx.applicationContext, msg, Toast.LENGTH_LONG).show() }
    }

    private fun toastShort(msg: String) {
        main.post { Toast.makeText(ctx.applicationContext, msg, Toast.LENGTH_SHORT).show() }
    }

    private fun fail(msg: String) {
        logging.e(msg, TAG)
        toast(msg)
    }

    private companion object {
        const val TAG = "Bubble"
        /** A stopped app's display is released this long after its tasks are cleared (as MediaCore did). */
        const val STOP_RELEASE_DELAY_MS = 250L
        /** Lab 8d: a stuck app starts again this long after it was stopped. */
        const val RESTART_RELAUNCH_MS = 400L
        /**
         * Adding an app: how long the black cover is on the screen before the
         * app's display is created (and a running app moved off the main screen).
         */
        const val COVER_LEAD_MS = 50L
        /** Lab6: the cover (picture or black) fades in this long; the app moves [COVER_LEAD_MS] after that. */
        const val COVER_FADE_MS = 120L
        /** Lab6: the app's picture is waited for this long at most (then black). */
        const val SNAP_WAIT_MS = 250L
        /** Lab: how long the bubble stays under the panel opening out of it. */
        const val BUBBLE_HANDOFF_MS = 120L
        /** Lab 8: how often the rings are read while the bar is open, and while it is closed (stripes). */
        const val RING_TICK_MS = 2000L
        /** 1.7.0 [rebuildWindows]: how often, and how far apart, it waits for an open panel to close. */
        const val REBUILD_TRIES = 10
        const val REBUILD_RETRY_MS = 300L
        const val RING_IDLE_TICK_MS = 10_000L
        /** Debounce after park() before applying the hidden FPS cap so quick close/reopen does not flap Game Mode. */
        const val HIDDEN_FPS_CAP_DELAY_MS = 1_500L
        /** Short settle delay after park() before muting a hidden app. */
        const val HIDDEN_MUTE_DELAY_MS = 200L

        /** 1.7.0: how long after a turn the display's new size is looked at ([TurnCheck]). */
        const val TURN_CHECK_MS = 500L
        /** Option A: manual-only window-shape checks are bounded and asynchronous. */
        const val MANUAL_CHECK_FIRST_DELAY_MS = 300L
        const val MANUAL_CHECK_RETRY_MS = 250L
        const val MANUAL_CHECK_ATTEMPTS = 3
        const val MANUAL_CHECK_CONFIRMATIONS = 2
        /** 1.6.7: the heat limit on the shown app goes only after this long without heat (no flapping). */
        const val HOT_RELEASE_MS = 30_000L
        /** 1.6.3: the Taskbar check runs this long after a game's panel opens (the bar settles). */
        const val BOTTOM_BAR_CHECK_DELAY_MS = 1500L
        /** 1.6.3: at most one Taskbar check per display this often. */
        const val BOTTOM_BAR_CHECK_EVERY_MS = 60_000L

        /** 1.6.6: after the panel shows an app, when Android's bar is hidden (1.6.5: only after the power key). */
        val BAR_HIDE_ON_SHOW_MS = longArrayOf(250L, 2000L)
        /** 1.6.6: a touch in the panel ended - Android's bar is hidden this long after it. */
        const val BAR_SWEEP_AFTER_TOUCH_MS = 400L
    }
}
