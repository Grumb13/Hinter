package dev.grumb13.hinter.lib

import android.content.Context
import android.view.Surface
import dev.grumb13.hinter.Prefs
import dev.grumb13.hinter.services.ExtendService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt


/**
 * The app's registry of virtual displays (one per app) and the entry point for
 * creating, re-pointing and releasing them. The displays themselves live in the
 * Shizuku root process (see RootService / DisplayHelper).
 *
 * @author legendsayantan
 */
open class MediaCore {
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "mediacore-displays").apply { isDaemon = true }
    }

    var virtualDisplayIds: java.util.concurrent.ConcurrentHashMap<String, Int> = java.util.concurrent.ConcurrentHashMap()

    /**
     * Creates the virtual display for [packageName] (or re-points and resizes an
     * existing one). [densityDpi], when given, is used as-is; otherwise the
     * upstream density preference ([Prefs.densityScale]/[Prefs.densityAuto]) applies.
     * Lab 8: [displayName] is what reaches DisplayHelper (see [AwakeDisplayName]);
     * the display is still registered under [packageName].
     */
    fun setupVirtualDisplay(
        context: Context,
        packageName: String,
        surface: Surface,
        width: Int,
        height: Int,
        densityDpi: Int? = null,
        displayName: String = packageName
    ) {
        val density = densityDpi ?: run {
            val metrics = context.resources.displayMetrics
            val prefs = Prefs(context)
            computeDensityDpi(
                width = width,
                height = height,
                screenWidth = metrics.widthPixels,
                screenHeight = metrics.heightPixels,
                screenDensityDpi = metrics.densityDpi,
                densityScale = prefs.densityScale,
                densityAuto = prefs.densityAuto
            )
        }

        val existingDisplayId = virtualDisplayIds[packageName]
        if (existingDisplayId != null) {
            ExtendService.svc?.resizeVirtualDisplay(existingDisplayId, width, height, density)
            updateSurface(packageName, surface)
            return
        }

        // Pass the Parcelable Surface across IPC directly into the Shizuku process
        val displayId = ExtendService.svc?.createVirtualDisplay(
            displayName,
            width,
            height,
            density,
            surface
        ) ?: -1

        if (displayId != -1) {
            virtualDisplayIds[packageName] = displayId
            virtualDisplayReady(packageName, displayId)
        }
    }

    /**
     * Releases the display of [packageName]. The display is created without
     * DESTROY_CONTENT_ON_REMOVAL, so Android moves its app to the main screen.
     */
    fun fullScreen(packageName: String) {
        val savedDisplayId = virtualDisplayIds.remove(packageName) ?: return
        scheduleDestroy(savedDisplayId, 500)
    }

    fun stopVirtualDisplay(packageName: String) {
        // Capture and detach the displayId immediately before the 250 ms delay so a quick
        // re-add of the same package can never have its newly created display destroyed.
        val savedDisplayId = virtualDisplayIds.remove(packageName)
        appTaskToClear(packageName)
        if (savedDisplayId != null) {
            scheduleDestroy(savedDisplayId, 250)
        }
    }

    private fun scheduleDestroy(displayId: Int, delayMs: Long) {
        try {
            scheduler.schedule({
                try {
                    ExtendService.svc?.destroyVirtualDisplay(displayId)
                } catch (_: Throwable) {
                }
            }, delayMs, TimeUnit.MILLISECONDS)
        } catch (_: RejectedExecutionException) {
            // Scheduler is already shutting down.
        }
    }

    /** Graceful shutdown: stops accepting new tasks while letting pending display teardowns finish. */
    fun shutdown() {
        scheduler.shutdown()
    }

    /** Immediate shutdown: cancels queued delayed display teardowns (caller flushes via destroyAllVirtualDisplays). */
    fun shutdownNow() {
        scheduler.shutdownNow()
    }

    fun updateSurface(packageName: String, surface: Surface) {
        virtualDisplayIds[packageName]?.let {
            ExtendService.svc?.updateVirtualDisplaySurface(it, surface)
        } ?: throw RuntimeException("Virtual display for $packageName not found")
    }

    open fun virtualDisplayReady(packageName: String, displayID: Int) {}
    open fun appTaskToClear(packageName: String) {}

    companion object {
        @Volatile
        var mInstance: MediaCore? = null

        /**
         * Computes virtual display DPI in [Double] arithmetic so QHD+ dimensions
         * (e.g. 1440 * 3120 * 560 > Int.MAX_VALUE) never overflow to negative DPI.
         */
        internal fun computeDensityDpi(
            width: Int,
            height: Int,
            screenWidth: Int,
            screenHeight: Int,
            screenDensityDpi: Int,
            densityScale: Float,
            densityAuto: Boolean
        ): Int {
            val raw = if (densityAuto && screenWidth > 0 && screenHeight > 0) {
                val vdArea = width.toDouble() * height.toDouble()
                val screenArea = screenWidth.toDouble() * screenHeight.toDouble()
                (vdArea * screenDensityDpi.toDouble() * densityScale.toDouble()) / screenArea
            } else {
                screenDensityDpi.toDouble() * densityScale.toDouble()
            }
            return if (raw.isFinite()) raw.roundToInt().coerceAtLeast(1) else screenDensityDpi.coerceAtLeast(1)
        }
    }
}
