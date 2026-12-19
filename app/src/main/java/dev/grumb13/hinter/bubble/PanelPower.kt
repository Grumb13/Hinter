package dev.grumb13.hinter.bubble

import android.content.Context
import android.os.PowerManager
import android.view.WindowManager

/**
 * 1.7.0 "60 Hz while you play" and "Steady performance while you play": while a game
 * is shown in the panel, the panel's own window asks Android for them. Nothing in full
 * screen (the window is gone) and nothing while the bubble is closed.
 *
 * Both are window attributes Android reads from the top visible window (verified in
 * android17-release):
 * - `preferredMaxDisplayRefreshRate`: the first not-obscured window with a value caps
 *   the display (`DisplayContent.java:1209-1215`); it becomes a render frame-rate vote
 *   0..max (`DisplayModeDirector.java:1403-1415`), so touch no longer lifts the screen
 *   to 120 Hz. Ignored while the window itself animates (`RefreshRatePolicy.java:304`).
 *   The public `preferredRefreshRate` is only a wish (`forRequestedRefreshRate`), not a cap.
 * - `renderingHints & RENDERING_HINT_SUSTAINED_PERFORMANCE_MODE` on a drawn window turns
 *   Android's sustained performance power mode on (`RootWindowContainer.java:971`).
 *   Before Android 17 the same was the private flag PRIVATE_FLAG_SUSTAINED_PERFORMANCE_MODE.
 *
 * The fields are hidden API (Hinter is exempted at start, [dev.grumb13.hinter.HinterApplication]),
 * so each is looked up once; a missing one makes that feature unavailable, and the log says so.
 */
object PanelPower {
    /** The cap Hinter asks for. */
    const val SIXTY_HZ = 60f

    private val lp = WindowManager.LayoutParams::class.java

    private val maxRefreshField by lazy { field("preferredMaxDisplayRefreshRate") }

    private val hintsField by lazy { field("renderingHints") }
    private val sustainedHint: Int? by lazy { constant("RENDERING_HINT_SUSTAINED_PERFORMANCE_MODE") }
    private val privateFlagsField by lazy { field("privateFlags") }
    private val sustainedPrivateFlag: Int? by lazy { constant("PRIVATE_FLAG_SUSTAINED_PERFORMANCE_MODE") }

    /** True when this Android has the refresh-rate cap attribute. */
    val canCapRefreshRate: Boolean get() = maxRefreshField != null

    /** True when this Android has an attribute for sustained performance (either form). */
    val canSustain: Boolean
        get() = (hintsField != null && sustainedHint != null) || (privateFlagsField != null && sustainedPrivateFlag != null)

    /**
     * True when "Steady performance" can work here: the window attribute exists and
     * Android offers the mode. Settings and the app menu grey the choice out otherwise.
     */
    fun steadyAvailable(ctx: Context): Boolean = canSustain && try {
        ctx.getSystemService(PowerManager::class.java).isSustainedPerformanceModeSupported
    } catch (_: Exception) {
        false
    }

    /** Sets the cap on [p] ([hz] 0 = none). True when [p] changed. */
    fun setMaxRefreshRate(p: WindowManager.LayoutParams, hz: Float): Boolean {
        val f = maxRefreshField ?: return false
        return try {
            if (f.getFloat(p) == hz) false else {
                f.setFloat(p, hz)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    /** Asks for sustained performance on [p], or stops asking. True when [p] changed. */
    fun setSustained(p: WindowManager.LayoutParams, on: Boolean): Boolean {
        val (f, bit) = hintsField?.let { h -> sustainedHint?.let { h to it } }
            ?: privateFlagsField?.let { pf -> sustainedPrivateFlag?.let { pf to it } }
            ?: return false
        return try {
            val before = f.getInt(p)
            val after = if (on) before or bit else before and bit.inv()
            if (after == before) false else {
                f.setInt(p, after)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * What the panel asks for now: [game] is the game shown in the panel (null = none),
     * [sixty]/[steady] the switches that apply to it (its own choice over Settings).
     * Pure, so it is unit-tested.
     */
    fun want(game: String?, sixty: Boolean, steady: Boolean): Pair<Float, Boolean> =
        if (game == null) 0f to false else (if (sixty) SIXTY_HZ else 0f) to steady

    private fun field(name: String) = try {
        lp.getField(name)
    } catch (_: Throwable) {
        null
    }

    private fun constant(name: String): Int? = try {
        lp.getField(name).getInt(null)
    } catch (_: Throwable) {
        null
    }
}
