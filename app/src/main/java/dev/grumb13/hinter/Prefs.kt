package dev.grumb13.hinter

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dev.grumb13.hinter.bubble.AppToggle
import dev.grumb13.hinter.bubble.DisplayScale
import dev.grumb13.hinter.bubble.FpsPolicy
import dev.grumb13.hinter.bubble.IconSize
import dev.grumb13.hinter.bubble.PanelSize
import dev.grumb13.hinter.bubble.VideoMode

/**
 * @author legendsayantan
 */
class Prefs(val context: Context) {
    val prefs: SharedPreferences = context.getSharedPreferences("config", Context.MODE_PRIVATE)
    private val runtimePrefs: SharedPreferences =
        context.getSharedPreferences("runtime_state", Context.MODE_PRIVATE)

    /** Device-local: never re-prompt on reconnect or after a user revokes access. */
    var notificationChoiceSeen: Boolean
        get() = runtimePrefs.getBoolean("notificationChoiceSeen", false)
        set(value) { runtimePrefs.edit { putBoolean("notificationChoiceSeen", value) } }

    var allowedMiuiPerms: Boolean
        get() = runtimePrefs.getBoolean("allowedMiuiPerms", prefs.getBoolean("allowedMiuiPerms", false))
        set(value) {
            runtimePrefs.edit { putBoolean("allowedMiuiPerms", value) }
        }

    /** The "Show bubble" switch on the main screen. On by default. */
    var bubbleEnabled: Boolean
        get() = prefs.getBoolean("bubbleEnabled", true)
        set(value) {
            prefs.edit { putBoolean("bubbleEnabled", value) }
        }

    /** Favorite apps in the picker's top row, in the order they were added. */
    var favoritePackages: List<String>
        get() = prefs.getString("favoritePackages", "").orEmpty().split('\n').filter { it.isNotBlank() }
        set(value) {
            prefs.edit { putString("favoritePackages", value.joinToString("\n")) }
        }

    /** Adds [pkg] to the favorites, or removes it when it is one. Returns whether it is a favorite now. */
    fun toggleFavorite(pkg: String): Boolean {
        val list = favoritePackages.toMutableList()
        val nowFavorite = !list.remove(pkg)
        if (nowFavorite) list.add(pkg)
        favoritePackages = list
        return nowFavorite
    }

    /**
     * 1.6.7 Settings → Performance: one switch + value per [FpsPolicy.Kind]. Until a row
     * is set, it follows the older stored number (1.6.5/1.6.6, 60 = off) or 1.6.4's
     * switch "30 fps for hidden games" ([FpsPolicy.row]).
     */
    fun fpsRow(kind: FpsPolicy.Kind): FpsPolicy.Row {
        val k = FPS_KEYS.getValue(kind)
        return FpsPolicy.row(
            kind,
            storedOn = if (prefs.contains(k.on)) prefs.getBoolean(k.on, false) else null,
            storedFps = if (prefs.contains(k.fps)) prefs.getInt(k.fps, FpsPolicy.FIRST_ON) else null,
            legacyFps = k.legacy?.let { if (prefs.contains(it)) prefs.getInt(it, FpsPolicy.LEGACY_NO_LIMIT) else null },
            legacySwitch = k.legacySwitch?.let { if (prefs.contains(it)) prefs.getBoolean(it, false) else null }
        )
    }

    fun setFpsRow(kind: FpsPolicy.Kind, row: FpsPolicy.Row) {
        val k = FPS_KEYS.getValue(kind)
        prefs.edit {
            putBoolean(k.on, row.on)
            putInt(k.fps, row.fps)
        }
    }

    /** 1.6.7: [pkg]'s own choice for [kind] from its menu in the bubble, or null (it follows Settings). */
    fun appFps(kind: FpsPolicy.Kind, pkg: String): Int? =
        FpsPolicy.sanitizeApp(kind, parseIntMap(prefs.getString(FPS_KEYS.getValue(kind).perApp, null))[pkg])

    /** Sets [pkg]'s own choice for [kind]; null removes it (back to Settings). */
    fun setAppFps(kind: FpsPolicy.Kind, pkg: String, value: Int?) {
        val key = FPS_KEYS.getValue(kind).perApp
        val map = parseIntMap(prefs.getString(key, null)).toMutableMap()
        if (value == null) map.remove(pkg) else map[pkg] = value
        prefs.edit { putString(key, formatIntMap(map)) }
    }

