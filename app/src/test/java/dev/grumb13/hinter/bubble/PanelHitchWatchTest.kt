package dev.grumb13.hinter.bubble

import dev.grumb13.hinter.bubble.PanelHitchWatch.Kind
import dev.grumb13.hinter.bubble.PanelHitchWatch.Pause
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelHitchWatchTest {

    private val busyStack = listOf(
        "android.view.View.measure",
        "dev.grumb13.hinter.bubble.ExpandedWindow.layoutAll",
        "android.os.Looper.loop"
    )
    private val drawStack = listOf(
        "android.graphics.HardwareRenderer.nSyncAndDrawFrame",
        "android.graphics.HardwareRenderer.syncAndDrawFrame",
        "android.view.ThreadedRenderer.draw"
    )
    private val idleStack = listOf("android.os.MessageQueue.nativePollOnce", "android.os.MessageQueue.next")

    @Test
    fun most_of_the_pause_in_the_run_queue_is_no_cpu() {
        assertEquals(Kind.STARVED, PanelHitchWatch.classify(200, 150_000_000, busyStack, 'R'))
        assertEquals(Kind.STARVED, PanelHitchWatch.classify(200, 100_000_000, drawStack, 'S'))
    }

    @Test
    fun draw_frames_mean_waiting_for_draw_or_gpu() {
        assertEquals(Kind.DRAW, PanelHitchWatch.classify(200, 10_000_000, drawStack, 'S'))
        assertEquals(Kind.DRAW, PanelHitchWatch.classify(200, -1, drawStack, 'S'))
    }

    @Test
    fun other_code_is_busy() {
        assertEquals(Kind.BUSY, PanelHitchWatch.classify(300, 5_000_000, busyStack, 'R'))
    }

    @Test
    fun idle_when_sampled_is_starved_only_when_ready() {
        assertEquals(Kind.STARVED, PanelHitchWatch.classify(150, -1, idleStack, 'R'))
        assertEquals(Kind.UNCLEAR, PanelHitchWatch.classify(150, -1, idleStack, 'S'))
        assertEquals(Kind.UNCLEAR, PanelHitchWatch.classify(150, -1, emptyList(), '?'))
    }

    @Test
    fun where_names_the_first_own_frame() {
        assertEquals("ExpandedWindow.layoutAll", PanelHitchWatch.whereOf(busyStack))
        assertEquals("HardwareRenderer.nSyncAndDrawFrame", PanelHitchWatch.whereOf(drawStack))
        assertEquals("?", PanelHitchWatch.whereOf(emptyList()))
    }

    @Test
    fun summary_counts_every_pause_and_names_the_worst_three() {
        val kept = listOf(
            Pause(0, 120, Kind.STARVED, "?"),
            Pause(0, 420, Kind.BUSY, "ExpandedWindow.layoutAll"),
            Pause(0, 180, Kind.DRAW, "HardwareRenderer.nSyncAndDrawFrame"),
            Pause(0, 110, Kind.UNCLEAR, "?")
        )
        val s = PanelHitchWatch.summarize(kept, 61_500, total = 7, counts = mapOf(Kind.STARVED to 4, Kind.BUSY to 1, Kind.DRAW to 1, Kind.UNCLEAR to 1))
        assertTrue(s, s.startsWith("hitch watch 61 s: 7 pauses > 100 ms on Hinter's UI thread (no CPU 4, draw/GPU 1, busy 1, unclear 1); worst: 420 ms busy in ExpandedWindow.layoutAll at "))
        assertTrue(s, s.contains("180 ms draw/GPU in HardwareRenderer.nSyncAndDrawFrame at "))
        assertTrue(s, s.contains("120 ms no CPU at "))
        assertTrue(s, !s.contains("110 ms"))
    }

    @Test
    fun summary_without_pauses() {
        assertEquals(
            "hitch watch 12 s: no pause > 100 ms on Hinter's UI thread",
            PanelHitchWatch.summarize(emptyList(), 12_300)
        )
    }
}
