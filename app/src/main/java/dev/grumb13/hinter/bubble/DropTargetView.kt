package dev.grumb13.hinter.bubble

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PointF
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import dev.grumb13.hinter.R

/**
 * The drop target at the bottom centre while a bubble is dragged. Dropping an
 * app here minimizes it: it goes to the main screen in the background, like
 * Hide in the dock; it never closes an app. For the empty collapsed bubble the
 * target turns the bubble off instead.
 */
@SuppressLint("ViewConstructor")
class DropTargetView(ctx: Context) : FrameLayout(ctx) {

    private var palette = Palette.graphite(true)
    private var look = LookSettings()
    private var turnOff = false

    private val fade = View(ctx).apply { setBackgroundResource(R.drawable.bg_bottom_fade) }
    private val circleSize = ctx.dp(64)
    private val loc = IntArray(2)
    private val centre = PointF()
    private val circle = FrameLayout(ctx).apply { setBackgroundResource(R.drawable.bg_drop_target) }
    private val iconView = ImageView(ctx)
    private val label = TextView(ctx).apply {
        setTextColor(ContextCompat.getColor(ctx, R.color.on_scrim))
        typeface = Typeface.DEFAULT_BOLD
        textSize = 13f
        gravity = Gravity.CENTER
    }

    var magnetized = false
        set(value) {
            if (field == value) return
            field = value
            val s = if (value) 1.25f else 1f
            circle.animate().scaleX(s).scaleY(s).setDuration(look.anim.durationMillis(120L)).start()
            if (value) {
                LookAndroid.tick(this, look)
            }
        }

    init {
        clipChildren = false
        addView(fade, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        circle.addView(iconView, LayoutParams(ctx.dp(28), ctx.dp(28), Gravity.CENTER))
        addView(circle, LayoutParams(circleSize, circleSize, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = ctx.dp(84)
        })
        addView(label, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = ctx.dp(56)
        })
        alpha = 0f
        visibility = GONE
        setMode(turnOff = false)
    }

    fun setMode(turnOff: Boolean) {
        this.turnOff = turnOff
        if (turnOff) {
            iconView.setImageResource(R.drawable.ic_power)
            label.setText(R.string.bubble_turn_off)
        } else {
            iconView.setImageResource(R.drawable.ic_to_background)
            iconView.setColorFilter(ContextCompat.getColor(context, R.color.on_scrim))
            label.setText(R.string.bubble_minimize)
        }
        if (turnOff) iconView.setColorFilter(palette.close)
        // Drawn here instead of tinting bg_drop_target: backgroundTintList also tints the
        // white ring away. The label sits on the dark scrim in every theme, so it keeps
        // the high-contrast on_scrim colour.
        circle.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(ColorUtils.setAlphaComponent(if (turnOff) palette.tile else palette.accent, 0x33))
            setStroke(context.dp(2), ContextCompat.getColor(context, R.color.on_scrim))
        }
        label.setTextColor(ContextCompat.getColor(context, R.color.on_scrim))
    }

    /**
     * Anchors the fade scrim cleanly to the physical bottom edge while keeping
     * [circle] and [label] above [bottomInsetPx] and inside short landscape screens.
     * Returns the desired height for this DropTargetView.
     */
    fun applyBottomInset(bottomInsetPx: Int, maxContainerHeightPx: Int): Int {
        val safeInset = bottomInsetPx.coerceAtLeast(0)
        val shortScreen = maxContainerHeightPx < context.dp(500)
        val labelMargin = safeInset + context.dp(if (shortScreen) 18 else 42)
        val circleMargin = labelMargin + context.dp(28)
        (label.layoutParams as LayoutParams).let { lp ->
            if (lp.bottomMargin != labelMargin) {
                lp.bottomMargin = labelMargin
                label.layoutParams = lp
            }
        }
        (circle.layoutParams as LayoutParams).let { lp ->
            if (lp.bottomMargin != circleMargin) {
                lp.bottomMargin = circleMargin
                circle.layoutParams = lp
            }
        }
        val minNeeded = circleMargin + circleSize + context.dp(28)
        val preferred = maxOf(context.dp(220) + safeInset, minNeeded)
        return minOf(preferred, maxOf(minNeeded, maxContainerHeightPx / 2)).coerceAtMost(maxContainerHeightPx)
    }

    /** Applies the current look to the transient drag target. */
    fun applyLook(s: LookSettings, p: Palette) {
        look = s
        palette = p
        fade.backgroundTintList = ColorStateList.valueOf(p.scrim)
        setMode(turnOff)
    }

    fun appear() {
        magnetized = false
        circle.scaleX = 1f; circle.scaleY = 1f
        // Cancel first: a running disappear() then never gets to hide it again.
        animate().cancel()
        visibility = VISIBLE
        animate().alpha(1f).setDuration(look.anim.durationMillis(150L)).start()
    }

    fun disappear() {
        magnetized = false
        animate().cancel()
        animate().alpha(0f).setDuration(look.anim.durationMillis(150L)).withEndAction { visibility = GONE }.start()
    }

    /** Cancels the fade and hides the target at once, leaving no animation running. */
    fun hideNow() {
        magnetized = false
        animate().cancel()
        alpha = 0f
        visibility = GONE
    }

    /** Centre of the target circle in screen pixels, or null before layout. */
    fun targetCentre(): PointF? {
        if (circle.width == 0 || !isAttachedToWindow) return null
        circle.getLocationOnScreen(loc)
        // getLocationOnScreen includes the current scale; use the unscaled centre.
        centre.set(loc[0] + circle.width * circle.scaleX / 2f, loc[1] + circle.height * circle.scaleY / 2f)
        return centre
    }
}
