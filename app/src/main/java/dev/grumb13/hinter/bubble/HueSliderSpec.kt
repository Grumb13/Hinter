package dev.grumb13.hinter.bubble

/** The hue picker keeps integer-range bounds but accepts fractional hues. */
internal object HueSliderSpec {
    const val MIN_HUE = 0f
    const val MAX_HUE = 359f
    const val STEP_SIZE = 0f

    fun clampInitialHue(hue: Float): Float = hue.coerceIn(MIN_HUE, MAX_HUE)
}
