package dev.grumb13.hinter.bubble

/** Card bounds and the unrotated child bounds used by Android's inverse touch transform. */
internal data class VideoLayout(val width: Int, val height: Int, val turned: Boolean) {
    val childWidth get() = if (turned) height else width
    val childHeight get() = if (turned) width else height

    companion object {
        fun fit(spec: DisplaySpec, maxW: Int, maxH: Int, rotate: Boolean): VideoLayout {
            val turn = rotate && spec.isLandscape && maxH > maxW
            val rect = if (turn) ContentFit.fit(0, 0, maxW, maxH, spec.height, spec.width)
                else ContentFit.fit(0, 0, maxW, maxH, spec.width, spec.height)
            return VideoLayout(rect.width, rect.height, turn)
        }
    }
}
