package dev.grumb13.hinter

import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Bottom inset for a tab's own ScrollView.
 *
 * The clearance for the floating dock lives here rather than on the activity's root, so
 * the content scrolls visibly *behind* the glass dock (which is the whole point of the
 * live blur) while the last card still comes to rest above it. The ScrollView must keep
 * `clipToPadding = false`, or the content would be clipped at the padding edge instead.
 */
internal object TabInsets {
    fun apply(view: View) {
        (view as? ViewGroup)?.clipToPadding = false
        val left = view.paddingLeft
        val top = view.paddingTop
        val right = view.paddingRight
        val res = view.resources
        val dockClearance = res.getDimensionPixelSize(R.dimen.glass_navigation_dock_height) +
            res.getDimensionPixelSize(R.dimen.glass_navigation_bottom_gap)
        val gap = res.getDimensionPixelSize(R.dimen.tab_content_bottom_gap)
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(left, top, right, bars.bottom + dockClearance + gap)
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }
}
