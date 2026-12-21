package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HiddenFpsLimiterTest {
    @Test fun timeoutKeepsOriginalModeUntilVerifiedCleanup() {
        val shell = FakeShell(setResponse = "Error: command timed out").apply { modes["com.game"] = "standard" }
        val store = HashMap<String, String>()
        val limiter = limiter(shell, store)
        limiter.cap("com.game")
        assertFalse(limiter.isCapped("com.game"))
        assertEquals("standard", store["com.game"])
        limiter.uncap("com.game")
        assertTrue(store.isEmpty())
    }


    /** A fake `cmd game` shell: answers list-modes per package, records every command. */
    private class FakeShell(
        var connected: Boolean = true,
        var setResponse: String? = null,
        var setReturnsNull: Boolean = false,
        var modeResponse: String? = null,
        var resetResponse: String? = null
    ) {
        val modes = HashMap<String, String>()
        val rawModes = HashMap<String, String>()
        val commands = ArrayList<String>()
        var notSupported: Set<String> = emptySet()
        var sfDump: String? = null

        fun run(cmd: String): String? {
            if (!connected) return null
            commands += cmd
            if (cmd.startsWith("/system/bin/dumpsys")) return sfDump
            val parts = cmd.split(' ')
            val pkg = parts.last()
            return when (parts[2]) {
                "list-modes" -> rawModes[pkg]
                    ?: modes[pkg]?.let { "$pkg current mode: $it, available game modes: [standard,custom]" }
                    ?: "Package $pkg is not of game type, to use the game mode commands, it must specify game category in the manifest as android:appCategory=\"game\""
                "set" -> if (setReturnsNull) null else setResponse
                    ?: "Set custom mode intervention config for user `0` in game `$pkg` as: `downscaling-ratio: null;fps-override: 30`"
                "mode" -> if (parts[3] in notSupported) "Game mode: ${parts[3]} not supported by $pkg"
                    else modeResponse ?: "Set game mode to `STANDARD` for user `0` in game `$pkg`"
                "reset" -> resetResponse ?: ""
                else -> ""
            }
        }
    }

    private fun limiter(
        shell: FakeShell,
        store: HashMap<String, String>,
        logs: MutableList<String> = ArrayList(),
        supported: () -> Boolean = { true }
    ) =
        HiddenFpsLimiter(
            shell = shell::run,
            load = { HashMap(store) },
            save = { store.clear(); store.putAll(it) },
            log = { logs += it },
            supported = supported
        )

    @Test
    fun failedResetAfterModeRestoreIsPendingButNotActive() {
        val sh = FakeShell(resetResponse = "Failed").apply { modes["com.game"] = "battery" }
        val store = HashMap<String, String>()
        val l = limiter(sh, store)
        l.cap("com.game", 15)
        l.uncap("com.game")
        assertFalse(l.isCapped("com.game"))
        assertNull(l.limitOf("com.game"))
        assertEquals("battery", store["com.game"])
        l.cap("com.game", 15)
        assertEquals(2, sh.commands.count { "set --fps 15" in it })
        sh.resetResponse = null
        l.uncapAll()
        assertTrue(store.isEmpty())
    }

    @Test
    fun cap_game_savesModeFirst_thenSets30() {
        val sh = FakeShell().apply { modes["com.game"] = "standard" }
        val store = HashMap<String, String>()
        limiter(sh, store).cap("com.game")
        assertEquals(mapOf("com.game" to "standard"), store)
        assertEquals("/system/bin/cmd game set --fps 30 com.game", sh.commands.last())
    }

    @Test
    fun cap_changesOnlyTheNumber_whenAlreadyCapped() {
        val sh = FakeShell().apply { modes["com.game"] = "standard" }
        val store = HashMap<String, String>()
        val logs = ArrayList<String>()
        val l = limiter(sh, store, logs)
        l.cap("com.game", 30)
        l.cap("com.game", 15, "screen off")
        l.cap("com.game", 15, "screen off")
        assertEquals(
            listOf("/system/bin/cmd game set --fps 30 com.game", "/system/bin/cmd game set --fps 15 com.game"),
            sh.commands.filter { it.contains(" set ") }
        )
        assertEquals(1, sh.commands.count { it.contains("list-modes") })
        assertEquals(mapOf("com.game" to "standard"), store)
        assertEquals(15, l.limitOf("com.game"))
        assertTrue(logs.any { it.contains("30 -> 15 (screen off)") })
    }

    @Test
    fun cap_fromAnEarlierRun_setsTheNumberAgain_andUncapForgetsIt() {
        val sh = FakeShell().apply { modes["com.game"] = "standard" }
        val store = hashMapOf("com.game" to "standard")
        val l = limiter(sh, store)
        assertNull(l.limitOf("com.game"))
        l.cap("com.game", 45)
        assertEquals("/system/bin/cmd game set --fps 45 com.game", sh.commands.last())
        assertEquals(45, l.limitOf("com.game"))
        l.uncap("com.game")
        assertNull(l.limitOf("com.game"))
        assertFalse(l.isCapped("com.game"))
    }

    @Test
    fun cap_twice_setsOnce() {
        val sh = FakeShell().apply { modes["com.game"] = "standard" }
        val store = HashMap<String, String>()
        val l = limiter(sh, store)
        l.cap("com.game")
        l.cap("com.game")
        assertEquals(1, sh.commands.count { it.contains(" set ") })
    }

    @Test
    fun cap_notAGame_leftAlone_loggedOnce() {
        val sh = FakeShell()
        val store = HashMap<String, String>()
        val logs = ArrayList<String>()
        val l = limiter(sh, store, logs)
        l.cap("com.app")
        l.cap("com.app")
        assertTrue(store.isEmpty())
        assertFalse(sh.commands.any { it.contains(" set ") })
        assertEquals(1, logs.count { it.contains("does not count com.app as a game") })
    }

    @Test
    fun cap_customMode_leftAlone() {
        val sh = FakeShell().apply { modes["com.game"] = "custom" }
        val store = HashMap<String, String>()
        limiter(sh, store).cap("com.game")
        assertTrue(store.isEmpty())
        assertFalse(sh.commands.any { it.contains(" set ") })
    }

    @Test
    fun uncap_restoresPreviousMode_andForgetsIt() {
        val sh = FakeShell()
        val store = hashMapOf("com.game" to "performance")
        limiter(sh, store).uncap("com.game")
        assertEquals(
            listOf("/system/bin/cmd game mode performance com.game", "/system/bin/cmd game reset com.game"),
            sh.commands
        )
        assertTrue(store.isEmpty())
    }

    @Test
    fun uncap_notCapped_runsNothing() {
        val sh = FakeShell()
        limiter(sh, HashMap()).uncap("com.game")
        assertTrue(sh.commands.isEmpty())
    }

    @Test
    fun uncap_withoutShizuku_keepsEntryForLater() {
        val sh = FakeShell(connected = false)
        val store = hashMapOf("com.game" to "standard")
        limiter(sh, store).uncap("com.game")
        assertEquals(mapOf("com.game" to "standard"), store)
    }

    @Test
    fun uncap_errorResponse_keepsEntryForRetry() {
        val shModeErr = FakeShell(modeResponse = "Error: binder timeout")
        val store1 = hashMapOf("com.game" to "standard")
        limiter(shModeErr, store1).uncap("com.game")
        assertEquals(mapOf("com.game" to "standard"), store1)

        val shResetErr = FakeShell(resetResponse = "Failed to reset game mode")
        val store2 = hashMapOf("com.game" to "performance")
        limiter(shResetErr, store2).uncap("com.game")
        assertEquals(mapOf("com.game" to "performance"), store2)
    }

    @Test
    fun uncapAll_keepsTheOnesAskedFor() {
        val sh = FakeShell()
        val store = hashMapOf("a.game" to "standard", "b.game" to "battery")
        limiter(sh, store).uncapAll(keep = setOf("b.game"))
        assertEquals(mapOf("b.game" to "battery"), store)
        assertTrue(sh.commands.none { it.endsWith("b.game") })
    }

    @Test
    fun parsing() {
        assertEquals("standard", HiddenFpsLimiter.currentMode("com.x current mode: standard, available game modes: [standard,custom]"))
        assertNull(HiddenFpsLimiter.currentMode("Error: something"))
        assertNull(HiddenFpsLimiter.currentMode(null))
        assertEquals("standard", HiddenFpsLimiter.restoreModeFor("unsupported"))
        assertEquals("battery", HiddenFpsLimiter.restoreModeFor("battery"))
        assertTrue(HiddenFpsLimiter.isSetFailed(null))
        assertTrue(HiddenFpsLimiter.isSetFailed("Error: something"))
        assertTrue(HiddenFpsLimiter.isSetFailed("java.lang.SecurityException: denied"))
        assertTrue(HiddenFpsLimiter.isSetFailed("Unknown command: set"))
        assertTrue(HiddenFpsLimiter.isSetFailed("Failed to apply"))
        assertFalse(HiddenFpsLimiter.isSetFailed("Set custom mode intervention config"))
    }

    @Test
    fun cap_unsupportedApi_isNoOp() {
        val sh = FakeShell().apply { modes["com.game"] = "standard" }
        val store = HashMap<String, String>()
        val logs = ArrayList<String>()
        limiter(sh, store, logs, supported = { false }).cap("com.game")
        assertTrue(sh.commands.isEmpty())
        assertTrue(store.isEmpty())
        assertTrue(logs.any { it.contains("Android 13+") })
    }

    @Test
    fun cap_setReturnsNull_rollsBackSavedMode() {
        val sh = FakeShell(setReturnsNull = true).apply { modes["com.game"] = "standard" }
        val store = HashMap<String, String>()
        val logs = ArrayList<String>()
        limiter(sh, store, logs).cap("com.game")
        assertTrue(store.isEmpty())
        assertTrue(logs.any { it.contains("rolled back") })
    }

    @Test
    fun cap_setReturnsError_rollsBackSavedMode() {
        val sh = FakeShell(setResponse = "Error: Unknown command").apply { modes["com.game"] = "performance" }
        val store = HashMap<String, String>()
        limiter(sh, store).cap("com.game")
        assertTrue(store.isEmpty())
    }

    @Test
    fun isCapped_usesInMemoryCacheWithoutReReadingStore() {
        val sh = FakeShell().apply { modes["com.game"] = "standard" }
        var loadCalls = 0
        val backed = HashMap<String, String>()
        val lim = HiddenFpsLimiter(
            shell = { sh.run(it) },
            load = { loadCalls++; HashMap(backed) },
            save = { backed.clear(); backed.putAll(it) },
            log = {}
        )
        assertFalse(lim.isCapped("com.game"))
        lim.cap("com.game")
        assertTrue(lim.isCapped("com.game"))
        assertTrue(lim.isCapped("com.game"))
        assertEquals("load should only run once to seed the cache", 1, loadCalls)
        lim.uncap("com.game")
        assertFalse(lim.isCapped("com.game"))
        assertEquals(1, loadCalls)
    }

    // ---- 1.7.0: the limit is checked when a hidden game draws above it ----

    private val sfSample = """
        |    layerHistory={size=98, active=1}
        |	GameFrameRateOverrides=
        |		(uid, gameModeOverride, gameDefaultOverride)={10241, 30 0} {10250, 15 0}
        |FrameRateOverrides=none
        |Pacesetter Display 4619827259835644672
        |    renderRate=60.00 Hz
        |    enableFrameRateOverride=true
        |""".trimMargin()

    @Test
    fun verify_modeChangedBehindOurBack_setsTheLimitAgain() {
        val sh = FakeShell().apply { modes["com.game"] = "standard" }
        val l = limiter(sh, HashMap())
        l.cap("com.game")
        sh.modes["com.game"] = "performance" // Samsung's game service switched it
        sh.commands.clear()
        val line = l.verify("com.game", 47.3, 10241)!!
        assertEquals(listOf("/system/bin/cmd game list-modes com.game", "/system/bin/cmd game set --fps 30 com.game"), sh.commands)
        assertTrue(line, line.contains("game mode had become performance"))
        assertTrue(line, line.contains("requested 30 fps (Hinter)"))
        assertTrue(line, line.contains("reader 47.3 fps"))
        assertFalse(line, line.contains("override"))
    }

    @Test
    fun verify_stillCustom_explainsOnceWithSurfaceFlinger() {
        val sh = FakeShell().apply { modes["com.game"] = "standard"; sfDump = sfSample }
        val l = limiter(sh, HashMap())
        l.cap("com.game")
        sh.modes["com.game"] = "custom"
        sh.commands.clear()
        val line = l.verify("com.game", 40.0, 10241)!!
        // One list-modes, one SurfaceFlinger dump, no redundant re-set while still custom.
        assertEquals(listOf("/system/bin/cmd game list-modes com.game", "/system/bin/dumpsys SurfaceFlinger --scheduler"), sh.commands)
        assertTrue(line, line.contains("requested 30 fps (Hinter)"))
        assertTrue(line, line.contains("reader 40.0 fps"))
        assertTrue(line, line.contains("game mode custom"))
        assertTrue(line, line.contains("override for uid 10241: 30 fps"))
        // Repeated identical explanation (even with a newer reader value): the check
        // still runs (mode + SurfaceFlinger), the duplicate log line is suppressed,
        // and there is no redundant re-set.
        assertNull(l.verify("com.game", 41.0, 10241))
        assertEquals(
            listOf(
                "/system/bin/cmd game list-modes com.game",
                "/system/bin/dumpsys SurfaceFlinger --scheduler",
                "/system/bin/cmd game list-modes com.game",
                "/system/bin/dumpsys SurfaceFlinger --scheduler"
            ),
            sh.commands
        )
        // The command history was cleared after the initial cap.
        assertEquals(0, sh.commands.count { it.contains("set --fps") })
    }

    @Test
    fun verify_modeChangedBackRecordsNewModeForUncap() {
        val sh = FakeShell().apply { modes["com.game"] = "standard" }
        val store = HashMap<String, String>()
        val l = limiter(sh, store)
        l.cap("com.game")
        sh.modes["com.game"] = "performance"
        val line = l.verify("com.game", 47.3, 10241)!!
        assertTrue(line, line.contains("game mode had become performance"))
        assertEquals("performance", store["com.game"])
        sh.commands.clear()
        l.uncap("com.game")
        assertEquals(listOf("/system/bin/cmd game mode performance com.game", "/system/bin/cmd game reset com.game"), sh.commands)
        assertTrue(store.isEmpty())
    }

    @Test
    fun verify_unexpectedListModesDoesNotConsumeExplanation() {
        val sh = FakeShell().apply { modes["com.game"] = "standard" }
        val l = limiter(sh, HashMap())
        l.cap("com.game")
        sh.rawModes["com.game"] = "Error: binder died"
        val first = l.verify("com.game", 47.3, 10241)!!
        assertTrue(first, first.contains("unexpected answer"))
        assertEquals(listOf("/system/bin/cmd game list-modes com.game"), sh.commands.drop(2))
        sh.rawModes.clear()
        sh.modes["com.game"] = "custom"
        sh.sfDump = sfSample
        sh.commands.clear()
        val second = l.verify("com.game", 47.3, 10241)!!
        assertEquals(listOf("/system/bin/cmd game list-modes com.game", "/system/bin/dumpsys SurfaceFlinger --scheduler"), sh.commands)
        assertTrue(second, second.contains("override for uid 10241: 30 fps"))
    }

    @Test
    fun verify_customModeWithoutSurfaceFlingerOverride_setsLimitAgain() {
        val noOverride = sfSample.replace("{10241, 30 0}", "")
        val sh = FakeShell().apply { modes["com.game"] = "standard"; sfDump = noOverride }
        val l = limiter(sh, HashMap())
        l.cap("com.game", 15)
        sh.modes["com.game"] = "custom"
        sh.commands.clear()
        val line = l.verify("com.game", 33.6, 10241)!!
        assertEquals(
            listOf(
                "/system/bin/cmd game list-modes com.game",
                "/system/bin/dumpsys SurfaceFlinger --scheduler",
                "/system/bin/cmd game set --fps 15 com.game"
            ),
            sh.commands
        )
        assertTrue(line, line.contains("requested 15 fps (Hinter), reader 33.6 fps"))
        assertTrue(line, line.contains("no override for uid 10241"))
        assertTrue(line, line.contains("set again"))
    }

    @Test
    fun verify_customModeWithWrongSurfaceFlingerOverride_setsLimitAgain() {
        val sh = FakeShell().apply { modes["com.game"] = "standard"; sfDump = sfSample }
        val l = limiter(sh, HashMap())
        l.cap("com.game", 15)
        sh.modes["com.game"] = "custom"
        sh.commands.clear()
        val line = l.verify("com.game", 33.6, 10241)!!
        assertEquals(
            listOf(
                "/system/bin/cmd game list-modes com.game",
                "/system/bin/dumpsys SurfaceFlinger --scheduler",
                "/system/bin/cmd game set --fps 15 com.game"
            ),
            sh.commands
        )
        assertTrue(line, line.contains("SurfaceFlinger had 30.0 fps"))
    }

    @Test
    fun verify_surfaceFlingerRepairFailureThenSuccess_retriesAndExplainsBoth() {
        val noOverride = sfSample.replace("{10241, 30 0}", "")
        val sh = FakeShell().apply {
            modes["com.game"] = "standard"
            sfDump = noOverride
        }
        val l = limiter(sh, HashMap())
        l.cap("com.game", 30)
        sh.modes["com.game"] = "custom"
        sh.setResponse = "Error: binder timeout"
        sh.commands.clear()

        val failed = l.verify("com.game", 40.0, 10241)!!
        assertTrue(failed, failed.contains("no override for uid 10241"))
        assertTrue(failed, failed.contains("setting it again failed"))
        assertEquals(1, sh.commands.count { it.contains("set --fps 30") })

        sh.setResponse = null
        val repaired = l.verify("com.game", 40.0, 10241)!!
        assertTrue(repaired, repaired.contains("no override for uid 10241"))
        assertTrue(repaired, repaired.contains("so the limit is set again"))
        assertFalse(repaired, repaired.contains("failed"))
        assertEquals(2, sh.commands.count { it.contains("set --fps 30") })
    }

    @Test
    fun verify_overrideDisappearsAfterHealthyExplanation_repairsAgain() {
        val sh = FakeShell().apply { modes["com.game"] = "standard"; sfDump = sfSample }
        val l = limiter(sh, HashMap())
        l.cap("com.game", 30)
        sh.modes["com.game"] = "custom"
        sh.commands.clear()

        val healthy = l.verify("com.game", 40.0, 10241)!!
        assertTrue(healthy, healthy.contains("override for uid 10241: 30 fps"))
        assertTrue(sh.commands.none { it.contains("set --fps") })

        sh.sfDump = sfSample.replace("{10241, 30 0}", "")
        sh.commands.clear()
        val repaired = l.verify("com.game", 40.0, 10241)!!
        assertTrue(repaired, repaired.contains("no override for uid 10241"))
        assertTrue(repaired, repaired.contains("so the limit is set again"))
        assertEquals(
            listOf(
                "/system/bin/cmd game list-modes com.game",
                "/system/bin/dumpsys SurfaceFlinger --scheduler",
                "/system/bin/cmd game set --fps 30 com.game"
            ),
            sh.commands
        )
    }

    @Test
    fun verify_repeatedIdenticalRepairFailure_suppressesLogButStillChecks() {
        val noOverride = sfSample.replace("{10241, 30 0}", "")
        val sh = FakeShell().apply {
            modes["com.game"] = "standard"
            sfDump = noOverride
        }
        val l = limiter(sh, HashMap())
        l.cap("com.game", 30)
        sh.modes["com.game"] = "custom"
        sh.setResponse = "Error: binder timeout"
        sh.commands.clear()

        val first = l.verify("com.game", 40.0, 10241)!!
        assertTrue(first, first.contains("setting it again failed"))
        assertNull(l.verify("com.game", 40.0, 10241))
        // The duplicate explanation is suppressed, but the check and one bounded
        // repair attempt still run on each verification call.
        assertEquals(2, sh.commands.count { it.contains("list-modes") })
        assertEquals(2, sh.commands.count { it.contains("dumpsys SurfaceFlinger") })
        assertEquals(2, sh.commands.count { it.contains("set --fps 30") })
    }

    @Test
    fun verify_failedSurfaceFlingerReadIsRetried() {
        val sh = FakeShell().apply { modes["com.game"] = "standard" }
        val l = limiter(sh, HashMap())
        l.cap("com.game")
        sh.modes["com.game"] = "custom"
        val first = l.verify("com.game", 33.6, 10241)!!
        assertTrue(first, first.contains("SurfaceFlinger: not read"))
        sh.sfDump = sfSample
        sh.commands.clear()
        val second = l.verify("com.game", 33.6, 10241)!!
        assertTrue(second, second.contains("override for uid 10241: 30 fps"))
        assertEquals(listOf("/system/bin/cmd game list-modes com.game", "/system/bin/dumpsys SurfaceFlinger --scheduler"), sh.commands)
    }

    @Test
    fun verify_newLimitExplainsAgain() {
        val sample15 = sfSample.replace("{10241, 30 0}", "{10241, 15 0}")
        val sh = FakeShell().apply { modes["com.game"] = "standard"; sfDump = sfSample }
        val l = limiter(sh, HashMap())
        l.cap("com.game", 30)
        sh.modes["com.game"] = "custom"
        val first = l.verify("com.game", 40.0, 10241)!!
        assertTrue(first, first.contains("requested 30 fps"))
        l.cap("com.game", 15)
        sh.sfDump = sample15
        val second = l.verify("com.game", 33.6, 10241)!!
        assertTrue(second, second.contains("requested 15 fps"))
        assertTrue(second, second.contains("override for uid 10241: 15 fps"))
    }

    @Test
    fun verify_disconnected_separatesRequestedAndReader() {
        val sh = FakeShell().apply { modes["com.game"] = "standard" }
        val l = limiter(sh, HashMap())
        l.cap("com.game")
        sh.connected = false
        val line = l.verify("com.game", 52.25, 10241)!!
        assertTrue(line, line.contains("requested 30 fps (Hinter)"))
        assertTrue(line, line.contains("reader 52.3 fps"))
        assertTrue(line, line.contains("no connection to Shizuku"))
    }

    @Test
    fun verify_notCappedByUs_doesNothing() {
        val sh = FakeShell().apply { modes["com.game"] = "standard" }
        assertNull(limiter(sh, HashMap()).verify("com.game", 50.0, 1))
        assertTrue(sh.commands.isEmpty())
    }

    @Test
    fun uncap_modeNotSupportedAnyMore_fallsBackToStandard() {
        val sh = FakeShell().apply { notSupported = setOf("performance") }
        val store = hashMapOf("com.game" to "performance")
        limiter(sh, store).uncap("com.game")
        assertTrue(sh.commands.contains("/system/bin/cmd game mode standard com.game"))
        assertTrue(store.isEmpty())
    }

    @Test
    fun sfSummary_readsTheOverrideForTheUid() {
        assertEquals(
            "override for uid 10250: 15 fps (game default 0), frame-rate override enabled: true, render rate 60.00 Hz",
            HiddenFpsLimiter.sfSummary(sfSample, 10250)
        )
        assertTrue(HiddenFpsLimiter.sfSummary(sfSample, 1).startsWith("no override for uid 1"))
        assertEquals("no Game Mode override table (format not recognised)", HiddenFpsLimiter.sfSummary("nothing", 1))
        assertEquals("not read", HiddenFpsLimiter.sfSummary(null, 1))
        assertTrue(HiddenFpsLimiter.isNotSupported("Game mode: performance not supported by com.habby.souls"))
        assertFalse(HiddenFpsLimiter.isNotSupported("Set game mode to `STANDARD`"))
    }
}
