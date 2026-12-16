package dev.grumb13.hinter.bubble

/**
 * Lab6b: does a panel frame show the app yet, or is it still black?
 *
 * A game woken from the background draws plain black frames for a while
 * (lab6 test: 0.3-0.5 s for Souls) before its picture comes back. The panel
 * counted the first of those as "the app has drawn", so the card opened
 * solid black and the game popped in afterwards. A frame counts as a picture
 * once any sampled pixel is brighter than near-black: a dark-themed app still
 * has text or icons, a splash screen its icon - only an empty frame has none.
 */
object PanelPicture {

    /** Size of the scaled-down sample of a frame. */
    const val SAMPLE_W = 24
    const val SAMPLE_H = 54

    /** A channel above this (0-255) is more than near-black. */
    const val MIN_LEVEL = 24

    /** True when any of the ARGB [pixels] has a colour channel above [minLevel]. */
    fun hasPicture(pixels: IntArray, minLevel: Int = MIN_LEVEL): Boolean {
        for (p in pixels) {
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            if (r > minLevel || g > minLevel || b > minLevel) return true
        }
        return false
    }
}
