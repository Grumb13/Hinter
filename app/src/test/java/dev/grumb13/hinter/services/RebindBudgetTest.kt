package dev.grumb13.hinter.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RebindBudgetTest {
    @Test
    fun givesThreeGrowingWaitsThenStops() {
        val b = RebindBudget()
        assertEquals(2_000L, b.next())
        assertEquals(10_000L, b.next())
        assertEquals(30_000L, b.next())
        assertNull(b.next())
        assertNull(b.next())
    }

    @Test
    fun aConnectGivesTheWholeBudgetBack() {
        val b = RebindBudget()
        b.next()
        b.next()
        b.reset()
        assertEquals(2_000L, b.next())
    }
}
