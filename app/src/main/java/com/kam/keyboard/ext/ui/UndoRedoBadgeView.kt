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
import helium314.keyboard.latin.utils.ResourceUtils
import kotlin.math.roundToInt

/**
 * Subtle floating pill badge displayed briefly above the keyboard
 * when a two-finger Undo (`↶ Undo`) or Redo (`↷ Redo`) gesture triggers.
 */
class UndoRedoBadgeView(context: Context) : LinearLayout(context) {

    private val iconView: TextView
    private val labelView: TextView
    private val isNight = ResourceUtils.isNight(context.resources)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = false
        isFocusable = false
        layoutDirection = LAYOUT_DIRECTION_LTR

        val padH = dp(14)
        val padV = dp(6)
        setPadding(padH, padV, padH, padV)

        background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(if (isNight) Color.parseColor("#E6232B38") else Color.parseColor("#F2FFFFFF"))
            setStroke(
                dp(1),
                if (isNight) Color.parseColor("#4D94A3B8") else Color.parseColor("#261E293B")
            )
        }
        elevation = dp(5).toFloat()

        val accentColor = if (isNight) Color.parseColor("#7AA7F7") else Color.parseColor("#2B64C8")
        val textColor = if (isNight) Color.parseColor("#EBF0F7") else Color.parseColor("#1C232E")

        iconView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(accentColor)
            typeface = KamTypography.getInter(context)
            setPadding(0, 0, dp(6), 0)
        }

        labelView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(textColor)
            typeface = KamTypography.getInter(context)
        }

        addView(iconView)
        addView(labelView)
    }

    fun bind(isRedo: Boolean) {
        iconView.text = if (isRedo) "↷" else "↶"
        labelView.text = if (isRedo) "Redo" else "Undo"
    }

    fun createAnchorLayoutParams(): FrameLayout.LayoutParams {
        return FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply {
            topMargin = dp(12)
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).roundToInt()
}
