package com.kam.keyboard.ext.theme

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.drawable.Drawable
import helium314.keyboard.keyboard.Key
import helium314.keyboard.keyboard.Keyboard
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.ResourceUtils
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.settings.SettingsActivity
import kotlin.math.min

/**
 * Custom Canvas Renderer for Kam Keyboard's High Contrast themes and custom-styled themes:
 *  - High Contrast:
 *      `hc_yellow`, `hc_crisp_white` (3D drop shadow + bold black), `hc_white_outline` (pure black + crisp white border),
 *      `hc_black_1`, `hc_black_2`, `hc_blue`
 *  - Custom Normal Themes:
 *      `midnight_gold` (deep navy + slate keys + golden functional/action keys),
 *      `obsidian_amber` (warm charcoal + pitch-black keys + amber Enter),
 *      `amoled_pill` (pure black + stadium/pill silver-outlined keys)
 */
object SamsungHighContrastRenderer {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rectF = RectF()
    private val shadowRectF = RectF()

    @JvmStatic
    fun activeThemeName(context: Context?): String {
        val ctx = context ?: Settings.getCurrentContext() ?: return KeyboardTheme.THEME_LIGHT
        val prefs = ctx.prefs()
        val isNight = SettingsActivity.forceNight
            ?: (ResourceUtils.isNight(ctx.resources) && prefs.getBoolean(Settings.PREF_THEME_DAY_NIGHT, Defaults.PREF_THEME_DAY_NIGHT))
        return (SettingsActivity.forceTheme ?: if (isNight) {
            prefs.getString(Settings.PREF_THEME_COLORS_NIGHT, Defaults.PREF_THEME_COLORS_NIGHT)
        } else {
            prefs.getString(Settings.PREF_THEME_COLORS, Defaults.PREF_THEME_COLORS)
        }).orEmpty()
    }

    @JvmStatic
    fun isHighContrastTheme(themeName: String): Boolean {
        return themeName == KeyboardTheme.THEME_HC_YELLOW ||
            themeName == KeyboardTheme.THEME_HC_CRISP_WHITE ||
            themeName == KeyboardTheme.THEME_HC_WHITE_OUTLINE ||
            themeName == KeyboardTheme.THEME_HC_BLACK_1 ||
            themeName == KeyboardTheme.THEME_HC_BLACK_2 ||
            themeName == KeyboardTheme.THEME_HC_BLUE
    }

    @JvmStatic
    fun isCustomRenderedTheme(themeName: String): Boolean {
        return isHighContrastTheme(themeName) ||
            themeName == KeyboardTheme.THEME_MIDNIGHT_GOLD ||
            themeName == KeyboardTheme.THEME_OBSIDIAN_AMBER ||
            themeName == KeyboardTheme.THEME_AMOLED_PILL
    }

    @JvmStatic
    fun needsBoldKeyLabels(context: Context?): Boolean {
        val theme = activeThemeName(context)
        return theme == KeyboardTheme.THEME_HC_CRISP_WHITE ||
            theme == KeyboardTheme.THEME_HC_WHITE_OUTLINE
    }

    private fun isFunctionalOrActionKey(key: Key): Boolean {
        if (key.code == Constants.CODE_SPACE || key.code == 0x200C) return false
        return key.hasFunctionalBackground() || key.hasActionKeyBackground() || key.isShift
    }

    private fun isMidnightGoldAccentKey(key: Key): Boolean {
        if (key.isShift || key.hasActionKeyBackground()) return true
        return when (key.code) {
            KeyCode.DELETE,
            KeyCode.SYMBOL_ALPHA,
            KeyCode.ALPHA,
            KeyCode.SYMBOL,
            KeyCode.LANGUAGE_SWITCH -> true
            else -> false
        }
    }

