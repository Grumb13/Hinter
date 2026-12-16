package dev.grumb13.hinter.bubble

/** Hit-test for the "full screen" drop target's magnetic field. */
object Magnet {
    /** True when the point ([x], [y]) lies within [radius] of the target centre ([cx], [cy]). */
    fun isCaptured(x: Float, y: Float, cx: Float, cy: Float, radius: Float): Boolean {
        val dx = x - cx
        val dy = y - cy
        return dx * dx + dy * dy <= radius * radius
    }
}
