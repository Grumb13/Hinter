package dev.grumb13.hinter.bubble

/**
 * 1.7.0 Orientation: `resizeVirtualDisplay` answers nothing, and it does nothing when
 * the helper process no longer holds the display. Reading the display's size a moment
 * later tells whether the turn took. Pure, so it is unit-tested.
 */
object TurnCheck {
    enum class Result { TOOK, DID_NOT, UNKNOWN }

    /** [actual] is the display's size (width to height) read after the turn, or null. */
    fun result(wanted: DisplaySpec, before: DisplaySpec, actual: Pair<Int, Int>?): Result = when (actual) {
        wanted.width to wanted.height -> Result.TOOK
        before.width to before.height -> Result.DID_NOT
        else -> Result.UNKNOWN
    }
}
