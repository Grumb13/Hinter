package dev.grumb13.hinter.bubble

import android.graphics.drawable.Drawable

/**
 * 1.6.9: one row of the Status card "In the bubble now": the app, what it draws now
 * ([fps], null = not measured yet) and whether a frame-rate limit holds it ([capped];
 * [limit] = the number, when this run set it).
 */
data class StatusApp(
    val pkg: String,
    val label: String,
    val icon: Drawable?,
    val fps: Int?,
    val capped: Boolean,
    val limit: Int?,
) {
    /** What the row shows, without the icon (it follows the package): equal rows are not rebuilt. */
    val shown: List<Any?> get() = listOf(pkg, label, fps, capped, limit)

    companion object {
        /** The measured rate as a whole number; null when nothing was measured (or the value is nonsense). */
        fun roundFps(measured: Double?): Int? =
            measured?.takeIf { it.isFinite() && it >= 0.0 }?.let { Math.round(it).toInt() }
    }
}
