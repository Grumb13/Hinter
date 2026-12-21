package dev.grumb13.hinter.bubble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AwakeLocksGroupTest {
    @Test
    fun leftoverReleaseChecksEachReplyAndSkipsLiveDisplays() {
        val calls = mutableListOf<String>()
        val failed = AwakeLocks.releaseLeftovers(listOf(3, 4, 5, 6), setOf(3)) { cmd ->
            calls += cmd
            when (cmd) {
                AwakeLocks.release(4) -> "WakeLock{held=false}"
                AwakeLocks.release(5) -> "Error: wakelock permission denied"
                else -> null
            }
        }
        assertTrue(calls == listOf(4, 5, 6).map(AwakeLocks::release))
        assertTrue(failed == listOf(5, 6))
    }

    @Test
    fun `only the phone's own group counts as shared`() {
        assertTrue(AwakeLocks.sharesPhoneGroup(0))
        assertFalse(AwakeLocks.sharesPhoneGroup(1))
        assertFalse(AwakeLocks.sharesPhoneGroup(null))
    }

    @Test
    fun `a wake lock is only safe on a group of its own`() {
        assertFalse(AwakeLocks.safeGroup(0))
        assertFalse(AwakeLocks.safeGroup(null))
        assertTrue(AwakeLocks.safeGroup(1))
    }
}
