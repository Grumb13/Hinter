package dev.grumb13.hinter.bubble

import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Lab 9: the overlay's look and feel, set on the settings pages (plan
 * notes/2026-12-13-customization-plan.md, mockup notes/2026-12-13-redesign-mockup.html).
 * Pure Kotlin (no Android classes), so every rule here is unit-tested.
 * The defaults give the look and behaviour of lab 8d, except for the lab 9
 * panel redesign itself (floating bar, tongue, thin card border).
 */

/** The colour themes. [YOU] takes the phone's own colours (Android 12+). */
enum class LookTheme(val key: String) { GRAPHITE("graphite"), AMOLED("amoled"), LIGHT("light"), YOU("you") }

/** Corner shapes in dp: the bar, the panel card, the bar's tiles and the handle. */
enum class Corners(val key: String, val barDp: Float, val cardDp: Float, val tileDp: Float, val handleDp: Float) {
    ROUND("round", 24f, 28f, 10f, 5f),
    SOFT("soft", 16f, 20f, 8f, 4f),
    SHARP("sharp", 6f, 10f, 4f, 2f)
}

/** When the handle shows its stripe. */
enum class StripeShow(val key: String) { OFF("off"), RUNNING("running"), ALWAYS("always") }

/** What colours the stripe. */
enum class StripeColor(val key: String) { STATUS("status"), FPS("fps"), APP("app"), FIXED("fixed") }

/** One stripe per app, one for all, or a dot per app. */
enum class StripeStyle(val key: String) { PER_APP("perapp"), ONE("one"), DOTS("dots") }

/** What holding the edge handle without swiping does. */
enum class HandleLongPress(val key: String) { MOVE("move"), OPEN("open"), OFF("off") }

/** How far a swipe in from the edge goes before the bar opens; 0 dp = the system's touch slop (lab 8). */
enum class Sensitivity(val key: String, val swipeDp: Int) { LOW("low", 48), MID("mid", 24), HIGH("high", 0) }

/** The apps' rings in the bar. */
enum class IconSize(val key: String, val ringDp: Int, val iconDp: Int) { S("s", 40, 28), M("m", 46, 34), L("l", 52, 40) }

/** The panel's share of the room beside the bar; [LARGE] = all of it (lab 8). */
enum class PanelSize(val key: String, val fraction: Float, val shortLabel: String) {
    COMPACT("compact", 0.72f, "S"),
    NORMAL("normal", 0.86f, "M"),
    LARGE("large", 1f, "L");

    /** Cycles Compact -> Normal -> Large -> Compact. */
    fun next(): PanelSize = when (this) {
        COMPACT -> NORMAL
        NORMAL -> LARGE
        LARGE -> COMPACT
    }

    companion object {
        fun fromKey(key: String?): PanelSize? = entries.firstOrNull { it.key == key }
    }
}

/** A tap outside the open panel: back to the bar (lab 8) or close it all. */
enum class Outside(val key: String) { BAR("bar"), CLOSE("close") }

enum class OutsideTapAction { TO_BAR, COLLAPSE }

/** The app's animation speed, as a factor on every duration; 0 = no animations. */
enum class AnimSpeed(val key: String, val factor: Float) {
    CALM("calm", 1.4f), NORMAL("normal", 1f), FAST("fast", 0.65f), OFF("off", 0f);

    fun durationMillis(base: Long): Long =
        if (this == OFF) 0L else (base * factor).roundToInt().toLong().coerceAtLeast(if (base > 0) 1L else 0L)

    fun delayMillis(base: Long): Long =
        if (this == OFF) 0L else (base * factor).roundToInt().toLong().coerceAtLeast(0L)

    fun scaleSpringStiffness(base: Float): Float =
        if (this == OFF) base else (base / (factor * factor)).coerceAtLeast(1f)
}

/** The colours a user can set by hand, each over the theme's own. */
enum class ColorKey(val key: String) {
    FRAME("frame"), BAR("bar"), ACCENT("accent"), TILE("tile"), TEXT("text"), CLOSE("close"),
    LIVE("live"), CAPPED("capped"), ASLEEP("asleep"), STALLED("stalled")
}

