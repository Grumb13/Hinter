package dev.grumb13.hinter.bubble

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.view.View
import androidx.core.graphics.withClip
import kotlin.math.roundToInt

/**
 * Overlay mask for Iris Reveal transitions: displays the outgoing screen [bitmap]
 * (aspect-preserving center-crop so S/M/L or orientation switches never distort)
 * while punching an expanding circular hole from ([originX], [originY]) so the
 * live incoming content underneath (including a live [android.view.TextureView])
 * is unveiled crisply in 1:1 with zero GPU clipping artifacts.
 */
@SuppressLint("ViewConstructor")
class IrisMaskView(
    ctx: Context,
    private val bitmap: Bitmap,
    private var originX: Float,
    private var originY: Float,
    rimColor: Int
) : View(ctx) {

    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dpF(1.75f)
        color = withAlpha(rimColor, 0x99)
    }
    private val maskPath = Path().apply { fillType = Path.FillType.EVEN_ODD }
    private val srcRect = Rect()
    private val dstRect = Rect()

    private var radius = 0f

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setOrigin(x: Float, y: Float) {
        if (originX == x && originY == y) return
        originX = x
        originY = y
        invalidate()
    }

    fun setRadius(r: Float) {
        if (radius == r) return
        radius = r.coerceAtLeast(0f)
        invalidate()
    }

    private fun updateCropRects(viewW: Int, viewH: Int) {
        dstRect.set(0, 0, viewW, viewH)
        val bw = bitmap.width
        val bh = bitmap.height
        if (bw <= 0 || bh <= 0 || viewW <= 0 || viewH <= 0) {
            srcRect.set(0, 0, bw.coerceAtLeast(0), bh.coerceAtLeast(0))
            return
        }
        val viewAspect = viewW.toFloat() / viewH.toFloat()
        val bmpAspect = bw.toFloat() / bh.toFloat()
        if (bmpAspect > viewAspect) {
            val cropW = (bh * viewAspect).roundToInt().coerceIn(1, bw)
            val left = (bw - cropW) / 2
            srcRect.set(left, 0, left + cropW, bh)
        } else {
            val cropH = (bw / viewAspect).roundToInt().coerceIn(1, bh)
            val top = (bh - cropH) / 2
            srcRect.set(0, top, bw, top + cropH)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (bitmap.isRecycled || width <= 0 || height <= 0) return
        updateCropRects(width, height)
        if (radius <= 0.5f) {
            canvas.drawBitmap(bitmap, srcRect, dstRect, bmpPaint)
            return
        }
        maskPath.reset()
        maskPath.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        maskPath.addCircle(originX, originY, radius, Path.Direction.CW)

        canvas.withClip(maskPath) {
            drawBitmap(bitmap, srcRect, dstRect, bmpPaint)
        }

        // Subtle luminous rim along the expanding iris wavefront.
        canvas.drawCircle(originX, originY, radius, rimPaint)
    }
}
