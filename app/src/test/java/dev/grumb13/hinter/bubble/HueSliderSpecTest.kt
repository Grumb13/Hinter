package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Test

class HueSliderSpecTest {
    @Test
    fun keepsTheExistingHueRange() {
        assertEquals(0f, HueSliderSpec.MIN_HUE, 0f)
        assertEquals(359f, HueSliderSpec.MAX_HUE, 0f)
    }

    @Test
    fun preservesFractionalInitialHueAndClampsToTheRange() {
        assertEquals(123.5f, HueSliderSpec.clampInitialHue(123.5f), 0f)
        assertEquals(0f, HueSliderSpec.clampInitialHue(-1f), 0f)
        assertEquals(359f, HueSliderSpec.clampInitialHue(360f), 0f)
    }

    @Test
    fun continuousStepSizeDoesNotQuantizeHue() {
        assertEquals(0f, HueSliderSpec.STEP_SIZE, 0f)
    }
}
