package dev.grumb13.hinter

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Switch
import androidx.core.content.ContextCompat
import androidx.core.graphics.withScale
import dev.grumb13.hinter.bubble.cappedFontScale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * 1.6.7 (Marco's choice A): the big round on/off button on the Status tab. Off: grey.
 * On: a green ring that slowly turns and breathes, with one dot per app in the bubble
 * (amber while that app has a frame-rate limit). One tap asks [onToggle]; the owner
 * sets [isOn] from the real state, so a cancelled "Turn off?" leaves it on.
 *
 * Cost: while on, it redraws about 20 times a second, and only while it is on screen
 * and [animate] allows it (the look's animations and the phone's animator scale).
 */
class PowerOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onToggle: (() -> Unit)? = null

    var isOn = false
        set(value) {
            if (field == value) return
            field = value
            updateTicking()
            invalidate()
        }

    /** False with "Animations: Off" or the phone's animations off: the ring stands still. */
    var animate = true
        set(value) {
            if (field == value) return
            field = value
            updateTicking()
        }

    /** One entry per app in the bubble; true = it has a frame-rate limit now. */
    var dots: List<Boolean> = emptyList()
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val live = ContextCompat.getColor(context, R.color.live)
    private val capped = ContextCompat.getColor(context, R.color.status_capped)
    private val surface = ContextCompat.getColor(context, R.color.surface)
    private val track = ContextCompat.getColor(context, R.color.surface2)
    private val muted = ContextCompat.getColor(context, R.color.muted)

    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.12f
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotRim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val arc = RectF()
    private val spin = Matrix()
    private var sweep: SweepGradient? = null
    private var glow: RadialGradient? = null

    private var angle = 0f
    private var phase = 0f
    private var lastTick = 0L
    private var ticking = false
    private var shownNow = false

    private val tick = object : Runnable {
        override fun run() {
            if (!ticking) return
            val now = System.nanoTime()
            val dt = if (lastTick == 0L) 0f else ((now - lastTick) / 1e9f).coerceAtMost(0.2f)
            lastTick = now
            angle = (angle + dt * 360f / TURN_S) % 360f
            phase = (phase + dt / BREATHE_S) % 1f
            invalidate()
            postOnAnimationDelayed(this, FRAME_MS)
        }
    }

    init {
        isClickable = true
        isFocusable = true
        setOnClickListener { onToggle?.invoke() }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val cx = w / 2f
        val cy = h / 2f
        val r = radius()
        sweep = SweepGradient(cx, cy, intArrayOf(live, lighten(live), live, darken(live), live), null)
        glow = RadialGradient(cx, cy, r + dp(GLOW_DP), intArrayOf(withAlpha(live, 0x55), withAlpha(live, 0x22), Color.TRANSPARENT),
            floatArrayOf(r / (r + dp(GLOW_DP)), (r + dp(GLOW_DP) * 0.45f) / (r + dp(GLOW_DP)), 1f), Shader.TileMode.CLAMP)
    }

    private fun radius() = min(width, height) / 2f - dp(GLOW_DP)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val r = radius()
        if (r <= 0f) return
        val on = isOn && isEnabled
        val breathe = if (on && ticking) 1f + 0.025f * (0.5f - 0.5f * cos(2f * PI.toFloat() * phase)) else 1f
        if (on) {
            glowPaint.shader = glow
            canvas.drawCircle(cx, cy, r + dp(GLOW_DP), glowPaint)
        }
        canvas.withScale(breathe, breathe, cx, cy) {
            discPaint.color = surface
            canvas.drawCircle(cx, cy, r, discPaint)
            // The ring sits inside the disc's edge.
            val ringW = dp(9f)
            val ringR = r - dp(6f) - ringW / 2f
            ringPaint.strokeWidth = ringW
            ringPaint.shader = null
            ringPaint.color = track
            canvas.drawCircle(cx, cy, ringR, ringPaint)
            if (on) {
                spin.setRotate(angle, cx, cy)
                sweep?.setLocalMatrix(spin)
                ringPaint.shader = sweep
                canvas.drawCircle(cx, cy, ringR, ringPaint)
                ringPaint.shader = null
            }
            // Power glyph and the word under it.
            val ink = if (on) live else muted
            val g = r * 0.25f
            val gy = cy - r * 0.10f
            glyphPaint.color = ink
            glyphPaint.strokeWidth = dp(3.2f)
            arc.set(cx - g, gy - g, cx + g, gy + g)
            canvas.drawArc(arc, -50f, 280f, false, glyphPaint)
            canvas.drawLine(cx, gy - g * 1.25f, cx, gy - g * 0.15f, glyphPaint)
            textPaint.color = ink
            // 1.7.0 (U9): 14 sp at font scale 1.0 (radius * 0.15 gave 13.8 dp), following the
            // user's font scale up to 1.3x like the rest of the overlay instead of staying fixed.
            textPaint.textSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, 14f * cappedFontScale(resources.configuration.fontScale), resources.displayMetrics
            )
            canvas.drawText(context.getString(if (isOn) R.string.main_orb_on else R.string.main_orb_off), cx, gy + g + r * 0.30f, textPaint)
            // One dot per app on the ring, in the sidebar's colours.
            if (on) {
                val dotR = dp(6f)
                dotRim.strokeWidth = dp(2.5f)
                dotRim.color = surface
                dots.forEachIndexed { i, isCapped ->
                    val a = ((-90f + i * DOT_STEP_DEG) * PI / 180.0).toFloat()
                    val x = cx + ringR * cos(a)
                    val y = cy + ringR * sin(a)
                    dotPaint.color = if (isCapped) capped else live
                    canvas.drawCircle(x, y, dotR, dotPaint)
                    canvas.drawCircle(x, y, dotR, dotRim)
                }
            }
        }
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.45f
        updateTicking()
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        shownNow = isShown
        updateTicking()
    }

    override fun onDetachedFromWindow() {
        shownNow = false
        updateTicking()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        shownNow = isVisible
        updateTicking()
    }

    private fun updateTicking() {
        val want = isOn && isEnabled && animate && shownNow && isAttachedToWindow
        if (want == ticking) return
        ticking = want
        removeCallbacks(tick)
        if (want) {
            lastTick = 0L
            postOnAnimation(tick)
        } else {
            phase = 0f
            invalidate()
        }
    }

    override fun getAccessibilityClassName(): CharSequence = Switch::class.java.name

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isCheckable = true
        @Suppress("DEPRECATION") // Boolean setter also supports API 29–35.
        info.isChecked = isOn
    }

    private fun withAlpha(c: Int, a: Int) = (c and 0x00FFFFFF) or (a shl 24)

    private fun lighten(c: Int): Int {
        fun ch(v: Int) = v + ((255 - v) * 0.45f).toInt()
        return Color.argb(255, ch(Color.red(c)), ch(Color.green(c)), ch(Color.blue(c)))
    }

    private fun darken(c: Int): Int = Color.argb(255, (Color.red(c) * 0.75f).toInt(), (Color.green(c) * 0.75f).toInt(), (Color.blue(c) * 0.75f).toInt())

    companion object {
        const val TURN_S = 14f
        const val BREATHE_S = 3.2f
        /** About 20 frames a second: the ring turns slowly, so more would only cost power. */
        const val FRAME_MS = 50L
        const val GLOW_DP = 14f
        const val DOT_STEP_DEG = 26f
    }
}
