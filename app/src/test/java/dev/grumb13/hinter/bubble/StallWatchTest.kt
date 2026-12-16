package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StallWatchTest {
    private val v = StallWatch.Verdict.OK

    private fun lookEvery10s(w: StallWatch, fps: Double, from: Long, times: Int): List<StallWatch.Verdict> =
        (0 until times).map { i -> w.look("g", fps, 10_000L, displayOn = true, drawsAlways = true, now = from + i * 10_000L) }

    @Test
    fun aGameUnder8FpsFor45sIsStuckOnce() {
        val w = StallWatch()
        val verdicts = lookEvery10s(w, 1.2, 0L, 7)
        // Low since 0 ms: 40 s is not yet enough, 50 s is.
        assertEquals(listOf(v, v, v, v, v, StallWatch.Verdict.STALLED_NOW, StallWatch.Verdict.STALLED), verdicts)
        assertTrue(w.isStalled("g"))
    }

    @Test
    fun drawingAgainEndsIt() {
        val w = StallWatch()
        lookEvery10s(w, 0.5, 0L, 6)
        assertEquals(StallWatch.Verdict.RECOVERED, w.look("g", 31.0, 10_000L, true, true, 70_000L))
        assertFalse(w.isStalled("g"))
    }

    @Test
    fun aDisplayThatIsOffIsNotAHang() {
        val w = StallWatch()
        lookEvery10s(w, 0.0, 0L, 4)
        // The display goes off (it sleeps): the low stretch starts over.
        w.look("g", 0.0, 10_000L, displayOn = false, drawsAlways = true, now = 40_000L)
        assertEquals(listOf(v, v, v, v, v), lookEvery10s(w, 0.0, 50_000L, 5))
    }

    @Test
    fun ordinaryAppsAreNotWatched() {
        val w = StallWatch()
        repeat(20) { i -> assertEquals(v, w.look("app", 0.0, 10_000L, true, drawsAlways = false, now = i * 10_000L)) }
    }

    @Test
    fun shortLooksAreIgnored() {
        val w = StallWatch()
        repeat(100) { i -> assertEquals(v, w.look("g", 0.0, 300L, true, true, i * 1_000L)) }
        assertEquals(0L, w.lowForMs("g", 100_000L))
    }

    @Test
    fun slowButDrawingIsNotStuck() {
        val w = StallWatch()
        assertEquals(List(10) { v }, lookEvery10s(w, 11.0, 0L, 10))
    }

    @Test
    fun restartTimersAndForgetStartOver() {
        val w = StallWatch()
        lookEvery10s(w, 0.0, 0L, 4)
        w.restartTimers()
        assertEquals(0L, w.lowForMs("g", 40_000L))
        lookEvery10s(w, 0.0, 100_000L, 6)
        assertTrue(w.isStalled("g"))
        w.forget("g")
        assertFalse(w.isStalled("g"))
    }

    @Test
    fun probeParsesPidAndThreads() {
        assertEquals(4242, StallProbe.pid("4242 4300\n"))
        assertEquals(null, StallProbe.pid(""))
        val ps = """
            TID S WCHAN CMD
            4242 S do_epoll_wait com.habby.souls
            4260 S futex_wait_queue UnityMain
            4261 D binder_wait_for_work UnityGfxDeviceW
            4262 S 0 Thread-7
        """.trimIndent()
        assertEquals(
            "4 threads (S 3, D 1); main com.habby.souls S (do_epoll_wait); UnityMain S (futex_wait_queue); UnityGfxDeviceW D (binder_wait_for_work)",
            StallProbe.threads(ps, 4242)
        )
        assertEquals("threads unavailable", StallProbe.threads(null, 1))
    }

    @Test
    fun probeKeepsOnlyStateLines() {
        val dump = """
            ACTIVITY MANAGER RUNNING PROCESSES (dumpsys activity processes)
              *APP* UID 10321 ProcessRecord{abc 4242:com.habby.souls/u0a321}
                pid=4242 starting=false
                curProcState=2 mRepProcState=2 pendingUiClean=true
                mFrozen=false
        """.trimIndent()
        assertEquals("curProcState=2 mRepProcState=2 pendingUiClean=true | mFrozen=false", StallProbe.process(dump))
        assertEquals("process state unavailable", StallProbe.process(null))
    }
}
