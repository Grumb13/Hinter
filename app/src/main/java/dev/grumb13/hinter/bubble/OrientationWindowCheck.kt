package dev.grumb13.hinter.bubble

/**
 * Option A manual orientation verification.
 *
 * Reads the existing root-process window diagnostic (`describeDisplayWindows`)
 * and decides whether the shown app's own window still has the opposite shape
 * and is letterboxed inside the display we just turned. Pure so the parser and
 * geometry can be unit-tested; no Android or Binder calls live here.
 */
internal object OrientationWindowCheck {

    data class WindowFrame(
        val name: String,
        val type: String,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val visible: Boolean
    ) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
        val area: Long get() = width.toLong() * height.toLong()
        val isLandscape: Boolean get() = width > height
    }

    sealed interface Result {
        /** The app window has the requested shape (even if smaller than the display). */
        data class Matches(val frame: WindowFrame) : Result

        /** The app window still has the opposite shape and sits letterboxed inside the display. */
        data class Letterboxed(val frame: WindowFrame, val matchingLandscape: Boolean) : Result

        /** No readable app window (error, missing window, or ambiguous geometry). */
        data object Unknown : Result
    }

    // ActivityHelper.describeDisplayWindows formats each window as:
    //   "<name> [<type>] [l,t][r,b] visible=<true|false|?>"
    private val ENTRY = Regex(
        """([^\s\[\];|]+)\s+\[([A-Za-z_][A-Za-z0-9_]*)\]\s+\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]\s+visible=(true|false|\?)"""
    )

    private val SYSTEM_NAMES = listOf(
        "StatusBar",
        "NavigationBar",
        "Taskbar",
        "SecondaryDisplayLauncher",
        "ImageWallpaper",
        "Wallpaper",
        "NotificationShade",
        "InputMethod",
        "Magnification"
    )

    private val SYSTEM_TYPES = setOf(
        "STATUS_BAR",
        "NAVIGATION_BAR",
        "NAVIGATION_BAR_PANEL",
        "WALLPAPER",
        "NOTIFICATION_SHADE",
        "INPUT_METHOD",
        "MAGNIFICATION_OVERLAY",
        "TOAST"
    )

    fun parse(output: String): List<WindowFrame> {
        val frames = ArrayList<WindowFrame>()
        for (m in ENTRY.findAll(output)) {
            val (name, type, l, t, r, b, vis) = m.destructured
            val frame = WindowFrame(
                name = name,
                type = type,
                left = l.toIntOrNull() ?: continue,
                top = t.toIntOrNull() ?: continue,
                right = r.toIntOrNull() ?: continue,
                bottom = b.toIntOrNull() ?: continue,
                visible = vis != "false"
            )
            frames += frame
        }
        return frames
    }

    fun isSystemWindow(frame: WindowFrame): Boolean {
        if (frame.type.uppercase() in SYSTEM_TYPES) return true
        val simple = frame.name.substringAfterLast('.').substringAfterLast('/')
        return SYSTEM_NAMES.any { token ->
            simple.startsWith(token, ignoreCase = true) || frame.name.startsWith(token, ignoreCase = true)
        }
    }

    /** The app's own main window: the largest visible, non-system window on the display. */
    fun appWindow(frames: List<WindowFrame>): WindowFrame? =
        frames.asSequence()
            .filter { it.visible && it.width > 0 && it.height > 0 && !isSystemWindow(it) }
            .maxByOrNull { it.area }

    /**
     * True when [frame] has the opposite orientation to the display and is
     * boxed inside it (Pixel Netflix home: [960,0][1445,1080] in 2404x1080).
     * Requires the window to span most of the display's short axis so a small
     * popup/dialog is never mistaken for the main app window.
     */
    fun isLetterboxed(frame: WindowFrame, displayWidth: Int, displayHeight: Int): Boolean {
        if (displayWidth <= 0 || displayHeight <= 0) return false
        val fw = frame.width
        val fh = frame.height
        if (fw <= 0 || fh <= 0) return false
        val displayLandscape = displayWidth > displayHeight
        if ((fw > fh) == displayLandscape) return false
        val tolX = maxOf(2, displayWidth / 100)
        val tolY = maxOf(2, displayHeight / 100)
        if (frame.left < -tolX || frame.top < -tolY ||
            frame.right > displayWidth + tolX || frame.bottom > displayHeight + tolY
        ) return false
        val displayShort = minOf(displayWidth, displayHeight).toFloat()
        val displayLong = maxOf(displayWidth, displayHeight).toFloat()
        val frameLong = maxOf(fw, fh).toFloat()
        val frameShort = minOf(fw, fh).toFloat()
        if (frameLong < displayShort * 0.75f) return false
        if (frameShort > displayLong * 0.85f) return false
        return true
    }

    fun evaluate(
        output: String,
        wantedLandscape: Boolean,
        displayWidth: Int,
        displayHeight: Int
    ): Result {
        val frame = appWindow(parse(output)) ?: return Result.Unknown
        if (frame.isLandscape == wantedLandscape) return Result.Matches(frame)
        return if (isLetterboxed(frame, displayWidth, displayHeight)) {
            Result.Letterboxed(frame, matchingLandscape = frame.isLandscape)
        } else {
            Result.Unknown
        }
    }
}
