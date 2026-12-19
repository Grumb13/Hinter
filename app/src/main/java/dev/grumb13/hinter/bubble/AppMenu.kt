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

    /**
     * 1.7.0 (U6): rows with Global plus four or more values put Global on its own line.
     * At 48 dp per pill six choices do not fit in one row, and "Global (…)" is wider than a value.
     */
    fun splitsGlobal(optionCount: Int): Boolean = optionCount > 4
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

    // 1.7.0: the rows scroll under the header when the card is taller than the screen
    // (a small phone with a game: Sound when hidden lay below the screen edge). Kept
    // across bind(), so a choice in a lower row does not jump back to the top.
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
        setPadding(p, ctx.dp(10), p, ctx.dp(8))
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
        state.panelSize?.let { size -> body.addView(sizeRow(state.pkg, size)) }
        state.landscape?.let { body.addView(orientationRow(state, it)) }
        listOf(
            FpsPolicy.Kind.HIDDEN to R.string.app_menu_hidden,
            FpsPolicy.Kind.PLAYING to R.string.app_menu_playing,
            FpsPolicy.Kind.SCREEN_OFF to R.string.app_menu_screen_off,
            FpsPolicy.Kind.HOT to R.string.app_menu_hot
        ).forEach { (kind, title) ->
            body.addView(fpsRow(state, kind, ctx.getString(title)))
        }
        if (state.showScale) body.addView(scaleRow(state))
        listOf(
            AppToggle.SIXTY to Triple(R.string.app_menu_sixty, R.string.app_menu_on, R.string.app_menu_off),
            AppToggle.STEADY to Triple(R.string.app_menu_steady, R.string.app_menu_on, R.string.app_menu_off),
            AppToggle.MUTE to Triple(R.string.app_menu_sound, R.string.app_menu_mute, R.string.app_menu_sound_on)
        ).forEach { (t, labels) ->
            state.toggles[t]?.let { body.addView(toggleRow(state.pkg, t, it, labels)) }
        }
    }

    /** 1.7.0: Portrait / Landscape - turns the app's display now and is remembered for the app. */
    private fun orientationRow(state: AppMenuState, landscape: Boolean): View {
        val title = ctx.getString(R.string.app_menu_orientation)
        val note = ctx.getString(if (state.ownOrientation) R.string.app_menu_own else R.string.app_menu_from_app)
        return section(title, note).apply {
            addView(pills(listOf(false, true).map { l ->
                val label = ctx.getString(if (l) R.string.app_menu_landscape else R.string.app_menu_portrait)
                Pill(label, l == landscape, wide = true, desc = "$title: $label") {
                    listener.onOrientation(state.pkg, l)
                }
            }))
        }
    }

    /**
     * 1.7.0: Global (Settings' value) / [labels].second (on) / [labels].third (off).
     * For Sound the "on" of the switch is Mute, so its labels are given the other way round.
     */
    private fun toggleRow(pkg: String, t: AppToggle, c: ToggleChoice, labels: Triple<Int, Int, Int>): View {
        val title = ctx.getString(labels.first)
        val onLabel = ctx.getString(labels.second)
        val offLabel = ctx.getString(labels.third)
        val note = ctx.getString(
            when {
                !c.available -> R.string.app_menu_unavailable
                c.own == null -> R.string.app_menu_follows
                else -> R.string.app_menu_own
            }
        )
        return section(title, note).apply {
            val options = listOf<Boolean?>(null, true, false)
            addView(pills(options.map { v ->
                val label = when (v) {
                    null -> ctx.getString(R.string.app_menu_global, if (c.global) onLabel else offLabel)
                    true -> onLabel
                    false -> offLabel
                }
                // 1.7.0: where the phone lacks it the row is shown but cannot be changed.
                Pill(label, v == c.own, wide = v == null, desc = "$title: $label", enabled = c.available) {
                    listener.onToggle(pkg, t, v)
                }
            }))
            if (!c.available) alpha = 0.45f
        }
    }

    /** Global (Settings' value) / 100 / 80 / 75 %. Read when the app is added, so it says so. */
    private fun scaleRow(state: AppMenuState): View {
        val title = ctx.getString(R.string.app_menu_resolution)
        val note = ctx.getString(if (state.ownScale == null) R.string.app_menu_follows else R.string.app_menu_own)
        return section(title, note).apply {
            val options = listOf<Int?>(null) + DisplayScale.CHOICES.toList()
            addView(pills(options.map { v ->
                val label = if (v == null) ctx.getString(R.string.app_menu_global, "${state.globalScale} %") else "$v %"
                Pill(label, v == state.ownScale, wide = v == null, desc = "$title: $label") {
                    listener.onScale(state.pkg, v)
                }
            }))
            addView(text(ctx.getString(R.string.app_menu_resolution_when), 10.5f, withAlpha(palette.text, 0x80)).apply {
                setPadding(0, ctx.dp(5), 0, 0)
            })
        }
    }

    private fun header(state: AppMenuState): View = LinearLayout(ctx).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, ctx.dp(6))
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
                // 1.7.0 (U6): a 48 dp touch target (was ~31 dp tall).
            }, LayoutParams(LayoutParams.WRAP_CONTENT, ctx.dp(48)))
        }
    }

    private fun sizeRow(pkg: String, size: PanelSize): View = section(ctx.getString(R.string.app_menu_panel_size), null).apply {
        addView(pills(PanelSize.entries.map { s ->
            Pill(s.shortLabel, s == size, wide = false, desc = ctx.getString(R.string.app_menu_size_desc, s.shortLabel)) {
                listener.onPanelSize(pkg, s)
            }
        }))
    }

    private fun fpsRow(state: AppMenuState, kind: FpsPolicy.Kind, title: String): View {
        val own = state.own[kind]
        val global = state.global[kind] ?: kind.default
        val note = ctx.getString(if (own == null) R.string.app_menu_follows else R.string.app_menu_own)
        return section(title, note).apply {
            addView(pills(AppMenuModel.options(kind, own).map { o ->
                val label = when (o.value) {
                    null -> ctx.getString(R.string.app_menu_global, global.limit?.toString() ?: ctx.getString(R.string.app_menu_off))
                    FpsPolicy.APP_OFF -> ctx.getString(R.string.app_menu_off)
                    else -> o.value.toString()
                }
                Pill(label, o.selected, wide = o.value == null, desc = "$title: $label") {
                    listener.onPick(state.pkg, kind, o.value)
                }
            }))
        }
    }

    private class Pill(
        val label: String, val selected: Boolean, val wide: Boolean, val desc: String,
        val enabled: Boolean = true, val onTap: () -> Unit
    )

    private fun section(title: String, note: String?): LinearLayout = LinearLayout(ctx).apply {
        orientation = VERTICAL
        setPadding(0, ctx.dp(7), 0, ctx.dp(6))
        addView(View(ctx).apply { setBackgroundColor(withAlpha(palette.text, 0x14)) },
            LayoutParams(LayoutParams.MATCH_PARENT, ctx.dp(1)).apply { bottomMargin = ctx.dp(7) })
        addView(LinearLayout(ctx).apply {
            orientation = HORIZONTAL
            addView(text(title, 11.5f, withAlpha(palette.text, 0xD0)), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            if (note != null) addView(text(note, 11f, withAlpha(palette.text, 0x80)))
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = ctx.dp(5) })
    }

    /**
     * 1.7.0 (U6): every pill is a 48 dp tall touch target. A row with Global plus four or
     * more values does not fit at 48 dp (the "Global (...)" label is wider than a value),
     * so those rows put "Global" (follow Settings) on its own line above the values.
     */
    private fun pills(items: List<Pill>): View {
        fun row(list: List<Pill>): LinearLayout = LinearLayout(ctx).apply {
            orientation = HORIZONTAL
            list.forEachIndexed { i, p ->
                val pillBg = GradientDrawable().apply {
                    cornerRadius = ctx.dpF(12f)
                    if (p.selected) {
                        setColor(blend(palette.dock, palette.live, 0.22f))
                        setStroke(ctx.dp(1), withAlpha(palette.live, 0x88))
                    } else {
                        setColor(withAlpha(palette.text, 0x10))
                    }
                }
                val v = text(p.label, 11.5f, if (p.selected) palette.live else palette.text, bold = true).apply {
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
                addView(v, LayoutParams(0, ctx.dp(48), if (p.wide) 1.9f else 1f).apply {
                    if (i > 0) marginStart = ctx.dp(4)
                })
            }
        }
        if (!AppMenuModel.splitsGlobal(items.size)) return row(items)
        return LinearLayout(ctx).apply {
            orientation = VERTICAL
            addView(row(listOf(items.first())))
            addView(row(items.drop(1)), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dp(4) })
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
