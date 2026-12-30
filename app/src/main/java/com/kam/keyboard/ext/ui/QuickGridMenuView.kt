package com.kam.keyboard.ext.ui

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.kam.keyboard.ext.theme.KamTypography
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.keyboard.internal.KeyboardIconsSet
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.common.Constants.Separators
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.createPrefKeyForBooleanSettings
import helium314.keyboard.latin.utils.FoldableUtils
import helium314.keyboard.latin.utils.ResourceUtils
import helium314.keyboard.latin.utils.ToolbarKey
import helium314.keyboard.latin.utils.defaultPinnedToolbarPref
import helium314.keyboard.latin.utils.defaultToolbarPref
import helium314.keyboard.latin.utils.getPinnedToolbarKeys
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.settings.SettingsActivity
import helium314.keyboard.settings.SettingsDestination
import kotlin.math.roundToInt

/**
 * Minimal 4-Column × 2-Row Quick Grid Menu overlaying the keyboard body:
 * [Settings, Languages, Layouts, Themes, Resize, Modes, Incognito, Reorder]
 *
 * - `Resize` opens a translucent live interactive resize frame directly over the visible keyboard,
 *   writing to the exact boolean-suffixed `PREF_KEYBOARD_HEIGHT_SCALE_PREFIX` key read by `Settings.readHeightScale`.
 * - `Reorder` opens an instant in-keyboard live Toolbar Icon Reorder & Pin panel (updating the top
 *   toolbar immediately without leaving the current app, plus a shortcut to full Toolbar settings).
 */
