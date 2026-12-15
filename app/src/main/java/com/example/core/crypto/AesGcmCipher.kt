package com.example.core.crypto

import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure-JVM AES-256-GCM authenticated encryption engine.
 *
 * Every encryption generates a fresh 12-byte (96-bit) random IV from SecureRandom
 * and appends a 128-bit GCM authentication tag so any tampering or wrong key is
 * immediately rejected with [VaultCryptoException.AuthenticationFailedException].
 */
@Singleton
class AesGcmCipher @Inject constructor() {

    private val secureRandom = SecureRandom()

    /**
     * Generates a fresh 256-bit (32-byte) random vault key.
     */
    fun generateVaultKey(): ByteArray {
        return ByteArray(KdfParams.VAULT_KEY_SIZE_BYTES).also { secureRandom.nextBytes(it) }
    }

    /**
     * Generates a fresh cryptographically random salt (default 16 bytes / 128 bits).
     */
    fun generateSalt(lengthBytes: Int = KdfParams.SALT_SIZE_BYTES): ByteArray {
        return ByteArray(lengthBytes).also { secureRandom.nextBytes(it) }
    }

    /**
     * Encrypts [plaintext] using AES-256-GCM with a freshly generated 12-byte IV.
     */
    fun encrypt(
        key: ByteArray,
        plaintext: ByteArray,
        aad: ByteArray? = null,
    ): EncryptedBlob {
        require(key.size == KdfParams.VAULT_KEY_SIZE_BYTES) {
            "AES-256 key must be ${KdfParams.VAULT_KEY_SIZE_BYTES} bytes"
        }
        // Step 1: Generate a unique 12-byte random nonce/IV for this encryption operation.
        val iv = ByteArray(EncryptedBlob.IV_SIZE_BYTES).also { secureRandom.nextBytes(it) }

        // Step 2: Initialize AES/GCM/NoPadding with a 128-bit authentication tag.
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val secretKey = SecretKeySpec(key, ALGORITHM_AES)
        val gcmSpec = GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, gcmSpec)
        if (aad != null) {
            cipher.updateAAD(aad)
        }

        // Step 3: Encrypt and produce ciphertext + authentication tag.
        val ciphertext = cipher.doFinal(plaintext)
        return EncryptedBlob(iv = iv, ciphertext = ciphertext)
    }

    /**
     * Decrypts and authenticates [blob] using AES-256-GCM.
     * Throws [VaultCryptoException.AuthenticationFailedException] if the key is wrong
     * or the IV/ciphertext/tag was altered.
     */
    fun decrypt(
        key: ByteArray,
        blob: EncryptedBlob,
        aad: ByteArray? = null,
    ): ByteArray {
        require(key.size == KdfParams.VAULT_KEY_SIZE_BYTES) {
            "AES-256 key must be ${KdfParams.VAULT_KEY_SIZE_BYTES} bytes"
        }
        if (blob.iv.size != EncryptedBlob.IV_SIZE_BYTES ||
            blob.ciphertext.size < EncryptedBlob.GCM_TAG_SIZE_BYTES
        ) {
            throw VaultCryptoException.InvalidCiphertextException("Malformed AES-GCM blob")
        }

        val cipher = Cipher.getInstance(TRANSFORMATION)
        val secretKey = SecretKeySpec(key, ALGORITHM_AES)
        val gcmSpec = GCMParameterSpec(GCM_TAG_LENGTH_BITS, blob.iv)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, gcmSpec)
        if (aad != null) {
            cipher.updateAAD(aad)
        }

        return try {
            cipher.doFinal(blob.ciphertext)
        } catch (e: AEADBadTagException) {
            throw VaultCryptoException.AuthenticationFailedException(
                message = "AES-GCM authentication failed",
                cause = e,
            )
        } catch (e: Exception) {
            throw VaultCryptoException.InvalidCiphertextException(
                message = "Unable to decrypt AES-GCM blob",
                cause = e,
            )
        }
    }

    /**
     * Encrypts a single UTF-8 field string into a packed [12-byte IV || ciphertext+tag] byte array,
     * binding [aad] (e.g. "$entryId:$fieldName") into AES-GCM authentication and zeroing
     * intermediate plaintext UTF-8 bytes immediately after encryption.
     */
    fun encryptField(vaultKey: ByteArray, plaintext: String, aad: String): ByteArray {
        val plainBytes = plaintext.toByteArray(StandardCharsets.UTF_8)
        val aadBytes = aad.toByteArray(StandardCharsets.UTF_8)
        return try {
            encrypt(key = vaultKey, plaintext = plainBytes, aad = aadBytes).pack()
        } finally {
            plainBytes.zeroize()
        }
    }

    /**
     * Decrypts a packed [12-byte IV || ciphertext+tag] field byte array back to a UTF-8 string,
     * verifying [aad] (e.g. "$entryId:$fieldName") and zeroing intermediate decrypted bytes
     * immediately after conversion.
     */
    fun decryptField(vaultKey: ByteArray, packedBlob: ByteArray, aad: String): String {
        val blob = EncryptedBlob.unpack(packedBlob)
        val aadBytes = aad.toByteArray(StandardCharsets.UTF_8)
        val decryptedBytes = decrypt(key = vaultKey, blob = blob, aad = aadBytes)
        return try {
            String(decryptedBytes, StandardCharsets.UTF_8)
        } finally {
            decryptedBytes.zeroize()
        }
    }

    companion object {
        private const val ALGORITHM_AES = "AES"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
    }
}
