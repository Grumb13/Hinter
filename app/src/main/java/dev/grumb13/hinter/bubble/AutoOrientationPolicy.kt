package dev.grumb13.hinter.bubble

/** Maps an ActivityInfo.SCREEN_ORIENTATION_* request to a forced display shape. */
internal object ScreenOrientationMapping {
    /** true = landscape, false = portrait, null = not a forced shape (unspecified/sensor/user/...). */
    fun landscape(orientation: Int): Boolean? = when {
        DisplaySpec.isLandscapeOrientation(orientation) -> true
        DisplaySpec.isPortraitOrientation(orientation) -> false
        else -> null
    }
}

/** Why an orientation watch or an orientation event was ignored. */
internal enum class OrientationSkip {
    NOT_WATCHING,
    STALE_WATCH,
    STALE_DISPLAY,
    GAME,
    GAME_KEEPS_SHAPE,
    MANUAL_PREFERENCE,
    NO_DISPLAY,
    UNMAPPED_ORIENTATION,
    SAME_SHAPE,
    ECHO,
    IN_FLIGHT,
    NO_TEMPORARY_CHANGE,
    RESTORE_DISABLED,
    OTHER_APP,
    SAME_ACTIVITY
}

/** The single shown app whose orientation requests are currently being observed. */
internal data class OrientationWatch(
    val generation: Long,
    val pkg: String,
    val displayId: Int,
    val baselineLandscape: Boolean,
    val currentLandscape: Boolean,
    val autoChanged: Boolean,
    val lastActivity: String? = null,
    val isGame: Boolean = false,
    /** Mapped portrait/landscape declaration of [lastActivity]; null = unknown/flexible. */
    val declaredLandscape: Boolean? = null,
    /** Last explicit mapped runtime request observed on this watch; null = none/flexible. */
    val runtimeRequestLandscape: Boolean? = null,
    /** The BubbleSession this watch belongs to; scopes rejected-manual evidence. */
    val sessionId: Long = 0L
)

/** Beta9: a live orientation lock supported by current in-memory evidence. */
internal data class OrientationLock(
    /** true = landscape, false = portrait. */
    val landscape: Boolean,
    /** Uptime deadline for rejected-manual evidence; null for a live runtime request. */
    val expiresAtMs: Long? = null
)

/** Whether a manual orientation tap may rotate the current screen. */
internal sealed interface ManualOrientationDecision {
    data object Proceed : ManualOrientationDecision
    /** First opposing tap: explain the lock and offer to tap the same direction again. */
    data class Locked(val pkg: String, val landscape: Boolean) : ManualOrientationDecision
    /** Same direction, second intentional tap: bypass the assessment once. */
    data class Bypass(val pkg: String, val landscape: Boolean) : ManualOrientationDecision
}

internal sealed interface WatchStart {
    data class Started(val watch: OrientationWatch) : WatchStart
    data class Skipped(val reason: OrientationSkip) : WatchStart
}

internal sealed interface OrientationStep {
    data class Turn(val watch: OrientationWatch, val landscape: Boolean, val orientation: Int) : OrientationStep
    data class Ignored(val watch: OrientationWatch?, val reason: OrientationSkip) : OrientationStep
}

internal sealed interface WatchEnd {
    data class Restore(val pkg: String, val displayId: Int, val landscape: Boolean, val generation: Long) : WatchEnd
    data class Stopped(val pkg: String, val displayId: Int, val restored: Boolean, val reason: OrientationSkip) : WatchEnd
    data object None : WatchEnd
}

/**
 * Pure policy for task-orientation events in the panel.
 *
 * The backend reports ActivityInfo.SCREEN_ORIENTATION_* requests of the task
 * on the watched bubble display. Only one shown app is watched at a time.
 * Non-games with a manual preference stay on the manual engine, and automatic
 * shape changes are temporary and restored to the manifest baseline when the
 * app leaves the panel. Shown games are watched even with a manual preference:
 * genuine explicit runtime portrait/landscape requests win, top-activity
 * changes/unspecified requests/manifest never turn them, and no baseline is
 * restored when they leave/lock/switch. Events from an old watch
 * generation/display are stale; echoes from the controller's own resize are
 * ignored during [echoGuardMs]; a turn in flight blocks another until its
 * result is reported. No timers or polling live here.
 *
 * Beta9 adds a live orientation lock for manual taps. A manifest declaration
 * alone never locks. Evidence is either an explicit mapped runtime request
 * that matches the display's current shape, or a confirmed rejected manual
 * attempt scoped to the same session/display/activity/direction for at most
 * [REJECTED_LOCK_TTL_MS] of monotonic uptime. Unknown or stale evidence
 * permits the manual choice. The first opposing tap arms a one-shot
 * "try anyway" offer; the same direction again bypasses the assessment once.
 */
