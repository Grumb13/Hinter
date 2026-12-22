package dev.grumb13.hinter

import android.app.ActivityOptions
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.Display
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.Lifecycle
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class BottomNavigationLayoutTest {
    @Test
    fun floatingDockShowsAllLabelsAndStaysAboveSystemGestureArea() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                val dock = activity.supportFragmentManager.findFragmentByTag("glass_navigation") as? DialogFragment
                assertNotNull("glass navigation dialog is present", dock)
                assertTrue("glass navigation dialog is visible", dock!!.isVisible)
                val navigation = dock.requireDialog().findViewById<BottomNavigationView>(R.id.bottomNavigation)
                assertNotNull("dialog contains bottom navigation", navigation)
                navigation!!
                val navigationBounds = Rect()
                assertTrue(navigation.getGlobalVisibleRect(navigationBounds))
                val window = dock.requireDialog().window!!
                assertEquals(0f, window.attributes.dimAmount, 0f)
                assertEquals(0, window.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                assertTrue(
                    "outside touches can reach the activity",
                    window.attributes.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL != 0
                )
                assertTrue(
                    "the dock never takes window focus from the activity",
                    window.attributes.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0
                )

                val decor = activity.window.decorView
                val decorPosition = IntArray(2)
                decor.getLocationOnScreen(decorPosition)
                val bottomInset = ViewCompat.getRootWindowInsets(decor)
                    ?.getInsets(
                        WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.systemGestures()
                    )?.bottom ?: 0
                val safeBottom = decorPosition[1] + decor.height - bottomInset
                assertTrue("dock is above system gesture area", navigationBounds.bottom <= safeBottom)

                // Public API only: item views carry their menu item's id (what withId(R.id.nav_*)
                // relies on below), and label and icon are found among the item's visible
                // descendants, so a Material update that renames its internal views does not
                // break the test.
                val menu = navigation.menu
                assertEquals(3, menu.size())
                val tolerancePx = (8 * activity.resources.displayMetrics.density).toInt()

                repeat(menu.size()) { index ->
                    val menuItem = menu.getItem(index)
                    val item = navigation.findViewById<View>(menuItem.itemId)
                    assertNotNull("navigation item $index has a view", item)
                    val label = visibleDescendants<TextView>(item!!)
                        .firstOrNull { it.text.toString() == menuItem.title.toString() }
                    assertNotNull("navigation item $index shows its label '${menuItem.title}'", label)
                    val labelBounds = Rect()
                    assertTrue("navigation item $index label is visible", label!!.getGlobalVisibleRect(labelBounds))
                    assertEquals("navigation item $index label is not clipped", label.height, labelBounds.height())
                    assertTrue(labelBounds.top >= navigationBounds.top)
                    assertTrue(labelBounds.bottom <= navigationBounds.bottom)

                    val icon = visibleDescendants<ImageView>(item).firstOrNull()
                    assertNotNull("navigation item $index has a visible icon", icon)
                    val iconBounds = Rect()
                    assertTrue("navigation item $index icon is visible", icon!!.getGlobalVisibleRect(iconBounds))
                    assertEquals("navigation item $index icon is not clipped", icon.height, iconBounds.height())
                    assertTrue(
                        "navigation item $index icon is vertically aligned: center=${iconBounds.centerY()} bar=${navigationBounds.centerY()}",
                        abs(iconBounds.centerY() - navigationBounds.centerY()) <= tolerancePx
                    )
                }
            }
        }
    }

    @Test
    fun contentViewportEndsAboveFloatingDock() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                navigationInDock(activity).menu.performIdentifierAction(R.id.nav_appearance, 0)
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            // fullScroll() only moves one screenful, so scroll past the end: the
            // ScrollView clamps to its real maximum.
            scenario.onActivity { activity ->
                val scroll = appearanceScroll(activity)
                scroll.scrollTo(0, scroll.getChildAt(0).height)
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                val navigationPosition = IntArray(2)
                navigationInDock(activity).getLocationOnScreen(navigationPosition)
                val scroll = appearanceScroll(activity)
                // The tab's own content must come to rest above the dock at full scroll.
                val contentBounds = Rect()
                assertTrue(scroll.getChildAt(0).getGlobalVisibleRect(contentBounds))
                assertTrue(
                    "the last card must end above the floating dock: " +
                        "contentBottom=${contentBounds.bottom}, dockTop=${navigationPosition[1]}",
                    contentBounds.bottom <= navigationPosition[1]
                )
                // ...while the scroll view itself still reaches down behind the dock,
                // which is what makes the glass worth blurring.
                val scrollBounds = Rect()
                assertTrue(scroll.getGlobalVisibleRect(scrollBounds))
                assertTrue(
                    "the scroll view must continue behind the dock: " +
                        "scrollBottom=${scrollBounds.bottom}, dockTop=${navigationPosition[1]}",
                    scrollBounds.bottom > navigationPosition[1]
                )
            }
        }
    }

    private fun appearanceScroll(activity: MainActivity): ScrollView =
        activity.supportFragmentManager.findFragmentByTag("tab_appearance")!!
            .requireView().findViewById(R.id.appearanceScroll)

    @Test
    fun backPressLeavesActivityInsteadOfBeingConsumedByDock() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            // Android 12+ sends a root launcher activity to the background instead of
            // finishing it, so the assertion is that it left the foreground at all.
            // Event-driven (no sleep polling), with a timeout generous enough for slow emulators.
            val left = CountDownLatch(1)
            val callback = ActivityLifecycleCallback { activity, stage ->
                if (activity is MainActivity && stage in setOf(Stage.PAUSED, Stage.STOPPED, Stage.DESTROYED)) {
                    left.countDown()
                }
            }
            ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(callback)
            try {
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                assertTrue("Back must leave the activity", left.await(10, TimeUnit.SECONDS))
            } finally {
                ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(callback)
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            assertNotEquals("Back must leave the activity", Lifecycle.State.RESUMED, scenario.state)
        }
    }

    @Test
    fun dockKeepsWindowFocusOnTheActivityBetweenContentTaps() {
        // Instrumentation can inherit a focused bubble display that disappears on reconnect.
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY)
        ActivityScenario.launch(MainActivity::class.java, options.toBundle()).use { scenario ->
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals(Display.DEFAULT_DISPLAY, activity.window.decorView.display.displayId)
                val dockWindow = dockDialog(activity).requireDialog().window!!
                assertTrue(
                    "the dock window is not focusable",
                    dockWindow.attributes.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0
                )
                assertTrue("the activity keeps window focus", activity.window.decorView.hasWindowFocus())
            }
            onView(withId(R.id.nav_appearance)).inRoot(isDialog()).perform(click())
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            touchInsideContent(scenario)
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            onView(withId(R.id.nav_settings)).inRoot(isDialog()).perform(click())
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals(R.id.nav_settings, navigationInDock(activity).selectedItemId)
                assertTrue(activity.supportFragmentManager.findFragmentByTag("tab_settings")!!.isVisible)
            }
        }
    }

    /** A touch inside the activity's own window, in between two dock taps. */
    private fun touchInsideContent(scenario: ActivityScenario<MainActivity>) {
        scenario.onActivity { activity ->
            val decor = activity.window.decorView
            val x = decor.width / 2f
            val y = 30f * activity.resources.displayMetrics.density
            val now = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
            val up = MotionEvent.obtain(now, now + 40, MotionEvent.ACTION_UP, x, y, 0)
            decor.dispatchTouchEvent(down)
            decor.dispatchTouchEvent(up)
            down.recycle()
            up.recycle()
        }
    }

    @Test
    fun selectingDestinationUpdatesContentAndSurvivesActivityRecreation() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                navigationInDock(activity).findViewById<View>(R.id.nav_settings).performClick()
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals(R.id.nav_settings, navigationInDock(activity).selectedItemId)
                assertTrue(activity.supportFragmentManager.findFragmentByTag("tab_settings")!!.isVisible)
            }

            scenario.recreate()
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals(R.id.nav_settings, navigationInDock(activity).selectedItemId)
                assertTrue(activity.supportFragmentManager.findFragmentByTag("tab_settings")!!.isVisible)
            }
        }
    }

    @Test
    fun appearanceHeadingMatchesSettingsTitleTypographyAndAlignment() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            var appearanceLeft = 0
            var appearanceTop = 0
            var appearanceTextSize = 0f
            var appearanceIsBold = false

            scenario.onActivity { activity ->
                navigationInDock(activity).menu.performIdentifierAction(R.id.nav_appearance, 0)
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                val heading = headingIn(activity, "tab_appearance", activity.getString(R.string.look_title))
                val position = IntArray(2)
                heading.getLocationOnScreen(position)
                appearanceLeft = position[0]
                appearanceTop = position[1]
                appearanceTextSize = heading.textSize
                appearanceIsBold = heading.typeface.isBold
                navigationInDock(activity).menu.performIdentifierAction(R.id.nav_settings, 0)
            }

            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                val heading = headingIn(activity, "tab_settings", activity.getString(R.string.nav_settings))
                val position = IntArray(2)
                heading.getLocationOnScreen(position)
                val tolerancePx = (2 * activity.resources.displayMetrics.density).toInt()

                assertEquals("heading text size matches", heading.textSize, appearanceTextSize, 0f)
                assertEquals("heading weight matches", heading.typeface.isBold, appearanceIsBold)
                assertTrue("heading left edges align", abs(position[0] - appearanceLeft) <= tolerancePx)
                assertTrue("heading top edges align", abs(position[1] - appearanceTop) <= tolerancePx)
            }
        }
    }

    @Test
    fun repeatedNavigationTapsKeepSelectionAndVisibleDestinationInSync() {
        val destinations = listOf(
            R.id.nav_appearance to "tab_appearance",
            R.id.nav_settings to "tab_settings",
            R.id.nav_status to "tab_status"
        )
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            repeat(3) {
                destinations.forEach { (menuId, fragmentTag) ->
                    // The dock lives in its own, non-focusable window, so the click must
                    // be aimed at that dialog root rather than the activity's.
                    onView(withId(menuId)).inRoot(isDialog()).perform(click())
                    InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                    scenario.onActivity { activity ->
                        assertEquals(menuId, navigationInDock(activity).selectedItemId)
                        val visibleDestinations = listOf("tab_status", "tab_appearance", "tab_settings")
                            .filter { activity.supportFragmentManager.findFragmentByTag(it)?.isVisible == true }
                        assertEquals(listOf(fragmentTag), visibleDestinations)
                    }
                }
            }
        }
    }

    @Test
    fun rapidDestinationSelectionsLeaveOnlyTheLastDestinationVisible() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                val navigation = navigationInDock(activity)
                listOf(R.id.nav_appearance, R.id.nav_settings, R.id.nav_status, R.id.nav_appearance).forEach { id ->
                    navigation.findViewById<View>(id).performClick()
                    // Before the main loop applies this request the dock must still
                    // describe the visible fragment, even during a burst of taps.
                    val visible = activity.supportFragmentManager.primaryNavigationFragment
                    val tags = mapOf(R.id.nav_status to "tab_status", R.id.nav_settings to "tab_settings",
                        R.id.nav_appearance to "tab_appearance")
                    assertEquals(visible?.tag, tags[navigation.selectedItemId])
                }
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()

            scenario.onActivity { activity ->
                assertEquals(R.id.nav_appearance, navigationInDock(activity).selectedItemId)
                val visibleDestinations = listOf("tab_status", "tab_appearance", "tab_settings")
                    .filter { activity.supportFragmentManager.findFragmentByTag(it)?.isVisible == true }
                assertEquals(listOf("tab_appearance"), visibleDestinations)
            }
        }
    }

    @Test
    fun launchingDirectlyToSettingsKeepsDockAndBackAndForthSwitchingInSync() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_DESTINATION, R.id.nav_settings)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals(R.id.nav_settings, navigationInDock(activity).selectedItemId)
                assertTrue(activity.supportFragmentManager.findFragmentByTag("tab_settings")!!.isVisible)
            }
            listOf(
                R.id.nav_appearance to "tab_appearance",
                R.id.nav_settings to "tab_settings",
                R.id.nav_appearance to "tab_appearance",
                R.id.nav_status to "tab_status"
            ).forEach { (menuId, tag) ->
                onView(withId(menuId)).inRoot(isDialog()).perform(click())
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                scenario.onActivity { activity ->
                    assertEquals(menuId, navigationInDock(activity).selectedItemId)
                    val visible = listOf("tab_status", "tab_appearance", "tab_settings")
                        .filter { activity.supportFragmentManager.findFragmentByTag(it)?.isVisible == true }
                    assertEquals(listOf(tag), visible)
                }
            }
        }
    }

    private fun dockDialog(activity: MainActivity): DialogFragment {
        val dock = activity.supportFragmentManager.findFragmentByTag("glass_navigation") as DialogFragment
        assertTrue("glass navigation dialog is visible", dock.isVisible)
        return dock
    }

    private fun navigationInDock(activity: MainActivity): BottomNavigationView =
        dockDialog(activity).requireDialog().findViewById(R.id.bottomNavigation)

    /** [root] and its descendants of type [T] that are visible on screen, depth first. */
    private inline fun <reified T : View> visibleDescendants(root: View): List<T> {
        val out = ArrayList<T>()
        val stack = ArrayDeque<View>().apply { addLast(root) }
        while (stack.isNotEmpty()) {
            val v = stack.removeFirst()
            if (v.visibility != View.VISIBLE) continue
            if (v is T) out += v
            if (v is ViewGroup) for (i in 0 until v.childCount) stack.addLast(v.getChildAt(i))
        }
        return out
    }

    @Test
    fun appearanceResetButtonIsDrawnWhole() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                navigationInDock(activity).menu.performIdentifierAction(R.id.nav_appearance, 0)
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                val root = activity.supportFragmentManager.findFragmentByTag("tab_appearance")!!.requireView()
                val matches = ArrayList<View>()
                root.findViewsWithText(matches, activity.getString(R.string.look_reset), View.FIND_VIEWS_WITH_TEXT)
                val reset = matches.filterIsInstance<android.widget.Button>().single()
                val visible = android.graphics.Rect()
                assertTrue("Reset button is on screen", reset.getGlobalVisibleRect(visible))
                // getGlobalVisibleRect honours every parent's clip, padding included.
                assertEquals("Reset button height not clipped", reset.height, visible.height())
                assertEquals("Reset button width not clipped", reset.width, visible.width())
            }
        }
    }

    private fun headingIn(activity: MainActivity, fragmentTag: String, text: String): TextView {
        val root = activity.supportFragmentManager.findFragmentByTag(fragmentTag)!!.requireView()
        val matches = ArrayList<View>()
        root.findViewsWithText(matches, text, View.FIND_VIEWS_WITH_TEXT)
        return matches.filterIsInstance<TextView>().single()
    }
}
