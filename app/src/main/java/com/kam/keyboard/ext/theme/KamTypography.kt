package com.kam.keyboard.ext.theme

import android.content.Context
import android.graphics.Typeface
import helium314.keyboard.latin.RichInputMethodSubtype
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.locale
import java.util.Locale

/**
 * Native soft Regular typography & spacebar language label formatter for Kam Keyboard:
 * - Uses Android's built-in soft Regular system typeface (Noto Sans Arabic Regular for Persian/Sorani,
 *   Roboto Regular for Latin scripts) — Vazirmatn completely removed.
 * - Formats spacebar label with subtle left/right arrows: `<   فارسی   >` / `<   English (US)   >`.
 */
object KamTypography {
    private val nativeRegular: Typeface by lazy {
        runCatching { Typeface.create("sans-serif", Typeface.NORMAL) }.getOrDefault(Typeface.DEFAULT)
    }

    @Suppress("UNUSED_PARAMETER")
    fun getVazirmatn(context: Context?): Typeface = nativeRegular

    @Suppress("UNUSED_PARAMETER")
    fun getInter(context: Context?): Typeface = nativeRegular

    @JvmStatic
    fun resolve(text: CharSequence?, fallback: Typeface): Typeface {
        if (text.isNullOrEmpty()) return nativeRegular
        // Keep Regular weight rather than bold/thick typefaces for soft Gboard/Samsung readability
        return if (fallback.isBold) nativeRegular else nativeRegular
    }

    @JvmStatic
    fun nativeLanguageDisplayName(langCode: String, fallback: String): String {
        return when (langCode.lowercase(Locale.ROOT)) {
            "fa" -> "فارسی"
            "en" -> "English (US)"
            "tr" -> "Türkçe"
            "ku", "kmr" -> "Kurdî"
            "ckb" -> "کوردی"
            else -> fallback.ifBlank { langCode }
        }
    }

    @JvmStatic
    fun shortBadgeCode(langCode: String): String {
        return when (langCode.lowercase(Locale.ROOT)) {
            "fa" -> "فا"
            "en" -> "En"
            "tr" -> "Tr"
            "ku", "kmr" -> "Ku"
            "ckb" -> "کو"
            else -> langCode.take(2).replaceFirstChar { it.titlecase(Locale.ROOT) }
        }
    }

    /**
     * Always formats spacebar label with two delicate arrows around the active language name,
     * e.g. `<   فارسی   >` or `<   English (US)   >`.
     */
    @JvmStatic
    fun formatSpacebarLabel(subtype: RichInputMethodSubtype?, defaultText: String): String {
        if (subtype == null) return "<   $defaultText   >"
        val display = nativeLanguageDisplayName(subtype.locale.language, defaultText)
        return "<   $display   >"
    }

    data class SpaceSwipePreview(
        val currentName: String,
        val targetBadge: String,
        val swipingRight: Boolean
    )

    @JvmStatic
    fun buildSpaceSwipePreview(currentSubtype: RichInputMethodSubtype?, deltaX: Int): SpaceSwipePreview? {
        if (currentSubtype == null) return null
        val enabled = SubtypeSettings.getEnabledSubtypes(true)
        if (enabled.size < 2) return null

        val curIdx = enabled.indexOfFirst { it.locale() == currentSubtype.locale }
            .let { if (it >= 0) it else enabled.indexOfFirst { s -> s.locale().language == currentSubtype.locale.language } }
            .coerceAtLeast(0)

        val step = if (deltaX >= 0) 1 else -1
        val nextIdx = ((curIdx + step) % enabled.size + enabled.size) % enabled.size
        val nextLang = enabled[nextIdx].locale().language

        return SpaceSwipePreview(
            currentName = nativeLanguageDisplayName(currentSubtype.locale.language, currentSubtype.middleDisplayName),
            targetBadge = shortBadgeCode(nextLang),
            swipingRight = deltaX >= 0
        )
    }
}
