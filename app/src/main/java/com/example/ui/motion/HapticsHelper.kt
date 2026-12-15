package com.example.ui.motion

import android.os.Build
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * Centralized, system-respecting haptic feedback helper for Obsidian Key.
 *
 * Uses only Android's built-in [HapticFeedbackConstants] and never passes
 * FLAG_IGNORE_GLOBAL_SETTING, so system touch-feedback preferences are always respected.
 */
object HapticsHelper {

    private fun isSystemTouchFeedbackEnabled(view: View): Boolean {
        return runCatching {
            Settings.System.getInt(
                view.context.contentResolver,
                Settings.System.HAPTIC_FEEDBACK_ENABLED,
                1,
            ) != 0
        }.getOrDefault(true)
    }

    private fun perform(view: View, constant: Int) {
        if (!isSystemTouchFeedbackEnabled(view)) return
        runCatching {
            view.performHapticFeedback(constant)
        }
    }

    /** Vault unlocked, entry saved, import saved, entry locked or moved back from Locked. */
    fun confirm(view: View) {
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.CONTEXT_CLICK
        }
        perform(view, constant)
    }

    /** Wrong master password, wrong PIN, or 5th wrong PIN (recovery key erased). */
    fun reject(view: View) {
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
        perform(view, constant)
    }

    /** Password, username, or URL copied to clipboard. */
    fun contextClick(view: View) {
        perform(view, HapticFeedbackConstants.CONTEXT_CLICK)
    }

    /** Long-press action menu opening, or destructive delete confirmation. */
    fun longPress(view: View) {
        perform(view, HapticFeedbackConstants.LONG_PRESS)
    }

    /** Numeric PIN keypad digit tap. */
    fun keypadDigit(view: View) {
        perform(view, HapticFeedbackConstants.KEYBOARD_TAP)
    }

    /** Numeric PIN keypad backspace or clear tap. */
    fun keypadBackspace(view: View) {
        perform(view, HapticFeedbackConstants.VIRTUAL_KEY)
    }
}