    /** The limit [kind] gives [pkg] now: its own choice over Settings ([FpsPolicy.appLimit]). */
    fun fpsLimit(kind: FpsPolicy.Kind, pkg: String): Int? = FpsPolicy.appLimit(fpsRow(kind), appFps(kind, pkg))

    /** True when [pkg] has an own choice for any row (the dot on its icon and menu button). */
    fun hasOwnFps(pkg: String): Boolean = FpsPolicy.Kind.entries.any { appFps(it, pkg) != null }

    /** True when some app has an own choice that sets a limit. */
    fun anyAppFpsLimit(): Boolean = FpsPolicy.Kind.entries.any { kind ->
        parseIntMap(prefs.getString(FPS_KEYS.getValue(kind).perApp, null)).values.any { FpsPolicy.sanitizeApp(kind, it)?.let { v -> v > 0 } == true }
    }

    /** Removes every own choice of [pkg] (its menu's Reset); the panel size stays. */
    fun clearAppFps(pkg: String) = FpsPolicy.Kind.entries.forEach { setAppFps(it, pkg, null) }

    /**
     * Settings → Performance → Resolution in the bubble, games only ([DisplayScale]).
     * What applies: 100 (the switch off, the default), 80 or 75.
     */
    var bubbleScalePercent: Int
        get() = DisplayScale.sanitize(prefs.getInt("bubbleScalePercent", DisplayScale.DEFAULT))
        set(value) {
            val before = bubbleScalePercent
            prefs.edit {
                putInt("bubbleScalePercent", value)
                // The switch remembers its value ([bubbleScaleLast]): keep it when switching off.
                if (value in DisplayScale.ON_CHOICES) {
                    putInt("bubbleScaleLast", value)
                } else if (before in DisplayScale.ON_CHOICES && !prefs.contains("bubbleScaleLast")) {
                    putInt("bubbleScaleLast", before)
                }
            }
        }

    /** The value the switch turns on with - the last chosen 80 / 75 (first time 80). */
    var bubbleScaleLast: Int
        get() = prefs.getInt("bubbleScaleLast", 0).takeIf { it in DisplayScale.ON_CHOICES }
            ?: bubbleScalePercent.takeIf { it in DisplayScale.ON_CHOICES }
            ?: DisplayScale.FIRST_ON
        set(value) {
            prefs.edit { putInt("bubbleScaleLast", value) }
        }

    /** [pkg]'s own resolution from its menu (100 / 80 / 75), or null (it follows Settings). */
    fun appScale(pkg: String): Int? =
        parseIntMap(prefs.getString("appScale", null))[pkg]?.takeIf { it in DisplayScale.CHOICES }

    fun setAppScale(pkg: String, value: Int?) {
        val map = parseIntMap(prefs.getString("appScale", null)).toMutableMap()
        if (value == null) map.remove(pkg) else map[pkg] = value
        prefs.edit { putString("appScale", formatIntMap(map)) }
    }

    /** The resolution [pkg] gets when it is added: its own choice over Settings. */
    fun bubbleScaleFor(pkg: String): Int = appScale(pkg) ?: bubbleScalePercent

    /** Own frame-rate choices or an own resolution (the dot, and what Reset clears). */
    fun hasOwnChoices(pkg: String): Boolean = hasOwnFps(pkg) || appScale(pkg) != null ||
        AppToggle.entries.any { appToggle(it, pkg) != null } || appLandscape(pkg) != null

    /** 1.7.0 Settings → Panel → Mute hidden apps. Off by default (Marco, 18/12 mockup). */
    var muteHidden: Boolean
        get() = prefs.getBoolean("muteHidden", false)
        set(value) {
            prefs.edit { putBoolean("muteHidden", value) }
        }

    /** 1.7.0 Settings → Performance → 60 Hz while you play. Off by default. */
    var sixtyWhilePlaying: Boolean
        get() = prefs.getBoolean("sixtyWhilePlaying", false)
        set(value) {
            prefs.edit { putBoolean("sixtyWhilePlaying", value) }
        }

    /** 1.7.0 Settings → Performance → Steady performance while you play. Off by default. */
    var steadyWhilePlaying: Boolean
        get() = prefs.getBoolean("steadyWhilePlaying", false)
        set(value) {
            prefs.edit { putBoolean("steadyWhilePlaying", value) }
        }

