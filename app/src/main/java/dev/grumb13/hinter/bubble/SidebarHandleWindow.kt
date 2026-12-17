package dev.grumb13.hinter.bubble

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.OvershootInterpolator
import dev.grumb13.hinter.R
import kotlin.math.abs

/**
 * Lab 8: the collapsed sidebar - a slim black handle in the screen edge
 * (notes §37) with one coloured stripe per app (its ring colour). Swipe inward
 * to open the bar; drag it up or down to move it while unlocked.
 *
 * Lab 9: its look and feel follow [LookSettings] (length, thickness, grip
 * zone, corners, colour, stripe plan, dimming, lock, swipe distance,
 * haptics) and it keeps its own height in landscape.
 *
 * Android's Back gesture is excluded only on the handle itself. An overlay
 * may exclude at most 200 dp per edge, and only where it is touchable
 * (DisplayContent.java:6274-6314, WindowManagerConstants.java:81). The
 * window is at most 120 + 10 + 24 = 154 dp tall.
 */
@SuppressLint("ClickableViewAccessibility", "ViewConstructor")
class SidebarHandleWindow(
    private val ctx: Context,
    private val wm: WindowManager,
    private val listener: Listener
) {
    interface Listener {
        fun onHandleOpen()

        /** The handle was dragged; [centreFraction] = its centre's height on the screen, 0..1, in [landscape] or not. */
        fun onHandleMoved(centreFraction: Float, landscape: Boolean)
    }

    private val density = ctx.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val padY = ctx.dp(12)

    private var look = LookSettings()
    private var tabW = ctx.dp(look.handleThickDp)
    private var bodyH = ctx.dp(look.handleLenDp)
    private var winW = ctx.dp(look.gripDp)
    private val drawable = HandleDrawable(density)
    private val flare get() = drawable.flarePx.toInt()
    private val tabH get() = bodyH + 2 * flare
    private val winH get() = tabH + 2 * padY
    private var openPx = slop

    var onRight = true
        set(v) {
            field = v
            drawable.onRight = v
            view.contentDescription = ctx.getString(R.string.sidebar_handle)
            view.updateDrawableBounds()
            view.invalidate()
        }

    /** The handle's centre, as a part of the screen height (portrait). */
    var centreFraction = 0.45f

    /** Lab 9: the same in landscape; NaN = as in portrait. */
    var centreLandscape = Float.NaN

    var lastError: String? = null
        private set

    val isShowing: Boolean get() = OverlayWindows.isAdded(view)

    private val view = HandleView(ctx)

    private val params: WindowManager.LayoutParams =
        OverlayWindows.params(winW, winH, focusable = false)

    private val dimNow = Runnable {
        if (look.dim && isShowing && !dragging && downAt == null) {
            view.animate().alpha(LookSettings.DIM_ALPHA).setDuration(look.anim.durationMillis(400L)).start()
        }
    }

    init {
        view.contentDescription = ctx.getString(R.string.sidebar_handle)
        drawable.callback = view
        setupTouch()
    }

    /** Lab 9: applies the look; the window resizes and moves at once when shown. */
    fun applyLook(s: LookSettings, p: Palette) {
        look = s
        tabW = ctx.dp(s.handleThickDp)
        bodyH = ctx.dp(s.handleLenDp)
        winW = maxOf(ctx.dp(s.gripDp), tabW)
        openPx = LookRules.openDistancePx(s, density, slop)
        drawable.setLook(p.barFill, s.corners.handleDp)
        params.width = winW
        params.height = winH
        view.updateDrawableBounds()
        view.requestLayout()
        view.invalidate()
        if (isShowing) {
            place()
            updateLayout()
            wake()
        }
    }

    /** Diagnosis lines for the log (set by the controller). */
    var trace: ((String) -> Unit)? = null
    private var updateFailLogged = false

    /** Applies [params] to the live window; a failure is logged once per showing (drags call this a lot). */
    private fun updateLayout() {
        try {
            wm.updateViewLayout(view, params)
        } catch (e: Exception) {
            if (!updateFailLogged) {
                updateFailLogged = true
                trace?.invoke("sidebar handle not updated: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    fun show(): Boolean {
        if (isShowing) return true
        updateFailLogged = false
        place()
        view.animate().cancel()
        view.alpha = 1f
        view.scaleX = 1f
        lastError = OverlayWindows.add(wm, view, params)
        if (lastError == null) wake()
        return lastError == null
    }

    fun hide() {
        cancelGesture()
        view.animate().cancel()
        view.removeCallbacks(dimNow)
        view.removeCallbacks(longPressAction)
        view.scaleX = 1f
        OverlayWindows.remove(wm, view)
    }

    /** Re-places it after a rotation or a size change (also updates cached coords while collapsed). */
    fun reclamp() {
        place()
        if (!isShowing) return
        updateLayout()
    }

    /** The visible tab in screen pixels (the expanded window opens from and closes into it). */
    fun box(): Box {
        val left = if (onRight) params.x + winW - tabW else params.x
        return Box(left.toFloat(), (params.y + padY).toFloat(), tabW.toFloat(), tabH.toFloat())
    }

    /** The handle's centre on the screen, y in pixels. */
    fun centreY(): Int = params.y + winH / 2

    /** Lab 9: the stripe(s) or dots, already decided by the look ([LookRules.stripes]). */
    fun setStripes(plan: StripePlan) {
        if (drawable.plan == plan) return
        drawable.plan = plan
        view.invalidate()
    }

    /** A little bounce as the bar lands back in the edge. */
    fun pop() {
        view.animate().cancel()
        view.alpha = 1f
        view.pivotX = if (onRight) winW.toFloat() else 0f
        view.scaleX = 1.8f
        view.animate().scaleX(1f).setDuration(look.anim.durationMillis(320L)).setInterpolator(OvershootInterpolator(2.2f)).start()
        wake()
    }

    /** Ends a drag cut off by the screen turning off. */
    fun cancelGesture() {
        view.removeCallbacks(longPressAction)
        if (dragging) {
            view.animate().cancel()
            view.scaleX = 1f
        }
        dragging = false
        downAt = null
        dragScreen = null
        dragInsets = null
    }

    /** Lab 9: full strength again; dims after a while when that is on. */
    private fun wake() {
        view.removeCallbacks(dimNow)
        if (view.alpha < 1f) view.animate().alpha(1f).setDuration(look.anim.durationMillis(150L)).start()
        if (look.dim) view.postDelayed(dimNow, LookSettings.DIM_AFTER_MS)
    }

    private fun landscape(screen: android.graphics.Point) = screen.x > screen.y

    private fun place() {
        val screen = OverlayWindows.screenSize(wm)
        val insets = OverlayWindows.systemInsets(wm, ctx)
        val c = if (landscape(screen) && !centreLandscape.isNaN()) centreLandscape else centreFraction
        params.x = if (onRight) (screen.x - insets.right - winW).coerceAtLeast(insets.left) else insets.left
        params.y = clampY((c * screen.y).toInt() - winH / 2, screen.y, insets)
    }

    private fun clampY(y: Int, screenH: Int, insets: Rect = OverlayWindows.systemInsets(wm, ctx)): Int {
        val margin = ctx.dp(16)
        val top = insets.top + margin
        val bottom = screenH - insets.bottom - margin - winH
        return y.coerceIn(top, maxOf(top, bottom))
    }

    // ---- touch --------------------------------------------------------------

    private var downAt: Pair<Float, Float>? = null
    private var startY = 0
    private var dragging = false
    private var dragScreen: android.graphics.Point? = null
    private var dragInsets: Rect? = null

    private val longPressAction = Runnable {
        if (downAt == null || dragging || !isShowing) return@Runnable
        when (LookRules.effectiveLongPress(look)) {
            HandleLongPress.MOVE -> {
                dragging = true
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                view.pivotX = if (onRight) winW.toFloat() else 0f
                view.animate().scaleX(1.35f).setDuration(look.anim.durationMillis(120L)).start()
            }
            HandleLongPress.OPEN -> {
                downAt = null
                dragScreen = null
                open()
            }
            HandleLongPress.OFF -> Unit
        }
    }

    private fun open() {
        LookAndroid.tick(view, look)
        listener.onHandleOpen()
    }

    private fun setupTouch() {
        view.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downAt = e.rawX to e.rawY
                    startY = params.y
                    dragging = false
                    dragScreen = OverlayWindows.screenSize(wm)
                    dragInsets = OverlayWindows.systemInsets(wm, ctx)
                    view.removeCallbacks(dimNow)
                    view.removeCallbacks(longPressAction)
                    view.animate().cancel()
                    view.alpha = 1f
                    view.scaleX = 1f
                    if (LookRules.effectiveLongPress(look) != HandleLongPress.OFF) {
                        view.postDelayed(longPressAction, LONG_PRESS_MS)
                    }
                }

                MotionEvent.ACTION_MOVE -> {
                    val d = downAt ?: return@setOnTouchListener true
                    val dx = e.rawX - d.first
                    val dy = e.rawY - d.second
                    if (!dragging) {
                        if (abs(dx) > slop || abs(dy) > slop) {
                            view.removeCallbacks(longPressAction)
                        }
                        if (LookRules.shouldOpenHandle(onRight, dx, dy, openPx)) {
                            // Swiped in far enough: open at once.
                            view.removeCallbacks(longPressAction)
                            downAt = null
                            dragScreen = null
                            dragInsets = null
                            open()
                            return@setOnTouchListener true
                        }
                    } else {
                        val screen = dragScreen ?: OverlayWindows.screenSize(wm).also { dragScreen = it }
                        val insets = dragInsets ?: OverlayWindows.systemInsets(wm, ctx).also { dragInsets = it }
                        params.y = clampY(startY + dy.toInt(), screen.y, insets)
                        updateLayout()
                    }
                }

                MotionEvent.ACTION_UP -> {
                    view.removeCallbacks(longPressAction)
                    downAt = null
                    val screen = dragScreen ?: OverlayWindows.screenSize(wm)
                    dragScreen = null
                    dragInsets = null
                    if (dragging) {
                        dragging = false
                        view.pivotX = if (onRight) winW.toFloat() else 0f
                        view.animate().scaleX(1f).setDuration(look.anim.durationMillis(140L)).start()
                        val c = (params.y + winH / 2f) / screen.y
                        val land = landscape(screen)
                        if (land) centreLandscape = c else centreFraction = c
                        listener.onHandleMoved(c, land)
                    }
                    wake()
                }

                MotionEvent.ACTION_CANCEL -> {
                    cancelGesture()
                    wake()
                }
            }
            true
        }
    }

    // ---- drawing ------------------------------------------------------------

    private inner class HandleView(c: Context) : View(c) {
        private val exclusion = Rect()

        init {
            isFocusable = true
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.isClickable = true
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
                }

                override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                    if (action == AccessibilityNodeInfo.ACTION_CLICK) {
                        open()
                        return true
                    }
                    return super.performAccessibilityAction(host, action, args)
                }
            }
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            updateDrawableBounds()
            // No Back gesture on the handle - only there (see the class comment).
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                exclusion.set(0, 0, width, height)
                systemGestureExclusionRects = listOf(exclusion)
            }
        }

        fun updateDrawableBounds() {
            val w = if (width > 0) width else winW
            val l = if (onRight) w - tabW else 0
            drawable.setBounds(l, padY, l + tabW, padY + tabH)
        }

        override fun draw(canvas: Canvas) {
            drawable.draw(canvas)
        }
    }

    companion object {
        /** Lab 8's defaults (now in [LookSettings]). */
        const val TAB_W_DP = 10
        const val BODY_H_DP = 72
        const val WIN_W_DP = 30
        /** Hold duration before the handle enters move mode or fires the configured long-press action. */
        const val LONG_PRESS_MS = 340L
    }
}
