package com.kam.keyboard.ext.voice

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.kam.keyboard.ext.theme.KamTypography
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Minimal Inline Voice Bar mounted right above the keyboard without closing the keyboard:
 * - Close button `<`
 * - Fast language switcher `FA` / `EN`
 * - Status / partial transcript text (`Speak now`)
 * - Animated microphone button connected to Android's native `SpeechRecognizer`
 */
class InlineVoiceBarView(
    context: Context,
    private val latinIME: LatinIME,
    private val onClose: () -> Unit
) : LinearLayout(context) {

    private var voiceLang: String // "fa-IR" | "en-US"
    private var recognizer: SpeechRecognizer? = null
    private var isListening = false

    private val langBtn: TextView
    private val statusText: TextView
    private val micContainer: FrameLayout
    private val pulseRing: View
    private var pulseAnimator: ObjectAnimator? = null

    private val bgColor: Int
    private val chipColor: Int
    private val textColor: Int
    private val accentColor: Int

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val colors = Settings.getValues().mColors
        bgColor = colors.get(ColorType.STRIP_BACKGROUND)
        chipColor = colors.get(ColorType.KEY_BACKGROUND)
        textColor = colors.get(ColorType.KEY_TEXT)
        accentColor = colors.get(ColorType.ACTION_KEY_BACKGROUND)

        val currentImeLang = runCatching { Settings.getValues().mLocale.language }.getOrDefault("en")
        voiceLang = if (currentImeLang == "fa") "fa-IR" else "en-US"

        setBackgroundColor(bgColor)
        setPadding(dp(10), dp(6), dp(10), dp(6))
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(48)
        )

        // 1. Close `<` button
        val closeBtn = TextView(context).apply {
            text = "<"
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = KamTypography.getInter(context)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(chipColor)
            }
            layoutParams = LayoutParams(dp(36), dp(34))
            setOnClickListener {
                stopAndDestroyRecognizer()
                onClose()
            }
        }

        // 2. Fast Language Toggle (`FA` / `EN`)
        langBtn = TextView(context).apply {
            text = currentLangBadge()
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = KamTypography.getInter(context)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(accentColor)
            }
            layoutParams = LayoutParams(dp(42), dp(34)).apply {
                marginStart = dp(8)
            }
            setOnClickListener {
                voiceLang = if (voiceLang == "fa-IR") "en-US" else "fa-IR"
                text = currentLangBadge()
                restartListening()
            }
        }

        // 3. Status & Live Partial Transcript (`Speak now`)
        statusText = TextView(context).apply {
            val initStr = context.getString(R.string.kam_voice_speak_now)
            text = initStr
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = KamTypography.resolve(initStr, KamTypography.getInter(context))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
                marginEnd = dp(10)
            }
        }

        // 4. Animated Microphone Button
        micContainer = FrameLayout(context).apply {
            layoutParams = LayoutParams(dp(38), dp(38))
            setOnClickListener {
                if (isListening) stopListening() else startListeningSafe()
            }
        }

        pulseRing = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(accentColor)
            }
            alpha = 0.28f
            layoutParams = FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER)
        }

        val micIcon = ImageView(context).apply {
            val d = ContextCompat.getDrawable(context, R.drawable.sym_keyboard_voice_rounded)?.mutate()
            d?.setTint(Color.WHITE)
            setImageDrawable(d)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(accentColor)
            }
            setPadding(dp(7), dp(7), dp(7), dp(7))
            layoutParams = FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER)
        }

        micContainer.addView(pulseRing)
        micContainer.addView(micIcon)

        addView(closeBtn)
        addView(langBtn)
        addView(statusText)
        addView(micContainer)

        post { startListeningSafe() }
    }

    private fun currentLangBadge(): String = if (voiceLang.startsWith("fa")) "FA" else "EN"

    private fun startListeningSafe() {
        if (!VoicePermissionActivity.hasRecordPermission(context)) {
            updateStatusText("Grant microphone permission…")
            VoicePermissionActivity.request(context) { granted ->
                post {
                    if (granted) startRecognizerInternal()
                    else updateStatusText(context.getString(R.string.kam_voice_tap_to_retry))
                }
            }
            return
        }
        startRecognizerInternal()
    }

    private fun startRecognizerInternal() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            updateStatusText(context.getString(R.string.kam_voice_unavailable))
            return
        }
        stopAndDestroyRecognizer()

        val sr = runCatching { SpeechRecognizer.createSpeechRecognizer(context.applicationContext) }.getOrNull()
        if (sr == null) {
            updateStatusText(context.getString(R.string.kam_voice_unavailable))
            return
        }
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListening = true
                updateStatusText(context.getString(R.string.kam_voice_speak_now))
                startPulseAnimation()
            }

            override fun onBeginningOfSpeech() {
                updateStatusText(context.getString(R.string.kam_voice_listening))
            }

            override fun onRmsChanged(rmsdB: Float) {
                val scale = (1.0f + (rmsdB.coerceIn(0f, 10f) / 28f)).coerceIn(1.0f, 1.38f)
                pulseRing.scaleX = scale
                pulseRing.scaleY = scale
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                isListening = false
                stopPulseAnimation()
            }

            override fun onError(error: Int) {
                isListening = false
                stopPulseAnimation()
                updateStatusText(context.getString(R.string.kam_voice_tap_to_retry))
            }

            override fun onResults(results: Bundle?) {
                isListening = false
                stopPulseAnimation()
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val best = matches?.firstOrNull()?.trim().orEmpty()
                if (best.isNotEmpty()) {
                    commitRecognizedText(best)
                    updateStatusText(context.getString(R.string.kam_voice_tap_to_retry))
                } else {
                    updateStatusText(context.getString(R.string.kam_voice_tap_to_retry))
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                if (partial.isNotEmpty()) {
                    updateStatusText(partial)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, voiceLang)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, voiceLang)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }
        runCatching {
            isListening = true
            updateStatusText(context.getString(R.string.kam_voice_speak_now))
            startPulseAnimation()
            sr.startListening(intent)
        }.onFailure {
            isListening = false
            stopPulseAnimation()
            updateStatusText(context.getString(R.string.kam_voice_unavailable))
        }
    }

    private fun commitRecognizedText(text: String) {
        val ic = latinIME.currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(1, 0)?.toString().orEmpty()
        val needsSpace = before.isNotEmpty() && !before.last().isWhitespace()
        val finalOut = if (needsSpace) " $text" else text
        latinIME.onTextInput(finalOut)
    }

    private fun restartListening() {
        stopListening()
        postDelayed({ startListeningSafe() }, 120)
    }

    private fun stopListening() {
        isListening = false
        stopPulseAnimation()
        runCatching { recognizer?.stopListening() }
        updateStatusText(context.getString(R.string.kam_voice_tap_to_retry))
    }

    private fun stopAndDestroyRecognizer() {
        isListening = false
        stopPulseAnimation()
        runCatching {
            recognizer?.cancel()
            recognizer?.destroy()
        }
        recognizer = null
    }

    private fun startPulseAnimation() {
        if (pulseAnimator?.isRunning == true) return
        pulseRing.visibility = View.VISIBLE
        pulseAnimator = ObjectAnimator.ofPropertyValuesHolder(
            pulseRing,
            PropertyValuesHolder.ofFloat(View.ALPHA, 0.18f, 0.52f),
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.95f, 1.24f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.95f, 1.24f)
        ).apply {
            duration = 650
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun stopPulseAnimation() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        pulseRing.scaleX = 1f
        pulseRing.scaleY = 1f
        pulseRing.alpha = 0.2f
    }

    private fun updateStatusText(msg: String) {
        statusText.text = msg
        statusText.typeface = KamTypography.resolve(msg, KamTypography.getInter(context))
        statusText.textDirection = View.TEXT_DIRECTION_FIRST_STRONG
    }

    override fun onDetachedFromWindow() {
        stopAndDestroyRecognizer()
        super.onDetachedFromWindow()
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).roundToInt()
}