    /**
     * Settings → Panel → Video mode. Fit to panel by default; rotate within panel
     * turns the video on its side to fill the panel.
     */
    var videoMode: VideoMode
        get() = VideoMode.fromKey(prefs.getString("videoMode", null))
        set(value) {
            prefs.edit { putString("videoMode", value.key) }
        }

    /** The Settings switch behind [t]. */
    fun globalToggle(t: AppToggle): Boolean = when (t) {
        AppToggle.MUTE -> muteHidden
        AppToggle.SIXTY -> sixtyWhilePlaying
        AppToggle.STEADY -> steadyWhilePlaying
    }

    /** [pkg]'s own choice for [t] from its menu, or null (it follows Settings). */
    fun appToggle(t: AppToggle, pkg: String): Boolean? =
        parseIntMap(prefs.getString(t.key, null))[pkg]?.let { it != 0 }

    fun setAppToggle(t: AppToggle, pkg: String, value: Boolean?) {
        val map = parseIntMap(prefs.getString(t.key, null)).toMutableMap()
        if (value == null) map.remove(pkg) else map[pkg] = if (value) 1 else 0
        prefs.edit { putString(t.key, formatIntMap(map)) }
    }

    /** What applies to [pkg]: its own choice over Settings. */
    fun toggleFor(t: AppToggle, pkg: String): Boolean = appToggle(t, pkg) ?: globalToggle(t)

    /** 1.7.0: [pkg]'s own orientation in the bubble (true = landscape), or null (from its manifest). */
    fun appLandscape(pkg: String): Boolean? =
        parseIntMap(prefs.getString("appLandscape", null))[pkg]?.let { it != 0 }

    fun setAppLandscape(pkg: String, landscape: Boolean?) {
        val map = parseIntMap(prefs.getString("appLandscape", null)).toMutableMap()
        if (landscape == null) map.remove(pkg) else map[pkg] = if (landscape) 1 else 0
        prefs.edit { putString("appLandscape", formatIntMap(map)) }
    }

    /** 1.6.5 Settings → Troubleshooting → Measure hitches in the panel ([PanelHitchWatch]). On by default. */
    var measureHitches: Boolean
        get() = prefs.getBoolean("measureHitches", true)
        set(value) {
            prefs.edit { putBoolean("measureHitches", value) }
        }

    /**
     * 1.6.6: an app sent to the background from the open panel (dragged to the bottom, or
     * Hide) - false: the panel closes (as before); true: another app in the bubble takes it.
     */
    var dragAwayShowsNext: Boolean
        get() = prefs.getBoolean("dragAwayShowsNext", false)
        set(value) {
            prefs.edit { putBoolean("dragAwayShowsNext", value) }
        }

    /** Hide Android's secondary-display taskbar and extra status bar in non-game apps. On by default. */
    var hideNonGameSystemBar: Boolean
        get() = prefs.getBoolean("hideNonGameSystemBar", true)
        set(value) {
            prefs.edit { putBoolean("hideNonGameSystemBar", value) }
        }

    /**
     * Troubleshooting opt-in: log where panel taps land, in display pixels. Off by
     * default because exported logs get shared, and tap positions on a PIN pad or
     * keyboard inside the bubble give away what was typed. Device-local (runtime_state,
     * excluded from backup) and switched off again when the bubble stops.
     */
    var logTapPositions: Boolean
        get() = runtimePrefs.getBoolean("logTapPositions", false)
        set(value) {
            runtimePrefs.edit { putBoolean("logTapPositions", value) }
        }

    /**
     * Games whose frame rate this app has capped, each with the game mode it
     * had before (to restore). Written BEFORE a cap is set, so a crash can
     * always be undone on the next start. Stored in device-local runtime_state
     * (excluded from backup) because it tracks live system game modes on this device.
     */
    var fpsCapped: Map<String, String>
        get() = readRuntimeMap("fpsCapped")
        set(value) = writeRuntimeMap("fpsCapped", value)

    /**
     * 1.7.0: apps Hinter muted while hidden, with their PLAY_AUDIO mode from before
     * ([HiddenAudioMuter]). Runtime state like [fpsCapped]: excluded from backup.
     */
    var mutedApps: Map<String, String>
        get() = readRuntimeMap("mutedApps")
        set(value) = writeRuntimeMap("mutedApps", value)

