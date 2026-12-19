package dev.grumb13.hinter.bubble

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import androidx.core.view.isGone
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Draws the organic liquid neck (metaball-style Bezier bridge) connecting the
 * sidebar bubble icon to the moving panel card during Liquid Drop open/close.
 * Zero per-frame allocations; completely non-interactive.
 */
@SuppressLint("ViewConstructor")
class LiquidBridgeView(ctx: Context) : View(ctx) {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dpF(1.5f)
        strokeCap = Paint.Cap.ROUND
    }
    private val bridgePath = Path()
    private val edgePath = Path()
    private val tuckPx = ctx.dpF(2f)
    private val rampPx = ctx.dpF(18f)
    private val minPinchPx = ctx.dpF(2.5f)

    private var baseColor = 0xFFE6E8EC.toInt()
    private var active = false

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun applyPalette(p: Palette) {
        baseColor = p.frame
        invalidate()
    }

    /**
     * Updates the liquid neck geometry in root-window coordinates.
     * [anchor] is the bubble icon box; [cardBox] is the current morphed card box;
     * [visualRadius] keeps the bridge attached to the straight card edge rather than corner air.
     */
    fun update(
        anchor: Box,
        cardBox: Box,
        alignRight: Boolean,
        strength: Float,
        visualRadius: Float = 0f
    ) {
        val raw = strength.coerceIn(0f, 1f)
        if (raw <= 0.01f) {
            clear()
            return
        }
        val bx = anchor.left + anchor.width / 2f
        val by = anchor.top + anchor.height / 2f
        val br = min(anchor.width, anchor.height) / 2f
        val cardEdgeX = if (alignRight) cardBox.left + cardBox.width else cardBox.left
        val gap = if (alignRight) bx - cardEdgeX else cardEdgeX - bx
        if (gap <= tuckPx) {
            clear()
            return
        }
        // Smoothly ramp opacity as the gap opens so the bridge never pops abruptly in/out.
        val gapFade = ((gap - tuckPx) / rampPx).coerceIn(0f, 1f)
        val s = raw * gapFade
        if (s <= 0.01f) {
            clear()
            return
        }
        val dir = if (alignRight) 1f else -1f
        val halfCard = min(br * (0.95f + s * 0.75f), cardBox.height * 0.34f).coerceAtLeast(minPinchPx)
        val halfBub = (br * (0.52f + s * 0.32f)).coerceAtLeast(minPinchPx)
        val midX = (cardEdgeX + bx) * 0.5f
        val pinch = maxOf(minPinchPx, halfBub * (0.28f + s * 0.42f))
        val edgePad = maxOf(halfCard, visualRadius.coerceAtMost(cardBox.height * 0.45f))
        val minY = cardBox.top + edgePad
        val maxY = (cardBox.top + cardBox.height - edgePad).coerceAtLeast(minY)
        val attachY = by.coerceIn(minY, maxY)
        val xCard = cardEdgeX - dir * tuckPx

        bridgePath.reset()
        bridgePath.moveTo(xCard, attachY - halfCard)
        bridgePath.cubicTo(
            midX, (attachY + by) * 0.5f - pinch,
            midX, by - pinch,
            bx, by - halfBub
        )
        bridgePath.lineTo(bx, by + halfBub)
        bridgePath.cubicTo(
            midX, by + pinch,
            midX, (attachY + by) * 0.5f + pinch,
            xCard, attachY + halfCard
        )
        bridgePath.close()

        // Stroke only the two curved side necks (never the flat end-caps inside card/icon).
        edgePath.reset()
        edgePath.moveTo(xCard, attachY - halfCard)
        edgePath.cubicTo(
            midX, (attachY + by) * 0.5f - pinch,
            midX, by - pinch,
            bx, by - halfBub
        )
        edgePath.moveTo(bx, by + halfBub)
        edgePath.cubicTo(
            midX, by + pinch,
            midX, (attachY + by) * 0.5f + pinch,
            xCard, attachY + halfCard
        )

        fillPaint.color = withAlpha(baseColor, (s * 0xC8).roundToInt())
        strokePaint.color = withAlpha(baseColor, (s * 0x99).roundToInt())
        active = true
        if (visibility != VISIBLE) visibility = VISIBLE
        invalidate()
    }

    fun clear() {
        if (!active && isGone) return
        active = false
        bridgePath.reset()
        edgePath.reset()
        visibility = GONE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (!active || bridgePath.isEmpty) return
        canvas.drawPath(bridgePath, fillPaint)
        canvas.drawPath(edgePath, strokePaint)
    }
}
