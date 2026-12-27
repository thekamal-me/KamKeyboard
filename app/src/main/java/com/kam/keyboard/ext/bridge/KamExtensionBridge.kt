package com.kam.keyboard.ext.bridge

import android.view.View
import android.widget.FrameLayout
import com.kam.keyboard.ext.ui.QuickGridMenuView
import com.kam.keyboard.ext.ui.SpacebarLanguageCardView
import com.kam.keyboard.ext.ui.StickyPunctuationManager
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R

/**
 * Single-point non-invasive bridge between HeliBoard's core IME lifecycle
 * and all isolated `com.kam.keyboard.ext.*` modules.
 */
object KamExtensionBridge {

    private var activeOverlayType: String? = null
    private var activeTopBarType: String? = null
    private var spaceLanguageCard: SpacebarLanguageCardView? = null

    private var onOpenVaultHandler: ((LatinIME, FrameLayout) -> Unit)? = null
    private var onOpenVoiceHandler: ((LatinIME, FrameLayout) -> Unit)? = null
    private var onOpenAiHandler: ((LatinIME, FrameLayout) -> Unit)? = null
    private var onImeCreatedHandler: ((LatinIME) -> Unit)? = null
    private var onImeDestroyedHandler: (() -> Unit)? = null

    fun registerVaultHandler(handler: (LatinIME, FrameLayout) -> Unit) {
        onOpenVaultHandler = handler
    }

    fun registerVoiceHandler(handler: (LatinIME, FrameLayout) -> Unit) {
        onOpenVoiceHandler = handler
    }

    fun registerAiHandler(handler: (LatinIME, FrameLayout) -> Unit) {
        onOpenAiHandler = handler
    }

    fun registerLifecycleHandlers(
        onCreate: (LatinIME) -> Unit,
        onDestroy: () -> Unit
    ) {
        onImeCreatedHandler = onCreate
        onImeDestroyedHandler = onDestroy
    }

    @JvmStatic
    fun onImeCreated(latinIME: LatinIME) {
        onImeCreatedHandler?.invoke(latinIME)
    }

    @JvmStatic
    fun onImeDestroyed() {
        dismissAllPanels()
        onImeDestroyedHandler?.invoke()
    }

    private var aiConfiguredChecker: ((android.content.Context) -> Boolean)? = null

    fun registerAiConfiguredChecker(checker: (android.content.Context) -> Boolean) {
        aiConfiguredChecker = checker
    }

    @JvmStatic
    fun isAiConfigured(context: android.content.Context): Boolean {
        return aiConfiguredChecker?.invoke(context) ?: false
    }

    @JvmStatic
    fun onInputViewHidden() {
        dismissAllPanels()
    }

    private fun getTopPanelSlot(): FrameLayout? {
        val wrapper = KeyboardSwitcher.getInstance().wrapperView ?: return null
        val rootParent = wrapper.parent as? View ?: return null
        return rootParent.findViewById(R.id.kam_top_panel_slot)
    }

    private fun getOverlaySlot(): FrameLayout? {
        val wrapper = KeyboardSwitcher.getInstance().wrapperView ?: return null
        return wrapper.findViewById(R.id.kam_overlay_slot)
    }

    @JvmStatic
    fun dismissOverlay() {
        val slot = getOverlaySlot()
        slot?.removeAllViews()
        slot?.visibility = View.GONE
        activeOverlayType = null
        spaceLanguageCard = null
    }

    @JvmStatic
    fun updateSpaceLanguageCard(deltaX: Int, commitThresholdPx: Int) {
        val slot = getOverlaySlot() ?: return
        // Do not overwrite an open modal overlay like Vault or Quick Menu
        if (activeOverlayType != null && activeOverlayType != "space_lang_card" && slot.visibility == View.VISIBLE) {
            return
        }
        var card = spaceLanguageCard
        if (card == null || card.parent !== slot) {
            slot.removeAllViews()
            card = SpacebarLanguageCardView(slot.context)
            slot.addView(card, card.createAnchorLayoutParams())
            spaceLanguageCard = card
            activeOverlayType = "space_lang_card"
        }
        slot.isClickable = false
        slot.isFocusable = false
        slot.visibility = View.VISIBLE
        slot.bringToFront()
        card.updatePreview(deltaX, commitThresholdPx)
    }

