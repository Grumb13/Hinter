package dev.grumb13.hinter.lib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExitTextTest {

    @Test
    fun crashLineNamesTheThreadAndTheException() {
        val text = ExitText.crash("main", IllegalStateException("boom"))
        assertTrue(text, text.startsWith("the app crashed (thread main): java.lang.IllegalStateException: boom"))
    }

    @Test
    fun crashTraceIsCapped() {
        fun deep(n: Int): Nothing = if (n == 0) throw RuntimeException("deep") else deep(n - 1)
        val e = try {
            deep(200)
        } catch (x: RuntimeException) {
            x
        }
        assertTrue(ExitText.crash("t", e).lines().size <= 40)
    }

    @Test
    fun exitLineForAJavaCrash() {
        assertEquals(
            "the app stopped at 2026-12-12 15:08:22.100: CRASH (Java) - crash; it was a foreground service, 180 MB",
            ExitText.exit("2026-12-12 15:08:22.100", 4, 0, 125, "crash", 180)
        )
    }

    @Test
    fun exitLineForAKillWithSignalAndNoDescription() {
        assertEquals(
            "the app stopped at t: killed by a signal (signal 9); it was cached",
            ExitText.exit("t", 2, 9, 400, null, 0)
        )
    }

    @Test
    fun unknownCodesStillSaySomething() {
        assertEquals("reason 99", ExitText.reasonName(99))
        assertEquals("importance 7", ExitText.importanceName(7))
    }
}
