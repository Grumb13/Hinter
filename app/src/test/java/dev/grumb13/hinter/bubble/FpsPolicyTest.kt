package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FpsPolicyTest {

    private fun t(
        shown: Boolean = false,
        hidden: Int = 60,
        off: Int = 30,
        hot: Int = 60,
        phoneOff: Boolean = false,
        awake: Boolean = false,
        thermal: Int = 0
    ) = FpsPolicy.target(shown, hidden, off, hot, phoneOff, awake, thermal)

    @Test
    fun defaults_change_nothing_while_the_screen_is_on() {
        assertNull(t())
        assertNull(t(shown = true, thermal = 3))
    }

    @Test
    fun hidden_row_limits_hidden_apps_only() {
        assertEquals(30, t(hidden = 30))
        assertEquals(15, t(hidden = 15))
        assertNull(t(hidden = 30, shown = true))
    }

    @Test
    fun screen_off_row_needs_the_moon_and_the_screen_off() {
        assertEquals(30, t(phoneOff = true, awake = true))
        assertNull(t(phoneOff = true, awake = false))
        assertNull(t(phoneOff = false, awake = true))
        assertEquals(15, t(off = 15, phoneOff = true, awake = true))
    }

    @Test
    fun lowest_limit_wins_when_both_hidden_rows_apply() {
        assertEquals(15, t(hidden = 15, off = 30, phoneOff = true, awake = true))
        assertEquals(15, t(hidden = 30, off = 15, phoneOff = true, awake = true))
        assertEquals(45, t(hidden = 45, off = 60, phoneOff = true, awake = true))
    }

    @Test
    fun hot_row_applies_to_the_shown_app_from_light() {
        assertNull(t(shown = true, hot = 30, thermal = 0))
        assertEquals(30, t(shown = true, hot = 30, thermal = 1))
        assertEquals(45, t(shown = true, hot = 45, thermal = 4))
        assertNull(t(shown = true, hot = 30, thermal = -1))
        assertNull(t(shown = false, hot = 30, thermal = 2))
    }

    @Test
    fun sanitize_falls_back_on_unknown_values() {
        assertEquals(45, FpsPolicy.sanitize(45, FpsPolicy.HIDDEN_CHOICES, 60))
        assertEquals(60, FpsPolicy.sanitize(20, FpsPolicy.HIDDEN_CHOICES, 60))
        assertEquals(60, FpsPolicy.sanitize(15, FpsPolicy.HOT_CHOICES, 60))
        assertEquals(30, FpsPolicy.sanitize(-1, FpsPolicy.SCREEN_OFF_CHOICES, 30))
    }

    @Test
    fun old_switch_migrates_to_30_or_no_limit() {
        assertEquals(30, FpsPolicy.hiddenFromOldSwitch(true))
        assertEquals(60, FpsPolicy.hiddenFromOldSwitch(false))
        assertEquals(60, FpsPolicy.hiddenFromOldSwitch(null))
    }

    @Test
    fun any_limit_and_reason() {
        assertFalse(FpsPolicy.anyLimit(60, 60, 60))
        assertTrue(FpsPolicy.anyLimit(60, 30, 60))
        assertEquals("the phone is hot", FpsPolicy.reason(true, false, false, 60, 30))
        assertEquals("screen off", FpsPolicy.reason(false, true, true, 60, 30))
        assertEquals("hidden", FpsPolicy.reason(false, true, true, 15, 30))
        assertEquals("hidden", FpsPolicy.reason(false, false, false, 30, 30))
    }
}
