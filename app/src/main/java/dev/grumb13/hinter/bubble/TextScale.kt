package dev.grumb13.hinter.bubble

import android.util.TypedValue
import android.widget.TextView

/** The largest font scale that the labels in the overlay's fixed-size controls follow. */
internal const val OVERLAY_MAX_FONT_SCALE = 1.3f

/** The user's font scale, capped at [max] (a smaller-than-default setting is followed as is). */
internal fun cappedFontScale(fontScale: Float, max: Float = OVERLAY_MAX_FONT_SCALE): Float =
    if (fontScale.isFinite() && fontScale > 0f) minOf(fontScale, max) else 1f

/**
 * Sets [sp] as the text size and follows the user's font scale up to [max]: labels
 * in fixed-size overlay controls (dock, picker menu) grow with the accessibility
 * setting but cannot overflow their box.
 */
internal fun TextView.setCappedSpSize(sp: Float, max: Float = OVERLAY_MAX_FONT_SCALE) {
    setTextSize(TypedValue.COMPLEX_UNIT_DIP, sp * cappedFontScale(resources.configuration.fontScale, max))
}
