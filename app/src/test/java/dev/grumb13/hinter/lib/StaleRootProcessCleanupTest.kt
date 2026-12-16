package dev.grumb13.hinter.lib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class StaleRootProcessCleanupTest {

    @Test
    fun findSiblingRootPids_matchesOnlyExactSiblingFlavorAndSkipsSelf() {
        val entries = sequenceOf(
            100 to "dev.grumb13.hinter\u0000",
            200 to "dev.grumb13.hinter:rootsvc\u0000",
            201 to "dev.grumb13.hinter:rootsvc\u0000--extra",
            202 to "dev.grumb13.hinter:rootsvc   \u0000",
            300 to "dev.grumb13.hinter.debug:rootsvc\u0000",
            400 to "com.habby.souls\u0000",
            500 to null
        )

        val prodStale = StaleRootProcessCleanup.findSiblingRootPids(
            myPid = 201,
            myProcessName = "dev.grumb13.hinter:rootsvc\u0000",
            entries = entries
        )
        assertEquals(listOf(200, 202), prodStale)

        val labStale = StaleRootProcessCleanup.findSiblingRootPids(
            myPid = 301,
            myProcessName = "dev.grumb13.hinter.debug:rootsvc",
            entries = entries
        )
        assertEquals(listOf(300), labStale)
    }

    @Test
    fun findSiblingRootPids_refusesToMatchWhenSelfIsNotRootService() {
        val entries = sequenceOf(
            100 to "dev.grumb13.hinter",
            101 to "dev.grumb13.hinter"
        )
        val stale = StaleRootProcessCleanup.findSiblingRootPids(
            myPid = 100,
            myProcessName = "dev.grumb13.hinter",
            entries = entries
        )
        assertTrue(stale.isEmpty())
    }

    @Test
    fun terminatePids_sendsSigtermOnlyWhenProcessExitsPromptly() {
        val signals = ArrayList<Pair<Int, Int>>()
        var alive = true
        val report = StaleRootProcessCleanup.terminatePids(
            stalePids = listOf(22773),
            sendSignal = { pid, sig ->
                signals += pid to sig
                if (sig == 15) alive = false
            },
            termSignal = 15,
            killSignal = 9,
            isAlive = { alive },
            sleep = {}
        )

        assertEquals(listOf(22773 to 15), signals)
        assertEquals("terminated 1 stale root process(es) [pid=22773]", report)
    }

    @Test
    fun terminatePids_escalatesToSigkillWhenSigtermIgnored() {
        val signals = ArrayList<Pair<Int, Int>>()
        var alive = true
        val report = StaleRootProcessCleanup.terminatePids(
            stalePids = listOf(9999),
            sendSignal = { pid, sig ->
                signals += pid to sig
                if (sig == 9) alive = false
            },
            termSignal = 15,
            killSignal = 9,
            isAlive = { alive },
            sleep = {}
        )

        assertEquals(listOf(9999 to 15, 9999 to 9), signals)
        assertEquals("terminated 1 stale root process(es) [pid=9999]", report)
    }

    @Test
    fun cleanupSiblings_scansFakeProcDirectoryAndSignalsOnlyOldSibling() {
        val fakeProc = Files.createTempDirectory("fake-proc").toFile()
        try {
            File(fakeProc, "1001").apply { mkdir(); File(this, "cmdline").writeText("dev.grumb13.hinter:rootsvc\u0000") }
            File(fakeProc, "1002").apply { mkdir(); File(this, "cmdline").writeText("dev.grumb13.hinter:rootsvc\u0000") }
            File(fakeProc, "1003").apply { mkdir(); File(this, "cmdline").writeText("dev.grumb13.hinter.debug:rootsvc\u0000") }
            File(fakeProc, "self").mkdir()

            val killed = ArrayList<Int>()
            val report = StaleRootProcessCleanup.cleanupSiblings(
                myPid = 1002,
                myProcessName = "dev.grumb13.hinter:rootsvc",
                procDir = fakeProc,
                sendSignal = { pid, _ ->
                    killed += pid
                    File(fakeProc, pid.toString()).deleteRecursively()
                },
                sleep = {}
            )

            assertEquals(listOf(1001), killed)
            assertEquals("terminated 1 stale root process(es) [pid=1001]", report)
            assertTrue(File(fakeProc, "1002").exists())
            assertTrue(File(fakeProc, "1003").exists())
        } finally {
            fakeProc.deleteRecursively()
        }
    }
}
