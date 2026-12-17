package dev.grumb13.hinter

import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.slider.Slider
import com.google.android.material.materialswitch.MaterialSwitch
import dev.grumb13.hinter.services.ExtendService
import kotlin.math.roundToInt

/** Sidebar placement, the independent hidden-game FPS cap, and Logs. */
class SettingsFragment : Fragment(R.layout.fragment_settings) {
    private val prefs by lazy { Prefs(requireContext().applicationContext) }
    private val hideButtons = intArrayOf(R.id.sidebarHide0, R.id.sidebarHide1, R.id.sidebarHide2, R.id.sidebarHide3)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        TabInsets.apply(view.findViewById(R.id.settingsRoot))
        hideButtons.forEachIndexed { i, id ->
            val seconds = SidebarSettings.HIDE_CHOICES_S[i]
            view.findViewById<MaterialButton>(id).text =
                if (seconds > 0) getString(R.string.main_sidebar_hide_s, seconds)
                else getString(R.string.main_sidebar_hide_never)
        }
        view.findViewById<Slider>(R.id.sidebarHeightSlider).apply {
            setLabelFormatter { getString(R.string.unit_percent, it.roundToInt()) }
            addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(slider: Slider) {}
                override fun onStopTrackingTouch(slider: Slider) = sidebarChanged(say = true)
            })
        }
        view.findViewById<View>(R.id.logsRow).setOnClickListener {
            startActivity(Intent(requireContext(), LogsActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        refreshFromHost()
    }

    fun refreshFromHost() {
        if (!isAdded || view == null) return
        refresh()
    }

    private fun refresh() {
        val root = view ?: return
        val fpsSwitch = root.findViewById<MaterialSwitch>(R.id.fpsSwitch)
        val fpsDesc = root.findViewById<TextView>(R.id.fpsDesc)
        val fpsSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        fpsSwitch.setOnCheckedChangeListener(null)
        fpsSwitch.isEnabled = fpsSupported
        fpsSwitch.isChecked = fpsSupported && prefs.hiddenFpsCap
        fpsDesc.setText(if (fpsSupported) R.string.main_fps_limit_desc else R.string.main_fps_limit_unsupported)
        if (fpsSupported) {
            fpsSwitch.setOnCheckedChangeListener { _, checked ->
                prefs.hiddenFpsCap = checked
                ExtendService.instance?.controller?.onHiddenFpsSettingChanged(checked)
            }
        }
        val hideBarSwitch = root.findViewById<MaterialSwitch>(R.id.hideSystemBarSwitch)
        hideBarSwitch.setOnCheckedChangeListener(null)
        hideBarSwitch.isChecked = prefs.hideNonGameSystemBar
        hideBarSwitch.setOnCheckedChangeListener { _, checked ->
            prefs.hideNonGameSystemBar = checked
        }
        val tapSwitch = root.findViewById<MaterialSwitch>(R.id.tapPositionsSwitch)
        tapSwitch.setOnCheckedChangeListener(null)
        tapSwitch.isChecked = prefs.logTapPositions
        tapSwitch.setOnCheckedChangeListener { _, checked ->
            prefs.logTapPositions = checked
            ExtendService.instance?.controller?.onTapPositionLoggingChanged(checked)
        }
        refreshSidebar(root)
    }

    /** Stored controls are restored on tab entry; a change moves the handle live. */
    private fun refreshSidebar(root: View) {
        val edgeGroup = root.findViewById<MaterialButtonToggleGroup>(R.id.sidebarEdgeGroup)
        edgeGroup.clearOnButtonCheckedListeners()
        edgeGroup.check(if (prefs.sidebarOnRight) R.id.sidebarEdgeRight else R.id.sidebarEdgeLeft)
        edgeGroup.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            prefs.sidebarOnRight = id == R.id.sidebarEdgeRight
            sidebarChanged(say = true)
        }

        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val currentCentre = if (isLandscape && !prefs.sidebarCentreLand.isNaN()) prefs.sidebarCentreLand else prefs.sidebarCentre
        val heightSlider = root.findViewById<Slider>(R.id.sidebarHeightSlider)
        heightSlider.clearOnChangeListeners()
        heightSlider.value = SidebarSettings.centreToPercent(currentCentre)
        heightSlider.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            val fraction = SidebarSettings.percentToCentre(value)
            if (isLandscape) prefs.sidebarCentreLand = fraction else prefs.sidebarCentre = fraction
            sidebarChanged(say = false)
        }

        val hideGroup = root.findViewById<MaterialButtonToggleGroup>(R.id.sidebarHideGroup)
        hideGroup.clearOnButtonCheckedListeners()
        val choice = SidebarSettings.HIDE_CHOICES_S.indexOf(SidebarSettings.hideChoice(prefs.sidebarHideSeconds))
        hideGroup.check(hideButtons[choice])
        hideGroup.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            val index = hideButtons.indexOf(id)
            if (index < 0) return@addOnButtonCheckedListener
            prefs.sidebarHideSeconds = SidebarSettings.HIDE_CHOICES_S[index]
            sidebarChanged(say = true)
        }
    }

    private fun sidebarChanged(say: Boolean) {
        ExtendService.instance?.controller?.onSidebarSettingsChanged(say)
    }
}
