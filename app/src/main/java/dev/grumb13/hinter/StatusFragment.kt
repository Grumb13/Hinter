package dev.grumb13.hinter

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import dev.grumb13.hinter.Utils.Companion.isShizukuAllowed
import dev.grumb13.hinter.Utils.Companion.isShizukuSetup
import dev.grumb13.hinter.Utils.Companion.miuiRequirements
import dev.grumb13.hinter.services.BubbleSwitch
import dev.grumb13.hinter.services.ExtendService
import rikka.shizuku.Shizuku

/** Setup readiness and the main bubble switch on the Status tab. */
class StatusFragment : Fragment(R.layout.fragment_status) {
    private val prefs by lazy { Prefs(requireContext().applicationContext) }
    private val main = Handler(Looper.getMainLooper())
    private var refreshTicks = 0
    private var pollRunnable: Runnable? = null
    private var turnOffDialog: androidx.appcompat.app.AlertDialog? = null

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
        setupRow(
            root, R.id.rowShizukuRunning, R.string.main_shizuku_running, isShizukuSetup(), R.string.main_action_open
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
            isShizukuSetup() && isShizukuAllowed(), R.string.main_action_allow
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
            Settings.canDrawOverlays(requireContext()), R.string.main_action_allow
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

        val bubbleSwitch = root.findViewById<MaterialSwitch>(R.id.bubbleSwitch)
        bubbleSwitch.setOnCheckedChangeListener(null)
        bubbleSwitch.isEnabled = ready()
        bubbleSwitch.isChecked = prefs.bubbleEnabled && ready()
        bubbleSwitch.setOnCheckedChangeListener { _, checked -> onSwitch(checked) }
        root.findViewById<TextView>(R.id.bubbleStatus).text = statusText()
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
            val ta = requireActivity().obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
            state.background = ta.getDrawable(0)
            ta.recycle()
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
            Toast.makeText(
                context,
                getString(R.string.status_start_failed, e.message ?: e.javaClass.simpleName),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        refreshTicks = 0
        pollStatus()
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
}
