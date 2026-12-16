package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplaySpecTest {

    @Test
    fun portraitAppGetsNaturalPortraitScreen() {
        assertEquals(DisplaySpec(1008, 2244, 450), DisplaySpec.forScreen(1008, 2244, 450, landscape = false))
    }

    @Test
    fun portraitAppStaysPortraitWhenPhoneIsRotated() {
        assertEquals(DisplaySpec(1008, 2244, 450), DisplaySpec.forScreen(2244, 1008, 450, landscape = false))
    }

    @Test
    fun landscapeAppGetsScreenOnItsSide() {
        val spec = DisplaySpec.forScreen(1008, 2244, 450, landscape = true)
        assertEquals(DisplaySpec(2244, 1008, 450), spec)
        assertTrue(spec.isLandscape)
    }

    @Test
    fun landscapeOrientationsAreDetected() {
        for (o in listOf(0, 6, 8, 11)) assertTrue("orientation $o", DisplaySpec.isLandscapeOrientation(o))
        // unspecified(-1), portrait(1), user(2), sensor(4), sensorPortrait(7), fullSensor(10), userPortrait(12)
        for (o in listOf(-1, 1, 2, 4, 7, 10, 12)) assertFalse("orientation $o", DisplaySpec.isLandscapeOrientation(o))
    }

    @Test
    fun forActivityRespectsExplicitOrientationsOnAnyScreen() {
        // Explicit portrait app on a landscape tablet stays portrait.
        assertEquals(
            DisplaySpec(1600, 2560, 320),
            DisplaySpec.forActivity(2560, 1600, 320, screenOrientation = 1, smallestScreenWidthDp = 800)
        )
        // Explicit landscape app on a portrait phone gets landscape.
        assertEquals(
            DisplaySpec(2244, 1008, 450),
            DisplaySpec.forActivity(1008, 2244, 450, screenOrientation = 6, smallestScreenWidthDp = 411)
        )
    }

    @Test
    fun forActivityMatchesLandscapePhoneAndTabletOrientationWhenUnspecified() {
        // Unspecified app on a phone held in portrait -> portrait.
        assertEquals(
            DisplaySpec(1008, 2244, 450),
            DisplaySpec.forActivity(1008, 2244, 450, screenOrientation = -1, smallestScreenWidthDp = 411)
        )
        // Unspecified app on a phone held in landscape -> landscape.
        assertEquals(
            DisplaySpec(2244, 1008, 450),
            DisplaySpec.forActivity(2244, 1008, 450, screenOrientation = -1, smallestScreenWidthDp = 411)
        )
        // Unspecified app on a landscape tablet -> landscape; portrait tablet -> portrait.
        assertEquals(
            DisplaySpec(2560, 1600, 320),
            DisplaySpec.forActivity(2560, 1600, 320, screenOrientation = -1, smallestScreenWidthDp = 800)
        )
        assertEquals(
            DisplaySpec(1600, 2560, 320),
            DisplaySpec.forActivity(1600, 2560, 320, screenOrientation = -1, smallestScreenWidthDp = 800)
        )
    }
}

class SessionRegistryTest {

    private fun registry() = SessionRegistry<String> { it }

    @Test
    fun newestComesFirstAndOrderIsStable() {
        val r = registry()
        r.add("a"); r.add("b"); r.add("c")
        assertEquals(listOf("c", "b", "a"), r.ordered())
        r.markShown("a")
        assertEquals("row must not reorder on switch", listOf("c", "b", "a"), r.ordered())
    }

    @Test
    fun capOfThreeRefusesTheFourth() {
        val r = registry()
        assertTrue(r.add("a")); assertTrue(r.add("b")); assertTrue(r.add("c"))
        assertTrue(r.isFull)
        assertFalse(r.add("d"))
        assertEquals(3, r.size)
        assertFalse(r.contains("d"))
    }

    @Test
    fun duplicatesAreRefused() {
        val r = registry()
        assertTrue(r.add("a"))
        assertFalse(r.add("a"))
        assertEquals(1, r.size)
    }

    @Test
    fun mostRecentIsLastShownElseNewest() {
        val r = registry()
        assertNull(r.mostRecent())
        r.add("a"); r.add("b")
        assertEquals("b", r.mostRecent())
        r.markShown("a")
        assertEquals("a", r.mostRecent())
    }

    @Test
    fun removingLastShownFallsBackToNewest() {
        val r = registry()
        r.add("a"); r.add("b"); r.markShown("a")
        assertEquals("a", r.remove("a"))
        assertNull(r.lastShown)
        assertEquals("b", r.mostRecent())
        assertNull(r.remove("missing"))
    }

    @Test
    fun markShownIgnoresUnknownKeys() {
        val r = registry()
        r.add("a")
        r.markShown("zzz")
        assertNull(r.lastShown)
    }
}

class MagnetTest {
    @Test
    fun insideAndOnTheEdgeAreCaptured() {
        assertTrue(Magnet.isCaptured(100f, 100f, 100f, 100f, 50f))
        assertTrue(Magnet.isCaptured(150f, 100f, 100f, 100f, 50f))
    }

    @Test
    fun outsideIsNotCaptured() {
        assertFalse(Magnet.isCaptured(140f, 140f, 100f, 100f, 50f))
        assertFalse(Magnet.isCaptured(100f, 151f, 100f, 100f, 50f))
    }
}
