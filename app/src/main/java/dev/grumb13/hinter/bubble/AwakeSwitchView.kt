package dev.grumb13.hinter.bubble

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.widget.Switch
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import dev.grumb13.hinter.R
import kotlin.math.roundToInt

/**
 * Concept B "Awake" action column in the Labeled Action Dock:
 * Renders the crescent moon inside a 44x28 dp capsule that illuminates smoothly
 * with an accent-tinted glow fill and border when enabled, above a matching "Awake" label.
 */
@SuppressLint("ViewConstructor")
class AwakeSwitchView(ctx: Context, onToggle: () -> Unit) : View(ctx) {
    private val pillW = ctx.dpF(42f)
    private val pillH = ctx.dpF(28f)
    private val iconSizePx = ctx.dpF(20f)
    private val labelText = ctx.getString(R.string.dock_label_awake)
    private val moon = ContextCompat.getDrawable(ctx, R.drawable.ic_moon)!!.mutate()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dpF(1.35f)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        // 1.7.0 (U9): follows the user's font scale like the other overlay labels (capped at 1.3).
        textSize = ctx.dpF(10f) * cappedFontScale(ctx.resources.configuration.fontScale)
    }
    private val rect = RectF()
    private val rippleMask = GradientDrawable().apply {
        setColor(0xFFFFFFFF.toInt())
        cornerRadius = ctx.dpF(14f)
    }

    private var onFill = 0x385FD38D
    private var onStroke = 0xFF5FD38D.toInt()
    private var onIcon = 0xFF5FD38D.toInt()
    private var offIcon = ContextCompat.getColor(ctx, R.color.sidebar_text)
    private var offLabel = withAlpha(offIcon, 0xD8)
    private var rippleColor = 0x33FFFFFF
    private var animSpeed = AnimSpeed.NORMAL

    /** Applies the current look's colours and animation speed. */
    fun applyLook(s: LookSettings, p: Palette) {
        animSpeed = s.anim
        applyPalette(p)
    }

    /** Applies the palette: on = glowing accent capsule + accent moon/label; off = crisp icon + label. */
    fun applyPalette(p: Palette) {
        fun contrast(fg: Int, bg: Int): Float {
            val l1 = luminance(fg)
            val l2 = luminance(bg)
            return (maxOf(l1, l2) + 0.05f) / (minOf(l1, l2) + 0.05f)
        }
        val candidate = if (p.accent == p.text) p.live else p.accent
        val activeColor = when {
            contrast(candidate, p.dock) >= 3.0f -> candidate
            contrast(p.live, p.dock) >= 3.0f -> p.live
            else -> contrastInk(p.dock)
        }
        onFill = withAlpha(activeColor, 0x36)
        onStroke = withAlpha(activeColor, 0xCC)
        onIcon = activeColor
        offIcon = p.text
        offLabel = withAlpha(p.text, 0xD8)
        rippleColor = p.ripple
        background = RippleDrawable(ColorStateList.valueOf(rippleColor), null, rippleMask)
        invalidate()
    }

    /** 0 = off, 1 = on; animated smoothly between states. */
    private var pos = 0f
    private var anim: ValueAnimator? = null
    private var lastMoonTint = Int.MIN_VALUE

    var isOn = false
        private set

    init {
        isClickable = true
        isFocusable = true
        contentDescription = ctx.getString(R.string.bubble_awake)
        tooltipText = contentDescription
        background = RippleDrawable(ColorStateList.valueOf(rippleColor), null, rippleMask)
        setOnClickListener { onToggle() }
        describe()
    }

    /** Sets the toggle; [animate] cross-fades the glowing capsule, moon, and label smoothly. */
    fun setOn(on: Boolean, animate: Boolean) {
        val target = if (on) 1f else 0f
        isOn = on
        isSelected = on
        describe()
        anim?.cancel()
        if (!animate || !isAttachedToWindow || animSpeed == AnimSpeed.OFF) {
            pos = target
            invalidate()
            return
        }
        anim = ValueAnimator.ofFloat(pos, target).apply {
            duration = animSpeed.durationMillis(SLIDE_MS)
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                pos = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (anim === animation) anim = null
                }
            })
            start()
        }
    }

    private fun describe() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            stateDescription = context.getString(if (isOn) R.string.bubble_awake_on else R.string.bubble_awake_off)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val iconCy = height * 0.38f
        val halfW = pillW / 2f
        val halfH = pillH / 2f
        rect.set(cx - halfW, iconCy - halfH, cx + halfW, iconCy + halfH)
        if (pos > 0.01f) {
            fillPaint.color = withAlpha(onFill, ((onFill ushr 24) * pos).roundToInt())
            canvas.drawRoundRect(rect, halfH, halfH, fillPaint)
            strokePaint.color = withAlpha(onStroke, ((onStroke ushr 24) * pos).roundToInt())
            canvas.drawRoundRect(rect, halfH, halfH, strokePaint)
        }

        val halfIcon = iconSizePx / 2f
        moon.setBounds(
            (cx - halfIcon).toInt(),
            (iconCy - halfIcon).toInt(),
            (cx + halfIcon).toInt(),
            (iconCy + halfIcon).toInt()
        )
        val moonTint = ColorUtils.blendARGB(offIcon, onIcon, pos)
        if (moonTint != lastMoonTint) {
            lastMoonTint = moonTint
            moon.setTint(moonTint)
        }
        moon.draw(canvas)

        textPaint.color = ColorUtils.blendARGB(offLabel, onIcon, pos)
        val labelY = height * 0.765f - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(labelText, cx, labelY, textPaint)
    }

    // isChecked (boolean) is deprecated on Android 16 for a tri-state, but works everywhere.
    @Suppress("DEPRECATION")
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = Switch::class.java.name
        info.isCheckable = true
        info.isChecked = isOn
    }

    override fun onDetachedFromWindow() {
        anim?.cancel()
        super.onDetachedFromWindow()
    }

    private companion object {
        const val SLIDE_MS = 180L
    }
}
