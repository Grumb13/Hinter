package dev.grumb13.hinter.lib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrientationEventFilterTest {
    @Test
    fun requestedReadsTaskAndOrientation() {
        val ev = OrientationEventFilter.requested(
            "onActivityRequestedOrientationChanged",
            arrayOf<Any?>(42, 0)
        )
        assertEquals(42 to 0, ev)
    }

    @Test
    fun requestedIgnoresOtherCallbacksAndMalformedArgs() {
        assertNull(OrientationEventFilter.requested("onTaskStackChanged", emptyArray()))
        assertNull(OrientationEventFilter.requested("onActivityRequestedOrientationChanged", null))
        assertNull(OrientationEventFilter.requested("onActivityRequestedOrientationChanged", arrayOf<Any?>(42)))
        assertNull(OrientationEventFilter.requested("onActivityRequestedOrientationChanged", arrayOf<Any?>("42", 1)))
        assertNull(OrientationEventFilter.requested("onActivityRequestedOrientationChanged", arrayOf<Any?>(42, null)))
    }

    @Test
    fun stackChangedRecognizesOnlyZeroArgumentCallback() {
        assertTrue(OrientationEventFilter.stackChanged("onTaskStackChanged", emptyArray()))
        assertTrue(OrientationEventFilter.stackChanged("onTaskStackChanged", null))
        assertFalse(OrientationEventFilter.stackChanged("onTaskStackChanged", arrayOf<Any?>(1)))
        assertFalse(OrientationEventFilter.stackChanged("onActivityRequestedOrientationChanged", emptyArray()))
        assertFalse(OrientationEventFilter.stackChanged("onTaskStackChangedBackground", emptyArray()))
    }

    @Test
    fun targetDisplayFiltersTaskToWatchedDisplay() {
        val tasks = listOf(7 to 12, 8 to 0, 9 to 13)
        assertEquals(12, OrientationEventFilter.targetDisplay(7, tasks, setOf(12, 0)))
        assertEquals(0, OrientationEventFilter.targetDisplay(8, tasks, setOf(12, 0)))
        assertNull(OrientationEventFilter.targetDisplay(9, tasks, setOf(12, 0)))
        assertNull(OrientationEventFilter.targetDisplay(99, tasks, setOf(12, 0)))
        assertNull(OrientationEventFilter.targetDisplay(7, tasks, emptySet()))
    }
}
