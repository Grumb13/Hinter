package dev.grumb13.hinter.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RootServiceTopAppTest {

    @Test
    fun parsesTargetDisplayWithResumedAndTopResumed() {
        val dumpsys = """
            Display #0 (activities from top to bottom):
              mResumedActivity: ActivityRecord{111 u0 com.google.android.apps.nexuslauncher/.NexusLauncherActivity t1}
            Display #2 (activities from top to bottom):
              topResumedActivity=ActivityRecord{222 u0 com.google.android.deskclock/com.android.deskclock.DeskClock t42}
            Display #3 (activities from top to bottom):
              mResumedActivity: ActivityRecord{333 u10 dev.grumb13.hinter.debug/.MainActivity t99}
        """.trimIndent()

        assertEquals(
            "com.google.android.apps.nexuslauncher",
            RootService.parseTopAppOnDisplay(dumpsys, 0)
        )
        assertEquals(
            "com.google.android.deskclock",
            RootService.parseTopAppOnDisplay(dumpsys, 2)
        )
        assertEquals(
            "dev.grumb13.hinter.debug",
            RootService.parseTopAppOnDisplay(dumpsys, 3)
        )
        assertNull(RootService.parseTopAppOnDisplay(dumpsys, 9))
    }

    @Test
    fun handlesNullOrMissingResumedActivity() {
        assertNull(RootService.parseTopAppOnDisplay(null, 0))
        assertNull(RootService.parseTopAppOnDisplay("Display #2 (empty)\n  no resumed here", 2))
    }
}