    private fun isTopNumberRowDigit(key: Key, keyboard: Keyboard?): Boolean {
        if (keyboard == null) return false
        val el = keyboard.mId.element
        if (!el.isAlphabet && el != KeyboardElement.SYMBOLS && el != KeyboardElement.SYMBOLS_SHIFTED) return false
        val label = key.label ?: return false
        if (label.length != 1) return false
        val ch = label[0]
        val isDigit = ch in '0'..'9' || ch in '۰'..'۹' || ch in '٠'..'٩'
        if (!isDigit) return false
        return key.y <= keyboard.mTopPadding + key.height / 2
    }

    @JvmStatic
    fun drawKeyBackgroundIfHighContrast(
        context: Context,
        canvas: Canvas,
        key: Key,
        keyboard: Keyboard?
    ): Boolean {
        val theme = activeThemeName(context)
        if (!isCustomRenderedTheme(theme)) return false

        val density = context.resources.displayMetrics.density
        val w = key.drawWidth.toFloat()
        val h = key.height.toFloat()
        val inset = 0.75f * density
        val radius = if (theme == KeyboardTheme.THEME_AMOLED_PILL) {
            min(w, h) * 0.42f
        } else {
            6.8f * density
        }
        rectF.set(inset, inset, w - inset, h - inset)

        val isFunc = isFunctionalOrActionKey(key)
        val isAction = key.hasActionKeyBackground()
        val isTopNum = !isFunc && isTopNumberRowDigit(key, keyboard)
        val pressed = key.isPressed
        val isCapsLocked = key.isShift && keyboard?.mId?.element == KeyboardElement.ALPHABET_SHIFT_LOCKED

        when (theme) {
            KeyboardTheme.THEME_MIDNIGHT_GOLD -> {
                val gold = isMidnightGoldAccentKey(key)
                fillPaint.color = when {
                    isCapsLocked -> Color.WHITE
                    gold -> if (pressed) Color.parseColor("#E09C00") else Color.parseColor("#FCB000")
                    else -> if (pressed) Color.parseColor("#3B4861") else Color.parseColor("#2B3548")
                }
                canvas.drawRoundRect(rectF, radius, radius, fillPaint)
            }

            KeyboardTheme.THEME_OBSIDIAN_AMBER -> {
                fillPaint.color = when {
                    isAction -> if (pressed) Color.parseColor("#D1830F") else Color.parseColor("#EB981A")
                    isCapsLocked -> Color.parseColor("#EB981A")
                    isFunc -> if (pressed) Color.parseColor("#57534E") else Color.parseColor("#43403C")
                    else -> if (pressed) Color.parseColor("#1E1D1B") else Color.BLACK
                }
                canvas.drawRoundRect(rectF, radius, radius, fillPaint)
            }

            KeyboardTheme.THEME_AMOLED_PILL -> {
                fillPaint.color = if (pressed) Color.parseColor("#1E2228") else Color.parseColor("#050505")
                canvas.drawRoundRect(rectF, radius, radius, fillPaint)
                strokePaint.strokeWidth = 1.15f * density
                strokePaint.color = if (isCapsLocked) Color.WHITE else Color.parseColor("#5E6268")
                canvas.drawRoundRect(rectF, radius, radius, strokePaint)
            }

            KeyboardTheme.THEME_HC_CRISP_WHITE -> {
                val shadowShift = 1.75f * density
                rectF.set(inset, inset, w - inset, h - inset - shadowShift * 0.5f)
                shadowRectF.set(rectF.left, rectF.top + shadowShift, rectF.right, rectF.bottom + shadowShift)
                fillPaint.color = Color.parseColor("#242424")
                canvas.drawRoundRect(shadowRectF, radius, radius, fillPaint)

                fillPaint.color = when {
                    isCapsLocked -> Color.parseColor("#F59E0B")
                    isFunc -> if (pressed) Color.parseColor("#8F8F8F") else Color.parseColor("#A3A3A3")
                    else -> if (pressed) Color.parseColor("#E5E7EB") else Color.WHITE
                }
                canvas.drawRoundRect(rectF, radius, radius, fillPaint)
                strokePaint.strokeWidth = 0.7f * density
                strokePaint.color = Color.parseColor("#8C8C8C")
                canvas.drawRoundRect(rectF, radius, radius, strokePaint)
            }

            KeyboardTheme.THEME_HC_WHITE_OUTLINE -> {
                fillPaint.color = if (pressed) Color.parseColor("#232329") else Color.BLACK
                canvas.drawRoundRect(rectF, radius, radius, fillPaint)
                strokePaint.strokeWidth = 1.5f * density
                strokePaint.color = if (isCapsLocked) Color.parseColor("#B39DDB") else Color.parseColor("#ECECEC")
                canvas.drawRoundRect(rectF, radius, radius, strokePaint)
            }

            KeyboardTheme.THEME_HC_YELLOW -> {
                val fill = when {
                    isCapsLocked -> Color.parseColor("#F29913")
                    isFunc -> if (pressed) Color.parseColor("#E5E7EB") else Color.WHITE
                    isTopNum -> if (pressed) Color.parseColor("#D97706") else Color.parseColor("#F29913")
                    else -> if (pressed) Color.parseColor("#EAB308") else Color.parseColor("#FDE02F")
                }
                fillPaint.color = fill
                canvas.drawRoundRect(rectF, radius, radius, fillPaint)
            }

            KeyboardTheme.THEME_HC_BLACK_1 -> {
                fillPaint.color = if (pressed) Color.parseColor("#27272A") else Color.BLACK
                canvas.drawRoundRect(rectF, radius, radius, fillPaint)

                strokePaint.strokeWidth = 1.45f * density
                strokePaint.color = if (isFunc || isCapsLocked) {
                    Color.parseColor("#FACC15")
                } else {
                    Color.WHITE
                }
                canvas.drawRoundRect(rectF, radius, radius, strokePaint)
            }

            KeyboardTheme.THEME_HC_BLACK_2 -> {
                fillPaint.color = if (pressed) Color.parseColor("#27272A") else Color.parseColor("#0A0A0A")
                canvas.drawRoundRect(rectF, radius, radius, fillPaint)
            }

            KeyboardTheme.THEME_HC_BLUE -> {
                val fill = when {
                    isCapsLocked -> Color.parseColor("#FDE02F")
                    isFunc -> if (pressed) Color.parseColor("#E2E8F0") else Color.WHITE
                    isTopNum -> if (pressed) Color.parseColor("#0369A1") else Color.parseColor("#0284C7")
                    else -> if (pressed) Color.parseColor("#1D4ED8") else Color.parseColor("#0052CC")
                }
                fillPaint.color = fill
                canvas.drawRoundRect(rectF, radius, radius, fillPaint)
            }
        }
        return true
    }

