package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoModeTest {

    @Test
    fun default_is_fit_to_panel() {
        assertEquals(VideoMode.FIT_TO_PANEL, VideoMode.DEFAULT)
    }

    @Test
    fun stored_keys_round_trip() {
        for (mode in VideoMode.entries) {
            assertEquals(mode, VideoMode.fromKey(mode.key))
        }
    }

    @Test
    fun missing_or_unknown_key_falls_back_to_fit_to_panel() {
        assertEquals(VideoMode.FIT_TO_PANEL, VideoMode.fromKey(null))
        assertEquals(VideoMode.FIT_TO_PANEL, VideoMode.fromKey(""))
        assertEquals(VideoMode.FIT_TO_PANEL, VideoMode.fromKey("unknown"))
    }
}
