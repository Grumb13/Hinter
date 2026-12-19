package dev.grumb13.hinter.bubble

/**
 * 1.7.0: the on/off choices an app can make for itself in its menu in the bubble
 * (Global = follow Settings, or on, or off). [key] is the per-app map in Prefs.
 */
enum class AppToggle(val key: String) {
    /** Settings → Panel → Mute hidden apps ("Sound when hidden" in the app's menu). */
    MUTE("appMute"),

    /** Settings → Performance → 60 Hz while you play. */
    SIXTY("appSixty"),

    /** Settings → Performance → Steady performance while you play. */
    STEADY("appSteady")
}
