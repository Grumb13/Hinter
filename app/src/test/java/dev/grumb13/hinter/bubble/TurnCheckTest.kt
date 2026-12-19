package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Test

class TurnCheckTest {
    private val portrait = DisplaySpec(1440, 3120, 560)
    private val landscape = DisplaySpec(3120, 1440, 560)

    @Test
    fun newSizeMeansTheTurnTook() {
        assertEquals(TurnCheck.Result.TOOK, TurnCheck.result(landscape, portrait, 3120 to 1440))
    }

    @Test
    fun theOldSizeStillThereMeansItDidNot() {
        assertEquals(TurnCheck.Result.DID_NOT, TurnCheck.result(landscape, portrait, 1440 to 3120))
    }

    @Test
    fun noAnswerOrAnotherSizeIsUnknown() {
        assertEquals(TurnCheck.Result.UNKNOWN, TurnCheck.result(landscape, portrait, null))
        assertEquals(TurnCheck.Result.UNKNOWN, TurnCheck.result(landscape, portrait, 1080 to 2400))
    }
}