internal class AutoOrientationPolicy(private val echoGuardMs: Long = ECHO_GUARD_MS) {
    private var active: OrientationWatch? = null
    private var nextGeneration = 0L
    private var inFlight = false
    private var inFlightGeneration = -1L
    private var inFlightTarget: Boolean = false
    private var lastTurnAtMs: Long? = null

    /** Confirmed rejected manual attempt, only valid for the same current screen and 10 s. */
    private var rejected: RejectedLock? = null

    /** One-shot "try anyway" offer armed by the first opposing tap. */
    private var tryAnyway: TryAnywayOffer? = null

    private data class RejectedLock(
        val pkg: String,
        val sessionId: Long,
        val displayId: Int,
        val activity: String,
        val landscape: Boolean,
        val expiresAtMs: Long
    )

    private data class TryAnywayOffer(
        val generation: Long,
        val pkg: String,
        val sessionId: Long,
        val displayId: Int,
        val activity: String?,
        val landscape: Boolean,
        val lockedLandscape: Boolean
    )

    fun watch(): OrientationWatch? = active

    /**
     * The live lock for [pkg] at monotonic [nowMs], or null when evidence is
     * absent, expired, unknown or belongs to another screen. Games never lock.
     */
    fun lock(pkg: String? = null, nowMs: Long): OrientationLock? {
        val watch = active ?: return null
        if (pkg != null && watch.pkg != pkg) return null
        if (watch.isGame) return null
        if (inFlight) return null

        val evidence = rejected
        if (evidence != null) {
            val valid = nowMs < evidence.expiresAtMs &&
                evidence.pkg == watch.pkg &&
                evidence.sessionId == watch.sessionId &&
                evidence.displayId == watch.displayId &&
                (watch.lastActivity == null || evidence.activity == watch.lastActivity) &&
                evidence.landscape == watch.currentLandscape
            if (!valid) rejected = null
            // After rollback the first activity callback can arrive after menu rendering.
            // Keep the candidate pending, but never block until the screen is confirmed.
            if (watch.lastActivity == null) return null
        }
        rejected?.let { return OrientationLock(it.landscape, it.expiresAtMs) }

        val runtime = watch.runtimeRequestLandscape
        if (runtime != null && runtime == watch.currentLandscape) {
            return OrientationLock(runtime, expiresAtMs = null)
        }
        return null
    }

    fun lockedLandscape(pkg: String? = null, nowMs: Long): Boolean? = lock(pkg, nowMs)?.landscape

    /**
     * Revalidates the lock for one manual tap. A first opposing tap returns
     * [ManualOrientationDecision.Locked] and arms the one-shot offer; the same
     * direction again on the same screen returns [ManualOrientationDecision.Bypass]
     * once. Any other case falls through to the existing Beta7 checks.
     */
    fun preflightManual(pkg: String, landscape: Boolean, nowMs: Long): ManualOrientationDecision {
        val watch = active
        val lock = lock(pkg, nowMs)
        if (lock == null) {
            tryAnyway = null
            return ManualOrientationDecision.Proceed
        }
        if (landscape == lock.landscape) {
            tryAnyway = null
            return ManualOrientationDecision.Proceed
        }
        val armed = tryAnyway
        if (armed != null && watch != null &&
            armed.generation == watch.generation &&
            armed.pkg == pkg &&
            armed.sessionId == watch.sessionId &&
            armed.displayId == watch.displayId &&
            armed.activity == watch.lastActivity &&
            armed.landscape == landscape &&
            armed.lockedLandscape == lock.landscape
        ) {
            tryAnyway = null
            return ManualOrientationDecision.Bypass(pkg, lock.landscape)
        }
        if (watch != null) {
            tryAnyway = TryAnywayOffer(
                generation = watch.generation,
                pkg = pkg,
                sessionId = watch.sessionId,
                displayId = watch.displayId,
                activity = watch.lastActivity,
                landscape = landscape,
                lockedLandscape = lock.landscape
            )
        }
        return ManualOrientationDecision.Locked(pkg, lock.landscape)
    }

