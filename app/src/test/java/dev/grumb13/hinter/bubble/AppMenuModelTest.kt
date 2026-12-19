package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppMenuModelTest {

    @Test
    fun global_first_then_the_values_then_off() {
        val o = AppMenuModel.options(FpsPolicy.Kind.HIDDEN, null)
        assertEquals(listOf(null, 60, 45, 30, 15, FpsPolicy.APP_OFF), o.map { it.value })
        assertEquals(listOf(true, false, false, false, false, false), o.map { it.selected })
    }

    @Test
    fun the_hot_row_has_no_15() {
        assertEquals(listOf(null, 60, 45, 30, FpsPolicy.APP_OFF), AppMenuModel.options(FpsPolicy.Kind.HOT, null).map { it.value })
    }

    @Test
    fun rows_with_global_and_four_or_more_values_split_global_onto_its_own_line() {
        assertTrue(AppMenuModel.splitsGlobal(AppMenuModel.options(FpsPolicy.Kind.HIDDEN, null).size))
        assertTrue(AppMenuModel.splitsGlobal(AppMenuModel.options(FpsPolicy.Kind.HOT, null).size))
        assertFalse(AppMenuModel.splitsGlobal(AppMenuModel.options(FpsPolicy.Kind.PLAYING, null).size))
        assertFalse(AppMenuModel.splitsGlobal(3))
    }

    @Test
    fun exactly_the_own_choice_is_selected() {
        val o = AppMenuModel.options(FpsPolicy.Kind.SCREEN_OFF, 15)
        assertEquals(listOf(15), o.filter { it.selected }.map { it.value })
        val off = AppMenuModel.options(FpsPolicy.Kind.SCREEN_OFF, FpsPolicy.APP_OFF)
        assertEquals(listOf(FpsPolicy.APP_OFF), off.filter { it.selected }.map { it.value })
    }

    @Test
    fun has_own_only_with_a_choice() {
        val global = FpsPolicy.Kind.entries.associateWith { it.default }
        val none = AppMenuState("p", "P", null, null, global, FpsPolicy.Kind.entries.associateWith { null })
        assertFalse(none.hasOwn)
        assertTrue(none.copy(own = none.own + (FpsPolicy.Kind.HOT to FpsPolicy.APP_OFF)).hasOwn)
    }

    @Test
    fun hasOwn_countsToggleAndOrientationChoices() {
        fun state(toggles: Map<AppToggle, ToggleChoice> = emptyMap(), ownOrientation: Boolean = false) = AppMenuState(
            pkg = "p", label = "P", icon = null, panelSize = null,
            global = emptyMap(), own = emptyMap(), toggles = toggles, landscape = false, ownOrientation = ownOrientation
        )
        org.junit.Assert.assertFalse(state().hasOwn)
        org.junit.Assert.assertFalse(state(mapOf(AppToggle.MUTE to ToggleChoice(true, null))).hasOwn)
        org.junit.Assert.assertTrue(state(mapOf(AppToggle.MUTE to ToggleChoice(true, false))).hasOwn)
        org.junit.Assert.assertTrue(state(ownOrientation = true).hasOwn)
    }
}
