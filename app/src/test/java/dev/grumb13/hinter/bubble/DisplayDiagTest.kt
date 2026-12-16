package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DisplayDiagTest {

    private val windows = """
        WINDOW MANAGER DISPLAY CONTENTS (dumpsys window displays)
          Display: mDisplayId=0
            init=1080x2404 390dpi mMinSizeOfResizeableTaskDp=220
            mHasSetIgnoreOrientationRequest=false ignoreOrientationRequest=false
            mSleeping=false mAllSleepTokens=[]
          Display: mDisplayId=24
            init=1080x2404 390dpi mMinSizeOfResizeableTaskDp=220
            mSleeping=true mAllSleepTokens=[{"Display-off", acquire at +1m2s3ms}]
          Display: mDisplayId=25
            mSleeping=true mAllSleepTokens=[{"Display-off", acquire at +5s}, {"keyguard", acquire at +6s}]
    """.trimIndent()

    @Test
    fun sleepTokensPerDisplay() {
        assertEquals("sleeping=false, no sleep tokens", DisplayDiag.sleep(windows, 0))
        assertEquals("sleeping=true, tokens=[Display-off]", DisplayDiag.sleep(windows, 24))
        assertEquals("sleeping=true, tokens=[Display-off, keyguard]", DisplayDiag.sleep(windows, 25))
        assertEquals("display 7 not found", DisplayDiag.sleep(windows, 7))
    }

    private val display = """
        DISPLAY MANAGER (dumpsys display)
        Display Devices: size=3
          DisplayDeviceInfo{"Built-in Screen": uniqueId="local:1", 1080 x 2404, state ON, committedState ON}
            mAdapter=LocalDisplayAdapter
          DisplayDeviceInfo{"com.habby.souls": uniqueId="virtual:com.android.shell,2000,com.habby.souls,7", 1080 x 2404, state OFF, committedState OFF}
            mAdapter=VirtualDisplayAdapter
            mFlags=19976
            mDisplayState=OFF
            mStopped=false
          DisplayDeviceInfo{"com.other.app": uniqueId="virtual:com.android.shell,2000,com.other.app,6", 1080 x 2404, state OFF, committedState OFF}
            mDisplayState=OFF
            mStopped=false

        Logical Displays: size=3
        Display 0:
          mDisplayId=0
          mPrimaryDisplayDevice=Built-in Screen(local:1)
          mIsEnabled=true
          mBaseDisplayInfo=DisplayInfo{"Built-in Screen", displayId 0, state ON, committedState ON}
          mDisplayGroupId=0
          mDisplayGroupName=
        Display 24:
          mDisplayId=24
          mPrimaryDisplayDevice=com.habby.souls(virtual:com.android.shell,2000,com.habby.souls,7)
          mIsEnabled=true
          mBaseDisplayInfo=DisplayInfo{"com.habby.souls", displayId 24, state OFF, committedState OFF}
          mDisplayGroupId=3
          mDisplayGroupName=null
          DisplayInfoProxy (mInfo):
            DisplayInfo{"com.habby.souls", displayId 24, state OFF}
        Display 19:
          mDisplayId=19
          mPrimaryDisplayDevice=com.other.app(virtual:com.android.shell,2000,com.other.app,6)
          mIsEnabled=true
          mBaseDisplayInfo=DisplayInfo{"com.other.app", displayId 19, state OFF}
          mDisplayGroupId=3


        Display Groups: size=2
        Group 0:
          Display 0 com.android.server.display.LocalDisplayAdapter${'$'}LocalDisplayDevice@1
          Group Name: 
          Flags: 0
        Group 3:
          Display 19 com.android.server.display.VirtualDisplayAdapter${'$'}VirtualDisplayDevice@2
          Display 24 com.android.server.display.VirtualDisplayAdapter${'$'}VirtualDisplayDevice@3
          Group Name: 
          Flags: 0

        DeviceStateToLayoutMap:
          Display 0 enabled
    """.trimIndent()

    @Test
    fun displayGroupStateAndDevice() {
        val d = DisplayDiag.display(display, 24)!!
        assertEquals(3, d.groupId)
        assertEquals(listOf(19, 24), d.groupDisplays)
        assertEquals(
            "group 3 (shared with [19]), enabled=true, state OFF; device: state OFF, mDisplayState=OFF, mStopped=false",
            d.text(24)
        )
    }

    @Test
    fun mainDisplayIsAloneInItsGroup() {
        assertEquals(
            "group 0 (alone), enabled=true, state ON; device: state ON",
            DisplayDiag.display(display, 0)!!.text(0)
        )
    }

    @Test
    fun unknownDisplayIsNull() {
        assertNull(DisplayDiag.display(display, 99))
        assertNull(DisplayDiag.display("nothing here", 24))
    }

    private val power = """
        POWER MANAGER (dumpsys power)

        Power Manager State:
          mDirty=0x0
          mWakefulness=Awake
          mWakefulnessChanging=false
        Display Group User Activity:
          displayGroupId=0
          userActivitySummary=0x1
          lastUserActivityTime=-2s100ms
          lastUserActivityTimeNoChangeLights=(unknown)
          mWakeLockSummary=0x1
          displayGroupId=3
          userActivitySummary=0x0
          lastUserActivityTime=-4m10s
          lastUserActivityTimeNoChangeLights=(unknown)
          mWakeLockSummary=0x0

        Wireless Charger Detector State:
    """.trimIndent()

    @Test
    fun powerGroupUserActivity() {
        assertEquals(
            "device Awake; group 3: userActivitySummary=0x0, lastUserActivityTime=-4m10s, mWakeLockSummary=0x0",
            DisplayDiag.power(power, 3)
        )
        assertEquals("device Awake; group 9 not in dumpsys power", DisplayDiag.power(power, 9))
        assertEquals("device Awake", DisplayDiag.power(power, null))
    }

    private val activities = """
        ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)
        Display #24 (activities from top to bottom):
          * Task{aa11 #9164 type=standard A=10234:com.habby.souls U=0 visible=false visibleRequested=false mode=fullscreen translucent=false sz=1}
        Display #25 (activities from top to bottom):
          * Task{bb22 #9170 type=home I=com.google.android.apps.nexuslauncher/com.android.launcher3.secondarydisplay.SecondaryDisplayLauncher U=0 visible=true visibleRequested=true mode=fullscreen translucent=false sz=1}
            mResumedActivity: ActivityRecord{1 u0 com.google.android.apps.nexuslauncher/com.android.launcher3.secondarydisplay.SecondaryDisplayLauncher t9170}
        Display #0 (activities from top to bottom):
          ResumedActivity: ActivityRecord{2 u0 com.google.android.apps.nbu.files/.Main t9166}
    """.trimIndent()

    @Test
    fun resumedPerDisplay() {
        assertNull(DisplayDiag.resumed(activities, 24))
        assertEquals("com.google.android.apps.nexuslauncher", DisplayDiag.resumed(activities, 25))
        assertEquals(
            listOf("#9164 com.habby.souls (standard, visible=false)"),
            MainScreenOrder.rootTasks(activities, 24)
        )
    }

    @Test
    fun stateNames() {
        assertEquals("OFF", DisplayDiag.stateName(1))
        assertEquals("ON", DisplayDiag.stateName(2))
        assertEquals("state 42", DisplayDiag.stateName(42))
    }
}
