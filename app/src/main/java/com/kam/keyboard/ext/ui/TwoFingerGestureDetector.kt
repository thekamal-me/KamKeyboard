package com.kam.keyboard.ext.ui

import android.util.TypedValue
import android.view.MotionEvent
import com.kam.keyboard.ext.bridge.KamExtensionBridge
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.MainKeyboardView
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import kotlin.math.abs

/**
 * Samsung-style Two-Finger Horizontal Swipe Detector for Undo / Redo:
 * - Physical two-finger swipe LEFT  (avg delta <= -40dp) -> Undo (`Ctrl + Z`)
 * - Physical two-finger swipe RIGHT (avg delta >= +40dp) -> Redo (`Ctrl + Y` / `Ctrl + Shift + Z`)
 * - Designed to never interfere with fast two-thumb chorded typing:
 *   1. Second finger must touch down within [MAX_CHORD_DELAY_MS] of first finger, before single-finger glide starts.
 *   2. BOTH fingers must move co-directionally by at least [MIN_EACH_FINGER_DP] horizontally.
 *   3. Average horizontal displacement must exceed [SWIPE_THRESHOLD_DP] (`40dp`) and dominate vertical movement.
 * - Immediately cancels all ongoing key touches/previews upon recognition so zero stray letters are typed.
 */
class TwoFingerGestureDetector(private val keyboardView: MainKeyboardView) {

    private var firstPointerId = MotionEvent.INVALID_POINTER_ID
    private var secondPointerId = MotionEvent.INVALID_POINTER_ID

    private var firstDownTime = 0L
    private var firstInitialX = 0f
    private var firstInitialY = 0f
    private var preTouchElement: KeyboardElement? = null

    private var anchorX0 = 0f
    private var anchorY0 = 0f
    private var anchorX1 = 0f
    private var anchorY1 = 0f

    private var armed = false
    private var consumingGesture = false

