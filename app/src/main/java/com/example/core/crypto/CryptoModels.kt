package com.example.core.crypto

import org.bouncycastle.crypto.params.Argon2Parameters
import java.util.Arrays

/**
 * Parameters for Argon2id key derivation stored alongside each wrapped vault key.
 * Persisting these parameters in VaultMeta allows safe future tuning without
 * breaking existing vaults.
 */
data class KdfParams(
    val memoryKb: Int = DEFAULT_MEMORY_KB,
    val iterations: Int = DEFAULT_ITERATIONS,
    val parallelism: Int = DEFAULT_PARALLELISM,
    val version: Int = Argon2Parameters.ARGON2_VERSION_13,
    val outputLengthBytes: Int = VAULT_KEY_SIZE_BYTES,
) {
    companion object {
        const val VAULT_KEY_SIZE_BYTES = 32 // 256-bit AES vault key
        const val SALT_SIZE_BYTES = 16      // 128-bit random KDF salt
        const val DEFAULT_MEMORY_KB = 65_536 // 64 MB
        const val DEFAULT_ITERATIONS = 3
        const val DEFAULT_PARALLELISM = 1
    }
}

/**
 * Container for an AES-256-GCM encryption output: a unique 12-byte IV paired
 * with ciphertext (which includes the trailing 16-byte GCM authentication tag).
 */
data class EncryptedBlob(
    val iv: ByteArray,
    val ciphertext: ByteArray,
) {
    /**
     * Serializes as [12-byte IV || ciphertext+tag] for compact Room BLOB storage.
     */
    fun pack(): ByteArray {
        require(iv.size == IV_SIZE_BYTES) { "GCM IV must be $IV_SIZE_BYTES bytes" }
        val result = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, result, 0, iv.size)
        System.arraycopy(ciphertext, 0, result, iv.size, ciphertext.size)
        return result
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncryptedBlob) return false
        return iv.contentEquals(other.iv) && ciphertext.contentEquals(other.ciphertext)
    }

    override fun hashCode(): Int {
        var result = iv.contentHashCode()
        result = 31 * result + ciphertext.contentHashCode()
        return result
    }

    companion object {
        const val IV_SIZE_BYTES = 12
        const val GCM_TAG_SIZE_BYTES = 16

        fun unpack(packed: ByteArray): EncryptedBlob {
            if (packed.size < IV_SIZE_BYTES + GCM_TAG_SIZE_BYTES) {
                throw VaultCryptoException.InvalidCiphertextException(
                    "Encrypted blob is shorter than minimum IV + GCM tag length",
                )
            }
            val iv = packed.copyOfRange(0, IV_SIZE_BYTES)
            val ciphertext = packed.copyOfRange(IV_SIZE_BYTES, packed.size)
            return EncryptedBlob(iv = iv, ciphertext = ciphertext)
        }
    }
}

/**
 * Vault key wrapped once with a master-password-derived Argon2id key.
 */
data class WrappedMasterKey(
    val salt: ByteArray,
    val kdfParams: KdfParams,
    val wrappedKey: EncryptedBlob,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WrappedMasterKey) return false
        return salt.contentEquals(other.salt) &&
            kdfParams == other.kdfParams &&
            wrappedKey == other.wrappedKey
    }

    override fun hashCode(): Int {
        var result = salt.contentHashCode()
        result = 31 * result + kdfParams.hashCode()
        result = 31 * result + wrappedKey.hashCode()
        return result
    }
}

/**
 * Vault key double-wrapped for 6-digit Recovery PIN:
 * 1. Inner wrap: AES-256-GCM key derived from the 6-digit PIN via Argon2id.
 * 2. Outer wrap: AES-256-GCM key stored in Android Keystore (StrongBox / TEE).
 *
 * Unwrap decrypts the outer Android Keystore layer first, then derives the PIN key
 * and decrypts the inner AES-256-GCM layer (a wrong PIN fails inner GCM authentication).
 */
data class WrappedPinKey(
    val salt: ByteArray,
    val kdfParams: KdfParams,
    val outerWrappedKey: EncryptedBlob,
    val keystoreAlias: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WrappedPinKey) return false
        return salt.contentEquals(other.salt) &&
            kdfParams == other.kdfParams &&
            outerWrappedKey == other.outerWrappedKey &&
            keystoreAlias == other.keystoreAlias
    }

    override fun hashCode(): Int {
        var result = salt.contentHashCode()
        result = 31 * result + kdfParams.hashCode()
        result = 31 * result + outerWrappedKey.hashCode()
        result = 31 * result + keystoreAlias.hashCode()
        return result
    }
}

/**
 * Reserved Phase 2 container for a biometric-protected copy of the vault key.
 */
data class WrappedBiometricKey(
    val keystoreAlias: String,
    val wrappedKey: EncryptedBlob,
)

/**
 * Typed cryptographic errors surfaced cleanly without leaking secret values.
 */
sealed class VaultCryptoException(message: String, cause: Throwable? = null) :
    Exception(message, cause) {
    class AuthenticationFailedException(message: String = "Authentication failed", cause: Throwable? = null) :
        VaultCryptoException(message, cause)

    class KeystoreUnavailableException(message: String, cause: Throwable? = null) :
        VaultCryptoException(message, cause)

    class InvalidCiphertextException(message: String, cause: Throwable? = null) :
        VaultCryptoException(message, cause)

    class VaultLockedException(message: String = "Vault is locked") :
        VaultCryptoException(message)

    class BiometricKeyInvalidatedException(
        message: String = "Biometric key was invalidated",
        cause: Throwable? = null,
    ) : VaultCryptoException(message, cause)
}

/**
 * Tracks how the current active session was unlocked.
 * Enabling biometric unlock in Settings is strictly gated to [MASTER_PASSWORD].
 */
enum class UnlockMethod {
    NONE,
    MASTER_PASSWORD,
    RECOVERY_PIN,
    BIOMETRIC,
}

/**
 * Overwrites sensitive byte arrays in memory immediately after use.
 */
fun ByteArray.zeroize() {
    Arrays.fill(this, 0.toByte())
}

/**
 * Overwrites sensitive character arrays (passwords/PINs) in memory immediately after use.
 */
fun CharArray.zeroize() {
    Arrays.fill(this, '\u0000')
}
