package dev.grumb13.hinter.bubble

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.grumb13.hinter.R

/**
 * 1.6.7: one app's own choices, shown in its menu in the bubble (the dock's App button,
 * or a long press on its icon in the sidebar). [panelSize] is null in the long-press
 * menu, which has no panel size. [own] holds the app's choice per row (null = it
 * follows Settings, [FpsPolicy.APP_OFF] = no limit); [global] the Settings rows.
 */
data class AppMenuState(
    val pkg: String,
    val label: String,
    val icon: Drawable?,
    val panelSize: PanelSize?,
    val global: Map<FpsPolicy.Kind, FpsPolicy.Row>,
    val own: Map<FpsPolicy.Kind, Int?>,
    /** The Resolution row - Settings' value and the app's own (null = follow Settings). */
    val showScale: Boolean = false,
    val globalScale: Int = DisplayScale.DEFAULT,
    val ownScale: Int? = null,
    /** 1.7.0: Settings' switch per [AppToggle] and the app's own choice (null = follow Settings). */
    val toggles: Map<AppToggle, ToggleChoice> = emptyMap(),
    /** 1.7.0: the app's display now (true = landscape); null hides the Orientation row. */
    val landscape: Boolean? = null,
    /** 1.7.0: the orientation is the app's own choice (not from its manifest). */
    val ownOrientation: Boolean = false
) {
    val hasOwn: Boolean get() = own.values.any { it != null } || ownScale != null ||
        toggles.values.any { it.own != null } || ownOrientation
}

/** 1.7.0: one on/off row of an app's menu. [available] false greys it out (this phone lacks it). */
data class ToggleChoice(val global: Boolean, val own: Boolean?, val available: Boolean = true)

/** One pill in a row: [value] null = follow Settings ("Global"). Pure, so it is unit-tested. */
data class AppMenuOption(val value: Int?, val selected: Boolean)

object AppMenuModel {
    /** Global first, then the row's values from high to low, then Off. */
    fun options(kind: FpsPolicy.Kind, own: Int?): List<AppMenuOption> =
        listOf(AppMenuOption(null, own == null)) +
            kind.choices.map { AppMenuOption(it, own == it) } +
            AppMenuOption(FpsPolicy.APP_OFF, own == FpsPolicy.APP_OFF)
}

/**
 * The menu card itself. Drawn by hand like the rest of the overlay (Material widgets
 * need a Material theme, the overlay runs on the service context). Every tap goes to
 * [listener]; the owner answers with [bind] and the new state.
 */
@SuppressLint("ViewConstructor")
class AppMenuView(private val ctx: Context, private val listener: Listener) : LinearLayout(ctx) {

    interface Listener {
        fun onPick(pkg: String, kind: FpsPolicy.Kind, value: Int?)
        fun onPanelSize(pkg: String, size: PanelSize)
        fun onReset(pkg: String)

        /** The app's own resolution; [value] null = follow Settings. */
        fun onScale(pkg: String, value: Int?)

        /** 1.7.0: the app's own on/off choice for [toggle]; [value] null = follow Settings. */
        fun onToggle(pkg: String, toggle: AppToggle, value: Boolean?)

        /** 1.7.0: turn the app's display (true = landscape). */
        fun onOrientation(pkg: String, landscape: Boolean)
    }

    private var palette = Palette.graphite(true)
    private var look = LookSettings()
    private val bg = GradientDrawable()

