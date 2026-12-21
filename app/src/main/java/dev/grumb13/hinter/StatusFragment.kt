package dev.grumb13.hinter

import android.Manifest
import android.content.Intent
import android.animation.ValueAnimator
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.withStyledAttributes
import androidx.core.net.toUri
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.grumb13.hinter.Utils.Companion.isShizukuAllowed
import dev.grumb13.hinter.Utils.Companion.isShizukuSetup
import dev.grumb13.hinter.Utils.Companion.miuiRequirements
import dev.grumb13.hinter.bubble.AnimSpeed
import dev.grumb13.hinter.bubble.StatusApp
import dev.grumb13.hinter.services.BubbleSwitch
import dev.grumb13.hinter.services.ExtendService
import rikka.shizuku.Shizuku

/** Setup readiness and the bubble's on/off orb (1.6.7) on the Status tab. */
class StatusFragment : Fragment(R.layout.fragment_status) {
    private val prefs by lazy { Prefs(requireContext().applicationContext) }
    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val main = Handler(Looper.getMainLooper())
    private var refreshTicks = 0
    private var pollRunnable: Runnable? = null
    private var turnOffDialog: androidx.appcompat.app.AlertDialog? = null
    /** 1.6.7: the setup rows while everything is ready are folded into one line until tapped. */
    private var setupOpen = false
    /** 1.7.0: the phone tips are folded into one line until tapped. */
    private var tipsOpen = false
    /** 1.6.9: what the "In the bubble now" rows show; equal = not rebuilt. */
    private var runningShown: List<List<Any?>>? = null
    /** 1.6.9: the bubble calls this after each ring look (every 10 s), while this tab is on screen. */
    private val statusListener: () -> Unit = { if (isResumed && view != null) refresh() }

