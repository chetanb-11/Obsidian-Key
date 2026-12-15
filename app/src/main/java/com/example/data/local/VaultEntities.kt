package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Room entity storing a single credential record.
 *
 * Security invariant:
 * - Only [id] (UUID), [favourite], [createdAt], and [updatedAt] are plaintext.
 * - Every sensitive field stores a packed AES-256-GCM blob ([12-byte random IV || ciphertext+tag]).
 */
@Entity(tableName = "vault_entries")
data class VaultEntryEntity(
    @PrimaryKey val id: String,
    val encryptedTitle: ByteArray,
    val encryptedUsername: ByteArray,
    val encryptedPassword: ByteArray,
    val encryptedUrl: ByteArray,
    val encryptedNotes: ByteArray,
    val favourite: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val isLocked: Boolean = false,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VaultEntryEntity) return false
        return id == other.id &&
            encryptedTitle.contentEquals(other.encryptedTitle) &&
            encryptedUsername.contentEquals(other.encryptedUsername) &&
            encryptedPassword.contentEquals(other.encryptedPassword) &&
            encryptedUrl.contentEquals(other.encryptedUrl) &&
            encryptedNotes.contentEquals(other.encryptedNotes) &&
            favourite == other.favourite &&
            isLocked == other.isLocked &&
            createdAt == other.createdAt &&
            updatedAt == other.updatedAt
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + encryptedTitle.contentHashCode()
        result = 31 * result + encryptedUsername.contentHashCode()
        result = 31 * result + encryptedPassword.contentHashCode()
        result = 31 * result + encryptedUrl.contentHashCode()
        result = 31 * result + encryptedNotes.contentHashCode()
        result = 31 * result + favourite.hashCode()
        result = 31 * result + isLocked.hashCode()
        result = 31 * result + createdAt.hashCode()
        result = 31 * result + updatedAt.hashCode()
        return result
    }
}

/**
 * Singleton Room entity holding vault key wrapping metadata:
 * - Master password Argon2id salt, parameters, and AES-GCM wrapped vault key.
 * - Recovery PIN Argon2id salt, parameters, Keystore alias, and double-wrapped vault key
 *   (all nulled permanently if 5 wrong PINs erase recovery).
 * - Biometric unlock slot reserved for Phase 2 (`BiometricPrompt` Keystore wrap).
 */
@Entity(tableName = "vault_meta")
data class VaultMetaEntity(
    @PrimaryKey val id: Int = SINGLETON_ID,
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    // Master password wrap
    val masterSalt: ByteArray,
    val masterKdfMemoryKb: Int,
    val masterKdfIterations: Int,
    val masterKdfParallelism: Int,
    val masterKdfVersion: Int,
    val masterWrappedKeyIv: ByteArray,
    val masterWrappedKeyCiphertext: ByteArray,
    // Recovery PIN double-wrap (nullable once permanently erased after 5 wrong attempts)
    val pinSalt: ByteArray?,
    val pinKdfMemoryKb: Int?,
    val pinKdfIterations: Int?,
    val pinKdfParallelism: Int?,
    val pinKdfVersion: Int?,
    val pinOuterIv: ByteArray?,
    val pinOuterCiphertext: ByteArray?,
    val pinKeystoreAlias: String?,
    // Phase 2 biometric wrap slot (prepared, UI not built yet)
    val biometricKeystoreAlias: String? = null,
    val biometricWrappedKeyIv: ByteArray? = null,
    val biometricWrappedKeyCiphertext: ByteArray? = null,
    val createdAt: Long,
    val updatedAt: Long,
) {
    val hasRecoveryPin: Boolean
        get() = pinSalt != null &&
            pinOuterIv != null &&
            pinOuterCiphertext != null &&
            !pinKeystoreAlias.isNullOrBlank()

    val hasBiometricUnlock: Boolean
        get() = !biometricKeystoreAlias.isNullOrBlank() &&
            biometricWrappedKeyIv != null &&
            biometricWrappedKeyCiphertext != null

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VaultMetaEntity) return false
        return id == other.id &&
            schemaVersion == other.schemaVersion &&
            masterSalt.contentEquals(other.masterSalt) &&
            masterKdfMemoryKb == other.masterKdfMemoryKb &&
            masterKdfIterations == other.masterKdfIterations &&
            masterKdfParallelism == other.masterKdfParallelism &&
            masterKdfVersion == other.masterKdfVersion &&
            masterWrappedKeyIv.contentEquals(other.masterWrappedKeyIv) &&
            masterWrappedKeyCiphertext.contentEquals(other.masterWrappedKeyCiphertext) &&
            pinSalt.contentEquals(other.pinSalt) &&
            pinKdfMemoryKb == other.pinKdfMemoryKb &&
            pinKdfIterations == other.pinKdfIterations &&
            pinKdfParallelism == other.pinKdfParallelism &&
            pinKdfVersion == other.pinKdfVersion &&
            pinOuterIv.contentEquals(other.pinOuterIv) &&
            pinOuterCiphertext.contentEquals(other.pinOuterCiphertext) &&
            pinKeystoreAlias == other.pinKeystoreAlias &&
            biometricKeystoreAlias == other.biometricKeystoreAlias &&
            biometricWrappedKeyIv.contentEquals(other.biometricWrappedKeyIv) &&
            biometricWrappedKeyCiphertext.contentEquals(other.biometricWrappedKeyCiphertext) &&
            createdAt == other.createdAt &&
            updatedAt == other.updatedAt
    }

    override fun hashCode(): Int {
        var result = id
        result = 31 * result + schemaVersion
        result = 31 * result + masterSalt.contentHashCode()
        result = 31 * result + masterWrappedKeyCiphertext.contentHashCode()
        result = 31 * result + (pinKeystoreAlias?.hashCode() ?: 0)
        result = 31 * result + updatedAt.hashCode()
        return result
    }

    companion object {
        const val SINGLETON_ID = 1
        const val CURRENT_SCHEMA_VERSION = 1
    }
}
