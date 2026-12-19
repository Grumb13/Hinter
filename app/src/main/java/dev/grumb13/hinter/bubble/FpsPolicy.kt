package dev.grumb13.hinter.bubble

/**
 * The frame-rate limit Hinter asks Android's Game Mode for, per app.
 *
 * 1.6.7: Settings → Performance has one row per [Kind], each a switch with a value
 * ([Row]). Off = no limit from Hinter; on = the value, where 60 is a real limit too
 * (a 120 Hz phone otherwise lets a game run faster). Each app can override a row
 * from its menu in the bubble: a value, [APP_OFF] (no limit for that app), or
 * nothing (it follows Settings). Full screen never has a limit (the move removes it).
 *
 * - [Kind.HIDDEN]: apps in the bubble you are not looking at.
 * - [Kind.SCREEN_OFF]: hidden apps kept running with the moon (anti-sleep) while the
 *   phone screen is off. Apps without the moon sleep then anyway.
 * - [Kind.HOT]: the app shown in the panel, from [HOT_FROM_STATUS] on.
 * - [Kind.PLAYING] (1.7.0): hidden games while another game is shown in the panel.
 *
 * When several rows apply, the lowest limit wins. Pure, so it is unit-tested.
 */
object FpsPolicy {
    /** 1.6.5/1.6.6 stored one number per row, and this one meant "no limit". */
    const val LEGACY_NO_LIMIT = 60

    /** PowerManager.THERMAL_STATUS_LIGHT: hitches roughly tripled from here (17/12 log). */
    const val HOT_FROM_STATUS = 1

    /** The value a row starts at when it is switched on for the first time (Marco, 18/12). */
    const val FIRST_ON = 30

    /** A per-app choice: no limit for this app, whatever Settings say. */
    const val APP_OFF = 0

    enum class Kind(val choices: IntArray, val default: Row) {
        HIDDEN(intArrayOf(60, 45, 30, 15), Row(true, FIRST_ON)),
        SCREEN_OFF(intArrayOf(60, 45, 30, 15), Row(true, FIRST_ON)),
        HOT(intArrayOf(60, 45, 30), Row(false, FIRST_ON)),

        /** 1.7.0, Marco 19/12: on from the start at 15. */
        PLAYING(intArrayOf(30, 15), Row(true, 15))
    }

    /** One Performance row: switched [on], and the [fps] it limits to when on. */
    data class Row(val on: Boolean, val fps: Int) {
        /** The limit this row sets, or null for none. */
        val limit: Int? get() = if (on) fps else null
    }

    /** [stored] when it is one of [choices], else [default] (a corrupt or old value). */
    fun sanitize(stored: Int, choices: IntArray, default: Int): Int = if (stored in choices) stored else default

    /**
     * The row as stored. [storedOn]/[storedFps]: 1.6.7's keys, null when never set.
     * Older phones: [legacyFps] is 1.6.5/1.6.6's number ([LEGACY_NO_LIMIT] = off, so an
     * explicit "no limit" stays off); [legacySwitch] is 1.6.4's "30 fps for hidden games".
     * Nothing stored at all gives [Kind.default].
     */
    fun row(kind: Kind, storedOn: Boolean?, storedFps: Int?, legacyFps: Int?, legacySwitch: Boolean?): Row = when {
        storedOn != null -> Row(storedOn, sanitize(storedFps ?: kind.default.fps, kind.choices, kind.default.fps))
        legacyFps != null ->
            if (legacyFps in kind.choices && legacyFps < LEGACY_NO_LIMIT) Row(true, legacyFps) else Row(false, FIRST_ON)
        legacySwitch != null -> Row(legacySwitch, FIRST_ON)
        else -> kind.default
    }

    /** A stored per-app choice when valid for [kind] ([APP_OFF] or one of its values), else null (follow Settings). */
    fun sanitizeApp(kind: Kind, stored: Int?): Int? = stored?.takeIf { it == APP_OFF || it in kind.choices }

    /** The limit for one app: its own choice [app] (null = none) over the Settings [global] row. */
    fun appLimit(global: Row, app: Int?): Int? = when (app) {
        null -> global.limit
        APP_OFF -> null
        else -> app
    }

    /**
     * The limit for one app, or null for none. The limits are what [appLimit] gives.
     * [shown]: the app is in the open panel. [phoneOff]: the phone screen is off.
     * [awake]: the app has the moon. [thermalStatus]: PowerManager's current status (-1 = unknown).
     * [playing]: the "While you play" limit when another game is shown in the panel, else null.
     */
    fun target(
        shown: Boolean,
        hidden: Int?,
        screenOff: Int?,
        hot: Int?,
        phoneOff: Boolean,
        awake: Boolean,
        thermalStatus: Int,
        playing: Int? = null
    ): Int? {
        var limit: Int? = null
        fun lower(x: Int?) {
            if (x != null) limit = limit?.let { minOf(it, x) } ?: x
        }
        if (shown) {
            if (thermalStatus >= HOT_FROM_STATUS) lower(hot)
        } else {
            lower(hidden)
            if (phoneOff && awake) lower(screenOff)
            lower(playing)
        }
        return limit
    }

    /** Which row set [target]'s answer, for the log. */
    fun reason(shown: Boolean, phoneOff: Boolean, awake: Boolean, hidden: Int?, screenOff: Int?, playing: Int? = null): String {
        if (shown) return "the phone is hot"
        val off = if (phoneOff && awake) screenOff else null
        return when {
            off != null && (hidden == null || off < hidden) && (playing == null || off <= playing) -> "screen off"
            playing != null && (hidden == null || playing < hidden) -> "another game is in the panel"
            else -> "hidden"
        }
    }

    /** True when the screen-off limit makes [target] lower for a moon app than the hidden one. */
    fun screenOffLowers(hidden: Int?, screenOff: Int?): Boolean = screenOff != null && (hidden == null || screenOff < hidden)

    /** "30 fps" or "off", for the log. */
    fun describe(limit: Int?): String = if (limit == null) "off" else "$limit fps"
}
