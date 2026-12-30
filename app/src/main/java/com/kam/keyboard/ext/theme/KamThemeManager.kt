package com.kam.keyboard.ext.theme

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.view.View
import androidx.annotation.StringRes
import androidx.core.content.edit
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.latin.R
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs

/**
 * Manages Kam Keyboard's separated Standard vs High Contrast theme modes and visual preview specs:
 * - Standard Themes and High Contrast Themes each remember their own selected/default preset.
 * - Enabling High Contrast disables Standard mode and activates the selected High Contrast theme.
 * - Disabling High Contrast automatically re-activates Standard mode with the user's selected Standard theme.
 */
object KamThemeManager {

    const val PREF_HC_ENABLED = "kam_hc_mode_enabled"
    const val PREF_SELECTED_NORMAL_THEME = "kam_selected_normal_theme"
    const val PREF_SELECTED_HC_THEME = "kam_selected_hc_theme"
    private const val PREF_THEME_SPLIT_MIGRATED = "kam_theme_split_v170_migrated"

    data class ThemeCardSpec(
        val id: String,
        @StringRes val titleRes: Int,
        val isHighContrast: Boolean,
        val boardBg: Int,
        val topRowKeyBg: Int,
        val topRowText: Int,
        val letterKeyBg: Int,
        val letterText: Int,
        val funcKeyBg: Int,
        val funcText: Int,
        val actionKeyBg: Int,
        val actionText: Int,
        val keyBorderColor: Int? = null,
        val funcBorderColor: Int? = null,
        val pillShape: Boolean = false,
        val dropShadow3d: Boolean = false,
        val commaPeriodUseLetterStyle: Boolean = false
    )

