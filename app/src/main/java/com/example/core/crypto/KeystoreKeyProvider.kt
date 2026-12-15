package com.example.core.crypto

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Abstraction over hardware-backed Android Keystore operations so the crypto layer
 * can be unit-tested on the JVM without an Android emulator while production uses
 * real StrongBox/TEE hardware keys.
 */
interface KeystoreKeyProvider {
    /** Creates or replaces a non-exportable AES-256-GCM recovery key (StrongBox -> TEE fallback). */
    fun createRecoveryKey(alias: String)

    /** Encrypts (inner-wraps) [plaintext] with the non-exportable Keystore key at [alias]. */
    fun encryptWithRecoveryKey(alias: String, plaintext: ByteArray): EncryptedBlob

    /** Decrypts (inner-unwraps) [blob] with the non-exportable Keystore key at [alias]. */
    fun decryptWithRecoveryKey(alias: String, blob: EncryptedBlob): ByteArray

    /** Permanently removes the key at [alias] from the Keystore. */
    fun deleteKey(alias: String)

    /** Returns true if a key with [alias] currently exists in the Keystore. */
    fun containsKey(alias: String): Boolean

    /**
     * Phase 2 preparation (no UI yet):
     * Creates a non-exportable AES-256-GCM key bound to strong biometrics
     * (`BiometricPrompt`) and invalidated whenever new biometrics are enrolled.
     */
    fun createBiometricKey(alias: String)

    /** Phase 2 preparation: Initializes an ENCRYPT cipher for `BiometricPrompt.CryptoObject`. */
    fun initBiometricEncryptCipher(alias: String): Cipher

    /** Phase 2 preparation: Initializes a DECRYPT cipher for `BiometricPrompt.CryptoObject`. */
    fun initBiometricDecryptCipher(alias: String, iv: ByteArray): Cipher
}

/**
 * Production Android Keystore provider targeting StrongBox on Pixel devices with
 * automatic fallback to Trusted Execution Environment (TEE) when StrongBox is unavailable.
 */
@Singleton
class AndroidKeyStoreProvider @Inject constructor() : KeystoreKeyProvider {

    private fun loadKeyStore(): KeyStore {
        return KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    }

    override fun createRecoveryKey(alias: String) {
        // Delete any stale entry under this alias first so key material is fresh.
        deleteKey(alias)

        // Attempt StrongBox first on Android 9+ (API 28+); fall back cleanly to TEE if unavailable.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                generateRecoveryKeyInternal(alias = alias, useStrongBox = true)
                return
            } catch (_: StrongBoxUnavailableException) {
                // StrongBox hardware not available on this device; fall back to TEE below.
            } catch (_: ProviderException) {
                // Some devices signal StrongBox unavailability via ProviderException.
            }
        }
        generateRecoveryKeyInternal(alias = alias, useStrongBox = false)
    }

    private fun generateRecoveryKeyInternal(alias: String, useStrongBox: Boolean) {
        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE,
        )
        val builder = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // Require device screen lock to be unlocked before Keystore will release key use.
            builder.setUnlockedDeviceRequired(true)
            if (useStrongBox) {
                builder.setIsStrongBoxBacked(true)
            }
        }

        keyGenerator.init(builder.build())
        keyGenerator.generateKey()
    }

    override fun encryptWithRecoveryKey(alias: String, plaintext: ByteArray): EncryptedBlob {
        val key = getSecretKey(alias)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(plaintext)
            EncryptedBlob(iv = iv, ciphertext = ciphertext)
        } catch (e: Exception) {
            throw VaultCryptoException.KeystoreUnavailableException(
                message = "Hardware Keystore encryption failed",
                cause = e,
            )
        }
    }

    override fun decryptWithRecoveryKey(alias: String, blob: EncryptedBlob): ByteArray {
        val key = getSecretKey(alias)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val gcmSpec = GCMParameterSpec(GCM_TAG_LENGTH_BITS, blob.iv)
            cipher.init(Cipher.DECRYPT_MODE, key, gcmSpec)
            cipher.doFinal(blob.ciphertext)
        } catch (e: AEADBadTagException) {
            throw VaultCryptoException.AuthenticationFailedException(
                message = "Keystore GCM authentication failed",
                cause = e,
            )
        } catch (e: Exception) {
            throw VaultCryptoException.KeystoreUnavailableException(
                message = "Hardware Keystore decryption failed",
                cause = e,
            )
        }
    }

    override fun deleteKey(alias: String) {
        try {
            val keyStore = loadKeyStore()
            if (keyStore.containsAlias(alias)) {
                keyStore.deleteEntry(alias)
            }
        } catch (_: Exception) {
            // Ignore cleanup errors if the alias does not exist.
        }
    }

    override fun containsKey(alias: String): Boolean {
        return try {
            loadKeyStore().containsAlias(alias)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Phase 2 biometric unlock preparation:
     * Generates a non-exportable AES-256-GCM key requiring strong biometric authentication
     * per cryptographic operation (`BiometricPrompt`) and automatically invalidated if new
     * fingerprints/biometrics are enrolled.
     */
    override fun createBiometricKey(alias: String) {
        deleteKey(alias)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                generateBiometricKeyInternal(alias = alias, useStrongBox = true)
                return
            } catch (_: StrongBoxUnavailableException) {
                // Fall back to TEE below.
            } catch (_: ProviderException) {
                // Fall back to TEE below.
            }
        }
        generateBiometricKeyInternal(alias = alias, useStrongBox = false)
    }

    private fun generateBiometricKeyInternal(alias: String, useStrongBox: Boolean) {
        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE,
        )
        val builder = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Require per-use strong biometric authentication (timeout = 0).
            builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            builder.setUnlockedDeviceRequired(true)
            if (useStrongBox) {
                builder.setIsStrongBoxBacked(true)
            }
        }

        keyGenerator.init(builder.build())
        keyGenerator.generateKey()
    }

    override fun initBiometricEncryptCipher(alias: String): Cipher {
        val key = getSecretKey(alias)
        return try {
            Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.ENCRYPT_MODE, key)
            }
        } catch (e: android.security.keystore.KeyPermanentlyInvalidatedException) {
            throw VaultCryptoException.BiometricKeyInvalidatedException(
                message = "Biometric key permanently invalidated",
                cause = e,
            )
        } catch (e: Exception) {
            throw VaultCryptoException.KeystoreUnavailableException(
                message = "Unable to initialize biometric encryption cipher",
                cause = e,
            )
        }
    }

    override fun initBiometricDecryptCipher(alias: String, iv: ByteArray): Cipher {
        val key = getSecretKey(alias)
        return try {
            Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            }
        } catch (e: android.security.keystore.KeyPermanentlyInvalidatedException) {
            throw VaultCryptoException.BiometricKeyInvalidatedException(
                message = "Biometric key permanently invalidated by new biometric enrollment",
                cause = e,
            )
        } catch (e: Exception) {
            throw VaultCryptoException.KeystoreUnavailableException(
                message = "Unable to initialize biometric decryption cipher",
                cause = e,
            )
        }
    }

    private fun getSecretKey(alias: String): SecretKey {
        val keyStore = loadKeyStore()
        val entry = keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry
            ?: throw VaultCryptoException.KeystoreUnavailableException(
                "Keystore key not found for alias",
            )
        return entry.secretKey
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
        const val RECOVERY_KEY_ALIAS_PREFIX = "vault_recovery_pin_key_"
        const val BIOMETRIC_KEY_ALIAS = "vault_biometric_unlock_key_v1"
    }
}
