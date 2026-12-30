package com.kam.keyboard.ext.locale

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.text.TextUtils
import android.view.View
import android.view.inputmethod.InputMethodSubtype
import androidx.core.content.edit
import helium314.keyboard.latin.utils.locale
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.prefs
import java.util.Locale

/**
 * Isolated locale & language policy manager for Kam Keyboard:
 * 1. Restricts App UI language to the 5 supported languages (en, tr, fa, ku, ckb),
 *    defaulting to the OS language when matched (or English otherwise), with manual override.
 * 2. Ensures English (en_US) and Persian (fa) are both enabled by default on first install.
 */
object KamLocaleManager {
    const val PREF_APP_UI_LANGUAGE = "kam_app_ui_language"
    const val UI_LANG_SYSTEM = "system"
    private const val PREF_INITIAL_SUBTYPES_DONE = "kam_initial_subtypes_v1_done"
    private const val PREF_UX_V2_MIGRATED = "kam_ux_v2_migrated"

    data class UiLanguageOption(val code: String, val nativeLabel: String)

    val SUPPORTED_UI_OPTIONS = listOf(
        UiLanguageOption(UI_LANG_SYSTEM, "System Default (Auto)"),
        UiLanguageOption("en", "English"),
        UiLanguageOption("fa", "فارسی"),
        UiLanguageOption("tr", "Türkçe"),
        UiLanguageOption("ku", "Kurdî (Kurmancî)"),
        UiLanguageOption("ckb", "کوردی (سۆرانی)")
    )

    private val ALLOWED_LANG_CODES = setOf("en", "tr", "fa", "ku", "ckb")

    fun getSavedUiLanguageCode(context: Context): String {
        return runCatching {
            context.prefs().getString(PREF_APP_UI_LANGUAGE, UI_LANG_SYSTEM) ?: UI_LANG_SYSTEM
        }.getOrDefault(UI_LANG_SYSTEM)
    }

    fun setSavedUiLanguageCode(context: Context, code: String) {
        val valid = if (code == UI_LANG_SYSTEM || code in ALLOWED_LANG_CODES) code else UI_LANG_SYSTEM
        // Use synchronous commit=true so immediate Activity restart always reads the newly selected language!
        context.prefs().edit(commit = true) { putString(PREF_APP_UI_LANGUAGE, valid) }
        applyLocaleToResources(context)
        context.applicationContext?.let { applyLocaleToResources(it) }
    }

    fun isRtlLocale(locale: Locale): Boolean {
        return TextUtils.getLayoutDirectionFromLocale(locale) == View.LAYOUT_DIRECTION_RTL
    }

    @Suppress("DEPRECATION")
    fun applyLocaleToResources(context: Context): Locale {
        val targetLocale = resolveAppUiLocale(context)
        runCatching {
            Locale.setDefault(targetLocale)
            val res = context.resources
            val config = Configuration(res.configuration)
            config.setLocale(targetLocale)
            config.setLayoutDirection(targetLocale)
            res.updateConfiguration(config, res.displayMetrics)
        }
        return targetLocale
    }

    fun resolveAppUiLocale(context: Context): Locale {
        val saved = getSavedUiLanguageCode(context)
        val langCode = if (saved != UI_LANG_SYSTEM && saved in ALLOWED_LANG_CODES) {
            saved
        } else {
            val sysLocale = getSystemPrimaryLocale()
            val sysLang = normalizeLangCode(sysLocale.language)
            if (sysLang in ALLOWED_LANG_CODES) sysLang else "en"
        }
        return when (langCode) {
            "en" -> Locale.US
            "fa" -> Locale("fa", "IR")
            "tr" -> Locale("tr", "TR")
            "ku" -> Locale.forLanguageTag("ku")
            "ckb" -> Locale.forLanguageTag("ckb")
            else -> Locale.US
        }
    }

    private fun normalizeLangCode(raw: String?): String {
        val s = (raw ?: "").lowercase(Locale.ROOT)
        return when (s) {
            "kmr" -> "ku"
            else -> s
        }
    }

