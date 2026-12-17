package dev.grumb13.hinter

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import dev.grumb13.hinter.lib.CrashLog
import dev.grumb13.hinter.services.BubbleSwitch
import org.lsposed.hiddenapibypass.HiddenApiBypass

/** Stable shell for the Status, Appearance, and Settings destinations. */
class MainActivity : AppCompatActivity() {
    private val main = Handler(Looper.getMainLooper())
    private var selectedDestination = MainDestination.STATUS
    private var displayedDestination: MainDestination? = null
    private var autostartFinish: Runnable? = null
    private var pendingDestination: MainDestination? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        HiddenApiBypass.addHiddenApiExemptions("")
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        // The dock clearance is NOT applied here. Each tab's own ScrollView carries it
        // (see TabInsets), so the content scrolls visibly behind the glass dock and the
        // last card still comes to rest above it.
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, 0)
            insets
        }

        val requestedDestination = intent?.getIntExtra(EXTRA_DESTINATION, 0)
            ?.takeIf { it != 0 }
            ?.let(MainDestination::fromMenuId)
        selectedDestination = when {
            savedInstanceState != null -> MainDestination.restore(
                savedInstanceState.getInt(STATE_SELECTED_DESTINATION)
            )
            requestedDestination != null -> requestedDestination
            else -> MainDestination.STATUS
        }
        if (requestedDestination != null) {
            intent = Intent(intent).apply { removeExtra(EXTRA_DESTINATION) }
        }
        showDestination(selectedDestination)
        installNavigationDock()
    }

    private fun installNavigationDock() {
        val dock = supportFragmentManager.findFragmentByTag(NAVIGATION_DOCK_TAG)
            as? GlassNavigationDialogFragment
            ?: GlassNavigationDialogFragment.newInstance(selectedDestination.menuId).also {
                it.show(supportFragmentManager, NAVIGATION_DOCK_TAG)
            }
        dock.setOnDestinationSelectedListener { menuId ->
            val destination = MainDestination.fromMenuId(menuId)
                ?: return@setOnDestinationSelectedListener false
            if (supportFragmentManager.isStateSaved) {
                // The state is saved: remember the tap and apply it in onResumeFragments.
                // The dock still marks the item as selected.
                pendingDestination = destination
                return@setOnDestinationSelectedListener true
            }
            selectedDestination = destination
            showDestination(destination)
            true
        }
        dock.setSelectedMenuItem(selectedDestination.menuId)
    }

    override fun onResume() {
        super.onResume()
        val launch = intent
        if (launch != null && launch.hasExtra(EXTRA_AUTOSTART)) {
            // Clear the flag, or it is still set on the next onResume (e.g. after a
            // rotation) and the app finishes itself again.
            intent = Intent(launch).apply { removeExtra(EXTRA_AUTOSTART) }
            // Only the tile, through the non-exported alias, may autostart. MainActivity
            // itself is exported (launcher), so any app could send it this extra.
            if (launch.component?.className != AUTOSTART_ALIAS) return
            if (BubbleSwitch.isReady() && Prefs(applicationContext).bubbleEnabled) {
                try {
                    BubbleSwitch.start(this)
                } catch (_: Exception) {
                }
            }
            autostartFinish?.let { main.removeCallbacks(it) }
            val finish = Runnable { finishAffinity() }
            autostartFinish = finish
            main.postDelayed(finish, 800)
        }
    }

    override fun onPause() {
        autostartFinish?.let { main.removeCallbacks(it) }
        autostartFinish = null
        super.onPause()
    }

    override fun onResumeFragments() {
        super.onResumeFragments()
        // A dock tap that arrived while the state was saved is applied here.
        pendingDestination?.let {
            pendingDestination = null
            selectedDestination = it
            showDestination(it)
            (supportFragmentManager.findFragmentByTag(NAVIGATION_DOCK_TAG) as? GlassNavigationDialogFragment)
                ?.setSelectedMenuItem(it.menuId)
        }
    }

    override fun onDestroy() {
        autostartFinish?.let { main.removeCallbacks(it) }
        autostartFinish = null
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        this.intent = intent
        val requested = intent.getIntExtra(EXTRA_DESTINATION, 0)
            .takeIf { it != 0 }
            ?.let(MainDestination::fromMenuId)
        if (requested != null) {
            this.intent = Intent(intent).apply { removeExtra(EXTRA_DESTINATION) }
            if (supportFragmentManager.isStateSaved) {
                pendingDestination = requested
            } else {
                selectedDestination = requested
                showDestination(requested)
            }
            (supportFragmentManager.findFragmentByTag(NAVIGATION_DOCK_TAG) as? GlassNavigationDialogFragment)
                ?.setSelectedMenuItem(requested.menuId)
        }
    }

    /**
     * Hardware keyboards (tablets): Ctrl+1/2/3 open Status, Appearance and Settings.
     * The glass dock is a non-focusable window, so Tab and the arrow keys cannot reach it.
     */
    override fun onKeyShortcut(keyCode: Int, event: KeyEvent): Boolean {
        val destination = when (keyCode) {
            KeyEvent.KEYCODE_1 -> MainDestination.STATUS
            KeyEvent.KEYCODE_2 -> MainDestination.APPEARANCE
            KeyEvent.KEYCODE_3 -> MainDestination.SETTINGS
            else -> null
        } ?: return super.onKeyShortcut(keyCode, event)
        if (supportFragmentManager.isStateSaved) {
            pendingDestination = destination
        } else {
            selectedDestination = destination
            showDestination(destination)
        }
        (supportFragmentManager.findFragmentByTag(NAVIGATION_DOCK_TAG) as? GlassNavigationDialogFragment)
            ?.setSelectedMenuItem(destination.menuId)
        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_SELECTED_DESTINATION, selectedDestination.menuId)
        super.onSaveInstanceState(outState)
    }

    private fun showDestination(destination: MainDestination) {
        val existing = supportFragmentManager.findFragmentByTag(destination.fragmentTag)
        if (displayedDestination == destination && existing != null && existing.isAdded && !existing.isHidden) {
            return
        }
        val fragment = existing
            ?: when (destination) {
                MainDestination.STATUS -> StatusFragment()
                MainDestination.APPEARANCE -> AppearanceFragment()
                MainDestination.SETTINGS -> SettingsFragment()
            }
        val transaction = supportFragmentManager.beginTransaction()
        supportFragmentManager.fragments.forEach { current ->
            if (current != fragment && current !is GlassNavigationDialogFragment) {
                transaction.hide(current)
                // A hidden tab must not keep running its onResume work (StatusFragment
                // polls the host); STARTED is the lifecycle a hidden fragment should hold.
                transaction.setMaxLifecycle(current, Lifecycle.State.STARTED)
            }
        }
        if (fragment.isAdded) transaction.show(fragment)
        else transaction.add(R.id.fragmentContainer, fragment, destination.fragmentTag)
        transaction.setPrimaryNavigationFragment(fragment)
        transaction.setMaxLifecycle(fragment, Lifecycle.State.RESUMED)
        transaction.runOnCommit {
            when (fragment) {
                is StatusFragment -> fragment.refreshFromHost()
                is AppearanceFragment -> fragment.refreshFromHost()
                is SettingsFragment -> fragment.refreshFromHost()
            }
        }
        transaction.commitNow()
        displayedDestination = destination
    }

    companion object {
        private const val STATE_SELECTED_DESTINATION = "selected_destination"
        private const val NAVIGATION_DOCK_TAG = "glass_navigation"
        /** The manifest's non-exported activity-alias the tile autostarts through. */
        const val AUTOSTART_ALIAS = "dev.grumb13.hinter.AutostartAlias"
        const val EXTRA_AUTOSTART = "dev.grumb13.hinter.extra.autostart"
        const val EXTRA_DESTINATION = "dev.grumb13.hinter.extra.destination"
    }
}
