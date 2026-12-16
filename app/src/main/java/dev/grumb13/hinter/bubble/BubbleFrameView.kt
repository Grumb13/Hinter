package dev.grumb13.hinter.bubble

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.Property
import android.view.View
import kotlin.math.ceil

/**
 * Speech-bubble outline laid directly above the panel card: draws one continuous
 * rounded border around the card plus a smooth solid-filled pointer toward the
 * active sidebar item, leaving the live app surface inside the card untouched.
 */
@SuppressLint("ViewConstructor")
class BubbleFrameView(ctx: Context) : View(ctx) {

    private val strokeWidthPx = ctx.dpF(1.75f)
    val padPx: Int = ceil(strokeWidthPx).toInt().coerceAtLeast(ctx.dp(2))
    private val tipHalfH = ctx.dpF(11f)

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokeWidthPx
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    private val outlinePath = Path()
    private val tipFillPath = Path()
    private val arcRect = RectF()

    private var alignRight = true
    private var cardW = 0
    private var cardH = 0
    private var tipLen = 0
    private var cornerR = ctx.dpF(28f)
    private var showTip = true
    private var frameColor = 0xFFE6E8EC.toInt()
    private var stalledColor = 0xFFE5534B.toInt()
    private var stalled = false

    /** Tip centre Y in this view's local pixel coordinates. */
    var tipY: Float = 0f
        set(value) {
            if (field == value) return
            field = value
            rebuildPaths()
            invalidate()
        }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun applyPalette(p: Palette) {
        frameColor = p.frame
        stalledColor = p.stalled
        val active = if (stalled) stalledColor else frameColor
        fillPaint.color = active
        strokePaint.color = active
        invalidate()
    }

    fun setStalled(isStalled: Boolean) {
        if (stalled == isStalled) return
        stalled = isStalled
        val active = if (stalled) stalledColor else frameColor
        fillPaint.color = active
        strokePaint.color = active
        invalidate()
    }

    fun setCornerRadius(radiusPx: Float) {
        if (cornerR == radiusPx) return
        cornerR = radiusPx
        rebuildPaths()
        invalidate()
    }

    fun setShowTip(show: Boolean) {
        if (showTip == show) return
        showTip = show
        rebuildPaths()
        invalidate()
    }

    fun configure(
        cardWidth: Int,
        cardHeight: Int,
        tipLength: Int,
        alignRight: Boolean,
        cornerRadiusPx: Float,
        showTip: Boolean = true
    ) {
        this.cardW = cardWidth
        this.cardH = cardHeight
        this.tipLen = tipLength
        this.alignRight = alignRight
        this.cornerR = cornerRadiusPx
        this.showTip = showTip
        rebuildPaths()
        invalidate()
    }

    /** Clamps a desired local Y so the pointer stays on the straight edge between corners. */
    fun clampTipY(localY: Float): Float {
        if (cardH <= 0) return localY
        val cTop = padPx.toFloat()
        val cBottom = cTop + cardH
        val r = cornerR.coerceIn(0f, minOf(cardW, cardH) / 2f)
        val th = minOf(tipHalfH, ((cardH - 2f * r) / 2f).coerceAtLeast(0f))
        val minY = cTop + r + th
        val maxY = (cBottom - r - th).coerceAtLeast(minY)
        return localY.coerceIn(minY, maxY)
    }

