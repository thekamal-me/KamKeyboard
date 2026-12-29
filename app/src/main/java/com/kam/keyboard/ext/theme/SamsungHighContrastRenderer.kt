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
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.ResourceUtils
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.settings.SettingsActivity

/**
 * Pixel-accurate renderer for Samsung Keyboard's 4 Modern High Contrast Themes:
 *  1. `hc_yellow`  (Yellow): Black bg, Orange `#F29913` top number row, Yellow `#FDE02F` letters, White `#FFFFFF` functional keys.
 *  2. `hc_black_1` (Black 1): Black bg, Black keys with crisp `1.5dp` White `#FFFFFF` border + White text; Yellow `#FACC15` border & icons on functional keys.
 *  3. `hc_black_2` (Black 2): Light Silver `#EAECEF` bg, Solid Black `#0A0A0A` keys, Yellow `#FDE02F` letters, Pure White `#FFFFFF` functional icons/labels.
 *  4. `hc_blue`    (Blue): Deep Midnight `#031124` bg, Cyan `#0284C7` top number row, Vivid Blue `#0052CC` letters with Yellow `#FDE02F` text, White functional keys.
 */
object SamsungHighContrastRenderer {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rectF = RectF()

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
            themeName == KeyboardTheme.THEME_HC_BLACK_1 ||
            themeName == KeyboardTheme.THEME_HC_BLACK_2 ||
            themeName == KeyboardTheme.THEME_HC_BLUE
    }

    private fun isFunctionalOrActionKey(key: Key): Boolean {
        if (key.code == Constants.CODE_SPACE) return false
        return key.hasFunctionalBackground() || key.hasActionKeyBackground() || key.isShift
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
        if (!isHighContrastTheme(theme)) return false

        val density = context.resources.displayMetrics.density
        val radius = 6.5f * density
        val inset = 0.75f * density
        val w = key.drawWidth.toFloat()
        val h = key.height.toFloat()
        rectF.set(inset, inset, w - inset, h - inset)

        val isFunc = isFunctionalOrActionKey(key)
        val isTopNum = !isFunc && isTopNumberRowDigit(key, keyboard)
        val pressed = key.isPressed
        val isCapsLocked = key.isShift && keyboard?.mId?.element == KeyboardElement.ALPHABET_SHIFT_LOCKED

        when (theme) {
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
        if (!isHighContrastTheme(theme)) return defaultColor
        val isFunc = isFunctionalOrActionKey(key)
        val isTopNum = !isFunc && isTopNumberRowDigit(key, keyboard)

        return when (theme) {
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
        if (!isHighContrastTheme(theme)) return false
        val isFunc = isFunctionalOrActionKey(key)
        val isCapsLocked = key.isShift && keyboard?.mId?.element == KeyboardElement.ALPHABET_SHIFT_LOCKED

        val tint = when (theme) {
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
