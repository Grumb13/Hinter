package dev.grumb13.hinter.bubble

import android.content.pm.ActivityInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoOrientationPolicyTest {

    private fun started(
        policy: AutoOrientationPolicy,
        pkg: String = "com.example.notes",
        displayId: Int = 7,
        game: Boolean = false,
        manual: Boolean? = null,
        baseline: Boolean = false,
        current: Boolean = false,
        sessionId: Long = 42L
    ): OrientationWatch {
        val r = policy.begin(pkg, displayId, game, manual, baseline, current, sessionId)
        assertTrue("expected watch start, got $r", r is WatchStart.Started)
        return (r as WatchStart.Started).watch
    }

    @Test
    fun screenOrientationRequestMapsToAForcedShape() {
        assertEquals(true, ScreenOrientationMapping.landscape(0))   // LANDSCAPE
        assertEquals(true, ScreenOrientationMapping.landscape(6))   // SENSOR_LANDSCAPE
        assertEquals(true, ScreenOrientationMapping.landscape(8))   // REVERSE_LANDSCAPE
        assertEquals(true, ScreenOrientationMapping.landscape(11))  // USER_LANDSCAPE
        assertEquals(false, ScreenOrientationMapping.landscape(1))  // PORTRAIT
        assertEquals(false, ScreenOrientationMapping.landscape(7))  // SENSOR_PORTRAIT
        assertEquals(false, ScreenOrientationMapping.landscape(9))  // REVERSE_PORTRAIT
        assertEquals(false, ScreenOrientationMapping.landscape(12)) // USER_PORTRAIT
        assertNull(ScreenOrientationMapping.landscape(-1))          // UNSPECIFIED
        assertNull(ScreenOrientationMapping.landscape(4))           // SENSOR
        assertNull(ScreenOrientationMapping.landscape(10))          // FULL_SENSOR
        assertNull(ScreenOrientationMapping.landscape(14))          // LOCKED
        assertNull(ScreenOrientationMapping.landscape(99))
    }

    @Test
    fun shownAppsAreWatchedExceptNonGamesWithManualPreference() {
        val policy = AutoOrientationPolicy()
        // Games are watched too (for genuine runtime requests only).
        val game = started(policy, pkg = "com.example.game", displayId = 3, game = true, manual = true)
        assertTrue(game.isGame)
        assertNull(policy.watch()?.lastActivity)
        // Non-games with a manual preference stay on the manual engine.
        assertEquals(
            OrientationSkip.MANUAL_PREFERENCE,
            (policy.begin("notes", 3, false, true, false, false) as WatchStart.Skipped).reason
        )
        assertNull(policy.watch())
        assertEquals(
            OrientationSkip.NO_DISPLAY,
            (policy.begin("notes", -1, false, null, false, false) as WatchStart.Skipped).reason
        )
        val watch = started(policy)
        assertEquals("com.example.notes", watch.pkg)
        assertEquals(7, watch.displayId)
        assertFalse(watch.autoChanged)
        assertFalse(watch.isGame)
    }

    @Test
    fun gameHonorsRuntimeOrientationEvenWithManualPreferenceAndKeepsShapeOnExit() {
        val policy = AutoOrientationPolicy()
        val w = started(policy, pkg = "com.example.game", game = true, manual = true, baseline = false, current = false)

        val turn = policy.onOrientation(w.generation, w.displayId, 6, 1_000L)
        assertTrue(turn is OrientationStep.Turn)
        assertTrue((turn as OrientationStep.Turn).landscape)
        val after = policy.onTurnResult(w.generation, true, 1_001L)!!
        assertTrue(after.currentLandscape)
        assertTrue(after.autoChanged)

        // Explicit runtime portrait request still wins over the manual landscape pref.
        assertEquals(
            OrientationSkip.ECHO,
            (policy.onOrientation(w.generation, w.displayId, 1, 1_200L) as OrientationStep.Ignored).reason
        )
        assertTrue(policy.onOrientation(w.generation, w.displayId, 1, 2_000L) is OrientationStep.Turn)

        // Leaving the panel never restores a game to the manifest baseline.
        val end = policy.end(w.generation, restore = true) as WatchEnd.Stopped
        assertFalse(end.restored)
        assertEquals(OrientationSkip.GAME_KEEPS_SHAPE, end.reason)
    }

    @Test
    fun gameNeverInfersTurnFromTopActivityUnspecifiedOrManifest() {
        val policy = AutoOrientationPolicy()
        val w = started(policy, pkg = "com.example.game", game = true, baseline = false, current = false)

        val top = policy.onTopActivity(
            w.generation, w.displayId, w.pkg, ".GameActivity", ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        ) as OrientationStep.Ignored
        assertEquals(OrientationSkip.GAME, top.reason)
        assertNull(policy.watch()?.lastActivity)

        val unspecified = policy.onOrientation(w.generation, w.displayId, ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, 1_000L)
        assertEquals(OrientationSkip.UNMAPPED_ORIENTATION, (unspecified as OrientationStep.Ignored).reason)
        assertFalse(policy.watch()!!.currentLandscape)

        // Only an explicit runtime portrait/landscape request turns the display.
        assertTrue(policy.onOrientation(w.generation, w.displayId, 0, 1_100L) is OrientationStep.Turn)
    }

    @Test
    fun requestedLandscapeTurnsTheShownDisplay() {
        val policy = AutoOrientationPolicy()
        val w = started(policy)
        val decision = policy.onOrientation(w.generation, w.displayId, 0, 1_000L)
        assertTrue(decision is OrientationStep.Turn)
        val turn = decision as OrientationStep.Turn
        assertTrue(turn.landscape)
        assertEquals(0, turn.orientation)
        val after = policy.onTurnResult(w.generation, true, 1_001L)
        assertTrue(after!!.currentLandscape)
        assertTrue(after.autoChanged)
    }

    @Test
    fun unmappedRequestOrientationIsIgnored() {
        val policy = AutoOrientationPolicy()
        val w = started(policy)
        val d = policy.onOrientation(w.generation, w.displayId, 4, 1_000L) as OrientationStep.Ignored
        assertEquals(OrientationSkip.UNMAPPED_ORIENTATION, d.reason)
        assertFalse(policy.onTurnResult(w.generation, true, 1_001L) != null)
    }

    @Test
    fun repeatedShapeAndEchoAfterOwnTurnDoNotLoop() {
        val policy = AutoOrientationPolicy(echoGuardMs = 500L)
        val w = started(policy)
        // Portrait already: a portrait callback must not resize at all.
        assertEquals(
            OrientationSkip.SAME_SHAPE,
            (policy.onOrientation(w.generation, w.displayId, 1, 1_000L) as OrientationStep.Ignored).reason
        )
        val turn = policy.onOrientation(w.generation, w.displayId, 0, 1_100L) as OrientationStep.Turn
        assertEquals(7, turn.watch.displayId)
        assertTrue(policy.onTurnResult(w.generation, true, 1_101L) != null)

        // A callback caused by our own resize is ignored during the guard.
        assertEquals(
            OrientationSkip.ECHO,
            (policy.onOrientation(w.generation, w.displayId, 1, 1_200L) as OrientationStep.Ignored).reason
        )
        assertEquals(
            OrientationSkip.ECHO,
            (policy.onOrientation(w.generation, w.displayId, 0, 1_300L) as OrientationStep.Ignored).reason
        )
        // Same shape is still ignored even after the guard.
        assertEquals(
            OrientationSkip.SAME_SHAPE,
            (policy.onOrientation(w.generation, w.displayId, 0, 2_000L) as OrientationStep.Ignored).reason
        )
        // A real new request after the guard is allowed.
        assertTrue(policy.onOrientation(w.generation, w.displayId, 1, 2_001L) is OrientationStep.Turn)
    }

    @Test
    fun aSecondEventWhileATurnIsInFlightIsIgnored() {
        val policy = AutoOrientationPolicy(echoGuardMs = 100L)
        val w = started(policy)
        assertTrue(policy.onOrientation(w.generation, w.displayId, 0, 1_000L) is OrientationStep.Turn)
        val ignored = policy.onOrientation(w.generation, w.displayId, 1, 1_010L) as OrientationStep.Ignored
        assertEquals(OrientationSkip.IN_FLIGHT, ignored.reason)
    }

    @Test
    fun failedTurnDoesNotMarkTemporaryChangeAndGuardsRetries() {
        val policy = AutoOrientationPolicy(echoGuardMs = 400L)
        val w = started(policy)
        assertTrue(policy.onOrientation(w.generation, w.displayId, 0, 1_000L) is OrientationStep.Turn)
        val after = policy.onTurnResult(w.generation, false, 1_010L)!!
        assertFalse(after.currentLandscape)
        assertFalse(after.autoChanged)
        assertEquals(
            OrientationSkip.ECHO,
            (policy.onOrientation(w.generation, w.displayId, 0, 1_100L) as OrientationStep.Ignored).reason
        )
    }

    @Test
    fun staleWatchGenerationAndDisplayAreIgnored() {
        val policy = AutoOrientationPolicy()
        val first = started(policy)
        val second = started(policy, pkg = "com.example.other", displayId = 9)
        assertTrue(second.generation > first.generation)
        assertEquals(
            OrientationSkip.STALE_WATCH,
            (policy.onOrientation(first.generation, second.displayId, 1, 1_000L) as OrientationStep.Ignored).reason
        )
        assertEquals(
            OrientationSkip.STALE_DISPLAY,
            (policy.onOrientation(second.generation, first.displayId, 1, 1_000L) as OrientationStep.Ignored).reason
        )
    }

    @Test
    fun eventsAfterDetachAreNotWatched() {
        val policy = AutoOrientationPolicy()
        val w = started(policy)
        val end = policy.end(w.generation, restore = true)
        assertTrue(end is WatchEnd.Stopped)
        assertNull(policy.watch())
        assertEquals(
            OrientationSkip.NOT_WATCHING,
            (policy.onOrientation(w.generation, w.displayId, 1, 1_000L) as OrientationStep.Ignored).reason
        )
    }

    @Test
    fun exitRestoresTheTemporaryShapeOnlyAfterAnAutomaticTurn() {
        val policy = AutoOrientationPolicy()
        val w = started(policy, baseline = false, current = false)
        // No automatic turn happened: exiting has nothing to restore.
        val untouched = policy.end(w.generation, restore = true) as WatchEnd.Stopped
        assertFalse(untouched.restored)
        assertEquals(OrientationSkip.NO_TEMPORARY_CHANGE, untouched.reason)

        val w2 = started(policy, baseline = false, current = false)
        assertTrue(policy.onOrientation(w2.generation, w2.displayId, 0, 1_000L) is OrientationStep.Turn)
        policy.onTurnResult(w2.generation, true, 1_001L)
        val restore = policy.end(w2.generation, restore = true) as WatchEnd.Restore
        assertFalse(restore.landscape)
        assertEquals(w2.pkg, restore.pkg)
        assertEquals(w2.displayId, restore.displayId)
        assertTrue(policy.end(w2.generation, restore = true) is WatchEnd.None)
    }

    @Test
    fun manualChoiceAndCloseExitDoNotRestoreTemporaryOrientation() {
        val policy = AutoOrientationPolicy()
        val w = started(policy, baseline = false, current = false)
        assertTrue(policy.onOrientation(w.generation, w.displayId, 0, 1_000L) is OrientationStep.Turn)
        policy.onTurnResult(w.generation, true, 1_001L)
        val stopped = policy.end(w.generation, restore = false) as WatchEnd.Stopped
        assertFalse(stopped.restored)
        assertEquals(OrientationSkip.RESTORE_DISABLED, stopped.reason)
    }

    @Test
    fun turningBackToBaselineClearsTemporaryChange() {
        val policy = AutoOrientationPolicy(echoGuardMs = 100L)
        val w = started(policy, baseline = false, current = false)
        assertTrue(policy.onOrientation(w.generation, w.displayId, 0, 1_000L) is OrientationStep.Turn)
        val turned = policy.onTurnResult(w.generation, true, 1_001L)!!
        assertTrue(turned.autoChanged)
        assertTrue(policy.onOrientation(w.generation, w.displayId, 1, 2_000L) is OrientationStep.Turn)
        val back = policy.onTurnResult(w.generation, true, 2_001L)!!
        assertFalse(back.currentLandscape)
        assertFalse(back.autoChanged)
        val end = policy.end(w.generation, restore = true) as WatchEnd.Stopped
        assertEquals(OrientationSkip.NO_TEMPORARY_CHANGE, end.reason)
    }

    @Test
    fun failedVerificationRevertsPolicyShape() {
        val policy = AutoOrientationPolicy()
        val w = started(policy)
        assertTrue(policy.onOrientation(w.generation, w.displayId, 0, 1_000L) is OrientationStep.Turn)
        policy.onTurnResult(w.generation, true, 1_001L)
        val reverted = policy.onShapeChanged(w.pkg, w.displayId, false, 1_500L)!!
        assertFalse(reverted.currentLandscape)
        assertFalse(reverted.autoChanged)
    }

    @Test
    fun rebindDisplayKeepsTemporaryChangeAndRejectsOldDisplayEvents() {
        val policy = AutoOrientationPolicy()
        val w = started(policy, baseline = false, current = false)
        assertTrue(policy.onOrientation(w.generation, w.displayId, 0, 1_000L) is OrientationStep.Turn)
        policy.onTurnResult(w.generation, true, 1_001L)
        val rebound = policy.rebindDisplay(w.generation, 11)!!
        assertEquals(11, rebound.displayId)
        assertTrue(rebound.generation > w.generation)
        assertTrue(rebound.currentLandscape)
        assertTrue(rebound.autoChanged)
        assertEquals(
            OrientationSkip.STALE_DISPLAY,
            (policy.onOrientation(rebound.generation, w.displayId, 1, 2_000L) as OrientationStep.Ignored).reason
        )
        val restore = policy.end(rebound.generation, restore = true) as WatchEnd.Restore
        assertFalse(restore.landscape)
    }

    @Test
    fun staleEndDoesNotDetachANewerWatch() {
        val policy = AutoOrientationPolicy()
        val old = started(policy)
        val new = started(policy, pkg = "com.example.new", displayId = 12)
        assertTrue(policy.end(old.generation, restore = true) is WatchEnd.None)
        assertEquals(new.generation, policy.watch()!!.generation)
    }

    @Test
    fun backToPortraitActivityWithoutOrientationRequestRestoresBaseline() {
        val policy = AutoOrientationPolicy()
        val w = started(policy, baseline = false, current = false)
        // Landscape video request turns the display; player activity is on top.
        assertTrue(policy.onOrientation(w.generation, w.displayId, 6, 1_000L) is OrientationStep.Turn)
        policy.onTurnResult(w.generation, true, 1_001L)
        assertTrue(policy.watch()!!.autoChanged)

        // First observation of the player activity (unspecified) only records it.
        val first = policy.onTopActivity(
            w.generation, w.displayId, w.pkg, ".PlayerActivity", ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        ) as OrientationStep.Ignored
        assertEquals(OrientationSkip.UNMAPPED_ORIENTATION, first.reason)
        assertEquals("${w.pkg}/.PlayerActivity", policy.watch()!!.lastActivity)

        // Back to a portrait activity without an explicit orientation request.
        val restore = policy.onTopActivity(
            w.generation, w.displayId, w.pkg, ".HomeActivity", ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        )
        assertTrue(restore is OrientationStep.Turn)
        val turn = restore as OrientationStep.Turn
        assertFalse(turn.landscape)
        val done = policy.onTurnResult(w.generation, true, 1_500L)!!
        assertFalse(done.currentLandscape)
        assertFalse(done.autoChanged)
    }

    @Test
    fun backToExplicitPortraitActivityRestoresEvenWithoutPriorTopObservation() {
        val policy = AutoOrientationPolicy()
        val w = started(policy, baseline = false, current = false)
        assertTrue(policy.onOrientation(w.generation, w.displayId, 0, 1_000L) is OrientationStep.Turn)
        policy.onTurnResult(w.generation, true, 1_001L)

        val turn = policy.onTopActivity(
            w.generation, w.displayId, w.pkg, ".HomeActivity", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        )
        assertTrue(turn is OrientationStep.Turn)
        assertFalse((turn as OrientationStep.Turn).landscape)
        assertFalse(policy.onTurnResult(w.generation, true, 1_200L)!!.autoChanged)
    }

    @Test
    fun topActivityWithoutAutomaticChangeDoesNotTurnAndRepeatsAreIgnored() {
        val policy = AutoOrientationPolicy()
        val w = started(policy, baseline = false, current = false)
        val portrait = policy.onTopActivity(
            w.generation, w.displayId, w.pkg, ".HomeActivity", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        ) as OrientationStep.Ignored
        assertEquals(OrientationSkip.SAME_SHAPE, portrait.reason)
        val repeat = policy.onTopActivity(
            w.generation, w.displayId, w.pkg, ".HomeActivity", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        ) as OrientationStep.Ignored
        assertEquals(OrientationSkip.SAME_ACTIVITY, repeat.reason)
    }

    @Test
    fun topActivityForAnotherPackageIsIgnoredAndDoesNotOverwriteLastActivity() {
        val policy = AutoOrientationPolicy()
        val w = started(policy, baseline = false, current = false)
        assertEquals(
            OrientationSkip.OTHER_APP,
            (policy.onTopActivity(
                w.generation, w.displayId, "com.other.launcher", "com.other.launcher/.Home", 1
            ) as OrientationStep.Ignored).reason
        )
        assertNull(policy.watch()!!.lastActivity)
        assertTrue(policy.onOrientation(w.generation, w.displayId, 0, 1_000L) is OrientationStep.Turn)
        policy.onTurnResult(w.generation, true, 1_001L)
        // Establish the player, then return to a non-forced portrait activity.
        policy.onTopActivity(w.generation, w.displayId, w.pkg, ".PlayerActivity", -1)
        val back = policy.onTopActivity(w.generation, w.displayId, w.pkg, ".HomeActivity", -1)
        assertTrue(back is OrientationStep.Turn)
        assertFalse((back as OrientationStep.Turn).landscape)
    }

    @Test
    fun topActivityStaleWatchDisplayAndInFlightAreIgnored() {
        val policy = AutoOrientationPolicy()
        val w = started(policy, baseline = false, current = false)
        assertEquals(
            OrientationSkip.STALE_WATCH,
            (policy.onTopActivity(w.generation + 1, w.displayId, w.pkg, ".Home", 1) as OrientationStep.Ignored).reason
        )
        assertEquals(
            OrientationSkip.STALE_DISPLAY,
            (policy.onTopActivity(w.generation, w.displayId + 1, w.pkg, ".Home", 1) as OrientationStep.Ignored).reason
        )
        assertTrue(policy.onOrientation(w.generation, w.displayId, 0, 1_000L) is OrientationStep.Turn)
        assertEquals(
            OrientationSkip.IN_FLIGHT,
            (policy.onTopActivity(w.generation, w.displayId, w.pkg, ".Home", 1) as OrientationStep.Ignored).reason
        )
    }

    @Test
    fun manifestDeclarationAloneNeverLocksTheScreen() {
        val policy = AutoOrientationPolicy()
        val w = started(policy, baseline = false, current = false)
        policy.onTopActivity(
            w.generation, w.displayId, w.pkg, ".HomeActivity", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        )
        assertNull(policy.lock(w.pkg, 100L))
        assertNull(policy.lockedLandscape(w.pkg, 100L))
        assertEquals(ManualOrientationDecision.Proceed, policy.preflightManual(w.pkg, true, 100L))

        // A declared landscape request turns automatically, but still proves nothing live.
        assertTrue(
            policy.onTopActivity(
                w.generation, w.displayId, w.pkg, ".VideoActivity", ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            ) is OrientationStep.Turn
        )
        policy.onTurnResult(w.generation, true, 101L)
        assertNull(policy.lock(w.pkg, 102L))
        assertEquals(ManualOrientationDecision.Proceed, policy.preflightManual(w.pkg, false, 102L))
    }

    @Test
    fun explicitRuntimeRequestMatchingCurrentShapeLocksUntilANewOrientationOrActivity() {
        val policy = AutoOrientationPolicy()
        val w = started(policy, baseline = false, current = false)
        // An explicit portrait request matches the current portrait shape.
        val same = policy.onOrientation(w.generation, w.displayId, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, 1_000L)
        assertEquals(OrientationSkip.SAME_SHAPE, (same as OrientationStep.Ignored).reason)
        val lock = policy.lock(w.pkg, 1_000L)
        assertEquals(false, lock?.landscape)
        assertNull(lock?.expiresAtMs)
        assertEquals(false, policy.lockedLandscape(w.pkg, 1_000L))
        assertNull(policy.lockedLandscape("com.other.app", 1_000L))
        assertNull(policy.lock("com.other.app", 1_000L))
        // Runtime evidence stays live while the shape and screen agree.
        assertEquals(false, policy.lockedLandscape(w.pkg, 90_000L))

        // A new explicit runtime request that differs from the current shape is not a lock yet.
        val turn = policy.onOrientation(w.generation, w.displayId, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, 2_000L)
        assertTrue(turn is OrientationStep.Turn)
        assertNull(policy.lock(w.pkg, 2_000L))
        policy.onTurnResult(w.generation, true, 2_001L)
        assertEquals(true, policy.lockedLandscape(w.pkg, 2_001L))

        // A new activity clears the runtime evidence: manifest alone is not enough.
        policy.onTopActivity(
            w.generation, w.displayId, w.pkg, ".HomeActivity", ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        )
        assertNull(policy.lock(w.pkg, 2_002L))
        assertEquals(ManualOrientationDecision.Proceed, policy.preflightManual(w.pkg, false, 2_002L))
    }

    @Test
    fun echoAndInFlightEventsDoNotCreateALockAndFlexibleRequestsClearIt() {
        val policy = AutoOrientationPolicy(echoGuardMs = 500L)
        val w = started(policy, baseline = false, current = false)
        policy.onOrientation(w.generation, w.displayId, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, 1_000L)
        assertEquals(false, policy.lockedLandscape(w.pkg, 1_000L))

        val turn = policy.onOrientation(w.generation, w.displayId, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, 1_100L)
        assertTrue(turn is OrientationStep.Turn)
        assertNull(policy.lock(w.pkg, 1_100L))
        val inFlight = policy.onOrientation(w.generation, w.displayId, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, 1_150L)
        assertEquals(OrientationSkip.IN_FLIGHT, (inFlight as OrientationStep.Ignored).reason)
        policy.onTurnResult(w.generation, true, 1_200L)
        assertEquals(true, policy.lockedLandscape(w.pkg, 1_200L))

        // Echo of our own resize is neither new evidence nor a conflict.
        val echo = policy.onOrientation(w.generation, w.displayId, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, 1_300L)
        assertEquals(OrientationSkip.ECHO, (echo as OrientationStep.Ignored).reason)
        assertEquals(true, policy.lockedLandscape(w.pkg, 1_300L))

        val same = policy.onOrientation(w.generation, w.displayId, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, 1_700L)
        assertEquals(OrientationSkip.SAME_SHAPE, (same as OrientationStep.Ignored).reason)
        assertEquals(true, policy.lockedLandscape(w.pkg, 1_700L))

        // A genuine flexible runtime request means unknown: permit manual choice.
        val flexible = policy.onOrientation(w.generation, w.displayId, ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR, 2_200L)
        assertEquals(OrientationSkip.UNMAPPED_ORIENTATION, (flexible as OrientationStep.Ignored).reason)
        assertNull(policy.lock(w.pkg, 2_200L))
        assertEquals(ManualOrientationDecision.Proceed, policy.preflightManual(w.pkg, false, 2_200L))
    }

    @Test
    fun rejectedManualAttemptLocksOnlySameScreenDirectionForTenMonotonicSeconds() {
        val policy = AutoOrientationPolicy()
        val w = started(policy, baseline = false, current = false)
        val key = "${w.pkg}/.HomeActivity"
        policy.onTopActivity(
            w.generation, w.displayId, w.pkg, ".HomeActivity", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        )
        assertTrue(policy.recordRejectedManual(w.pkg, 42L, w.displayId, key, false, 10_000L))
        val lock = policy.lock(w.pkg, 10_000L)
        assertEquals(false, lock?.landscape)
        assertEquals(20_000L, lock?.expiresAtMs)
        assertEquals(false, policy.lockedLandscape(w.pkg, 19_999L))
        // ONLY ten seconds, monotonic.
        assertNull(policy.lock(w.pkg, 20_000L))
        assertEquals(ManualOrientationDecision.Proceed, policy.preflightManual(w.pkg, true, 20_000L))
        assertNull(policy.lock(w.pkg, 20_001L))

        // Scope is the same session, display, activity and direction.
        assertFalse(policy.recordRejectedManual(w.pkg, 99L, w.displayId, key, false, 30_000L))
        assertFalse(policy.recordRejectedManual(w.pkg, 42L, w.displayId + 1, key, false, 30_000L))
        assertFalse(policy.recordRejectedManual(w.pkg, 42L, w.displayId, "${w.pkg}/.Other", false, 30_000L))
        assertFalse(policy.recordRejectedManual(w.pkg, 42L, w.displayId, key, true, 30_000L))
        assertFalse(policy.recordRejectedManual("com.other.app", 42L, w.displayId, key, false, 30_000L))
        assertNull(policy.lock(w.pkg, 30_000L))
    }

    @Test
    fun rejectedAttemptIsClearedByActivityDisplaySwitchResetUnlockAndNeverAppliesToGames() {
        val policy = AutoOrientationPolicy()
        started(policy, baseline = false, current = false)
        fun arm(now: Long = 1_000L): Boolean {
            val cur = policy.watch() ?: return false
            policy.onTopActivity(
                cur.generation, cur.displayId, cur.pkg, ".HomeActivity", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            )
            return policy.recordRejectedManual(cur.pkg, cur.sessionId, cur.displayId, "${cur.pkg}/.HomeActivity", false, now)
        }

        assertTrue(arm())
        val first = policy.watch()!!
        assertEquals(false, policy.lockedLandscape(first.pkg, 1_001L))
        // A new activity on the same watch clears the rejected-screen evidence.
        policy.onTopActivity(first.generation, first.displayId, first.pkg, ".Player", ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
        assertNull(policy.lock(first.pkg, 1_002L))

        assertTrue(arm(2_000L))
        val cur2 = policy.watch()!!
        // Restarting the watch for the same session/display keeps the evidence, but unknown activity permits...
        val restarted = (policy.begin(cur2.pkg, cur2.displayId, false, null, false, false, cur2.sessionId) as WatchStart.Started).watch
        assertNull(policy.lock(cur2.pkg, 2_001L))
        policy.onTopActivity(restarted.generation, restarted.displayId, cur2.pkg, ".HomeActivity", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
        assertEquals(false, policy.lockedLandscape(cur2.pkg, 2_002L))

        // ...while another session never sees it.
        val other = (policy.begin(cur2.pkg, cur2.displayId, false, null, false, false, 43L) as WatchStart.Started).watch
        policy.onTopActivity(other.generation, other.displayId, cur2.pkg, ".HomeActivity", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
        assertNull(policy.lock(cur2.pkg, 2_003L))

        assertTrue(arm(3_000L))
        // Rehome (a new display) clears it.
        val cur3 = policy.watch()!!
        policy.rebindDisplay(cur3.generation, 11)
        assertNull(policy.lock(cur3.pkg, 3_001L))

        assertTrue(arm(4_000L))
        // Unlock/reset clear only the matching app's evidence.
        assertFalse(policy.clearLockEvidence("com.other.app"))
        assertEquals(false, policy.lockedLandscape(cur3.pkg, 4_001L))
        assertTrue(policy.clearLockEvidence(cur3.pkg))
        assertNull(policy.lock(cur3.pkg, 4_001L))

        assertTrue(arm(5_000L))
        policy.end(policy.watch()!!.generation, restore = true)
        assertNull(policy.lock(cur3.pkg, 5_001L))

        // Games are never watched for a preflight lock and never get rejected-attempt evidence.
        val game = started(policy, pkg = "com.example.game", game = true, baseline = false, current = false)
        policy.onTopActivity(game.generation, game.displayId, game.pkg, ".GameActivity", ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
        assertFalse(policy.recordRejectedManual(game.pkg, 42L, game.displayId, "${game.pkg}/.GameActivity", false, 6_000L))
        assertNull(policy.lock(game.pkg, 6_000L))
        assertEquals(ManualOrientationDecision.Proceed, policy.preflightManual(game.pkg, true, 6_000L))
        assertEquals(ManualOrientationDecision.Proceed, policy.preflightManual(game.pkg, false, 6_000L))
    }

    @Test
    fun firstOpposingTapOffersTryAnywayAndSecondSameDirectionBypassesOnce() {
        val policy = AutoOrientationPolicy()
        val w = started(policy, baseline = false, current = false)
        policy.onOrientation(w.generation, w.displayId, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, 1_000L)
        assertEquals(false, policy.lockedLandscape(w.pkg, 1_000L))

        // First opposing tap explains the lock.
        assertEquals(ManualOrientationDecision.Locked(w.pkg, false), policy.preflightManual(w.pkg, true, 1_000L))
        // Same direction, second intentional tap bypasses the assessment once.
        assertEquals(ManualOrientationDecision.Bypass(w.pkg, false), policy.preflightManual(w.pkg, true, 1_001L))
        // A third tap is a fresh opposing tap, not a permanent bypass.
        assertEquals(ManualOrientationDecision.Locked(w.pkg, false), policy.preflightManual(w.pkg, true, 1_002L))

        // Tapping the locked shape disarms the offer.
        assertEquals(ManualOrientationDecision.Proceed, policy.preflightManual(w.pkg, false, 1_003L))
        assertEquals(ManualOrientationDecision.Locked(w.pkg, false), policy.preflightManual(w.pkg, true, 1_004L))
        assertEquals(ManualOrientationDecision.Bypass(w.pkg, false), policy.preflightManual(w.pkg, true, 1_005L))
    }

    @Test
    fun tryAnywayOfferIsGuardedAgainstStaleScreensAndNewEvidence() {
        val policy = AutoOrientationPolicy()
        val w = started(policy, baseline = false, current = false)
        policy.onOrientation(w.generation, w.displayId, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, 1_000L)
        assertEquals(ManualOrientationDecision.Locked(w.pkg, false), policy.preflightManual(w.pkg, true, 1_000L))

        // A new runtime request (even matching the same shape) is new evidence and stale-arms the offer.
        policy.onOrientation(w.generation, w.displayId, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, 1_100L)
        assertEquals(ManualOrientationDecision.Locked(w.pkg, false), policy.preflightManual(w.pkg, true, 1_101L))

        // A new activity clears both lock and offer.
        policy.onTopActivity(w.generation, w.displayId, w.pkg, ".HomeActivity", ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
        assertEquals(ManualOrientationDecision.Proceed, policy.preflightManual(w.pkg, true, 1_102L))

        // Rebuild evidence on a new watch generation with the same screen.
        val again = started(policy, baseline = false, current = false)
        policy.onOrientation(again.generation, again.displayId, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, 2_000L)
        assertEquals(ManualOrientationDecision.Locked(w.pkg, false), policy.preflightManual(w.pkg, true, 2_000L))
        // Rehome invalidates the old generation's offer and the lock itself.
        val rebound = policy.rebindDisplay(again.generation, 11)!!
        assertNull(policy.lock(w.pkg, 2_001L))
        assertEquals(ManualOrientationDecision.Proceed, policy.preflightManual(w.pkg, true, 2_001L))

        // Re-establish on the new display: old offer is gone, so it is a fresh first tap.
        policy.onOrientation(rebound.generation, rebound.displayId, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, 3_000L)
        assertEquals(ManualOrientationDecision.Locked(w.pkg, false), policy.preflightManual(w.pkg, true, 3_000L))

        // Unlock/reset clearing evidence invalidates the pending offer too.
        assertTrue(policy.clearLockEvidence())
        assertEquals(ManualOrientationDecision.Proceed, policy.preflightManual(w.pkg, true, 3_001L))
    }

    @Test
    fun tryAnywayOfferNeverBypassesAfterTheTenSecondEvidenceExpired() {
        val policy = AutoOrientationPolicy()
        val w = started(policy, baseline = false, current = false)
        policy.onTopActivity(
            w.generation, w.displayId, w.pkg, ".HomeActivity", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        )
        assertTrue(policy.recordRejectedManual(w.pkg, 42L, w.displayId, "${w.pkg}/.HomeActivity", false, 10_000L))
        assertEquals(ManualOrientationDecision.Locked(w.pkg, false), policy.preflightManual(w.pkg, true, 19_999L))
        // At expiry the lock is gone, so the tap proceeds normally (not via a bypass).
        assertEquals(ManualOrientationDecision.Proceed, policy.preflightManual(w.pkg, true, 20_000L))
    }

    @Test
    fun unlockClearsRuntimeLockEvidenceAndLockIconSource() {
        val policy = AutoOrientationPolicy()
        val w = started(policy, baseline = false, current = false)
        policy.onOrientation(w.generation, w.displayId, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, 1_000L)
        assertEquals(false, policy.lockedLandscape(w.pkg, 1_000L))
        assertTrue(policy.clearLockEvidence())
        assertNull(policy.lock(w.pkg, 1_000L))
        assertFalse(policy.clearLockEvidence())
        assertEquals(ManualOrientationDecision.Proceed, policy.preflightManual(w.pkg, true, 1_001L))
    }

    @Test
    fun recordsRejectedManualAttemptOnlyWhileTheWatchScreenIsUsable() {
        val policy = AutoOrientationPolicy()
        val w = started(policy, baseline = false, current = false)
        // Without a confirmed top activity, the scope is unknown and no lock is inferred.
        assertTrue(policy.recordRejectedManual(w.pkg, 42L, w.displayId, "${w.pkg}/.HomeActivity", false, 1_000L))
        assertNull(policy.lock(w.pkg, 1_000L))
        policy.onTopActivity(w.generation, w.displayId, w.pkg, ".HomeActivity", ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
        assertEquals(false, policy.lockedLandscape(w.pkg, 1_001L))
        // A different direction for the current shape never records evidence.
        assertFalse(policy.recordRejectedManual(w.pkg, 42L, w.displayId, "${w.pkg}/.HomeActivity", true, 2_000L))
    }
}