    fun getStandardThemes(): List<ThemeCardSpec> = buildList {
        add(
            ThemeCardSpec(
                id = KeyboardTheme.THEME_LIGHT,
                titleRes = R.string.theme_name_light,
                isHighContrast = false,
                boardBg = Color.parseColor("#ECEEF2"),
                topRowKeyBg = Color.WHITE,
                topRowText = Color.parseColor("#1C1E22"),
                letterKeyBg = Color.WHITE,
                letterText = Color.parseColor("#1C1E22"),
                funcKeyBg = Color.parseColor("#D4D8E0"),
                funcText = Color.parseColor("#1C1E22"),
                actionKeyBg = Color.parseColor("#D4D8E0"),
                actionText = Color.parseColor("#1C1E22")
            )
        )
        add(
            ThemeCardSpec(
                id = KeyboardTheme.THEME_DARK,
                titleRes = R.string.theme_name_dark,
                isHighContrast = false,
                boardBg = Color.parseColor("#17181C"),
                topRowKeyBg = Color.parseColor("#2B2E35"),
                topRowText = Color.parseColor("#F3F4F6"),
                letterKeyBg = Color.parseColor("#2B2E35"),
                letterText = Color.parseColor("#F3F4F6"),
                funcKeyBg = Color.parseColor("#3B3F49"),
                funcText = Color.parseColor("#F3F4F6"),
                actionKeyBg = Color.parseColor("#3B3F49"),
                actionText = Color.parseColor("#F3F4F6")
            )
        )
        add(
            ThemeCardSpec(
                id = KeyboardTheme.THEME_MIDNIGHT_GOLD,
                titleRes = R.string.theme_name_midnight_gold,
                isHighContrast = false,
                boardBg = Color.parseColor("#192130"),
                topRowKeyBg = Color.parseColor("#2B3548"),
                topRowText = Color.WHITE,
                letterKeyBg = Color.parseColor("#2B3548"),
                letterText = Color.WHITE,
                funcKeyBg = Color.parseColor("#FCB000"),
                funcText = Color.parseColor("#18181B"),
                actionKeyBg = Color.parseColor("#FCB000"),
                actionText = Color.parseColor("#18181B"),
                commaPeriodUseLetterStyle = true
            )
        )
        add(
            ThemeCardSpec(
                id = KeyboardTheme.THEME_OBSIDIAN_AMBER,
                titleRes = R.string.theme_name_obsidian_amber,
                isHighContrast = false,
                boardBg = Color.parseColor("#1F1D1B"),
                topRowKeyBg = Color.BLACK,
                topRowText = Color.WHITE,
                letterKeyBg = Color.BLACK,
                letterText = Color.WHITE,
                funcKeyBg = Color.parseColor("#43403C"),
                funcText = Color.WHITE,
                actionKeyBg = Color.parseColor("#EB981A"),
                actionText = Color.parseColor("#141414")
            )
        )
        add(
            ThemeCardSpec(
                id = KeyboardTheme.THEME_AMOLED_PILL,
                titleRes = R.string.theme_name_amoled_pill,
                isHighContrast = false,
                boardBg = Color.BLACK,
                topRowKeyBg = Color.parseColor("#050505"),
                topRowText = Color.WHITE,
                letterKeyBg = Color.parseColor("#050505"),
                letterText = Color.WHITE,
                funcKeyBg = Color.parseColor("#050505"),
                funcText = Color.WHITE,
                actionKeyBg = Color.parseColor("#050505"),
                actionText = Color.WHITE,
                keyBorderColor = Color.parseColor("#5E6268"),
                funcBorderColor = Color.parseColor("#5E6268"),
                pillShape = true
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(
                ThemeCardSpec(
                    id = KeyboardTheme.THEME_DYNAMIC,
                    titleRes = R.string.theme_name_dynamic,
                    isHighContrast = false,
                    boardBg = Color.parseColor("#DCE6F7"),
                    topRowKeyBg = Color.WHITE,
                    topRowText = Color.parseColor("#1B2838"),
                    letterKeyBg = Color.WHITE,
                    letterText = Color.parseColor("#1B2838"),
                    funcKeyBg = Color.parseColor("#BDD2F2"),
                    funcText = Color.parseColor("#1B2838"),
                    actionKeyBg = Color.parseColor("#3B66D4"),
                    actionText = Color.WHITE
                )
            )
        }
        add(
            ThemeCardSpec(
                id = KeyboardTheme.THEME_OCEAN,
                titleRes = R.string.theme_name_ocean,
                isHighContrast = false,
                boardBg = Color.rgb(89, 109, 155),
                topRowKeyBg = Color.rgb(132, 157, 212),
                topRowText = Color.WHITE,
                letterKeyBg = Color.rgb(132, 157, 212),
                letterText = Color.WHITE,
                funcKeyBg = Color.rgb(81, 116, 194),
                funcText = Color.WHITE,
                actionKeyBg = Color.rgb(255, 124, 0),
                actionText = Color.WHITE
            )
        )
        add(
            ThemeCardSpec(
                id = KeyboardTheme.THEME_BLUE_GRAY,
                titleRes = R.string.theme_name_blue_gray,
                isHighContrast = false,
                boardBg = Color.rgb(236, 239, 241),
                topRowKeyBg = Color.WHITE,
                topRowText = Color.BLACK,
                letterKeyBg = Color.WHITE,
                letterText = Color.BLACK,
                funcKeyBg = Color.rgb(207, 216, 220),
                funcText = Color.BLACK,
                actionKeyBg = Color.rgb(120, 144, 156),
                actionText = Color.WHITE
            )
        )
        add(
            ThemeCardSpec(
                id = KeyboardTheme.THEME_FOREST,
                titleRes = R.string.theme_name_forest,
                isHighContrast = false,
                boardBg = Color.rgb(181, 125, 88),
                topRowKeyBg = Color.rgb(228, 212, 191),
                topRowText = Color.rgb(0, 50, 0),
                letterKeyBg = Color.rgb(228, 212, 191),
                letterText = Color.rgb(0, 50, 0),
                funcKeyBg = Color.rgb(212, 186, 153),
                funcText = Color.rgb(0, 50, 0),
                actionKeyBg = Color.rgb(75, 110, 75),
                actionText = Color.WHITE
            )
        )
        add(
            ThemeCardSpec(
                id = KeyboardTheme.THEME_VIOLETTE,
                titleRes = R.string.theme_name_violette,
                isHighContrast = false,
                boardBg = Color.rgb(112, 112, 174),
                topRowKeyBg = Color.rgb(150, 150, 216),
                topRowText = Color.WHITE,
                letterKeyBg = Color.rgb(150, 150, 216),
                letterText = Color.WHITE,
                funcKeyBg = Color.rgb(123, 123, 206),
                funcText = Color.WHITE,
                actionKeyBg = Color.rgb(255, 96, 255),
                actionText = Color.WHITE
            )
        )
    }

    fun getHighContrastThemes(): List<ThemeCardSpec> = listOf(
        ThemeCardSpec(
            id = KeyboardTheme.THEME_HC_YELLOW,
            titleRes = R.string.theme_name_hc_yellow,
            isHighContrast = true,
            boardBg = Color.BLACK,
            topRowKeyBg = Color.parseColor("#F29913"),
            topRowText = Color.BLACK,
            letterKeyBg = Color.parseColor("#FDE02F"),
            letterText = Color.BLACK,
            funcKeyBg = Color.WHITE,
            funcText = Color.BLACK,
            actionKeyBg = Color.WHITE,
            actionText = Color.BLACK
        ),
        ThemeCardSpec(
            id = KeyboardTheme.THEME_HC_CRISP_WHITE,
            titleRes = R.string.theme_name_hc_crisp_white,
            isHighContrast = true,
            boardBg = Color.parseColor("#CFCFCF"),
            topRowKeyBg = Color.WHITE,
            topRowText = Color.BLACK,
            letterKeyBg = Color.WHITE,
            letterText = Color.BLACK,
            funcKeyBg = Color.parseColor("#A3A3A3"),
            funcText = Color.BLACK,
            actionKeyBg = Color.parseColor("#A3A3A3"),
            actionText = Color.BLACK,
            dropShadow3d = true
        ),
        ThemeCardSpec(
            id = KeyboardTheme.THEME_HC_WHITE_OUTLINE,
            titleRes = R.string.theme_name_hc_white_outline,
            isHighContrast = true,
            boardBg = Color.BLACK,
            topRowKeyBg = Color.BLACK,
            topRowText = Color.WHITE,
            letterKeyBg = Color.BLACK,
            letterText = Color.WHITE,
            funcKeyBg = Color.BLACK,
            funcText = Color.WHITE,
            actionKeyBg = Color.BLACK,
            actionText = Color.parseColor("#B39DDB"),
            keyBorderColor = Color.parseColor("#ECECEC"),
            funcBorderColor = Color.parseColor("#ECECEC")
        ),
        ThemeCardSpec(
            id = KeyboardTheme.THEME_HC_BLACK_1,
            titleRes = R.string.theme_name_hc_black_1,
            isHighContrast = true,
            boardBg = Color.BLACK,
            topRowKeyBg = Color.BLACK,
            topRowText = Color.WHITE,
            letterKeyBg = Color.BLACK,
            letterText = Color.WHITE,
            funcKeyBg = Color.BLACK,
            funcText = Color.parseColor("#FACC15"),
            actionKeyBg = Color.BLACK,
            actionText = Color.parseColor("#FACC15"),
            keyBorderColor = Color.WHITE,
            funcBorderColor = Color.parseColor("#FACC15")
        ),
        ThemeCardSpec(
            id = KeyboardTheme.THEME_HC_BLACK_2,
            titleRes = R.string.theme_name_hc_black_2,
            isHighContrast = true,
            boardBg = Color.parseColor("#EAECEF"),
            topRowKeyBg = Color.parseColor("#0A0A0A"),
            topRowText = Color.parseColor("#FDE02F"),
            letterKeyBg = Color.parseColor("#0A0A0A"),
            letterText = Color.parseColor("#FDE02F"),
            funcKeyBg = Color.parseColor("#0A0A0A"),
            funcText = Color.WHITE,
            actionKeyBg = Color.parseColor("#0A0A0A"),
            actionText = Color.WHITE
        ),
        ThemeCardSpec(
            id = KeyboardTheme.THEME_HC_BLUE,
            titleRes = R.string.theme_name_hc_blue,
            isHighContrast = true,
            boardBg = Color.parseColor("#031124"),
            topRowKeyBg = Color.parseColor("#0284C7"),
            topRowText = Color.WHITE,
            letterKeyBg = Color.parseColor("#0052CC"),
            letterText = Color.parseColor("#FDE02F"),
            funcKeyBg = Color.WHITE,
            funcText = Color.parseColor("#031124"),
            actionKeyBg = Color.WHITE,
            actionText = Color.parseColor("#031124")
        )
    )

    fun ensureInitialized(context: Context) {
        val prefs = context.prefs()
        if (prefs.getBoolean(PREF_THEME_SPLIT_MIGRATED, false)) return
        val cur = SamsungHighContrastRenderer.activeThemeName(context).ifBlank { KeyboardTheme.THEME_LIGHT }
        val isHc = SamsungHighContrastRenderer.isHighContrastTheme(cur)
        prefs.edit {
            putBoolean(PREF_HC_ENABLED, isHc)
            putString(PREF_SELECTED_NORMAL_THEME, if (isHc) KeyboardTheme.THEME_LIGHT else cur)
            putString(PREF_SELECTED_HC_THEME, if (isHc) cur else KeyboardTheme.THEME_HC_YELLOW)
            putBoolean(PREF_THEME_SPLIT_MIGRATED, true)
        }
    }

    fun isHighContrastEnabled(context: Context): Boolean {
        ensureInitialized(context)
        return context.prefs().getBoolean(PREF_HC_ENABLED, false)
    }

    fun getSelectedNormalTheme(context: Context): String {
        ensureInitialized(context)
        val saved = context.prefs().getString(PREF_SELECTED_NORMAL_THEME, KeyboardTheme.THEME_LIGHT).orEmpty()
        return if (saved.isBlank() || SamsungHighContrastRenderer.isHighContrastTheme(saved)) {
            KeyboardTheme.THEME_LIGHT
        } else {
            saved
        }
    }

    fun getSelectedHighContrastTheme(context: Context): String {
        ensureInitialized(context)
        val saved = context.prefs().getString(PREF_SELECTED_HC_THEME, KeyboardTheme.THEME_HC_YELLOW).orEmpty()
        return if (SamsungHighContrastRenderer.isHighContrastTheme(saved)) {
            saved
        } else {
            KeyboardTheme.THEME_HC_YELLOW
        }
    }

    fun setHighContrastEnabled(context: Context, enabled: Boolean) {
        ensureInitialized(context)
        val targetTheme = if (enabled) getSelectedHighContrastTheme(context) else getSelectedNormalTheme(context)
        context.prefs().edit {
            putBoolean(PREF_HC_ENABLED, enabled)
            putBoolean(Settings.PREF_THEME_DAY_NIGHT, false)
            putBoolean(Settings.PREF_THEME_KEY_BORDERS, true)
            putString(Settings.PREF_THEME_COLORS, targetTheme)
            putString(Settings.PREF_THEME_COLORS_NIGHT, targetTheme)
        }
        reloadLiveKeyboard(context)
    }

    fun selectNormalTheme(context: Context, themeId: String) {
        ensureInitialized(context)
        val hcOn = isHighContrastEnabled(context)
        context.prefs().edit {
            putString(PREF_SELECTED_NORMAL_THEME, themeId)
            if (!hcOn) {
                putBoolean(Settings.PREF_THEME_DAY_NIGHT, false)
                putBoolean(Settings.PREF_THEME_KEY_BORDERS, true)
                putString(Settings.PREF_THEME_COLORS, themeId)
                putString(Settings.PREF_THEME_COLORS_NIGHT, themeId)
            }
        }
        if (!hcOn) reloadLiveKeyboard(context)
    }

    fun selectHighContrastTheme(context: Context, themeId: String) {
        ensureInitialized(context)
        val hcOn = isHighContrastEnabled(context)
        context.prefs().edit {
            putString(PREF_SELECTED_HC_THEME, themeId)
            if (hcOn) {
                putBoolean(Settings.PREF_THEME_DAY_NIGHT, false)
                putBoolean(Settings.PREF_THEME_KEY_BORDERS, true)
                putString(Settings.PREF_THEME_COLORS, themeId)
                putString(Settings.PREF_THEME_COLORS_NIGHT, themeId)
            }
        }
        if (hcOn) reloadLiveKeyboard(context)
    }

    private fun reloadLiveKeyboard(context: Context) {
        runCatching {
            KeyboardSwitcher.getInstance().setThemeNeedsReload()
            KeyboardSwitcher.getInstance().updateKeyboardTheme(context)
            KeyboardSwitcher.getInstance().reloadMainKeyboard()
        }
    }

    /**
     * Lightweight Android View rendering a realistic mini-keyboard preview thumbnail for QuickGridMenuView.
     */
    class MiniKeyboardThumbnailView(
        context: Context,
        private val spec: ThemeCardSpec,
        private val selected: Boolean
    ) : View(context) {

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            isFakeBoldText = spec.isHighContrast
        }
        private val rect = RectF()
        private val shadowRect = RectF()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val d = resources.displayMetrics.density
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 4f || h <= 4f) return

