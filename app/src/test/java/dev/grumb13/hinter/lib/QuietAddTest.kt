package dev.grumb13.hinter.lib

import dev.grumb13.hinter.lib.QuietAdd.Task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QuietAddTest {
    private val vd = 81

    @Test
    fun hiddenTaskOnTheMainScreenIsPicked() {
        val p = QuietAdd.pick(listOf(Task(8731, 0, visible = false, parent = -1)), vd)
        assertEquals(8731, p.taskId)
        assertEquals("hidden on display 0", p.why)
    }

    @Test
    fun hiddenTaskWithoutParentInfoIsPicked() {
        assertEquals(8731, QuietAdd.pick(listOf(Task(8731, 0, false, null)), vd).taskId)
    }

    /** Lab4: adding from full screen went grey through the old move when another app lay under it. */
    @Test
    fun visibleTaskIsPickedToo() {
        val p = QuietAdd.pick(listOf(Task(8731, 0, visible = true, parent = -1)), vd)
        assertEquals(8731, p.taskId)
        assertEquals("visible on display 0", p.why)
    }

    @Test
    fun unknownVisibilityIsPickedAndSaidSo() {
        val p = QuietAdd.pick(listOf(Task(8731, 0, visible = null, parent = -1)), vd)
        assertEquals(8731, p.taskId)
        assertEquals("visibility unknown on display 0", p.why)
    }

    @Test
    fun visibleNestedTaskKeepsTheOldPath() {
        assertNull(QuietAdd.pick(listOf(Task(8731, 0, true, parent = 8700)), vd).taskId)
    }

    @Test
    fun nestedTaskKeepsTheOldPath() {
        assertNull(QuietAdd.pick(listOf(Task(8731, 0, false, parent = 8700)), vd).taskId)
    }

    @Test
    fun taskThatIsItsOwnParentIsPicked() {
        assertEquals(8731, QuietAdd.pick(listOf(Task(8731, 0, false, parent = 8731)), vd).taskId)
    }

    @Test
    fun coldStartAndTasksAlreadyOnTheTargetAreLeftAlone() {
        assertNull(QuietAdd.pick(emptyList(), vd).taskId)
        assertNull(QuietAdd.pick(listOf(Task(8731, vd, false, -1)), vd).taskId)
    }

    @Test
    fun severalTasksElsewhereKeepTheOldPath() {
        val p = QuietAdd.pick(listOf(Task(1, 0, false, -1), Task(2, 0, false, -1)), vd)
        assertNull(p.taskId)
        assertEquals("2 tasks elsewhere", p.why)
    }

    // ---- lab5: the app under a visible one comes forward first ----

    private val standard = 1
    private val home = 2
    private val recents = 3

    /** getRunningTasks order: visible tasks first, then the hidden ones of each display top to bottom. */
    private fun o(id: Int, display: Int, visible: Boolean?, type: Int?, pkg: String, parent: Int? = -1) =
        QuietAdd.Other(id, display, visible, parent, type, pkg)

    /** Lab4 video 19:03: Hermes under the game went grey and slid in; it must come forward first. */
    @Test
    fun ordinaryAppUnderAVisibleOneComesForwardFirst() {
        val u = QuietAdd.under(
            listOf(
                o(8901, 0, true, standard, "com.habby.souls"),
                o(8622, 0, false, standard, "com.m57.hermescontrol"),
                o(8440, 0, false, home, "bitpit.launcher"),
            ),
            picked = 8901, display = 0
        )
        assertEquals(8622, u.taskId)
        assertEquals("com.m57.hermescontrol (task 8622) was under it", u.why)
    }

    @Test
    fun theFirstHiddenTaskOfTheSameDisplayIsTheOneUnderIt() {
        val u = QuietAdd.under(
            listOf(
                o(50, vd, true, standard, "on.the.bubble"),       // visible on another display
                o(8901, 0, true, standard, "com.habby.souls"),
                o(60, vd, false, standard, "hidden.on.the.bubble"), // hidden, other display, listed earlier
                o(8622, 0, false, standard, "com.m57.hermescontrol"),
                o(8700, 0, false, standard, "further.down"),
            ),
            picked = 8901, display = 0
        )
        assertEquals(8622, u.taskId)
    }

    /** With home under it the wallpaper suppresses Shell's grey; home cannot be started from Recents anyway. */
    @Test
    fun homeUnderItKeepsTodaysPath() {
        val u = QuietAdd.under(
            listOf(o(8901, 0, true, standard, "com.habby.souls"), o(8440, 0, false, home, "bitpit.launcher")),
            picked = 8901, display = 0
        )
        assertNull(u.taskId)
        assertEquals("home under it (bitpit.launcher)", u.why)
    }

    @Test
    fun recentsOrUnknownTypeUnderItKeepsTodaysPath() {
        assertNull(QuietAdd.under(listOf(o(1, 0, true, standard, "a"), o(2, 0, false, recents, "r")), 1, 0).taskId)
        val u = QuietAdd.under(listOf(o(1, 0, true, standard, "a"), o(2, 0, false, null, "x")), 1, 0)
        assertNull(u.taskId)
        assertEquals("type ? under it (x)", u.why)
    }

    @Test
    fun aHiddenAppNeedsNothingFirst() {
        val u = QuietAdd.under(
            listOf(o(8622, 0, true, standard, "com.m57.hermescontrol"), o(8901, 0, false, standard, "com.habby.souls")),
            picked = 8901, display = 0
        )
        assertNull(u.taskId)
        assertEquals("app not in front", u.why)
    }

    @Test
    fun anotherVisibleTaskOnTheDisplayKeepsTodaysPath() {
        val u = QuietAdd.under(
            listOf(
                o(8901, 0, true, standard, "com.habby.souls"),
                o(77, 0, true, standard, "a.pip.app"),
                o(8622, 0, false, standard, "com.m57.hermescontrol"),
            ),
            picked = 8901, display = 0
        )
        assertNull(u.taskId)
        assertEquals("1 other visible task(s) on display 0", u.why)
    }

    @Test
    fun nestedOrMissingTaskUnderItKeepsTodaysPath() {
        val nested = QuietAdd.under(
            listOf(o(1, 0, true, standard, "a"), o(2, 0, false, standard, "b", parent = 9)), 1, 0
        )
        assertNull(nested.taskId)
        assertEquals("task 2 under it sits in root 9", nested.why)
        assertEquals("nothing under it", QuietAdd.under(listOf(o(1, 0, true, standard, "a")), 1, 0).why)
        assertEquals("task 1 not on display 0", QuietAdd.under(listOf(o(1, vd, true, standard, "a")), 1, 0).why)
    }
}
