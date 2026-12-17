package dev.grumb13.hinter.bubble

/**
 * 1.6.5: the frame-rate limit Hinter asks Android's Game Mode for, per app.
 * Settings → Performance has three rows; [NO_LIMIT] (shown as "60") means
 * Hinter sets no limit, so a game keeps the speed it would have without Hinter.
 *
 * - Hidden games ([hiddenFps]): apps in the bubble you are not looking at.
 * - Screen off ([screenOffFps]): hidden apps kept running with the moon (anti-sleep)
 *   while the phone screen is off. Apps without the moon sleep then anyway.
 * - When hot ([hotFps]): the app shown in the panel, from [HOT_FROM_STATUS] on.
 *
 * When several rows apply, the lowest limit wins. Pure, so it is unit-tested.
 */
object FpsPolicy {
    /** "60" in the settings: no limit from Hinter. */
    const val NO_LIMIT = 60

    /** PowerManager.THERMAL_STATUS_LIGHT: hitches roughly tripled from here (17/12 log). */
    const val HOT_FROM_STATUS = 1

    val HIDDEN_CHOICES = intArrayOf(60, 45, 30, 15)
    val SCREEN_OFF_CHOICES = intArrayOf(60, 45, 30, 15)
    val HOT_CHOICES = intArrayOf(60, 45, 30)

    const val HIDDEN_DEFAULT = NO_LIMIT
    const val SCREEN_OFF_DEFAULT = 30
    const val HOT_DEFAULT = NO_LIMIT

    /** [stored] when it is one of [choices], else [default] (a corrupt or old value). */
    fun sanitize(stored: Int, choices: IntArray, default: Int): Int = if (stored in choices) stored else default

    /**
     * The hidden-games value for a phone updated from 1.6.4, where the row was the
     * on/off switch "30 fps for hidden games": on becomes 30, off (or never set) [NO_LIMIT].
     */
    fun hiddenFromOldSwitch(oldSwitchOn: Boolean?): Int = if (oldSwitchOn == true) 30 else HIDDEN_DEFAULT

    /** True when any row sets a limit, so a cap may be queued for some app. */
    fun anyLimit(hiddenFps: Int, screenOffFps: Int, hotFps: Int): Boolean =
        hiddenFps < NO_LIMIT || screenOffFps < NO_LIMIT || hotFps < NO_LIMIT

    /**
     * The limit for one app, or null for none.
     * [shown]: the app is in the open panel. [phoneOff]: the phone screen is off.
     * [awake]: the app has the moon. [thermalStatus]: PowerManager's current status (-1 = unknown).
     */
    fun target(
        shown: Boolean,
        hiddenFps: Int,
        screenOffFps: Int,
        hotFps: Int,
        phoneOff: Boolean,
        awake: Boolean,
        thermalStatus: Int
    ): Int? {
        var limit = NO_LIMIT
        if (shown) {
            if (thermalStatus >= HOT_FROM_STATUS) limit = minOf(limit, hotFps)
        } else {
            limit = minOf(limit, hiddenFps)
            if (phoneOff && awake) limit = minOf(limit, screenOffFps)
        }
        return if (limit < NO_LIMIT) limit else null
    }

    /** Which row set [target]'s answer, for the log. */
    fun reason(shown: Boolean, phoneOff: Boolean, awake: Boolean, hiddenFps: Int, screenOffFps: Int): String = when {
        shown -> "the phone is hot"
        phoneOff && awake && screenOffFps < hiddenFps -> "screen off"
        else -> "hidden"
    }
}