    // 1.7.0 (U6): the rows scroll under the header when the card is taller than the screen.
    // Kept across bind(), so a choice in a lower row does not jump back to the top.
    private val body = LinearLayout(ctx).apply { orientation = VERTICAL }
    private val scroll = ScrollView(ctx).apply {
        isVerticalScrollBarEnabled = false
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(ctx.dp(16))
        overScrollMode = OVER_SCROLL_NEVER
        addView(body, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
    }

    init {
        orientation = VERTICAL
        val p = ctx.dp(12)
        setPadding(p, ctx.dp(8), p, ctx.dp(6))
        background = bg
        elevation = ctx.dpF(14f)
        isClickable = true
    }

    fun bind(state: AppMenuState, look: LookSettings, palette: Palette) {
        this.look = look
        this.palette = palette
        bg.cornerRadius = ctx.dpF(22f)
        bg.setColor(withAlpha(palette.dock, 0xFA))
        bg.setStroke(ctx.dp(1), withAlpha(palette.text, 0x26))
        removeAllViews()
        addView(header(state))
        body.removeAllViews()
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // 1.7.0 (user, 19/12): grouped in the same three blocks as the app's own mental
        // model - panel settings, frame-rate limits, sound - with one consistent pill
        // layout: Global is always the same width and carries its Settings value.
        body.addView(groupHeader(ctx.getString(R.string.app_menu_group_panel)))
        state.panelSize?.let { size -> body.addView(sizeRow(state.pkg, size)) }
        state.landscape?.let { landscape -> body.addView(orientationRow(state, landscape)) }
        if (state.showScale) body.addView(scaleRow(state))
        state.toggles[AppToggle.SIXTY]?.let { c ->
            body.addView(toggleRow(state.pkg, AppToggle.SIXTY, c,
                Triple(R.string.app_menu_sixty, R.string.app_menu_on, R.string.app_menu_off)))
        }
        state.toggles[AppToggle.STEADY]?.let { c ->
            body.addView(toggleRow(state.pkg, AppToggle.STEADY, c,
                Triple(R.string.app_menu_steady, R.string.app_menu_on, R.string.app_menu_off)))
        }

        body.addView(groupHeader(ctx.getString(R.string.app_menu_group_frame_rate)))
        listOf(
            FpsPolicy.Kind.HIDDEN to R.string.app_menu_hidden,
            FpsPolicy.Kind.PLAYING to R.string.app_menu_playing,
            FpsPolicy.Kind.SCREEN_OFF to R.string.app_menu_screen_off,
            FpsPolicy.Kind.HOT to R.string.app_menu_hot
        ).forEach { (kind, title) ->
            body.addView(fpsRow(state, kind, ctx.getString(title)))
        }

        body.addView(groupHeader(ctx.getString(R.string.app_menu_group_sound)))
        state.toggles[AppToggle.MUTE]?.let { c ->
            body.addView(toggleRow(state.pkg, AppToggle.MUTE, c,
                Triple(R.string.app_menu_sound, R.string.app_menu_mute, R.string.app_menu_sound_on)))
        }
    }

    /** 1.7.0: Portrait / Landscape - turns the app's display now and is remembered for the app. */
    private fun orientationRow(state: AppMenuState, landscape: Boolean): View {
        val title = ctx.getString(R.string.app_menu_orientation)
        val note = ctx.getString(if (state.ownOrientation) R.string.app_menu_own else R.string.app_menu_from_app)
        return section(title, note).apply {
            addView(pills(listOf(false, true).map { l ->
                val label = ctx.getString(if (l) R.string.app_menu_landscape else R.string.app_menu_portrait)
                Pill(label, l == landscape, desc = "$title: $label") {
                    listener.onOrientation(state.pkg, l)
                }
            }))
        }
    }

    /**
     * 1.7.0: Global (Settings' value) / [labels].second (on) / [labels].third (off).
     * For Sound the "on" of the switch is Mute, so its labels are given the other way round.
     * Where the phone lacks the feature the row only says so and has no pills.
     */
    private fun toggleRow(pkg: String, t: AppToggle, c: ToggleChoice, labels: Triple<Int, Int, Int>): View {
        val title = ctx.getString(labels.first)
        val onLabel = ctx.getString(labels.second)
        val offLabel = ctx.getString(labels.third)
        if (!c.available) return section(title, ctx.getString(R.string.app_menu_unavailable)).apply { alpha = 0.45f }
        val globalLabel = if (c.global) onLabel else offLabel
        return section(title, null).apply {
            val options = listOf<Boolean?>(null, true, false)
            addView(pills(options.map { v ->
                val label = when (v) {
                    null -> ctx.getString(R.string.app_menu_global, globalLabel)
                    true -> onLabel
                    false -> offLabel
                }
                val desc = if (v == null) "$title: ${ctx.getString(R.string.app_menu_global, globalLabel)}" else "$title: $label"
                Pill(label, v == c.own, global = v == null, desc = desc) {
                    listener.onToggle(pkg, t, v)
                }
            }))
        }
    }

    /** Global (Settings' value) / 100 / 80 / 75 %. Read when the app is added, so it says so. */
    private fun scaleRow(state: AppMenuState): View {
        val title = ctx.getString(R.string.app_menu_resolution)
        val globalLabel = "${state.globalScale} %"
        return section(title, null).apply {
            val options = listOf<Int?>(null) + DisplayScale.CHOICES.toList()
            addView(pills(options.map { v ->
                val label = if (v == null) ctx.getString(R.string.app_menu_global, globalLabel) else "$v %"
                Pill(label, v == state.ownScale, global = v == null, desc = "$title: $label") {
                    listener.onScale(state.pkg, v)
                }
            }))
            addView(text(ctx.getString(R.string.app_menu_resolution_when), 10.5f, withAlpha(palette.text, 0x80)).apply {
                setPadding(0, ctx.dp(4), 0, 0)
            })
        }
    }

    private fun header(state: AppMenuState): View = LinearLayout(ctx).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, ctx.dp(4))
        addView(ImageView(ctx).apply {
            setImageDrawable(state.icon)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LayoutParams(ctx.dp(26), ctx.dp(26)).apply { marginEnd = ctx.dp(8) })
        addView(LinearLayout(ctx).apply {
            orientation = VERTICAL
            addView(text(state.label, 14f, palette.text, bold = true))
            addView(text(ctx.getString(R.string.app_menu_only_this), 11f, withAlpha(palette.text, 0x99)))
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        if (state.hasOwn) {
            addView(text(ctx.getString(R.string.app_menu_reset), 12f, palette.live, bold = true).apply {
                gravity = Gravity.CENTER
                minimumWidth = ctx.dp(48)
                setPadding(ctx.dp(10), 0, ctx.dp(4), 0)
                isClickable = true
                isFocusable = true
                contentDescription = ctx.getString(R.string.app_menu_reset_desc, state.label)
                setOnClickListener {
                    LookAndroid.tick(this, look)
                    listener.onReset(state.pkg)
                }
            }, LayoutParams(LayoutParams.WRAP_CONTENT, ctx.dp(36)))
        }
    }

    private fun sizeRow(pkg: String, size: PanelSize): View = section(ctx.getString(R.string.app_menu_panel_size), null).apply {
        addView(pills(PanelSize.entries.map { s ->
            Pill(s.shortLabel, s == size, desc = ctx.getString(R.string.app_menu_size_desc, s.shortLabel)) {
                listener.onPanelSize(pkg, s)
            }
        }))
    }

    private fun fpsRow(state: AppMenuState, kind: FpsPolicy.Kind, title: String): View {
        val own = state.own[kind]
        val global = state.global[kind] ?: kind.default
        val globalLabel = global.limit?.toString() ?: ctx.getString(R.string.app_menu_off)
        return section(title, null).apply {
            addView(pills(AppMenuModel.options(kind, own).map { o ->
                val label = when (o.value) {
                    null -> ctx.getString(R.string.app_menu_global, globalLabel)
                    FpsPolicy.APP_OFF -> ctx.getString(R.string.app_menu_off)
                    else -> o.value.toString()
                }
                Pill(label, o.selected, global = o.value == null, desc = "$title: $label") {
                    listener.onPick(state.pkg, kind, o.value)
                }
            }))
        }
    }

    private class Pill(
        val label: String, val selected: Boolean, val desc: String,
        val global: Boolean = false, val enabled: Boolean = true, val onTap: () -> Unit
    )

    private fun groupHeader(title: String): View = LinearLayout(ctx).apply {
        orientation = VERTICAL
        setPadding(0, ctx.dp(4), 0, 0)
        addView(View(ctx).apply { setBackgroundColor(withAlpha(palette.text, 0x14)) },
            LayoutParams(LayoutParams.MATCH_PARENT, ctx.dp(1)).apply { bottomMargin = ctx.dp(4) })
        addView(text(title.uppercase(), 10.5f, withAlpha(palette.text, 0xA0), bold = true).apply {
            letterSpacing = 0.05f
        })
    }

    /** The row label, and an optional small note on the right (Orientation, unavailable rows). */
    private fun section(title: String, note: String?): LinearLayout = LinearLayout(ctx).apply {
        orientation = VERTICAL
        setPadding(0, ctx.dp(4), 0, ctx.dp(3))
        addView(LinearLayout(ctx).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(text(title, 12f, withAlpha(palette.text, 0xD8)), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            if (note != null) addView(text(note, 10.5f, withAlpha(palette.text, 0x80)))
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = ctx.dp(3) })
    }

    /**
     * 1.7.0 (user, 19/12): one consistent pill row. Global is always [ctx.dp(72)] wide so
     * it looks the same in every row from the top of the card to the bottom; all other
     * choices share the remaining width equally.
     */
    private fun pills(items: List<Pill>): View = LinearLayout(ctx).apply {
        orientation = HORIZONTAL
        items.forEachIndexed { i, p ->
            val pillBg = GradientDrawable().apply {
                cornerRadius = ctx.dpF(11f)
                if (p.selected) {
                    setColor(blend(palette.dock, palette.live, 0.22f))
                    setStroke(ctx.dp(1), withAlpha(palette.live, 0x88))
                } else {
                    setColor(withAlpha(palette.text, 0x10))
                }
            }
            val v = text(p.label, 11f, if (p.selected) palette.live else palette.text, bold = true).apply {
                gravity = Gravity.CENTER
                background = pillBg
                setPadding(ctx.dp(2), 0, ctx.dp(2), 0)
                isClickable = p.enabled
                isFocusable = p.enabled
                isEnabled = p.enabled
                isSelected = p.selected
                contentDescription = p.desc
                if (p.enabled) setOnClickListener {
                    LookAndroid.tick(this, look)
                    if (!p.selected) p.onTap()
                }
            }
            val lp = if (p.global) LayoutParams(ctx.dp(72), ctx.dp(38))
            else LayoutParams(0, ctx.dp(38), 1f)
            if (i > 0) lp.marginStart = ctx.dp(3)
            addView(v, lp)
        }
    }

    private fun text(s: String, sizeDp: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
        text = s
        setCappedSpSize(sizeDp)
        setTextColor(color)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }
}
