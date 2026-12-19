package dev.grumb13.hinter.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandOutcomeTest {
    @Test fun incompleteOutputNeverSignalsSuccess() {
        assertTrue(commandOutcome(null, "partial", true).startsWith("Error"))
        assertTrue(commandOutcome(1, "", true).startsWith("Error"))
        assertTrue(commandOutcome(0, "partial", false).startsWith("Error"))
        assertTrue(commandOutcome(1, "mode not supported by app", true).contains("not supported"))
        assertEquals("", commandOutcome(0, "", true))
        assertEquals("ok", commandOutcome(0, "ok", true))
    }
}