/** Every look setting; the defaults are lab 8's look and behaviour. */
data class LookSettings(
    val theme: LookTheme = LookTheme.GRAPHITE,
    val colors: Map<ColorKey, Int> = emptyMap(),
    /** The sidebar's see-through part, 0..[SEE_THROUGH_MAX] %. */
    val seeThrough: Int = 0,
    val corners: Corners = Corners.ROUND,
    val stripeShow: StripeShow = StripeShow.RUNNING,
    val stripeColor: StripeColor = StripeColor.STATUS,
    val stripeStyle: StripeStyle = StripeStyle.PER_APP,
    /** "31 fps" under the apps in the bar. */
    val showFps: Boolean = true,
    /** The ring fills with the frame rate; off = always full. */
    val ringFps: Boolean = true,
    /** Dragging the handle no longer moves it. */
    val lock: Boolean = false,
    /** What holding the handle does (default: hold to move up/down). */
    val longPress: HandleLongPress = HandleLongPress.MOVE,
    val sensitivity: Sensitivity = Sensitivity.HIGH,
    /** The handle's window: how wide a strip of the edge catches a swipe. */
    val gripDp: Int = 30,
    val haptics: Boolean = false,
    val anim: AnimSpeed = AnimSpeed.NORMAL,
    val handleLenDp: Int = 72,
    val handleThickDp: Int = 10,
    /** The handle fades to [DIM_ALPHA] after a while without a touch. */
    val dim: Boolean = false,
    /** App names under the apps (where no fps is shown). */
    val names: Boolean = false,
    val iconSize: IconSize = IconSize.M,
    val panelSize: PanelSize = PanelSize.LARGE,
    /** How dark the screen behind the panel gets, %; -1 = the theme's own. */
    val scrimPercent: Int = -1,
    val outside: Outside = Outside.BAR
) {
    /** Changes only the FPS text under sidebar icons; it never changes the 30 fps cap. */
    fun withFpsDisplay(enabled: Boolean): LookSettings = copy(showFps = enabled)

    companion object {
        const val SEE_THROUGH_MAX = 40
        const val GRIP_MIN = 10
        const val GRIP_MAX = 40
        const val LEN_MIN = 48
        const val LEN_MAX = 120
        const val THICK_MIN = 6
        const val THICK_MAX = 14
        const val SCRIM_MAX = 80
        const val DIM_ALPHA = 0.4f
        const val DIM_AFTER_MS = 3000L

        private const val P = "look_"
        private const val COLOR_P = "look_color_"

        /** Reads the stored settings; anything missing or unknown keeps its default. */
        fun fromMap(m: Map<String, *>): LookSettings {
            val d = LookSettings()
            fun str(k: String) = m[P + k] as? String
            fun int(k: String, def: Int, lo: Int, hi: Int) = ((m[P + k] as? Int) ?: def).coerceIn(lo, hi)
            fun bool(k: String, def: Boolean) = (m[P + k] as? Boolean) ?: def
            fun <E : Enum<E>> pick(k: String, all: Array<E>, keyOf: (E) -> String, def: E): E {
                val s = str(k) ?: return def
                return all.firstOrNull { keyOf(it) == s } ?: def
            }
            val colors = LinkedHashMap<ColorKey, Int>()
            ColorKey.entries.forEach { c -> (m[COLOR_P + c.key] as? Int)?.let { colors[c] = it or OPAQUE } }
            val scrim = (m[P + "scrim"] as? Int) ?: d.scrimPercent
            return LookSettings(
                theme = pick("theme", LookTheme.entries.toTypedArray(), { it.key }, d.theme),
                colors = colors,
                seeThrough = int("seeThrough", d.seeThrough, 0, SEE_THROUGH_MAX),
                corners = pick("corners", Corners.entries.toTypedArray(), { it.key }, d.corners),
                stripeShow = pick("stripeShow", StripeShow.entries.toTypedArray(), { it.key }, d.stripeShow),
                stripeColor = pick("stripeColor", StripeColor.entries.toTypedArray(), { it.key }, d.stripeColor),
                stripeStyle = pick("stripeStyle", StripeStyle.entries.toTypedArray(), { it.key }, d.stripeStyle),
                showFps = bool("showFps", d.showFps),
                ringFps = bool("ringFps", d.ringFps),
                lock = bool("lock", d.lock),
                longPress = pick("longPress", HandleLongPress.entries.toTypedArray(), { it.key }, d.longPress),
                sensitivity = pick("sensitivity", Sensitivity.entries.toTypedArray(), { it.key }, d.sensitivity),
                gripDp = int("grip", d.gripDp, GRIP_MIN, GRIP_MAX),
                haptics = bool("haptics", d.haptics),
                anim = pick("anim", AnimSpeed.entries.toTypedArray(), { it.key }, d.anim),
                handleLenDp = int("handleLen", d.handleLenDp, LEN_MIN, LEN_MAX),
                handleThickDp = int("handleThick", d.handleThickDp, THICK_MIN, THICK_MAX),
                dim = bool("dim", d.dim),
                names = bool("names", d.names),
                iconSize = pick("iconSize", IconSize.entries.toTypedArray(), { it.key }, d.iconSize),
                panelSize = pick("panelSize", PanelSize.entries.toTypedArray(), { it.key }, d.panelSize),
                scrimPercent = if (scrim < 0) -1 else scrim.coerceAtMost(SCRIM_MAX),
                outside = pick("outside", Outside.entries.toTypedArray(), { it.key }, d.outside)
            )
        }

        /** The color keys as stored, so an edit can remove the ones no longer set. */
        val colorPrefKeys: List<String> get() = ColorKey.entries.map { COLOR_P + it.key }
    }

    /** Every value to store (String, Int or Boolean); colours only where set. */
    fun toMap(): Map<String, Any> {
        val m = LinkedHashMap<String, Any>()
        m[P + "theme"] = theme.key
        m[P + "seeThrough"] = seeThrough
        m[P + "corners"] = corners.key
        m[P + "stripeShow"] = stripeShow.key
        m[P + "stripeColor"] = stripeColor.key
        m[P + "stripeStyle"] = stripeStyle.key
        m[P + "showFps"] = showFps
        m[P + "ringFps"] = ringFps
        m[P + "lock"] = lock
        m[P + "longPress"] = longPress.key
        m[P + "sensitivity"] = sensitivity.key
        m[P + "grip"] = gripDp
        m[P + "haptics"] = haptics
        m[P + "anim"] = anim.key
        m[P + "handleLen"] = handleLenDp
        m[P + "handleThick"] = handleThickDp
        m[P + "dim"] = dim
        m[P + "names"] = names
        m[P + "iconSize"] = iconSize.key
        m[P + "panelSize"] = panelSize.key
        m[P + "scrim"] = scrimPercent
        m[P + "outside"] = outside.key
        colors.forEach { (k, v) -> m[COLOR_P + k.key] = v or OPAQUE }
        return m
    }

    /** A short line for the log. */
    fun describe(): String = "theme ${theme.key}" +
        (if (colors.isNotEmpty()) " + ${colors.size} own colour(s)" else "") +
        ", see-through $seeThrough %, corners ${corners.key}, stripe ${stripeShow.key}/${stripeColor.key}/${stripeStyle.key}" +
        ", fps label ${onOff(showFps)}, ring by fps ${onOff(ringFps)}, names ${onOff(names)}, icons ${iconSize.key}" +
        "; handle ${handleLenDp}x$handleThickDp dp, grip $gripDp dp, swipe ${sensitivity.key}" +
        ", long-press ${longPress.key}, lock ${onOff(lock)}, dim ${onOff(dim)}, haptics ${onOff(haptics)}, animations ${anim.key}" +
        "; panel ${panelSize.key}, darken ${if (scrimPercent < 0) "theme" else "$scrimPercent %"}, outside ${outside.key}"

    private fun onOff(b: Boolean) = if (b) "on" else "off"
}