    @JvmStatic
    fun resolveKeyLabelColor(context: Context, key: Key, keyboard: Keyboard?, defaultColor: Int): Int {
        val theme = activeThemeName(context)
        if (!isCustomRenderedTheme(theme)) return defaultColor
        val isFunc = isFunctionalOrActionKey(key)
        val isAction = key.hasActionKeyBackground()
        val isTopNum = !isFunc && isTopNumberRowDigit(key, keyboard)

        return when (theme) {
            KeyboardTheme.THEME_MIDNIGHT_GOLD -> if (isMidnightGoldAccentKey(key)) Color.parseColor("#18181B") else Color.WHITE
            KeyboardTheme.THEME_OBSIDIAN_AMBER -> if (isAction) Color.parseColor("#141414") else Color.WHITE
            KeyboardTheme.THEME_AMOLED_PILL -> Color.WHITE
            KeyboardTheme.THEME_HC_CRISP_WHITE -> Color.BLACK
            KeyboardTheme.THEME_HC_WHITE_OUTLINE -> if (isAction) Color.parseColor("#B39DDB") else Color.WHITE
            KeyboardTheme.THEME_HC_YELLOW -> if (isFunc) Color.parseColor("#18181B") else Color.BLACK
            KeyboardTheme.THEME_HC_BLACK_1 -> if (isFunc) Color.parseColor("#FACC15") else Color.WHITE
            KeyboardTheme.THEME_HC_BLACK_2 -> if (isFunc) Color.WHITE else Color.parseColor("#FDE02F")
            KeyboardTheme.THEME_HC_BLUE -> when {
                isFunc -> Color.parseColor("#031124")
                isTopNum -> Color.WHITE
                else -> Color.parseColor("#FDE02F")
            }
            else -> defaultColor
        }
    }

