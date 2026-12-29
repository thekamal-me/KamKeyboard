package com.kam.keyboard.ext.theme

import android.content.Context
import android.graphics.Typeface
import helium314.keyboard.latin.RichInputMethodSubtype
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.locale
import java.util.Locale

/**
 * Samsung-inspired Typography & Spacebar Formatter for Kam Keyboard:
 * - Uses bundled `NotoNaskhArabicUI-Regular.ttf` for Persian, Arabic & Kurdish Sorani characters
 *   (matching Samsung Keyboard's clean, legible Persian letterforms & digits `۱..۰`),
 *   and crisp `sans-serif` Regular for Latin scripts.
 * - Supports both standard `<   فارسی   >` / `<   English (US)   >` and compact split-landscape
 *   `<  EN(US)  >` / `<  فارسی  >` labels (matching Samsung Landscape Split Keyboard).
 */
object KamTypography {
    private val latinRegular: Typeface by lazy {
        runCatching { Typeface.create("sans-serif", Typeface.NORMAL) }.getOrDefault(Typeface.DEFAULT)
    }

    @Volatile
    private var cachedPersianFont: Typeface? = null

    private fun loadPersianFont(context: Context?): Typeface {
        cachedPersianFont?.let { return it }
        val ctx = context ?: Settings.getCurrentContext() ?: return latinRegular
        return synchronized(this) {
            cachedPersianFont ?: runCatching {
                Typeface.createFromAsset(ctx.assets, "fonts/NotoNaskhArabicUI-Regular.ttf")
            }.getOrDefault(latinRegular).also { cachedPersianFont = it }
        }
    }

    private fun containsArabicOrPersianScript(text: CharSequence?): Boolean {
        if (text.isNullOrEmpty()) return false
        for (i in 0 until text.length) {
            val c = text[i].code
            if (c in 0x0600..0x06FF || c in 0x0750..0x077F || c in 0x08A0..0x08FF ||
                c in 0xFB50..0xFDFF || c in 0xFE70..0xFEFF
            ) {
                return true
            }
        }
        return false
    }

    fun getVazirmatn(context: Context?): Typeface = loadPersianFont(context)

    @Suppress("UNUSED_PARAMETER")
    fun getInter(context: Context?): Typeface = latinRegular

    @JvmStatic
    fun resolve(text: CharSequence?, @Suppress("UNUSED_PARAMETER") fallback: Typeface): Typeface {
        if (text.isNullOrEmpty()) return latinRegular
        return if (containsArabicOrPersianScript(text)) {
            loadPersianFont(null)
        } else {
            latinRegular
        }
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
    fun compactSplitLanguageName(langCode: String, fallback: String): String {
        return when (langCode.lowercase(Locale.ROOT)) {
            "fa" -> "فارسی"
            "en" -> "EN(US)"
            "tr" -> "TR"
            "ku", "kmr" -> "KU"
            "ckb" -> "کوردی"
            else -> fallback.take(6).ifBlank { langCode.uppercase(Locale.ROOT) }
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

    @JvmStatic
    fun formatSpacebarLabel(subtype: RichInputMethodSubtype?, defaultText: String): String {
        if (subtype == null) return "<   $defaultText   >"
        val display = nativeLanguageDisplayName(subtype.locale.language, defaultText)
        return "<   $display   >"
    }

    @JvmStatic
    fun formatSplitSpacebarLabel(subtype: RichInputMethodSubtype?, defaultText: String): String {
        if (subtype == null) return "< $defaultText >"
        val display = compactSplitLanguageName(subtype.locale.language, defaultText)
        return "<  $display  >"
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
