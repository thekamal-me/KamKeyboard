package com.kam.keyboard.ext.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.kam.keyboard.ext.theme.KamTypography
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.utils.ResourceUtils
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Gboard-style floating rounded pill card displayed directly above the Spacebar
 * during a quick horizontal swipe (`<  فارسی    En >`).
 */
class SpacebarLanguageCardView(context: Context) : LinearLayout(context) {

    private val leftArrowView: TextView
    private val currentLangView: TextView
    private val nextLangView: TextView
    private val rightArrowView: TextView

    private val isNight = ResourceUtils.isNight(context.resources)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = false
        isFocusable = false
        layoutDirection = LAYOUT_DIRECTION_LTR

        val padH = dp(14)
        val padV = dp(7)
        setPadding(padH, padV, padH, padV)

        background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(if (isNight) Color.parseColor("#283242") else Color.WHITE)
            setStroke(dp(1), if (isNight) Color.parseColor("#4094A3B8") else Color.parseColor("#241E293B"))
        }
        elevation = dp(6).toFloat()

        val arrowColor = if (isNight) Color.parseColor("#94A3B8") else Color.parseColor("#64748B")
        val primaryTextColor = if (isNight) Color.parseColor("#EBF0F7") else Color.parseColor("#1C232E")

        leftArrowView = TextView(context).apply {
            text = "‹"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(arrowColor)
            typeface = KamTypography.getInter(context)
            setPadding(0, 0, dp(8), 0)
        }

        currentLangView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(primaryTextColor)
            typeface = KamTypography.getInter(context)
            setPadding(dp(8), dp(3), dp(8), dp(3))
        }

        nextLangView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(primaryTextColor)
            typeface = KamTypography.getInter(context)
            setPadding(dp(9), dp(3), dp(9), dp(3))
            val lp = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
            lp.marginStart = dp(6)
            layoutParams = lp
        }

        rightArrowView = TextView(context).apply {
            text = "›"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(arrowColor)
            typeface = KamTypography.getInter(context)
            setPadding(dp(8), 0, 0, 0)
        }

        addView(leftArrowView)
        addView(currentLangView)
        addView(nextLangView)
        addView(rightArrowView)
    }

    fun updatePreview(deltaX: Int, commitThresholdPx: Int) {
        val subtype = runCatching { RichInputMethodManager.getInstance().currentSubtype }.getOrNull()
        val preview = KamTypography.buildSpaceSwipePreview(subtype, deltaX)
        if (preview == null) {
            visibility = GONE
            return
        }
        visibility = VISIBLE
        currentLangView.text = preview.currentName
        nextLangView.text = preview.targetBadge

        val willSwitch = abs(deltaX) >= commitThresholdPx
        val activeBg = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(
                if (isNight) Color.parseColor("#3B78E7")
                else Color.parseColor("#D8E6FB")
            )
        }
        val activeText = if (isNight) Color.WHITE else Color.parseColor("#1D4ED8")
        val normalText = if (isNight) Color.parseColor("#EBF0F7") else Color.parseColor("#1C232E")
        val mutedText = if (isNight) Color.parseColor("#9AA8BC") else Color.parseColor("#64748B")

        if (willSwitch) {
            currentLangView.background = null
            currentLangView.setTextColor(mutedText)
            nextLangView.background = activeBg
            nextLangView.setTextColor(activeText)
        } else {
            currentLangView.background = activeBg
            currentLangView.setTextColor(activeText)
            nextLangView.background = null
            nextLangView.setTextColor(normalText)
        }
    }

    fun createAnchorLayoutParams(): FrameLayout.LayoutParams {
        val mkv = KeyboardSwitcher.getInstance().mainKeyboardView
        val kb = mkv?.keyboard
        val spaceKey = kb?.getKey(Constants.CODE_SPACE)

        val bottomOffset = if (mkv != null && kb != null && spaceKey != null) {
            (mkv.height - spaceKey.y + dp(6)).coerceAtLeast(dp(56))
        } else {
            dp(62)
        }

        return FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply {
            bottomMargin = bottomOffset
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).roundToInt()
}