    /** Disarms the one-shot offer (for example when the locked shape itself is tapped). */
    fun cancelTryAnyway(pkg: String? = null) {
        val offer = tryAnyway ?: return
        if (pkg == null || offer.pkg == pkg) tryAnyway = null
    }

    /**
     * Records a manual attempt that was confirmed refused by the app's own
     * window while [landscape] still matched the screen. Valid only for the
     * same session/display/activity/direction and only until [nowMs] + 10 s.
     * Returns false for games, stale/mismatched screens or an unusable scope.
     */
    fun recordRejectedManual(
        pkg: String,
        sessionId: Long,
        displayId: Int,
        activity: String,
        landscape: Boolean,
        nowMs: Long
    ): Boolean {
        val watch = active
        if (watch != null) {
            if (watch.isGame) return false
            if (watch.pkg != pkg || watch.sessionId != sessionId || watch.displayId != displayId) return false
            if (watch.lastActivity != null && watch.lastActivity != activity) return false
            if (watch.currentLandscape != landscape) return false
        }
        rejected = RejectedLock(
            pkg = pkg,
            sessionId = sessionId,
            displayId = displayId,
            activity = activity,
            landscape = landscape,
            expiresAtMs = nowMs + REJECTED_LOCK_TTL_MS
        )
        tryAnyway = null
        return true
    }

    /**
     * Clears live lock evidence and any pending offer, optionally only for
     * [pkg]. Used by screen unlock, reset, manual attempts and lifecycle exits.
     */
    fun clearLockEvidence(pkg: String? = null): Boolean {
        var changed = false
        val watch = active
        if (watch != null && (pkg == null || watch.pkg == pkg) && watch.runtimeRequestLandscape != null) {
            active = watch.copy(runtimeRequestLandscape = null)
            changed = true
        }
        val evidence = rejected
        if (evidence != null && (pkg == null || evidence.pkg == pkg)) {
            rejected = null
            changed = true
        }
        val offer = tryAnyway
        if (offer != null && (pkg == null || offer.pkg == pkg)) {
            tryAnyway = null
            changed = true
        }
        return changed
    }

    fun begin(
        pkg: String,
        displayId: Int,
        game: Boolean,
        manualLandscape: Boolean?,
        baselineLandscape: Boolean,
        currentLandscape: Boolean,
        sessionId: Long = 0L
    ): WatchStart {
        // Games are watched too: genuine runtime orientation events win over a
        // manual preference, and games never use the non-game temporary shape.
        if (!game && manualLandscape != null) {
            clear()
            return WatchStart.Skipped(OrientationSkip.MANUAL_PREFERENCE)
        }
        if (displayId < 0) {
            clear()
            return WatchStart.Skipped(OrientationSkip.NO_DISPLAY)
        }
        // A restarted watch on the same session/display keeps rejection evidence
        // so the restarted observer can revalidate it against the reported activity.
        val evidence = rejected
        if (evidence != null && (game || evidence.pkg != pkg || evidence.sessionId != sessionId || evidence.displayId != displayId)) {
            rejected = null
        }
        tryAnyway = null
        val watch = OrientationWatch(
            generation = ++nextGeneration,
            pkg = pkg,
            displayId = displayId,
            baselineLandscape = baselineLandscape,
            currentLandscape = currentLandscape,
            autoChanged = false,
            isGame = game,
            sessionId = sessionId
        )
        active = watch
        inFlight = false
        inFlightGeneration = -1L
        lastTurnAtMs = null
        return WatchStart.Started(watch)
    }