            val outerR = 10f * d
            rect.set(1.5f * d, 1.5f * d, w - 1.5f * d, h - 1.5f * d)
            fillPaint.color = spec.boardBg
            canvas.drawRoundRect(rect, outerR, outerR, fillPaint)

            val padX = 5f * d
            val padY = 5f * d
            val gap = 2.2f * d
            val rows = 4
            val availH = h - padY * 2 - gap * (rows - 1)
            val rowH = (availH / rows).coerceAtLeast(4f)
            val keyR = if (spec.pillShape) rowH * 0.48f else 3.2f * d
            textPaint.textSize = (rowH * 0.56f).coerceAtMost(9.5f * d)

            fun drawMiniKey(left: Float, top: Float, kw: Float, bg: Int, fg: Int, border: Int?, label: String) {
                if (spec.dropShadow3d) {
                    shadowRect.set(left, top + 1.1f * d, left + kw, top + rowH + 1.1f * d)
                    fillPaint.color = Color.parseColor("#262626")
                    canvas.drawRoundRect(shadowRect, keyR, keyR, fillPaint)
                }
                rect.set(left, top, left + kw, top + rowH)
                fillPaint.color = bg
                canvas.drawRoundRect(rect, keyR, keyR, fillPaint)
                if (border != null) {
                    strokePaint.strokeWidth = 1f * d
                    strokePaint.color = border
                    canvas.drawRoundRect(rect, keyR, keyR, strokePaint)
                }
                if (label.isNotEmpty()) {
                    textPaint.color = fg
                    val cy = top + rowH * 0.5f - (textPaint.descent() + textPaint.ascent()) * 0.5f
                    canvas.drawText(label, left + kw * 0.5f, cy, textPaint)
                }
            }