    private fun dpToPx(dp: Float): Float =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp,
            keyboardView.resources.displayMetrics
        )

    /**
     * Returns true if the MotionEvent is consumed by an active two-finger Undo/Redo gesture.
     */
    fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                resetState()
                firstPointerId = event.getPointerId(0)
                firstDownTime = event.eventTime
                firstInitialX = event.getX(0)
                firstInitialY = event.getY(0)
                preTouchElement = keyboardView.keyboard?.mId?.element
                return false
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (consumingGesture) return true

                // Only arm on exact 2-finger touch within chord window when no popup panel is open
                if (event.pointerCount == 2 && !keyboardView.isShowingPopupKeysPanel) {
                    val elapsed = event.eventTime - firstDownTime
                    val idx0 = event.findPointerIndex(firstPointerId)
                    if (idx0 >= 0 && elapsed in 0..MAX_CHORD_DELAY_MS) {
                        val soloMoveX = abs(event.getX(idx0) - firstInitialX)
                        val soloMoveY = abs(event.getY(idx0) - firstInitialY)
                        val maxSoloBeforeSecondPx = dpToPx(MAX_SOLO_DRIFT_BEFORE_SECOND_DP)
                        if (soloMoveX <= maxSoloBeforeSecondPx && soloMoveY <= maxSoloBeforeSecondPx) {
                            val newIndex = event.actionIndex
                            secondPointerId = event.getPointerId(newIndex)
                            val idx1 = event.findPointerIndex(secondPointerId)
                            if (idx1 >= 0 && secondPointerId != firstPointerId) {
                                anchorX0 = event.getX(idx0)
                                anchorY0 = event.getY(idx0)
                                anchorX1 = event.getX(idx1)
                                anchorY1 = event.getY(idx1)
                                armed = true
                            }
                        }
                    }
                } else if (event.pointerCount > 2) {
                    armed = false
                }
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                if (!armed && !consumingGesture) return false

                if (event.pointerCount >= 2) {
                    val idx0 = event.findPointerIndex(firstPointerId)
                    val idx1 = event.findPointerIndex(secondPointerId)
                    if (idx0 >= 0 && idx1 >= 0) {
                        val x0 = event.getX(idx0)
                        val y0 = event.getY(idx0)
                        val x1 = event.getX(idx1)
                        val y1 = event.getY(idx1)

                        val dx0 = x0 - anchorX0
                        val dy0 = y0 - anchorY0
                        val dx1 = x1 - anchorX1
                        val dy1 = y1 - anchorY1

                        val avgDx = (dx0 + dx1) * 0.5f
                        val avgDy = (dy0 + dy1) * 0.5f

                        val thresholdPx = if (consumingGesture) {
                            dpToPx(REPEAT_STEP_DP)
                        } else {
                            dpToPx(SWIPE_THRESHOLD_DP)
                        }
                        val minEachPx = if (consumingGesture) {
                            dpToPx(MIN_EACH_REPEAT_DP)
                        } else {
                            dpToPx(MIN_EACH_FINGER_DP)
                        }

                        val bothMovedLeft = dx0 <= -minEachPx && dx1 <= -minEachPx
                        val bothMovedRight = dx0 >= minEachPx && dx1 >= minEachPx
                        val horizontalDominant = abs(avgDx) >= thresholdPx &&
                            abs(avgDx) > abs(avgDy) * HORIZONTAL_DOMINANCE_RATIO

                        // Disarm if fingers clearly diverge in opposite directions or swipe vertically
                        if (!consumingGesture && abs(avgDy) > dpToPx(36f) && abs(avgDy) > abs(avgDx)) {
                            armed = false
                            return false
                        }

                        if ((bothMovedLeft || bothMovedRight) && horizontalDominant) {
                            val isRedo = avgDx > 0f // Physical Right = Redo, Physical Left = Undo
                            if (!consumingGesture) {
                                consumingGesture = true
                                cancelUnderlyingKeyTouches()
                            }
                            anchorX0 = x0
                            anchorY0 = y0
                            anchorX1 = x1
                            anchorY1 = y1

                            AudioAndHapticFeedbackManager.getInstance().performTickFeedback()
                            KamExtensionBridge.performTwoFingerUndoRedo(isRedo)
                            return true
                        }
                    }
                }
                return consumingGesture
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (consumingGesture) {
                    // Stop further repeat steps once one finger lifts, keep swallowing until final UP
                    armed = false
                    return true
                }
                armed = false
                return false
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val wasConsuming = consumingGesture
                resetState()
                return wasConsuming
            }

            else -> return consumingGesture
        }
    }

    private fun cancelUnderlyingKeyTouches() {
        keyboardView.cancelAllOngoingEvents()
        // If one finger briefly touched Shift on ACTION_DOWN, restore pre-gesture alphabet shift state
        val currentEl = keyboardView.keyboard?.mId?.element
        if (preTouchElement == KeyboardElement.ALPHABET &&
            currentEl == KeyboardElement.ALPHABET_MANUAL_SHIFTED
        ) {
            runCatching { KeyboardSwitcher.getInstance().resetKeyboardStateToAlphabet() }
        }
    }

    private fun resetState() {
        firstPointerId = MotionEvent.INVALID_POINTER_ID
        secondPointerId = MotionEvent.INVALID_POINTER_ID
        firstDownTime = 0L
        preTouchElement = null
        armed = false
        consumingGesture = false
    }

    companion object {
        private const val MAX_CHORD_DELAY_MS = 190L
        private const val MAX_SOLO_DRIFT_BEFORE_SECOND_DP = 24f
        private const val SWIPE_THRESHOLD_DP = 40f
        private const val REPEAT_STEP_DP = 54f
        private const val MIN_EACH_FINGER_DP = 22f
        private const val MIN_EACH_REPEAT_DP = 30f
        private const val HORIZONTAL_DOMINANCE_RATIO = 1.35f
    }
}
