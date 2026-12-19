package dev.grumb13.hinter.bubble

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.withStyledAttributes
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.isVisible
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.grumb13.hinter.Prefs
import dev.grumb13.hinter.R
import dev.grumb13.hinter.model.AppItem

/**
 * The "+" panel: search, a sideways-scrolling row of favorite apps and all
 * apps. One tap starts the app in a new bubble (no preview, no extra steps);
 * a long press adds it to or removes it from the favorites.
 */
@SuppressLint("ViewConstructor", "NotifyDataSetChanged")
class AppPickerView(ctx: Context) : LinearLayout(ctx) {

    var onPick: (AppItem) -> Unit = {}
    var onSizeSelected: (PanelSize) -> Unit = {}

    private val prefs = Prefs(ctx.applicationContext)
    private var look = LookSettings()
    private var palette = Palette.graphite(LookAndroid.isNight(ctx))
    private var pickerSize = PanelSize.LARGE
    private var pickerIconSize = prefs.pickerIconSize
    private var showOnScreen = prefs.pickerShowOnScreen
    private var optionsPopup: PopupWindow? = null
    // The favorite long-press menu: dismissed with the window, or it outlives it.
    private var favMenu: PopupMenu? = null

    /** Applies look settings without rebuilding the picker or losing its query. */
    fun applyLook(s: LookSettings, p: Palette) {
        look = s
        applyPalette(p)
    }

    /** Applies the overlay palette without rebuilding the picker or losing its query. */
    fun applyPalette(p: Palette) {
        dismissMenu()
        palette = p
        setBackgroundColor(p.card)
        search.setTextColor(p.cardText)
        search.setHintTextColor(p.cardMuted)
        // A field derived from the card, not the dark tile: with a light overlay theme
        // the tile colour left the query text at roughly 1.2:1 contrast.
        val fieldColor = ColorUtils.blendARGB(p.card, p.cardText, 0.08f)
        search.background = GradientDrawable().apply {
            cornerRadius = context.dpF(8f)
            setColor(fieldColor)
            setStroke(context.dp(1), p.line)
        }
        menuBtnBg.apply {
            cornerRadius = context.dpF(8f)
            setColor(fieldColor)
            setStroke(context.dp(1), p.line)
        }
        menuBtnRipple.setColor(ColorStateList.valueOf(p.ripple))
        menuBtn.setColorFilter(p.cardText)
        clearSearchBtn.setColorFilter(p.cardMuted)
        currentCardBg.apply {
            cornerRadius = context.dpF(12f)
            setColor(ColorUtils.blendARGB(p.card, p.live, 0.14f))
            setStroke(context.dp(1), ColorUtils.setAlphaComponent(p.live, 0x66))
        }
        currentCardRipple.setColor(ColorStateList.valueOf(p.ripple))
        currentSubtitle.setTextColor(p.live)
        currentTitle.setTextColor(p.cardText)
        currentAction.setTextColor(p.live)
        message.setTextColor(p.cardMuted)
        favHint.setTextColor(p.cardMuted)
        (favSection.getChildAt(0) as? TextView)?.setTextColor(p.cardMuted)
        adapter.notifyDataSetChanged()
        favAdapter.notifyDataSetChanged()
    }

    private val search = EditText(ctx).apply {
        setBackgroundResource(R.drawable.bg_search)
        setHint(R.string.picker_search)
        setHintTextColor(ContextCompat.getColor(ctx, R.color.muted))
        setTextColor(ContextCompat.getColor(ctx, R.color.on_surface))
        textSize = 15f
        isSingleLine = true
        imeOptions = EditorInfo.IME_ACTION_DONE
        minimumHeight = ctx.dp(48)
        setPadding(ctx.dp(16), ctx.dp(10), ctx.dp(50), ctx.dp(10))
    }

