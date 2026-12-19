package dev.grumb13.hinter.lib

import dev.grumb13.hinter.lib.RecentsExclusion.TaskApp
import dev.grumb13.hinter.lib.RecentsExclusion.TaskSpot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentsExclusionTest {
    private val bubbles = setOf(13, 14)

    @Test
    fun `a task in a bubble is hidden once`() {
        val tasks = listOf(TaskSpot(32, 13), TaskSpot(5, 0))
        val first = RecentsExclusion.plan(tasks, bubbles, excluded = emptySet())
        assertEquals(setOf(32), first.exclude)
        assertTrue(first.restore.isEmpty())

        val again = RecentsExclusion.plan(tasks, bubbles, excluded = setOf(32))
        assertTrue("nothing to do once hidden", again.isEmpty)
    }

    @Test
    fun `a hidden task back on the main screen is given back`() {
        val p = RecentsExclusion.plan(listOf(TaskSpot(32, 0)), bubbles, excluded = setOf(32))
        assertEquals(setOf(32), p.restore)
        assertTrue(p.exclude.isEmpty())
    }

    @Test
    fun `a hidden task moved to another bubble stays hidden`() {
        val p = RecentsExclusion.plan(listOf(TaskSpot(32, 14)), bubbles, excluded = setOf(32))
        assertTrue(p.isEmpty)
    }

    @Test
    fun `a task whose bubble display is gone is given back`() {
        // The display was released; Android has not moved the task yet.
        val p = RecentsExclusion.plan(listOf(TaskSpot(32, 13)), bubbleDisplays = emptySet(), excluded = setOf(32))
        assertEquals(setOf(32), p.restore)
    }

    @Test
    fun `a hidden task that ended is forgotten, not changed`() {
        val p = RecentsExclusion.plan(listOf(TaskSpot(5, 0)), bubbles, excluded = setOf(32))
        assertEquals(setOf(32), p.forget)
        assertTrue(!p.changesTasks)
    }

    @Test
    fun `tasks on the main screen that Hinter never hid are left alone`() {
        // Tasks the system excludes itself (system bubbles) are not in [excluded].
        val p = RecentsExclusion.plan(listOf(TaskSpot(7, 0), TaskSpot(8, 0)), bubbles, excluded = emptySet())
        assertTrue(p.isEmpty)
    }

    @Test
    fun `Close gets back only the closing app's hidden tasks`() {
        val tasks = listOf(
            TaskApp(32, setOf("com.game")),
            TaskApp(33, setOf("com.game")),
            TaskApp(40, setOf("com.other")),
            TaskApp(5, setOf("com.game")), // on the main screen, never hidden by Hinter
        )
        val ids = RecentsExclusion.giveBackPlan(tasks, "com.game", excluded = setOf(32, 33, 40))
        assertEquals(setOf(32, 33), ids)
    }

    @Test
    fun `Close of an app with nothing hidden changes nothing`() {
        val tasks = listOf(TaskApp(5, setOf("com.game")))
        assertTrue(RecentsExclusion.giveBackPlan(tasks, "com.game", excluded = emptySet()).isEmpty())
    }
}