class QuickGridMenuView(
    context: Context,
    private val latinIME: LatinIME,
    private val onDismiss: () -> Unit
) : LinearLayout(context) {

    private val colors = Settings.getValues().mColors
    private val bgColor = colors.get(ColorType.MAIN_BACKGROUND)
    private val cardColor = colors.get(ColorType.KEY_BACKGROUND)
    private val textColor = colors.get(ColorType.KEY_TEXT)
    private val accentColor = colors.get(ColorType.ACTION_KEY_BACKGROUND)

    private lateinit var grid: GridLayout
    private var subPanel: View? = null

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true

        showMainGrid()
    }

    private fun updateContainerFrame(translucentResizeMode: Boolean) {
        val kbHeight = ResourceUtils.getKeyboardHeight(resources, Settings.getValues()).coerceAtLeast(dp(190))
        if (translucentResizeMode) {
            background = GradientDrawable().apply {
                // Translucent tint + crisp accent border so user sees the real keyboard keys resizing live underneath!
                setColor(Color.argb(65, 15, 23, 42))
                setStroke(dp(2), accentColor)
                cornerRadius = dp(10).toFloat()
            }
            gravity = Gravity.BOTTOM
            setPadding(dp(10), dp(8), dp(10), dp(10))
        } else {
            setBackgroundColor(bgColor)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val currentLp = layoutParams
        if (currentLp is FrameLayout.LayoutParams) {
            currentLp.width = ViewGroup.LayoutParams.MATCH_PARENT
            currentLp.height = kbHeight
            currentLp.gravity = Gravity.BOTTOM
            layoutParams = currentLp
        } else {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                kbHeight,
                Gravity.BOTTOM
            )
        }
    }

    private fun showMainGrid() {
        removeAllViews()
        subPanel = null
        updateContainerFrame(translucentResizeMode = false)

        grid = GridLayout(context).apply {
            columnCount = 4
            rowCount = 2
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
        }

        val isIncognito = context.prefs().getBoolean(
            Settings.PREF_ALWAYS_INCOGNITO_MODE,
            Defaults.PREF_ALWAYS_INCOGNITO_MODE
        )

        data class MenuAction(
            val titleRes: Int,
            val iconRes: Int,
            val active: Boolean = false,
            val onClick: () -> Unit
        )

        val items = listOf(
            MenuAction(R.string.kam_menu_settings, R.drawable.sym_keyboard_settings_rounded) {
                onDismiss()
                openSettingsDestination(SettingsDestination.Settings)
            },
            MenuAction(R.string.kam_menu_languages, R.drawable.ic_settings_languages) {
                onDismiss()
                openSettingsDestination(SettingsDestination.Languages)
            },
            MenuAction(R.string.kam_menu_layouts, R.drawable.ic_settings_layout) {
                onDismiss()
                openSettingsDestination(SettingsDestination.Layouts)
            },
            MenuAction(R.string.kam_menu_themes, R.drawable.ic_settings_appearance) {
                enterSamsungThemePickerMode()
            },
            MenuAction(R.string.kam_menu_resize, R.drawable.ic_arrow_horizontal_rounded) {
                enterLiveResizeMode()
            },
            MenuAction(R.string.kam_menu_modes, R.drawable.sym_keyboard_start_onehanded_rounded) {
                toggleModesSubpanel()
            },
            MenuAction(R.string.kam_menu_incognito, R.drawable.sym_keyboard_incognito_lxx, active = isIncognito) {
                onDismiss()
                latinIME.mKeyboardActionListener.onCodeInput(
                    KeyCode.TOGGLE_INCOGNITO_MODE,
                    Constants.NOT_A_COORDINATE,
                    Constants.NOT_A_COORDINATE,
                    false
                )
            },
            MenuAction(R.string.kam_menu_reorder, R.drawable.ic_settings_toolbar) {
                enterLiveToolbarReorderMode()
            }
        )

        items.forEachIndexed { idx, item ->
            val cell = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(if (item.active) accentColor else cardColor)
                }
                setPadding(dp(6), dp(8), dp(6), dp(8))
                setOnClickListener { item.onClick() }
            }

            val icon = ImageView(context).apply {
                val drawable = ContextCompat.getDrawable(context, item.iconRes)?.mutate()
                drawable?.setTint(if (item.active) Color.WHITE else textColor)
                setImageDrawable(drawable)
                layoutParams = LayoutParams(dp(24), dp(24))
            }

            val label = TextView(context).apply {
                val str = context.getString(item.titleRes)
                text = str
                setTextColor(if (item.active) Color.WHITE else textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = KamTypography.resolve(str, KamTypography.getInter(context))
                gravity = Gravity.CENTER
                maxLines = 1
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(6)
                }
            }

            cell.addView(icon)
            cell.addView(label)

            val glParams = GridLayout.LayoutParams(
                GridLayout.spec(idx / 4, 1f),
                GridLayout.spec(idx % 4, 1f)
            ).apply {
                width = 0
                height = 0
                val m = dp(5)
                setMargins(m, m, m, m)
            }
            grid.addView(cell, glParams)
        }

        addView(grid)
    }

    private fun openSettingsDestination(dest: String) {
        SettingsDestination.navigateTo(dest)
        val intent = Intent(context, SettingsActivity::class.java).apply {
            putExtra(SettingsActivity.EXTRA_START_DESTINATION, dest)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        runCatching { context.startActivity(intent) }
    }

    private fun applySelectedTheme(themeId: String) {
        val prefs = context.prefs()
        prefs.edit {
            // Disable automatic Day/Night override when explicitly picking a theme or High Contrast preset
            putBoolean(Settings.PREF_THEME_DAY_NIGHT, false)
            putString(Settings.PREF_THEME_COLORS, themeId)
            putString(Settings.PREF_THEME_COLORS_NIGHT, themeId)
            putBoolean(Settings.PREF_THEME_KEY_BORDERS, true)
        }
        KeyboardSwitcher.getInstance().setThemeNeedsReload()
        KeyboardSwitcher.getInstance().updateKeyboardTheme(context)
        KeyboardSwitcher.getInstance().reloadMainKeyboard()
    }

    /**
     * 2-Column Visual Mini-Keyboard Theme Gallery + Separated High Contrast Switch:
     * Turning High Contrast ON dims & disables Standard themes; turning High Contrast OFF
     * automatically restores the user's selected Standard theme.
     */
    private fun enterSamsungThemePickerMode() {
        removeAllViews()
        subPanel = null
        updateContainerFrame(translucentResizeMode = false)

        val hcOn = com.kam.keyboard.ext.theme.KamThemeManager.isHighContrastEnabled(context)
        val selNormal = com.kam.keyboard.ext.theme.KamThemeManager.getSelectedNormalTheme(context)
        val selHc = com.kam.keyboard.ext.theme.KamThemeManager.getSelectedHighContrastTheme(context)

        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            }
        }
        val backBtn = TextView(context).apply {
            text = "← " + context.getString(R.string.quick_menu)
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(cardColor)
            }
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setOnClickListener { showMainGrid() }
        }
        val titleTv = TextView(context).apply {
            text = context.getString(R.string.kam_menu_themes)
            gravity = Gravity.CENTER
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        val moreBtn = TextView(context).apply {
            text = "⚙"
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(cardColor)
            }
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setOnClickListener {
                onDismiss()
                openSettingsDestination(SettingsDestination.Appearance)
            }
        }
        headerRow.addView(backBtn)
        headerRow.addView(titleTv)
        headerRow.addView(moreBtn)
        addView(headerRow)

        val scroll = android.widget.ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val contentCol = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }

        fun buildTwoColumnCards(
            specs: List<com.kam.keyboard.ext.theme.KamThemeManager.ThemeCardSpec>,
            selectedId: String,
            enabled: Boolean,
            onPick: (String) -> Unit
        ): LinearLayout {
            val container = LinearLayout(context).apply {
                orientation = VERTICAL
                alpha = if (enabled) 1f else 0.40f
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            }
            specs.chunked(2).forEach { pair ->
                val row = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(8)
                    }
                }
                pair.forEachIndexed { cIdx, spec ->
                    val isSel = spec.id == selectedId
                    val cell = LinearLayout(context).apply {
                        orientation = VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (cIdx == 0) rightMargin = dp(4) else leftMargin = dp(4)
                        }
                        if (enabled) {
                            setOnClickListener { onPick(spec.id) }
                        }
                    }
                    val thumb = com.kam.keyboard.ext.theme.KamThemeManager.MiniKeyboardThumbnailView(
                        context, spec, isSel
                    ).apply {
                        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(66))
                    }
                    val nameLabel = TextView(context).apply {
                        val str = context.getString(spec.titleRes)
                        text = if (isSel) "✓ $str" else str
                        setTextColor(if (isSel) Color.parseColor("#3B82F6") else textColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        typeface = KamTypography.resolve(str, if (isSel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT)
                        gravity = Gravity.CENTER
                        maxLines = 1
                        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            topMargin = dp(3)
                        }
                    }
                    cell.addView(thumb)
                    cell.addView(nameLabel)
                    row.addView(cell)
                }
                if (pair.size == 1) {
                    row.addView(View(context).apply {
                        layoutParams = LayoutParams(0, 1, 1f).apply { leftMargin = dp(4) }
                    })
                }
                container.addView(row)
            }
            return container
        }

        // High Contrast quick switch bar at top so user can toggle HC / Standard with 1 tap
        val hcToggleBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(cardColor)
                setStroke(dp(1), if (hcOn) Color.parseColor("#3B82F6") else Color.TRANSPARENT)
            }
            setPadding(dp(10), dp(7), dp(10), dp(7))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
            setOnClickListener {
                com.kam.keyboard.ext.theme.KamThemeManager.setHighContrastEnabled(context, !hcOn)
                onDismiss()
            }
        }
        val hcTitleTv = TextView(context).apply {
            text = context.getString(R.string.kam_hc_section_title)
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        val hcBadgeTv = TextView(context).apply {
            text = if (hcOn) "ON" else "OFF"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                cornerRadius = dp(99).toFloat()
                setColor(if (hcOn) Color.parseColor("#3B82F6") else Color.parseColor("#64748B"))
            }
            setPadding(dp(10), dp(3), dp(10), dp(3))
        }
        hcToggleBar.addView(hcTitleTv)
        hcToggleBar.addView(hcBadgeTv)
        contentCol.addView(hcToggleBar)

        // Section 1: Standard Themes (2 columns)
        val stdHeader = TextView(context).apply {
            text = context.getString(R.string.kam_themes_standard_title)
            setTextColor(textColor)
            alpha = if (!hcOn) 0.9f else 0.45f
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(5)
            }
        }
        contentCol.addView(stdHeader)
        contentCol.addView(
            buildTwoColumnCards(
                specs = com.kam.keyboard.ext.theme.KamThemeManager.getStandardThemes(),
                selectedId = selNormal,
                enabled = !hcOn
            ) { id ->
                com.kam.keyboard.ext.theme.KamThemeManager.selectNormalTheme(context, id)
                onDismiss()
            }
        )

        // Section 2: High Contrast Themes (2 columns)
        val hcHeader = TextView(context).apply {
            text = context.getString(R.string.kam_hc_section_title)
            setTextColor(textColor)
            alpha = if (hcOn) 0.95f else 0.45f
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
                bottomMargin = dp(5)
            }
        }
        contentCol.addView(hcHeader)
        contentCol.addView(
            buildTwoColumnCards(
                specs = com.kam.keyboard.ext.theme.KamThemeManager.getHighContrastThemes(),
                selectedId = selHc,
                enabled = hcOn
            ) { id ->
                com.kam.keyboard.ext.theme.KamThemeManager.selectHighContrastTheme(context, id)
                onDismiss()
            }
        )

        scroll.addView(contentCol)
        addView(scroll)
    }

    /**
     * Interactive Live Keyboard Height Resizer:
     * Uses exact `createPrefKeyForBooleanSettings(Settings.PREF_KEYBOARD_HEIGHT_SCALE_PREFIX, idx, 2)`
     * matching `Settings.readHeightScale`, and reveals the real keyboard behind a translucent frame!
     */
    private fun enterLiveResizeMode() {
        removeAllViews()
        subPanel = null
        updateContainerFrame(translucentResizeMode = true)

        val prefs = context.prefs()
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val isFolded = FoldableUtils.isFolded
        val idx = (if (isLandscape) 1 else 0) + (if (isFolded) 2 else 0)
        val prefKey = createPrefKeyForBooleanSettings(Settings.PREF_KEYBOARD_HEIGHT_SCALE_PREFIX, idx, 2)
        var curScale = Settings.readHeightScale(prefs, isLandscape, isFolded).coerceIn(0.75f, 1.35f)

        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(cardColor)
                setStroke(dp(1), accentColor)
            }
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }

        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }

        val titleTv = TextView(context).apply {
            text = "تنظیم ارتفاع کیبورد: ${(curScale * 100).roundToInt()}%"
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }

        val doneBtn = TextView(context).apply {
            text = "✓ تأیید"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(accentColor)
            }
            setPadding(dp(12), dp(5), dp(12), dp(5))
            setOnClickListener { onDismiss() }
        }
        headerRow.addView(titleTv)
        headerRow.addView(doneBtn)

        val controlsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        }

        lateinit var seek: SeekBar

        fun applyScaleLive(newScale: Float) {
            curScale = newScale.coerceIn(0.75f, 1.35f)
            titleTv.text = "تنظیم ارتفاع کیبورد: ${(curScale * 100).roundToInt()}%"
            seek.progress = ((curScale - 0.75f) * 100).roundToInt().coerceIn(0, 60)
            prefs.edit { putFloat(prefKey, curScale) }
            Settings.getInstance().loadSettings(
                context,
                Settings.getValues().mLocale,
                Settings.getValues().mInputAttributes
            )
            KeyboardSwitcher.getInstance().reloadMainKeyboard()
            updateContainerFrame(translucentResizeMode = true)
        }

        fun makeStepBtn(label: String, onTap: () -> Unit): TextView {
            return TextView(context).apply {
                text = label
                gravity = Gravity.CENTER
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(bgColor)
                }
                setPadding(dp(11), dp(6), dp(11), dp(6))
                setOnClickListener { onTap() }
            }
        }

        val minusBtn = makeStepBtn("−") { applyScaleLive(curScale - 0.05f) }
        val plusBtn = makeStepBtn("+") { applyScaleLive(curScale + 0.05f) }
        val resetBtn = makeStepBtn("100%") { applyScaleLive(1.0f) }.apply {
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(6)
            }
        }

        seek = SeekBar(context).apply {
            max = 60 // 75% .. 135%
            progress = ((curScale - 0.75f) * 100).roundToInt().coerceIn(0, 60)
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
                marginEnd = dp(6)
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val sc = 0.75f + p / 100f
                        titleTv.text = "تنظیم ارتفاع کیبورد: ${(sc * 100).roundToInt()}%"
                    }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {
                    val sc = 0.75f + (s?.progress ?: 25) / 100f
                    applyScaleLive(sc)
                }
            })
        }

        controlsRow.addView(minusBtn)
        controlsRow.addView(seek)
        controlsRow.addView(plusBtn)
        controlsRow.addView(resetBtn)

        card.addView(headerRow)
        card.addView(controlsRow)
        addView(card)
    }

    /**
     * In-Keyboard Live Toolbar Icon Reorder & Pin Panel (completely distinct from Settings):
     * Lets the user reorder and toggle top-bar icons live on the spot!
     */
    private fun enterLiveToolbarReorderMode() {
        removeAllViews()
        subPanel = null
        updateContainerFrame(translucentResizeMode = false)

        val prefs = context.prefs()
        val candidatePool = listOf(
            ToolbarKey.VOICE,
            ToolbarKey.VAULT,
            ToolbarKey.CLIPBOARD,
            ToolbarKey.QUICK_MENU,
            ToolbarKey.UNDO,
            ToolbarKey.REDO,
            ToolbarKey.COPY,
            ToolbarKey.PASTE,
            ToolbarKey.SELECT_ALL,
            ToolbarKey.EMOJI
        )

        fun friendlyName(k: ToolbarKey): String = when (k) {
            ToolbarKey.VOICE -> "Voice"
            ToolbarKey.VAULT -> "Vault"
            ToolbarKey.CLIPBOARD -> "Clips"
            ToolbarKey.QUICK_MENU -> "Menu"
            ToolbarKey.UNDO -> "Undo"
            ToolbarKey.REDO -> "Redo"
            ToolbarKey.COPY -> "Copy"
            ToolbarKey.PASTE -> "Paste"
            ToolbarKey.SELECT_ALL -> "All"
            ToolbarKey.EMOJI -> "Emoji"
            else -> k.name.lowercase()
        }

        val activeList = getPinnedToolbarKeys(prefs).toMutableList().apply {
            if (isEmpty()) {
                addAll(listOf(ToolbarKey.VOICE, ToolbarKey.VAULT, ToolbarKey.CLIPBOARD, ToolbarKey.QUICK_MENU))
            }
        }

        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        }

        val backBtn = TextView(context).apply {
            text = "← منو"
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(cardColor)
            }
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setOnClickListener { showMainGrid() }
        }

        val titleTv = TextView(context).apply {
            text = "چینش آیکون‌های نوار بالا"
            gravity = Gravity.CENTER
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }

        val moreBtn = TextView(context).apply {
            text = "پیشرفته ⚙"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(accentColor)
            }
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setOnClickListener {
                onDismiss()
                openSettingsDestination(SettingsDestination.Toolbar)
            }
        }

        headerRow.addView(backBtn)
        headerRow.addView(titleTv)
        headerRow.addView(moreBtn)
        addView(headerRow)

        val activeScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val activeRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        activeScroll.addView(activeRow)
        addView(activeScroll)

        val poolScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        }
        val poolRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        poolScroll.addView(poolRow)
        addView(poolScroll)

        fun persistAndReloadToolbar() {
            // Ensure QUICK_MENU is never accidentally removed so user can always open menu
            if (ToolbarKey.QUICK_MENU !in activeList) {
                activeList.add(ToolbarKey.QUICK_MENU)
            }
            val others = ToolbarKey.entries.filterNot { it in activeList || it == ToolbarKey.CLOSE_HISTORY }
            val serialized = activeList.joinToString(Separators.ENTRY) { it.name + Separators.KV + "true" } +
                Separators.ENTRY +
                others.joinToString(Separators.ENTRY) { it.name + Separators.KV + "false" }

            prefs.edit {
                putString(Settings.PREF_PINNED_TOOLBAR_KEYS, serialized)
                // Also ensure enabled in PREF_TOOLBAR_KEYS so SuggestionStripView copies the button cleanly
                val existingToolbar = (prefs.getString(Settings.PREF_TOOLBAR_KEYS, defaultToolbarPref) ?: defaultToolbarPref)
                    .split(Separators.ENTRY)
                    .associate {
                        val parts = it.split(Separators.KV)
                        parts.first() to (parts.getOrNull(1) == "true")
                    }.toMutableMap()
                activeList.forEach { existingToolbar[it.name] = true }
                val orderedToolbar = (activeList.map { it.name } + existingToolbar.keys.filter { k -> activeList.none { it.name == k } })
                    .distinct()
                    .joinToString(Separators.ENTRY) { k -> "$k${Separators.KV}${existingToolbar[k] == true}" }
                putString(Settings.PREF_TOOLBAR_KEYS, orderedToolbar)
            }
            KeyboardSwitcher.getInstance().setThemeNeedsReload()
            KeyboardSwitcher.getInstance().updateKeyboardTheme(context)
            KeyboardSwitcher.getInstance().reloadMainKeyboard()
        }

        fun renderReorderRows() {
            activeRow.removeAllViews()
            poolRow.removeAllViews()

            activeList.forEachIndexed { index, key ->
                val chip = LinearLayout(context).apply {
                    orientation = VERTICAL
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        cornerRadius = dp(12).toFloat()
                        setColor(cardColor)
                    }
                    setPadding(dp(8), dp(6), dp(8), dp(6))
                    layoutParams = LayoutParams(dp(74), LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(6)
                    }
                }

                val iconView = ImageView(context).apply {
                    val d = KeyboardIconsSet.instance.getNewDrawable(key.name, context)?.mutate()
                    d?.setTint(textColor)
                    setImageDrawable(d)
                    layoutParams = LayoutParams(dp(20), dp(20))
                }
                val nameTv = TextView(context).apply {
                    text = friendlyName(key)
                    setTextColor(textColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    maxLines = 1
                }

                val moveRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER
                    layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(4)
                    }
                }

                val leftBtn = TextView(context).apply {
                    text = "◀"
                    setTextColor(if (index > 0) accentColor else Color.GRAY)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setPadding(dp(4), dp(2), dp(4), dp(2))
                    setOnClickListener {
                        if (index > 0) {
                            val tmp = activeList[index - 1]
                            activeList[index - 1] = activeList[index]
                            activeList[index] = tmp
                            persistAndReloadToolbar()
                            renderReorderRows()
                        }
                    }
                }

                val removeBtn = TextView(context).apply {
                    text = if (key == ToolbarKey.QUICK_MENU) "•" else "✕"
                    setTextColor(if (key == ToolbarKey.QUICK_MENU) Color.GRAY else Color.parseColor("#EF4444"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setPadding(dp(4), dp(2), dp(4), dp(2))
                    setOnClickListener {
                        if (key != ToolbarKey.QUICK_MENU && activeList.size > 2) {
                            activeList.removeAt(index)
                            persistAndReloadToolbar()
                            renderReorderRows()
                        }
                    }
                }

                val rightBtn = TextView(context).apply {
                    text = "▶"
                    setTextColor(if (index < activeList.lastIndex) accentColor else Color.GRAY)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setPadding(dp(4), dp(2), dp(4), dp(2))
                    setOnClickListener {
                        if (index < activeList.lastIndex) {
                            val tmp = activeList[index + 1]
                            activeList[index + 1] = activeList[index]
                            activeList[index] = tmp
                            persistAndReloadToolbar()
                            renderReorderRows()
                        }
                    }
                }

                moveRow.addView(leftBtn)
                moveRow.addView(removeBtn)
                moveRow.addView(rightBtn)

                chip.addView(iconView)
                chip.addView(nameTv)
                chip.addView(moveRow)
                activeRow.addView(chip)
            }

            // Inactive addable keys bar at bottom
            val inactive = candidatePool.filter { it !in activeList }
            inactive.forEach { key ->
                val addChip = TextView(context).apply {
                    text = "+ ${friendlyName(key)}"
                    setTextColor(textColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    background = GradientDrawable().apply {
                        cornerRadius = dp(999).toFloat()
                        setColor(cardColor)
                    }
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                    layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(6)
                    }
                    setOnClickListener {
                        activeList.add(key)
                        persistAndReloadToolbar()
                        renderReorderRows()
                    }
                }
                poolRow.addView(addChip)
            }
        }

        renderReorderRows()
    }

    private fun toggleModesSubpanel() {
        subPanel?.let {
            removeView(it)
            subPanel = null
            return
        }
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        }

        fun addModeChip(label: String, active: Boolean, code: Int) {
            val chip = TextView(context).apply {
                text = label
                gravity = Gravity.CENTER
                setTextColor(if (active) Color.WHITE else textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(if (active) accentColor else cardColor)
                }
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(4)
                    marginEnd = dp(4)
                }
                setOnClickListener {
                    onDismiss()
                    latinIME.mKeyboardActionListener.onCodeInput(
                        code,
                        Constants.NOT_A_COORDINATE,
                        Constants.NOT_A_COORDINATE,
                        false
                    )
                }
            }
            row.addView(chip)
        }

        val sv = Settings.getValues()
        addModeChip("One-Handed", sv.mOneHandedModeEnabled, KeyCode.TOGGLE_ONE_HANDED_MODE)
        addModeChip("Split", sv.mIsSplitKeyboardEnabled, KeyCode.SPLIT_LAYOUT)
        addModeChip("Floating", sv.mIsFloatingKeyboard, KeyCode.TOGGLE_FLOATING_WINDOW)

        subPanel = row
        addView(row)
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).roundToInt()
}