private const val OPAQUE = 0xFF000000.toInt()

/** The phone's own colours (Material You), read on Android 12+. */
data class SystemColors(
    val accent100: Int, val accent200: Int, val accent900: Int,
    val neutral50: Int, val neutral800: Int, val neutral900: Int,
    val neutralVariant200: Int, val neutralVariant700: Int, val neutralVariant800: Int, val neutralVariant900: Int
)

/** Every colour the overlay draws with (ARGB). */
data class Palette(
    val bar: Int,
    val text: Int,
    val tile: Int,
    val dock: Int,
    val accent: Int,
    val ink: Int,
    val live: Int,
    val capped: Int,
    val asleep: Int,
    val stalled: Int,
    val close: Int,
    val card: Int,
    val cardText: Int,
    val cardMuted: Int,
    val line: Int,
    val track: Int,
    val ripple: Int,
    val scrim: Int,
    /** Behind the settings page's preview (a stand-in for the wallpaper). */
    val wall: Int,
    /** [bar] with the see-through part applied: what the handle and bar are filled with. */
    val barFill: Int = bar,
    /** Border and pointer colour of the open bubble panel; defaults to the theme's accent. */
    val frame: Int = accent
) {
    companion object {
        /** Graphite = lab 8's colours; the card follows the phone's light or dark mode, as before. */
        fun graphite(night: Boolean) = Palette(
            bar = 0xFF000000.toInt(), text = 0xFFC9CCD3.toInt(), tile = 0xFF24262B.toInt(), dock = 0xFF121316.toInt(),
            accent = 0xFFE6E8EC.toInt(), ink = 0xFF111111.toInt(),
            live = 0xFF5FD38D.toInt(), capped = 0xFFE3C04F.toInt(), asleep = 0xFF6B6F78.toInt(), stalled = 0xFFE5534B.toInt(),
            close = 0xFFC46A66.toInt(),
            card = if (night) 0xFF1A1B1F.toInt() else 0xFFFFFFFF.toInt(),
            cardText = if (night) 0xFFE8E9EC.toInt() else 0xFF16171B.toInt(),
            cardMuted = if (night) 0xFF9A9DA5.toInt() else 0xFF5F626B.toInt(),
            line = if (night) 0x14FFFFFF else 0x14000000,
            track = 0xFF2B2D33.toInt(), ripple = 0x33FFFFFF,
            scrim = if (night) 0xB3000000.toInt() else 0x99000000.toInt(),
            wall = 0xFF2C3440.toInt()
        )

        val AMOLED = Palette(
            bar = 0xFF000000.toInt(), text = 0xFFE8E9EC.toInt(), tile = 0xFF141517.toInt(), dock = 0xFF000000.toInt(),
            accent = 0xFFFFFFFF.toInt(), ink = 0xFF000000.toInt(),
            live = 0xFF4ADE80.toInt(), capped = 0xFFFACC15.toInt(), asleep = 0xFF5B5F68.toInt(), stalled = 0xFFF25C54.toInt(),
            close = 0xFFE06A64.toInt(),
            card = 0xFF000000.toInt(), cardText = 0xFFE8E9EC.toInt(), cardMuted = 0xFF9A9DA5.toInt(),
            line = 0x21FFFFFF, track = 0xFF1E2024.toInt(), ripple = 0x33FFFFFF,
            scrim = 0xCC000000.toInt(), wall = 0xFF15181E.toInt()
        )

        val LIGHT = Palette(
            bar = 0xFFF3F4F6.toInt(), text = 0xFF2B2D32.toInt(), tile = 0xFFE2E4E8.toInt(), dock = 0xFFEBEDF0.toInt(),
            accent = 0xFF1F2125.toInt(), ink = 0xFFFFFFFF.toInt(),
            // capped/asleep: at least 3:1 against bar, tile and dock (WCAG 1.4.11), so the
            // ring states stay apart on the light fills (were 2.4-2.8:1).
            live = 0xFF1E9E5A.toInt(), capped = 0xFF9A6E00.toInt(), asleep = 0xFF737A84.toInt(), stalled = 0xFFD4433B.toInt(),
            close = 0xFFC0413B.toInt(),
            card = 0xFFFFFFFF.toInt(), cardText = 0xFF16171B.toInt(), cardMuted = 0xFF5F626B.toInt(),
            line = 0x1A000000, track = 0xFFD5D8DD.toInt(), ripple = 0x1F000000,
            scrim = 0x66000000, wall = 0xFFC4CED8.toInt()
        )

        /** Material You from the phone's colours; follows system light/dark mode. */
        fun you(sys: SystemColors, night: Boolean): Palette {
            val g = graphite(night)
            return if (night) {
                g.copy(
                    bar = sys.neutral900, text = sys.accent100, tile = sys.neutralVariant800, dock = sys.neutralVariant900,
                    accent = sys.accent200, ink = sys.accent900, frame = sys.accent200,
                    card = sys.neutral800, cardText = sys.neutral50, cardMuted = sys.neutralVariant200,
                    line = withAlpha(sys.accent200, 0x24), track = sys.neutralVariant700,
                    scrim = 0xB3000000.toInt(), wall = blend(sys.neutralVariant700, sys.accent200, 0.25f)
                )
            } else {
                LIGHT.copy(
                    bar = sys.neutral50,
                    text = sys.neutral900,
                    tile = blend(sys.neutral50, sys.accent200, 0.24f),
                    dock = blend(sys.neutral50, sys.neutralVariant200, 0.35f),
                    accent = sys.accent900,
                    ink = sys.neutral50,
                    frame = sys.accent900,
                    card = sys.neutral50,
                    cardText = sys.neutral900,
                    cardMuted = sys.neutralVariant700,
                    line = withAlpha(sys.neutral900, 0x1A),
                    track = sys.neutralVariant200,
                    ripple = 0x1F000000,
                    scrim = 0x66000000,
                    wall = blend(sys.neutralVariant200, sys.accent200, 0.35f)
                )
            }
        }

        /** The palette for [s]: theme, own colours, see-through and darkness. [sys] = null below Android 12. */
        fun of(s: LookSettings, night: Boolean, sys: SystemColors?): Palette {
            val base = when (s.theme) {
                LookTheme.GRAPHITE -> graphite(night)
                LookTheme.AMOLED -> AMOLED
                LookTheme.LIGHT -> LIGHT
                LookTheme.YOU -> if (sys != null) you(sys, night) else graphite(night)
            }
            var p = base
            s.colors.forEach { (k, v) ->
                p = when (k) {
                    ColorKey.FRAME -> p.copy(frame = v)
                    ColorKey.BAR -> p.copy(bar = v)
                    ColorKey.ACCENT -> p.copy(accent = v, ink = contrastInk(v))
                    ColorKey.TILE -> p.copy(tile = v, dock = v)
                    ColorKey.TEXT -> p.copy(text = v)
                    ColorKey.CLOSE -> p.copy(close = v)
                    ColorKey.LIVE -> p.copy(live = v)
                    ColorKey.CAPPED -> p.copy(capped = v)
                    ColorKey.ASLEEP -> p.copy(asleep = v)
                    ColorKey.STALLED -> p.copy(stalled = v)
                }
            }
            val see = s.seeThrough.coerceIn(0, LookSettings.SEE_THROUGH_MAX)
            val fill = if (see > 0) withAlpha(p.bar, ((100 - see) * 255 / 100f).roundToInt()) else p.bar
            val scrim = if (s.scrimPercent >= 0) withAlpha(0, (s.scrimPercent.coerceAtMost(LookSettings.SCRIM_MAX) * 255 / 100f).roundToInt()) else p.scrim
            return p.copy(barFill = fill, scrim = scrim)
        }
    }

    /** A colour of this palette by its key (the settings page shows them). */
    fun of(k: ColorKey): Int = when (k) {
        ColorKey.FRAME -> frame
        ColorKey.BAR -> bar
        ColorKey.ACCENT -> accent
        ColorKey.TILE -> tile
        ColorKey.TEXT -> text
        ColorKey.CLOSE -> close
        ColorKey.LIVE -> live
        ColorKey.CAPPED -> capped
        ColorKey.ASLEEP -> asleep
        ColorKey.STALLED -> stalled
    }

    /** The ring colour of [kind]. */
    fun ring(kind: RingKind): Int = when (kind) {
        RingKind.CAPPED -> capped
        RingKind.STALLED -> stalled
        RingKind.ASLEEP -> asleep
        else -> live
    }
}

