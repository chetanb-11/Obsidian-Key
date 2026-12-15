package com.example.core.crypto

import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.inject.Inject
import javax.inject.Singleton

/**
 * High-level vault key lifecycle manager.
 *
 * Security model:
 * - A single random 256-bit vault key encrypts every entry field in Room.
 * - That vault key is NEVER stored in plaintext. Instead, it is wrapped:
 *   1. Master copy: wrapped with an Argon2id key derived from the master password.
 *   2. Recovery PIN copy: double-wrapped — first with a non-exportable Android Keystore
 *      AES-256-GCM key (StrongBox with TEE fallback), then with a second Argon2id key
 *      derived from the 6-digit recovery PIN (with its own random 16-byte salt).
 *   3. Biometric copy (Phase 2 ready): wrapped with a BiometricPrompt-authenticated
 *      Keystore cipher whose key is invalidated on new biometric enrollment.
 * - Changing the master password or recovery PIN ONLY re-wraps the vault key;
 *   existing encrypted vault entries remain untouched.
 */
@Singleton
class VaultKeyManager @Inject constructor(
    private val aesGcmCipher: AesGcmCipher,
    private val argon2Kdf: Argon2Kdf,
    private val keystoreKeyProvider: KeystoreKeyProvider,
) {

    /**
     * Step 1 of first-time setup: generates a cryptographically random 256-bit vault key.
     */
    fun generateVaultKey(): ByteArray = aesGcmCipher.generateVaultKey()

    /**
     * Wraps [vaultKey] using a key derived from [masterPassword] via Argon2id.
     * Both the derived KEK and any temporary buffers are zeroed immediately after use.
     */
    fun wrapWithMasterPassword(
        vaultKey: ByteArray,
        masterPassword: CharArray,
        kdfParams: KdfParams = KdfParams(),
    ): WrappedMasterKey {
        // Step 1: Generate a fresh 16-byte random salt for Argon2id.
        val salt = aesGcmCipher.generateSalt(KdfParams.SALT_SIZE_BYTES)
        // Step 2: Derive the 256-bit key-encryption key (KEK) via Argon2id.
        val masterKek = argon2Kdf.deriveKey(
            secretChars = masterPassword,
            salt = salt,
            params = kdfParams,
        )
        return try {
            // Step 3: Encrypt (wrap) the 256-bit vault key with AES-256-GCM (random 12-byte IV).
            val wrappedBlob = aesGcmCipher.encrypt(key = masterKek, plaintext = vaultKey)
            WrappedMasterKey(
                salt = salt,
                kdfParams = kdfParams,
                wrappedKey = wrappedBlob,
            )
        } finally {
            // Step 4: Zeroize the derived KEK from memory.
            masterKek.zeroize()
        }
    }

    /**
     * Unwraps the 256-bit vault key using [masterPassword].
     * Throws [VaultCryptoException.AuthenticationFailedException] if the master password is wrong.
     */
    fun unwrapWithMasterPassword(
        wrapped: WrappedMasterKey,
        masterPassword: CharArray,
    ): ByteArray {
        // Step 1: Re-derive the 256-bit KEK using the stored salt and KDF parameters.
        val masterKek = argon2Kdf.deriveKey(
            secretChars = masterPassword,
            salt = wrapped.salt,
            params = wrapped.kdfParams,
        )
        return try {
            // Step 2: Decrypt and verify GCM tag; wrong password throws AuthenticationFailedException.
            aesGcmCipher.decrypt(key = masterKek, blob = wrapped.wrappedKey)
        } finally {
            // Step 3: Zeroize the derived KEK immediately.
            masterKek.zeroize()
        }
    }

    /**
     * Double-wraps [vaultKey] for 6-digit PIN recovery:
     * 1. Derives a 256-bit PIN KEK from the 6-digit [pin] via Argon2id + fresh 16-byte salt.
     * 2. INNER wrap: encrypts [vaultKey] with the PIN-derived AES-256-GCM key.
     * 3. Creates a fresh non-exportable AES-256-GCM key in Android Keystore (StrongBox -> TEE).
     * 4. OUTER wrap: encrypts the packed inner blob with the Android Keystore key.
     *
     * Note: When rotating the PIN, callers MUST persist the returned [WrappedPinKey] to the
     * database BEFORE deleting the previous Keystore key via [permanentlyEraseRecoveryKey].
     */
    fun wrapWithRecoveryPin(
        vaultKey: ByteArray,
        pin: CharArray,
        kdfParams: KdfParams = KdfParams(),
    ): WrappedPinKey {
        // Step 1: Derive the inner PIN KEK using Argon2id with its own fresh 16-byte salt.
        val pinSalt = aesGcmCipher.generateSalt(KdfParams.SALT_SIZE_BYTES)
        val pinKek = argon2Kdf.deriveKey(
            secretChars = pin,
            salt = pinSalt,
            params = kdfParams,
        )

        val newAlias = "${AndroidKeyStoreProvider.RECOVERY_KEY_ALIAS_PREFIX}${UUID.randomUUID()}"
        var innerPacked: ByteArray? = null
        var keyCreated = false

        return try {
            // Step 2 (INNER): Encrypt the 256-bit vault key with the PIN-derived AES-256-GCM key.
            val innerBlob = aesGcmCipher.encrypt(key = pinKek, plaintext = vaultKey)
            innerPacked = innerBlob.pack()

            // Step 3: Generate a fresh non-exportable recovery key in Android Keystore.
            keystoreKeyProvider.createRecoveryKey(newAlias)
            keyCreated = true

            // Step 4 (OUTER): Encrypt the packed inner blob with the Android Keystore recovery key.
            val outerKeystoreBlob = keystoreKeyProvider.encryptWithRecoveryKey(
                alias = newAlias,
                plaintext = innerPacked,
            )

            WrappedPinKey(
                salt = pinSalt,
                kdfParams = kdfParams,
                outerWrappedKey = outerKeystoreBlob,
                keystoreAlias = newAlias,
            )
        } catch (e: Exception) {
            // Clean up the newly created Keystore key if wrapping fails before returning.
            if (keyCreated) {
                keystoreKeyProvider.deleteKey(newAlias)
            }
            throw e
        } finally {
            // Step 5: Zeroize PIN KEK and intermediate packed inner blob.
            pinKek.zeroize()
            innerPacked?.zeroize()
        }
    }

    /**
     * Unwraps the double-wrapped vault key using the 6-digit recovery [pin]:
     * 1. OUTER unwrap: decrypts [wrapped.outerWrappedKey] with the Android Keystore recovery key.
     * 2. INNER unwrap: derives the PIN KEK via Argon2id and decrypts the inner AES-256-GCM blob.
     *    A wrong PIN is detected here by inner AES-GCM tag failure
     *    ([VaultCryptoException.AuthenticationFailedException]).
     */
    fun unwrapWithRecoveryPin(
        wrapped: WrappedPinKey,
        pin: CharArray,
    ): ByteArray {
        // Step 1 (OUTER): Decrypt with the non-exportable Android Keystore recovery key first.
        val innerPacked = keystoreKeyProvider.decryptWithRecoveryKey(
            alias = wrapped.keystoreAlias,
            blob = wrapped.outerWrappedKey,
        )

        // Step 2: Derive the inner PIN KEK using the stored salt and Argon2id parameters.
        val pinKek = argon2Kdf.deriveKey(
            secretChars = pin,
            salt = wrapped.salt,
            params = wrapped.kdfParams,
        )

        return try {
            // Step 3 (INNER): Decrypt and verify GCM tag with the PIN-derived key.
            // A wrong PIN throws AuthenticationFailedException (AEADBadTagException).
            val innerBlob = EncryptedBlob.unpack(innerPacked)
            aesGcmCipher.decrypt(
                key = pinKek,
                blob = innerBlob,
            )
        } finally {
            // Step 4: Zeroize PIN KEK and intermediate inner ciphertext buffer.
            pinKek.zeroize()
            innerPacked.zeroize()
        }
    }

    /**
     * Permanently deletes the hardware Keystore recovery key (called on the 5th failed PIN attempt).
     */
    fun permanentlyEraseRecoveryKey(keystoreAlias: String?) {
        if (!keystoreAlias.isNullOrBlank()) {
            keystoreKeyProvider.deleteKey(keystoreAlias)
        }
    }

    // -------------------------------------------------------------------------
    // Phase 2 Preparation: Biometric Unlock (Keystore + BiometricPrompt ready)
    // -------------------------------------------------------------------------

    /**
     * Prepares a biometric-bound Keystore key (invalidated on new biometric enrollment)
     * and returns an initialized ENCRYPT [Cipher] ready for `BiometricPrompt.CryptoObject`.
     */
    fun prepareBiometricEnrollmentCipher(
        alias: String = AndroidKeyStoreProvider.BIOMETRIC_KEY_ALIAS,
    ): Cipher {
        keystoreKeyProvider.createBiometricKey(alias)
        return keystoreKeyProvider.initBiometricEncryptCipher(alias)
    }

    /**
     * Completes Phase 2 biometric wrapping using the authenticated [Cipher] returned by
     * `BiometricPrompt.AuthenticationResult.cryptoObject.cipher`.
     */
    fun wrapWithAuthenticatedBiometricCipher(
        authenticatedCipher: Cipher,
        vaultKey: ByteArray,
        alias: String = AndroidKeyStoreProvider.BIOMETRIC_KEY_ALIAS,
    ): WrappedBiometricKey {
        return try {
            val iv = authenticatedCipher.iv
            val ciphertext = authenticatedCipher.doFinal(vaultKey)
            WrappedBiometricKey(
                keystoreAlias = alias,
                wrappedKey = EncryptedBlob(iv = iv, ciphertext = ciphertext),
            )
        } catch (e: Exception) {
            throw VaultCryptoException.KeystoreUnavailableException(
                message = "Biometric vault key wrapping failed",
                cause = e,
            )
        }
    }

    /**
     * Prepares a DECRYPT [Cipher] for `BiometricPrompt.CryptoObject` to unlock with fingerprint.
     * Throws [VaultCryptoException.BiometricKeyInvalidatedException] if a new biometric was enrolled.
     */
    fun prepareBiometricUnlockCipher(wrapped: WrappedBiometricKey): Cipher {
        return keystoreKeyProvider.initBiometricDecryptCipher(
            alias = wrapped.keystoreAlias,
            iv = wrapped.wrappedKey.iv,
        )
    }

    /**
     * Unwraps the vault key using the authenticated DECRYPT [Cipher] from `BiometricPrompt`.
     */
    fun unwrapWithAuthenticatedBiometricCipher(
        authenticatedCipher: Cipher,
        wrapped: WrappedBiometricKey,
    ): ByteArray {
        return try {
            authenticatedCipher.doFinal(wrapped.wrappedKey.ciphertext)
        } catch (e: AEADBadTagException) {
            throw VaultCryptoException.AuthenticationFailedException(
                message = "Biometric vault key authentication failed",
                cause = e,
            )
        } catch (e: Exception) {
            throw VaultCryptoException.KeystoreUnavailableException(
                message = "Biometric vault key decryption failed",
                cause = e,
            )
        }
    }

    /**
     * Deletes the biometric Keystore key when disabling biometric unlock or upon key invalidation.
     */
    fun deleteBiometricKey(keystoreAlias: String?) {
        if (!keystoreAlias.isNullOrBlank()) {
            keystoreKeyProvider.deleteKey(keystoreAlias)
        }
    }
}
