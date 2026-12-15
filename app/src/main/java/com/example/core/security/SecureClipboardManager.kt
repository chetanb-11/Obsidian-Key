package com.example.core.security

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages clipboard interactions safely:
 * - Marks copied passwords with [ClipDescription.EXTRA_IS_SENSITIVE] so Android hides them
 *   from clipboard previews/history overlays.
 * - Automatically clears copied passwords from the clipboard after 30 seconds.
 * - Detects `http://` / `https://` URLs on the clipboard to offer a one-tap paste chip.
 */
@Singleton
class SecureClipboardManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val appScope: CoroutineScope,
) {
    private val clipboardManager: ClipboardManager
        get() = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    private var clearJob: Job? = null
    private var lastCopiedSecretHash: Int? = null

    fun copySensitivePassword(password: String) {
        val clip = ClipData.newPlainText(LABEL_PASSWORD, password).apply {
            description.extras = PersistableBundle().apply {
                val sensitiveKey = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ClipDescription.EXTRA_IS_SENSITIVE
                } else {
                    EXTRA_IS_SENSITIVE_COMPAT
                }
                putBoolean(sensitiveKey, true)
            }
        }
        clipboardManager.setPrimaryClip(clip)
        lastCopiedSecretHash = password.hashCode()

        clearJob?.cancel()
        clearJob = appScope.launch {
            delay(CLIPBOARD_CLEAR_DELAY_MS)
            clearClipboardIfMatches()
        }
    }

    fun copyNonSensitive(label: String, text: String) {
        clearJob?.cancel()
        lastCopiedSecretHash = null
        val clip = ClipData.newPlainText(label, text)
        clipboardManager.setPrimaryClip(clip)
    }

    fun readClipboardUrlIfPresent(): String? {
        return try {
            val clip = clipboardManager.primaryClip ?: return null
            if (clip.itemCount == 0) return null
            val raw = clip.getItemAt(0)?.coerceToText(context)?.toString()?.trim() ?: return null
            if ((raw.startsWith("https://", ignoreCase = true) ||
                    raw.startsWith("http://", ignoreCase = true)) &&
                !raw.contains(' ') &&
                raw.length in 10..2048
            ) {
                raw
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun clearClipboardIfMatches() {
        try {
            val expectedHash = lastCopiedSecretHash ?: return
            val currentClip = clipboardManager.primaryClip
            val currentText = currentClip?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.text?.toString()
            if (currentText == null || currentText.hashCode() == expectedHash) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    clipboardManager.clearPrimaryClip()
                } else {
                    clipboardManager.setPrimaryClip(ClipData.newPlainText("", ""))
                }
            }
        } catch (_: Exception) {
            // Clipboard access may be restricted if app is backgrounded; ignore safely.
        } finally {
            lastCopiedSecretHash = null
        }
    }

    companion object {
        private const val LABEL_PASSWORD = "Obsidian Key password"
        private const val EXTRA_IS_SENSITIVE_COMPAT = "android.content.extra.IS_SENSITIVE"
        const val CLIPBOARD_CLEAR_DELAY_MS = 30_000L
    }
}
