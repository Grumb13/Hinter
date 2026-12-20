package dev.grumb13.hinter.services

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.widget.Toast
import androidx.core.content.ContextCompat
import dev.grumb13.hinter.MainActivity
import dev.grumb13.hinter.Prefs
import dev.grumb13.hinter.R
import dev.grumb13.hinter.bubble.BubbleController
import dev.grumb13.hinter.lib.CrashLog
import dev.grumb13.hinter.lib.DeviceCheck
import dev.grumb13.hinter.lib.Logging
import dev.grumb13.hinter.lib.MediaCore
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors


/**
 * Foreground service that owns the bubble. It binds the Shizuku root process
 * (where the virtual displays live) and hands every bubble decision to
 * [BubbleController].
 */
class ExtendService : Service(), BubbleController.Host {
    val prefs by lazy { Prefs(applicationContext) }
    val logging by lazy { Logging(applicationContext) }

    private val overlayContext: Context by lazy {
        val displayManager = getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
        val primaryDisplay = displayManager.getDisplay(android.view.Display.DEFAULT_DISPLAY)
        val displayContext = createDisplayContext(primaryDisplay!!)
        val windowContext = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            displayContext.createWindowContext(android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        } else {
            displayContext
        }
        ContextThemeWrapper(windowContext, R.style.Theme_Hinter)
    }

    private val controllerLazy = lazy { BubbleController(overlayContext, this) }
    val controller: BubbleController by controllerLazy

    /** Running session count without forcing lazy [controller] instantiation. */
    val sessionCountOrZero: Int
        get() = if (controllerLazy.isInitialized()) controller.sessionCount else 0

    private val main = Handler(Looper.getMainLooper())
    private val serviceIo = Executors.newSingleThreadExecutor()

