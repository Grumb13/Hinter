package dev.grumb13.hinter.bubble

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import dev.grumb13.hinter.R

/**
 * Lab 8: one app in the sidebar - its icon inside a ring that shows how it
 * runs ([RingState]: green = full speed, yellow = 30 fps limit, grey dashed =
 * asleep; the filled part = fps / refresh rate), a short label under it and a
 * moon badge when anti-sleep is on for it.
 *
 * Lab 9: colours, ring size and label come from [LookSettings]/[Palette]
 * ([applyLook]); [showLabel] = false leaves the label out (the app's home list).
 */
@SuppressLint("ViewConstructor")
class SidebarAppView(
    ctx: Context,
    icon: Drawable?,
    private val baseDescription: String,
    private val appName: String = "",
    private val showLabel: Boolean = true
) : FrameLayout(ctx) {

    private var look = LookSettings()
    private var palette = Palette.graphite(true)

    var ringSize = ctx.dp(look.iconSize.ringDp)
        private set
    private var iconSize = ctx.dp(look.iconSize.iconDp)
    private val stroke = ctx.dpF(2.5f)

    private val iconView = ImageView(ctx).apply {
        setBackgroundResource(R.drawable.bg_app_bubble)
        setImageDrawable(icon)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }
        clipToOutline = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val label = TextView(ctx).apply {
        textSize = 10f
        paint.isFakeBoldText = true
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val badgeBg = GradientDrawable().apply { shape = GradientDrawable.OVAL }
    private val badge = ImageView(ctx).apply {
        setImageResource(R.drawable.ic_moon)
        background = badgeBg
        val p = ctx.dp(3)
        setPadding(p, p, p, p)
        visibility = View.GONE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
    }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        strokeCap = Paint.Cap.ROUND
    }
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dpF(1.5f)
    }
    private val dash = DashPathEffect(floatArrayOf(ctx.dpF(3f), ctx.dpF(3.4f)), 0f)
    private val oval = RectF()
    private var state: RingState? = null

    // 1.6.7: a small dot at the ring's top right while the app has own choices in its menu.
    private val ownDot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ownRim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    /** 1.6.7: the app has own frame-rate choices (its menu), shown as a dot on the ring. */
    var ownChoices = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    init {
        clipChildren = false
        contentDescription = baseDescription
        addView(iconView, LayoutParams(iconSize, iconSize, Gravity.CENTER_HORIZONTAL or Gravity.TOP))
        if (showLabel) addView(label, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            bottomMargin = ctx.dp(4)
        })
        val b = ctx.dp(15)
        @SuppressLint("RtlHardcoded")
        addView(badge, LayoutParams(b, b, Gravity.TOP or Gravity.LEFT))
        applyLook(look, palette)
    }

    /** Lab 9: the look's ring size and colours. The parent sizes the view with [heightPx]. */
    fun applyLook(s: LookSettings, p: Palette) {
        look = s
        palette = p
        ringSize = context.dp(s.iconSize.ringDp)
        iconSize = context.dp(s.iconSize.iconDp)
        (iconView.layoutParams as LayoutParams).apply {
            width = iconSize
            height = iconSize
            topMargin = (ringSize - iconSize) / 2
            iconView.layoutParams = this
        }
        (badge.layoutParams as LayoutParams).apply {
            topMargin = ringSize - height + context.dp(1)
            badge.layoutParams = this
        }
        label.setTextColor(p.text)
        // 1.7.0 (U9): was 8.5/9.5 sp - too small to read on a phone.
        label.textSize = if (s.iconSize == IconSize.S) 10f else 10.5f
        badge.setColorFilter(p.ink)
        badgeBg.setColor(p.accent)
        badgeBg.setStroke(context.dp(2), p.bar)
        track.color = p.track
        outline.color = p.accent
        ownDot.color = p.capped
        ownRim.color = p.bar
        ownRim.strokeWidth = context.dpF(2f)
        setRing(state, force = true)
    }

    /** The view's full height for the look: ring plus label (grows with font scale). */
    fun heightPx(): Int {
        if (!showLabel) return ringSize
        // Reserve a stable line even between FPS samples, not for unlabelled icons.
        val awakeGap = if (state?.awake == true) context.dp(3) else 0
        if (!look.showFps && !look.names && label.text.isEmpty()) {
            return maxOf(context.dp(48), ringSize + awakeGap)
        }
        val fm = label.paint.fontMetricsInt
        val labelH = maxOf(context.dp(LABEL_DP), fm.descent - fm.ascent + context.dp(2))
        return ringSize + labelH + context.dp(4) + awakeGap
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val cx = width / 2
        val bw = badge.width
        if (bw > 0) {
            val left = cx + ringSize / 2 - bw + context.dp(2)
            badge.layout(left, badge.top, left + bw, badge.top + badge.height)
        }
    }

    /** Shows [s]; skips redundant text/a11y/draw work when the ring state is unchanged. */
    fun setRing(s: RingState?, force: Boolean = false) {
        if (!force && s == state && label.text.isNotEmpty() == (LookRules.label(s, look, appName) != RingLabel.NONE)) return
        state = s
        badge.visibility = if (s?.awake == true) View.VISIBLE else View.GONE
        label.text = when (LookRules.label(s, look, appName)) {
            RingLabel.NONE -> ""
            RingLabel.SHOWN -> context.getString(R.string.sidebar_ring_shown)
            RingLabel.ASLEEP -> context.getString(R.string.sidebar_ring_asleep)
            RingLabel.STUCK -> context.getString(R.string.sidebar_ring_stalled)
            RingLabel.FPS -> context.getString(R.string.sidebar_ring_fps, s?.fps ?: 0)
            RingLabel.NAME -> appName
        }
        updateAccessibility(s)
        invalidate()
    }

    private fun updateAccessibility(s: RingState?) {
        val status = if (s == null) null else buildString {
            val primary = when {
                s.kind == RingKind.STALLED -> context.getString(R.string.sidebar_ring_stalled)
                s.kind == RingKind.ASLEEP -> context.getString(R.string.sidebar_ring_asleep)
                s.kind == RingKind.SHOWN -> context.getString(R.string.sidebar_ring_shown)
                s.fps != null -> context.getString(R.string.sidebar_ring_fps, s.fps)
                else -> null
            }
            if (!primary.isNullOrEmpty()) append(primary)
            if (s.awake) {
                if (isNotEmpty()) append(", ")
                append(context.getString(R.string.awake_channel))
            }
        }.ifEmpty { null }
        val name = appName.ifBlank { baseDescription }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            contentDescription = name
            stateDescription = status
        } else {
            contentDescription = if (status == null) baseDescription else "$name, $status"
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        val s = state
        val cx = width / 2f
        val cy = ringSize / 2f
        val rad = ringSize / 2f - stroke / 2f - 0.5f
        oval.set(cx - rad, cy - rad, cx + rad, cy + rad)
        if (s != null) {
            if (s.kind == RingKind.ASLEEP) {
                arc.pathEffect = dash
                arc.color = palette.asleep
                canvas.drawOval(oval, arc)
            } else {
                arc.pathEffect = null
                arc.color = palette.ring(s.kind)
                canvas.drawOval(oval, track)
                canvas.drawArc(oval, -90f, 360f * LookRules.fill(s, look), false, arc)
            }
        } else {
            canvas.drawOval(oval, track)
        }
        super.dispatchDraw(canvas)
        if (s?.kind == RingKind.SHOWN) {
            val ir = iconSize / 2f + context.dpF(1.5f)
            canvas.drawCircle(cx, cy, ir, outline)
        }
        if (ownChoices) {
            // On the ring at 45 degrees (top right), clear of the moon badge at the bottom.
            val d = rad * 0.7071f
            val r = context.dpF(4f)
            canvas.drawCircle(cx + d, cy - d, r, ownDot)
            canvas.drawCircle(cx + d, cy - d, r, ownRim)
        }
    }

    companion object {
        /** Lab 8's sizes (the default [IconSize.M]). */
        const val RING_DP = 46
        const val ICON_DP = 34
        const val LABEL_DP = 12

        /** The view's full height: ring plus label (lab 8). */
        const val HEIGHT_DP = RING_DP + LABEL_DP
    }
}
