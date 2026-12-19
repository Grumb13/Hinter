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
import android.widget.LinearLayout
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
    val ownScale: Int? = null
) {
    val hasOwn: Boolean get() = own.values.any { it != null } || ownScale != null
}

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
    }

    private var palette = Palette.graphite(true)
    private var look = LookSettings()
    private val bg = GradientDrawable()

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
        state.panelSize?.let { size -> addView(sizeRow(state.pkg, size)) }
        listOf(
            FpsPolicy.Kind.HIDDEN to R.string.app_menu_hidden,
            FpsPolicy.Kind.PLAYING to R.string.app_menu_playing,
            FpsPolicy.Kind.SCREEN_OFF to R.string.app_menu_screen_off,
            FpsPolicy.Kind.HOT to R.string.app_menu_hot
        ).forEach { (kind, title) ->
            addView(fpsRow(state, kind, ctx.getString(title)))
        }
        if (state.showScale) addView(scaleRow(state))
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
                setPadding(ctx.dp(10), ctx.dp(8), ctx.dp(4), ctx.dp(8))
                isClickable = true
                isFocusable = true
                contentDescription = ctx.getString(R.string.app_menu_reset_desc, state.label)
                setOnClickListener {
                    LookAndroid.tick(this, look)
                    listener.onReset(state.pkg)
                }
            })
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

    private class Pill(val label: String, val selected: Boolean, val wide: Boolean, val desc: String, val onTap: () -> Unit)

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

    private fun pills(items: List<Pill>): View = LinearLayout(ctx).apply {
        orientation = HORIZONTAL
        items.forEachIndexed { i, p ->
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
                setPadding(ctx.dp(2), ctx.dp(7), ctx.dp(2), ctx.dp(7))
                isClickable = true
                isFocusable = true
                isSelected = p.selected
                contentDescription = p.desc
                setOnClickListener {
                    LookAndroid.tick(this, look)
                    if (!p.selected) p.onTap()
                }
            }
            addView(v, LayoutParams(0, LayoutParams.WRAP_CONTENT, if (p.wide) 1.9f else 1f).apply {
                if (i > 0) marginStart = ctx.dp(4)
            })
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
