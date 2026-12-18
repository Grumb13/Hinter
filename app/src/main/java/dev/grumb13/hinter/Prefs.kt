package dev.grumb13.hinter

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dev.grumb13.hinter.bubble.FpsPolicy
import dev.grumb13.hinter.bubble.IconSize
import dev.grumb13.hinter.bubble.PanelSize

/**
 * @author legendsayantan
 */
class Prefs(val context: Context) {
    val prefs: SharedPreferences = context.getSharedPreferences("config", Context.MODE_PRIVATE)
    private val runtimePrefs: SharedPreferences =
        context.getSharedPreferences("runtime_state", Context.MODE_PRIVATE)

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
     * 1.6.5 Settings → Performance → Hidden games: 60 (no limit, the default) / 45 / 30 / 15.
     * Until it is set, it follows 1.6.4's switch "30 fps for hidden games" (on = 30).
     */
    var hiddenFps: Int
        get() = if (prefs.contains("hiddenFps")) {
            FpsPolicy.sanitize(prefs.getInt("hiddenFps", FpsPolicy.HIDDEN_DEFAULT), FpsPolicy.HIDDEN_CHOICES, FpsPolicy.HIDDEN_DEFAULT)
        } else {
            FpsPolicy.hiddenFromOldSwitch(if (prefs.contains("hiddenFpsCap")) prefs.getBoolean("hiddenFpsCap", false) else null)
        }
        set(value) {
            prefs.edit { putInt("hiddenFps", value) }
        }

    /** True when the hidden-games row sets a limit. */
    val hiddenFpsCap: Boolean get() = hiddenFps < FpsPolicy.NO_LIMIT

    /** 1.6.5 Settings → Performance → Screen off (moon apps, phone screen off): 60 / 45 / 30 (default) / 15. */
    var screenOffFps: Int
        get() = FpsPolicy.sanitize(
            prefs.getInt("screenOffFps", FpsPolicy.SCREEN_OFF_DEFAULT), FpsPolicy.SCREEN_OFF_CHOICES, FpsPolicy.SCREEN_OFF_DEFAULT
        )
        set(value) {
            prefs.edit { putInt("screenOffFps", value) }
        }

    /** 1.6.5 Settings → Performance → When the phone is hot (the shown app): 60 (default) / 45 / 30. */
    var hotFps: Int
        get() = FpsPolicy.sanitize(prefs.getInt("hotFps", FpsPolicy.HOT_DEFAULT), FpsPolicy.HOT_CHOICES, FpsPolicy.HOT_DEFAULT)
        set(value) {
            prefs.edit { putInt("hotFps", value) }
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
        get() {
            val raw = runtimePrefs.getString("fpsCapped", null) ?: prefs.getString("fpsCapped", "").orEmpty()
            return raw.split('\n')
                .mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 && it[0].isNotBlank() } }
                .associate { it[0] to it[1] }
        }
        set(value) {
            runtimePrefs.edit(commit = true) {
                putString("fpsCapped", value.entries.joinToString("\n") { "${it.key}=${it.value}" })
            }
            if (prefs.contains("fpsCapped")) {
                prefs.edit { remove("fpsCapped") }
            }
        }

    /** Lab 8: apps that keep running with the screen off (anti-sleep), per app. */
    @Volatile
    private var cachedAwakeRaw: String? = null
    @Volatile
    private var cachedAwakeSet: Set<String> = emptySet()

    var awakePackages: Set<String>
        get() {
            val raw = prefs.getString("awakePackages", "").orEmpty()
            if (raw == cachedAwakeRaw) return cachedAwakeSet
            val parsed = if (raw.isEmpty()) emptySet() else raw.split('\n').filter { it.isNotBlank() }.toSet()
            cachedAwakeRaw = raw
            cachedAwakeSet = parsed
            return parsed
        }
        set(value) {
            val formatted = value.sorted().joinToString("\n")
            cachedAwakeRaw = formatted
            cachedAwakeSet = value.toSet()
            prefs.edit { putString("awakePackages", formatted) }
        }

    fun isAwake(pkg: String): Boolean = pkg in awakePackages

    fun setAwake(pkg: String, on: Boolean) {
        awakePackages = if (on) awakePackages + pkg else awakePackages - pkg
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
        get() = dev.grumb13.hinter.bubble.LookSettings.fromMap(prefs.all)
        set(value) {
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
