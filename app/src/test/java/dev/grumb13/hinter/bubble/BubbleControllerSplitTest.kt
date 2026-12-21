package dev.grumb13.hinter.bubble

import android.view.MotionEvent
import dev.grumb13.hinter.lib.ActivityHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleControllerSplitTest {
    @Test
    fun rehomeTimeoutRequiresPositiveEvidenceOnTheNewDisplay() {
        assertTrue(AwakeManager.acceptMove("game", null, null, 18, 18))
        assertTrue(AwakeManager.acceptMove("game", "game", null, 18, -1))
        assertFalse(AwakeManager.acceptMove("game", null, "game", 18, 18))
        assertFalse(AwakeManager.acceptMove("game", null, null, 18, 17))
        assertFalse(AwakeManager.acceptMove("game", null, null, 18, -1))
        assertFalse(AwakeManager.acceptMove("game", null, null, -1, -1))
    }


    // ---- TouchInjector.CoalescingTouchQueue --------------------------------

    @Test
    fun touchQueue_coalescesConsecutiveMovesOnSameDisplay_andRecyclesSuperseded() {
        val recycled = ArrayList<String>()
        val q = TouchInjector.CoalescingTouchQueue<String> { recycled += it }

        assertTrue(q.enqueue("down", 2, null, MotionEvent.ACTION_DOWN))
        assertFalse(q.enqueue("m1", 2, null, MotionEvent.ACTION_MOVE))
        assertFalse(q.enqueue("m2", 2, null, MotionEvent.ACTION_MOVE))
        assertFalse(q.enqueue("m3", 2, null, MotionEvent.ACTION_MOVE))
        assertFalse(q.enqueue("up", 2, null, MotionEvent.ACTION_UP))

        assertEquals(listOf("m1", "m2"), recycled)

        val drained = ArrayList<String>()
        while (true) {
            val next = q.pollOrFinish() ?: break
            drained += next.event
        }
        assertEquals(listOf("down", "m3", "up"), drained)
        assertNull(q.pollOrFinish())
    }

    @Test
    fun touchQueue_doesNotCoalesceAcrossDisplaysOrProbedEvents() {
        val recycled = ArrayList<String>()
        val q = TouchInjector.CoalescingTouchQueue<String> { recycled += it }
        val probe = TouchInjector.TapProbe(1, 2, 10, 20, "1080x2400")

        q.enqueue("m-d2", 2, null, MotionEvent.ACTION_MOVE)
        q.enqueue("m-d3", 3, null, MotionEvent.ACTION_MOVE)
        q.enqueue("m-probed", 3, probe, MotionEvent.ACTION_MOVE)
        q.enqueue("m-after", 3, null, MotionEvent.ACTION_MOVE)

        assertTrue(recycled.isEmpty())
        val drained = ArrayList<String>()
        while (true) {
            val next = q.pollOrFinish() ?: break
            drained += next.event
        }
        assertEquals(listOf("m-d2", "m-d3", "m-probed", "m-after"), drained)
    }

    @Test
    fun touchQueue_clearRecyclesAllPendingAndResetsSchedule() {
        val recycled = ArrayList<String>()
        val q = TouchInjector.CoalescingTouchQueue<String> { recycled += it }

        assertTrue(q.enqueue("e1", 2, null, MotionEvent.ACTION_DOWN))
        assertFalse(q.enqueue("e2", 2, null, MotionEvent.ACTION_UP))
        q.clear()

        assertEquals(listOf("e1", "e2"), recycled)
        assertTrue(q.enqueue("e3", 2, null, MotionEvent.ACTION_DOWN))
    }

    // ---- AwakeManager helpers ----------------------------------------------

    @Test
    fun awakeManager_releaseReplyAndRehomeTopClassification() {
        assertTrue(AwakeManager.isExplicitReleaseAnswer("DONE display 2 released"))
        assertTrue(AwakeManager.isExplicitReleaseAnswer("KEEP display 2 kept"))
        assertFalse(AwakeManager.isExplicitReleaseAnswer("Error: failed"))
        assertFalse(AwakeManager.isExplicitReleaseAnswer(null))

        val homes = setOf("com.google.android.apps.nexuslauncher")
        val own = "dev.grumb13.hinter.debug"
        assertEquals(
            AwakeManager.TopCheck.ON_TOP,
            AwakeManager.classifyTopAfterRehome("com.game", "com.game", own, homes)
        )
        assertEquals(
            AwakeManager.TopCheck.NONE,
            AwakeManager.classifyTopAfterRehome(null, "com.game", own, homes)
        )
        assertEquals(
            AwakeManager.TopCheck.LEFT_TO_HOME,
            AwakeManager.classifyTopAfterRehome("com.google.android.apps.nexuslauncher", "com.game", own, homes)
        )
        assertEquals(
            AwakeManager.TopCheck.LEFT_TO_HOME,
            AwakeManager.classifyTopAfterRehome(own, "com.game", own, homes)
        )
        assertEquals(
            AwakeManager.TopCheck.OTHER_APP,
            AwakeManager.classifyTopAfterRehome("com.android.chrome", "com.game", own, homes)
        )
    }

    @Test
    fun awakeManager_recoveryCooldown_throttlesWithinWindowAndAllowsAfter() {
        assertTrue(AwakeManager.shouldAttemptRecovery(lastAtMs = null, nowMs = 1_000L))
        assertFalse(AwakeManager.shouldAttemptRecovery(lastAtMs = 1_000L, nowMs = 1_000L))
        assertFalse(AwakeManager.shouldAttemptRecovery(lastAtMs = 1_000L, nowMs = 15_999L))
        assertTrue(AwakeManager.shouldAttemptRecovery(lastAtMs = 1_000L, nowMs = 16_000L))
        assertTrue(AwakeManager.shouldAttemptRecovery(lastAtMs = 1_000L, nowMs = 30_000L))
    }

    // ---- DisplayMonitor helpers --------------------------------------------

    @Test
    fun displayMonitor_formattingHelpers() {
        assertEquals("?", DisplayMonitor.formatHz(null))
        assertEquals("60 Hz", DisplayMonitor.formatHz(60.0f))
        assertEquals("120 Hz", DisplayMonitor.formatHz(120.0f))

        assertEquals("", DisplayMonitor.formatBubbleStates(emptyList()))
        assertEquals(
            " (bubble displays: 2 ON, 3 OFF)",
            DisplayMonitor.formatBubbleStates(listOf(2 to "ON", 3 to "OFF"))
        )
    }

    // ---- FullScreenHandoff helpers -----------------------------------------

    @Test
    fun fullScreenHandoff_frontReplyAndRecheckClassification() {
        assertEquals(
            FullScreenHandoff.FrontReply.DONE,
            FullScreenHandoff.classifyFrontReply("${ActivityHelper.FRONT_DONE}ok")
        )
        assertEquals(
            FullScreenHandoff.FrontReply.KEEP,
            FullScreenHandoff.classifyFrontReply("${ActivityHelper.FRONT_KEEP}kept")
        )
        assertEquals(
            FullScreenHandoff.FrontReply.FALLBACK,
            FullScreenHandoff.classifyFrontReply("Error: failed")
        )
        assertEquals(
            FullScreenHandoff.FrontReply.FALLBACK,
            FullScreenHandoff.classifyFrontReply(null)
        )

        assertEquals(
            FullScreenHandoff.RecheckVerdict.STILL_IN_FRONT,
            FullScreenHandoff.classifyRecheck("com.game", "com.game", superseded = false, userLeft = false)
        )
        assertEquals(
            FullScreenHandoff.RecheckVerdict.UNKNOWN,
            FullScreenHandoff.classifyRecheck(null, "com.game", superseded = false, userLeft = false)
        )
        assertEquals(
            FullScreenHandoff.RecheckVerdict.SUPERSEDED,
            FullScreenHandoff.classifyRecheck("com.other", "com.game", superseded = true, userLeft = false)
        )
        assertEquals(
            FullScreenHandoff.RecheckVerdict.USER_LEFT,
            FullScreenHandoff.classifyRecheck("com.launcher", "com.game", superseded = false, userLeft = true)
        )
        assertEquals(
            FullScreenHandoff.RecheckVerdict.RELAUNCH,
            FullScreenHandoff.classifyRecheck("com.other", "com.game", superseded = false, userLeft = false)
        )
    }

    // ---- ExpandedWindow vertical slide geometry ----------------------------

    @Test
    fun expandedWindow_verticalSlideFromBottom_movesIncomingUpAndOutgoingUpWithFade() {
        val start = ExpandedWindow.verticalSlideFrame(height = 1000f, fromBottom = true, progress = 0f)
        assertEquals(220f, start.incomingY, 0.01f)
        assertEquals(0f, start.outgoingY, 0.01f)
        assertEquals(1f, start.outgoingAlpha, 0.01f)
        assertEquals(0f, start.incomingAlpha, 0.01f)
        assertEquals(0.955f, start.incomingScale, 0.001f)

        val mid = ExpandedWindow.verticalSlideFrame(height = 1000f, fromBottom = true, progress = 0.5f)
        assertEquals(110f, mid.incomingY, 0.01f)
        assertEquals(-80f, mid.outgoingY, 0.01f)
        assertTrue(mid.outgoingAlpha in 0.1f..0.4f)
        assertTrue(mid.incomingAlpha in 0.8f..1f)

        val end = ExpandedWindow.verticalSlideFrame(height = 1000f, fromBottom = true, progress = 1f)
        assertEquals(0f, end.incomingY, 0.01f)
        assertEquals(-160f, end.outgoingY, 0.01f)
        assertEquals(0f, end.outgoingAlpha, 0.01f)
        assertEquals(1f, end.incomingAlpha, 0.01f)
        assertEquals(1f, end.incomingScale, 0.001f)
    }

    @Test
    fun expandedWindow_verticalSlideFromTop_movesIncomingDownAndOutgoingDownWithFade() {
        val start = ExpandedWindow.verticalSlideFrame(height = 1000f, fromBottom = false, progress = 0f)
        assertEquals(-220f, start.incomingY, 0.01f)
        assertEquals(0f, start.outgoingY, 0.01f)
        assertEquals(1f, start.outgoingAlpha, 0.01f)

        val end = ExpandedWindow.verticalSlideFrame(height = 1000f, fromBottom = false, progress = 1f)
        assertEquals(0f, end.incomingY, 0.01f)
        assertEquals(160f, end.outgoingY, 0.01f)
        assertEquals(0f, end.outgoingAlpha, 0.01f)
        assertEquals(1f, end.incomingAlpha, 0.01f)
    }
}
