package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Test

class PanelPowerTest {
    @Test
    fun onlyWhileAGameIsShown() {
        assertEquals(0f to false, PanelPower.want(null, sixty = true, steady = true))
        assertEquals(60f to true, PanelPower.want("com.game", sixty = true, steady = true))
        assertEquals(0f to true, PanelPower.want("com.game", sixty = false, steady = true))
        assertEquals(60f to false, PanelPower.want("com.game", sixty = true, steady = false))
    }
}
