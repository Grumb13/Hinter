package dev.grumb13.hinter.bubble

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.view.Gravity
import android.util.Log
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.math.roundToInt

/** Shared helpers for the bubble's overlay windows. */
internal object OverlayWindows {

    /**
     * Explicit membership tracking so a window added and removed before its first
     * VSYNC (while [View.isAttachedToWindow] is still false) never becomes a zombie,
     * and a second [add] never crashes WindowManager with IllegalStateException.
     */
    private val added: MutableSet<View> = Collections.newSetFromMap(IdentityHashMap())

    fun isAdded(view: View): Boolean = synchronized(added) { view in added } || view.isAttachedToWindow

    /**
     * Layout params for an app overlay window positioned in raw screen
     * coordinates (x/y from the top-left of the display, under the system bars).
     */
    fun params(
        width: Int,
        height: Int,
        focusable: Boolean,
        touchable: Boolean = true
    ): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        if (!focusable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (!touchable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        return WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            @SuppressLint("RtlHardcoded")
            gravity = Gravity.TOP or Gravity.LEFT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    /** Full size of the main display in its current orientation (what a full-screen app gets). */
    fun screenSize(wm: WindowManager): Point {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.maximumWindowMetrics.bounds
            Point(b.width(), b.height())
        } else {
            val p = Point()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealSize(p)
            p
        }
    }

    /** System bars + display cutout insets of the main display in its current orientation. */
    fun systemInsets(wm: WindowManager, ctx: Context): Rect {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val i = wm.maximumWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            Rect(i.left, i.top, i.right, i.bottom)
        } else {
            Rect(0, ctx.dp(32), 0, ctx.dp(48))
        }
    }

    /** Adds [view]; returns null on success or the concrete reason it was refused. */
    fun add(wm: WindowManager, view: View, params: WindowManager.LayoutParams): String? {
        if (isAdded(view)) return null
        return try {
            wm.addView(view, params)
            synchronized(added) { added.add(view) }
            null
        } catch (e: Exception) {
            "${e.javaClass.simpleName}: ${e.message}"
        }
    }

    /** Removes [view]'s window; returns why that failed, or null (also when it was not added). */
    fun remove(wm: WindowManager, view: View): String? {
        val wasAdded = synchronized(added) { added.remove(view) }
        return try {
            if (wasAdded || view.isAttachedToWindow) wm.removeView(view)
            null
        } catch (e: Exception) {
            val why = "${e.javaClass.simpleName}: ${e.message}"
            Log.w("OverlayWindows", "removing a window failed: $why")
            why
        }
    }
}

internal fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()
internal fun Context.dpF(v: Float): Float = v * resources.displayMetrics.density
