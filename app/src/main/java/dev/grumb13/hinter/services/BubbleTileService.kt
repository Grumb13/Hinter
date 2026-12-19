package dev.grumb13.hinter.services

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.ContextThemeWrapper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.grumb13.hinter.MainActivity
import dev.grumb13.hinter.Prefs
import dev.grumb13.hinter.R
import dev.grumb13.hinter.lib.Logging

/**
 * Quick Settings tile that starts and stops the whole app (the same as the
 * main screen's switch). Stopping closes every app in the bubble, so it asks
 * first when apps are running.
 *
 * Starting the foreground service from here is allowed: SystemUI puts the app
 * on the temporary allow list for a tile tap (TileLifecycleManager,
 * REASON_TILE_ONCLICK). If Android still refuses, the main screen opens and
 * starts the bubble from the foreground instead.
 */
class BubbleTileService : TileService() {

    private val main = Handler(Looper.getMainLooper())

    override fun onStartListening() {
        super.onStartListening()
        render()
    }

    override fun onStopListening() {
        main.removeCallbacksAndMessages(null)
        super.onStopListening()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { toggle() } else toggle()
    }

    private fun toggle() {
        if (BubbleSwitch.isStopping) {
            render(R.string.tile_stopping)
            return
        }
        if (BubbleSwitch.isRunning) askAndStop() else startBubble()
    }

    private fun startBubble() {
        if (!BubbleSwitch.isReady()) {
            // Shizuku is not running or not allowed: the main screen shows what is missing.
            openApp(autostart = false)
            return
        }
        try {
            BubbleSwitch.start(this)
        } catch (e: Exception) {
            Logging(applicationContext).i("Starting from the tile was refused (${e.javaClass.simpleName}: ${e.message}) - opening the app", "Tile")
            Prefs(applicationContext).bubbleEnabled = true
            openApp(autostart = true)
            return
        }
        render(R.string.tile_starting)
        main.postDelayed({ render() }, 1500)
    }

    private fun askAndStop() {
        val n = BubbleSwitch.appCount
        if (n == 0) {
            stopBubble()
            return
        }
        val dialog = MaterialAlertDialogBuilder(ContextThemeWrapper(this, R.style.Theme_Hinter))
            .setTitle(R.string.main_close_all_title)
            .setMessage(resources.getQuantityString(R.plurals.main_close_all_message, n, n))
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_turn_off) { _, _ -> stopBubble() }
            .create()
        try {
            showDialog(dialog)
        } catch (e: Exception) {
            Logging(applicationContext).i("The tile could not ask before turning off (${e.javaClass.simpleName}) - opening the app", "Tile")
            openApp(autostart = false)
        }
    }

    private fun stopBubble() {
        render(R.string.tile_stopping)
        val app = applicationContext
        BubbleSwitch.stop(app) { BubbleTileService.requestUpdate(app) }
    }

    private fun openApp(autostart: Boolean) {
        // Autostart goes through the non-exported alias: MainActivity honours the
        // extra only when it arrives that way.
        val intent = (if (autostart) Intent().setClassName(this, MainActivity.AUTOSTART_ALIAS)
            else Intent(this, MainActivity::class.java)).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        )
        if (autostart) intent.putExtra(MainActivity.EXTRA_AUTOSTART, true)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startActivityAndCollapse(
                    PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                )
            } else {
                // Below Android 14 the PendingIntent overload does not exist.
                @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
                startActivityAndCollapse(intent)
            }
        } catch (e: Exception) {
            Logging(applicationContext).i("Opening the app from the tile failed: ${e.javaClass.simpleName}: ${e.message}", "Tile")
        }
    }

    /** Shows on/off and the number of apps; [busy] overrides the subtitle while starting or stopping. */
    private fun render(busy: Int? = null) {
        val tile = qsTile ?: return
        val stopping = BubbleSwitch.isStopping
        val running = BubbleSwitch.isRunning && !stopping
        tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        val n = BubbleSwitch.appCount
        tile.subtitle = when {
            busy != null -> getString(busy)
            stopping -> getString(R.string.tile_stopping)
            !running -> getString(R.string.tile_off)
            n > 0 -> resources.getQuantityString(R.plurals.tile_running, n, n)
            else -> getString(R.string.tile_on)
        }
        tile.updateTile()
    }

    companion object {
        /** Asks Android to refresh the tile (no-op when the tile is not added). */
        fun requestUpdate(ctx: Context) {
            try {
                requestListeningState(ctx, ComponentName(ctx, BubbleTileService::class.java))
            } catch (_: Exception) {
            }
        }
    }
}
