package dev.grumb13.hinter.lib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VirtualDeviceDisplaysTest {
    // Shape of `cmd companiondevice list 0` on the Android 17 emulator (18/12-26), shortened.
    private fun line(id: Int, pkg: String, profile: String?, revoked: Boolean = false) =
        "Association{mId=$id, mUserId=0, mPackageName='$pkg', mDeviceMacAddress=02:00:00:48:4e:54, " +
            "mDisplayName='x', mDeviceProfile='${profile ?: "null"}', mSelfManaged=false, mRevoked=$revoked, mPending=false}"

    @Test
    fun `finds the shell's app streaming association`() {
        val out = "Max ID: 3\n" +
            line(2, "com.android.shell", null) + "\n" +
            line(3, "com.android.shell", VirtualDeviceDisplays.PROFILE)
        assertEquals(3, VirtualDeviceDisplays.parseAssociationId(out))
    }

    @Test
    fun `ignores other apps, other profiles and revoked associations`() {
        val out = "Max ID: 4\n" +
            line(1, "com.example.watch", VirtualDeviceDisplays.PROFILE) + "\n" +
            line(2, "com.android.shell", "android.app.role.COMPANION_DEVICE_WATCH") + "\n" +
            line(4, "com.android.shell", VirtualDeviceDisplays.PROFILE, revoked = true)
        assertNull(VirtualDeviceDisplays.parseAssociationId(out))
    }

    @Test
    fun `no associations at all`() {
        assertNull(VirtualDeviceDisplays.parseAssociationId("Max ID: 0\n"))
    }

    @Test
    fun `any plain display of ours in group 0 means shared, whatever comes first`() {
        val groups = mapOf(5 to 3, 6 to 0)
        val (shared, why) = VirtualDeviceDisplays.sharesPhoneGroup(listOf(5, 6), { groups[it] }, { "false" })
        assertEquals(true, shared)
        assertEquals("display 6 is in group 0", why)
    }

    @Test
    fun `own groups only means not shared`() {
        val (shared, _) = VirtualDeviceDisplays.sharesPhoneGroup(listOf(5, 6), { 3 }, { "true" })
        assertEquals(false, shared)
    }

    @Test
    fun `nothing readable falls back to the flag, and an odd answer says so`() {
        assertEquals(true, VirtualDeviceDisplays.sharesPhoneGroup(listOf(5), { null }, { "true\n" }).first)
        val (shared, why) = VirtualDeviceDisplays.sharesPhoneGroup(emptyList(), { null }, { "Error: no such namespace" })
        assertEquals(false, shared)
        assertEquals("no display to look at; separate_timeouts unreadable (Error: no such namespace)", why)
    }

    @Test
    fun `the device path tries again without trusted and own focus`() {
        val moon = 1 or 2 or 8 or 512 or 1024 or 2048 or 16384 or 4096
        assertEquals(listOf(17931, 1 or 2 or 8 or 512), VirtualDeviceDisplays.deviceFlagTries(moon))
        assertEquals(listOf(1 or 2), VirtualDeviceDisplays.deviceFlagTries(1 or 2))
    }

    @Test
    fun `device display drops own group and always unlocked, keeps the rest`() {
        // Combination 0 with anti-sleep: PUBLIC|PRESENTATION|8|512|1024|2048|16384|4096.
        val moon = 1 or 2 or 8 or 512 or 1024 or 2048 or 16384 or 4096
        assertEquals(1 or 2 or 8 or 512 or 1024 or 16384, VirtualDeviceDisplays.deviceFlags(moon))
        assertEquals(17931, VirtualDeviceDisplays.deviceFlags(moon))
    }
}