/** What the small text under an app in the bar says. */
enum class RingLabel { NONE, SHOWN, ASLEEP, STUCK, FPS, NAME }

/** The stripe(s) in the handle: one colour per stripe (or dot). Empty = no stripe. */
data class StripePlan(val colors: List<Int>, val dots: Boolean = false) {
    companion object {
        val NONE = StripePlan(emptyList())
    }
}

object LookRules {
    /** A tap outside the open panel follows the saved choice; outside the bar always closes it. */
    fun outsideTap(inBar: Boolean, outside: Outside): OutsideTapAction = when {
        inBar || outside == Outside.CLOSE -> OutsideTapAction.COLLAPSE
        else -> OutsideTapAction.TO_BAR
    }

    /** The label under an app in the bar (N fps / asleep / stuck / optional name; no "shown"). */
    fun label(r: RingState?, s: LookSettings, appName: String? = null): RingLabel = when {
        r == null -> RingLabel.NONE
        r.kind == RingKind.STALLED -> RingLabel.STUCK
        r.kind == RingKind.ASLEEP -> RingLabel.ASLEEP
        s.showFps && r.fps != null -> RingLabel.FPS
        s.names && !appName.isNullOrBlank() -> RingLabel.NAME
        else -> RingLabel.NONE
    }

    /** How much of the ring is drawn: the frame rate's share, or all of it. */
    fun fill(r: RingState, s: LookSettings): Float = if (s.ringFps) r.fill.coerceIn(0f, 1f) else 1f

