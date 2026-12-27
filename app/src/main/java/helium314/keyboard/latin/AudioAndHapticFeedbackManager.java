/*
 * Copyright (C) 2012 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */

package helium314.keyboard.latin;

import android.content.Context;
import android.media.AudioManager;
import android.os.Build;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.HapticFeedbackConstants;
import android.view.View;

import helium314.keyboard.event.HapticEvent;
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode;
import helium314.keyboard.latin.common.Constants;
import helium314.keyboard.latin.settings.SettingsValues;

/**
 * Gathers audio feedback and crisp short tactile haptic feedback functions (Gboard / Samsung style).
 */
public final class AudioAndHapticFeedbackManager {
    private static final long CRISP_TAP_FALLBACK_MS = 12L;
    private static final int CRISP_TAP_AMPLITUDE = 135;

    private AudioManager mAudioManager;
    private Vibrator mVibrator;

    private SettingsValues mSettingsValues;
    private boolean mSoundOn;
    private boolean mDoNotDisturb;

    private static final AudioAndHapticFeedbackManager sInstance =
            new AudioAndHapticFeedbackManager();

    public static AudioAndHapticFeedbackManager getInstance() {
        return sInstance;
    }

    private AudioAndHapticFeedbackManager() {
        // Intentional empty constructor for singleton.
    }

    public static void init(final Context context) {
        sInstance.initInternal(context);
    }

    private void initInternal(final Context context) {
        mAudioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        mVibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
    }

    public void performHapticAndAudioFeedback(
        final int code,
        final View viewToPerformHapticFeedbackOn,
        final HapticEvent hapticEvent
    ) {
        performHapticFeedback(viewToPerformHapticFeedbackOn, hapticEvent);
        performAudioFeedback(code, hapticEvent);
    }

    public boolean hasVibrator() {
        return mVibrator != null && mVibrator.hasVibrator();
    }

    public void vibrate(final long milliseconds) {
        if (!hasVibrator() || milliseconds <= 0) {
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                VibrationEffect effect = VibrationEffect.createOneShot(milliseconds, VibrationEffect.DEFAULT_AMPLITUDE);
                VibrationAttributes attrs = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH);
                mVibrator.vibrate(effect, attrs);
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                mVibrator.vibrate(VibrationEffect.createOneShot(milliseconds, VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                mVibrator.vibrate(milliseconds);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Fires a subtle crisp tactile tick (used for 250ms Spacebar cursor-mode confirmation, etc.).
     */
    public void performTickFeedback() {
        if (mSettingsValues != null && (!mSettingsValues.mVibrateOn || (mDoNotDisturb && !mSettingsValues.mVibrateInDndMode))) {
            return;
        }
        performCrispSystemEffect(HapticEvent.GESTURE_MOVE, null);
    }

    private boolean reevaluateIfSoundIsOn() {
        if (mSettingsValues == null || !mSettingsValues.mSoundOn || mAudioManager == null || mDoNotDisturb) {
            return false;
        }
        return mAudioManager.getRingerMode() == AudioManager.RINGER_MODE_NORMAL;
    }

    public void performAudioFeedback(final int code, final HapticEvent hapticEvent) {
        if (mAudioManager == null || !mSoundOn || hapticEvent != HapticEvent.KEY_PRESS) {
            return;
        }
        final int sound = switch (code) {
            case KeyCode.DELETE -> AudioManager.FX_KEYPRESS_DELETE;
            case Constants.CODE_ENTER -> AudioManager.FX_KEYPRESS_RETURN;
            case Constants.CODE_SPACE -> AudioManager.FX_KEYPRESS_SPACEBAR;
            default -> AudioManager.FX_KEYPRESS_STANDARD;
        };
        mAudioManager.playSoundEffect(sound, mSettingsValues.mKeypressSoundVolume);
    }

    public void performHapticFeedback(final View viewToPerformHapticFeedbackOn, final HapticEvent hapticEvent) {
        if (mSettingsValues == null || !mSettingsValues.mVibrateOn || (mDoNotDisturb && !mSettingsValues.mVibrateInDndMode)) {
            return;
        }
        if (hapticEvent == HapticEvent.NO_HAPTICS) {
            return;
        }
        // Respect user-configured custom vibration duration in Settings (>= 0 ms)
        if (hapticEvent.allowCustomDuration && mSettingsValues.mKeypressVibrationDuration >= 0) {
            if (mSettingsValues.mKeypressVibrationDuration > 0) {
                vibrate(mSettingsValues.mKeypressVibrationDuration);
            }
            return;
        }
        performCrispSystemEffect(hapticEvent, viewToPerformHapticFeedbackOn);
    }

    private void performCrispSystemEffect(final HapticEvent hapticEvent, final View view) {
        if (hasVibrator()) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    final int effectId = (hapticEvent == HapticEvent.KEY_LONG_PRESS)
                            ? VibrationEffect.EFFECT_CLICK
                            : VibrationEffect.EFFECT_TICK;
                    final VibrationEffect predefined = VibrationEffect.createPredefined(effectId);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        final VibrationAttributes attrs = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH);
                        mVibrator.vibrate(predefined, attrs);
                    } else {
                        mVibrator.vibrate(predefined);
                    }
                    return;
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    final long ms = (hapticEvent == HapticEvent.KEY_LONG_PRESS) ? 18L : CRISP_TAP_FALLBACK_MS;
                    mVibrator.vibrate(VibrationEffect.createOneShot(ms, CRISP_TAP_AMPLITUDE));
                    return;
                }
            } catch (Throwable ignored) {
                // Fall through to View haptic feedback or 12ms pulse
            }
        }

        if (view != null) {
            final boolean performed = view.performHapticFeedback(
                    hapticEvent.feedbackConstant,
                    HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
            if (performed) {
                return;
            }
        }
        vibrate(CRISP_TAP_FALLBACK_MS);
    }

    public void onSettingsChanged(final SettingsValues settingsValues) {
        mSettingsValues = settingsValues;
        mSoundOn = reevaluateIfSoundIsOn();
    }

    public void onRingerModeChanged(boolean doNotDisturb) {
        mDoNotDisturb = doNotDisturb;
        mSoundOn = reevaluateIfSoundIsOn();
    }
}
