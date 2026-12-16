package dev.grumb13.hinter

import org.junit.Assert.assertEquals
import org.junit.Test

class SidebarSettingsTest {

    @Test
    fun hideChoiceKeepsOfferedValues() {
        for (s in SidebarSettings.HIDE_CHOICES_S) assertEquals(s, SidebarSettings.hideChoice(s))
    }

    @Test
    fun hideChoiceFallsBackToTheDefault() {
        assertEquals(5, SidebarSettings.hideChoice(7))
        assertEquals(5, SidebarSettings.hideChoice(-1))
    }

    @Test
    fun neverIsOffered() {
        assertEquals(true, 0 in SidebarSettings.HIDE_CHOICES_S)
        assertEquals(true, SidebarSettings.HIDE_DEFAULT_S in SidebarSettings.HIDE_CHOICES_S)
    }

    @Test
    fun centreMapsToWholePercentInsideTheSliderRange() {
        assertEquals(45f, SidebarSettings.centreToPercent(0.45f), 0f)
        assertEquals(46f, SidebarSettings.centreToPercent(0.4567f), 0f)
        assertEquals(10f, SidebarSettings.centreToPercent(0.02f), 0f)
        assertEquals(85f, SidebarSettings.centreToPercent(0.99f), 0f)
        assertEquals(45f, SidebarSettings.centreToPercent(Float.NaN), 0f)
    }

    @Test
    fun percentMapsBackToAClampedCentre() {
        assertEquals(0.30f, SidebarSettings.percentToCentre(30f), 1e-6f)
        assertEquals(SidebarSettings.CENTRE_MIN, SidebarSettings.percentToCentre(0f), 0f)
        assertEquals(SidebarSettings.CENTRE_MAX, SidebarSettings.percentToCentre(100f), 0f)
        assertEquals(SidebarSettings.CENTRE_DEFAULT, SidebarSettings.percentToCentre(Float.NaN), 0f)
    }
}
