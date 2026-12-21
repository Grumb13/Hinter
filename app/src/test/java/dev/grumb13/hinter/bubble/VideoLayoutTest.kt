package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoLayoutTest {
    private val wide = DisplaySpec(2340, 1080, 410)
    private val tall = DisplaySpec(1080, 2340, 410)

    @Test fun fitDoesNotCrop() {
        assertEquals(VideoLayout(800, 369, false), VideoLayout.fit(wide, 800, 1800, false))
    }

    @Test fun rotateKeepsPortraitFootprintAndSwapsChildAxes() {
        val layout = VideoLayout.fit(wide, 800, 1800, true)
        assertEquals(VideoLayout.fit(tall, 800, 1800, false).copy(turned = true), layout)
        assertEquals(layout.height, layout.childWidth)
        assertEquals(layout.width, layout.childHeight)
    }

    @Test fun neverDoubleTurnOrRotatePortrait() {
        assertEquals(false, VideoLayout.fit(wide, 1800, 800, true).turned)
        assertEquals(false, VideoLayout.fit(tall, 800, 1800, true).turned)
    }
}
