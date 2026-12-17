package dev.grumb13.hinter.services

import dev.grumb13.hinter.bubble.AwakeLocks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClientCleanupTrackerTest {
    private val pkg = "com.example.game"
    private val held = "Display 7, wakelock type: SCREEN_BRIGHT_WAKE_LOCK: WakeLock{1a2b held=true, refCount=1}"

    private fun ClientCleanupTracker.run(cmd: String, out: String?) = noteCommand(CommandPolicy.tokenize(cmd), out)

    @Test
    fun heldWakeLocksAreReleasedAndReleasedOnesForgotten() {
        val t = ClientCleanupTracker()
        t.run(AwakeLocks.acquire(7), held)
        t.run(AwakeLocks.acquire(9), held.replace("7", "9"))
        t.run(AwakeLocks.release(9), "released")
        assertEquals(listOf(AwakeLocks.release(7)), t.cleanupCommands())
    }

    @Test
    fun failedAcquireIsNotTracked() {
        val t = ClientCleanupTracker()
        t.run(AwakeLocks.acquire(7), "Error: java.lang.SecurityException")
        t.run(AwakeLocks.acquire(8), null)
        assertTrue(t.cleanupCommands().isEmpty())
    }

    @Test
    fun fpsCapRestoresTheModeSeenBeforeIt() {
        val t = ClientCleanupTracker()
        t.run("/system/bin/cmd game list-modes $pkg", "package: $pkg, current mode: performance, available game modes: [standard,performance]")
        t.run("/system/bin/cmd game set --fps 30 $pkg", "")
        assertEquals(
            listOf("/system/bin/cmd game mode performance $pkg", "/system/bin/cmd game reset $pkg"),
            t.cleanupCommands()
        )
        // The app removed the cap itself: nothing left to undo.
        t.run("/system/bin/cmd game mode performance $pkg", "")
        t.run("/system/bin/cmd game reset $pkg", "")
        assertTrue(t.cleanupCommands().isEmpty())
    }

    @Test
    fun unknownOrUnrestorableModeFallsBackToStandard() {
        val t = ClientCleanupTracker()
        t.run("/system/bin/cmd game set --fps 30 $pkg", "")
        assertEquals("/system/bin/cmd game mode standard $pkg", t.cleanupCommands().first())
    }

    @Test
    fun failedCapIsNotTracked() {
        val t = ClientCleanupTracker()
        t.run("/system/bin/cmd game set --fps 30 $pkg", "Package $pkg is not of game type")
        assertTrue(t.cleanupCommands().isEmpty())
    }

    @Test
    fun clearForgetsEverything() {
        val t = ClientCleanupTracker()
        t.run(AwakeLocks.acquire(7), held)
        t.run("/system/bin/cmd game set --fps 30 $pkg", "")
        t.clear()
        assertTrue(t.cleanupCommands().isEmpty())
    }
}