    private fun readRuntimeMap(key: String): Map<String, String> {
        val raw = runtimePrefs.getString(key, null) ?: prefs.getString(key, "").orEmpty()
        return raw.split('\n')
            .mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 && it[0].isNotBlank() } }
            .associate { it[0] to it[1] }
    }

    private fun writeRuntimeMap(key: String, value: Map<String, String>) {
        runtimePrefs.edit(commit = true) {
            putString(key, value.entries.joinToString("\n") { "${it.key}=${it.value}" })
        }
        if (prefs.contains(key)) {
            prefs.edit { remove(key) }
        }
    }

    /** Lab 8: apps that keep running with the screen off (anti-sleep), per app. */
    private val awakeLock = Any()
    private var cachedAwakeRaw: String? = null
    private var cachedAwakeSet: Set<String> = emptySet()

    var awakePackages: Set<String>
        get() = synchronized(awakeLock) {
            val raw = prefs.getString("awakePackages", "").orEmpty()
            if (raw == cachedAwakeRaw) return cachedAwakeSet
            val parsed = if (raw.isEmpty()) emptySet() else raw.split('\n').filter { it.isNotBlank() }.toSet()
            cachedAwakeRaw = raw
            cachedAwakeSet = parsed
            parsed
        }
        set(value) = synchronized(awakeLock) {
            val formatted = value.sorted().joinToString("\n")
            cachedAwakeRaw = formatted
            cachedAwakeSet = value.toSet()
            prefs.edit { putString("awakePackages", formatted) }
        }

    fun isAwake(pkg: String): Boolean = pkg in awakePackages

    fun setAwake(pkg: String, on: Boolean) = synchronized(awakeLock) {
        val current = awakePackages
        awakePackages = if (on) current + pkg else current - pkg
    }

    /** Lab 8: where the sidebar handle sits - its centre as a part of the screen height. */
    var sidebarCentre: Float
        get() = prefs.getFloat("sidebarCentre", 0.45f)
        set(value) {
            prefs.edit { putFloat("sidebarCentre", value) }
        }

    /** Lab 8b: the screen edge the sidebar sits in. Right by default. */
    var sidebarOnRight: Boolean
        get() = prefs.getBoolean("sidebarOnRight", true)
        set(value) {
            prefs.edit { putBoolean("sidebarOnRight", value) }
        }

    /** Lab 8b: seconds without a touch before the bar alone hides; 0 = never. 5 by default. */
    var sidebarHideSeconds: Int
        get() = prefs.getInt("sidebarHideSeconds", SidebarSettings.HIDE_DEFAULT_S)
        set(value) {
            prefs.edit { putInt("sidebarHideSeconds", value) }
        }

    /**
     * Lab 9: the handle's centre in landscape, as a part of the screen
     * height. NaN until set: then it follows [sidebarCentre] (lab 8).
     */
    var sidebarCentreLand: Float
        get() = prefs.getFloat("sidebarCentreLand", Float.NaN)
        set(value) {
            prefs.edit { putFloat("sidebarCentreLand", value) }
        }

    /** Lab 9: the overlay's look and feel (bubble/Look.kt). */
    var look: dev.grumb13.hinter.bubble.LookSettings
        // 1.7.0: parsed once (it reads ~40 keys from a copy of the whole file), shared by
        // every Prefs; only this setter writes these keys, and it drops the copy.
        get() {
            watchLook(prefs)
            return lookCache ?: dev.grumb13.hinter.bubble.LookSettings.fromMap(prefs.all).also { lookCache = it }
        }
        set(value) {
            lookCache = null
            prefs.edit {
                dev.grumb13.hinter.bubble.LookSettings.colorPrefKeys.forEach { remove(it) }
                value.toMap().forEach { (k, v) ->
                    when (v) {
                        is String -> putString(k, v)
                        is Int -> putInt(k, v)
                        is Boolean -> putBoolean(k, v)
                    }
                }
            }
        }

    /** Size of the "+" app picker panel, independent from individual apps. */
    var pickerPanelSize: PanelSize
        get() = PanelSize.fromKey(prefs.getString("pickerPanelSize", null)) ?: look.panelSize
        set(value) {
            prefs.edit { putString("pickerPanelSize", value.key) }
        }

    /** Icon size in the "+" app picker grid and favorites row (S / M / L). */
    var pickerIconSize: IconSize
        get() {
            val k = prefs.getString("pickerIconSize", null)
            return IconSize.entries.firstOrNull { it.key == k } ?: IconSize.M
        }
        set(value) {
            prefs.edit { putString("pickerIconSize", value.key) }
        }

    /** Whether the "+" app picker shows the 1-tap "On screen now" quick-add banner. */
    var pickerShowOnScreen: Boolean
        get() = prefs.getBoolean("pickerShowOnScreen", true)
        set(value) {
            prefs.edit { putBoolean("pickerShowOnScreen", value) }
        }

    /** Saved panel size for [pkg], falling back to the default [look.panelSize]. */
    fun appPanelSize(pkg: String): PanelSize =
        parsePanelSizes(prefs.getString("appPanelSizes", null))[pkg] ?: look.panelSize

    /** Saves [size] for [pkg] without touching other apps or the picker. */
    fun setAppPanelSize(pkg: String, size: PanelSize) {
        val map = parsePanelSizes(prefs.getString("appPanelSizes", null)).toMutableMap()
        map[pkg] = size
        prefs.edit { putString("appPanelSizes", formatPanelSizes(map)) }
    }

    // Upstream density preference. The bubble passes the phone's own density
    // explicitly (MediaCore.setupVirtualDisplay densityDpi), so these only
    // apply to callers that don't.
    var densityAuto: Boolean
        get() = prefs.getBoolean("densityAuto", false)
        set(value) {
            prefs.edit { putBoolean("densityAuto", value) }
        }

    var densityScale: Float
        get() = prefs.getFloat("densityScale", 0.6f)
        set(value) {
            prefs.edit { putFloat("densityScale", value) }
        }

    companion object {
        @Volatile
        private var lookCache: dev.grumb13.hinter.bubble.LookSettings? = null
        private var lookWatched = false

        // Held here: SharedPreferences keeps its listeners only weakly. Any other change of
        // the file (a restored backup) drops the parsed look too.
        private val lookWatch = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> lookCache = null }

        private fun watchLook(p: SharedPreferences) = synchronized(lookWatch) {
            if (!lookWatched) {
                p.registerOnSharedPreferenceChangeListener(lookWatch)
                lookWatched = true
            }
        }

        private class FpsKeys(val on: String, val fps: String, val legacy: String?, val legacySwitch: String?, val perApp: String)

        private val FPS_KEYS = mapOf(
            FpsPolicy.Kind.HIDDEN to FpsKeys("fpsHiddenOn", "fpsHidden", "hiddenFps", "hiddenFpsCap", "appFpsHidden"),
            FpsPolicy.Kind.SCREEN_OFF to FpsKeys("fpsScreenOffOn", "fpsScreenOff", "screenOffFps", null, "appFpsScreenOff"),
            FpsPolicy.Kind.HOT to FpsKeys("fpsHotOn", "fpsHot", "hotFps", null, "appFpsHot"),
            FpsPolicy.Kind.PLAYING to FpsKeys("fpsPlayingOn", "fpsPlaying", null, null, "appFpsPlaying")
        )

        /** "pkg=30" per line, like [parsePanelSizes]; lines that do not parse are skipped. */
        internal fun parseIntMap(raw: String?): Map<String, Int> {
            if (raw.isNullOrBlank()) return emptyMap()
            val out = LinkedHashMap<String, Int>()
            raw.split('\n').forEach { line ->
                val parts = line.split('=', limit = 2)
                val v = parts.getOrNull(1)?.toIntOrNull()
                if (parts.size == 2 && parts[0].isNotBlank() && v != null) out[parts[0]] = v
            }
            return out
        }

        internal fun formatIntMap(map: Map<String, Int>): String = map.entries.joinToString("\n") { "${it.key}=${it.value}" }

        internal fun parsePanelSizes(raw: String?): Map<String, PanelSize> {
            if (raw.isNullOrBlank()) return emptyMap()
            val out = LinkedHashMap<String, PanelSize>()
            raw.split('\n').forEach { line ->
                val parts = line.split('=', limit = 2)
                if (parts.size == 2 && parts[0].isNotBlank()) {
                    PanelSize.fromKey(parts[1])?.let { out[parts[0]] = it }
                }
            }
            return out
        }

        internal fun formatPanelSizes(map: Map<String, PanelSize>): String =
            map.entries.sortedBy { it.key }.joinToString("\n") { "${it.key}=${it.value.key}" }
    }
}
