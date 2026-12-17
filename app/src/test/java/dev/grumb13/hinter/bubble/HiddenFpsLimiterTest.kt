package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HiddenFpsLimiterTest {

    /** A fake `cmd game` shell: answers list-modes per package, records every command. */
    private class FakeShell(
        var connected: Boolean = true,
        var setResponse: String? = null,
        var setReturnsNull: Boolean = false,
        var modeResponse: String? = null,
        var resetResponse: String? = null
    ) {
        val modes = HashMap<String, String>()
        val commands = ArrayList<String>()

        fun run(cmd: String): String? {
            if (!connected) return null
            commands += cmd
            val parts = cmd.split(' ')
            val pkg = parts.last()
            return when (parts[2]) {
                "list-modes" -> modes[pkg]?.let { "$pkg current mode: $it, available game modes: [standard,custom]" }
                    ?: "Package $pkg is not of game type, to use the game mode commands, it must specify game category in the manifest as android:appCategory=\"game\""
                "set" -> if (setReturnsNull) null else setResponse
                    ?: "Set custom mode intervention config for user `0` in game `$pkg` as: `downscaling-ratio: null;fps-override: 30`"
                "mode" -> modeResponse ?: "Set game mode to `STANDARD` for user `0` in game `$pkg`"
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

}
