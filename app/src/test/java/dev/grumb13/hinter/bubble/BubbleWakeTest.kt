package dev.grumb13.hinter.bubble

import android.view.Display
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleWakeTest {

    @Test
    fun commandWakesExactlyThatDisplay() {
        assertEquals("/system/bin/cmd power wakeup --display-id 34", BubbleWake.command(34))
    }

    @Test
    fun onlyOffOrDozingDisplaysAreWoken() {
        assertTrue(BubbleWake.needsWake(Display.STATE_OFF))
        assertTrue(BubbleWake.needsWake(Display.STATE_DOZE))
        assertTrue(BubbleWake.needsWake(Display.STATE_DOZE_SUSPEND))
        assertFalse(BubbleWake.needsWake(Display.STATE_ON))
        assertFalse(BubbleWake.needsWake(Display.STATE_UNKNOWN))
        assertFalse(BubbleWake.needsWake(null))
    }

    @Test
    fun phoneInUseNeedsTheScreenOnAndNoLockScreen() {
        assertTrue(BubbleWake.phoneInUse(Display.STATE_ON, locked = false))
        assertFalse(BubbleWake.phoneInUse(Display.STATE_ON, locked = true))
        assertFalse(BubbleWake.phoneInUse(Display.STATE_OFF, locked = false))
        assertFalse(BubbleWake.phoneInUse(Display.STATE_DOZE, locked = false))
        assertFalse(BubbleWake.phoneInUse(Display.STATE_UNKNOWN, locked = false))
        assertFalse(BubbleWake.phoneInUse(null, locked = false))
    }

    @Test
    fun autoWakeWaitsForTheUnlockBehindTheLockScreen() {
        assertEquals(BubbleWake.AutoWake.PHONE_IN_USE, BubbleWake.autoWake(Display.STATE_ON, locked = false, antiSleep = false))
        assertEquals(BubbleWake.AutoWake.WAIT_FOR_UNLOCK, BubbleWake.autoWake(Display.STATE_ON, locked = true, antiSleep = false))
        assertEquals(BubbleWake.AutoWake.WAIT_FOR_UNLOCK, BubbleWake.autoWake(Display.STATE_OFF, locked = true, antiSleep = false))
        // Anti-sleep: its wake lock should have held the display; wake it anyway.
        assertEquals(BubbleWake.AutoWake.ANTI_SLEEP, BubbleWake.autoWake(Display.STATE_OFF, locked = true, antiSleep = true))
        assertEquals(BubbleWake.AutoWake.PHONE_IN_USE, BubbleWake.autoWake(Display.STATE_ON, locked = false, antiSleep = true))
    }

    @Test
    fun budgetStopsAWakeLoopPerDisplay() {
        val b = BubbleWake.Budget(max = 3, windowMs = 60_000L)
        assertTrue(b.take(34, 0))
        assertTrue(b.take(34, 1_000))
        assertTrue(b.take(34, 2_000))
        assertFalse(b.take(34, 3_000))
        // Another display has its own budget.
        assertTrue(b.take(35, 3_000))
    }

    @Test
    fun budgetRefillsAfterTheWindow() {
        val b = BubbleWake.Budget(max = 2, windowMs = 10_000L)
        assertTrue(b.take(1, 0))
        assertTrue(b.take(1, 5_000))
        assertFalse(b.take(1, 9_999))
        assertTrue(b.take(1, 10_000))
    }

    @Test
    fun forgetResetsTheBudget() {
        val b = BubbleWake.Budget(max = 1, windowMs = 60_000L)
        assertTrue(b.take(7, 0))
        assertFalse(b.take(7, 1))
        b.forget(7)
        assertTrue(b.take(7, 2))
    }
}
