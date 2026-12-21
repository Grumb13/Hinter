package dev.grumb13.hinter.lib

/**
 * Lab 8, anti-sleep per app: whether a bubble display is created with
 * VIRTUAL_DISPLAY_FLAG_ALWAYS_UNLOCKED travels in the display name that the
 * existing AIDL `createVirtualDisplay(name, ...)` already carries, so no AIDL
 * or RootService change is needed. [DisplayHelper] strips the marker again:
 * the display itself keeps the package name as before.
 *
 * The flag can only be set at creation (VirtualDisplayAdapter.java:345, a
 * final field), so switching anti-sleep moves the app to a new display.
 */
object AwakeDisplayName {
    const val SUFFIX = "#alwaysUnlocked"
    const val NO_DECORS_SUFFIX = "#noDecors"
    /** Beta5: video display marker; DisplayHelper then does not copy the phone's camera cutout. */
    const val NO_CUTOUT_SUFFIX = "#noCutout"

    /** VIRTUAL_DISPLAY_FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS (hidden; DisplayManager). */
    const val FLAG_SYSTEM_DECORATIONS = 512

    /** VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP (hidden; DisplayManager). */
    const val FLAG_OWN_DISPLAY_GROUP = 2048

    /** VIRTUAL_DISPLAY_FLAG_ALWAYS_UNLOCKED (hidden; DisplayManager). */
    const val FLAG_ALWAYS_UNLOCKED = 4096

    data class DisplayOptions(
        val packageName: String,
        val alwaysUnlocked: Boolean,
        val hideSystemDecors: Boolean,
        val noCutout: Boolean = false
    )

    fun of(
        packageName: String,
        alwaysUnlocked: Boolean,
        hideSystemDecors: Boolean = false,
        noCutout: Boolean = false
    ): String = buildString {
        append(packageName)
        if (alwaysUnlocked) append(SUFFIX)
        if (hideSystemDecors) append(NO_DECORS_SUFFIX)
        if (noCutout) append(NO_CUTOUT_SUFFIX)
    }

    /** Parses the display's real package name and any embedded creation flags. */
    fun parseOptions(name: String): DisplayOptions {
        var clean = name
        var hideDecors = false
        var alwaysUnlocked = false
        var noCutout = false
        // Markers may arrive in any order: strip whichever ends the name now.
        while (true) {
            when {
                clean.endsWith(NO_DECORS_SUFFIX) -> {
                    clean = clean.removeSuffix(NO_DECORS_SUFFIX)
                    hideDecors = true
                }
                clean.endsWith(SUFFIX) -> {
                    clean = clean.removeSuffix(SUFFIX)
                    alwaysUnlocked = true
                }
                clean.endsWith(NO_CUTOUT_SUFFIX) -> {
                    clean = clean.removeSuffix(NO_CUTOUT_SUFFIX)
                    noCutout = true
                }
                else -> break
            }
        }
        return DisplayOptions(clean, alwaysUnlocked, hideDecors, noCutout)
    }

    /** The display's real name, and whether it asks for the lock flag. */
    fun parse(name: String): Pair<String, Boolean> {
        val opts = parseOptions(name)
        return opts.packageName to opts.alwaysUnlocked
    }

    /**
     * The flag combinations to try: when [hideSystemDecors] is set (regular non-game apps),
     * strips bit 512 (SYSTEM_DECORATIONS) so Android 17's secondary-display taskbar and extra
     * status bar do not appear, while games keep 512 untouched for smooth 60 fps pacing.
     * With [alwaysUnlocked], prepends ALWAYS_UNLOCKED onto the top own-group combinations.
     */
    fun fallbacks(
        base: List<Int>,
        alwaysUnlocked: Boolean,
        hideSystemDecors: Boolean = false
    ): List<Int> {
        if (base.isEmpty()) return base
        val effectiveBase = if (hideSystemDecors) {
            base.map { it and FLAG_SYSTEM_DECORATIONS.inv() }.distinct()
        } else {
            base
        }
        if (!alwaysUnlocked) return effectiveBase
        val extra = effectiveBase.take(2)
            .filter { (it and FLAG_OWN_DISPLAY_GROUP) != 0 }
            .ifEmpty { listOf(effectiveBase[0]) }
            .map { it or FLAG_ALWAYS_UNLOCKED }
            .distinct()
        return extra + effectiveBase
    }
}
