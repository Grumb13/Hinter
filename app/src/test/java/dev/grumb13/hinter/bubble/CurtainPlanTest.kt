package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CurtainPlanTest {
    @Test
    fun curtainForTheAppInFrontWithItsPicture() {
        val u = CurtainPlan.use(wasInFront = true, hasPicture = true, screenShape = true, alreadyOpen = false)
        assertTrue(u.curtain)
        assertEquals("the app was in front", u.why)
    }

    @Test
    fun noCurtainWhenTheAppWasNotInFront() {
        val u = CurtainPlan.use(wasInFront = false, hasPicture = true, screenShape = true, alreadyOpen = false)
        assertFalse(u.curtain)
        assertEquals("the app was not in front", u.why)
    }

    @Test
    fun noCurtainWithoutAPicture() {
        val u = CurtainPlan.use(wasInFront = true, hasPicture = false, screenShape = true, alreadyOpen = false)
        assertFalse(u.curtain)
        assertEquals("no picture of the app", u.why)
    }

    @Test
    fun noCurtainForALandscapeApp() {
        val u = CurtainPlan.use(wasInFront = true, hasPicture = true, screenShape = false, alreadyOpen = false)
        assertFalse(u.curtain)
        assertEquals("the app is not in the screen's shape", u.why)
    }

    @Test
    fun oneCurtainAtATime() {
        val u = CurtainPlan.use(wasInFront = true, hasPicture = true, screenShape = true, alreadyOpen = true)
        assertFalse(u.curtain)
        assertEquals("a curtain is already open", u.why)
    }

    @Test
    fun onceIsTakenOnlyByTheFirstCaller() {
        val once = CurtainPlan.Once()
        assertFalse(once.taken)
        assertTrue(once.take())
        assertFalse(once.take())
        assertTrue(once.taken)
    }
}
