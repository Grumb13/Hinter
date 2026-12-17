package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskbarDiagTest {

    /** Trimmed from `dumpsys window displays` on the Android 17 emulator (17/12-2026). */
    private val hiddenSection = """
  Display: mDisplayId=11 (organized)
    init=1440x3120 560dpi mMinSizeOfResizeableTaskDp=220 cur=1440x3120 app=1440x3120 rng=1440x1440-3120x3120
  mImeInputTarget=Window{4f3d713 u0 dev.test.immgame/dev.test.immgame.MainActivity}
  mCurrentFocus=Window{4f3d713 u0 dev.test.immgame/dev.test.immgame.MainActivity}
  mFocusedApp=ActivityRecord{35737492 u0 dev.test.immgame/.MainActivity t683}
  DisplayPolicy
    mLastBehavior=SHOW_TRANSIENT_BARS_BY_SWIPE
    mBottomGestureHost=Window{ae66e38 u0 Taskbar}
    mFocusedWindow=Window{4f3d713 u0 dev.test.immgame/dev.test.immgame.MainActivity}
    mTopFullscreenOpaqueWindowState=Window{4f3d713 u0 dev.test.immgame/dev.test.immgame.MainActivity}
    mForceShowNavigationBarEnabled=false mAllowLockscreenWhenOn=false
        InsetsSource id=d9e80001 type=navigationBars frame=[0,3036][1440,3120] visible=false flags=SUPPRESS_SCRIM|ANIMATE_RESIZING sideHint=BOTTOM
        InsetsSource id=3 type=ime frame=[0,0][0,0] visible=false flags=INVALID sideHint=NONE
      ImeInsetsSourceProvider
        mImeShowing=false mLastDrawn=false
      InsetsSourceProvider
        mSource=InsetsSource id=d9e80001 type=navigationBars frame=[0,3036][1440,3120] visible=false flags=SUPPRESS_SCRIM|ANIMATE_RESIZING sideHint=BOTTOM
        mWin=Window{ae66e38 u0 Taskbar}
        mControlTarget=Window{4f3d713 u0 dev.test.immgame/dev.test.immgame.MainActivity}
      InsetsSourceProvider
        mSource=InsetsSource id=d9e80005 type=mandatorySystemGestures frame=[0,3036][1440,3120] visible=true flags= sideHint=BOTTOM
        mWin=Window{ae66e38 u0 Taskbar}
        mControlTarget=Window{3641f97 u0 StatusBar(displayId=11)}
  InsetsPolicy
    status: WINDOW_STATE_HIDDEN
    nav: WINDOW_STATE_HIDDEN
"""

    /** The same display with the bar forced on: the shape a stuck Taskbar would have. */
    private val shownSection = hiddenSection
        .replace("type=navigationBars frame=[0,3036][1440,3120] visible=false", "type=navigationBars frame=[0,3036][1440,3120] visible=true")
        .replace("nav: WINDOW_STATE_HIDDEN", "nav: WINDOW_STATE_SHOWING")
        .replace(
            "        mControlTarget=Window{4f3d713 u0 dev.test.immgame/dev.test.immgame.MainActivity}",
            "        mControlTarget=com.android.server.wm.InsetsPolicy\$ControlTarget@5e1f2a"
        )
        .replace("    mLastBehavior=SHOW_TRANSIENT_BARS_BY_SWIPE", "    mLastBehavior=SHOW_TRANSIENT_BARS_BY_SWIPE\n    mShowingPermanentInsetsTypes=navigationBars")
        .replace("mImeShowing=false", "mImeShowing=true")

    private val otherDisplay = """
  Display: mDisplayId=0 (organized)
  mCurrentFocus=Window{1 u0 com.example.home/com.example.home.Launcher}
        InsetsSource id=1 type=navigationBars frame=[0,0][0,0] visible=true flags= sideHint=BOTTOM
  InsetsPolicy
    nav: WINDOW_STATE_SHOWING
"""

    @Test
    fun section_picksOnlyTheAskedDisplay() {
        val dump = "WINDOW MANAGER DISPLAY CONTENTS (dumpsys window displays)\n$otherDisplay$hiddenSection"
        val section = TaskbarDiag.section(dump, 11)!!
        assertTrue(section.contains("dev.test.immgame"))
        assertFalse(section.contains("com.example.home"))
        assertNull(TaskbarDiag.section(dump, 5))
        // "mDisplayId=1" must not match display 11, nor 11 match 1.
        assertNull(TaskbarDiag.section(hiddenSection, 1))
    }

    @Test
    fun parse_hiddenBarControlledByTheGame() {
        val s = TaskbarDiag.parse(hiddenSection)
        assertEquals(false, s.shown)
        assertEquals(false, s.sourceVisible)
        assertEquals("HIDDEN", s.navState)
        assertEquals("dev.test.immgame/.MainActivity", s.control)
        assertEquals("dev.test.immgame/.MainActivity", s.focus)
        assertEquals("dev.test.immgame/.MainActivity", s.topFullscreen)
        assertEquals("SHOW_TRANSIENT_BARS_BY_SWIPE", s.behavior)
        assertEquals(false, s.keyboard)
        assertEquals(emptyList<String>(), s.forced)
    }

    @Test
    fun parse_shownBarNamesWhoForcesIt() {
        val s = TaskbarDiag.parse(shownSection)
        assertEquals(true, s.shown)
        assertEquals("SHOWING", s.navState)
        assertEquals("InsetsPolicy\$ControlTarget", s.control)
        assertEquals(true, s.keyboard)
        assertEquals(listOf("mShowingPermanentInsetsTypes=navigationBars"), s.forced)
        assertEquals(
            "nav SHOWING (source visible=true), controlled by InsetsPolicy\$ControlTarget, " +
                "focus dev.test.immgame/.MainActivity, top full-screen dev.test.immgame/.MainActivity, " +
                "behavior SHOW_TRANSIENT_BARS_BY_SWIPE, keyboard shown, forced: mShowingPermanentInsetsTypes=navigationBars",
            TaskbarDiag.describe(s)
        )
    }

    @Test
    fun parse_missingFieldsSayUnknown() {
        val s = TaskbarDiag.parse("  Display: mDisplayId=4\n")
        assertNull(s.shown)
        assertEquals(
            "nav ? (source visible=?), controlled by ?, focus ?, top full-screen ?, behavior ?, keyboard ?, forced: none",
            TaskbarDiag.describe(s)
        )
    }

    @Test
    fun isTransient_onlyForAShownBarUnderTheTransientTarget() {
        fun st(visible: Boolean?, control: String?) =
            TaskbarDiag.State(visible, null, control, null, null, null, null, emptyList())
        // Marco's phone 17/12 20:10:01 and the emulator after power off+on.
        assertTrue(TaskbarDiag.isTransient(st(true, "ShowingTransientControlTarget")))
        assertFalse(TaskbarDiag.isTransient(st(false, "ShowingTransientControlTarget")))
        assertFalse(TaskbarDiag.isTransient(st(true, "com.habby.souls/com.unity3d.player.UnityPlayerActivity")))
        assertFalse(TaskbarDiag.isTransient(st(null, null)))
    }

    @Test
    fun shortName_handlesWindowsAndTargets() {
        assertEquals("Taskbar", TaskbarDiag.shortName("Window{ae66e38 u0 Taskbar}"))
        assertEquals("com.habby.souls/com.unity3d.player.UnityPlayerActivity",
            TaskbarDiag.shortName("Window{1 u0 com.habby.souls/com.unity3d.player.UnityPlayerActivity}"))
        assertEquals("none", TaskbarDiag.shortName("null"))
        assertEquals("RemoteInsetsControlTarget",
            TaskbarDiag.shortName("RemoteInsetsControlTarget{14b7ac8 displayId=11 requestedVisibleTypes=503 animatingTypes=0}"))
    }

    @Test
    fun tasks_listsRootTasksOfTheDisplayWithTheirMode() {
        val activities = """
ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)
Display #11 (activities from top to bottom):
  * Task{ee62a3d #683 type=standard A=10241:dev.test.immgame U=0 visible=true visibleRequested=true mode=fullscreen translucent=false sz=1}
    mLastPausedActivity: ActivityRecord{1 u0 dev.test.immgame/.MainActivity t683}
    * Task{aaa #690 type=standard A=10241:dev.test.inner U=0 visible=true visibleRequested=true mode=multi-window translucent=false sz=1}
  * Task{bbb #10169 type=home U=0 visible=false visibleRequested=false mode=fullscreen translucent=true sz=1}
Display #0 (activities from top to bottom):
  * Task{ccc #12 type=standard A=10156:com.google.android.deskclock U=0 visible=false visibleRequested=false mode=freeform translucent=true sz=1}
"""
        assertEquals(
            listOf(
                "#683 dev.test.immgame (standard, fullscreen, visible=true)",
                "#10169 ? (home, fullscreen, visible=false)"
            ),
            TaskbarDiag.tasks(activities, 11)
        )
        assertEquals(emptyList<String>(), TaskbarDiag.tasks(activities, 7))
    }
}