            // Row 0: 6 sample number keys
            val cols0 = 6
            val kw0 = (w - padX * 2 - gap * (cols0 - 1)) / cols0
            val nums = arrayOf("1", "2", "3", "4", "5", "6")
            for (c in 0 until cols0) {
                drawMiniKey(
                    padX + c * (kw0 + gap),
                    padY,
                    kw0,
                    spec.topRowKeyBg,
                    spec.topRowText,
                    spec.keyBorderColor,
                    nums[c]
                )
            }

            // Row 1: 6 sample letter keys
            val y1 = padY + rowH + gap
            val letters = arrayOf("Q", "W", "E", "R", "T", "Y")
            for (c in 0 until cols0) {
                drawMiniKey(
                    padX + c * (kw0 + gap),
                    y1,
                    kw0,
                    spec.letterKeyBg,
                    spec.letterText,
                    spec.keyBorderColor,
                    letters[c]
                )
            }

            // Row 2: Shift + 4 letters + Backspace
            val y2 = y1 + rowH + gap
            val innerW = w - padX * 2
            val funcW = innerW * 0.17f
            val midTotalW = innerW - funcW * 2 - gap * 5
            val midKw = midTotalW / 4f
            drawMiniKey(padX, y2, funcW, spec.funcKeyBg, spec.funcText, spec.funcBorderColor, "⇧")
            val r2 = arrayOf("A", "S", "D", "F")
            for (c in 0 until 4) {
                val lx = padX + funcW + gap + c * (midKw + gap)
                drawMiniKey(lx, y2, midKw, spec.letterKeyBg, spec.letterText, spec.keyBorderColor, r2[c])
            }
            drawMiniKey(w - padX - funcW, y2, funcW, spec.funcKeyBg, spec.funcText, spec.funcBorderColor, "⌫")

