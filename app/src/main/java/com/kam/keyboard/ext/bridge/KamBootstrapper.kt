package com.kam.keyboard.ext.bridge

import android.content.Context
import com.kam.keyboard.ext.ai.AiConfig
import com.kam.keyboard.ext.ai.AiSlidingPanelView
import com.kam.keyboard.ext.clipboard.KamClipboardPolicy
import com.kam.keyboard.ext.clipboard.ScreenshotClipboardWatcher
import com.kam.keyboard.ext.sync.KamSyncManager
import com.kam.keyboard.ext.sync.WebhookDispatcher
import com.kam.keyboard.ext.vault.VaultPanelView
import com.kam.keyboard.ext.voice.InlineVoiceBarView
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs

/**
 * Bootstraps all isolated `com.kam.keyboard.ext.*` modules once at Application startup.
 */
object KamBootstrapper {
    @Volatile
    private var initialized = false

    var requestVaultSyncToLaptop: ((Context) -> Unit)? = null

    private const val PREF_MIG_PREDICTIONS_V130 = "kam_mig_predictions_v130"
    private const val PREF_MIG_SAMSUNG_LANDSCAPE_V150 = "kam_mig_samsung_landscape_v150"

    fun init(appContext: Context) {
        if (initialized) return
        initialized = true

        // One-time migration so upgraded devices immediately show word predictions in Gemini, Compose & Web inputs
        runCatching {
            val prefs = appContext.prefs()
            if (!prefs.getBoolean(PREF_MIG_PREDICTIONS_V130, false)) {
                prefs.edit()
                    .putBoolean(Settings.PREF_SHOW_SUGGESTIONS, true)
                    .putBoolean(Settings.PREF_ALWAYS_SHOW_SUGGESTIONS, true)
                    .putBoolean(Settings.PREF_ALWAYS_SHOW_SUGGESTIONS_EXCEPT_WEB_TEXT, false)
                    .putBoolean(Settings.PREF_AUTO_HIDE_TOOLBAR, true)
                    .putBoolean(PREF_MIG_PREDICTIONS_V130, true)
                    .apply()
            }
            if (!prefs.getBoolean(PREF_MIG_SAMSUNG_LANDSCAPE_V150, false)) {
                prefs.edit()
                    .putBoolean(Settings.PREF_ENABLE_SPLIT_KEYBOARD_LANDSCAPE, true)
                    .putBoolean(Settings.PREF_ENABLE_SPLIT_KEYBOARD_FOLDED_LANDSCAPE, true)
                    .putBoolean(PREF_MIG_SAMSUNG_LANDSCAPE_V150, true)
                    .apply()
            }
        }

        KamSyncManager.init(appContext)
        ScreenshotClipboardWatcher.init(appContext)
        requestVaultSyncToLaptop = { ctx -> KamSyncManager.syncVaultNow(ctx) }

        // Wire Clipboard Long-Press actions & automatic background sync to KamSync & WebhookDispatcher
        KamClipboardPolicy.onSendToLaptopHandler = { ctx, entry ->
            KamSyncManager.sendClipboardEntryToLaptop(ctx, entry)
        }
        KamClipboardPolicy.onSendToWebhookHandler = { ctx, entry ->
            WebhookDispatcher.sendEntry(ctx, entry)
        }
        KamClipboardPolicy.onVaultSavedSyncHandler = { ctx ->
            KamSyncManager.syncVaultNow(ctx)
        }
        KamClipboardPolicy.onNewLocalClipRecorded = { ctx, entry ->
            KamSyncManager.onLocalClipboardAdded(ctx, entry)
        }

        // Wire LatinIME lifecycle to maintain LAN WebSocket sync & scan recent screenshots
        KamExtensionBridge.registerLifecycleHandlers(
            onCreate = { ime ->
                ScreenshotClipboardWatcher.init(ime)
                KamSyncManager.connectIfPaired(ime)
            },
            onWindowShown = { ime ->
                ScreenshotClipboardWatcher.scanRecentScreenshots(ime, lookbackSec = 120L)
                KamSyncManager.onKeyboardShown(ime)
            },
            onDestroy = { KamSyncManager.disconnect() }
        )

        // 1. BYOK AI configuration visibility check
        KamExtensionBridge.registerAiConfiguredChecker { ctx ->
            AiConfig.isConfigured(ctx)
        }

        // 2. Permanent Vault Panel
        KamExtensionBridge.registerVaultHandler { latinIME, slot ->
            val view = VaultPanelView(
                context = slot.context,
                latinIME = latinIME,
                onSyncVaultRequested = { KamSyncManager.syncVaultNow(appContext) },
                onDismiss = { KamExtensionBridge.dismissOverlay() }
            )
            slot.addView(view)
        }

        // 3. Inline Voice Bar (Persian & English SpeechRecognizer without closing keyboard)
        KamExtensionBridge.registerVoiceHandler { latinIME, slot ->
            val view = InlineVoiceBarView(
                context = slot.context,
                latinIME = latinIME,
                onClose = { KamExtensionBridge.dismissTopPanel() }
            )
            slot.addView(view)
        }

        // 4. Sliding BYOK AI Assistant Panel (disabled when unconfigured or in Incognito)
        KamExtensionBridge.registerAiHandler { latinIME, slot ->
            if (Settings.getValues().mIncognitoModeEnabled || !AiConfig.isConfigured(slot.context)) {
                KamExtensionBridge.dismissTopPanel()
                return@registerAiHandler
            }
            val view = AiSlidingPanelView(
                context = slot.context,
                latinIME = latinIME,
                onClose = { KamExtensionBridge.dismissTopPanel() }
            )
            slot.addView(view)
        }
    }
}