    @JvmStatic
    fun resolveSpacebarTextColor(context: Context, defaultColor: Int): Int {
        return when (activeThemeName(context)) {
            KeyboardTheme.THEME_MIDNIGHT_GOLD -> Color.WHITE
            KeyboardTheme.THEME_OBSIDIAN_AMBER -> Color.WHITE
            KeyboardTheme.THEME_AMOLED_PILL -> Color.WHITE
            KeyboardTheme.THEME_HC_CRISP_WHITE -> Color.parseColor("#4A4A4A")
            KeyboardTheme.THEME_HC_WHITE_OUTLINE -> Color.WHITE
            KeyboardTheme.THEME_HC_YELLOW -> Color.BLACK
            KeyboardTheme.THEME_HC_BLACK_1 -> Color.WHITE
            KeyboardTheme.THEME_HC_BLACK_2 -> Color.parseColor("#FDE02F")
            KeyboardTheme.THEME_HC_BLUE -> Color.parseColor("#FDE02F")
            else -> defaultColor
        }
    }

    @JvmStatic
    fun applyHighContrastIconTintIfNeeded(
        context: Context,
        key: Key,
        keyboard: Keyboard?,
        icon: Drawable
    ): Boolean {
        val theme = activeThemeName(context)
        if (!isCustomRenderedTheme(theme)) return false
        val isFunc = isFunctionalOrActionKey(key)
        val isAction = key.hasActionKeyBackground()
        val isCapsLocked = key.isShift && keyboard?.mId?.element == KeyboardElement.ALPHABET_SHIFT_LOCKED

        val tint = when (theme) {
            KeyboardTheme.THEME_MIDNIGHT_GOLD -> if (isCapsLocked || isMidnightGoldAccentKey(key)) Color.parseColor("#18181B") else Color.WHITE
            KeyboardTheme.THEME_OBSIDIAN_AMBER -> if (isAction || isCapsLocked) Color.parseColor("#141414") else Color.WHITE
            KeyboardTheme.THEME_AMOLED_PILL -> Color.WHITE
            KeyboardTheme.THEME_HC_CRISP_WHITE -> Color.BLACK
            KeyboardTheme.THEME_HC_WHITE_OUTLINE -> if (isAction) Color.parseColor("#B39DDB") else Color.WHITE
            KeyboardTheme.THEME_HC_YELLOW -> if (isCapsLocked) Color.BLACK else if (isFunc) Color.parseColor("#18181B") else Color.BLACK
            KeyboardTheme.THEME_HC_BLACK_1 -> if (isFunc || isCapsLocked) Color.parseColor("#FACC15") else Color.WHITE
            KeyboardTheme.THEME_HC_BLACK_2 -> if (isFunc || isCapsLocked) Color.WHITE else Color.parseColor("#FDE02F")
            KeyboardTheme.THEME_HC_BLUE -> if (isCapsLocked) Color.BLACK else if (isFunc) Color.parseColor("#031124") else Color.parseColor("#FDE02F")
            else -> return false
        }
        icon.setColorFilter(tint, PorterDuff.Mode.SRC_IN)
        return true
    }
}