    /**
     * The handle's stripes for the apps' rings in sidebar order. [appColors]
     * = each app's own colour (same order), used for [StripeColor.APP].
     */
    fun stripes(rings: List<RingState?>, appColors: List<Int?>, s: LookSettings, p: Palette): StripePlan {
        if (s.stripeShow == StripeShow.OFF) return StripePlan.NONE
        if (rings.isEmpty()) {
            return if (s.stripeShow == StripeShow.ALWAYS) StripePlan(listOf(p.accent)) else StripePlan.NONE
        }
        val colors = rings.mapIndexed { i, r -> stripeColor(r, appColors.getOrNull(i), s, p) }
        return when (s.stripeStyle) {
            StripeStyle.PER_APP -> StripePlan(colors)
            StripeStyle.DOTS -> StripePlan(colors, dots = true)
            StripeStyle.ONE -> {
                val stuck = rings.indexOfFirst { it?.kind == RingKind.STALLED }
                StripePlan(listOf(colors[if (stuck >= 0) stuck else 0]))
            }
        }
    }

    fun stripeColor(r: RingState?, appColor: Int?, s: LookSettings, p: Palette): Int {
        if (s.stripeColor == StripeColor.FIXED) return p.accent
        if (r?.kind == RingKind.STALLED) return p.stalled
        return when (s.stripeColor) {
            StripeColor.FPS -> when {
                r == null -> p.live
                r.kind == RingKind.ASLEEP -> p.asleep
                // Red (hardly drawing) through yellow to green (full speed).
                else -> hsv(120f * r.fill.coerceIn(0f, 1f), 0.62f, 0.86f)
            }

            StripeColor.APP -> appColor ?: p.live
            else -> if (r == null) p.live else p.ring(r.kind)
        }
    }

