package dev.grumb13.hinter.lib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaCoreDensityTest {

    @Test
    fun qhdPlusFullSize_doesNotOverflowInt() {
        // 1440 * 3120 * 560 = 2,515,968,000 > Int.MAX_VALUE (2,147,483,647).
        val dpi = MediaCore.computeDensityDpi(
            width = 1440,
            height = 3120,
            screenWidth = 1440,
            screenHeight = 3120,
            screenDensityDpi = 560,
            densityScale = 1.0f,
            densityAuto = true
        )
        assertEquals(560, dpi)
    }

    @Test
    fun halfLinearDimensions_scalesByQuarterArea() {
        val dpi = MediaCore.computeDensityDpi(
            width = 720,
            height = 1560,
            screenWidth = 1440,
            screenHeight = 3120,
            screenDensityDpi = 560,
            densityScale = 1.0f,
            densityAuto = true
        )
        assertEquals(140, dpi)
    }

    @Test
    fun manualDensity_ignoresAreaRatio() {
        val dpi = MediaCore.computeDensityDpi(
            width = 500,
            height = 800,
            screenWidth = 1440,
            screenHeight = 3120,
            screenDensityDpi = 420,
            densityScale = 0.75f,
            densityAuto = false
        )
        assertEquals(315, dpi)
    }

    @Test
    fun zeroScreenOrTinyScale_clampsToAtLeastOne() {
        val zeroScreen = MediaCore.computeDensityDpi(
            width = 1080,
            height = 1920,
            screenWidth = 0,
            screenHeight = 0,
            screenDensityDpi = 420,
            densityScale = 1.0f,
            densityAuto = true
        )
        assertEquals(420, zeroScreen)

        val tiny = MediaCore.computeDensityDpi(
            width = 1,
            height = 1,
            screenWidth = 1440,
            screenHeight = 3120,
            screenDensityDpi = 560,
            densityScale = 0.1f,
            densityAuto = true
        )
        assertTrue("dpi must stay >= 1, got $tiny", tiny >= 1)
    }
}
