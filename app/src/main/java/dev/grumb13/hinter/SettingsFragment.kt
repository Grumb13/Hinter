package dev.grumb13.hinter

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.materialswitch.MaterialSwitch
import dev.grumb13.hinter.bubble.DisplayScale
import dev.grumb13.hinter.bubble.FpsPolicy
import dev.grumb13.hinter.bubble.PanelPower
import dev.grumb13.hinter.bubble.VideoMode
import dev.grumb13.hinter.services.ExtendService
import java.util.Locale

/** Performance (frame-rate limits), the panel, display, Logs and troubleshooting. 1.6.7: Sidebar moved to Appearance. */
class SettingsFragment : Fragment(R.layout.fragment_settings) {
    private val prefs by lazy { Prefs(requireContext().applicationContext) }

    /** One Performance row: its switch, its choices (folded away while off) and their buttons. */
    private class PerfRow(val kind: FpsPolicy.Kind, val switchId: Int, val groupId: Int, val buttonIds: IntArray)

    private val perfRows = listOf(
        PerfRow(FpsPolicy.Kind.HIDDEN, R.id.perfHiddenSwitch, R.id.perfHiddenGroup,
            intArrayOf(R.id.perfHidden0, R.id.perfHidden1, R.id.perfHidden2, R.id.perfHidden3)),
        PerfRow(FpsPolicy.Kind.PLAYING, R.id.perfPlaySwitch, R.id.perfPlayGroup,
            intArrayOf(R.id.perfPlay0, R.id.perfPlay1)),
        PerfRow(FpsPolicy.Kind.SCREEN_OFF, R.id.perfOffSwitch, R.id.perfOffGroup,
            intArrayOf(R.id.perfOff0, R.id.perfOff1, R.id.perfOff2, R.id.perfOff3)),
        PerfRow(FpsPolicy.Kind.HOT, R.id.perfHotSwitch, R.id.perfHotGroup,
            intArrayOf(R.id.perfHot0, R.id.perfHot1, R.id.perfHot2))
    )

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        TabInsets.apply(view.findViewById(R.id.settingsRoot))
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
        refreshDragAway(root)
        refreshVideoMode(root)
        bindSwitch(root, R.id.muteHiddenSwitch, prefs.muteHidden) {
            prefs.muteHidden = it
            ExtendService.instance?.controller?.onSoundSettingsChanged()
        }
    }

    /** 1.7.0: a plain on/off row: shows [value], saves through [save] on a change. */
    private fun bindSwitch(root: View, id: Int, value: Boolean, enabled: Boolean = true, save: (Boolean) -> Unit) {
        val switch = root.findViewById<MaterialSwitch>(id)
        switch.setOnCheckedChangeListener(null)
        switch.isChecked = value && enabled
        switch.isEnabled = enabled
        switch.setOnCheckedChangeListener { _, checked -> save(checked) }
    }

    /**
     * 1.7.0: 60 Hz and Steady performance while a game shows in the panel. Steady is
     * greyed out where Android does not offer it; the note under it says which.
     */
    private fun bindPanelPower(root: View) {
        val sixtyOk = PanelPower.canCapRefreshRate
        val steadyOk = PanelPower.steadyAvailable(requireContext())
        bindSwitch(root, R.id.perfSixtySwitch, prefs.sixtyWhilePlaying, sixtyOk) {
            prefs.sixtyWhilePlaying = it
            ExtendService.instance?.controller?.onPanelPowerSettingsChanged()
        }
        bindSwitch(root, R.id.perfSteadySwitch, prefs.steadyWhilePlaying, steadyOk) {
            prefs.steadyWhilePlaying = it
            ExtendService.instance?.controller?.onPanelPowerSettingsChanged()
        }
        root.findViewById<TextView>(R.id.perfSteadyNote)
            .setText(if (steadyOk) R.string.main_perf_steady_yes else R.string.main_perf_steady_no)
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

    /** Settings → Panel → Video mode: fit to panel (default) or rotate within panel. */
    private fun refreshVideoMode(root: View) {
        val group = root.findViewById<MaterialButtonToggleGroup>(R.id.videoModeGroup)
        group.clearOnButtonCheckedListeners()
        group.check(if (prefs.videoMode == VideoMode.ROTATE_WITHIN_PANEL) R.id.videoModeRotate else R.id.videoModeFit)
        group.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            val mode = if (id == R.id.videoModeRotate) VideoMode.ROTATE_WITHIN_PANEL else VideoMode.FIT_TO_PANEL
            if (mode == prefs.videoMode) return@addOnButtonCheckedListener
            prefs.videoMode = mode
        }
    }

    /**
     * 1.6.7 Performance card: each row is a switch (off = no limit from Hinter) whose
     * choices fold out while it is on. A change is saved and handed to the running
     * bubble at once (every app gets its new limit).
     */
    private fun refreshPerformance(root: View) {
        val supported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        root.findViewById<TextView>(R.id.perfFoot)
            .setText(if (supported) R.string.main_perf_foot else R.string.main_fps_limit_unsupported)
        perfRows.forEach { bindPerfRow(root, it, supported) }
        bindResolutionRow(root)
        bindPanelPower(root)
    }

    /**
     * Resolution in the bubble, the same switch + choices as the rows above. Off =
     * 100 %; on = the last chosen 80 / 75 (first time 80). No Game Mode needed. It is
     * read when a game is added, so nothing is handed to the running bubble.
     */
    private fun bindResolutionRow(root: View) {
        val choices = DisplayScale.ON_CHOICES
        val buttonIds = intArrayOf(R.id.perfRes0, R.id.perfRes1)
        val switch = root.findViewById<MaterialSwitch>(R.id.perfResSwitch)
        val group = root.findViewById<MaterialButtonToggleGroup>(R.id.perfResGroup)
        switch.setOnCheckedChangeListener(null)
        group.clearOnButtonCheckedListeners()
        val on = prefs.bubbleScalePercent < 100
        switch.isChecked = on
        buttonIds.forEachIndexed { i, id ->
            root.findViewById<MaterialButton>(id).text = getString(R.string.main_perf_res_value, choices[i])
        }
        group.check(buttonIds[choices.indexOf(prefs.bubbleScaleLast).coerceAtLeast(0)])
        group.visibility = if (on) View.VISIBLE else View.GONE
        switch.setOnCheckedChangeListener { _, checked ->
            prefs.bubbleScalePercent = if (checked) prefs.bubbleScaleLast else 100
            (root.findViewById<View>(R.id.perfCard) as? ViewGroup)?.let {
                TransitionManager.beginDelayedTransition(it, AutoTransition().setDuration(180))
            }
            group.visibility = if (checked) View.VISIBLE else View.GONE
        }
        group.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            val index = buttonIds.indexOf(id)
            if (index < 0) return@addOnButtonCheckedListener
            prefs.bubbleScaleLast = choices[index]
            if (switch.isChecked) prefs.bubbleScalePercent = choices[index]
        }
    }

    private fun bindPerfRow(root: View, row: PerfRow, enabled: Boolean) {
        val stored = prefs.fpsRow(row.kind)
        val choices = row.kind.choices
        val switch = root.findViewById<MaterialSwitch>(row.switchId)
        val group = root.findViewById<MaterialButtonToggleGroup>(row.groupId)
        switch.setOnCheckedChangeListener(null)
        group.clearOnButtonCheckedListeners()
        // Below Android 13 nothing is limited, so no row may look switched on.
        val shownOn = stored.on && enabled
        switch.isChecked = shownOn
        switch.isEnabled = enabled
        row.buttonIds.forEachIndexed { i, id ->
            root.findViewById<MaterialButton>(id).apply {
                text = String.format(Locale.getDefault(), "%d", choices[i])
                isEnabled = enabled
            }
        }
        group.isEnabled = enabled
        group.check(row.buttonIds[choices.indexOf(stored.fps).coerceAtLeast(0)])
        group.visibility = if (shownOn) View.VISIBLE else View.GONE
        switch.setOnCheckedChangeListener { _, checked ->
            // The value stays: switched on again, the row has its last choice (first time: its default).
            save(row.kind, prefs.fpsRow(row.kind).copy(on = checked))
            (root.findViewById<View>(R.id.perfCard) as? ViewGroup)?.let {
                TransitionManager.beginDelayedTransition(it, AutoTransition().setDuration(180))
            }
            group.visibility = if (checked) View.VISIBLE else View.GONE
        }
        group.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            val index = row.buttonIds.indexOf(id)
            if (index < 0) return@addOnButtonCheckedListener
            val now = prefs.fpsRow(row.kind)
            if (now.fps == choices[index]) return@addOnButtonCheckedListener
            save(row.kind, now.copy(fps = choices[index]))
        }
    }

    private fun save(kind: FpsPolicy.Kind, row: FpsPolicy.Row) {
        prefs.setFpsRow(kind, row)
        ExtendService.instance?.controller?.onFpsSettingsChanged()
    }
}
