package dev.grumb13.hinter.bubble

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A lower resolution for games in the bubble (Settings → Performance →
 * Resolution in the bubble). The bubble display gets fewer pixels AND a lower
 * density in the same ratio, so the game sees the same screen size in dp - only
 * the density differs from the phone's screen.
 *
 * Why that matters: when the game moves to full screen (display 0, 100 %) and
 * back, only the density changes. Android 17 does not relaunch a GAME for a
 * density change after a display move ("display compat mode",
 * AppCompatDisplayCompatPolicy.java:68-69, :216-240; category GAME only, :229),
 * which the emulator confirmed (same window, same process). A change in the dp
 * size would be a screen-size change, and that does relaunch most games.
 */
object DisplayScale {
    val CHOICES = intArrayOf(100, 80, 75)
    const val DEFAULT = 100

    /** The switch's values while on (off = 100), and the one it starts at. */
    val ON_CHOICES = intArrayOf(80, 75)
    const val FIRST_ON = 80

    fun sanitize(stored: Int): Int = if (stored in CHOICES) stored else DEFAULT

    /**
     * [spec] at [percent] % with the same width/height in dp, or null when no
     * density close to [percent] keeps both dp values exactly (then the caller
     * keeps full resolution). 100 % returns [spec] itself.
     */
    fun scaled(spec: DisplaySpec, percent: Int): DisplaySpec? {
        if (percent >= 100) return spec
        if (percent <= 0) return null
        val wDp = dp(spec.width, spec.densityDpi)
        val hDp = dp(spec.height, spec.densityDpi)
        val target = (spec.densityDpi * percent / 100.0).roundToInt()
        // Nearest densities first: target, target-1, target+1, ...
        for (step in 0..MAX_STEP) {
            for (d in if (step == 0) intArrayOf(target) else intArrayOf(target - step, target + step)) {
                if (d <= 0) continue
                val w = (spec.width.toDouble() * d / spec.densityDpi).roundToInt()
                val h = (spec.height.toDouble() * d / spec.densityDpi).roundToInt()
                if (w <= 0 || h <= 0) continue
                if (dp(w, d) == wDp && dp(h, d) == hDp && abs(w * 100.0 / spec.width - percent) < 2.0) {
                    return DisplaySpec(w, h, d)
                }
            }
        }
        return null
    }

    /** Android's screen size in dp: pixels / (dpi / 160), rounded down. */
    fun dp(px: Int, dpi: Int): Int = (px / (dpi / 160f)).toInt()

    private const val MAX_STEP = 8
}