    init {
        MediaCore.mInstance = object : MediaCore() {
            override fun virtualDisplayReady(packageName: String, displayID: Int) {
                val r = try {
                    svc?.launchAppOnDisplay(packageName, displayID)
                } catch (e: Exception) {
                    "Error: ${e.javaClass.simpleName}: ${e.message}"
                }
                logging.i("launch $packageName on display $displayID: $r", "Session")
                // launchAppOnDisplay returns "Launched on display N" on success
                // and a stack trace (not "Error: ...") on failure.
                if (r == null || !r.startsWith("Launched")) {
                    val summary = shortError(r)
                    main.post {
                        Toast.makeText(
                            applicationContext,
                            getString(R.string.service_launch_failed, packageName, summary),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }

            override fun appTaskToClear(packageName: String) {
                val r = try {
                    svc?.exitTasks(packageName)
                } catch (e: Exception) {
                    "Error: ${e.javaClass.simpleName}: ${e.message}"
                }
                logging.i("exitTasks $packageName: $r", "Session")
            }
        }
    }

    val svcArgs by lazy {
        val isDebugBuild = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        Shizuku.UserServiceArgs(ComponentName(packageName, RootService::class.java.name))
            .processNameSuffix("rootsvc")
            .debuggable(isDebugBuild)
            .daemon(true)
            // daemon(true) means Shizuku deliberately keeps this process alive and reuses it
            // across binds instead of respawning it every time - including across app updates.
            // Tagging with the installed versionCode tells Shizuku to kill and respawn the
            // daemon whenever that code has actually changed, so a new client never talks to
            // an old server stub.
            .version(appVersionCode())
    }

    private fun appVersionCode(): Int {
        return try {
            packageManager.getPackageInfo(packageName, 0).longVersionCode.toInt()
        } catch (e: Exception) {
            1
        }
    }

    private fun appVersionLabel(): String {
        return try {
            val info = packageManager.getPackageInfo(packageName, 0)
            "${info.versionName ?: "?"} (${info.longVersionCode})"
        } catch (_: Exception) {
            "unknown"
        }
    }

    /**
     * Set in onDestroy. Shizuku keeps client connections in a static,
     * per-process list and calls EVERY one of them on each connect - a stopped
     * instance must not react (its controller would show a stale second
     * bubble, and its disconnect would null [svc] for the live instance).
     */
    @Volatile
    private var destroyed = false

    @Volatile
    private var initialSyncDone = false

    @Volatile
    private var binding = false

    // 1.7.0: a bind that never answers (S25 Ultra log 18/12: off and straight
    // back on, no answer for 46 s until a force stop) is asked again, twice.
    private var bindTries = 0
    private val bindWatch = Runnable { onBindSilent() }

    // 1.7.0: after the helper process went away, or after the tries above, bind
    // again by itself a few times (main thread only; reset on every connect).
    private val rebind = RebindBudget()
    private val rebindNow = Runnable { rebindIfNeeded() }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        main.post {
            if (!destroyed && svc == null && prefs.bubbleEnabled) {
                logging.i("Shizuku binder received; rebinding RootService.", "ExtendService")
                bindPrivilegedService()
            }
        }
    }

    private val svcConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            binding = false
            main.removeCallbacks(bindWatch)
            bindTries = 0
            main.post { rebind.reset(); main.removeCallbacks(rebindNow) }
            if (destroyed) {
                logging.i("Ignored a RootService connect for a stopped service instance.", "ExtendService")
                return
            }
            logging.i("Connected to RootService.", "ExtendService")
            svc = IRootService.Stub.asInterface(binder)
            try {
                serviceIo.execute {
                    if (destroyed) return@execute
                    registerWithWatchdog()
                    releaseOrphanedDisplays()
                    grantOwnPerms()
                    main.post {
                        if (destroyed) return@post
                        initialSyncDone = true
                        controller.start()
                        updateNotification(controller.sessionCount)
                    }
                    // 1.7.0: only a log line, so it no longer holds up the bubble's start.
                    if (!destroyed) logDevice()
                }
            } catch (_: Exception) {
                main.post {
                    if (destroyed) return@post
                    initialSyncDone = true
                    controller.start()
                    updateNotification(controller.sessionCount)
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            binding = false
            if (destroyed) return
            logging.i("Disconnected from RootService.", "ExtendService")
            svc = null
            onRootProcessLost()
        }

        override fun onBindingDied(name: ComponentName?) {
            binding = false
            if (destroyed) {
                super.onBindingDied(name)
                return
            }
            logging.i("RootService died.", "ExtendService")
            svc = null
            onRootProcessLost()
            super.onBindingDied(name)
        }
    }

    /**
     * Every virtual display lives in the Shizuku root process and dies with
     * it. Drop the now-stale display ids (otherwise a reopen would re-point a
     * display that no longer exists) and empty the bubble.
     */
    private fun onRootProcessLost() {
        main.post {
            MediaCore.mInstance?.virtualDisplayIds?.clear()
            if (controllerLazy.isInitialized()) {
                controller.onEngineLost()
            }
            scheduleRebind("the helper process stopped")
        }
    }

    /** Main thread. Queues one automatic bind while the budget lasts; false when spent. */
    private fun scheduleRebind(why: String): Boolean {
        if (destroyed || !prefs.bubbleEnabled) return true
        val wait = rebind.next() ?: return false
        logging.i("RootService: $why - binding again in ${wait / 1000} s", "ExtendService")
        main.removeCallbacks(rebindNow)
        main.postDelayed(rebindNow, wait)
        return true
    }

    private fun rebindIfNeeded() {
        if (destroyed || svc != null || binding || !prefs.bubbleEnabled) return
        val shizukuUp = try { Shizuku.pingBinder() } catch (_: Exception) { false }
        if (!shizukuUp) {
            // binderReceivedListener binds as soon as Shizuku is back.
            logging.i("RootService: Shizuku is not running - waiting for it", "ExtendService")
            return
        }
        bindPrivilegedService()
    }

    /**
     * Lets the root process watch this app process: if it dies without stopping
     * the bubble, the root process undoes wake locks, fps caps and displays after a
     * grace period (review F2). Logs what such a cleanup did since the last connect.
     */
    private fun registerWithWatchdog() {
        val report = try {
            svc?.registerClient(CLIENT_TOKEN)
        } catch (e: Exception) {
            "registering failed: ${e.javaClass.simpleName}: ${e.message}"
        }
        if (!report.isNullOrBlank()) logging.i("RootService watchdog: $report", "ExtendService")
    }

    /** 1.7.0: what this phone offers Hinter, once per connect ([DeviceCheck]). Helper thread. */
    private fun logDevice() {
        val line = try {
            DeviceCheck.line(this) { cmd -> svc?.executeCommand(cmd) }
        } catch (e: Exception) {
            "check failed: ${e.javaClass.simpleName}: ${e.message}"
        }
        logging.i(line, "Device")
    }

    /**
     * The root process is a Shizuku daemon that outlives this app process.
     * If this process knows no displays yet, every display the daemon still
     * holds is an orphan of a previous run (crash/force-stop) - with its app
     * still running invisibly. Release them so they can't pile up.
     */
    private fun releaseOrphanedDisplays() {
        val core = MediaCore.mInstance
        if (core != null && core.virtualDisplayIds.isNotEmpty()) return
        try {
            val staleReport = svc?.cleanupStaleRootProcesses()
            if (!staleReport.isNullOrBlank()) {
                // An old daemon is either from an earlier versionCode or one this version
                // left behind when the bubble was turned off (Shizuku does not always end it).
                logging.i("Cleaned up stale RootService daemon(s) from an earlier start or version: $staleReport", "ExtendService")
            }
        } catch (e: Exception) {
            logging.e(e, "ExtendService")
        }
        try {
            val released = svc?.destroyAllVirtualDisplays() ?: 0
            if (released > 0) {
                logging.i("Released $released leftover virtual display(s) from a previous run.", "ExtendService")
                main.post {
                    Toast.makeText(
                        applicationContext,
                        resources.getQuantityString(R.plurals.service_released_orphans, released, released),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        } catch (e: Exception) {
            logging.e(e, "ExtendService")
        }
    }

    private val configReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            if (controllerLazy.isInitialized()) controller.onConfigurationChanged()
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            if (!controllerLazy.isInitialized()) return
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> controller.onScreenOff()
                Intent.ACTION_SCREEN_ON -> controller.onScreenOn()
                Intent.ACTION_USER_PRESENT -> controller.onUnlocked()
                @Suppress("DEPRECATION")
                Intent.ACTION_CLOSE_SYSTEM_DIALOGS -> controller.onSystemDialogsClosed(intent.getStringExtra("reason"))
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        CrashLog.install(this)
        // Mixed-version exports need to say which build produced the lines below.
        logging.i(serviceStartLine(appVersionLabel()), "ExtendService")
        // Must happen immediately: Android requires startForeground() shortly after
        // startForegroundService(), and it does not depend on the Shizuku connection.
        ensureNotificationChannel(this)
        startAsForegroundService()
        // Lab 8c: why the app stopped last time (crash, memory, system...), off main thread.
        try {
            serviceIo.execute { CrashLog.logLastExits(applicationContext) }
        } catch (_: Exception) {
        }

        ContextCompat.registerReceiver(
            this, configReceiver, IntentFilter(Intent.ACTION_CONFIGURATION_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        @Suppress("DEPRECATION")
        val screenFilter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
        }
        ContextCompat.registerReceiver(this, screenReceiver, screenFilter, ContextCompat.RECEIVER_NOT_EXPORTED)

        try {
            Shizuku.addBinderReceivedListener(binderReceivedListener)
        } catch (_: Exception) {
        }
        bindPrivilegedService()
        BubbleTileService.requestUpdate(this)
    }

    override fun onBind(intent: Intent): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_TURN_OFF) {
            if (sessionCountOrZero == 0) {
                onTurnOffRequested()
            } else {
                // Avoid Android 12+ notification trampoline from a service PendingIntent;
                // simply refresh the notification so the stale action disappears.
                updateNotification(sessionCountOrZero)
            }
            return START_NOT_STICKY
        }
        if (!prefs.bubbleEnabled) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (svc == null) {
            bindPrivilegedService()
        } else if (initialSyncDone && !destroyed) {
            controller.start()
        }
        return START_STICKY
    }

    private fun bindPrivilegedService() {
        if (svc != null) {
            main.post { if (!destroyed) controller.start() }
            return
        }
        if (binding || destroyed) return
        binding = true
        bindTries++
        logging.i("Attempting to start RootService.", "ExtendService")
        try {
            Shizuku.bindUserService(svcArgs, svcConnection)
            main.removeCallbacks(bindWatch)
            main.postDelayed(bindWatch, BIND_ANSWER_MS)
        } catch (e: Exception) {
            binding = false
            logging.e(e, "ExtendService")
            Toast.makeText(
                applicationContext,
                getString(R.string.service_shizuku_unavailable, e.message ?: e.javaClass.simpleName),
                Toast.LENGTH_LONG
            ).show()
            stopSelf()
        }
    }

    /** No answer from Shizuku [BIND_ANSWER_MS] after a bind: drop the request and ask again. */
    private fun onBindSilent() {
        if (destroyed || svc != null || !binding) return
        val waited = BIND_ANSWER_MS / 1000
        try {
            Shizuku.unbindUserService(svcArgs, svcConnection, false)
            // The first silence may be a slow daemon: keep it. After that, ask
            // Shizuku to end the process so the next bind starts a fresh one.
            if (bindTries > 1) Shizuku.unbindUserService(svcArgs, svcConnection, true)
        } catch (e: Exception) {
            logging.i("Dropping the unanswered RootService request failed: ${e.javaClass.simpleName}: ${e.message}", "ExtendService")
        }
        binding = false
        if (bindTries > BIND_RETRIES) {
            bindTries = 0
            if (scheduleRebind("no answer in ${BIND_RETRIES + 1} tries of $waited s")) return
            logging.i("RootService did not answer - giving up until Show bubble is switched on again", "ExtendService")
            Toast.makeText(applicationContext, getString(R.string.service_root_no_answer), Toast.LENGTH_LONG).show()
            return
        }
        logging.i("RootService did not answer within $waited s - asking Shizuku again (try ${bindTries + 1})", "ExtendService")
        bindPrivilegedService()
    }

    private fun grantOwnPerms() {
        val permissions = listOfNotNull(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.POST_NOTIFICATIONS else null,
            if (!Settings.canDrawOverlays(applicationContext)) Manifest.permission.SYSTEM_ALERT_WINDOW else null
        )
        if (permissions.isEmpty()) return
        val r = try {
            svc?.grantPermissions(permissions)
        } catch (e: Exception) {
            "Error: ${e.message}"
        }
        logging.d(r.toString(), "ExtendService")
    }

    // ---- BubbleController.Host ------------------------------------------------

    override fun onSessionCountChanged(count: Int) = updateNotification(count)

    override fun onTurnOffRequested() {
        prefs.bubbleEnabled = false
        Toast.makeText(
            applicationContext,
            getString(R.string.service_turned_off, getString(R.string.app_name)),
            Toast.LENGTH_LONG
        ).show()
        stopSelf()
    }

    private fun updateNotification(count: Int) {
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, createNoti(count))
        } catch (_: Exception) {
        }
        BubbleTileService.requestUpdate(this)
    }

    override fun onDestroy() {
        destroyed = true
        binding = false
        val isCurrentInstance = instance === this
        if (isCurrentInstance) instance = null
        main.removeCallbacksAndMessages(null)
        serviceIo.shutdownNow()
        try {
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
        } catch (_: Exception) {
        }
        val deadline = android.os.SystemClock.uptimeMillis() + TEARDOWN_MAX_MS
        val liveSvc = svc
        if (controllerLazy.isInitialized()) {
            controller.shutdown()
        }
        // Cancel pending MediaCore timers and flush any remaining virtual displays on a
        // bounded helper thread before unbinding RootService so nothing leaks or stalls main.
        if (isCurrentInstance) {
            MediaCore.mInstance?.let { core ->
                core.virtualDisplayIds.clear()
                core.shutdownNow()
            }
            MediaCore.mInstance = null
        }
        val t = liveSvc?.let {
            Thread({
                try { it.destroyAllVirtualDisplays() } catch (_: Throwable) {}
            }, "extend-destroy-displays").apply {
                isDaemon = true
                start()
            }
        }
        // Unbinding below removes the root process, so let the bubble's cleanup and the
        // display release finish first. 1.7.0: both run at once against one deadline
        // (they were waited for one after the other, up to 2 s + 1.5 s on this thread).
        // The waits end as soon as the work does; the cap only bounds a hung Shizuku.
        if (controllerLazy.isInitialized()) controller.awaitCleanup(deadline)
        if (t != null) {
            try { t.join((deadline - android.os.SystemClock.uptimeMillis()).coerceAtLeast(1L)) } catch (_: InterruptedException) {}
            if (t.isAlive) {
                logging.i("Releasing the virtual displays was still running after $TEARDOWN_MAX_MS ms; unbinding anyway", "ExtendService")
            }
        }
        // unbindUserService(remove = true) alone only asks Shizuku to remove the
        // root process; it leaves this connection in Shizuku's client list (verified
        // in the api-13.1.5 bytecode), so the next bind would call this dead
        // instance again. Unregister the connection first, then request removal.
        try {
            Shizuku.unbindUserService(svcArgs, svcConnection, false)
        } catch (e: Exception) {
            logging.i("Unregistering the RootService connection failed: ${e.javaClass.simpleName}: ${e.message}", "ExtendService")
        }
        try {
            Shizuku.unbindUserService(svcArgs, svcConnection, true)
        } catch (_: Exception) {
        }
        try {
            unregisterReceiver(configReceiver)
        } catch (_: Exception) {
        }
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Exception) {
        }
        if (isCurrentInstance) svc = null
        BubbleSwitch.onServiceDestroyed()
        BubbleTileService.requestUpdate(this)
        super.onDestroy()
    }

