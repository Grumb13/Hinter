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
import dev.grumb13.hinter.bubble.FpsPolicy
import dev.grumb13.hinter.services.ExtendService
import kotlin.math.roundToInt

/** Performance (frame-rate limits), display, sidebar placement, Logs and troubleshooting. */
class SettingsFragment : Fragment(R.layout.fragment_settings) {
    private val prefs by lazy { Prefs(requireContext().applicationContext) }
    private val hideButtons = intArrayOf(R.id.sidebarHide0, R.id.sidebarHide1, R.id.sidebarHide2, R.id.sidebarHide3)
    private val hiddenButtons = intArrayOf(R.id.perfHidden0, R.id.perfHidden1, R.id.perfHidden2, R.id.perfHidden3)
    private val offButtons = intArrayOf(R.id.perfOff0, R.id.perfOff1, R.id.perfOff2, R.id.perfOff3)
    private val hotButtons = intArrayOf(R.id.perfHot0, R.id.perfHot1, R.id.perfHot2)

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
        refreshPerformance(root)
        val hitchSwitch = root.findViewById<MaterialSwitch>(R.id.measureHitchesSwitch)
        hitchSwitch.setOnCheckedChangeListener(null)
        hitchSwitch.isChecked = prefs.measureHitches
        hitchSwitch.setOnCheckedChangeListener { _, checked ->
            // Read when the panel next shows an app.
            prefs.measureHitches = checked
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
        refreshDragAway(root)
    }

    /** 1.6.6: what the panel does when an app goes to the background (default: it closes). */
    private fun refreshDragAway(root: View) {
        val group = root.findViewById<MaterialButtonToggleGroup>(R.id.dragAwayGroup)
        group.clearOnButtonCheckedListeners()
        group.check(if (prefs.dragAwayShowsNext) R.id.dragAwayNext else R.id.dragAwayClose)
        group.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            val next = id == R.id.dragAwayNext
            if (next == prefs.dragAwayShowsNext) return@addOnButtonCheckedListener
            prefs.dragAwayShowsNext = next
            ExtendService.instance?.controller?.onPanelSettingsChanged()
        }
    }

    /**
     * 1.6.5 Performance card: one button row per frame-rate setting. A choice is
     * saved and handed to the running bubble at once (every app gets its new limit).
     */
    private fun refreshPerformance(root: View) {
        val supported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        root.findViewById<TextView>(R.id.perfFoot)
            .setText(if (supported) R.string.main_perf_foot else R.string.main_fps_limit_unsupported)
        bindFpsGroup(root, R.id.perfHiddenGroup, hiddenButtons, FpsPolicy.HIDDEN_CHOICES, prefs.hiddenFps, supported) {
            prefs.hiddenFps = it
        }
        bindFpsGroup(root, R.id.perfOffGroup, offButtons, FpsPolicy.SCREEN_OFF_CHOICES, prefs.screenOffFps, supported) {
            prefs.screenOffFps = it
        }
        bindFpsGroup(root, R.id.perfHotGroup, hotButtons, FpsPolicy.HOT_CHOICES, prefs.hotFps, supported) {
            prefs.hotFps = it
        }
    }

    private fun bindFpsGroup(
        root: View,
        groupId: Int,
        buttonIds: IntArray,
        choices: IntArray,
        current: Int,
        enabled: Boolean,
        save: (Int) -> Unit
    ) {
        val group = root.findViewById<MaterialButtonToggleGroup>(groupId)
        group.clearOnButtonCheckedListeners()
        buttonIds.forEachIndexed { i, id ->
            root.findViewById<MaterialButton>(id).apply {
                text = choices[i].toString()
                isEnabled = enabled
            }
        }
        group.isEnabled = enabled
        group.check(buttonIds[choices.indexOf(current).coerceAtLeast(0)])
        group.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            val index = buttonIds.indexOf(id)
            if (index < 0) return@addOnButtonCheckedListener
            save(choices[index])
            ExtendService.instance?.controller?.onFpsSettingsChanged()
        }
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
