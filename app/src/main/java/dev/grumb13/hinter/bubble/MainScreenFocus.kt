package dev.grumb13.hinter.bubble

/**
 * Reads which window and which app have the focus on one display from the
 * text of `dumpsys window displays`. Diagnosis for touch that does not work
 * after "full screen in front": a game that is visible but not focused often
 * ignores touch until the user leaves it and comes back.
 *
 * Android prints each display as "Display: mDisplayId=N" followed by, among
 * others, "mCurrentFocus=Window{<hash> u0 <pkg>/<activity>}" and
 * "mFocusedApp=ActivityRecord{<hash> u0 <pkg>/<activity> t<task>}" (null when none).
 */
object MainScreenFocus {

    private val displayLine = Regex("Display: mDisplayId=(\\d+)")
    private val packageOf = Regex("u\\d+ ([\\w.]+)/")

    /** "window=<pkg>, app=<pkg>" for [displayId]; "none" when Android says null, "not found" when absent. */
    fun describe(dump: String, displayId: Int): String {
        var current = -1
        var window: String? = null
        var app: String? = null
        for (line in dump.lineSequence()) {
            val d = displayLine.find(line)
            if (d != null) {
                current = d.groupValues[1].toInt()
                continue
            }
            if (current != displayId) continue
            val t = line.trim()
            if (window == null && t.startsWith("mCurrentFocus=")) window = name(t.removePrefix("mCurrentFocus="))
            if (app == null && t.startsWith("mFocusedApp=")) app = name(t.removePrefix("mFocusedApp="))
        }
        if (window == null && app == null) return "not found"
        return "window=${window ?: "?"}, app=${app ?: "?"}"
    }

    private fun name(value: String): String =
        if (value == "null") "none" else packageOf.find(value)?.groupValues?.get(1) ?: value.take(60)
}