    fun onOrientation(generation: Long, displayId: Int, orientation: Int, nowMs: Long): OrientationStep {
        val watch = active ?: return OrientationStep.Ignored(null, OrientationSkip.NOT_WATCHING)
        if (generation != watch.generation) return OrientationStep.Ignored(watch, OrientationSkip.STALE_WATCH)
        if (displayId != watch.displayId) return OrientationStep.Ignored(watch, OrientationSkip.STALE_DISPLAY)
        val landscape = ScreenOrientationMapping.landscape(orientation)
        if (inFlight) return OrientationStep.Ignored(watch, OrientationSkip.IN_FLIGHT)
        val last = lastTurnAtMs
        if (last != null && nowMs - last < echoGuardMs) return OrientationStep.Ignored(watch, OrientationSkip.ECHO)
        val updated = observeRuntimeRequest(watch, landscape)
        if (updated !== watch) active = updated
        if (landscape == null) return OrientationStep.Ignored(updated, OrientationSkip.UNMAPPED_ORIENTATION)
        if (landscape == updated.currentLandscape) return OrientationStep.Ignored(updated, OrientationSkip.SAME_SHAPE)
        inFlight = true
        inFlightGeneration = generation
        inFlightTarget = landscape
        return OrientationStep.Turn(updated, landscape, orientation)
    }

    /**
     * A genuine runtime request is new live evidence for its mapped shape, or
     * clears it when flexible. It also invalidates any older rejection and offer.
     */
    private fun observeRuntimeRequest(watch: OrientationWatch, mapped: Boolean?): OrientationWatch {
        if (watch.isGame) return watch
        rejected = null
        tryAnyway = null
        return if (watch.runtimeRequestLandscape == mapped) watch else watch.copy(runtimeRequestLandscape = mapped)
    }

    /**
     * Event-driven top-activity change on the watched display. Stack changes
     * are hints only; the caller passes the top activity read from the display
     * and its declared orientation.
     *
     * An explicit forced orientation acts like an orientation request. Without
     * one (unspecified/sensor), returning from a known different activity to a
     * non-forced activity restores the temporary automatic shape back to its
     * manifest baseline - never on the first observation, so a video activity
     * with no manifest orientation is not turned back to portrait while it is
     * still on top. Repeated reports of the same activity are ignored.
     *
     * A new activity is a new screen: it clears runtime and rejected evidence
     * (manifest declarations never create a lock).
     */
    fun onTopActivity(
        generation: Long,
        displayId: Int,
        pkg: String,
        activity: String,
        declaredOrientation: Int
    ): OrientationStep {
        val watch = active ?: return OrientationStep.Ignored(null, OrientationSkip.NOT_WATCHING)
        if (generation != watch.generation) return OrientationStep.Ignored(watch, OrientationSkip.STALE_WATCH)
        if (displayId != watch.displayId) return OrientationStep.Ignored(watch, OrientationSkip.STALE_DISPLAY)
        if (pkg != watch.pkg) return OrientationStep.Ignored(watch, OrientationSkip.OTHER_APP)
        // Games follow explicit runtime orientation requests only: never infer a
        // turn from top-activity changes, unspecified orientation or the manifest.
        if (watch.isGame) return OrientationStep.Ignored(watch, OrientationSkip.GAME)
        val key = "$pkg/$activity"
        if (watch.lastActivity == key) return OrientationStep.Ignored(watch, OrientationSkip.SAME_ACTIVITY)
        val previous = watch.lastActivity
        if (previous != null || rejected?.activity != key) rejected = null
        tryAnyway = null
        val mapped = ScreenOrientationMapping.landscape(declaredOrientation)
        val updated = watch.copy(
            lastActivity = key,
            declaredLandscape = mapped,
            runtimeRequestLandscape = null
        )
        active = updated
        if (inFlight) return OrientationStep.Ignored(updated, OrientationSkip.IN_FLIGHT)
        val target: Boolean? = when {
            mapped != null -> mapped
            previous == null -> null
            !watch.autoChanged || watch.currentLandscape == watch.baselineLandscape -> null
            else -> watch.baselineLandscape
        }
        if (target == null) {
            return OrientationStep.Ignored(
                updated,
                if (mapped == null) OrientationSkip.UNMAPPED_ORIENTATION else OrientationSkip.NO_TEMPORARY_CHANGE
            )
        }
        if (target == updated.currentLandscape) return OrientationStep.Ignored(updated, OrientationSkip.SAME_SHAPE)
        inFlight = true
        inFlightGeneration = generation
        inFlightTarget = target
        val synthetic = if (target) 0 else 1
        return OrientationStep.Turn(updated, target, synthetic)
    }

