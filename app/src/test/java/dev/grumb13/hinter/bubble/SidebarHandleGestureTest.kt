package dev.grumb13.hinter.bubble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SidebarHandleGestureTest {
    @Test
    fun inwardSwipeFromRightOpens() {
        assertTrue(LookRules.shouldOpenHandle(onRight = true, deltaX = -30f, deltaY = 2f, thresholdPx = 24))
    }

    @Test
    fun inwardSwipeFromLeftOpens() {
        assertTrue(LookRules.shouldOpenHandle(onRight = false, deltaX = 30f, deltaY = 2f, thresholdPx = 24))
    }

    @Test
    fun outwardSwipeDoesNotOpenFromEitherEdge() {
        assertFalse(LookRules.shouldOpenHandle(onRight = true, deltaX = 30f, deltaY = 0f, thresholdPx = 24))
        assertFalse(LookRules.shouldOpenHandle(onRight = false, deltaX = -30f, deltaY = 0f, thresholdPx = 24))
    }

    @Test
    fun tapDoesNotOpen() {
        assertFalse(LookRules.shouldOpenHandle(onRight = true, deltaX = 0f, deltaY = 0f, thresholdPx = 24))
    }

    @Test
    fun verticalDragDoesNotOpen() {
        assertFalse(LookRules.shouldOpenHandle(onRight = true, deltaX = -10f, deltaY = 40f, thresholdPx = 24))
    }

    @Test
    fun movementBelowThresholdDoesNotOpen() {
        assertFalse(LookRules.shouldOpenHandle(onRight = true, deltaX = -23f, deltaY = 0f, thresholdPx = 24))
    }
}
