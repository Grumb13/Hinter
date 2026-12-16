package dev.grumb13.hinter

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import kotlin.math.roundToInt

/**
 * Centers its content in a readable column (at most [MAX_WIDTH_DP] dp wide) on
 * tablets, foldables, and landscape screens while filling 100% of phone widths.
 * Clamps width via MeasureSpec without mutating child LayoutParams during measure.
 */
class MaxWidthFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val maxWidthPx: Int =
        (MAX_WIDTH_DP * context.resources.displayMetrics.density).roundToInt()

    override fun onViewAdded(child: View) {
        super.onViewAdded(child)
        val lp = child.layoutParams as? LayoutParams ?: return
        if (lp.gravity == LayoutParams.UNSPECIFIED_GRAVITY) {
            lp.gravity = Gravity.CENTER_HORIZONTAL
        }
    }

    private fun clampWidthSpec(parentWidthMeasureSpec: Int): Int {
        val mode = MeasureSpec.getMode(parentWidthMeasureSpec)
        val size = MeasureSpec.getSize(parentWidthMeasureSpec)
        val hPad = paddingLeft + paddingRight
        val maxTotal = maxWidthPx + hPad
        return when (mode) {
            MeasureSpec.UNSPECIFIED -> MeasureSpec.makeMeasureSpec(maxTotal, MeasureSpec.AT_MOST)
            else -> MeasureSpec.makeMeasureSpec(minOf(size, maxTotal), mode)
        }
    }

    override fun measureChild(child: View, parentWidthMeasureSpec: Int, parentHeightMeasureSpec: Int) {
        super.measureChild(child, clampWidthSpec(parentWidthMeasureSpec), parentHeightMeasureSpec)
    }

    override fun measureChildWithMargins(
        child: View,
        parentWidthMeasureSpec: Int,
        widthUsed: Int,
        parentHeightMeasureSpec: Int,
        heightUsed: Int
    ) {
        super.measureChildWithMargins(
            child,
            clampWidthSpec(parentWidthMeasureSpec),
            widthUsed,
            parentHeightMeasureSpec,
            heightUsed
        )
    }

    companion object {
        const val MAX_WIDTH_DP = 600
    }
}
