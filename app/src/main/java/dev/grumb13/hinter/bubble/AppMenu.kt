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
import androidx.core.view.isNotEmpty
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
    val ownOrientation: Boolean = false,
    /** Beta9: live current orientation lock (true = landscape); null = no known lock. */
    val lockedLandscape: Boolean? = null
) {
    val hasOwn: Boolean get() = own.values.any { it != null } || ownScale != null ||
        toggles.values.any { it.own != null } || ownOrientation
}

/** 1.7.0: one on/off row of an app's menu. [available] false greys it out (this phone lacks it). */
data class ToggleChoice(val global: Boolean, val own: Boolean?, val available: Boolean = true)

/** One pill in a row: [value] null = follow Settings ("Global"). Pure, so it is unit-tested. */
data class AppMenuOption(val value: Int?, val selected: Boolean)

object AppMenuModel {
    /** What the Orientation row shows: a reliable lock wins over the display's current shape. */
    data class OrientationDisplay(val landscape: Boolean, val locked: Boolean)

    fun orientation(landscape: Boolean, lockedLandscape: Boolean?): OrientationDisplay =
        OrientationDisplay(lockedLandscape ?: landscape, lockedLandscape != null)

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

    private var previous: AppMenuState? = null
    private val keys = mutableListOf<Any>()