    companion object {
        private const val TOAST_ERROR_MAX_CHARS = 120
        /**
         * Upper bound for the bubble's cleanup (wake locks, fps limits, sound) and the
         * release of every virtual display at teardown, which run at once (ends early when done).
         */
        private const val TEARDOWN_MAX_MS = 2000L

        /** How long a bind may go unanswered before it is asked again (a normal one takes 0.1-0.6 s). */
        private const val BIND_ANSWER_MS = 10_000L

        /** Extra binds after the first unanswered one. */
        private const val BIND_RETRIES = 2

        /** Lives as long as this app process: the root process's watchdog links to its death. */
        private val CLIENT_TOKEN = android.os.Binder()

        /** First non-blank line of an error string, capped so Toasts never dump a Java stack trace. */
        internal fun shortError(raw: String?): String {
            val firstLine = raw?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()
                ?: "unknown error"
            return if (firstLine.length <= TOAST_ERROR_MAX_CHARS) firstLine
            else firstLine.take(TOAST_ERROR_MAX_CHARS - 1) + "…"
        }

        /** One startup line carrying the app version, so mixed-version log exports can be told apart. */
        internal fun serviceStartLine(version: String): String = "Hinter $version service started"

        @Volatile
        var svc: IRootService? = null

        /** The running service, if any (the main screen reads the app count from it). */
        @Volatile
        var instance: ExtendService? = null
            private set

        @Volatile
        private var channelCreated = false

        private const val CHANNEL = "Service_Silent"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_TURN_OFF = "dev.grumb13.hinter.action.TURN_OFF"

        private fun ensureNotificationChannel(ctx: Context) {
            if (channelCreated) return
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, ctx.getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW).apply {
                    setSound(null, null)
                    setShowBadge(false)
                }
            )
            channelCreated = true
        }

        fun Context.createNoti(count: Int = 0): Notification {
            ensureNotificationChannel(this)
            val pendingIntent = PendingIntent.getActivity(
                this, 0,
                Intent(this, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                ),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val text = if (count > 0) resources.getQuantityString(R.plurals.noti_running, count, count)
            else getString(R.string.noti_empty)
            val builder = Notification.Builder(this, CHANNEL)
                .setContentTitle(getString(R.string.noti_title))
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_stat_bubble)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
            if (count == 0) {
                val turnOffPending = PendingIntent.getService(
                    this,
                    1,
                    Intent(this, ExtendService::class.java).setAction(ACTION_TURN_OFF),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(
                    Notification.Action.Builder(
                        null,
                        getString(R.string.action_turn_off),
                        turnOffPending
                    ).build()
                )
            }
            return builder.build()
        }

        fun Service.startAsForegroundService() {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
            startForeground(NOTIFICATION_ID, createNoti(), type)
        }
    }
}
