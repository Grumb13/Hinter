package dev.grumb13.hinter

import android.app.ActivityOptions
import android.hardware.display.DisplayManager
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.grumb13.hinter.bubble.PanelHitchWatch
import dev.grumb13.hinter.lib.ActivityHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class SdkCompatibilityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val target = context.applicationInfo.targetSdkVersion

    @Test
    fun launchOptionsDefaultToRequestedDisplayButPreserveExplicitOptions() {
        val expected = ActivityOptions.makeBasic().setLaunchDisplayId(42).toBundle()
        val actual = ActivityHelper.launchOptions(42, null)
        @Suppress("DEPRECATION") // Discover the device's integer key without hardcoding a hidden name.
        val displayKey = expected.keySet().single { expected[it] == 42 }
        assertEquals(42, actual.getInt(displayKey, -1))
        assertSame(expected, ActivityHelper.launchOptions(0, expected))
    }

    @Test
    fun idleMainThreadIsNotClassifiedAsBusy() {
        val main = Looper.getMainLooper()
        instrumentation.waitForIdleSync()
        val samples = mutableListOf<String>()
        repeat(30) {
            SystemClock.sleep(25)
            if (main.queue.isIdle) {
                val frames = main.thread.stackTrace.map { "${it.className}.${it.methodName}" }
                if (main.queue.isIdle && frames.isNotEmpty()) samples.add(frames.first())
            }
        }
        Log.i("HinterProbe", "target=$target idle=${samples.groupingBy { it }.eachCount()}")
        assertTrue("Not enough idle samples", samples.size >= 10)
        // Evaluate the dominant idle frame; the queue can change while sampling.
        val top = samples.groupingBy { it }.eachCount().maxBy { it.value }.key
        assertEquals(PanelHitchWatch.Kind.UNCLEAR, PanelHitchWatch.classify(150, -1, listOf(top), 'S'))
    }

    @Test
    fun mainDisplayActivityReceivesFocusAfterLaunch() {
        val displays = context.getSystemService(DisplayManager::class.java)
        val started = SystemClock.elapsedRealtime()
        val focused = CountDownLatch(1)
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY)
        ActivityScenario.launch(MainActivity::class.java, options.toBundle()).use { scenario ->
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val decor = activity.window.decorView
                assertEquals(Display.DEFAULT_DISPLAY, decor.display.displayId)
                val initial = decor.hasWindowFocus()
                Log.i("HinterProbe", "target=$target sw=${activity.resources.configuration.smallestScreenWidthDp} displays=${displays.displays.map { it.displayId }} initial=$initial elapsed=${SystemClock.elapsedRealtime() - started}")
                if (initial) focused.countDown() else decor.viewTreeObserver.addOnWindowFocusChangeListener {
                    if (it) {
                        Log.i("HinterProbe", "target=$target focus elapsed=${SystemClock.elapsedRealtime() - started}")
                        focused.countDown()
                    }
                }
            }
            assertTrue("Activity lacked focus throughout the observation window", focused.await(2, TimeUnit.SECONDS))
            scenario.onActivity { assertTrue(it.window.decorView.hasWindowFocus()) }
        }
    }
}
