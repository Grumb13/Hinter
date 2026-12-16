package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Test

class MainScreenFocusTest {

    private val dump = """
        WINDOW MANAGER DISPLAY CONTENTS (dumpsys window displays)
          Display: mDisplayId=0
            init=1080x2404 390dpi
            mCurrentFocus=Window{4f1a u0 com.habby.souls/com.unity3d.player.UnityPlayerActivity}
            mFocusedApp=ActivityRecord{9b2c u0 com.habby.souls/com.unity3d.player.UnityPlayerActivity t8658}
          Display: mDisplayId=66
            mCurrentFocus=Window{77aa u0 com.other.app/.Main}
            mFocusedApp=null
    """.trimIndent()

    @Test
    fun mainScreenFocusIsTheGame() {
        assertEquals("window=com.habby.souls, app=com.habby.souls", MainScreenFocus.describe(dump, 0))
    }

    @Test
    fun otherDisplayAndNullApp() {
        assertEquals("window=com.other.app, app=none", MainScreenFocus.describe(dump, 66))
    }

    @Test
    fun systemWindowWithoutPackageIsKeptShort() {
        val d = "  Display: mDisplayId=0\n    mCurrentFocus=Window{1 u0 NotificationShade}\n    mFocusedApp=null"
        assertEquals("window=Window{1 u0 NotificationShade}, app=none", MainScreenFocus.describe(d, 0))
    }

    @Test
    fun missingDisplayIsNotFound() {
        assertEquals("not found", MainScreenFocus.describe("Error: nothing", 0))
    }
}
