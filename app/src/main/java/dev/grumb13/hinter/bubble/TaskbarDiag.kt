package dev.grumb13.hinter.bubble

/**
 * 1.6.3: reads the state of Android's bottom bar (the Taskbar) on one bubble display.
 *
 * Games keep the system decorations on their display (they hold 60 fps with them), so
 * the Taskbar exists there and hides only while the game asks for full-screen. On
 * 17/12-2026 it stayed visible over Souls on the phone and could not be reproduced on
 * the emulator. This turns one `dumpsys window displays` into a short log text that
 * says who shows it. Android 17 forces the bar on for split screen or a non-full-screen
 * freeform task (DisplayPolicy.java:2838-2860), for permanent overrides (:2635-2643),
 * for a visible keyboard, or when the bar's control is not with the focused full-screen
 * window (InsetsPolicy.java:712-758).
 *
 * Fields read, per display section ("Display: mDisplayId=N"):
 * - "InsetsSource … type=navigationBars … visible=<b>" (the bar's own source),
 * - InsetsPolicy "nav: WINDOW_STATE_<X>",
 * - the navigationBars provider's "mControlTarget=" (who decides its visibility),
 * - "mCurrentFocus=", "mTopFullscreenOpaqueWindowState=", "mLastBehavior=",
 * - "mImeShowing=<b>" and the override lines DisplayPolicy prints only when set.
 */
object TaskbarDiag {

    data class State(
        val sourceVisible: Boolean?,
        /** InsetsPolicy's nav state without the "WINDOW_STATE_" prefix, e.g. HIDDEN. */
        val navState: String?,
        val control: String?,
        val focus: String?,
        val topFullscreen: String?,
        val behavior: String?,
        val keyboard: Boolean?,
        val forced: List<String>,
    ) {
        /** True when the bar shows, by either reading; null when neither was found. */
        val shown: Boolean?
            get() = when {
                sourceVisible == true || navState == "SHOWING" -> true
                sourceVisible == null && navState == null -> null
                else -> false
            }
    }

    private val displayHeader = Regex("""^\s*Display: mDisplayId=(\d+)\b""")
    private val navSource = Regex("""InsetsSource id=\S+ type=navigationBars\b.*?\bvisible=(true|false)""")
    private val imeShowing = Regex("""\bmImeShowing=(true|false)""")
    private val forceShowNav = Regex("""\bmForceShowNavigationBarEnabled=true\b""")
    // Android's ICU regex rejects an unescaped '}' that the JVM (and so the unit tests) accepts.
    private val windowName = Regex("""^Window\{\w+ u\d+ (.+)\}$""")
    private val forcedPrefixes = listOf(
        "mShowingTransientInsetsTypes=", "mShowingPermanentInsetsTypes=", "mHidingPermanentInsetsTypes="
    )

    /** The lines of display [displayId] in `dumpsys window displays`; null when it is not there. */
    fun section(dump: String, displayId: Int): String? {
        val out = StringBuilder()
        var inside = false
        for (line in dump.lineSequence()) {
            val header = displayHeader.find(line)
            if (header != null) {
                if (inside) break
                inside = header.groupValues[1].toIntOrNull() == displayId
            }
            if (inside) out.append(line).append('\n')
        }
        return if (out.isEmpty()) null else out.toString()
    }