            // Row 3: !#1 + Spacebar + . + Enter
            val y3 = y2 + rowH + gap
            val symW = innerW * 0.17f
            val dotW = innerW * 0.11f
            val entW = innerW * 0.18f
            val spcW = innerW - symW - dotW - entW - gap * 3
            drawMiniKey(padX, y3, symW, spec.funcKeyBg, spec.funcText, spec.funcBorderColor, "!#1")
            val spcX = padX + symW + gap
            drawMiniKey(spcX, y3, spcW, spec.letterKeyBg, spec.letterText, spec.keyBorderColor, "—")
            val dotX = spcX + spcW + gap
            val dotBg = if (spec.commaPeriodUseLetterStyle) spec.letterKeyBg else spec.funcKeyBg
            val dotFg = if (spec.commaPeriodUseLetterStyle) spec.letterText else spec.funcText
            drawMiniKey(dotX, y3, dotW, dotBg, dotFg, spec.keyBorderColor, ".")
            drawMiniKey(w - padX - entW, y3, entW, spec.actionKeyBg, spec.actionText, spec.funcBorderColor, "↵")

            // Outer selection ring
            rect.set(1.5f * d, 1.5f * d, w - 1.5f * d, h - 1.5f * d)
            strokePaint.strokeWidth = if (selected) 2.4f * d else 1f * d
            strokePaint.color = if (selected) Color.parseColor("#3B82F6") else Color.argb(65, 148, 163, 184)
            canvas.drawRoundRect(rect, outerR, outerR, strokePaint)
        }
    }
}
