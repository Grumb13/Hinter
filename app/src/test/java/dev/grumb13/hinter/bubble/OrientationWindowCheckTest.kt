package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrientationWindowCheckTest {

    @Test
    fun pixelNetflixHomeLandscapeTurnShowsPortraitLetterbox() {
        // Pixel: display turned to 2404x1080 landscape, Netflix home stays [960,0][1445,1080].
        val output = "VD_CUTOUT applied | RecentsExclusion none | " +
            "Netflix [ACTIVITY] [960,0][1445,1080] visible=true; " +
            "StatusBar [STATUS_BAR] [0,0][2404,60] visible=true; " +
            "NavigationBar [NAVIGATION_BAR] [0,1044][2404,1080] visible=true"
        val r = OrientationWindowCheck.evaluate(output, wantedLandscape = true, displayWidth = 2404, displayHeight = 1080)
        assertTrue(r is OrientationWindowCheck.Result.Letterboxed)
        val l = r as OrientationWindowCheck.Result.Letterboxed
        assertEquals(485, l.frame.width)
        assertEquals(1080, l.frame.height)
        assertFalse(l.matchingLandscape)
    }

    @Test
    fun inversePortraitTurnShowsLandscapeLetterbox() {
        // Portrait display 1080x2404; app stays landscape [0,910][1080,1494].
        val output = "GameActivity [ACTIVITY] [0,910][1080,1494] visible=true; " +
            "StatusBar [STATUS_BAR] [0,0][1080,60] visible=true"
        val r = OrientationWindowCheck.evaluate(output, wantedLandscape = false, displayWidth = 1080, displayHeight = 2404)
        assertTrue(r is OrientationWindowCheck.Result.Letterboxed)
        val l = r as OrientationWindowCheck.Result.Letterboxed
        assertEquals(1080, l.frame.width)
        assertEquals(584, l.frame.height)
        assertTrue(l.matchingLandscape)
    }

    @Test
    fun appWindowMatchingRequestedShapeIsConfirmed() {
        val output = "NotesActivity [ACTIVITY] [0,0][1080,2404] visible=true; " +
            "StatusBar [STATUS_BAR] [0,0][1080,60] visible=true"
        val r = OrientationWindowCheck.evaluate(output, wantedLandscape = false, displayWidth = 1080, displayHeight = 2404)
        assertTrue(r is OrientationWindowCheck.Result.Matches)
        assertEquals(1080, (r as OrientationWindowCheck.Result.Matches).frame.width)
    }

    @Test
    fun fullDisplayLandscapeMatchIsConfirmed() {
        val output = "PlayerActivity [ACTIVITY] [0,0][2404,1080] visible=true"
        val r = OrientationWindowCheck.evaluate(output, wantedLandscape = true, displayWidth = 2404, displayHeight = 1080)
        assertTrue(r is OrientationWindowCheck.Result.Matches)
    }

    @Test
    fun hiddenOrMissingAppWindowIsUnknown() {
        assertTrue(
            OrientationWindowCheck.evaluate("no windows found on display 7", true, 2404, 1080)
                is OrientationWindowCheck.Result.Unknown
        )
        assertTrue(
            OrientationWindowCheck.evaluate("Error: RuntimeException: dumpsys failed", true, 2404, 1080)
                is OrientationWindowCheck.Result.Unknown
        )
        val hidden = "Netflix [ACTIVITY] [960,0][1445,1080] visible=false; " +
            "StatusBar [STATUS_BAR] [0,0][2404,60] visible=true"
        assertTrue(OrientationWindowCheck.evaluate(hidden, true, 2404, 1080) is OrientationWindowCheck.Result.Unknown)
    }

    @Test
    fun smallOppositePopupDoesNotCountAsTheAppWindow() {
        // A portrait dialog inside a landscape display is not the main app window.
        val output = "Dialog [APPLICATION] [800,300][1100,900] visible=true; " +
            "MainActivity [ACTIVITY] [0,0][2404,1080] visible=true"
        val r = OrientationWindowCheck.evaluate(output, wantedLandscape = true, displayWidth = 2404, displayHeight = 1080)
        assertTrue(r is OrientationWindowCheck.Result.Matches)
        assertEquals("MainActivity", (r as OrientationWindowCheck.Result.Matches).frame.name)

        // If only the small popup is present it is not letterboxed as the main window.
        val onlyPopup = "Dialog [APPLICATION] [800,300][1100,900] visible=true"
        assertTrue(OrientationWindowCheck.evaluate(onlyPopup, true, 2404, 1080) is OrientationWindowCheck.Result.Unknown)
    }

    @Test
    fun windowOutsideDisplayBoundsIsNotLetterboxed() {
        // Portrait 485x1280 window with its top above the landscape display.
        val output = "Netflix [ACTIVITY] [960,-200][1445,1080] visible=true"
        assertTrue(OrientationWindowCheck.evaluate(output, true, 2404, 1080) is OrientationWindowCheck.Result.Unknown)
    }

    @Test
    fun parserSkipsMalformedEntriesAndKeepsGoodOnes() {
        val output = "bad entry; " +
            "Netflix [ACTIVITY] [960,0][1445,1080] visible=true; " +
            "Broken [ACTIVITY] [1,2][x,4] visible=true"
        val frames = OrientationWindowCheck.parse(output)
        assertEquals(1, frames.size)
        assertEquals("Netflix", frames[0].name)
        assertTrue(frames[0].visible)
    }

    @Test
    fun systemWindowsAreRecognizedByTypeAndName() {
        val frames = OrientationWindowCheck.parse(
            "SecondaryDisplayLauncher [ACTIVITY] [0,0][2404,1080] visible=true; " +
                "NavigationBar0 [NAVIGATION_BAR] [0,1044][2404,1080] visible=true; " +
                "ImageWallpaper [WALLPAPER] [0,0][2404,1080] visible=true; " +
                "com.example.app/com.example.app.HomeActivity [ACTIVITY] [960,0][1445,1080] visible=true"
        )
        assertEquals(4, frames.size)
        assertTrue(OrientationWindowCheck.isSystemWindow(frames[0]))
        assertTrue(OrientationWindowCheck.isSystemWindow(frames[1]))
        assertTrue(OrientationWindowCheck.isSystemWindow(frames[2]))
        assertFalse(OrientationWindowCheck.isSystemWindow(frames[3]))
        assertEquals(frames[3], OrientationWindowCheck.appWindow(frames))
    }

    @Test
    fun unityActivityNameNotMatchingPackageStillFoundAsLargestWindow() {
        val output = "com.unity3d.player.UnityPlayerActivity [ACTIVITY] [960,0][1445,1080] visible=true; " +
            "StatusBar [STATUS_BAR] [0,0][2404,60] visible=true"
        val r = OrientationWindowCheck.evaluate(output, true, 2404, 1080)
        assertEquals(
            "com.unity3d.player.UnityPlayerActivity",
            (r as OrientationWindowCheck.Result.Letterboxed).frame.name
        )
    }

    @Test
    fun invalidDisplaySizeIsNeverLetterboxed() {
        val frame = OrientationWindowCheck.WindowFrame("A", "ACTIVITY", 0, 0, 485, 1080, true)
        assertFalse(OrientationWindowCheck.isLetterboxed(frame, 0, 1080))
        assertFalse(OrientationWindowCheck.isLetterboxed(frame, 2404, 0))
        assertNull(OrientationWindowCheck.appWindow(emptyList()))
    }
}
