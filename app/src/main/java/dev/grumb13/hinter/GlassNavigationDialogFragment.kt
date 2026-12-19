package dev.grumb13.hinter

import android.app.Dialog
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.DialogFragment
import com.google.android.material.bottomnavigation.BottomNavigationView
import java.util.function.Consumer

/** Hosts the persistent navigation control in a bounded, non-modal glass window. */
internal class GlassNavigationDialogFragment : DialogFragment() {
    private var selectedMenuItemId = R.id.nav_status
    private var suppressSelectionCallback = false
    private var onDestinationSelected: ((Int) -> Boolean)? = null
    private var blurWindowManager: WindowManager? = null
    private var blurListenerRegistered = false
    private var lastDockWidth = -1
    private var lastDockHeight = -1
    private var lastDockY = -1

    private val mainHandler = Handler(Looper.getMainLooper())
    private val crossWindowBlurListener = Consumer<Boolean> { enabled ->
        mainHandler.post { applyBackgroundBlur(enabled) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setStyle(STYLE_NO_TITLE, R.style.Theme_Hinter_GlassNavigation)
        super.onCreate(savedInstanceState)
        isCancelable = false
        selectedMenuItemId = if (savedInstanceState?.containsKey(STATE_SELECTED_MENU_ITEM) == true) {
            savedInstanceState.getInt(STATE_SELECTED_MENU_ITEM)
        } else {
            arguments?.getInt(ARG_SELECTED_MENU_ITEM, R.id.nav_status) ?: R.id.nav_status
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
        Dialog(requireContext(), theme).apply {
            setCancelable(false)
            setCanceledOnTouchOutside(false)
            window?.let(::configureWindow)
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.dialog_glass_navigation, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val navigation = view.findViewById<BottomNavigationView>(R.id.bottomNavigation)
        bindSelectionListener(navigation)
        applySelectedMenuItem(navigation, selectedMenuItemId)
    }

    override fun onStart() {
        super.onStart()
        lastDockWidth = -1
        lastDockHeight = -1
        lastDockY = -1
        val window = dialog?.window ?: return
        configureWindow(window)
        configureDockBounds(window)
        navigationView()?.let { applySelectedMenuItem(it, selectedMenuItemId) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            registerCrossWindowBlurListener()
        }
    }

    override fun onStop() {
        activity?.window?.decorView?.removeOnLayoutChangeListener(dockLayoutListener)
        mainHandler.removeCallbacksAndMessages(null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            unregisterCrossWindowBlurListener()
        }
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_SELECTED_MENU_ITEM, selectedMenuItemId)
        super.onSaveInstanceState(outState)
    }

    internal fun setOnDestinationSelectedListener(listener: (Int) -> Boolean) {
        onDestinationSelected = listener
        navigationView()?.let(::bindSelectionListener)
    }

    internal fun setSelectedMenuItem(menuItemId: Int) {
        selectedMenuItemId = menuItemId
        navigationView()?.let { applySelectedMenuItem(it, menuItemId) }
    }

    private fun applySelectedMenuItem(navigation: BottomNavigationView, menuItemId: Int) {
        if (navigation.selectedItemId == menuItemId) {
            navigation.menu.findItem(menuItemId)?.isChecked = true
            return
        }
        suppressSelectionCallback = true
        try {
            navigation.selectedItemId = menuItemId
        } finally {
            suppressSelectionCallback = false
        }
    }

    private fun bindSelectionListener(navigation: BottomNavigationView) {
        navigation.setOnItemSelectedListener { item ->
            if (suppressSelectionCallback) return@setOnItemSelectedListener true
            // 1.7.0: ignore the item already marked selected (re-taps and a late callback
            // from the navigation view must never re-enter the host with an older tab).
            if (item.itemId == selectedMenuItemId) return@setOnItemSelectedListener true
            val handled = onDestinationSelected?.invoke(item.itemId) ?: false
            if (handled) selectedMenuItemId = item.itemId
            handled
        }
        // A tap on the already-selected tab is a no-op: the host is already there.
        navigation.setOnItemReselectedListener { }
    }

    private fun navigationView(): BottomNavigationView? =
        dialog?.findViewById(R.id.bottomNavigation)

    private fun configureWindow(window: Window) {
        window.setBackgroundDrawableResource(R.drawable.bg_glass_navigation_dock)
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        // A passive overlay: it must never take window focus from the activity, or Back
        // would be swallowed by this window and focus would ping-pong between the two.
        // Not focusable also implies not touch modal; the explicit flag is kept for the
        // layout test that asserts it.
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        window.setDimAmount(0f)
        window.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        WindowCompat.setDecorFitsSystemWindows(window, true)
    }

    private fun configureDockBounds(window: Window) {
        val hostDecor = activity?.window?.decorView ?: return
        // A one-shot post gave up silently when the decor had no width yet and never
        // followed a later size change; a layout listener covers both.
        applyDockBounds(window)
        hostDecor.removeOnLayoutChangeListener(dockLayoutListener)
        hostDecor.addOnLayoutChangeListener(dockLayoutListener)
    }

    private val dockLayoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        dialog?.window?.let(::applyDockBounds)
    }

    private fun applyDockBounds(window: Window) {
        val decor = activity?.window?.decorView ?: return
        val availableWidth = decor.width
        if (availableWidth <= 0 || !isAdded || dialog?.isShowing != true) return
        val hInsets = ViewCompat.getRootWindowInsets(decor)
            ?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val safeWidth = (availableWidth - (hInsets?.left ?: 0) - (hInsets?.right ?: 0)).coerceAtLeast(dp(1))
        val horizontalMargin = dp(12)
        val dockWidth = minOf(
            (safeWidth - horizontalMargin * 2).coerceAtLeast(dp(1)),
            dp(MAX_DOCK_WIDTH_DP)
        )
        val dockHeight = resources.getDimensionPixelSize(R.dimen.glass_navigation_dock_height)
        val dockY = resources.getDimensionPixelSize(R.dimen.glass_navigation_bottom_gap)
        if (dockWidth == lastDockWidth && dockHeight == lastDockHeight && dockY == lastDockY) return
        lastDockWidth = dockWidth
        lastDockHeight = dockHeight
        lastDockY = dockY
        window.setLayout(dockWidth, dockHeight)
        // Floating Dialog windows fit system bars; this is a small gap above the safe app-window bottom.
        window.attributes = window.attributes.apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dockY
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun registerCrossWindowBlurListener() {
        if (blurListenerRegistered) return
        val manager = requireContext().getSystemService(WindowManager::class.java) ?: return
        blurWindowManager = manager
        manager.addCrossWindowBlurEnabledListener(crossWindowBlurListener)
        blurListenerRegistered = true
        applyBackgroundBlur(manager.isCrossWindowBlurEnabled)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun unregisterCrossWindowBlurListener() {
        if (!blurListenerRegistered) return
        blurWindowManager?.removeCrossWindowBlurEnabledListener(crossWindowBlurListener)
        blurWindowManager = null
        blurListenerRegistered = false
    }

    private fun applyBackgroundBlur(crossWindowBlurEnabled: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (!isAdded) return
        val window = dialog?.window ?: return
        val mode = GlassBlurPolicy.mode(Build.VERSION.SDK_INT, crossWindowBlurEnabled)
        val live = mode == GlassBlurMode.LIVE
        window.setBackgroundBlurRadius(if (live) dp(BLUR_RADIUS_DP) else 0)
        // Live blur is only worth having if the content behind it shows through.
        window.setBackgroundDrawableResource(
            if (live) R.drawable.bg_glass_navigation_dock_live
            else R.drawable.bg_glass_navigation_dock
        )
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val ARG_SELECTED_MENU_ITEM = "selected_menu_item"
        private const val STATE_SELECTED_MENU_ITEM = "state_selected_menu_item"
        private const val BLUR_RADIUS_DP = 20
        private const val MAX_DOCK_WIDTH_DP = 420

        fun newInstance(selectedMenuItemId: Int): GlassNavigationDialogFragment =
            GlassNavigationDialogFragment().apply {
                arguments = Bundle().apply { putInt(ARG_SELECTED_MENU_ITEM, selectedMenuItemId) }
            }
    }
}
