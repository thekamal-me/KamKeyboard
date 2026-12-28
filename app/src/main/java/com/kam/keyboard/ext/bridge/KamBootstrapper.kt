package com.kam.keyboard.ext.bridge

import android.content.Context
import com.kam.keyboard.ext.ai.AiConfig
import com.kam.keyboard.ext.ai.AiSlidingPanelView
import com.kam.keyboard.ext.clipboard.KamClipboardPolicy
import com.kam.keyboard.ext.sync.KamSyncManager
import com.kam.keyboard.ext.sync.WebhookDispatcher
import com.kam.keyboard.ext.vault.VaultPanelView
import com.kam.keyboard.ext.voice.InlineVoiceBarView
import helium314.keyboard.latin.settings.Settings

/**
 * Bootstraps all isolated `com.kam.keyboard.ext.*` modules once at Application startup.
 */
object KamBootstrapper {
    @Volatile
    private var initialized = false

    var requestVaultSyncToLaptop: ((Context) -> Unit)? = null

    fun init(appContext: Context) {
        if (initialized) return
        initialized = true

        KamSyncManager.init(appContext)
        requestVaultSyncToLaptop = { ctx -> KamSyncManager.syncVaultNow(ctx) }

        // Wire Clipboard Long-Press actions to KamSync & WebhookDispatcher
        KamClipboardPolicy.onSendToLaptopHandler = { ctx, entry ->
            KamSyncManager.sendClipboardEntryToLaptop(ctx, entry)
        }
        KamClipboardPolicy.onSendToWebhookHandler = { ctx, entry ->
            WebhookDispatcher.sendEntry(ctx, entry)
        }
        KamClipboardPolicy.onVaultSavedSyncHandler = { ctx ->
            KamSyncManager.syncVaultNow(ctx)
        }

        // Wire LatinIME lifecycle to maintain LAN WebSocket sync when paired
        KamExtensionBridge.registerLifecycleHandlers(
            onCreate = { ime -> KamSyncManager.connectIfPaired(ime) },
            onWindowShown = { ime -> KamSyncManager.onKeyboardShown(ime) },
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
