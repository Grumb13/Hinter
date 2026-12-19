package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HiddenAudioMuterTest {

    /** A fake `cmd appops`: PLAY_AUDIO per package, records every command. */
    private class FakeShell(var connected: Boolean = true, var setFails: Boolean = false) {
        val modes = HashMap<String, String>()
        val commands = ArrayList<String>()

        fun run(cmd: String): String? {
            if (!connected) return null
            commands += cmd
            val parts = cmd.split(' ')
            val pkg = parts[3]
            return when (parts[2]) {
                "get" -> modes[pkg]?.let { "PLAY_AUDIO: $it" } ?: "Error: No UID for $pkg in user 0"
                "set" -> if (setFails) "Error: binder died" else {
                    modes[pkg] = parts[5]
                    ""
                }
                else -> ""
            }
        }
    }

    private fun muter(sh: FakeShell, store: HashMap<String, String>, logs: MutableList<String> = ArrayList()) =
        HiddenAudioMuter(sh::run, { HashMap(store) }, { store.clear(); store.putAll(it) }, { logs += it })

    @Test
    fun mute_savesTheModeFirst_thenIgnores_andUnmuteGivesAllowBack() {
        val sh = FakeShell().apply { modes["com.game"] = "default" }
        val store = HashMap<String, String>()
        val m = muter(sh, store)
        m.mute("com.game")
        assertEquals(mapOf("com.game" to "default"), store)
        assertEquals("ignore", sh.modes["com.game"])
        assertEquals("/system/bin/cmd appops set com.game PLAY_AUDIO ignore", sh.commands.last())
        m.unmute("com.game")
        // default after ignore did not bring the sound back on the emulator: allow does.
        assertEquals("allow", sh.modes["com.game"])
        assertTrue(store.isEmpty())
    }

    @Test
    fun mute_twice_setsOnce_andUnmuteOfAnUnmutedAppRunsNothing() {
        val sh = FakeShell().apply { modes["com.game"] = "allow" }
        val m = muter(sh, HashMap())
        m.mute("com.game")
        m.mute("com.game")
        assertEquals(1, sh.commands.count { it.contains(" set ") })
        sh.commands.clear()
        m.unmute("other")
        assertTrue(sh.commands.isEmpty())
    }

    @Test
    fun anAppMutedOutsideHinter_isLeftAlone() {
        val sh = FakeShell().apply { modes["com.game"] = "ignore" }
        val store = HashMap<String, String>()
        val logs = ArrayList<String>()
        muter(sh, store, logs).mute("com.game")
        assertTrue(store.isEmpty())
        assertFalse(sh.commands.any { it.contains(" set ") })
        assertTrue(logs.last(), logs.last().contains("already muted outside Hinter"))
    }

    @Test
    fun failedSet_rollsBack_andUnknownPackage_isNotSaved() {
        val sh = FakeShell(setFails = true).apply { modes["com.game"] = "allow" }
        val store = HashMap<String, String>()
        muter(sh, store).mute("com.game")
        assertTrue(store.isEmpty())
        val sh2 = FakeShell()
        muter(sh2, store).mute("no.such")
        assertTrue(store.isEmpty())
    }

    @Test
    fun unmuteWithoutShizuku_keepsTheEntry_andUnmuteAllKeepsTheOnesAskedFor() {
        val sh = FakeShell(connected = false)
        val store = hashMapOf("a" to "allow", "b" to "default")
        muter(sh, store).unmute("a")
        assertEquals(2, store.size)
        val sh2 = FakeShell().apply { modes["a"] = "ignore"; modes["b"] = "ignore" }
        muter(sh2, store).unmuteAll(keep = setOf("b"))
        assertEquals(mapOf("b" to "default"), store)
        assertEquals("allow", sh2.modes["a"])
    }

    @Test
    fun refusesUnknownOrAmbiguousModesAndRespectsNewExternalChoice() {
        val sh = FakeShell().apply { modes["com.game"] = "vendor" }
        val store = HashMap<String, String>()
        val m = muter(sh, store)
        m.mute("com.game")
        assertEquals("vendor", sh.modes["com.game"])
        assertEquals(null, HiddenAudioMuter.currentMode("Uid mode: PLAY_AUDIO: allow\nPLAY_AUDIO: ignore"))
        assertEquals("ignore", HiddenAudioMuter.currentMode("  PLAY_AUDIO :  IGNORE; time=+1s"))
        sh.modes["com.game"] = "allow"
        m.mute("com.game")
        sh.modes["com.game"] = "deny"
        muter(sh, store).unmuteAll()
        assertEquals("deny", sh.modes["com.game"])
        assertTrue(store.isEmpty())
    }

    @Test
    fun parsing() {
        assertEquals("allow", HiddenAudioMuter.currentMode("PLAY_AUDIO: allow"))
        assertEquals("ignore", HiddenAudioMuter.currentMode("PLAY_AUDIO: ignore; time=+1s"))
        assertEquals("default", HiddenAudioMuter.currentMode("No operations.\nDefault mode: allow"))
        assertEquals(null, HiddenAudioMuter.currentMode("Error: No UID for x in user 0"))
        assertEquals("allow", HiddenAudioMuter.restoreModeFor("default"))
        assertEquals("allow", HiddenAudioMuter.restoreModeFor("weird"))
        assertEquals("foreground", HiddenAudioMuter.restoreModeFor("foreground"))
        assertTrue(HiddenAudioMuter.isFailed("Error: No UID for x in user 0"))
        assertTrue(HiddenAudioMuter.isFailed(null))
        assertFalse(HiddenAudioMuter.isFailed(""))
    }
}