    /** The swipe distance before the bar opens, in px: at least the system's [slopPx]. */
    fun openDistancePx(s: LookSettings, density: Float, slopPx: Int): Int =
        maxOf(slopPx, (s.sensitivity.swipeDp * density).roundToInt())

    /** True only for a sufficiently large horizontal swipe directed inward from the handle's edge. */
    fun shouldOpenHandle(onRight: Boolean, deltaX: Float, deltaY: Float, thresholdPx: Int): Boolean {
        val inward = if (onRight) -deltaX else deltaX
        return inward > thresholdPx && inward > abs(deltaY)
    }

    /** Effective long-press action on the handle (respects position lock). */
    fun effectiveLongPress(s: LookSettings): HandleLongPress =
        if (s.longPress == HandleLongPress.MOVE && s.lock) HandleLongPress.OFF else s.longPress
}

/** [c] with alpha [a] (0..255). */
fun withAlpha(c: Int, a: Int): Int = (c and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)

/** Black-ish or white, whichever reads on [c]. */
fun contrastInk(c: Int): Int {
    val dark = 0xFF111111.toInt()
    val light = 0xFFFFFFFF.toInt()
    fun ratio(foreground: Int): Float {
        val fg = luminance(foreground)
        val bg = luminance(c)
        return (maxOf(fg, bg) + 0.05f) / (minOf(fg, bg) + 0.05f)
    }
    return if (ratio(dark) >= ratio(light)) dark else light
}

/** Relative luminance 0..1 (sRGB, WCAG). */
fun luminance(c: Int): Float {
    fun ch(v: Int): Double {
        val x = v / 255.0
        return if (x <= 0.03928) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4)
    }
    return (0.2126 * ch((c shr 16) and 0xFF) + 0.7152 * ch((c shr 8) and 0xFF) + 0.0722 * ch(c and 0xFF)).toFloat()
}

/** [a] mixed with [b]; [t] = 0 gives [a], 1 gives [b]. Opaque. */
fun blend(a: Int, b: Int, t: Float): Int {
    fun mix(sh: Int) = ((((a shr sh) and 0xFF) * (1 - t)) + (((b shr sh) and 0xFF) * t)).roundToInt().coerceIn(0, 255)
    return OPAQUE or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
}

/** An opaque colour from hue 0..360, saturation and value 0..1. */
fun hsv(h: Float, s: Float, v: Float): Int {
    val hh = ((h % 360f) + 360f) % 360f / 60f
    val c = v * s
    val x = c * (1 - abs(hh % 2f - 1))
    val (r, g, b) = when (hh.toInt()) {
        0 -> Triple(c, x, 0f)
        1 -> Triple(x, c, 0f)
        2 -> Triple(0f, c, x)
        3 -> Triple(0f, x, c)
        4 -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    val m = v - c
    fun ch(f: Float) = ((f + m) * 255f).roundToInt().coerceIn(0, 255)
    return OPAQUE or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
}

/** "#RRGGBB" for [c]. */
fun hex(c: Int): String = String.format("#%06X", c and 0xFFFFFF)