    private val clearSearchBtn = ImageView(ctx).apply {
        setImageResource(R.drawable.ic_close)
        setColorFilter(palette.cardMuted)
        scaleType = ImageView.ScaleType.FIT_CENTER
        // 1.7.0 (U6): 48 dp touch target; the padding keeps the glyph the same size (18 dp).
        val pad = ctx.dp(15)
        setPadding(pad, pad, pad, pad)
        contentDescription = ctx.getString(R.string.picker_clear_search)
        isClickable = true
        isFocusable = true
        visibility = GONE
        setOnClickListener {
            LookAndroid.tick(this, look)
            search.setText("")
        }
    }

    private val searchBox = FrameLayout(ctx).apply {
        addView(search, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(clearSearchBtn, FrameLayout.LayoutParams(ctx.dp(48), ctx.dp(48), Gravity.END or Gravity.CENTER_VERTICAL))
    }

    private val menuBtnBg = GradientDrawable().apply {
        cornerRadius = ctx.dpF(8f)
        setColor(ColorUtils.blendARGB(palette.card, palette.cardText, 0.08f))
        setStroke(ctx.dp(1), palette.line)
    }
    private val menuBtnRipple = RippleDrawable(ColorStateList.valueOf(palette.ripple), menuBtnBg, null)
    private val menuBtn = ImageView(ctx).apply {
        setImageResource(R.drawable.ic_picker_tune)
        setColorFilter(palette.cardText)
        scaleType = ImageView.ScaleType.FIT_CENTER
        // 1.7.0 (U6): 48 dp touch target; the padding keeps the glyph the same size (22 dp).
        val pad = ctx.dp(13)
        setPadding(pad, pad, pad, pad)
        background = menuBtnRipple
        isClickable = true
        isFocusable = true
        contentDescription = ctx.getString(R.string.picker_menu_options)
        tooltipText = contentDescription
        setOnClickListener {
            LookAndroid.tick(this, look)
            toggleOptionsMenu()
        }
    }
    private val searchRow = LinearLayout(ctx).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(searchBox, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(menuBtn, LayoutParams(ctx.dp(48), ctx.dp(48)).apply { marginStart = ctx.dp(8) })
    }

    // ---- 1-tap "On screen now" quick-add row ---------------------------------

    private var currentApp: AppItem? = null
    private val currentCardBg = GradientDrawable().apply {
        cornerRadius = ctx.dpF(12f)
        setColor(ColorUtils.blendARGB(palette.card, palette.live, 0.14f))
        setStroke(ctx.dp(1), ColorUtils.setAlphaComponent(palette.live, 0x66))
    }
    private val currentCardRipple = RippleDrawable(ColorStateList.valueOf(palette.ripple), currentCardBg, null)
    private val currentIcon = ImageView(ctx).apply {
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }
        clipToOutline = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val currentSubtitle = TextView(ctx).apply {
        setText(R.string.picker_on_screen_now)
        textSize = 11f
        typeface = Typeface.DEFAULT_BOLD
        isAllCaps = true
        letterSpacing = 0.06f
        setTextColor(palette.live)
    }
    private val currentTitle = TextView(ctx).apply {
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(palette.cardText)
    }
    private val currentAction = TextView(ctx).apply {
        setText(R.string.picker_quick_add)
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(palette.live)
    }
    private val currentCard = LinearLayout(ctx).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = currentCardRipple
        setPadding(ctx.dp(12), ctx.dp(8), ctx.dp(14), ctx.dp(8))
        minimumHeight = ctx.dp(54)
        isClickable = true
        isFocusable = true
        visibility = GONE
        addView(currentIcon, LayoutParams(ctx.dp(36), ctx.dp(36)))
        val textCol = LinearLayout(ctx).apply {
            orientation = VERTICAL
            addView(currentSubtitle)
            addView(currentTitle)
        }
        addView(textCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ctx.dp(10) })
        addView(currentAction, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = ctx.dp(8) })
        setOnClickListener {
            val item = currentApp ?: return@setOnClickListener
            LookAndroid.tick(this, look)
            hideKeyboard()
            onPick(item)
        }
    }

    private val loadingSpinner = ProgressBar(ctx).apply {
        isIndeterminate = true
        visibility = GONE
    }
    private val message = TextView(ctx).apply {
        setTextColor(ContextCompat.getColor(ctx, R.color.muted))
        textSize = 14f
        gravity = Gravity.CENTER
        setPadding(ctx.dp(16), ctx.dp(12), ctx.dp(16), ctx.dp(12))
    }
    private val messageBox = LinearLayout(ctx).apply {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(ctx.dp(16), ctx.dp(24), ctx.dp(16), ctx.dp(24))
        visibility = GONE
        addView(loadingSpinner, LayoutParams(ctx.dp(28), ctx.dp(28)))
        addView(message, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    // ---- favorites row (fixed above the grid) --------------------------------

    private val favHint = TextView(ctx).apply {
        setText(R.string.picker_fav_hint)
        setTextColor(ContextCompat.getColor(ctx, R.color.muted))
        textSize = 12f
        setPadding(ctx.dp(4), 0, ctx.dp(4), ctx.dp(4))
    }
    private val favAdapter = FavoritesAdapter()
    private val favRow = RecyclerView(ctx).apply {
        layoutManager = LinearLayoutManager(ctx, LinearLayoutManager.HORIZONTAL, false)
        adapter = this@AppPickerView.favAdapter
        overScrollMode = OVER_SCROLL_NEVER
    }
    private val favSection = LinearLayout(ctx).apply {
        orientation = VERTICAL
        visibility = GONE
        addView(headerView(ctx).apply { setText(R.string.picker_favorites) })
        addView(favHint, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(favRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    // ---- all apps grid ---------------------------------------------------------

    private val baseListBottomPad = ctx.dp(16)
    private var imeBottomInset = 0
    private val adapter = PickerAdapter()
    private val gridManager = GridLayoutManager(ctx, DEFAULT_COLUMNS).apply {
        spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int) =
                if (this@AppPickerView.adapter.rows.getOrNull(position) is Row.Header) spanCount else 1
        }
    }
    private val list = RecyclerView(ctx).apply {
        layoutManager = gridManager
        adapter = this@AppPickerView.adapter
        clipToPadding = false
        setPadding(0, 0, 0, baseListBottomPad)
    }

    private class IndexedApp(
        val item: AppItem,
        val nameLower: String,
        val pkgLower: String
    )

    private var all: List<AppItem> = emptyList()
    private var allIndexed: List<IndexedApp> = emptyList()
    private var allByPkg: Map<String, AppItem> = emptyMap()

    init {
        orientation = VERTICAL
        setPadding(ctx.dp(14), ctx.dp(14), ctx.dp(14), 0)
        addView(searchRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(currentCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dp(10) })
        addView(favSection, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(messageBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(list, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = ctx.dp(4) })
        setPanelSize(pickerSize)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                clearSearchBtn.visibility = if (s.isNullOrEmpty()) GONE else VISIBLE
                rebuild()
            }
        })
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw) post { updateSpanCount(width) }
    }

    override fun onDetachedFromWindow() {
        dismissMenu()
        super.onDetachedFromWindow()
    }

    private fun iconDpFor(size: IconSize): Int = when (size) {
        IconSize.S -> 38
        IconSize.M -> 48
        IconSize.L -> 58
    }

    private fun cellDpFor(size: IconSize): Int = when (size) {
        IconSize.S -> 64
        IconSize.M -> 76
        IconSize.L -> 92
    }

    private fun updateSpanCount(totalWidth: Int) {
        val availW = (totalWidth - paddingLeft - paddingRight).coerceAtLeast(0)
        if (availW <= 0) return
        val cols = (availW / context.dp(cellDpFor(pickerIconSize))).coerceIn(2, 8)
        if (gridManager.spanCount != cols) {
            gridManager.spanCount = cols
            list.requestLayout()
        }
    }

    /** Closes the picker options dropdown and the favorite menu if showing (before the window goes). */
    fun dismissMenu() {
        favMenu?.let { m ->
            favMenu = null
            try {
                m.dismiss()
            } catch (_: Exception) {
            }
        }
        val p = optionsPopup ?: return
        optionsPopup = null
        try {
            if (p.isShowing) p.dismiss()
        } catch (_: Exception) {
        }
    }

    private fun toggleOptionsMenu() {
        if (optionsPopup?.isShowing == true) {
            dismissMenu()
            return
        }
        hideKeyboard()
        val c = context
        val surfaceColor = ColorUtils.blendARGB(palette.card, palette.cardText, 0.06f)
        val containerBg = GradientDrawable().apply {
            cornerRadius = c.dpF(16f)
            setColor(surfaceColor)
            setStroke(c.dp(1), palette.line)
        }
        val panel = LinearLayout(c).apply {
            orientation = VERTICAL
            background = containerBg
            setPadding(c.dp(14), c.dp(12), c.dp(14), c.dp(12))
        }

        fun makeSegmentRow(
            labelRes: Int,
            labels: List<String>,
            initialIndex: Int,
            onChoose: (Int) -> Unit
        ) {
            val row = LinearLayout(c).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, c.dp(4), 0, c.dp(4))
            }
            val label = TextView(c).apply {
                setText(labelRes)
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(palette.cardText)
            }
            row.addView(label, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            val groupBg = GradientDrawable().apply {
                cornerRadius = c.dpF(14f)
                setColor(ColorUtils.blendARGB(palette.card, palette.cardText, 0.12f))
            }
            val group = LinearLayout(c).apply {
                orientation = HORIZONTAL
                background = groupBg
                setPadding(c.dp(2), c.dp(2), c.dp(2), c.dp(2))
            }
            val buttons = ArrayList<TextView>()
            fun styleButtons(selectedIdx: Int) {
                buttons.forEachIndexed { idx, tv ->
                    val active = idx == selectedIdx
                    tv.background = GradientDrawable().apply {
                        cornerRadius = c.dpF(12f)
                        setColor(if (active) palette.accent else Color.TRANSPARENT)
                    }
                    tv.setTextColor(if (active) palette.ink else palette.cardMuted)
                }
            }
            labels.forEachIndexed { idx, text ->
                val btn = TextView(c).apply {
                    this.text = text
                    setCappedSpSize(12f)
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        LookAndroid.tick(this, look)
                        styleButtons(idx)
                        onChoose(idx)
                    }
                }
                buttons += btn
                // 1.7.0 (U6): 48 x 48 dp touch target (was 32 x 28).
                group.addView(btn, LayoutParams(c.dp(48), c.dp(48)))
            }
            styleButtons(initialIndex)
            row.addView(group, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = c.dp(10) })
            panel.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

        // 1. Panel size (S / M / L)
        val panelSizes = PanelSize.entries
        makeSegmentRow(
            R.string.picker_menu_panel_size,
            panelSizes.map { it.shortLabel },
            panelSizes.indexOf(pickerSize).coerceAtLeast(0)
        ) { idx ->
            val chosen = panelSizes[idx]
            if (chosen != pickerSize) {
                pickerSize = chosen
                dismissMenu()
                onSizeSelected(chosen)
            }
        }

        // 2. Icon size (S / M / L)
        val iconSizes = IconSize.entries
        makeSegmentRow(
            R.string.picker_menu_icon_size,
            listOf(c.getString(R.string.size_small_short), c.getString(R.string.size_medium_short), c.getString(R.string.size_large_short)),
            iconSizes.indexOf(pickerIconSize).coerceAtLeast(0)
        ) { idx ->
            val chosen = iconSizes[idx]
            if (chosen != pickerIconSize) {
                pickerIconSize = chosen
                prefs.pickerIconSize = chosen
                updateSpanCount(width)
                favAdapter.notifyDataSetChanged()
                adapter.notifyDataSetChanged()
            }
        }

        // Divider
        panel.addView(View(c).apply {
            setBackgroundColor(palette.line)
        }, LayoutParams(LayoutParams.MATCH_PARENT, c.dp(1)).apply {
            topMargin = c.dp(8)
            bottomMargin = c.dp(8)
        })

        // 3. Toggle "On screen now" banner
        val toggleRow = LinearLayout(c).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, c.dp(4), 0, c.dp(4))
            isClickable = true
            isFocusable = true
        }
        val toggleLabel = TextView(c).apply {
            setText(R.string.picker_menu_show_on_screen)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.cardText)
        }
        val togglePill = TextView(c).apply {
            setCappedSpSize(11f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(c.dp(10), c.dp(4), c.dp(10), c.dp(4))
        }
        fun styleToggle() {
            togglePill.text = c.getString(if (showOnScreen) R.string.bubble_awake_on else R.string.bubble_awake_off)
            togglePill.background = GradientDrawable().apply {
                cornerRadius = c.dpF(12f)
                setColor(if (showOnScreen) palette.accent else ColorUtils.blendARGB(palette.card, palette.cardText, 0.14f))
            }
            togglePill.setTextColor(if (showOnScreen) palette.ink else palette.cardMuted)
        }
        styleToggle()
        toggleRow.addView(toggleLabel, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        toggleRow.addView(togglePill, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = c.dp(10) })
        toggleRow.setOnClickListener {
            LookAndroid.tick(it, look)
            showOnScreen = !showOnScreen
            prefs.pickerShowOnScreen = showOnScreen
            styleToggle()
            updateCurrentCardVisibility()
        }
        // 1.7.0 (U6): the whole row was ~28 dp tall - now a 48 dp touch target (the pill looks the same).
        panel.addView(toggleRow, LayoutParams(LayoutParams.MATCH_PARENT, c.dp(48)))

        val availW = if (width > 0) width - c.dp(16) else c.dp(240)
        // 1.7.0 (U6): room for the 48 dp segment buttons without wrapping the row labels.
        val popupW = availW.coerceIn(c.dp(180), c.dp(280))
        val popup = PopupWindow(panel, popupW, LayoutParams.WRAP_CONTENT, true).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
            elevation = c.dpF(12f)
            setOnDismissListener {
                if (optionsPopup === this) optionsPopup = null
            }
        }
        optionsPopup = popup
        val xOff = if (layoutDirection == LAYOUT_DIRECTION_RTL) 0 else menuBtn.width - popupW
        try {
            popup.showAsDropDown(menuBtn, xOff, c.dp(6))
        } catch (_: Exception) {
            optionsPopup = null
        }
    }

    /** Adds the IME bottom inset to the grid's bottom padding while the keyboard is open. */
    fun setImeBottomInset(px: Int) {
        val clamped = px.coerceAtLeast(0)
        if (imeBottomInset == clamped) return
        imeBottomInset = clamped
        list.setPadding(0, 0, 0, baseListBottomPad + clamped)
    }

    /** Updates the remembered picker panel size (shown inside the options dropdown). */
    fun setPanelSize(size: PanelSize) {
        pickerSize = size
    }

    /** Shows a 1-tap "On screen now" quick-add banner for the main screen's current app. */
    fun setCurrentApp(item: AppItem?) {
        currentApp = item
        if (item != null) {
            currentIcon.setImageDrawable(item.image)
            currentTitle.text = item.appName
            currentCard.contentDescription = context.getString(R.string.picker_on_screen_now_desc, item.appName)
        }
        updateCurrentCardVisibility()
    }

    private fun updateCurrentCardVisibility() {
        val q = search.text?.toString()?.trim().orEmpty()
        currentCard.isVisible = showOnScreen && searchRow.isVisible && q.isEmpty() && currentApp != null
    }

    fun showLoading() {
        dismissMenu()
        pickerIconSize = prefs.pickerIconSize
        showOnScreen = prefs.pickerShowOnScreen
        updateSpanCount(width)
        searchRow.visibility = VISIBLE
        currentApp = null
        currentCard.visibility = GONE
        all = emptyList()
        allIndexed = emptyList()
        allByPkg = emptyMap()
        favSection.visibility = GONE
        search.setText("")
        showMessage(context.getString(R.string.picker_loading), loading = true)
        adapter.rows = emptyList()
        adapter.notifyDataSetChanged()
    }

    /** The bubble already holds the maximum number of apps. */
    fun showFull() {
        dismissMenu()
        searchRow.visibility = GONE
        currentApp = null
        currentCard.visibility = GONE
        favSection.visibility = GONE
        adapter.rows = emptyList()
        adapter.notifyDataSetChanged()
        showMessage(context.getString(R.string.picker_full), loading = false)
    }

    /** [all] = every app that can be added (already sorted, without the bubble's own apps). */
    fun setApps(all: List<AppItem>) {
        this.all = all
        this.allIndexed = all.map {
            IndexedApp(it, it.appName.lowercase(), it.packageName.lowercase())
        }
        this.allByPkg = all.associateBy { it.packageName }
        rebuild()
    }

    fun hideKeyboard() {
        val imm = context.getSystemService(InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(search.windowToken, 0)
        search.clearFocus()
    }

    private fun showMessage(text: String?, loading: Boolean = false) {
        message.text = text
        loadingSpinner.visibility = if (loading) VISIBLE else GONE
        messageBox.visibility = if (text == null) GONE else VISIBLE
    }

    private fun rebuild() {
        if (searchRow.visibility != VISIBLE) return
        updateCurrentCardVisibility()
        val q = search.text?.toString()?.trim()?.lowercase().orEmpty()
        val rows = ArrayList<Row>()
        if (q.isEmpty()) {
            if (all.isNotEmpty()) {
                rows += Row.Header(context.getString(R.string.picker_all))
                all.forEach { rows += Row.App(it) }
            }
        } else {
            allIndexed.forEach { entry ->
                if (entry.nameLower.contains(q) || entry.pkgLower.contains(q)) {
                    rows += Row.App(entry.item)
                }
            }
        }
        adapter.rows = rows
        adapter.notifyDataSetChanged()

        // Favorites are hidden while filtering, so skip rebuilding them on every keystroke.
        if (q.isEmpty() && all.isNotEmpty()) {
            val favs = prefs.favoritePackages.mapNotNull { allByPkg[it] }
            favAdapter.items = favs
            favAdapter.notifyDataSetChanged()
            favSection.visibility = VISIBLE
            favRow.visibility = if (favs.isEmpty()) GONE else VISIBLE
            favHint.visibility = if (favs.isEmpty()) VISIBLE else GONE
        } else {
            favSection.visibility = GONE
        }

        when {
            rows.isEmpty() && q.isNotEmpty() -> showMessage(context.getString(R.string.picker_empty_result), loading = false)
            rows.isEmpty() && all.isEmpty() -> showMessage(context.getString(R.string.picker_loading), loading = true)
            else -> showMessage(null, loading = false)
        }
    }

    /** Long press: add to / remove from the favorites row. */
    private fun showFavoriteMenu(anchor: View, item: AppItem) {
        val isFavorite = item.packageName in prefs.favoritePackages
        try {
            favMenu?.dismiss()
            favMenu = PopupMenu(context, anchor).apply {
                menu.add(if (isFavorite) R.string.picker_fav_remove else R.string.picker_fav_add)
                setOnMenuItemClickListener {
                    prefs.toggleFavorite(item.packageName)
                    rebuild()
                    true
                }
                setOnDismissListener { if (favMenu === it) favMenu = null }
                show()
            }
        } catch (_: Exception) {
            // No menu from this window: toggle directly - the row shows the change.
            prefs.toggleFavorite(item.packageName)
            rebuild()
        }
    }

    private fun headerView(c: Context) = TextView(c).apply {
        setTextColor(palette.cardMuted)
        textSize = 11f
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.08f
        isAllCaps = true
        setPadding(c.dp(4), c.dp(14), 0, c.dp(6))
    }

    private sealed class Row {
        class Header(val text: String) : Row()
        class App(val item: AppItem) : Row()
    }

    private inner class PickerAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        var rows: List<Row> = emptyList()

        init {
            setHasStableIds(true)
        }

        override fun getItemId(position: Int): Long = when (val row = rows[position]) {
            is Row.Header -> -1L - row.text.hashCode().toLong()
            is Row.App -> row.item.packageName.hashCode().toLong() and 0xFFFFFFFFL
        }

        override fun getItemViewType(position: Int) = if (rows[position] is Row.Header) 0 else 1
        override fun getItemCount() = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val c = parent.context
            return if (viewType == 0) {
                val tv = headerView(c).apply {
                    layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT)
                }
                object : RecyclerView.ViewHolder(tv) {}
            } else {
                AppHolder(c, RecyclerView.LayoutParams.MATCH_PARENT)
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = rows[position]) {
                is Row.Header -> (holder.itemView as TextView).apply {
                    text = row.text
                    setTextColor(palette.cardMuted)
                }
                is Row.App -> (holder as AppHolder).bind(row.item)
            }
        }
    }

    private inner class FavoritesAdapter : RecyclerView.Adapter<AppHolder>() {
        var items: List<AppItem> = emptyList()

        init {
            setHasStableIds(true)
        }

        override fun getItemId(position: Int): Long =
            items[position].packageName.hashCode().toLong() and 0xFFFFFFFFL

        override fun getItemCount() = items.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            AppHolder(parent.context, parent.context.dp(cellDpFor(pickerIconSize)), fixedWidth = true)

        override fun onBindViewHolder(holder: AppHolder, position: Int) = holder.bind(items[position])
    }

    /** One app: round icon and name. [itemWidth] = MATCH_PARENT in the grid, fixed in the row. */
    private inner class AppHolder(
        c: Context,
        itemWidth: Int,
        private val fixedWidth: Boolean = false
    ) : RecyclerView.ViewHolder(LinearLayout(c)) {
        private var boundItem: AppItem? = null
        private val icon = ImageView(c).apply {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            clipToOutline = true
        }
        private val name = TextView(c).apply {
            setTextColor(palette.cardText)
            textSize = 11f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
        }

        init {
            (itemView as LinearLayout).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(c.dp(4), c.dp(8), c.dp(4), c.dp(8))
                isClickable = true
                isFocusable = true
                isLongClickable = true
                c.withStyledAttributes(attrs = intArrayOf(android.R.attr.selectableItemBackgroundBorderless)) {
                    background = getDrawable(0)
                }
                layoutParams = RecyclerView.LayoutParams(itemWidth, RecyclerView.LayoutParams.WRAP_CONTENT)
                val iconPx = c.dp(iconDpFor(pickerIconSize))
                addView(icon, LayoutParams(iconPx, iconPx))
                addView(name, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(6) })
                setOnClickListener {
                    val item = boundItem ?: return@setOnClickListener
                    LookAndroid.tick(it, look)
                    hideKeyboard()
                    onPick(item)
                }
                setOnLongClickListener {
                    val item = boundItem ?: return@setOnLongClickListener false
                    LookAndroid.tick(it, look)
                    showFavoriteMenu(it, item)
                    true
                }
            }
        }

        fun bind(item: AppItem) {
            boundItem = item
            val iconPx = itemView.context.dp(iconDpFor(pickerIconSize))
            (icon.layoutParams as? LayoutParams)?.let { lp ->
                if (lp.width != iconPx || lp.height != iconPx) {
                    lp.width = iconPx
                    lp.height = iconPx
                    icon.layoutParams = lp
                }
            }
            if (fixedWidth) {
                val cellPx = itemView.context.dp(cellDpFor(pickerIconSize))
                (itemView.layoutParams as? RecyclerView.LayoutParams)?.let { lp ->
                    if (lp.width != cellPx) {
                        lp.width = cellPx
                        itemView.layoutParams = lp
                    }
                }
            }
            icon.setImageDrawable(item.image)
            name.text = item.appName
            name.textSize = when (pickerIconSize) {
                IconSize.S -> 10f
                IconSize.M -> 11f
                IconSize.L -> 12f
            }
            // Holders are reused, so a live theme change must recolour the name here.
            name.setTextColor(palette.cardText)
            itemView.contentDescription = item.appName
        }
    }

    private companion object {
        const val DEFAULT_COLUMNS = 4
    }
}
