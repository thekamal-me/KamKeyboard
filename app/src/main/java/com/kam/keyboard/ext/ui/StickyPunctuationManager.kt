package com.kam.keyboard.ext.ui

import android.content.Context
import androidx.core.content.edit
import helium314.keyboard.keyboard.Key
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyData
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyType
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.SimplePopups
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.TextKeyData
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.utils.prefs

/**
 * Smart Sticky Punctuation Key (placed to the left of Spacebar):
 * - Defaults to `؟` in Persian/Sorani (RTL) and `?` in English/Latin (LTR).
 * - Long-pressing opens a 2-row popup:
 *     Top row:    `@   -   /   :`
 *     Bottom row: `،/?` (`، ؟ ! '` in RTL, `, ? ! '` in LTR)
 * - Selecting any symbol from the popup types it AND persists it as the active
 *   label/character on the key until the user picks a different symbol.
 */
object StickyPunctuationManager {
    private const val PREF_STICKY_RTL = "kam_sticky_punct_rtl"
    private const val PREF_STICKY_LTR = "kam_sticky_punct_ltr"

    private const val CODE_RTL_COMMA = -10110
    private const val CODE_LTR_COMMA = -10111
    private const val CODE_RTL_QUESTION = -10112
    private const val CODE_LTR_QUESTION = -10113
    private const val CODE_EXCLAMATION = -10114
    private const val CODE_APOSTROPHE = -10115
    private const val CODE_AT = -10116
    private const val CODE_HYPHEN = -10117
    private const val CODE_SLASH = -10118
    private const val CODE_COLON = -10119

    private val CODE_TO_SYMBOL = mapOf(
        CODE_RTL_COMMA to "،",
        CODE_LTR_COMMA to ",",
        CODE_RTL_QUESTION to "؟",
        CODE_LTR_QUESTION to "?",
        CODE_EXCLAMATION to "!",
        CODE_APOSTROPHE to "'",
        CODE_AT to "@",
        CODE_HYPHEN to "-",
        CODE_SLASH to "/",
        CODE_COLON to ":"
    )

    fun isStickyPopupCode(code: Int): Boolean = code in KeyCode.KAM_STICKY_MIN..KeyCode.KAM_STICKY_MAX && CODE_TO_SYMBOL.containsKey(code)

    fun getActiveSymbol(context: Context, isRtl: Boolean): String {
        val prefKey = if (isRtl) PREF_STICKY_RTL else PREF_STICKY_LTR
        val fallback = if (isRtl) "؟" else "?"
        return runCatching {
            context.prefs().getString(prefKey, fallback)?.takeIf { it.isNotBlank() } ?: fallback
        }.getOrDefault(fallback)
    }

    private fun saveActiveSymbol(context: Context, isRtl: Boolean, symbol: String) {
        val prefKey = if (isRtl) PREF_STICKY_RTL else PREF_STICKY_LTR
        context.prefs().edit { putString(prefKey, symbol) }
    }

    /**
     * Note on PopupKeysKeyboard row ordering (`PopupKeysKeyboard.getY`):
     * `row = 0` (first 4 items) renders on the BOTTOM row;
     * `row = 1` (next 4 items) renders on the TOP row.
     * So placing `[، ؟ ! ']` first and `[@ - / :]` second renders:
     *   Top row:    `@   -   /   :`
     *   Bottom row: `،   ؟   !   '`
     */
    fun createStickyKeyData(context: Context, isRtl: Boolean): KeyData {
        val activeSymbol = getActiveSymbol(context, isRtl)
        val popupSpecs = if (isRtl) {
            listOf(
                "!fixedColumnOrder!4",
                "،|!code/$CODE_RTL_COMMA",
                "؟|!code/$CODE_RTL_QUESTION",
                "!|!code/$CODE_EXCLAMATION",
                "'|!code/$CODE_APOSTROPHE",
                "@|!code/$CODE_AT",
                "-|!code/$CODE_HYPHEN",
                "/|!code/$CODE_SLASH",
                ":|!code/$CODE_COLON"
            )
        } else {
            listOf(
                "!fixedColumnOrder!4",
                "\\,|!code/$CODE_LTR_COMMA",
                "?|!code/$CODE_LTR_QUESTION",
                "!|!code/$CODE_EXCLAMATION",
                "'|!code/$CODE_APOSTROPHE",
                "@|!code/$CODE_AT",
                "-|!code/$CODE_HYPHEN",
                "/|!code/$CODE_SLASH",
                ":|!code/$CODE_COLON"
            )
        }

        return TextKeyData(
            type = KeyType.FUNCTION,
            label = activeSymbol,
            groupId = KeyData.GROUP_NO_DEFAULT_POPUP,
            popup = SimplePopups(popupSpecs, isExclusive = true),
            labelFlags = Key.LABEL_FLAGS_DISABLE_HINT_LABEL or Key.LABEL_FLAGS_FONT_NORMAL
        )
    }

    fun handlePopupSelection(latinIME: LatinIME, primaryCode: Int): Boolean {
        val symbol = CODE_TO_SYMBOL[primaryCode] ?: return false
        val isRtl = runCatching {
            RichInputMethodManager.getInstance().currentSubtype.isRtlSubtype
        }.getOrDefault(false)

        val previous = getActiveSymbol(latinIME, isRtl)
        saveActiveSymbol(latinIME, isRtl, symbol)
        latinIME.onTextInput(symbol)

        if (previous != symbol) {
            KeyboardLayoutSet.onKeyboardThemeChanged()
            KeyboardSwitcher.getInstance().reloadMainKeyboard()
        }
        return true
    }
}
