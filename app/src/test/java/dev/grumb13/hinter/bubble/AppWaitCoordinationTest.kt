package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppWaitCoordinationTest {

    @Test
    fun launchGate_tracksQueuedStartedPlaced_andIgnoresLateTransitions() {
        val gate = AppLaunchGate("com.app", sessionId = 7L, displayId = 12)
        assertEquals(AppLaunchPhase.QUEUED, gate.phase)
        assertTrue(gate.pending)

        assertTrue(gate.started())
        assertFalse(gate.started())
        assertEquals(AppLaunchPhase.STARTED, gate.phase)
        assertTrue(gate.pending)

        assertTrue(gate.placed())
        assertFalse(gate.pending)
        assertEquals(AppLaunchPhase.PLACED, gate.phase)
        // A late finish/start cannot erase placement.
        assertFalse(gate.finish())
        assertFalse(gate.started())
        assertEquals(AppLaunchPhase.PLACED, gate.phase)
    }

    @Test
    fun launchGate_finishedWithoutPlacement_endsPending() {
        val gate = AppLaunchGate("com.app", sessionId = 4L, displayId = 9)
        assertTrue(gate.started())
        assertTrue(gate.finish())
        assertFalse(gate.pending)
        assertEquals(AppLaunchPhase.FINISHED, gate.phase)
        assertFalse(gate.placed())
        assertFalse(gate.finish())
    }

    @Test
    fun tracker_staleSessionOrDisplayCannotAdvanceReopenedApp() {
        val tracker = AppPlacementTracker()
        tracker.queued("com.app", sessionId = 1L, displayId = 10)
        assertTrue(tracker.isPending("com.app", 1L))

        assertFalse(tracker.started("com.app", sessionId = 2L, displayId = 10))
        assertFalse(tracker.started("com.app", sessionId = 1L, displayId = 11))
        assertFalse(tracker.finished("com.app", sessionId = 2L, displayId = 10))
        assertFalse(tracker.finished("com.app", sessionId = 1L, displayId = 11))
        assertTrue(tracker.isPending("com.app", 1L))
        assertEquals(10, tracker.pendingDisplayId("com.app", 1L))
        assertEquals(AppLaunchPhase.QUEUED, tracker.phase("com.app", 1L))

        // Same package re-opened with a new session and display replaces the old gate.
        tracker.queued("com.app", sessionId = 2L, displayId = 11)
        assertFalse(tracker.isPending("com.app", 1L))
        assertTrue(tracker.isPending("com.app", 2L))
        assertEquals(11, tracker.pendingDisplayId("com.app", 2L))

        // Old session/display completions are stale and leave the new launch pending.
        assertFalse(tracker.started("com.app", sessionId = 1L, displayId = 10))
        assertFalse(tracker.placed("com.app", sessionId = 1L, displayId = 10))
        assertFalse(tracker.finished("com.app", sessionId = 1L, displayId = 10))
        assertTrue(tracker.isPending("com.app", 2L))
        assertEquals(AppLaunchPhase.QUEUED, tracker.phase("com.app", 2L))

        assertTrue(tracker.started("com.app", sessionId = 2L, displayId = 11))
        assertTrue(tracker.placed("com.app", sessionId = 2L, displayId = 11))
        assertFalse(tracker.isPending("com.app", 2L))
        assertEquals(AppLaunchPhase.PLACED, tracker.phase("com.app", 2L))
        // A late finish from the same new identity does not undo placement.
        assertFalse(tracker.finished("com.app", sessionId = 2L, displayId = 11))
    }

    @Test
    fun deadline_defersWhileLaunchPending_thenShowsAtHardBound() {
        val start = 10_000L
        val soft = ExpandedWindow.COVER_MAX_MS
        val hard = AppWaitDeadline.hardDeadline(start, soft)
        assertEquals(start + soft + AppWaitDeadline.EXTRA_LAUNCH_WAIT_MS, hard)

        // At the normal 1500 ms cover timeout with a queued/started launch: hold.
        assertEquals(
            AppWaitDeadlineAction.DEFER,
            AppWaitDeadline.decide(start + soft, start, soft, placed = false, launchPending = true)
        )
        assertEquals(
            AppWaitDeadlineAction.DEFER,
            AppWaitDeadline.decide(hard - 1L, start, soft, placed = false, launchPending = true)
        )
        // Hard bound still finishes, so a lost callback cannot hold the cover forever.
        assertEquals(
            AppWaitDeadlineAction.SHOW_AT_HARD_LIMIT,
            AppWaitDeadline.decide(hard, start, soft, placed = false, launchPending = true)
        )
        assertEquals(
            AppWaitDeadlineAction.SHOW_AT_HARD_LIMIT,
            AppWaitDeadline.decide(hard + 500L, start, soft, placed = false, launchPending = true)
        )
    }

    @Test
    fun deadline_showsNormallyWhenPlacedOrLaunchNoLongerPending() {
        val start = 5_000L
        val soft = ExpandedWindow.COVER_MAX_MS
        assertEquals(
            AppWaitDeadlineAction.SHOW_NOW,
            AppWaitDeadline.decide(start + soft, start, soft, placed = true, launchPending = true)
        )
        assertEquals(
            AppWaitDeadlineAction.SHOW_NOW,
            AppWaitDeadline.decide(start + soft, start, soft, placed = false, launchPending = false)
        )
    }

    @Test
    fun queuedLaunchPastCoverTimeout_thenFinishEndsWaitInsteadOfHardLimit() {
        val tracker = AppPlacementTracker()
        tracker.queued("com.app", sessionId = 3L, displayId = 5)
        assertTrue(tracker.started("com.app", sessionId = 3L, displayId = 5))

        // 1500 ms timeout sees the launch still pending -> defer.
        assertEquals(
            AppWaitDeadlineAction.DEFER,
            AppWaitDeadline.decide(1_500L, 0L, 1_500L, placed = false, launchPending = tracker.isPending("com.app", 3L))
        )

        // Stale finish (old session/display) does nothing; the real finish clears pending.
        assertFalse(tracker.finished("com.app", sessionId = 3L, displayId = 6))
        assertTrue(tracker.isPending("com.app", 3L))
        assertTrue(tracker.finished("com.app", sessionId = 3L, displayId = 5))
        assertFalse(tracker.isPending("com.app", 3L))

        // With the launch terminal, the wait shows without polling or waiting for the hard bound.
        assertEquals(
            AppWaitDeadlineAction.SHOW_NOW,
            AppWaitDeadline.decide(1_600L, 0L, 1_500L, placed = false, launchPending = tracker.isPending("com.app", 3L))
        )
    }

    @Test
    fun clearDropsPendingLaunchForShutdownOrHiddenWindow() {
        val tracker = AppPlacementTracker()
        tracker.queued("com.app", sessionId = 8L, displayId = 14)
        assertTrue(tracker.isPending("com.app", 8L))
        tracker.clear()
        assertFalse(tracker.isPending("com.app", 8L))
        assertFalse(tracker.finished("com.app", sessionId = 8L, displayId = 14))
    }
}
