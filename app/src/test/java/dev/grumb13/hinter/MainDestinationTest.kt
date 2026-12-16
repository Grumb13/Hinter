package dev.grumb13.hinter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MainDestinationTest {
    @Test
    fun savedMenuIdRestoresTheSelectedDestination() {
        assertEquals(MainDestination.APPEARANCE, MainDestination.restore(R.id.nav_appearance))
        assertEquals(MainDestination.SETTINGS, MainDestination.restore(R.id.nav_settings))
    }

    @Test
    fun missingOrUnknownSavedMenuIdFallsBackToStatus() {
        assertEquals(MainDestination.STATUS, MainDestination.restore(null))
        assertEquals(MainDestination.STATUS, MainDestination.restore(0))
    }

    @Test
    fun bottomNavigationItemsMapToTheirDestinations() {
        assertEquals(MainDestination.STATUS, MainDestination.fromMenuId(R.id.nav_status))
        assertEquals(MainDestination.APPEARANCE, MainDestination.fromMenuId(R.id.nav_appearance))
        assertEquals(MainDestination.SETTINGS, MainDestination.fromMenuId(R.id.nav_settings))
    }

    @Test
    fun destinationsHaveUniqueIdsAndFragmentTags() {
        assertEquals(3, MainDestination.entries.size)
        assertEquals(3, MainDestination.entries.map { it.menuId }.distinct().size)
        assertEquals(3, MainDestination.entries.map { it.fragmentTag }.distinct().size)
    }

    @Test
    fun unknownMenuItemIsNotMapped() {
        assertNull(MainDestination.fromMenuId(0))
    }
}
