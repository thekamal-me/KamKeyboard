package com.kam.keyboard.ext.ui

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.kam.keyboard.ext.theme.KamTypography
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.FoldableUtils
import helium314.keyboard.latin.utils.ResourceUtils
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.settings.SettingsActivity
import helium314.keyboard.settings.SettingsDestination
import kotlin.math.roundToInt

/**
 * Minimal 4-Column × 2-Row Quick Grid Menu overlaying the keyboard body:
 * [Settings, Languages, Layouts, Themes, Resize, Modes, Incognito, Reorder]
 * Zero bloatware items (no Rewards, no Tips).
 */
class QuickGridMenuView(
    context: Context,
    private val latinIME: LatinIME,
    private val onDismiss: () -> Unit
) : LinearLayout(context) {

    private var resizePanel: LinearLayout? = null
    private var modesPanel: LinearLayout? = null

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        val colors = Settings.getValues().mColors
        val bgColor = colors.get(ColorType.MAIN_BACKGROUND)
        val cardColor = colors.get(ColorType.KEY_BACKGROUND)
        val textColor = colors.get(ColorType.KEY_TEXT)
        val accentColor = colors.get(ColorType.ACTION_KEY_BACKGROUND)

        setBackgroundColor(bgColor)
        isClickable = true
        isFocusable = true
        val padH = dp(12)
        val padV = dp(10)
        setPadding(padH, padV, padH, padV)

        val kbHeight = ResourceUtils.getKeyboardHeight(resources, Settings.getValues())
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            kbHeight.coerceAtLeast(dp(210))
        )

        val grid = GridLayout(context).apply {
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
                toggleQuickTheme()
                onDismiss()
            },
            MenuAction(R.string.kam_menu_resize, R.drawable.ic_arrow_horizontal_rounded) {
                toggleResizeSubpanel(cardColor, textColor, accentColor)
            },
            MenuAction(R.string.kam_menu_modes, R.drawable.sym_keyboard_start_onehanded_rounded) {
                toggleModesSubpanel(cardColor, textColor, accentColor)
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
                onDismiss()
                openSettingsDestination(SettingsDestination.Toolbar)
            }
        )

        items.forEachIndexed { idx, item ->
            val cell = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER
                val shape = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(if (item.active) accentColor else cardColor)
                }
                background = shape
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
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        runCatching { context.startActivity(intent) }
    }

    private fun toggleQuickTheme() {
        val prefs = context.prefs()
        val isNight = ResourceUtils.isNight(context.resources)
        val curLight = prefs.getString(Settings.PREF_THEME_COLORS, Defaults.PREF_THEME_COLORS)
        if (!isNight) {
            val next = if (curLight == KeyboardTheme.THEME_DARK || curLight == KeyboardTheme.THEME_DARKER)
                KeyboardTheme.THEME_LIGHT else KeyboardTheme.THEME_DARK
            prefs.edit {
                putBoolean(Settings.PREF_THEME_DAY_NIGHT, false)
                putString(Settings.PREF_THEME_COLORS, next)
            }
        } else {
            val curNight = prefs.getString(Settings.PREF_THEME_COLORS_NIGHT, Defaults.PREF_THEME_COLORS_NIGHT)
            val next = if (curNight == KeyboardTheme.THEME_LIGHT)
                KeyboardTheme.THEME_DARK else KeyboardTheme.THEME_LIGHT
            prefs.edit {
                putString(Settings.PREF_THEME_COLORS_NIGHT, next)
            }
        }
        KeyboardSwitcher.getInstance().setThemeNeedsReload()
    }

    private fun toggleResizeSubpanel(cardColor: Int, textColor: Int, accentColor: Int) {
        modesPanel?.let { removeView(it); modesPanel = null }
        if (resizePanel != null) {
            removeView(resizePanel)
            resizePanel = null
            return
        }
        val prefs = context.prefs()
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val idx = (if (isLandscape) 1 else 0) + (if (FoldableUtils.isFolded) 2 else 0)
        val prefKey = "${Settings.PREF_KEYBOARD_HEIGHT_SCALE_PREFIX}_$idx"
        val curScale = prefs.getFloat(prefKey, 1.0f)

        val bar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(cardColor)
            }
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        }

        val valueText = TextView(context).apply {
            text = "${(curScale * 100).roundToInt()}%"
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        }

        val seek = SeekBar(context).apply {
            max = 60 // 75% .. 135%
            progress = ((curScale - 0.75f) * 100).roundToInt().coerceIn(0, 60)
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(8)
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    val sc = 0.75f + p / 100f
                    valueText.text = "${(sc * 100).roundToInt()}%"
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {
                    val sc = 0.75f + (s?.progress ?: 25) / 100f
                    prefs.edit { putFloat(prefKey, sc) }
                    Settings.getInstance().loadSettings(
                        context,
                        Settings.getValues().mLocale,
                        Settings.getValues().mInputAttributes
                    )
                    KeyboardSwitcher.getInstance().reloadKeyboard()
                }
            })
        }

        val resetBtn = TextView(context).apply {
            text = "100%"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(accentColor)
            }
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setOnClickListener {
                prefs.edit { putFloat(prefKey, 1.0f) }
                Settings.getInstance().loadSettings(
                    context,
                    Settings.getValues().mLocale,
                    Settings.getValues().mInputAttributes
                )
                KeyboardSwitcher.getInstance().reloadKeyboard()
                onDismiss()
            }
        }

        bar.addView(valueText)
        bar.addView(seek)
        bar.addView(resetBtn)
        resizePanel = bar
        addView(bar)
    }

    private fun toggleModesSubpanel(cardColor: Int, textColor: Int, accentColor: Int) {
        resizePanel?.let { removeView(it); resizePanel = null }
        if (modesPanel != null) {
            removeView(modesPanel)
            modesPanel = null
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

        modesPanel = row
        addView(row)
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).roundToInt()
}
