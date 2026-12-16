package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MainScreenOrderTest {

    private val dump = """
        ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)
        Display #63 (activities from top to bottom):
          * Task{aa11 #9000 type=standard A=10301:com.other.app U=0 visible=true visibleRequested=true mode=fullscreen translucent=false sz=1}
        Display #0 (activities from top to bottom):
          * Task{3f2a1b #8441 type=home I=bitpit.launcher/.Home U=0 visible=true visibleRequested=true mode=fullscreen translucent=false sz=1}
            mResumedActivity: ActivityRecord{1 u0 bitpit.launcher/.Home t8441}
          * Task{b0b0 #8658 type=standard A=10234:com.habby.souls U=0 visible=false visibleRequested=true mode=fullscreen translucent=false sz=1}
            * Task{c1c1 #8659 type=standard A=10234:com.habby.souls U=0 visible=false visibleRequested=true mode=fullscreen translucent=false sz=1}
          * Task{d2d2 #8600 type=standard A=10111:com.m57.hermescontrol U=0 visible=false visibleRequested=false mode=fullscreen translucent=false sz=1}
          * Task{e3e3 #8500 type=standard A=10112:com.fourth.app U=0 visible=false visibleRequested=false mode=fullscreen translucent=false sz=1}
          ResumedActivity: ActivityRecord{1 u0 bitpit.launcher/.Home t8441}
    """.trimIndent()

    @Test
    fun rootTasksOfTheMainScreenTopFirst() {
        assertEquals(
            listOf(
                "#8441 bitpit.launcher (home, visible=true)",
                "#8658 com.habby.souls (standard, visible=false)",
                "#8600 com.m57.hermescontrol (standard, visible=false)",
            ),
            MainScreenOrder.rootTasks(dump, 0),
        )
    }

    @Test
    fun otherDisplaysAreSeparate() {
        assertEquals(listOf("#9000 com.other.app (standard, visible=true)"), MainScreenOrder.rootTasks(dump, 63))
    }

    @Test
    fun maxLimitsTheList() {
        assertEquals(1, MainScreenOrder.rootTasks(dump, 0, max = 1).size)
    }

    @Test
    fun unknownTextGivesEmptyList() {
        assertEquals(emptyList<String>(), MainScreenOrder.rootTasks("Error: something", 0))
    }

    @Test
    fun positionCountsRootTasksOnlyTopFirst() {
        // The nested #8659 is not a root task; 4 roots on display 0.
        assertEquals("2 of 4", MainScreenOrder.positionOf(dump, 0, "com.habby.souls"))
        assertEquals("4 of 4", MainScreenOrder.positionOf(dump, 0, "com.fourth.app"))
    }

    @Test
    fun positionIsNullWhenTheAppIsNotOnThatDisplay() {
        assertNull(MainScreenOrder.positionOf(dump, 0, "com.other.app"))
        assertNull(MainScreenOrder.positionOf("Error: something", 0, "com.habby.souls"))
    }
}
