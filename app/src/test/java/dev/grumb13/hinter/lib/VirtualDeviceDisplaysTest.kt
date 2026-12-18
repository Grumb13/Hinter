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
    fun `device display drops own group and always unlocked, keeps the rest`() {
        // Combination 0 with anti-sleep: PUBLIC|PRESENTATION|8|512|1024|2048|16384|4096.
        val moon = 1 or 2 or 8 or 512 or 1024 or 2048 or 16384 or 4096
        assertEquals(1 or 2 or 8 or 512 or 1024 or 16384, VirtualDeviceDisplays.deviceFlags(moon))
        assertEquals(17931, VirtualDeviceDisplays.deviceFlags(moon))
    }
}
