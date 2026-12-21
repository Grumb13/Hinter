package dev.grumb13.hinter.bubble

/**
 * Settings → Panel → Video mode: how video is shown in the panel.
 *
 * [FIT_TO_PANEL] is the default: the whole video stays inside the panel.
 * [ROTATE_WITHIN_PANEL] turns the video on its side so it fills the panel.
 */
enum class VideoMode(val key: String) {
    FIT_TO_PANEL("fit"),
    ROTATE_WITHIN_PANEL("rotate");

    companion object {
        val DEFAULT = FIT_TO_PANEL

        /** Parses the stored key; null, missing or unknown falls back to [DEFAULT]. */
        fun fromKey(key: String?): VideoMode = entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}