    // 1.7.0: a turned phone, a fold or a new text size recreates the screen: what was
    // folded open stays open.
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupOpen = savedInstanceState?.getBoolean(KEY_SETUP_OPEN) ?: setupOpen
        tipsOpen = savedInstanceState?.getBoolean(KEY_TIPS_OPEN) ?: tipsOpen
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_SETUP_OPEN, setupOpen)
        outState.putBoolean(KEY_TIPS_OPEN, tipsOpen)
    }

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { _, result ->
        if (result == PackageManager.PERMISSION_GRANTED) main.post {
            if (!isAdded || view == null) return@post
            refresh()
            startBubbleIfWanted()
        }
    }

    override fun onStart() {
        super.onStart()
        Shizuku.addRequestPermissionResultListener(permissionListener)
    }

    override fun onPause() {
        stopPolling()
        ExtendService.instance?.controller?.let { if (it.onStatusChanged === statusListener) it.onStatusChanged = null }
        super.onPause()
    }

    override fun onStop() {
        stopPolling()
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        super.onStop()
    }

    override fun onDestroyView() {
        stopPolling()
        turnOffDialog?.dismiss()
        turnOffDialog = null
        // The rows belong to the old view: a new view builds its own.
        runningRows.clear()
        runningShown = null
        super.onDestroyView()
    }

    /** The poll only runs while this tab is actually on screen. */
    private fun stopPolling() {
        pollRunnable?.let { main.removeCallbacks(it) }
        pollRunnable = null
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        view.findViewById<TextView>(R.id.versionText).text =
            getString(R.string.main_version, appVersionName())
        TabInsets.apply(view.findViewById(R.id.statusRoot))
        view.findViewById<PowerOrbView>(R.id.bubbleOrb).onToggle = {
            val orb = view.findViewById<PowerOrbView>(R.id.bubbleOrb)
            if (orb.isEnabled) onSwitch(!orb.isOn)
        }
        view.findViewById<View>(R.id.setupSummary).setOnClickListener {
            setupOpen = !setupOpen
            refresh()
        }
        view.findViewById<View>(R.id.tipsSummary).setOnClickListener {
            tipsOpen = !tipsOpen
            renderTips(view)
        }
        renderTips(view)
    }

    /** 1.7.0: "Tips for Samsung phones" (or "your phone"): the maker's tips, then the ones for every phone. */
    private fun renderTips(root: View) {
        val brand = PhoneTips.brandOf(android.os.Build.MANUFACTURER)
        val title = if (brand != null) getString(R.string.tips_title_brand, brand.label) else getString(R.string.tips_title)
        root.findViewById<TextView>(R.id.tipsTitle).text = title
        root.findViewById<TextView>(R.id.tipsChevron).text = if (tipsOpen) "\u25B4" else "\u25BE"
        root.findViewById<View>(R.id.tipsSummary).contentDescription =
            getString(if (tipsOpen) R.string.tips_hide else R.string.tips_show, title)
        root.findViewById<TextView>(R.id.tipsBody).apply {
            text = getString(
                R.string.tips_body,
                PhoneTips.tips(brand).joinToString("\n") { getString(R.string.tips_bullet, getString(it)) },
                getString(R.string.tips_names_differ)
            )
            visibility = if (tipsOpen) View.VISIBLE else View.GONE
        }
    }

    override fun onResume() {
        super.onResume()
        refreshFromHost()
        startBubbleIfWanted()
    }

    /** Refreshes this screen when the host shows the Status destination. */
    fun refreshFromHost() {
        if (!isAdded || view == null) return
        refresh()
    }

    private fun ready() = isShizukuSetup() && isShizukuAllowed()

    private fun refresh() {
        val root = view ?: return
        // 1.7.0: each of these is a call into Shizuku or Android: asked once per refresh.
        val shizukuUp = isShizukuSetup()
        val allowed = shizukuUp && isShizukuAllowed()
        val overlayOk = Settings.canDrawOverlays(requireContext())
        setupRow(
            root, R.id.rowShizukuRunning, R.string.main_shizuku_running, shizukuUp, R.string.main_action_open
        ) {
            val context = requireContext()
            val intent = context.packageManager.getLaunchIntentForPackage(context.getString(R.string.package_shizuku))
                ?: Intent(Intent.ACTION_VIEW, context.getString(R.string.url_shizuku).toUri())
            try {
                startActivity(intent)
            } catch (_: Exception) {
                Toast.makeText(context, R.string.status_open_failed, Toast.LENGTH_SHORT).show()
            }
        }
        setupRow(
            root, R.id.rowShizukuPermission, R.string.main_shizuku_permission,
            allowed, R.string.main_action_allow
        ) {
            if (!isShizukuSetup()) {
                Toast.makeText(requireContext(), R.string.main_needs_setup, Toast.LENGTH_SHORT).show()
            } else {
                try {
                    Shizuku.requestPermission(0)
                } catch (_: Exception) {
                    Toast.makeText(requireContext(), R.string.main_needs_setup, Toast.LENGTH_SHORT).show()
                }
            }
        }
        setupRow(
            root, R.id.rowOverlay, R.string.main_overlay_permission,
            overlayOk, R.string.main_action_allow
        ) {
            val context = requireContext()
            try {
                startActivity(Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    "package:${context.packageName}".toUri()
                ))
            } catch (_: Exception) {
                Toast.makeText(context, R.string.status_open_failed, Toast.LENGTH_SHORT).show()
            }
        }

        val ready = allowed
        val on = prefs.bubbleEnabled && ready
        val orb = root.findViewById<PowerOrbView>(R.id.bubbleOrb)
        orb.isEnabled = ready
        orb.isOn = on
        orb.animate = prefs.look.anim != AnimSpeed.OFF && ValueAnimator.areAnimatorsEnabled()
        orb.dots = if (on) ExtendService.instance?.controller?.statusDots().orEmpty() else emptyList()
        val controller = if (on) ExtendService.instance?.controller else null
        if (isResumed) controller?.onStatusChanged = statusListener
        renderRunning(root, controller?.statusApps().orEmpty())
        root.findViewById<TextView>(R.id.bubbleHeadline)
            .setText(if (on) R.string.main_hero_on else R.string.main_hero_off)
        // Only while on (apps running, starting): off and "finish the setup" are said by the lines around it.
        root.findViewById<TextView>(R.id.bubbleStatus).apply {
            text = statusText()
            visibility = if (on) View.VISIBLE else View.GONE
        }
        root.findViewById<TextView>(R.id.bubbleHint).setText(when {
            !ready -> R.string.main_needs_setup_below
            on -> R.string.main_hero_tap_stop
            else -> R.string.main_hero_tap_start
        })
        refreshSetupFold(root, allowed && overlayOk)
    }

    /** 1.6.9: "In the bubble now" - one row per app with what it draws now; gone while off or empty. */
    private fun renderRunning(root: View, apps: List<StatusApp>) {
        root.findViewById<View>(R.id.runningGroup).visibility = if (apps.isEmpty()) View.GONE else View.VISIBLE
        val shown = apps.map { it.shown }
        if (shown == runningShown) return
        runningShown = shown
        val list = root.findViewById<LinearLayout>(R.id.runningList)
        // 1.7.0: the same apps in the same order keep their rows; only what changed
        // (the fps every look, the limit, the ring colour) is written again.
        if (runningRows.keys.toList() != apps.map { it.pkg } || list.childCount != apps.size) {
            list.removeAllViews()
            runningRows.clear()
            val (primary, secondary) = shellTextColors()
            apps.forEach { app ->
                val row = runningRow(app, primary, secondary)
                runningRows[app.pkg] = row
                list.addView(row.root)
            }
        }
        apps.forEach { app -> runningRows[app.pkg]?.let { bindRunning(it, app) } }
    }

    /** One "In the bubble now" row's views ([bindRunning] fills them). */
    private class RunningRow(
        val root: View, val ring: GradientDrawable, val label: TextView, val limit: TextView, val fps: TextView
    )

    /** 1.7.0: pkg -> its row, in the order shown; cleared with the view. */
    private val runningRows = LinkedHashMap<String, RunningRow>()

    private fun shellTextColors(): Pair<ColorStateList?, ColorStateList?> {
        var primary: ColorStateList? = null
        var secondary: ColorStateList? = null
        requireContext().withStyledAttributes(attrs = R.styleable.ShellText) {
            primary = getColorStateList(R.styleable.ShellText_android_textColorPrimary)
            secondary = getColorStateList(R.styleable.ShellText_android_textColorSecondary)
        }
        return primary to secondary
    }

    private fun runningRow(app: StatusApp, primary: ColorStateList?, secondary: ColorStateList?): RunningRow {
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        fun px(dp: Int) = (dp * density).toInt()
        val ringBg = GradientDrawable().apply { shape = GradientDrawable.OVAL }
        val ring = FrameLayout(ctx).apply {
            background = ringBg
            // Its own copy: one Drawable shared with the sidebar would follow whichever view drew it last.
            addView(ImageView(ctx).apply { setImageDrawable(app.icon?.constantState?.newDrawable()?.mutate() ?: app.icon) }, FrameLayout.LayoutParams(px(24), px(24), Gravity.CENTER))
        }
        val label = TextView(ctx).apply {
            textSize = 15f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            primary?.let { setTextColor(it) }
        }
        val limit = TextView(ctx).apply {
            textSize = 12f
            secondary?.let { setTextColor(it) }
        }
        val texts = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(label)
            addView(limit)
        }
        val fps = TextView(ctx).apply {
            textSize = 15f
            fontFeatureSettings = "tnum"
            primary?.let { setTextColor(it) }
        }
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = px(52)
            setPadding(0, px(6), 0, px(6))
            addView(ring, LinearLayout.LayoutParams(px(34), px(34)))
            addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = px(12) })
            addView(fps, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = px(8) })
            // TalkBack reads the row as one line: "Souls, 30 fps, Limit 30 fps".
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            isScreenReaderFocusable = true
            ring.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            texts.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            fps.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        return RunningRow(root, ringBg, label, limit, fps)
    }

    private fun bindRunning(row: RunningRow, app: StatusApp) {
        val ctx = requireContext()
        // Green ring = runs freely, amber = a frame-rate limit holds it (the orb's dot colours).
        val accent = ContextCompat.getColor(ctx, if (app.capped) R.color.status_capped else R.color.live)
        row.ring.setStroke((2 * resources.displayMetrics.density).toInt(), accent)
        val fpsText = app.fps?.let { getString(R.string.main_running_fps, it) } ?: getString(R.string.main_running_fps_unknown)
        val limitText = when {
            app.limit != null -> getString(R.string.main_running_limit, app.limit)
            app.capped -> getString(R.string.main_running_limit_on)
            else -> null
        }
        row.label.text = app.label
        row.limit.text = limitText
        row.limit.visibility = if (limitText == null) View.GONE else View.VISIBLE
        row.fps.text = fpsText
        row.root.contentDescription = listOfNotNull(
            app.label,
            if (app.fps != null) fpsText else getString(R.string.main_running_fps_unknown_desc),
            limitText,
        ).joinToString(", ")
    }

    /** 1.6.7: all three ready = one line ("All set"), the rows on a tap; anything missing shows the rows. */
    private fun refreshSetupFold(root: View, allReady: Boolean) {
        val summary = root.findViewById<View>(R.id.setupSummary)
        val rows = root.findViewById<View>(R.id.setupRows)
        summary.visibility = if (allReady) View.VISIBLE else View.GONE
        rows.visibility = if (!allReady || setupOpen) View.VISIBLE else View.GONE
        root.findViewById<TextView>(R.id.setupSummaryText).text = getString(R.string.main_setup_all_set)
        root.findViewById<TextView>(R.id.setupSummaryChevron).text = if (setupOpen) "\u25B4" else "\u25BE"
        summary.contentDescription = getString(
            if (setupOpen) R.string.main_setup_all_set_hide else R.string.main_setup_all_set_show
        )
    }

    private fun statusText(): String {
        if (!ready()) return getString(R.string.main_needs_setup)
        if (!prefs.bubbleEnabled) return getString(R.string.main_bubble_off)
        val svc = ExtendService.instance ?: return getString(R.string.main_bubble_starting)
        if (ExtendService.svc == null) return getString(R.string.main_bubble_starting)
        val n = svc.sessionCountOrZero
        return if (n > 0) requireContext().resources.getQuantityString(R.plurals.main_bubble_running, n, n)
        else getString(R.string.main_bubble_empty)
    }

    private fun setupRow(
        root: View,
        rowId: Int,
        labelRes: Int,
        ok: Boolean,
        actionRes: Int,
        action: () -> Unit
    ) {
        val row = root.findViewById<View>(rowId)
        row.findViewById<TextView>(R.id.setupLabel).setText(labelRes)
        val state = row.findViewById<TextView>(R.id.setupState)
        if (ok) {
            state.text = "✓"
            state.contentDescription = getString(R.string.setup_ready)
            state.setTextColor(ContextCompat.getColor(requireContext(), R.color.live))
            state.background = null
            state.setOnClickListener(null)
            state.isClickable = false
        } else {
            state.setText(actionRes)
            state.contentDescription = null
            state.setTextColor(ContextCompat.getColor(requireContext(), R.color.accent))
            requireActivity().withStyledAttributes(attrs = intArrayOf(android.R.attr.selectableItemBackground)) {
                state.background = getDrawable(0)
            }
            state.setOnClickListener { action() }
        }
    }

    private fun onSwitch(checked: Boolean) {
        if (checked) {
            prefs.bubbleEnabled = true
            startBubbleIfWanted()
            refresh()
            return
        }
        val n = ExtendService.instance?.sessionCountOrZero ?: 0
        if (n == 0) {
            turnOff()
            return
        }
        turnOffDialog?.dismiss()
        var dialog: androidx.appcompat.app.AlertDialog? = null
        dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.main_close_all_title)
            .setMessage(resources.getQuantityString(R.plurals.main_close_all_message, n, n))
            .setNegativeButton(R.string.action_cancel) { _, _ -> if (isAdded && view != null) refresh() }
            .setOnCancelListener { if (isAdded && view != null) refresh() }
            .setPositiveButton(R.string.action_turn_off) { _, _ -> if (isAdded) turnOff() }
            .setOnDismissListener { if (turnOffDialog === dialog) turnOffDialog = null }
            .show()
        turnOffDialog = dialog
    }

    /** Closes every app in the bubble and stops it (the same as the Quick Settings tile). */
    private fun turnOff() {
        BubbleSwitch.stop(requireContext()) {
            main.postDelayed({ if (isAdded && activity?.isFinishing != true) refresh() }, 300)
        }
        if (isAdded && view != null) refresh()
    }

    private fun startBubbleIfWanted() {
        if (!ready() || !prefs.bubbleEnabled) return
        val context = requireContext()
        if (ExtendService.instance == null) {
            if (!prefs.allowedMiuiPerms) {
                context.miuiRequirements()
                prefs.allowedMiuiPerms = true
            }
        }
        try {
            BubbleSwitch.start(context)
        } catch (e: Exception) {
            if (ExtendService.instance == null) {
                prefs.bubbleEnabled = false
                refresh()
            }
            Toast.makeText(
                context,
                getString(R.string.status_start_failed, e.message ?: e.javaClass.simpleName),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        // Notifications are optional. Never override an Android permission choice via Shizuku.
        if (Build.VERSION.SDK_INT >= 33 && isResumed && !prefs.notificationChoiceSeen) {
            val permission = Manifest.permission.POST_NOTIFICATIONS
            prefs.notificationChoiceSeen = true
            if (ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED &&
                !shouldShowRequestPermissionRationale(permission)) {
                requestNotifications.launch(permission)
            }
        }
        refreshTicks = 0
        // 1.7.0: nothing to wait for when the bubble is already connected.
        if (ExtendService.svc == null || !Settings.canDrawOverlays(context)) pollStatus()
    }

    private fun pollStatus() {
        stopPolling()
        val r = Runnable {
            pollRunnable = null
            val root = view ?: return@Runnable
            refresh()
            if ((ExtendService.svc == null || !Settings.canDrawOverlays(requireContext())) && ++refreshTicks < 20) {
                pollStatus()
            }
        }
        pollRunnable = r
        main.postDelayed(r, 500)
    }

    @Suppress("DEPRECATION")
    private fun appVersionName(): String = try {
        requireContext().packageManager.getPackageInfo(requireContext().packageName, 0).versionName ?: "?"
    } catch (_: Exception) {
        "?"
    }

    private companion object {
        const val KEY_SETUP_OPEN = "setupOpen"
        const val KEY_TIPS_OPEN = "tipsOpen"
    }
}