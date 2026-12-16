package dev.grumb13.hinter

import kotlin.math.roundToInt

/**
 * Lab 8b: the sidebar settings on the main screen (edge, height on the edge,
 * hide the bar after) - the choices offered and how the stored values map to
 * the controls. Pure, so it is unit-tested.
 */
object SidebarSettings {
    /** "Hide the bar after", in seconds; 0 = never. */
    val HIDE_CHOICES_S = intArrayOf(3, 5, 10, 0)
    const val HIDE_DEFAULT_S = 5

    /** The handle's centre, as a part of the screen height: the slider's range and the default. */
    const val CENTRE_MIN = 0.10f
    const val CENTRE_MAX = 0.85f
    const val CENTRE_DEFAULT = 0.45f

    /** The offered choice for a stored value; anything else shows the default. */
    fun hideChoice(stored: Int): Int = if (stored in HIDE_CHOICES_S) stored else HIDE_DEFAULT_S

    /** The slider value (whole percent, inside the slider's range) for a stored centre. */
    fun centreToPercent(centre: Float): Float {
        val c = if (centre.isNaN()) CENTRE_DEFAULT else centre.coerceIn(CENTRE_MIN, CENTRE_MAX)
        return (c * 100f).roundToInt().toFloat()
    }

    /** The centre to store for a slider value. */
    fun percentToCentre(percent: Float): Float =
        if (percent.isNaN()) CENTRE_DEFAULT else (percent / 100f).coerceIn(CENTRE_MIN, CENTRE_MAX)
}