    fun bind(state: AppMenuState, look: LookSettings, palette: Palette) {
        fold()
        val old = previous
        val rebuild = old == null || old.pkg != state.pkg || this.look != look || this.palette != palette ||
            old.showScale != state.showScale || old.toggles.keys != state.toggles.keys ||
            (old.panelSize == null) != (state.panelSize == null) || (old.landscape == null) != (state.landscape == null)
        previous = state
        this.look = look
        this.palette = palette
        if (rebuild) {
            bg.cornerRadius = ctx.dpF(22f)
            bg.setColor(withAlpha(palette.dock, 0xFA))
            bg.setStroke(ctx.dp(1), withAlpha(palette.text, 0x26))
            body.removeAllViews()
            keys.clear()
            scroll.scrollTo(0, 0)
        }
        if (rebuild || old?.hasOwn != state.hasOwn) {
            if (isNotEmpty()) removeViewAt(0)
            addView(header(state), 0)
            if (scroll.parent == null) addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        var index = 0
        fun row(key: Any, make: () -> View) {
            val i = index++
            if (keys.getOrNull(i) == key) return
            if (i < keys.size) {
                body.removeViewAt(i)
                keys[i] = key
            } else keys.add(key)
            body.addView(make(), i)
        }
        fun group(title: Int) = row(title) { groupHeader(ctx.getString(title)) }
        fun toggle(type: AppToggle, title: Int, yes: Int, no: Int) {
            val choice = state.toggles[type] ?: return
            row(choice) { toggleRow(state.pkg, type, choice, Triple(title, yes, no)) }
        }
        group(R.string.app_menu_group_panel)
        state.panelSize?.let { size -> row(size) { sizeRow(state.pkg, size) } }
        state.landscape?.let { landscape ->
            row(Triple(landscape, state.ownOrientation, state.lockedLandscape)) { orientationRow(state, landscape) }
        }
        if (state.showScale) row(state.globalScale to state.ownScale) { scaleRow(state) }
        toggle(AppToggle.SIXTY, R.string.app_menu_sixty, R.string.app_menu_on, R.string.app_menu_off)
        toggle(AppToggle.STEADY, R.string.app_menu_steady, R.string.app_menu_on, R.string.app_menu_off)
        if (state.showScale) {
            group(R.string.app_menu_group_frame_rate)
            listOf(FpsPolicy.Kind.HIDDEN to R.string.app_menu_hidden, FpsPolicy.Kind.PLAYING to R.string.app_menu_playing,
                FpsPolicy.Kind.SCREEN_OFF to R.string.app_menu_screen_off, FpsPolicy.Kind.HOT to R.string.app_menu_hot
            ).forEach { (kind, title) ->
                row(state.global[kind] to state.own[kind]) { fpsRow(state, kind, ctx.getString(title)) }
            }
        }
        group(R.string.app_menu_group_sound)
        toggle(AppToggle.MUTE, R.string.app_menu_sound, R.string.app_menu_mute, R.string.app_menu_sound_on)
    }

    private fun orientationRow(state: AppMenuState, landscape: Boolean): View {
        val title = ctx.getString(R.string.app_menu_orientation)
        val shown = AppMenuModel.orientation(landscape, state.lockedLandscape)
        val locked = shown.locked
        return section(title, listOf(false, true).map { l ->
            val label = ctx.getString(if (l) R.string.app_menu_landscape else R.string.app_menu_portrait)
            val desc = if (locked) "$title: $label, ${ctx.getString(R.string.app_menu_locked, label)}"
                else "$title: $label"
            Pill(label, l == shown.landscape, desc = desc, alwaysTap = locked) { listener.onOrientation(state.pkg, l) }
        }, note = ctx.getString(if (state.ownOrientation) R.string.app_menu_own else R.string.app_menu_from_app),
            origin = if (state.ownOrientation) ctx.getString(R.string.app_menu_custom) else "", locked = locked)
    }

    private fun toggleRow(pkg: String, t: AppToggle, c: ToggleChoice, labels: Triple<Int, Int, Int>): View {
        val title = ctx.getString(labels.first)
        if (!c.available) return section(title, emptyList())
        val on = ctx.getString(labels.second)
        val off = ctx.getString(labels.third)
        return section(title, listOf<Boolean?>(null, true, false).map { v ->
            val label = when (v) {
                null -> ctx.getString(R.string.app_menu_global, if (c.global) on else off)
                true -> on
                false -> off
            }
            Pill(label, v == c.own, "$title: $label", global = v == null) { listener.onToggle(pkg, t, v) }
        })
    }

    private fun scaleRow(state: AppMenuState): View {
        val title = ctx.getString(R.string.app_menu_resolution)
        return section(title, (listOf<Int?>(null) + DisplayScale.CHOICES.toList()).map { v ->
            val label = if (v == null) ctx.getString(R.string.app_menu_global, "${state.globalScale} %") else "$v %"
            Pill(label, v == state.ownScale, "$title: $label", global = v == null) { listener.onScale(state.pkg, v) }
        }, note = ctx.getString(R.string.app_menu_resolution_when))
    }

    private fun header(state: AppMenuState): View = LinearLayout(ctx).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, ctx.dp(4))
        addView(ImageView(ctx).apply {
            setImageDrawable(state.icon?.constantState?.newDrawable()?.mutate() ?: state.icon)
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
            }, LayoutParams(LayoutParams.WRAP_CONTENT, ctx.dp(48)))
        }
    }

    private fun sizeRow(pkg: String, size: PanelSize): View = section(ctx.getString(R.string.app_menu_panel_size),
        PanelSize.entries.map { s ->
            Pill(s.shortLabel, s == size, ctx.getString(R.string.app_menu_size_desc, s.shortLabel)) { listener.onPanelSize(pkg, s) }
        })

    private fun fpsRow(state: AppMenuState, kind: FpsPolicy.Kind, title: String): View {
        val global = state.global[kind] ?: kind.default
        val off = ctx.getString(R.string.app_menu_off)
        return section(title, AppMenuModel.options(kind, state.own[kind]).map { o ->
            val label = when (o.value) {
                null -> ctx.getString(R.string.app_menu_global, global.limit?.toString() ?: off)
                FpsPolicy.APP_OFF -> off
                else -> o.value.toString()
            }
            Pill(label, o.selected, "$title: $label", global = o.value == null) { listener.onPick(state.pkg, kind, o.value) }
        }, fps = true)
    }

    private class Pill(
        val label: String, val selected: Boolean, val desc: String,
        val global: Boolean = false, val enabled: Boolean = true, val alwaysTap: Boolean = false,
        val onTap: () -> Unit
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

    private var expandedRow: LinearLayout? = null
    var onResize: () -> Unit = {}
    var closing = false

    override fun onInterceptTouchEvent(event: android.view.MotionEvent): Boolean =
        closing || super.onInterceptTouchEvent(event)

    fun revealContent(fraction: Float) {
        for (i in 0 until childCount) getChildAt(i).alpha = fraction
    }

    fun fold() {
        expandedRow?.let { row ->
            while (row.childCount > 1) row.removeViewAt(1)
            row.getChildAt(0).isSelected = false
            row.getChildAt(0).contentDescription = row.tag as String
        }
        expandedRow = null
    }

    /** Keep summaries attached. Inflate the options for just the one open row. */
    private fun section(title: String, items: List<Pill>, note: String? = null, fps: Boolean = false,
                        origin: String? = null, locked: Boolean = false): View = LinearLayout(ctx).apply {
        orientation = VERTICAL
        val choice = items.firstOrNull { it.selected }
        val source = when {
            origin != null -> origin
            choice?.global == true -> ctx.getString(R.string.app_menu_inherit)
            items.any { it.global } -> ctx.getString(R.string.app_menu_custom)
            else -> ""
        }
        val raw = choice?.label?.removePrefix(ctx.getString(R.string.app_menu_global, ""))
        val value = if (fps && raw?.toIntOrNull() != null) ctx.getString(R.string.app_menu_rate, raw.toInt())
            else raw ?: ctx.getString(R.string.app_menu_unavailable)
        val color = if (source == ctx.getString(R.string.app_menu_custom)) palette.live else palette.text
        val row = this
        val lockLabel = if (locked) ctx.getString(R.string.app_menu_locked, value) else null
        val summary = listOfNotNull(title, source, value.takeIf { it.isNotEmpty() }, lockLabel)
            .filter { it.isNotEmpty() }.joinToString(", ")
        tag = ctx.getString(R.string.app_menu_open, summary)
        addView(LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ctx.dp(48)
            addView(text(title, 13f, palette.text).apply { maxLines = 3 }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            if (source.isNotEmpty()) addView(text(source, 11f, withAlpha(color, 0xD0)).apply {
                gravity = Gravity.CENTER
            }, LayoutParams(ctx.dp(64), LayoutParams.WRAP_CONTENT))
            if (locked) addView(ImageView(ctx).apply {
                setImageResource(R.drawable.ic_lock)
                setColorFilter(withAlpha(color, 0xCC))
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LayoutParams(ctx.dp(12), ctx.dp(12)).apply { marginEnd = ctx.dp(3) })
            addView(text(value, 12f, color, bold = items.isNotEmpty()).apply {
                gravity = Gravity.END
                if (source.isNotEmpty()) minimumWidth = ctx.dp(58)
            })
            if (items.isEmpty()) {
                alpha = 0.65f
                contentDescription = summary
            } else {
                addView(text("  ›", 16f, withAlpha(color, 0xAA)))
                contentDescription = row.tag as String
                isFocusable = true
                setOnClickListener {
                    if (closing) return@setOnClickListener
                    LookAndroid.tick(this, look)
                    val open = expandedRow !== row
                    fold()
                    if (open) {
                        expandedRow = row
                        isSelected = true
                        contentDescription = ctx.getString(R.string.app_menu_fold, summary)
                        row.addView(pills(items))
                        if (note != null) row.addView(text(note, 11f, withAlpha(palette.text, 0xBB)).apply { maxLines = 3 })
                        row.post {
                            if (expandedRow === row) row.requestRectangleOnScreen(
                                android.graphics.Rect(0, 0, row.width, row.height), true)
                        }
                    }
                    onResize()
                }
            }
        })
    }

    private fun pills(items: List<Pill>): View = LinearLayout(ctx).apply {
        orientation = VERTICAL
        val columns = ((this@AppMenuView.width - ctx.dp(24) + ctx.dp(2)) / ctx.dp(50)).coerceAtLeast(2)
        var line = LinearLayout(ctx)
        items.forEachIndexed { i, p ->
            if (i == 0 || items[i - 1].global || line.childCount >= columns) {
                line = LinearLayout(ctx)
                addView(line, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = ctx.dp(4)
                })
            }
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
                    if (!p.selected || p.alwaysTap) p.onTap() else { fold(); onResize() }
                }
            }
            v.minimumHeight = ctx.dp(48)
            val lp = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            if (line.isNotEmpty()) lp.marginStart = ctx.dp(2)
            line.addView(v, lp)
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
