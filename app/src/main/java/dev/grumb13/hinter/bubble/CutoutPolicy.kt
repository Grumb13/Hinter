package dev.grumb13.hinter.bubble

/**
 * Beta5: which bubble displays must not inherit the phone's camera cutout.
 *
 * Copying the main screen's cutout lets an app that lays out around it
 * (Unity's safe area in games) match full screen. A video app does not
 * belong in it: after the display is resized or turned (the automatic video
 * layout, or a manual turn), the inherited camera inset pushes the video
 * controls out of place. Games keep the cutout exactly as before.
 *
 * Android's app category ([Category.VIDEO], i.e. ApplicationInfo.CATEGORY_VIDEO
 * from the manifest's appCategory or the installer's category hint) identifies
 * video and streaming apps without any package list. When the manifest leaves
 * the category undefined, a non-game that can open video playback (an
 * ACTION_VIEW filter for a video MIME type) is treated the same way. Any
 * other declared category, and every game, keeps the cutout.
 */
internal object CutoutPolicy {
    enum class Category { VIDEO, OTHER, UNDEFINED }

    data class AppTraits(
        val game: Boolean,
        val category: Category,
        val handlesVideo: Boolean,
        val autoVideoEligible: Boolean
    )

    /** true = the display must NOT copy the phone's camera cutout. */
    fun dropPhoneCutout(traits: AppTraits): Boolean {
        if (traits.game) return false
        return when (traits.category) {
            Category.VIDEO -> true
            Category.OTHER -> false
            Category.UNDEFINED -> traits.handlesVideo && traits.autoVideoEligible
        }
    }
}