    @JvmStatic
    fun hideSpaceLanguageCard() {
        if (activeOverlayType == "space_lang_card") {
            dismissOverlay()
        } else {
            spaceLanguageCard = null
        }
    }

    @JvmStatic
    fun dismissTopPanel() {
        val slot = getTopPanelSlot()
        slot?.removeAllViews()
        slot?.visibility = View.GONE
        activeTopBarType = null
    }

    @JvmStatic
    fun dismissAllPanels() {
        dismissOverlay()
        dismissTopPanel()
    }

    /**
     * Handles Kam-specific toolbar & special key codes. Returns true if consumed.
     */
    @JvmStatic
    fun handleKeyCode(latinIME: LatinIME, primaryCode: Int): Boolean {
        return when (primaryCode) {
            KeyCode.KAM_QUICK_MENU -> {
                toggleQuickGridMenu(latinIME)
                true
            }
            KeyCode.KAM_VAULT -> {
                toggleVaultOverlay(latinIME)
                true
            }
            KeyCode.VOICE_INPUT -> {
                toggleVoiceTopBar(latinIME)
                true
            }
            KeyCode.KAM_AI -> {
                toggleAiTopBar(latinIME)
                true
            }
            else -> {
                if (StickyPunctuationManager.isStickyPopupCode(primaryCode)) {
                    StickyPunctuationManager.handlePopupSelection(latinIME, primaryCode)
                } else {
                    false
                }
            }
        }
    }

    private fun toggleQuickGridMenu(latinIME: LatinIME) {
        val slot = getOverlaySlot() ?: return
        if (activeOverlayType == "quick_menu" && slot.visibility == View.VISIBLE) {
            dismissOverlay()
            return
        }
        slot.removeAllViews()
        val menu = QuickGridMenuView(slot.context, latinIME) {
            dismissOverlay()
        }
        slot.addView(menu)
        slot.visibility = View.VISIBLE
        slot.bringToFront()
        activeOverlayType = "quick_menu"
    }

    private fun toggleVaultOverlay(latinIME: LatinIME) {
        val slot = getOverlaySlot() ?: return
        if (activeOverlayType == "vault" && slot.visibility == View.VISIBLE) {
            dismissOverlay()
            return
        }
        val handler = onOpenVaultHandler ?: return
        slot.removeAllViews()
        activeOverlayType = "vault"
        slot.visibility = View.VISIBLE
        slot.bringToFront()
        handler(latinIME, slot)
    }

    private fun toggleVoiceTopBar(latinIME: LatinIME) {
        val slot = getTopPanelSlot() ?: return
        if (activeTopBarType == "voice" && slot.visibility == View.VISIBLE) {
            dismissTopPanel()
            return
        }
        val handler = onOpenVoiceHandler
        if (handler == null) {
            KeyboardSwitcher.getInstance().showToast("Voice module initializing…", true)
            return
        }
        slot.removeAllViews()
        activeTopBarType = "voice"
        slot.visibility = View.VISIBLE
        handler(latinIME, slot)
    }

    private fun toggleAiTopBar(latinIME: LatinIME) {
        val slot = getTopPanelSlot() ?: return
        if (activeTopBarType == "ai" && slot.visibility == View.VISIBLE) {
            dismissTopPanel()
            return
        }
        val handler = onOpenAiHandler ?: return
        slot.removeAllViews()
        activeTopBarType = "ai"
        slot.visibility = View.VISIBLE
        handler(latinIME, slot)
    }
}
