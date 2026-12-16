package dev.grumb13.hinter.bubble

/** A rectangle in container pixels: where the display's picture is drawn. */
data class ContentRect(val left: Int, val top: Int, val width: Int, val height: Int) {
    val right: Int get() = left + width
    val bottom: Int get() = top + height

    fun contains(x: Float, y: Float): Boolean =
        width > 0 && height > 0 && x >= left && x < right && y >= top && y < bottom
}

/**
 * Aspect-fit (letterbox/pillarbox) math for showing a virtual display inside
 * the bubble. Pure Kotlin so it is unit-testable on the JVM.
 *
 * The picture is never stretched (the display's aspect ratio is kept, to
 * within one pixel of rounding) and never cropped (it always fits inside the
 * available area); the spare space becomes centred bars.
 */
object ContentFit {

    /**
     * Largest rectangle with the aspect ratio [contentW]:[contentH] that fits
     * the area ([areaLeft], [areaTop], [areaW] x [areaH]), centred in it.
     */
    fun fit(
        areaLeft: Int,
        areaTop: Int,
        areaW: Int,
        areaH: Int,
        contentW: Int,
        contentH: Int
    ): ContentRect {
        if (areaW <= 0 || areaH <= 0 || contentW <= 0 || contentH <= 0) {
            return ContentRect(areaLeft, areaTop, 0, 0)
        }
        // Compare aspect ratios by cross-multiplying in Long: no float drift.
        return if (areaW.toLong() * contentH <= areaH.toLong() * contentW) {
            // Area is relatively taller than the content: full width, bars top/bottom.
            val h = ((areaW.toLong() * contentH + contentW / 2) / contentW).toInt().coerceAtLeast(1)
            ContentRect(areaLeft, areaTop + (areaH - h) / 2, areaW, h)
        } else {
            // Area is relatively wider: full height, bars left/right.
            val w = ((areaH.toLong() * contentW + contentH / 2) / contentH).toInt().coerceAtLeast(1)
            ContentRect(areaLeft + (areaW - w) / 2, areaTop, w, areaH)
        }
    }

    /**
     * Maps a container-local touch point to display pixels: first removes the
     * letterbox offset, then scales by display size / drawn size. Same
     * transform as [AppPanelView]'s MotionEvent matrix.
     */
    fun toDisplay(x: Float, y: Float, rect: ContentRect, contentW: Int, contentH: Int): Pair<Float, Float> =
        (x - rect.left) * scaleX(rect, contentW) to (y - rect.top) * scaleY(rect, contentH)

    fun scaleX(rect: ContentRect, contentW: Int): Float = contentW.toFloat() / rect.width

    fun scaleY(rect: ContentRect, contentH: Int): Float = contentH.toFloat() / rect.height
}
