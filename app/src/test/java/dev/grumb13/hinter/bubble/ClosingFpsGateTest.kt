package dev.grumb13.hinter.bubble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClosingFpsGateTest {
    private val gate = ClosingFpsGate()

    @Test fun onlyDefersTheEmptyPanelDuringHandoff() {
        assertFalse(gate.defer(null))
        val token = gate.start()
        assertTrue(gate.defer(null))
        assertFalse(gate.defer("next"))
        assertTrue(gate.finish(token))
        assertFalse(gate.defer(null))
    }

    @Test fun cancellationReleasesLimitsAndLateCompletionIsIgnored() {
        val token = gate.start()
        assertTrue(gate.finish(token))
        assertFalse(gate.defer(null))
        assertFalse(gate.finish(token))
    }

    @Test fun staleCancellationCannotReleaseANewerHandoff() {
        val first = gate.start()
        val second = gate.start()
        assertFalse(gate.finish(first))
        assertTrue(gate.defer(null))
        assertTrue(gate.finish(second))
        assertFalse(gate.defer(null))
    }
}
