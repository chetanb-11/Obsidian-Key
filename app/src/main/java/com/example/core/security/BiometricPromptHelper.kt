package com.example.core.security

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import javax.crypto.Cipher

enum class StrongBiometricAvailability {
    AVAILABLE,
    NONE_ENROLLED,
    UNAVAILABLE,
}

sealed class BiometricPromptOutcome {
    data class Authenticated(val cipher: Cipher) : BiometricPromptOutcome()
    data object UserCancelled : BiometricPromptOutcome()
    data class Failed(val errorCode: Int) : BiometricPromptOutcome()
}

/**
 * Wraps AndroidX [BiometricPrompt] strictly configured with
 * [BiometricManager.Authenticators.BIOMETRIC_STRONG] only (never `DEVICE_CREDENTIAL`
 * or `BIOMETRIC_WEAK`), bound to a Keystore [BiometricPrompt.CryptoObject].
 */
object BiometricPromptHelper {

    fun checkStrongBiometricAvailability(context: Context): StrongBiometricAvailability {
        val manager = BiometricManager.from(context)
        return when (manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)) {
            BiometricManager.BIOMETRIC_SUCCESS -> StrongBiometricAvailability.AVAILABLE
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> StrongBiometricAvailability.NONE_ENROLLED
            else -> StrongBiometricAvailability.UNAVAILABLE
        }
    }

    fun authenticateWithCrypto(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        negativeButtonText: String,
        cipher: Cipher,
        onResult: (BiometricPromptOutcome) -> Unit,
    ) {
        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                val authenticatedCipher = result.cryptoObject?.cipher
                if (authenticatedCipher != null) {
                    onResult(BiometricPromptOutcome.Authenticated(authenticatedCipher))
                } else {
                    onResult(BiometricPromptOutcome.Failed(BiometricPrompt.ERROR_UNABLE_TO_PROCESS))
                }
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                val isUserCancel = errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                    errorCode == BiometricPrompt.ERROR_USER_CANCELED
                if (isUserCancel) {
                    onResult(BiometricPromptOutcome.UserCancelled)
                } else {
                    onResult(BiometricPromptOutcome.Failed(errorCode))
                }
            }

            override fun onAuthenticationFailed() {
                // Single unrecognized touch inside the system sheet; OS handles retries until
                // either authentication succeeds or a terminal error (e.g. lockout) is delivered.
            }
        }

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setNegativeButtonText(negativeButtonText)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()

        val prompt = BiometricPrompt(activity, executor, callback)
        prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipher))
    }
}
