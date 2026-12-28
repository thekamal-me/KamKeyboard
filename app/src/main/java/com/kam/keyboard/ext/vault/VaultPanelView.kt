package com.kam.keyboard.ext.vault

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.kam.keyboard.ext.security.KamOpSecGuard
import com.kam.keyboard.ext.theme.KamTypography
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.ResourceUtils
import kotlin.math.roundToInt

/**
 * Permanent Vault Panel (Emails, Links, Fixed Notes) accessible via dedicated icon
 * right next to the Clipboard icon in the top bar.
 * Supports one-tap insertion into the active text field and syncs with KamSync Desktop.
 */
class VaultPanelView(
    context: Context,
    private val latinIME: LatinIME,
    private val onSyncVaultRequested: (() -> Unit)? = null,
    private val onDismiss: () -> Unit
) : LinearLayout(context) {

    private var activeCategory = "all"
    private val listContainer: LinearLayout
    private val addFormContainer: LinearLayout
    private val chipViews = mutableMapOf<String, TextView>()

    private val bgColor: Int
    private val cardColor: Int
    private val textColor: Int
    private val subTextColor: Int
    private val accentColor: Int

    init {
        orientation = VERTICAL
        val colors = Settings.getValues().mColors
        bgColor = colors.get(ColorType.MAIN_BACKGROUND)
        cardColor = colors.get(ColorType.KEY_BACKGROUND)
        textColor = colors.get(ColorType.KEY_TEXT)
        subTextColor = colors.get(ColorType.KEY_HINT_TEXT)
        accentColor = colors.get(ColorType.ACTION_KEY_BACKGROUND)

        setBackgroundColor(bgColor)
        isClickable = true
        isFocusable = true
        setPadding(dp(10), dp(8), dp(10), dp(8))

        val kbHeight = ResourceUtils.getKeyboardHeight(resources, Settings.getValues())
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            kbHeight.coerceAtLeast(dp(220))
        )

        // Header Row: Back/Close + Title + Sync + Add
        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }

        val closeBtn = createPillButton("<", cardColor, textColor) { onDismiss() }
        val titleTv = TextView(context).apply {
            val t = context.getString(R.string.kam_vault_title)
            text = t
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = KamTypography.resolve(t, KamTypography.getInter(context))
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(8)
            }
        }

        val syncBtn = createPillButton("⟳", cardColor, textColor) {
            onSyncVaultRequested?.invoke()
            KeyboardSwitcher.getInstance().showToast("Syncing Vault with KamSync…", true)
            refreshList()
            postDelayed({ refreshList() }, 750L)
            postDelayed({ refreshList() }, 1800L)
        }

        val addBtn = createPillButton(context.getString(R.string.kam_vault_add), accentColor, Color.WHITE) {
            addFormContainer.visibility = if (addFormContainer.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }.apply {
            (layoutParams as? MarginLayoutParams)?.marginStart = dp(6)
        }

        header.addView(closeBtn)
        header.addView(titleTv)
        header.addView(syncBtn)
        header.addView(addBtn)
        addView(header)

        // Category Filter Chips Row
        val chipScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
                bottomMargin = dp(6)
            }
        }
        val chipRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        val cats = listOf(
            "all" to context.getString(R.string.kam_vault_cat_all),
            "email" to context.getString(R.string.kam_vault_cat_email),
            "link" to context.getString(R.string.kam_vault_cat_link),
            "note" to context.getString(R.string.kam_vault_cat_note)
        )
        cats.forEach { (code, label) ->
            val chip = TextView(context).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = KamTypography.resolve(label, KamTypography.getInter(context))
                setPadding(dp(11), dp(5), dp(11), dp(5))
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(6)
                }
                setOnClickListener {
                    activeCategory = code
                    updateChipStyles()
                    refreshList()
                }
            }
            chipViews[code] = chip
            chipRow.addView(chip)
        }
        chipScroll.addView(chipRow)
        addView(chipScroll)

        // Quick Add Form (adds current clipboard or selected text to Vault with 1 tap!)
        addFormContainer = buildQuickAddBar()
        addView(addFormContainer)

        // Scrollable Vault Cards List
        val scroll = ScrollView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
        }
        listContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        scroll.addView(listContainer)
        addView(scroll)

        updateChipStyles()
        refreshList()
    }

    private fun buildQuickAddBar(): LinearLayout {
        return LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(cardColor)
            }
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            }

            val hintTv = TextView(context).apply {
                val clipPreview = latinIME.clipboardHistoryManager.getPrimaryClipIfText().orEmpty().trim()
                val selPreview = latinIME.currentInputConnection?.getSelectedText(0)?.toString().orEmpty().trim()
                val candidate = selPreview.ifEmpty { clipPreview }
                text = if (candidate.isNotEmpty()) candidate else "Copy or select text first, then tap Save"
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            }

            val saveBtn = createPillButton("Save", accentColor, Color.WHITE) {
                val sel = latinIME.currentInputConnection?.getSelectedText(0)?.toString().orEmpty().trim()
                val clip = latinIME.clipboardHistoryManager.getPrimaryClipIfText().orEmpty().trim()
                val toSave = sel.ifEmpty { clip }
                if (toSave.isEmpty()) {
                    KeyboardSwitcher.getInstance().showToast("Select or copy text first", true)
                    return@createPillButton
                }
                if (KamOpSecGuard.shouldBlock(context, toSave)) {
                    KeyboardSwitcher.getInstance().showToast(context.getString(R.string.kam_opsec_blocked), true)
                    return@createPillButton
                }
                val cat = if (activeCategory == "all") null else activeCategory
                VaultRepository.saveItem(context, content = toSave, category = cat)
                onSyncVaultRequested?.invoke()
                visibility = View.GONE
                refreshList()
            }

            addView(hintTv)
            addView(saveBtn)
        }
    }

    private fun updateChipStyles() {
        chipViews.forEach { (code, tv) ->
            val selected = code == activeCategory
            tv.setTextColor(if (selected) Color.WHITE else textColor)
            tv.background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(if (selected) accentColor else cardColor)
            }
        }
    }

    fun refreshList() {
        listContainer.removeAllViews()
        val items = VaultRepository.getAll(context, activeCategory)
        if (items.isEmpty()) {
            val emptyTv = TextView(context).apply {
                val s = context.getString(R.string.kam_vault_empty)
                text = s
                setTextColor(subTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = KamTypography.resolve(s, KamTypography.getInter(context))
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(28), dp(16), dp(28))
            }
            listContainer.addView(emptyTv)
            return
        }

        items.forEach { item ->
            val card = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    cornerRadius = dp(11).toFloat()
                    setColor(cardColor)
                }
                setPadding(dp(11), dp(9), dp(9), dp(9))
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(6)
                }
                setOnClickListener {
                    latinIME.onTextInput(item.content)
                }
            }

            val textCol = LinearLayout(context).apply {
                orientation = VERTICAL
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            }

            if (item.title.isNotBlank()) {
                val titleView = TextView(context).apply {
                    text = item.title
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    typeface = KamTypography.resolve(item.title, KamTypography.getInter(context))
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                textCol.addView(titleView)
            }

            val bodyView = TextView(context).apply {
                text = item.content
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = KamTypography.resolve(item.content, KamTypography.getInter(context))
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            }
            textCol.addView(bodyView)

            val delBtn = TextView(context).apply {
                text = "✕"
                setTextColor(subTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(dp(8), dp(4), dp(8), dp(4))
                setOnClickListener {
                    VaultRepository.deleteItem(context, item.id)
                    onSyncVaultRequested?.invoke()
                    refreshList()
                }
            }

            card.addView(textCol)
            card.addView(delBtn)
            listContainer.addView(card)
        }
    }

    private fun createPillButton(textStr: String, bg: Int, fg: Int, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = textStr
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = KamTypography.resolve(textStr, KamTypography.getInter(context))
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(9).toFloat()
                setColor(bg)
            }
            setPadding(dp(11), dp(6), dp(11), dp(6))
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
            setOnClickListener { onClick() }
        }
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).roundToInt()
}
