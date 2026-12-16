package dev.grumb13.hinter.bubble

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * Lab 8: the black "island" that grows out of the screen edge (sidebar
 * mockup, notes §37): a body with rounded inner corners ([corner]) and
 * concave flares ([flare]) where it meets the edge, above and below the body.
 * The bounds include the flares: the body runs from [flare] to height - [flare].
 * Drawn against the right edge; [onRight] = false mirrors it to the left.
 * Lab 9: colour and corner can change ([setLook]).
 */
class EdgeTabDrawable(
    color: Int,
    private val flare: Float,
    private var corner: Float,
    var onRight: Boolean = true
) : Drawable() {

    private var baseColor: Int = color
    private var drawableAlpha: Int = 255

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.FILL
    }
    private val path = Path()
    private val oval = RectF()

    /** Lab 9: the fill colour (with its own alpha: the see-through setting) and the inner corner, px. */
    fun setLook(color: Int, cornerPx: Float) {
        baseColor = color
        applyModulatedColor()
        if (corner != cornerPx) {
            corner = cornerPx
            rebuildPath(bounds)
        }
        invalidateSelf()
    }

    private fun applyModulatedColor() {
        val baseA = (baseColor ushr 24) and 0xFF
        val effectiveA = (baseA * drawableAlpha + 127) / 255
        paint.color = withAlpha(baseColor, effectiveA)
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        rebuildPath(bounds)
    }

    private fun rebuildPath(b: Rect) {
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        path.reset()
        if (w <= 0f || h <= 0f) return
        val r = minOf(flare, w / 2f, h / 4f)
        val bodyTop = r
        val bodyBottom = h - r
        val c = minOf(corner, w / 2f, (bodyBottom - bodyTop) / 2f).coerceAtLeast(0f)
        val x = w // the edge (right edge; mirrored below for the left)
        // Top flare: from the edge at y = 0 curving into the body's top.
        path.moveTo(x, 0f)
        oval.set(x - 2 * r, -r, x, r)
        path.arcTo(oval, 0f, 90f)
        path.lineTo(x - w + c, bodyTop)
        oval.set(x - w, bodyTop, x - w + 2 * c, bodyTop + 2 * c)
        path.arcTo(oval, 270f, -90f)
        path.lineTo(x - w, bodyBottom - c)
        oval.set(x - w, bodyBottom - 2 * c, x - w + 2 * c, bodyBottom)
        path.arcTo(oval, 180f, -90f)
        path.lineTo(x - r, bodyBottom)
        // Bottom flare back into the edge at y = h.
        oval.set(x - 2 * r, h - r, x, h + r)
        path.arcTo(oval, 270f, 90f)
        path.close()
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val save = canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        if (!onRight) canvas.scale(-1f, 1f, w / 2f, 0f)
        canvas.drawPath(path, paint)
        canvas.restoreToCount(save)
    }

    override fun setAlpha(alpha: Int) {
        drawableAlpha = alpha.coerceIn(0, 255)
        applyModulatedColor()
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
