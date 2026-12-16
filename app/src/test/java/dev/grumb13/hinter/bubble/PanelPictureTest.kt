package dev.grumb13.hinter.bubble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelPictureTest {

    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    @Test
    fun plainBlackFrame_isNoPicture() {
        assertFalse(PanelPicture.hasPicture(IntArray(100) { argb(0, 0, 0) }))
    }

    @Test
    fun nearBlackNoise_isNoPicture() {
        assertFalse(PanelPicture.hasPicture(IntArray(100) { argb(it % 20, 12, 24) }))
    }

    @Test
    fun darkThemeWithOneBrightPixel_isAPicture() {
        val px = IntArray(100) { argb(18, 18, 18) }
        px[57] = argb(200, 200, 200)
        assertTrue(PanelPicture.hasPicture(px))
    }

    @Test
    fun anySingleChannelAboveTheLevel_counts() {
        assertTrue(PanelPicture.hasPicture(intArrayOf(argb(0, 0, PanelPicture.MIN_LEVEL + 1))))
        assertTrue(PanelPicture.hasPicture(intArrayOf(argb(PanelPicture.MIN_LEVEL + 1, 0, 0))))
        assertFalse(PanelPicture.hasPicture(intArrayOf(argb(PanelPicture.MIN_LEVEL, PanelPicture.MIN_LEVEL, PanelPicture.MIN_LEVEL))))
    }

    @Test
    fun emptySample_isNoPicture() {
        assertFalse(PanelPicture.hasPicture(IntArray(0)))
    }
}
