package dev.grumb13.hinter.services

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import dev.grumb13.hinter.Prefs
import dev.grumb13.hinter.Utils

/**
 * Turning the whole app on and off, shared by the main screen's switch and
 * the Quick Settings tile so both do exactly the same thing.
 */
object BubbleSwitch {

    private val main = Handler(Looper.getMainLooper())
    private var pendingStop: Runnable? = null
    private var stopFallback: Runnable? = null
    private val pendingStopCallbacks = ArrayList<() -> Unit>()

    @Volatile
    var isStopping: Boolean = false
        private set

    /** Shizuku runs and has granted this app access. */
    fun isReady(): Boolean = Utils.isShizukuSetup() && Utils.isShizukuAllowed()

    val isRunning: Boolean get() = ExtendService.instance != null

    /** Apps in the bubble right now (0 when the service is not running). */
    val appCount: Int get() = ExtendService.instance?.sessionCountOrZero ?: 0

    /** Turns the bubble on; cancels any delayed stop still waiting to fire. */
    fun start(ctx: Context) {
        val app = ctx.applicationContext
        cancelPendingStop()
        Prefs(app).bubbleEnabled = true
        // Always route through startForegroundService so an in-flight stopService()
        // or a freshly created service waiting for Shizuku init never drops the start.
        app.startForegroundService(Intent(app, ExtendService::class.java))
        BubbleTileService.requestUpdate(app)
    }

    /**
     * Turns the bubble off: closes every app in it, minimized ones included,
     * then stops the service. [done] runs on the main thread once it stopped.
     * Re-entrant calls coalesce onto the in-flight stop instead of firing twice.
     */
    fun stop(ctx: Context, done: () -> Unit = {}) {
        val app = ctx.applicationContext
        Prefs(app).bubbleEnabled = false
        if (isStopping) {
            pendingStopCallbacks += done
            return
        }
        isStopping = true
        pendingStopCallbacks += done
        val svc = ExtendService.instance
        val n = svc?.sessionCountOrZero ?: 0
        if (n > 0) svc?.controller?.closeAll()
        val task = Runnable {
            pendingStop = null
            if (ExtendService.instance == null) {
                finishStop()
                return@Runnable
            }
            try {
                app.stopService(Intent(app, ExtendService::class.java))
            } catch (_: Exception) {
                finishStop()
                return@Runnable
            }
            // Wait for ExtendService.onDestroy() to clear ExtendService.instance before
            // notifying callers, with a bounded fallback if the service was already gone.
            val fb = Runnable { finishStop() }
            stopFallback = fb
            main.postDelayed(fb, 1500L)
        }
        pendingStop = task
        // Let the displays be released (and frame-rate limits removed) before
        // the service and its Shizuku process stop.
        main.postDelayed(task, if (n > 0) 1500L else 0L)
    }

    /** Called by [ExtendService.onDestroy] once the service instance is cleared. */
    internal fun onServiceDestroyed() {
        if (!isStopping) return
        finishStop()
    }

    private fun finishStop() {
        pendingStop?.let { main.removeCallbacks(it) }
        pendingStop = null
        stopFallback?.let { main.removeCallbacks(it) }
        stopFallback = null
        isStopping = false
        val callbacks = pendingStopCallbacks.toList()
        pendingStopCallbacks.clear()
        callbacks.forEach { it() }
    }

    private fun cancelPendingStop() {
        pendingStop?.let { main.removeCallbacks(it) }
        pendingStop = null
        stopFallback?.let { main.removeCallbacks(it) }
        stopFallback = null
        isStopping = false
        pendingStopCallbacks.clear()
    }
}
