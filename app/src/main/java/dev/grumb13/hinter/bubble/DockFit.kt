package dev.grumb13.hinter.bubble

/**
 * 1.6.4: the panel's bottom bar on narrow phones. Its columns never go below the
 * 48 dp touch target; when they still do not fit, the bar scrolls behind a fading
 * edge. On a Galaxy S25 Ultra at its default 1080x2340 @ 450 dpi (384 dp wide)
 * that hid only about 11 dp of the Close column under the fade and the rounded end,
 * so the bar's own side padding is given up first: then everything fits, and
 * nothing scrolls or fades.
 */
object DockFit {
    /**
     * The bar's side padding (each side) for [contentW] (the columns, dividers and
     * their own padding) in a bar at most [maxW] wide: [standard] while that fits,
     * otherwise [tight].
     */
    fun sidePadding(contentW: Int, maxW: Int, standard: Int, tight: Int): Int =
        if (contentW + 2 * standard > maxW) tight else standard
}
