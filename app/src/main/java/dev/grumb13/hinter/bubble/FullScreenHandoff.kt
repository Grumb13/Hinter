package dev.grumb13.hinter.bubble

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.SystemClock
import android.view.Display
import dev.grumb13.hinter.lib.ActivityHelper
import dev.grumb13.hinter.lib.MediaCore
import dev.grumb13.hinter.services.ExtendService
import dev.grumb13.hinter.services.IRootService

/**
 * Coordinates moving apps between the bubble and the phone's main screen
 * (zoom-to-full handoff, Recents-based `FRONT_R` bring-to-front, background
 * parking, home-swipe guard) and manages the opaque [Curtain] during front-app adds.
 */
internal class FullScreenHandoff(
    private val ctx: Context,
    private val main: Handler,
    private val registry: SessionRegistry<BubbleSession>,
    private val core: () -> MediaCore?,
    private val isRunning: () -> Boolean,
    private val isShutDown: () -> Boolean,
    private val isExpandedShowing: () -> Boolean,
    private val isExpandedHiding: () -> Boolean,
    private val shownKey: () -> String?,
    private val clearShownIfMatches: (String) -> Unit,
    private val clearPickerOpen: () -> Unit,
    private val endGesture: (String) -> Unit,
    private val parkForMove: (String) -> Unit,
    private val removeFpsLimit: (String) -> Unit,
    private val forgetStall: (String) -> Unit,
    private val stopKeepAlive: (BubbleSession) -> Unit,
    private val zoomToFull: (onDone: () -> Unit) -> Boolean,
    private val dropCard: () -> Unit,
    private val hideExpandedNow: () -> Unit,
    private val showHandlePopped: () -> Unit,
    private val updateCount: () -> Unit,
    private val collapse: () -> Unit,
    /** 1.6.6: an app left the open panel for the background: [key], and whether the panel showed it. */
    private val afterBackgroundMove: (key: String, wasShown: Boolean, rowDrop: Boolean) -> Unit,
    private val runIo: (() -> Unit) -> Boolean,
    private val log: (String) -> Unit,
    private val toast: (String) -> Unit
) {
    private var zoomingToFull = false
    private var zoomGen = 0
    private var fullHandoff = false
    private var handoffGen = 0
    private var handoffStart = 0L

    // Lab 3: when the user last left the front app (home/recents), uptime ms.
    // Written on main, read on io.
    @Volatile
    private var userLeftAt = 0L

    // Sessions on their way to full screen: their keep-alive is released when
    // the move has finished, or at shutdown if the move never ran.
    private val moving = HashSet<BubbleSession>()
    // A move can finish before its stability check. Keep its cancellation token until then.
    private val rechecking = HashSet<BubbleSession>()
    private val pendingMoves = ArrayList<Runnable>()
    private var curtainGen = 0
    private var curtainTimeout: Runnable? = null
    private var curtainCloseCap: Runnable? = null

    val isBusy: Boolean get() = zoomingToFull || fullHandoff
    val isFullHandoff: Boolean get() = fullHandoff

    fun onUserLeft() {
        userLeftAt = SystemClock.uptimeMillis()
    }

    /** Cancels an active zoom-to-full transition; returns true if one was interrupted. */
    fun interruptZoom(): Boolean {
        if (!zoomingToFull) return false
        zoomingToFull = false
        zoomGen++
        log("zoom to full screen interrupted - the app stays in the bubble")
        return true
    }

    fun resetState(finishPendingMoves: Boolean = false) {
        rechecking.forEach { it.superseded = true }
        rechecking.clear()
        zoomingToFull = false
        zoomGen++
        fullHandoff = false
        handoffGen++
        curtainGen++
        curtainTimeout?.let { main.removeCallbacks(it) }
        curtainTimeout = null
        curtainCloseCap?.let { main.removeCallbacks(it) }
        curtainCloseCap = null
        pendingMoves.forEach { main.removeCallbacks(it) }
        // Close-all owns only registry sessions. Detached moves already own their displays.
        if (finishPendingMoves) pendingMoves.toList().forEach { it.run() }
        pendingMoves.clear()
    }

    fun clearMoving() {
        moving.forEach { stopKeepAlive(it) }
        moving.clear()
    }

    /** Marks any in-flight move for [pkg] as superseded because the user re-added it. */
    fun markSuperseded(pkg: String) {
        (moving + rechecking).filter { it.pkg == pkg }.forEach {
            it.superseded = true
            log("$pkg added again while it was still moving to full screen: that move no longer brings it forward")
        }
    }

    // ---- Lab 7: the curtain ------------------------------------------------

    fun openCurtain(pkg: String, picture: Bitmap, then: () -> Unit) {
        val gen = ++curtainGen
        curtainTimeout?.let { main.removeCallbacks(it) }
        curtainTimeout = null
        val once = CurtainPlan.Once()
        val go = { how: String ->
            if (gen == curtainGen && once.take()) {
                curtainTimeout?.let { main.removeCallbacks(it) }
                curtainTimeout = null
                log("$pkg: curtain $how")
                then()
            }
        }
        val failed = Curtain.open(ctx, picture, { log(it) }) { how -> go("up ($how)") }
        if (failed != null) {
            go("not opened ($failed) - the add goes on without it")
            return
        }
        val t = Runnable {
            if (gen != curtainGen) return@Runnable
            if (Curtain.isUp) {
                go("no onEnterAnimationComplete within $CURTAIN_WAIT_MS ms - going on without waiting for it")
            } else {
                Curtain.close("it did not come within $CURTAIN_WAIT_MS ms")
                go("did not come within $CURTAIN_WAIT_MS ms - the add goes on without it")
            }
        }
        curtainTimeout = t
        main.postDelayed(t, CURTAIN_WAIT_MS)
    }

    fun closeCurtain(why: String, then: (() -> Unit)? = null) {
        val gen = ++curtainGen
        curtainTimeout?.let { main.removeCallbacks(it) }
        curtainTimeout = null
        curtainCloseCap?.let { main.removeCallbacks(it) }
        curtainCloseCap = null
        if (!Curtain.isOpen) {
            then?.invoke()
            return
        }
        if (then == null && Curtain.isClosing) return
        val once = CurtainPlan.Once()
        Curtain.whenGone { how ->
            log("curtain gone: $how")
            if (then != null && gen == curtainGen && once.take()) {
                curtainCloseCap?.let { main.removeCallbacks(it) }
                curtainCloseCap = null
                main.postDelayed({ if (gen == curtainGen) then() }, CURTAIN_GONE_LEAD_MS)
            }
        }
        if (then != null && Curtain.isOpen) {
            val c = Runnable {
                if (gen == curtainGen && once.take()) {
                    curtainCloseCap = null
                    log("curtain: no stop/destroy callback within $CURTAIN_CLOSE_MAX_MS ms of close request; continuing")
                    then()
                }
            }
            curtainCloseCap = c
            main.postDelayed(c, CURTAIN_CLOSE_MAX_MS)
        }
        Curtain.close(why)
    }

    // ---- Full-screen move & handoff ----------------------------------------

    fun sendToFullScreen(key: String, foreground: Boolean = false, rowDrop: Boolean = false) {
        if (registry.get(key) == null || core() == null) return
        if (foreground && isExpandedShowing() && !isExpandedHiding() && shownKey() == key && !zoomingToFull && !fullHandoff) {
            val gen = ++zoomGen
            endGesture("the app is zooming to full screen")
            zoomingToFull = true
            log("$key -> full screen, in front: zooming the panel to the whole screen first")
            val started = zoomToFull {
                if (gen != zoomGen || !zoomingToFull) return@zoomToFull
                zoomingToFull = false
                if (shownKey() != key || registry.get(key) == null || !isExpandedShowing()) {
                    log("zoom to full screen ended, but $key is no longer shown - closing zoom cleanly")
                    if (isExpandedShowing()) {
                        clearPickerOpen()
                        hideExpandedNow()
                        if (isRunning()) showHandlePopped()
                    }
                    return@zoomToFull
                }
                moveToFullScreen(key, foreground = true, zoomed = true)
            }
            if (started) return
            zoomingToFull = false
            log("zoom to full screen not possible (picture not the screen's shape) - the plain way")
        }
        moveToFullScreen(key, foreground, zoomed = false, rowDrop = rowDrop)
    }

    private fun moveToFullScreen(key: String, foreground: Boolean, zoomed: Boolean, rowDrop: Boolean = false) {
        val s = registry.get(key) ?: return
        val c = core() ?: return
        log("$key -> full screen${if (foreground) ", in front" else ""}${if (zoomed) " (under the full-size panel)" else ""}")
        val wasShown = shownKey() == key
        if (wasShown) {
            endGesture("the app went to full screen")
            parkForMove(key)
        }
        removeFpsLimit(key)
        forgetStall(key)
        registry.remove(key)
        clearShownIfMatches(key)
        val id = c.virtualDisplayIds.remove(key)
        val owner = ExtendService.svc
        moving += s
        if (isExpandedShowing() && foreground && !zoomed) dropCard()
        val hGen = if (zoomed) startFullHandoff() else -1
        var moveTask: Runnable? = null
        val task = Runnable {
            moveTask?.let { pendingMoves.remove(it) }
            if (isShutDown()) {
                moving -= s
                stopKeepAlive(s)
                if (zoomed) endFullHandoff("the bubble shut down", hGen)
                return@Runnable
            }
            val posted = SystemClock.uptimeMillis()
            val queued = runIo {
                val queueMs = SystemClock.uptimeMillis() - posted
                val r = when {
                    owner == null || owner !== ExtendService.svc -> "Error: connection changed"
                    s.superseded -> releaseOnly(id)
                    foreground -> moveToFront(key, id, s) { why ->
                        if (zoomed) main.post { endFullHandoff(why, hGen) }
                    }
                    else -> try {
                        if (id != null) owner.moveToMainScreenInBackground(key, id)
                        else owner.moveTaskToBack(key)
                    } catch (e: Exception) {
                        "Error: ${e.javaClass.simpleName}: ${e.message}"
                    }
                }
                // A failed Binder call may have left the detached display alive.
                // Plain release moves its task to the phone; never destroy a task.
                val cleanup = if (!foreground && id != null && owner != null && owner === ExtendService.svc &&
                    !s.superseded && (r == null || r.startsWith("Error"))) {
                    try {
                        owner.destroyVirtualDisplay(id)
                        "; fallback release requested for display $id"
                    } catch (e: Exception) {
                        "; fallback release failed: ${e.javaClass.simpleName}"
                    }
                } else ""
                main.post {
                    log("$key to the main screen, ${if (foreground) "in front" else "in the background"} (queue $queueMs ms): $r$cleanup")
                    if (r == null || r.startsWith("Error")) toast("Could not move ${s.label} to full screen: $r")
                    moving -= s
                    stopKeepAlive(s)
                    if (zoomed) endFullHandoff("the move finished without an earlier answer", hGen)
                }
            }
            if (!queued) {
                moving -= s
                stopKeepAlive(s)
                if (zoomed) endFullHandoff("the move could not be queued", hGen)
            }
        }
        moveTask = task
        pendingMoves += task
        main.postDelayed(task, if (foreground) 0L else 500L)
        updateCount()
        if (!zoomed && isExpandedShowing()) {
            if (foreground) collapse() else afterBackgroundMove(key, wasShown, rowDrop)
        }
    }

    private fun startFullHandoff(): Int {
        fullHandoff = true
        val gen = ++handoffGen
        handoffStart = SystemClock.uptimeMillis()
        main.postDelayed({ endFullHandoff("not in front within $HANDOFF_MAX_MS ms", gen) }, HANDOFF_MAX_MS)
        return gen
    }

    fun endFullHandoff(why: String, gen: Int = handoffGen) {
        if (!fullHandoff || gen != handoffGen) return
        fullHandoff = false
        clearPickerOpen()
        val ms = SystemClock.uptimeMillis() - handoffStart
        hideExpandedNow()
        if (isRunning()) showHandlePopped()
        log("full screen: the full-size panel removed $ms ms after the move began ($why)")
    }

    private fun moveToFront(key: String, id: Int?, s: BubbleSession, onInFront: (String) -> Unit = {}): String {
        val svc = ExtendService.svc ?: return "Error: not connected to Shizuku"
        val steps = ArrayList<String>()
        val began = SystemClock.uptimeMillis()
        fun userLeft() = userLeftAt >= began
        var viaRecentsDone = false
        if (id != null) {
            val viaRecents = try {
                svc.moveToMainScreenInFront(key, id)
            } catch (e: Exception) {
                "Error: ${e.javaClass.simpleName}: ${e.message}"
            }
            when (classifyFrontReply(viaRecents)) {
                FrontReply.DONE -> {
                    steps += viaRecents!!.removePrefix(ActivityHelper.FRONT_DONE)
                    viaRecentsDone = true
                }
                FrontReply.KEEP -> {
                    steps += viaRecents!!.removePrefix(ActivityHelper.FRONT_KEEP)
                    viaRecentsDone = true
                }
                FrontReply.FALLBACK -> {
                    steps += "FRONT_R not done (${viaRecents?.take(300) ?: "no answer"}), old path"
                    steps += try {
                        svc.destroyVirtualDisplay(id)
                        "display $id released"
                    } catch (e: Exception) {
                        "releasing display $id failed: ${e.javaClass.simpleName}: ${e.message}"
                    }
                }
            }
        }
        if (s.superseded) {
            steps += "added to the bubble again meanwhile: not brought forward"
            return steps.joinToString("; ")
        }
        val start = SystemClock.uptimeMillis()
        var top = topOnMainScreen(svc)
        while (top != key && SystemClock.uptimeMillis() - start < FRONT_WAIT_MS) {
            if (isShutDown()) return steps.joinToString("; ")
            try {
                Thread.sleep(150)
            } catch (_: InterruptedException) {
                return steps.joinToString("; ")
            }
            top = topOnMainScreen(svc)
        }
        if (isShutDown()) return steps.joinToString("; ")
        val waited = SystemClock.uptimeMillis() - start
        if (top == key) {
            val what = if (viaRecentsDone) "in front after $waited ms" else "in front by itself after $waited ms"
            steps += what
            onInFront(what)
        } else if (s.superseded) {
            steps += "added to the bubble again meanwhile: not brought forward"
            return steps.joinToString("; ")
        } else if (userLeft()) {
            steps += "not in front after $waited ms, but the user went home/to recents meanwhile: not brought forward"
            onInFront("the user left")
            return steps.joinToString("; ")
        } else {
            val order = mainScreenOrder(svc, key)
            val (ok, first) = launchOnMainScreen(svc, key)
            if (!ok) return "Error: not in front after $waited ms (front: $top; main screen top first: $order) and the launch failed: $first; ${steps.joinToString("; ")}"
            steps += "not in front after $waited ms (front: $top; main screen top first: $order), brought forward: $first"
            onInFront("brought forward after $waited ms")
        }
        val focus = mainScreenFocus(svc)
        steps += "focus on the main screen: $focus"
        // Posted before the move's completion callback removes s from moving.
        main.post { if (!isShutDown() && !s.superseded && s in moving) rechecking += s }
        main.postDelayed({
            if (s !in rechecking || isShutDown() || s.superseded || registry.contains(key)) {
                rechecking.remove(s)
                return@postDelayed
            }
            val queued = runIo {
                try {
                    recheckFront(svc, s, key, began)
                } finally {
                    main.post { rechecking.remove(s) }
                }
            }
            if (!queued) rechecking.remove(s)
        }, FRONT_RECHECK_MS)
        return steps.joinToString("; ")
    }

    private fun recheckFront(original: IRootService, s: BubbleSession, key: String, began: Long) {
        fun userLeft() = userLeftAt >= began
        fun stale() = ExtendService.svc !== original || isShutDown() || s.superseded
        if (stale()) return
        val nowTop = topOnMainScreen(original)
        val note = when (classifyRecheck(nowTop, key, s.superseded, userLeft())) {
            RecheckVerdict.STILL_IN_FRONT -> "still in front after $FRONT_RECHECK_MS ms"
            RecheckVerdict.UNKNOWN -> "front unknown after $FRONT_RECHECK_MS ms"
            RecheckVerdict.SUPERSEDED -> "added to the bubble again within $FRONT_RECHECK_MS ms: not brought forward again"
            RecheckVerdict.USER_LEFT -> "the user went home/to recents within $FRONT_RECHECK_MS ms (front: $nowTop): not brought forward again"
            RecheckVerdict.RELAUNCH -> {
                if (stale() || userLeft()) return
                val (ok, first) = launchOnMainScreen(original, key)
                "pushed behind $nowTop within $FRONT_RECHECK_MS ms, " +
                    if (ok) "brought forward again: $first" else "bringing it forward again failed: $first"
            }
        }
        main.post { log("$key main-screen recheck: $note") }
    }

    /**
     * The app was added to the bubble again before its move to full screen began: it
     * has already left [id] for its new display, so [id] goes in DESTROY mode. A plain
     * release would let SystemUI pull the app off its new display to the main screen.
     */
    private fun releaseOnly(id: Int?): String {
        val what = "added to the bubble again before the move began"
        if (id == null) return "$what; no display to release"
        return "$what; old display $id only: ${LeftDisplayRelease.release(ExtendService.svc, id)}"
    }

    private fun mainScreenFocus(svc: IRootService): String {
        val dump = try {
            svc.executeCommand("/system/bin/dumpsys window displays")
        } catch (e: Exception) {
            return "unavailable (${e.javaClass.simpleName})"
        }
        if (dump == null || dump.startsWith("Error")) return "unavailable (${dump?.take(80)})"
        return MainScreenFocus.describe(dump, Display.DEFAULT_DISPLAY)
    }

    fun topOnMainScreen(svc: IRootService): String? = try {
        svc.getTopAppOnDisplay(Display.DEFAULT_DISPLAY)
    } catch (_: Exception) {
        null
    }

    private fun mainScreenOrder(svc: IRootService, key: String): String {
        val dump = try {
            svc.executeCommand("/system/bin/dumpsys activity activities")
        } catch (e: Exception) {
            return "unavailable (${e.javaClass.simpleName})"
        }
        if (dump == null || dump.startsWith("Error")) return "unavailable (${dump?.take(80)})"
        val top = MainScreenOrder.rootTasks(dump, Display.DEFAULT_DISPLAY, max = 5).joinToString(", ").ifEmpty { "no tasks found" }
        val at = MainScreenOrder.positionOf(dump, Display.DEFAULT_DISPLAY, key)
        return "$top; the app ${if (at != null) "is $at" else "is not on the main screen"}"
    }

    private fun launchOnMainScreen(svc: IRootService, key: String): Pair<Boolean, String> {
        val r = try {
            svc.launchAppOnDisplay(key, Display.DEFAULT_DISPLAY)
        } catch (e: Exception) {
            "Error: ${e.javaClass.simpleName}: ${e.message}"
        }
        return (r?.startsWith("Launched") == true) to r?.lineSequence()?.firstOrNull().orEmpty().take(200)
    }

    internal enum class FrontReply { DONE, KEEP, FALLBACK }
    internal enum class RecheckVerdict { STILL_IN_FRONT, UNKNOWN, SUPERSEDED, USER_LEFT, RELAUNCH }

    companion object {
        const val FRONT_WAIT_MS = 500L
        const val FRONT_RECHECK_MS = 800L
        const val HANDOFF_MAX_MS = 1200L
        const val CURTAIN_WAIT_MS = 600L
        const val CURTAIN_GONE_LEAD_MS = 50L
        const val CURTAIN_CLOSE_MAX_MS = 600L

        internal fun classifyFrontReply(reply: String?): FrontReply = when {
            reply?.startsWith(ActivityHelper.FRONT_DONE) == true -> FrontReply.DONE
            reply?.startsWith(ActivityHelper.FRONT_KEEP) == true -> FrontReply.KEEP
            else -> FrontReply.FALLBACK
        }

        internal fun classifyRecheck(
            top: String?,
            key: String,
            superseded: Boolean,
            userLeft: Boolean
        ): RecheckVerdict = when {
            top == key -> RecheckVerdict.STILL_IN_FRONT
            top == null -> RecheckVerdict.UNKNOWN
            superseded -> RecheckVerdict.SUPERSEDED
            userLeft -> RecheckVerdict.USER_LEFT
            else -> RecheckVerdict.RELAUNCH
        }
    }
}
