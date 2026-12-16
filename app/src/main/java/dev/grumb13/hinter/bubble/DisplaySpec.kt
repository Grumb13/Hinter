package dev.grumb13.hinter.bubble

/**
 * Size and density of one app's virtual display. The bubble gives every app a
 * display identical to the phone's own screen (same pixels, same density), so
 * moving the app to full screen changes nothing about its layout.
 */
data class DisplaySpec(val width: Int, val height: Int, val densityDpi: Int) {

    val isLandscape: Boolean get() = width > height

    companion object {
        // ActivityInfo.SCREEN_ORIENTATION_* values that force landscape.
        private const val LANDSCAPE = 0
        private const val SENSOR_LANDSCAPE = 6
        private const val REVERSE_LANDSCAPE = 8
        private const val USER_LANDSCAPE = 11

        // ActivityInfo.SCREEN_ORIENTATION_* values that force portrait.
        private const val PORTRAIT = 1
        private const val SENSOR_PORTRAIT = 7
        private const val REVERSE_PORTRAIT = 9
        private const val USER_PORTRAIT = 12

        /**
         * The phone's screen in its natural portrait orientation, or turned on
         * its side for a [landscape] app. [screenW]/[screenH] may be in either
         * orientation (the phone can be rotated when this runs).
         */
        fun forScreen(screenW: Int, screenH: Int, densityDpi: Int, landscape: Boolean): DisplaySpec {
            val short = minOf(screenW, screenH)
            val long = maxOf(screenW, screenH)
            return if (landscape) DisplaySpec(long, short, densityDpi)
            else DisplaySpec(short, long, densityDpi)
        }

        /**
         * Chooses a virtual display orientation for an activity:
         * - Explicit landscape orientation -> landscape.
         * - Explicit portrait orientation -> portrait.
         * - Unspecified/sensor on a tablet/foldable (`smallestScreenWidthDp >= 600`)
         *   or while the device is currently held in landscape -> matches current display orientation.
         * - Otherwise -> portrait.
         */
        fun forActivity(
            screenW: Int,
            screenH: Int,
            densityDpi: Int,
            screenOrientation: Int,
            smallestScreenWidthDp: Int
        ): DisplaySpec {
            val landscape = when {
                isLandscapeOrientation(screenOrientation) -> true
                isPortraitOrientation(screenOrientation) -> false
                smallestScreenWidthDp >= 600 || screenW > screenH -> screenW > screenH
                else -> false
            }
            return forScreen(screenW, screenH, densityDpi, landscape)
        }

        /** True when the launcher activity's declared orientation forces landscape. */
        fun isLandscapeOrientation(screenOrientation: Int): Boolean =
            screenOrientation == LANDSCAPE ||
                screenOrientation == SENSOR_LANDSCAPE ||
                screenOrientation == REVERSE_LANDSCAPE ||
                screenOrientation == USER_LANDSCAPE

        /** True when the launcher activity's declared orientation forces portrait. */
        fun isPortraitOrientation(screenOrientation: Int): Boolean =
            screenOrientation == PORTRAIT ||
                screenOrientation == SENSOR_PORTRAIT ||
                screenOrientation == REVERSE_PORTRAIT ||
                screenOrientation == USER_PORTRAIT
    }
}