    /** Reports the immediate result of the resize requested by [onOrientation]. */
    fun onTurnResult(generation: Long, success: Boolean, nowMs: Long): OrientationWatch? {
        val watch = active ?: return null
        if (watch.generation != generation || !inFlight || inFlightGeneration != generation) return null
        inFlight = false
        inFlightGeneration = -1L
        lastTurnAtMs = nowMs
        rejected = null
        tryAnyway = null
        if (!success) return watch
        val updated = watch.copy(
            currentLandscape = inFlightTarget,
            autoChanged = inFlightTarget != watch.baselineLandscape
        )
        active = updated
        return updated
    }

    /**
     * Corrects the policy after the delayed verification found that the display
     * did not keep the shape (or changed outside this policy). Shape changes
     * invalidate all live lock evidence.
     */
    fun onShapeChanged(pkg: String, displayId: Int, currentLandscape: Boolean, nowMs: Long): OrientationWatch? {
        val watch = active ?: return null
        if (watch.pkg != pkg || watch.displayId != displayId) return null
        rejected = null
        tryAnyway = null
        val updated = watch.copy(
            currentLandscape = currentLandscape,
            autoChanged = currentLandscape != watch.baselineLandscape,
            runtimeRequestLandscape = null
        )
        active = updated
        inFlight = false
        inFlightGeneration = -1L
        lastTurnAtMs = nowMs
        return updated
    }

    /** Keeps the same temporary state and baseline when anti-sleep moves the display. */
    fun rebindDisplay(generation: Long, newDisplayId: Int): OrientationWatch? {
        val watch = active ?: return null
        if (watch.generation != generation || newDisplayId < 0) return null
        // A new display has its own top activity: discard stale lock state until
        // the backend reports it (one initial read, no polling).
        rejected = null
        tryAnyway = null
        val updated = watch.copy(
            generation = ++nextGeneration,
            displayId = newDisplayId,
            lastActivity = null,
            declaredLandscape = null,
            runtimeRequestLandscape = null
        )
        active = updated
        inFlight = false
        inFlightGeneration = -1L
        lastTurnAtMs = null
        return updated
    }

    /**
     * Ends the watch. With [restore] true (panel closed/switched) a successful
     * automatic change is reported for restoring to the manifest baseline.
     * Close/shutdown and manual choices pass false. A stale generation never
     * detaches a newer watch.
     */
    fun end(generation: Long? = null, restore: Boolean = true): WatchEnd {
        val watch = active ?: return WatchEnd.None
        if (generation != null && generation != watch.generation) return WatchEnd.None
        active = null
        inFlight = false
        inFlightGeneration = -1L
        lastTurnAtMs = null
        rejected = null
        tryAnyway = null
        // Games keep whatever shape they last asked for when hidden, locked or
        // switched; never restore them to the manifest baseline.
        if (watch.isGame) {
            return WatchEnd.Stopped(watch.pkg, watch.displayId, false, OrientationSkip.GAME_KEEPS_SHAPE)
        }
        if (!restore) {
            return WatchEnd.Stopped(watch.pkg, watch.displayId, false, OrientationSkip.RESTORE_DISABLED)
        }
        if (!watch.autoChanged || watch.currentLandscape == watch.baselineLandscape) {
            return WatchEnd.Stopped(watch.pkg, watch.displayId, false, OrientationSkip.NO_TEMPORARY_CHANGE)
        }
        return WatchEnd.Restore(watch.pkg, watch.displayId, watch.baselineLandscape, watch.generation)
    }

    private fun clear() {
        active = null
        inFlight = false
        inFlightGeneration = -1L
        lastTurnAtMs = null
        rejected = null
        tryAnyway = null
    }

    companion object {
        /** Ignore rotation callbacks caused by our own resize for this long. */
        const val ECHO_GUARD_MS = 700L
        /** A confirmed rejected manual attempt is scoped evidence for only this long (monotonic). */
        const val REJECTED_LOCK_TTL_MS = 10_000L
    }
}
