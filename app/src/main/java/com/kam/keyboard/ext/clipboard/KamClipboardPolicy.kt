package com.kam.keyboard.ext.clipboard

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.kam.keyboard.ext.security.KamOpSecGuard
import com.kam.keyboard.ext.theme.KamTypography
import com.kam.keyboard.ext.vault.VaultRepository
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.ClipboardHistoryEntry
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.settings.Settings
import java.io.File
import kotlin.math.roundToInt

/**
 * Isolated Clipboard Policy & Long-Press Action Menu for Kam Keyboard:
 * 1. Enforces strict permanent 80-item FIFO queue on non-pinned SQLite clipboard entries
 *    (deleting oldest entry + associated image file when item #81 arrives).
 * 2. Renders the Long-Press Action Sheet on any clipboard item:
 *    - Send to Laptop (KamSync)
 *    - Send to Webhook
 *    - Save to Permanent Vault
 *    - Delete
 */
object KamClipboardPolicy {
    const val MAX_FIFO_HISTORY_ITEMS = 80

    var onSendToLaptopHandler: ((Context, ClipboardHistoryEntry) -> Unit)? = null
    var onSendToWebhookHandler: ((Context, ClipboardHistoryEntry) -> Unit)? = null
    var onVaultSavedSyncHandler: ((Context) -> Unit)? = null
    var onNewLocalClipRecorded: ((Context, ClipboardHistoryEntry) -> Unit)? = null

    fun notifyLocalClipAdded(context: Context?, entry: ClipboardHistoryEntry?) {
        if (context == null || entry == null) return
        onNewLocalClipRecorded?.invoke(context.applicationContext, entry)
    }

    /**
     * Returns the list of excess oldest non-pinned entries beyond MAX_FIFO_HISTORY_ITEMS (80).
     */
    fun computeEntriesToEvict(cache: List<ClipboardHistoryEntry>): List<ClipboardHistoryEntry> {
        val nonPinned = cache.filter { !it.isPinned }.sortedByDescending { it.timeStamp }
        if (nonPinned.size <= MAX_FIFO_HISTORY_ITEMS) return emptyList()
        return nonPinned.drop(MAX_FIFO_HISTORY_ITEMS)
    }

    fun showLongPressMenu(
        context: Context,
        entry: ClipboardHistoryEntry,
        onDeleteConfirmed: () -> Unit
    ) {
        val wrapper = KeyboardSwitcher.getInstance().wrapperView ?: return
        val slot = wrapper.findViewById<FrameLayout>(R.id.kam_overlay_slot) ?: return

        val colors = Settings.getValues().mColors
        val bgColor = colors.get(ColorType.MAIN_BACKGROUND)
        val cardColor = colors.get(ColorType.KEY_BACKGROUND)
        val textColor = colors.get(ColorType.KEY_TEXT)
        val subColor = colors.get(ColorType.KEY_HINT_TEXT)

        fun dp(v: Int): Int =
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).roundToInt()

        fun dismiss() {
            slot.removeAllViews()
            slot.visibility = View.GONE
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(bgColor)
            isClickable = true
            isFocusable = true
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                wrapper.height.coerceAtLeast(dp(210))
            )
            setOnClickListener { dismiss() }
        }

        val previewTv = TextView(context).apply {
            val label = if (entry.filename != null) "[Image] ${entry.text.orEmpty()}".trim() else entry.text.orEmpty()
            text = label
            setTextColor(subColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = KamTypography.resolve(label, KamTypography.getInter(context))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        container.addView(previewTv)

        fun addActionRow(title: String, isDanger: Boolean = false, action: () -> Unit) {
            val btn = TextView(context).apply {
                text = title
                setTextColor(if (isDanger) Color.parseColor("#EF4444") else textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = KamTypography.resolve(title, KamTypography.getInter(context))
                background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(cardColor)
                }
                setPadding(dp(14), dp(10), dp(14), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
                setOnClickListener {
                    dismiss()
                    action()
                }
            }
            container.addView(btn)
        }

        // 1. Send to Laptop (KamSync)
        addActionRow(context.getString(R.string.kam_clip_send_laptop)) {
            val handler = onSendToLaptopHandler
            if (handler != null) {
                handler(context, entry)
            } else {
                KeyboardSwitcher.getInstance().showToast("Pair laptop in KamSync Settings first", true)
            }
        }

        // 2. Send to Webhook
        addActionRow(context.getString(R.string.kam_clip_send_webhook)) {
            val handler = onSendToWebhookHandler
            if (handler != null) {
                handler(context, entry)
            } else {
                KeyboardSwitcher.getInstance().showToast("Configure a Webhook URL in Settings first", true)
            }
        }

        // 3. Save to Permanent Vault
        if (!entry.text.isNullOrBlank() && entry.filename == null) {
            addActionRow(context.getString(R.string.kam_clip_save_vault)) {
                if (KamOpSecGuard.shouldBlock(context, entry.text)) {
                    KeyboardSwitcher.getInstance().showToast(context.getString(R.string.kam_opsec_blocked), true)
                } else {
                    VaultRepository.saveItem(context, content = entry.text)
                    onVaultSavedSyncHandler?.invoke(context)
                    KeyboardSwitcher.getInstance().showToast("Saved to Permanent Vault ✓", true)
                }
            }
        }

        // 4. Delete
        addActionRow(context.getString(R.string.kam_clip_delete), isDanger = true) {
            onDeleteConfirmed()
        }

        slot.removeAllViews()
        slot.addView(container)
        slot.visibility = View.VISIBLE
        slot.bringToFront()
    }

    fun resolveClipboardFile(entry: ClipboardHistoryEntry): File? {
        val name = entry.filename ?: return null
        return runCatching { File(ClipboardDao.clipFilesDir, name) }.getOrNull()?.takeIf { it.exists() }
    }
}