    private fun getSystemPrimaryLocale(): Locale {
        val sysConfig = Resources.getSystem().configuration
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            if (!sysConfig.locales.isEmpty) sysConfig.locales[0] else Locale.US
        } else {
            @Suppress("DEPRECATION")
            sysConfig.locale ?: Locale.US
        }
    }

    fun wrapContext(base: Context): Context {
        return runCatching {
            val targetLocale = resolveAppUiLocale(base)
            Locale.setDefault(targetLocale)
            val config = Configuration(base.resources.configuration)
            config.setLocale(targetLocale)
            config.setLayoutDirection(targetLocale)
            base.createConfigurationContext(config)
        }.getOrDefault(base)
    }

    /**
     * Ensures that on a clean first install, BOTH English (US) and Persian (IR) are enabled
     * so the user can immediately swipe `< en/fa >` on the spacebar out-of-the-box.
     */
    fun ensureFirstInstallDefaultSubtypes(
        context: Context,
        resourceSubtypesByLocale: Map<Locale, List<InputMethodSubtype>>
    ) {
        val prefs = context.prefs()
        ensureUxV2Upgrade(context, resourceSubtypesByLocale)
        if (prefs.getBoolean(PREF_INITIAL_SUBTYPES_DONE, false)) return
        val existingPref = prefs.getString(Settings.PREF_ENABLED_SUBTYPES, Defaults.PREF_ENABLED_SUBTYPES).orEmpty()
        if (existingPref.isNotBlank()) {
            prefs.edit { putBoolean(PREF_INITIAL_SUBTYPES_DONE, true) }
            return
        }

        val allResourceSubtypes = resourceSubtypesByLocale.values.flatten()
        val enSubtype = allResourceSubtypes.firstOrNull { it.locale().language == "en" }
        val faSubtype = allResourceSubtypes.firstOrNull { it.locale().language == "fa" }
        val defaults = listOfNotNull(enSubtype, faSubtype)

        if (defaults.isNotEmpty()) {
            val settingsSubtypes = defaults.map {
                with(helium314.keyboard.latin.settings.SettingsSubtype) { it.toSettingsSubtype() }
            }
            val prefStr = SubtypeSettings.createPrefSubtypes(settingsSubtypes)
            val sysLang = getSystemPrimaryLocale().language
            val initialSelected = if (sysLang == "fa" && faSubtype != null) faSubtype else (enSubtype ?: defaults.first())
            val selectedStr = with(helium314.keyboard.latin.settings.SettingsSubtype) { initialSelected.toSettingsSubtype().toPref() }

            prefs.edit {
                putString(Settings.PREF_ENABLED_SUBTYPES, prefStr)
                if (prefs.getString(Settings.PREF_SELECTED_SUBTYPE, "").isNullOrBlank()) {
                    putString(Settings.PREF_SELECTED_SUBTYPE, selectedStr)
                }
                putBoolean(PREF_INITIAL_SUBTYPES_DONE, true)
            }
        }
    }

    private fun ensureUxV2Upgrade(
        context: Context,
        resourceSubtypesByLocale: Map<Locale, List<InputMethodSubtype>>
    ) {
        val prefs = context.prefs()
        if (prefs.getBoolean(PREF_UX_V2_MIGRATED, false)) return

        val allResourceSubtypes = resourceSubtypesByLocale.values.flatten()
        val existingEnabled = prefs.getString(Settings.PREF_ENABLED_SUBTYPES, "").orEmpty()

        prefs.edit {
            // Enable crisp haptic feedback & expandable uniform toolbar on v2 UX upgrade
            putBoolean(Settings.PREF_VIBRATE_ON, true)
            putBoolean(Settings.PREF_ACCENT_SHIFTED_ICON, true)
            putString(Settings.PREF_TOOLBAR_MODE, "EXPANDABLE")
            putString(Settings.PREF_PINNED_TOOLBAR_KEYS, helium314.keyboard.latin.utils.defaultPinnedToolbarPref)
            putString(Settings.PREF_TOOLBAR_KEYS, helium314.keyboard.latin.utils.defaultToolbarPref)

            // Refresh saved built-in subtypes so updated Persian Shift & Numpad extraValues take effect immediately
            if (existingEnabled.isNotBlank()) {
                val refreshed = SubtypeSettings.createSettingsSubtypes(existingEnabled).map { saved ->
                    val matchingRes = allResourceSubtypes.firstOrNull { it.locale().language == saved.locale.language }
                    if (matchingRes != null && !saved.isAdditionalSubtype(prefs)) {
                        with(helium314.keyboard.latin.settings.SettingsSubtype) { matchingRes.toSettingsSubtype() }
                    } else {
                        saved
                    }
                }
                putString(Settings.PREF_ENABLED_SUBTYPES, SubtypeSettings.createPrefSubtypes(refreshed))
            }

            val existingSelected = prefs.getString(Settings.PREF_SELECTED_SUBTYPE, "").orEmpty()
            if (existingSelected.isNotBlank()) {
                val selLang = with(helium314.keyboard.latin.settings.SettingsSubtype) {
                    existingSelected.toSettingsSubtype().locale.language
                }
                val matchingSel = allResourceSubtypes.firstOrNull { it.locale().language == selLang }
                if (matchingSel != null) {
                    val newSelStr = with(helium314.keyboard.latin.settings.SettingsSubtype) {
                        matchingSel.toSettingsSubtype().toPref()
                    }
                    putString(Settings.PREF_SELECTED_SUBTYPE, newSelStr)
                }
            }

            putBoolean(PREF_UX_V2_MIGRATED, true)
        }
    }

    /**
     * Fallback default subtypes if user disables everything: always return English (US) + Persian (IR).
     */
    fun resolveDefaultFallbackSubtypes(
        resourceSubtypesByLocale: Map<Locale, List<InputMethodSubtype>>
    ): List<InputMethodSubtype> {
        val all = resourceSubtypesByLocale.values.flatten()
        val en = all.firstOrNull { it.locale().language == "en" }
        val fa = all.firstOrNull { it.locale().language == "fa" }
        val pair = listOfNotNull(en, fa)
        return pair.ifEmpty { all.take(1) }
    }
}