    private fun rebuildPaths() {
        outlinePath.reset()
        tipFillPath.reset()
        if (cardW <= 0 || cardH <= 0) return

        val cLeft = if (alignRight) padPx.toFloat() else (padPx + tipLen).toFloat()
        val cTop = padPx.toFloat()
        val cRight = cLeft + cardW
        val cBottom = cTop + cardH
        val r = cornerR.coerceIn(0f, minOf(cardW, cardH) / 2f)
        val th = minOf(tipHalfH, ((cardH - 2f * r) / 2f).coerceAtLeast(0f))
        val hasTip = showTip && tipLen > 0 && th >= 2f
        val tl = tipLen.toFloat()
        val ty = clampTipY(if (tipY > 0f) tipY else (cTop + cBottom) / 2f)

        // Clockwise continuous path: top -> top-right -> right (+tip if alignRight)
        // -> bottom-right -> bottom -> bottom-left -> left (+tip if !alignRight) -> top-left.
        outlinePath.moveTo(cLeft + r, cTop)
        outlinePath.lineTo(cRight - r, cTop)
        if (r > 0f) {
            arcRect.set(cRight - 2f * r, cTop, cRight, cTop + 2f * r)
            outlinePath.arcTo(arcRect, 270f, 90f, false)
        }

        if (hasTip && alignRight) {
            val tipX = cRight + tl
            outlinePath.lineTo(cRight, ty - th)
            outlinePath.cubicTo(
                cRight, ty - th * 0.45f,
                tipX - tl * 0.25f, ty - th * 0.16f,
                tipX, ty
            )
            outlinePath.cubicTo(
                tipX - tl * 0.25f, ty + th * 0.16f,
                cRight, ty + th * 0.45f,
                cRight, ty + th
            )
            buildTipFill(cRight, tipX, ty, th, dir = 1f)
        }
        outlinePath.lineTo(cRight, cBottom - r)

        if (r > 0f) {
            arcRect.set(cRight - 2f * r, cBottom - 2f * r, cRight, cBottom)
            outlinePath.arcTo(arcRect, 0f, 90f, false)
        }
        outlinePath.lineTo(cLeft + r, cBottom)

        if (r > 0f) {
            arcRect.set(cLeft, cBottom - 2f * r, cLeft + 2f * r, cBottom)
            outlinePath.arcTo(arcRect, 90f, 90f, false)
        }

        if (hasTip && !alignRight) {
            val tipX = cLeft - tl
            outlinePath.lineTo(cLeft, ty + th)
            outlinePath.cubicTo(
                cLeft, ty + th * 0.45f,
                tipX + tl * 0.25f, ty + th * 0.16f,
                tipX, ty
            )
            outlinePath.cubicTo(
                tipX + tl * 0.25f, ty - th * 0.16f,
                cLeft, ty - th * 0.45f,
                cLeft, ty - th
            )
            buildTipFill(cLeft, tipX, ty, th, dir = -1f)
        }
        outlinePath.lineTo(cLeft, cTop + r)

        if (r > 0f) {
            arcRect.set(cLeft, cTop, cLeft + 2f * r, cTop + 2f * r)
            outlinePath.arcTo(arcRect, 180f, 90f, false)
        }
        outlinePath.close()
    }

    private fun buildTipFill(edgeX: Float, tipX: Float, ty: Float, th: Float, dir: Float) {
        val tuck = strokeWidthPx * 0.6f
        val tl = tipLen.toFloat()
        tipFillPath.moveTo(edgeX - dir * tuck, ty - th)
        tipFillPath.lineTo(edgeX, ty - th)
        tipFillPath.cubicTo(
            edgeX, ty - th * 0.45f,
            tipX - dir * tl * 0.25f, ty - th * 0.16f,
            tipX, ty
        )
        tipFillPath.cubicTo(
            tipX - dir * tl * 0.25f, ty + th * 0.16f,
            edgeX, ty + th * 0.45f,
            edgeX, ty + th
        )
        tipFillPath.lineTo(edgeX - dir * tuck, ty + th)
        tipFillPath.close()
    }

    override fun onDraw(canvas: Canvas) {
        if (!tipFillPath.isEmpty) canvas.drawPath(tipFillPath, fillPaint)
        if (!outlinePath.isEmpty) canvas.drawPath(outlinePath, strokePaint)
    }

    companion object {
        val TIP_Y: Property<BubbleFrameView, Float> =
            object : Property<BubbleFrameView, Float>(Float::class.java, "tipY") {
                override fun get(view: BubbleFrameView): Float = view.tipY
                override fun set(view: BubbleFrameView, value: Float) {
                    view.tipY = value
                }
            }
    }
}
