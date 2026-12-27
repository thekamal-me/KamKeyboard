package com.kam.keyboard.ext.ai

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.ExtractedTextRequest
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.kam.keyboard.ext.security.KamOpSecGuard
import com.kam.keyboard.ext.theme.KamTypography
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Lightweight Sliding BYOK AI Assistant Panel above the keyboard with 3 tabs:
 * 1. Editor    (fix grammar, spelling, punctuation & Persian half-space ZWNJ)
 * 2. Tone      (Formal, Friendly, Concise, B2B Professional)
 * 3. Translate (1-tap translation between the 5 keyboard languages: FA, EN, TR, KU, CKB)
 * Includes one-tap Replace and Insert actions on the active input field.
 */
class AiSlidingPanelView(
    context: Context,
    private val latinIME: LatinIME,
    private val onClose: () -> Unit
) : LinearLayout(context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeJob: Job? = null
    private var activeTab = "editor" // "editor" | "tone" | "translate"
    private var latestOutput: String = ""
    private var usedSelectionOnly: Boolean = false

    private val tabViews = mutableMapOf<String, TextView>()
    private val actionsStrip: LinearLayout
    private val resultText: TextView
    private val applyRow: LinearLayout

    private val bgColor: Int
    private val cardColor: Int
    private val textColor: Int
    private val subColor: Int
    private val accentColor: Int

    init {
        orientation = VERTICAL
        val colors = Settings.getValues().mColors
        bgColor = colors.get(ColorType.STRIP_BACKGROUND)
        cardColor = colors.get(ColorType.KEY_BACKGROUND)
        textColor = colors.get(ColorType.KEY_TEXT)
        subColor = colors.get(ColorType.KEY_HINT_TEXT)
        accentColor = colors.get(ColorType.ACTION_KEY_BACKGROUND)

        setBackgroundColor(bgColor)
        setPadding(dp(10), dp(7), dp(10), dp(8))
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        // Top Tabs Bar: `<` Close + Editor | Tone | Translate
        val topRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }

        val closeBtn = createChip("<", cardColor, textColor) {
            activeJob?.cancel()
            onClose()
        }
        topRow.addView(closeBtn)

        val tabs = listOf(
            "editor" to context.getString(R.string.kam_ai_tab_editor),
            "tone" to context.getString(R.string.kam_ai_tab_tone),
            "translate" to context.getString(R.string.kam_ai_tab_translate)
        )
        tabs.forEach { (id, label) ->
            val tv = createChip(label, cardColor, textColor) {
                activeTab = id
                refreshTabUi()
            }.apply {
                (layoutParams as MarginLayoutParams).marginStart = dp(6)
            }
            tabViews[id] = tv
            topRow.addView(tv)
        }
        addView(topRow)

        // Dynamic Action Chips Strip per Tab
        val hScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(7)
            }
        }
        actionsStrip = LinearLayout(context).apply { orientation = HORIZONTAL }
        hScroll.addView(actionsStrip)
        addView(hScroll)

        // Output Preview Box (clamped to 3 lines)
        resultText = TextView(context).apply {
            text = "Select or type text in the field, then tap an action above."
            setTextColor(subColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = KamTypography.getInter(context)
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(cardColor)
            }
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(7)
            }
        }
        addView(resultText)

        // Replace / Insert Buttons Row
        applyRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.END
            visibility = View.GONE
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        }

        val insertBtn = createChip(context.getString(R.string.kam_ai_insert_btn), cardColor, textColor) {
            if (latestOutput.isNotEmpty()) {
                latinIME.onTextInput(latestOutput)
                onClose()
            }
        }
        val replaceBtn = createChip(context.getString(R.string.kam_ai_replace_btn), accentColor, Color.WHITE) {
            if (latestOutput.isNotEmpty()) {
                replaceCurrentFieldText(latestOutput)
                onClose()
            }
        }.apply {
            (layoutParams as MarginLayoutParams).marginStart = dp(6)
        }
        applyRow.addView(insertBtn)
        applyRow.addView(replaceBtn)
        addView(applyRow)

        refreshTabUi()
    }

    private fun refreshTabUi() {
        tabViews.forEach { (id, tv) ->
            val sel = id == activeTab
            tv.setTextColor(if (sel) Color.WHITE else textColor)
            tv.background = GradientDrawable().apply {
                cornerRadius = dp(9).toFloat()
                setColor(if (sel) accentColor else cardColor)
            }
        }

        actionsStrip.removeAllViews()
        when (activeTab) {
            "editor" -> {
                addActionChip(context.getString(R.string.kam_ai_fix_btn)) {
                    executeTask(
                        "You are an expert multilingual copy-editor. Fix spelling, grammar, punctuation, and Persian half-spaces (ZWNJ / نیم‌فاصله) in the user's text while keeping the exact language and meaning. Output ONLY the corrected text with no explanations or quotes."
                    )
                }
            }
            "tone" -> {
                listOf(
                    context.getString(R.string.kam_ai_tone_formal) to "formal and polite",
                    context.getString(R.string.kam_ai_tone_friendly) to "warm and friendly",
                    context.getString(R.string.kam_ai_tone_concise) to "concise and direct",
                    context.getString(R.string.kam_ai_tone_b2b) to "executive B2B professional"
                ).forEach { (label, style) ->
                    addActionChip(label) {
                        executeTask(
                            "Rewrite the user's text in the SAME language with a $style tone, observing proper Persian ZWNJ if Persian. Output ONLY the rewritten text without quotes or commentary."
                        )
                    }
                }
            }
            "translate" -> {
                listOf(
                    "فارسی" to "Persian (Farsi, observing proper ZWNJ half-spaces)",
                    "English" to "English (US)",
                    "Türkçe" to "Turkish",
                    "Kurmancî" to "Kurdish (Kurmanji, Hawar Latin script)",
                    "سۆرانی" to "Kurdish (Sorani, Central Kurdish Arabic script)"
                ).forEach { (label, targetLang) ->
                    addActionChip("→ $label") {
                        executeTask(
                            "Translate the user's text naturally and accurately into $targetLang. Output ONLY the translated text with no explanations or quotes."
                        )
                    }
                }
            }
        }
    }

    private fun addActionChip(label: String, onClick: () -> Unit) {
        val chip = createChip(label, cardColor, textColor, onClick).apply {
            (layoutParams as MarginLayoutParams).marginEnd = dp(6)
        }
        actionsStrip.addView(chip)
    }

    private fun readFieldOrSelection(): Pair<String, Boolean> {
        val ic = latinIME.currentInputConnection ?: return "" to false
        val selected = ic.getSelectedText(0)?.toString().orEmpty()
        if (selected.isNotBlank()) return selected to true
        val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)?.text?.toString().orEmpty()
        return extracted to false
    }

    private fun replaceCurrentFieldText(newText: String) {
        val ic = latinIME.currentInputConnection ?: return
        ic.beginBatchEdit()
        try {
            if (!usedSelectionOnly) {
                val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)?.text
                if (extracted != null) {
                    ic.setSelection(0, extracted.length)
                }
            }
            ic.commitText(newText, 1)
        } finally {
            ic.endBatchEdit()
        }
    }

    private fun executeTask(systemPrompt: String) {
        if (Settings.getValues().mIncognitoModeEnabled) {
            KeyboardSwitcher.getInstance().showToast("AI is disabled in Incognito mode", true)
            onClose()
            return
        }
        val (inputText, fromSelection) = readFieldOrSelection()
        if (inputText.isBlank()) {
            resultText.text = "Type or select some text in the input field first."
            return
        }
        if (KamOpSecGuard.shouldBlock(context, inputText)) {
            resultText.text = context.getString(R.string.kam_opsec_blocked)
            return
        }

        usedSelectionOnly = fromSelection
        latestOutput = ""
        applyRow.visibility = View.GONE
        resultText.setTextColor(subColor)
        resultText.text = "Processing…"

        activeJob?.cancel()
        activeJob = scope.launch {
            val res = AiProviderClient.runPrompt(context, systemPrompt, inputText)
            res.onSuccess { out ->
                latestOutput = out
                resultText.setTextColor(textColor)
                resultText.typeface = KamTypography.resolve(out, KamTypography.getInter(context))
                resultText.text = out
                applyRow.visibility = View.VISIBLE
            }.onFailure { err ->
                resultText.setTextColor(Color.parseColor("#EF4444"))
                resultText.text = "AI Error: ${err.message ?: "Request failed"}"
            }
        }
    }

    private fun createChip(label: String, bg: Int, fg: Int, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = KamTypography.resolve(label, KamTypography.getInter(context))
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

    override fun onDetachedFromWindow() {
        scope.cancel()
        super.onDetachedFromWindow()
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).roundToInt()
}
