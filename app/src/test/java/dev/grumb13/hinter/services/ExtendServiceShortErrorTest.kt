package dev.grumb13.hinter.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Verifies launch-failure Toast text never dumps a multi-line Java stack trace. */
class ExtendServiceShortErrorTest {

    @Test
    fun takesOnlyFirstNonBlankLineOfStackTrace() {
        val raw = "\n  java.lang.SecurityException: denied\n\tat android.os.Parcel.createException(Parcel.java:1)\n\tat foo.Bar(Bar.kt:2)"
        assertEquals("java.lang.SecurityException: denied", ExtendService.shortError(raw))
    }

    @Test
    fun capsLongSingleLineAt120CharsWithEllipsis() {
        val longLine = "a".repeat(200)
        val out = ExtendService.shortError(longLine)
        assertEquals(120, out.length)
        assertTrue(out.endsWith("…"))
    }

    @Test
    fun nullOrBlankFallsBackToUnknownError() {
        assertEquals("unknown error", ExtendService.shortError(null))
        assertEquals("unknown error", ExtendService.shortError("   \n\t  "))
    }
}
