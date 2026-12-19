package dev.grumb13.hinter.bubble

import android.view.Display
import dev.grumb13.hinter.lib.AwakeDisplayName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SidebarLogicTest {

    // ---- AwakeLocks ----------------------------------------------------------

    @Test
    fun wakeLockCommandsNameTheDisplay() {
        assertEquals("/system/bin/cmd power set-wakelock acquire -d 34 SCREEN_BRIGHT_WAKE_LOCK", AwakeLocks.acquire(34))
        assertEquals("/system/bin/cmd power set-wakelock release -d 34 SCREEN_BRIGHT_WAKE_LOCK", AwakeLocks.release(34))
    }

    @Test
    fun heldReadsOnlyHeldBubbleLocksOfOurType() {
        val out = """
            Wakelocks:
            Display 34, wakelock type: SCREEN_BRIGHT_WAKE_LOCK: WakeLock{1a2b held=true, refCount=1}
            Display 35, wakelock type: SCREEN_BRIGHT_WAKE_LOCK: WakeLock{3c4d held=false, refCount=0}
            Display 36, wakelock type: PARTIAL_WAKE_LOCK: WakeLock{5e6f held=true, refCount=1}
            Display 0, wakelock type: SCREEN_BRIGHT_WAKE_LOCK: WakeLock{7a8b held=true, refCount=1}
            Display -1, wakelock type: SCREEN_BRIGHT_WAKE_LOCK: WakeLock{9c0d held=true, refCount=1}
        """.trimIndent()
        assertEquals(listOf(34), AwakeLocks.held(out))
        assertEquals(emptyList<Int>(), AwakeLocks.held(null))
        assertEquals(emptyList<Int>(), AwakeLocks.held("Wakelocks:"))
    }

    @Test
    fun neverOnThePhonesGroupOrAnUnknownOne() {
        assertFalse(AwakeLocks.safeGroup(null))
        assertFalse(AwakeLocks.safeGroup(0))
        assertFalse(AwakeLocks.safeGroup(-1))
        assertTrue(AwakeLocks.safeGroup(1))
    }

    @Test
    fun heldLocksAreFoundInAnotherSpelling() {
        val out = "Wakelocks:\n" +
            "display 34, Wakelock Type: screen_bright_wake_lock: WakeLock{1a2b HELD=TRUE, refCount=1}\n" +
            "Display 35, wakelock type: SCREEN_BRIGHT_WAKE_LOCK: WakeLock{1a2c held=false, refCount=0}\n"
        assertEquals(listOf(34), AwakeLocks.held(out))
    }

    @Test
    fun answerMustShowTheLockAndNoError() {
        assertTrue(AwakeLocks.answered("WakeLock{1a2b held=true, refCount=1}"))
        assertFalse(AwakeLocks.answered(null))
        assertFalse(AwakeLocks.answered(""))
        assertFalse(AwakeLocks.answered("Error: Specified displayId (x) must be a non-negative int."))
        assertFalse(AwakeLocks.answered("Security exception: WakeLock needs permission"))
    }

    @Test
    fun planTakesNewAndLetsGoOfOld() {
        val (take, drop) = AwakeLocks.plan(setOf(34, 36), setOf(34, 35))
        assertEquals(setOf(36), take)
        assertEquals(setOf(35), drop)
    }

    // ---- AwakeDisplayName ------------------------------------------------------

    @Test
    fun displayNameCarriesTheFlagAndIsStrippedAgain() {
        assertEquals("com.habby.souls", AwakeDisplayName.of("com.habby.souls", false))
        val n = AwakeDisplayName.of("com.habby.souls", true)
        assertEquals("com.habby.souls" to true, AwakeDisplayName.parse(n))
        assertEquals("com.habby.souls" to false, AwakeDisplayName.parse("com.habby.souls"))
    }

    @Test
    fun lockFlagIsTriedFirstThenExactlyTheOldCombinations() {
        val base = listOf(0x4e0b, 0x0e0b, 16)
        assertEquals(base, AwakeDisplayName.fallbacks(base, false))
        assertEquals(listOf(0x5e0b, 0x1e0b, 0x4e0b, 0x0e0b, 16), AwakeDisplayName.fallbacks(base, true))
    }

    @Test
    fun noDecorsFlagStripsSystemDecorationsBit512ForNonGamesOnly() {
        val encoded = AwakeDisplayName.of("com.airbnb.android", alwaysUnlocked = true, hideSystemDecors = true)
        val opts = AwakeDisplayName.parseOptions(encoded)
        assertEquals("com.airbnb.android", opts.packageName)
        assertTrue(opts.alwaysUnlocked)
        assertTrue(opts.hideSystemDecors)

        val base = listOf(0x4e0b, 0x0e0b, 16) // 0x200 = 512 is set in 0x4e0b and 0x0e0b
        val noDecors = AwakeDisplayName.fallbacks(base, alwaysUnlocked = false, hideSystemDecors = true)
        assertTrue(noDecors.all { (it and AwakeDisplayName.FLAG_SYSTEM_DECORATIONS) == 0 })
        assertEquals(listOf(0x4c0b, 0x0c0b, 16), noDecors)

        val awakeNoDecors = AwakeDisplayName.fallbacks(base, alwaysUnlocked = true, hideSystemDecors = true)
        assertEquals(listOf(0x5c0b, 0x1c0b, 0x4c0b, 0x0c0b, 16), awakeNoDecors)
    }

    // ---- SidebarRing ---------------------------------------------------------

    @Test
    fun ringShowsSleepFirstThenShownThenSpeed() {
        val asleep = SidebarRing.of(shown = true, displayState = Display.STATE_OFF, fps = 50.0, capped = false, hz = 60f, awake = false)
        assertEquals(RingKind.ASLEEP, asleep.kind)
        assertNull(asleep.fps)
        assertEquals(RingKind.SHOWN, SidebarRing.of(true, Display.STATE_ON, null, false, 60f, true).kind)
        val live = SidebarRing.of(false, Display.STATE_ON, 30.0, false, 60f, false)
        assertEquals(RingKind.LIVE, live.kind)
        assertEquals(0.5f, live.fill, 0.001f)
        assertEquals(30, live.fps)
        val capped = SidebarRing.of(false, Display.STATE_ON, 29.6, true, 60f, false)
        assertEquals(RingKind.CAPPED, capped.kind)
        assertEquals(30, capped.fps)
    }

    @Test
    fun ringFillIsClampedAndUnknownSpeedIsFull() {
        assertEquals(SidebarRing.MIN_FILL, SidebarRing.of(false, Display.STATE_ON, 0.0, false, 60f, false).fill, 0.001f)
        assertEquals(1f, SidebarRing.of(false, Display.STATE_ON, 200.0, false, 60f, false).fill, 0.001f)
        val unknown = SidebarRing.of(false, null, null, false, 0f, false)
        assertEquals(1f, unknown.fill, 0.001f)
        assertNull(unknown.fps)
    }
}
