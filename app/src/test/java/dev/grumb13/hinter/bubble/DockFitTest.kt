package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Test

class DockFitTest {

    // Pixels at 450 dpi (Galaxy S25 Ultra's default 1080x2340): 1 dp = 2.8125 px.
    private val std = 28   // 10 dp
    private val tight = 6  // 2 dp

    @Test
    fun s25UltraDefault_givesUpTheSidePaddingInsteadOfScrolling() {
        // Measured on the emulator with the S25 Ultra profile (1.6.4): six columns at their
        // 48 dp minimum + the divider = 832 px, while the bar may be 855 px wide.
        assertEquals(tight, DockFit.sidePadding(contentW = 832, maxW = 855, standard = std, tight = tight))
    }

    @Test
    fun wideEnough_keepsTheStandardPadding() {
        // Pixel 11 Pro XL (411 dp) fitted with the standard padding before 1.6.4.
        assertEquals(35, DockFit.sidePadding(contentW = 1053, maxW = 1123, standard = 35, tight = 7))
    }

    @Test
    fun exactlyFitting_keepsTheStandardPadding() {
        assertEquals(std, DockFit.sidePadding(contentW = 800, maxW = 800 + 2 * std, standard = std, tight = tight))
    }

    @Test
    fun tooNarrowEvenWithoutPadding_staysTight_andTheBarScrolls() {
        assertEquals(tight, DockFit.sidePadding(contentW = 900, maxW = 700, standard = std, tight = tight))
    }
}
