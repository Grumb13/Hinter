package dev.grumb13.hinter.bubble

import android.view.Display

/** Lab 8: what the ring around an app in the sidebar shows. */
enum class RingKind {
    /** In the panel right now. */
    SHOWN,

    /** Hidden, drawing at full speed (or speed unknown). */
    LIVE,

    /** Hidden with the 30 fps limit. */
    CAPPED,

    /** Its display is off: Android put the bubble displays to sleep. */
    ASLEEP,

    /** Lab 8d: a game that hardly draws with its display on - it hangs. */
    STALLED
}

/** [fill] 0..1 of the ring; [fps] null when unknown; [awake] = anti-sleep is on for the app. */
data class RingState(val kind: RingKind, val fill: Float, val fps: Int?, val awake: Boolean)

object SidebarRing {
    /** The smallest visible part of a ring (an app drawing almost nothing still shows). */
    const val MIN_FILL = 0.06f

    /**
     * [displayState] the app's display state (null = unknown), [fps] frames
     * per second its keep-alive reader got since the last look (null =
     * unknown), [hz] the display's refresh rate.
     */
    fun of(
        shown: Boolean, displayState: Int?, fps: Double?, capped: Boolean, hz: Float, awake: Boolean,
        stalled: Boolean = false
    ): RingState {
        val asleep = displayState == Display.STATE_OFF || displayState == Display.STATE_DOZE ||
            displayState == Display.STATE_DOZE_SUSPEND
        return when {
            asleep -> RingState(RingKind.ASLEEP, 1f, null, awake)
            // Lab 8d: stuck shows even in the panel (that is where it is restarted).
            stalled -> RingState(RingKind.STALLED, 1f, null, awake)
            shown -> RingState(RingKind.SHOWN, 1f, null, awake)
            else -> {
                val rate = if (hz > 1f) hz else 60f
                val fill = fps?.let { (it / rate).toFloat().coerceIn(MIN_FILL, 1f) } ?: 1f
                RingState(if (capped) RingKind.CAPPED else RingKind.LIVE, fill, fps?.let { Math.round(it).toInt() }, awake)
            }
        }
    }
}
