package dev.grumb13.hinter.bubble

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * Lab 9: the collapsed sidebar's handle - the edge tab ([EdgeTabDrawable])
 * with its stripe(s) or dots ([StripePlan]). Shared by the real handle and
 * the settings page's preview, so both look the same. [density] = px per dp.
 */
class HandleDrawable(private val density: Float) : Drawable() {
    private val flare = 5f * density
    val tab = EdgeTabDrawable(0xFF000000.toInt(), flare, 5f * density)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var drawableAlpha = 255

    var plan: StripePlan = StripePlan.NONE
        set(v) {
            field = v
            invalidateSelf()
        }

    var onRight: Boolean
        get() = tab.onRight
        set(v) {
            tab.onRight = v
            invalidateSelf()
        }

    /** The flare above and below the body, px (part of the bounds' height). */
    val flarePx: Float get() = flare

    fun setLook(fill: Int, cornerDp: Float) {
        tab.setLook(fill, cornerDp * density)
        invalidateSelf()
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        tab.bounds = bounds
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        tab.draw(canvas)
        val colors = plan.colors
        if (colors.isEmpty()) return
        val w = b.width().toFloat()
        val sw = (2.5f * density).coerceAtMost(w / 3f)
        val inset = (4f * density).coerceAtMost(w / 2f - sw / 2f)
        val x = if (onRight) b.right - inset - sw / 2f else b.left + inset + sw / 2f
        val top = b.top + flare + 9f * density
        val bottom = b.bottom - flare - 9f * density
        if (bottom <= top) return
        if (plan.dots) {
            val step = (bottom - top) / (colors.size + 1)
            val r = 2.3f * density
            colors.forEachIndexed { i, c ->
                paint.color = modulateAlpha(c)
                canvas.drawCircle(x, top + step * (i + 1), r, paint)
            }
            return
        }
        val gap = 3f * density
        val each = ((bottom - top) - gap * (colors.size - 1)) / colors.size
        if (each <= 0f) return
        colors.forEachIndexed { i, c ->
            val y = top + i * (each + gap)
            rect.set(x - sw / 2f, y, x + sw / 2f, y + each)
            paint.color = modulateAlpha(c)
            canvas.drawRoundRect(rect, sw / 2f, sw / 2f, paint)
        }
    }

    private fun modulateAlpha(color: Int): Int {
        val baseA = (color ushr 24) and 0xFF
        val effectiveA = (baseA * drawableAlpha + 127) / 255
        return withAlpha(color, effectiveA)
    }

    override fun setAlpha(alpha: Int) {
        drawableAlpha = alpha.coerceIn(0, 255)
        tab.alpha = drawableAlpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        tab.colorFilter = colorFilter
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
