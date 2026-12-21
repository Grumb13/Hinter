package dev.grumb13.hinter.bubble

/**
 * Pure row rules for the sidebar: when "+" is shown, the item order and the
 * spacing between items. Kept out of [ExpandedWindow] so the rules can be
 * unit-tested on the JVM; the view only applies them.
 */
internal object BubbleRow {
    /** Key of the "+" item in the row (same value as [ExpandedWindow.PLUS]). */
    const val PLUS = "\u0000plus"

    /** The "+" is only offered while the bubble has room for another app. */
    fun plusVisible(sessionCount: Int, limit: Int = SessionRegistry.MAX): Boolean =
        sessionCount < limit

    /** Row order: "+" first while it is visible, then the apps in registry order. */
    fun order(sessionKeys: List<String>, limit: Int = SessionRegistry.MAX): List<String> {
        val out = ArrayList<String>(sessionKeys.size + 1)
        if (plusVisible(sessionKeys.size, limit)) out += PLUS
        out.addAll(sessionKeys)
        return out
    }

    /**
     * Top margin before the item at [index]. The first item sits at the top;
     * "+" keeps its extra breathing room before the first app; every other
     * gap is the same regardless of how many items or dynamic labels
     * (FPS/Awake) are shown.
     */
    fun topMargin(index: Int, previousKey: String?, gapPx: Int): Int = when {
        index <= 0 -> 0
        previousKey == PLUS -> gapPx * 2
        else -> gapPx
    }

    /** Vertical offset an item must start at when it moves from [oldTop] to [newTop]. */
    fun regroupDelta(oldTop: Int, newTop: Int): Int = oldTop - newTop

    /** True when "+" was absent and is now back in the row (the bubble dropped below its cap). */
    fun plusReenters(hadPlus: Boolean, hasPlus: Boolean): Boolean = hasPlus && !hadPlus

    /**
     * Item tops for [order] using each item's current [heights] (labelled
     * items can change height with FPS/Awake text) and the stable margin rule.
     */
    fun tops(heights: Map<String, Int>, order: List<String>, gapPx: Int): Map<String, Int> {
        val out = LinkedHashMap<String, Int>()
        var y = 0
        order.forEachIndexed { i, key ->
            val prev = if (i == 0) null else order[i - 1]
            y += topMargin(i, prev, gapPx)
            out[key] = y
            y += heights[key] ?: 0
        }
        return out
    }
}