    fun parse(section: String): State {
        val lines = section.lines()
        var sourceVisible: Boolean? = null
        var navState: String? = null
        var control: String? = null
        var focus: String? = null
        var top: String? = null
        var behavior: String? = null
        var keyboard: Boolean? = null
        val forced = ArrayList<String>()
        var inNavProvider = false
        for (raw in lines) {
            val line = raw.trim()
            if (line.startsWith("mSource=")) inNavProvider = navSource.containsMatchIn(line)
            else if (line == "InsetsSourceProvider" || line == "ImeInsetsSourceProvider") inNavProvider = false
            if (sourceVisible == null) navSource.find(line)?.let { sourceVisible = it.groupValues[1] == "true" }
            if (inNavProvider && control == null && line.startsWith("mControlTarget=")) {
                control = shortName(line.removePrefix("mControlTarget="))
            }
            when {
                line.startsWith("nav: ") && navState == null ->
                    navState = line.removePrefix("nav: ").removePrefix("WINDOW_STATE_").trim()
                line.startsWith("mCurrentFocus=") && focus == null ->
                    focus = shortName(line.removePrefix("mCurrentFocus="))
                line.startsWith("mTopFullscreenOpaqueWindowState=") && top == null ->
                    top = shortName(line.removePrefix("mTopFullscreenOpaqueWindowState="))
                line.startsWith("mLastBehavior=") && behavior == null ->
                    behavior = line.removePrefix("mLastBehavior=").trim()
            }
            if (keyboard == null) imeShowing.find(line)?.let { keyboard = it.groupValues[1] == "true" }
            if (forcedPrefixes.any { line.startsWith(it) }) forced += line
            if (forceShowNav.containsMatchIn(line)) forced += "mForceShowNavigationBarEnabled=true"
        }
        return State(sourceVisible, navState, control, focus, top, behavior, keyboard, forced)
    }

    /**
     * 1.6.5 (78): the bar shows only for a moment (a swipe, or Android's power-key
     * gesture), so hiding it hands control back to the app.
     */
    fun isTransient(s: State): Boolean = s.shown == true && s.control == TRANSIENT_TARGET

    private const val TRANSIENT_TARGET = "ShowingTransientControlTarget"

    fun describe(s: State): String = buildString {
        append("nav ").append(s.navState ?: "?")
        append(" (source visible=").append(s.sourceVisible?.toString() ?: "?").append(")")
        append(", controlled by ").append(s.control ?: "?")
        append(", focus ").append(s.focus ?: "?")
        append(", top full-screen ").append(s.topFullscreen ?: "?")
        append(", behavior ").append(s.behavior ?: "?")
        append(", keyboard ").append(
            when (s.keyboard) {
                true -> "shown"
                false -> "hidden"
                null -> "?"
            }
        )
        append(", forced: ").append(if (s.forced.isEmpty()) "none" else s.forced.joinToString(" "))
    }

    /** "Window{h u0 pkg/pkg.Act}" -> "pkg/.Act"; other targets -> their simple class name. */
    fun shortName(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty() || t == "null") return "none"
        windowName.find(t)?.let { m ->
            val name = m.groupValues[1]
            val slash = name.indexOf('/')
            if (slash <= 0) return name
            val pkg = name.substring(0, slash)
            val activity = name.substring(slash + 1)
            return if (activity.startsWith("$pkg.")) "$pkg/${activity.removePrefix(pkg)}" else name
        }
        return t.substringBefore('@').substringBefore('{').substringAfterLast('.').ifEmpty { t }
    }

    private val activityDisplay = Regex("""^Display #(\d+)\b""")
    private val taskLine = Regex("""^(\s*)\* Task\{\w+ #(\d+) type=(\S+)(?: A=\d+:(\S+))?.*?\bvisible=(true|false).*?\bmode=(\S+)""")

    /** Root tasks of [displayId] from `dumpsys activity activities`, top first, with their windowing mode. */
    fun tasks(activityDump: String, displayId: Int): List<String> {
        val found = ArrayList<Pair<Int, String>>()
        var inside = false
        for (line in activityDump.lineSequence()) {
            activityDisplay.find(line)?.let { inside = it.groupValues[1].toIntOrNull() == displayId }
            if (!inside) continue
            val m = taskLine.find(line) ?: continue
            val (indent, id, type, pkg, visible, mode) = m.destructured
            found += indent.length to "#$id ${pkg.ifEmpty { "?" }} ($type, $mode, visible=$visible)"
        }
        val rootIndent = found.minOfOrNull { it.first } ?: return emptyList()
        return found.filter { it.first == rootIndent }.map { it.second }
    }
}
