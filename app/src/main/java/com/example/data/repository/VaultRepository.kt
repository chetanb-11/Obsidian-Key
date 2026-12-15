package com.example.data.repository

import com.example.core.crypto.AesGcmCipher
import com.example.core.crypto.AndroidKeyStoreProvider
import com.example.core.crypto.EncryptedBlob
import com.example.core.crypto.KdfParams
import com.example.core.crypto.LockoutPolicyEngine
import com.example.core.crypto.UnlockMethod
import com.example.core.crypto.VaultCryptoException
import com.example.core.crypto.VaultKeyManager
import com.example.core.crypto.VaultSessionManager
import com.example.core.crypto.WrappedBiometricKey
import com.example.core.crypto.WrappedMasterKey
import com.example.core.crypto.WrappedPinKey
import com.example.core.crypto.zeroize
import com.example.data.local.VaultEntryDao
import com.example.data.local.VaultEntryEntity
import com.example.data.local.VaultMetaDao
import com.example.data.local.VaultMetaEntity
import com.example.data.preferences.SecurityPreferences
import com.example.data.preferences.SecurityPrefsState
import com.example.di.CryptoDispatcher
import com.example.di.IoDispatcher
import com.example.domain.model.VaultEntry
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.crypto.Cipher
import javax.inject.Inject
import javax.inject.Singleton

sealed class MasterUnlockResult {
    data object Success : MasterUnlockResult()
    data class WrongPassword(
        val failedAttempts: Int,
        val redirectToRecoveryPin: Boolean,
    ) : MasterUnlockResult()
    data object VaultNotInitialized : MasterUnlockResult()
}

sealed class PinUnlockResult {
    data object Success : PinUnlockResult()
    data class LockedOut(val remainingSeconds: Long) : PinUnlockResult()
    data class WrongPin(
        val remainingAttempts: Int,
        val lockoutUntilEpochMs: Long,
        val waitDurationSeconds: Long,
    ) : PinUnlockResult()
    data object RecoveryPermanentlyErased : PinUnlockResult()
    data object RecoveryUnavailable : PinUnlockResult()
}

sealed class BiometricUnlockPrepareResult {
    data class Ready(val cipher: Cipher) : BiometricUnlockPrepareResult()
    data object KeyInvalidated : BiometricUnlockPrepareResult()
    data object Failed : BiometricUnlockPrepareResult()
    data object NotEnabled : BiometricUnlockPrepareResult()
}

sealed class BiometricUnlockResult {
    data object Success : BiometricUnlockResult()
    data object KeyInvalidated : BiometricUnlockResult()
    data object Failed : BiometricUnlockResult()
}

sealed class LockedGatePinResult {
    data object Success : LockedGatePinResult()
    data class LockedOut(val remainingSeconds: Long) : LockedGatePinResult()
    data class WrongPin(
        val remainingAttempts: Int,
        val lockoutUntilEpochMs: Long,
        val waitDurationSeconds: Long,
    ) : LockedGatePinResult()
    data object RecoveryPermanentlyErased : LockedGatePinResult()
    data object RecoveryUnavailable : LockedGatePinResult()
}

@Singleton
class VaultRepository @Inject constructor(
    private val entryDao: VaultEntryDao,
    private val metaDao: VaultMetaDao,
    private val securityPreferences: SecurityPreferences,
    private val vaultKeyManager: VaultKeyManager,
    private val aesGcmCipher: AesGcmCipher,
    private val lockoutPolicyEngine: LockoutPolicyEngine,
    private val sessionManager: VaultSessionManager,
    @CryptoDispatcher private val cryptoDispatcher: CoroutineDispatcher = Dispatchers.Default,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _startupError = MutableStateFlow<String?>(null)
    val startupError: StateFlow<String?> = _startupError.asStateFlow()

    val vaultMeta: Flow<VaultMetaEntity?> = flow {
        emitAll(metaDao.observeMeta())
    }
        .flowOn(ioDispatcher)
        .onStart { emit(null) }
        .catch { e ->
            _startupError.value = e.message ?: e::class.java.simpleName
            emit(null)
        }

    val isVaultInitialized: Flow<Boolean> = vaultMeta.map { it != null }

    val securityPrefs: Flow<SecurityPrefsState> = flow {
        emitAll(securityPreferences.state)
    }
        .flowOn(ioDispatcher)
        .onStart { emit(SecurityPrefsState()) }
        .catch { e ->
            _startupError.value = e.message ?: e::class.java.simpleName
            emit(SecurityPrefsState())
        }

    val isUnlocked: StateFlow<Boolean> = sessionManager.isUnlocked

    val mustResetMasterPassword: StateFlow<Boolean> = sessionManager.mustResetMasterPassword

    val mustSetNewPin: StateFlow<Boolean> = sessionManager.mustSetNewPin

    val unlockMethod: StateFlow<UnlockMethod> = sessionManager.unlockMethod

    /**
     * Streams decrypted [VaultEntry] items ONLY while the vault session is unlocked.
     * Locking immediately emits an empty list so decrypted fields are cleared from collectors.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeDecryptedEntries(): Flow<List<VaultEntry>> {
        return sessionManager.isUnlocked.flatMapLatest { unlocked ->
            if (!unlocked) {
                flowOf(emptyList())
            } else {
                flow { emitAll(entryDao.observeAllEntries()) }
                    .flowOn(ioDispatcher)
                    .map { entities ->
                        withContext(cryptoDispatcher) {
                            try {
                                sessionManager.withVaultKey { vaultKey ->
                                    entities.map { entity -> decryptEntity(vaultKey, entity) }
                                }
                            } catch (_: VaultCryptoException.VaultLockedException) {
                                emptyList()
                            }
                        }
                    }
            }
        }
    }

    /**
     * First-time vault setup:
     * 1. Generates random 256-bit vault key.
     * 2. Wraps with Argon2id master password key.
     * 3. Double-wraps with PIN Argon2id key (inner) + StrongBox/TEE Keystore key (outer).
     * 4. Persists [VaultMetaEntity] and unlocks the session as [UnlockMethod.MASTER_PASSWORD].
     */
    suspend fun initializeVault(
        masterPassword: CharArray,
        recoveryPin: CharArray,
        kdfParams: KdfParams = KdfParams(),
        nowEpochMs: Long = System.currentTimeMillis(),
    ) = withContext(cryptoDispatcher) {
        val vaultKey = vaultKeyManager.generateVaultKey()
        try {
            val wrappedMaster = vaultKeyManager.wrapWithMasterPassword(
                vaultKey = vaultKey,
                masterPassword = masterPassword,
                kdfParams = kdfParams,
            )
            val wrappedPin = vaultKeyManager.wrapWithRecoveryPin(
                vaultKey = vaultKey,
                pin = recoveryPin,
                kdfParams = kdfParams,
            )

            val meta = VaultMetaEntity(
                id = VaultMetaEntity.SINGLETON_ID,
                schemaVersion = VaultMetaEntity.CURRENT_SCHEMA_VERSION,
                masterSalt = wrappedMaster.salt,
                masterKdfMemoryKb = wrappedMaster.kdfParams.memoryKb,
                masterKdfIterations = wrappedMaster.kdfParams.iterations,
                masterKdfParallelism = wrappedMaster.kdfParams.parallelism,
                masterKdfVersion = wrappedMaster.kdfParams.version,
                masterWrappedKeyIv = wrappedMaster.wrappedKey.iv,
                masterWrappedKeyCiphertext = wrappedMaster.wrappedKey.ciphertext,
                pinSalt = wrappedPin.salt,
                pinKdfMemoryKb = wrappedPin.kdfParams.memoryKb,
                pinKdfIterations = wrappedPin.kdfParams.iterations,
                pinKdfParallelism = wrappedPin.kdfParams.parallelism,
                pinKdfVersion = wrappedPin.kdfParams.version,
                pinOuterIv = wrappedPin.outerWrappedKey.iv,
                pinOuterCiphertext = wrappedPin.outerWrappedKey.ciphertext,
                pinKeystoreAlias = wrappedPin.keystoreAlias,
                createdAt = nowEpochMs,
                updatedAt = nowEpochMs,
            )

            metaDao.upsertMeta(meta)
            securityPreferences.markPinRecoveryRestored()
            securityPreferences.onSuccessfulUnlock(nowEpochMs)
            sessionManager.unlock(
                vaultKey = vaultKey,
                unlockMethod = UnlockMethod.MASTER_PASSWORD,
                requireMasterPasswordReset = false,
            )
        } finally {
            vaultKey.zeroize()
            masterPassword.zeroize()
            recoveryPin.zeroize()
        }
    }

    /**
     * Attempts to unlock the vault with [masterPassword].
     * Enforces the 3-attempt escalation rule to Recovery PIN when available.
     */
    suspend fun unlockWithMasterPassword(
        masterPassword: CharArray,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): MasterUnlockResult = withContext(cryptoDispatcher) {
        try {
            val meta = metaDao.getMeta() ?: return@withContext MasterUnlockResult.VaultNotInitialized
            val wrappedMaster = meta.toWrappedMasterKey()

            val vaultKey = try {
                vaultKeyManager.unwrapWithMasterPassword(
                    wrapped = wrappedMaster,
                    masterPassword = masterPassword,
                )
            } catch (_: VaultCryptoException.AuthenticationFailedException) {
                val snapshot = securityPreferences.getSnapshot()
                val isPinAvailable = meta.hasRecoveryPin && !snapshot.pinRecoveryErased
                val outcome = lockoutPolicyEngine.recordMasterFailure(
                    currentFailedAttempts = snapshot.masterFailedAttempts,
                    isRecoveryPinAvailable = isPinAvailable,
                )
                securityPreferences.recordMasterFailure(outcome.newFailedAttempts)
                return@withContext MasterUnlockResult.WrongPassword(
                    failedAttempts = outcome.newFailedAttempts,
                    redirectToRecoveryPin = outcome.shouldRedirectToRecoveryPin,
                )
            }

            try {
                val snapshot = securityPreferences.getSnapshot()
                val requiresNewPin = !meta.hasRecoveryPin || snapshot.pinRecoveryErased
                securityPreferences.onSuccessfulUnlock(nowEpochMs)
                sessionManager.unlock(
                    vaultKey = vaultKey,
                    unlockMethod = UnlockMethod.MASTER_PASSWORD,
                    requireMasterPasswordReset = false,
                    requireNewPinSetup = requiresNewPin,
                )
            } finally {
                vaultKey.zeroize()
            }
            MasterUnlockResult.Success
        } finally {
            masterPassword.zeroize()
        }
    }

    /**
     * Attempts to unlock the vault with the 6-digit [pin].
     * Enforces:
     * - Active 30-second cooldown check before derivation.
     * - 30-second wait after EVERY wrong PIN (attempts 1 through 4).
     * - Permanent erasure of Keystore key + PIN-wrapped vault key on attempt 5.
     * - On success: unlocks vault and FORCES a master password reset.
     */
    suspend fun unlockWithRecoveryPin(
        pin: CharArray,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): PinUnlockResult = withContext(cryptoDispatcher) {
        try {
            val meta = metaDao.getMeta() ?: return@withContext PinUnlockResult.RecoveryUnavailable
            val snapshot = securityPreferences.getSnapshot()

            if (!meta.hasRecoveryPin || snapshot.pinRecoveryErased) {
                return@withContext PinUnlockResult.RecoveryUnavailable
            }

            val remainingWait = lockoutPolicyEngine.remainingLockoutSeconds(
                lockoutUntilEpochMs = snapshot.pinLockoutUntilEpochMs,
                nowEpochMs = nowEpochMs,
            )
            if (remainingWait > 0L) {
                return@withContext PinUnlockResult.LockedOut(remainingSeconds = remainingWait)
            }

            val wrappedPin = meta.toWrappedPinKey()
                ?: return@withContext PinUnlockResult.RecoveryUnavailable

            val vaultKey = try {
                vaultKeyManager.unwrapWithRecoveryPin(wrapped = wrappedPin, pin = pin)
            } catch (_: VaultCryptoException) {
                val outcome = lockoutPolicyEngine.recordPinFailure(
                    currentFailedAttempts = snapshot.pinFailedAttempts,
                    nowEpochMs = nowEpochMs,
                )
                if (outcome.shouldEraseRecoveryKey) {
                    // 5th wrong PIN: permanently erase hardware Keystore key and PIN-wrapped blob.
                    vaultKeyManager.permanentlyEraseRecoveryKey(meta.pinKeystoreAlias)
                    metaDao.upsertMeta(
                        meta.copy(
                            pinSalt = null,
                            pinKdfMemoryKb = null,
                            pinKdfIterations = null,
                            pinKdfParallelism = null,
                            pinKdfVersion = null,
                            pinOuterIv = null,
                            pinOuterCiphertext = null,
                            pinKeystoreAlias = null,
                            updatedAt = nowEpochMs,
                        ),
                    )
                    securityPreferences.markPinRecoveryErased()
                    return@withContext PinUnlockResult.RecoveryPermanentlyErased
                } else {
                    securityPreferences.recordPinFailure(
                        newFailedAttempts = outcome.newFailedAttempts,
                        lockoutUntilEpochMs = outcome.lockoutUntilEpochMs,
                    )
                    return@withContext PinUnlockResult.WrongPin(
                        remainingAttempts = outcome.remainingAttempts,
                        lockoutUntilEpochMs = outcome.lockoutUntilEpochMs,
                        waitDurationSeconds = outcome.waitDurationSeconds,
                    )
                }
            }

            try {
                securityPreferences.onSuccessfulUnlock(nowEpochMs)
                // Everyday PIN unlock: opens the vault directly without forcing a master password reset.
                sessionManager.unlock(
                    vaultKey = vaultKey,
                    unlockMethod = UnlockMethod.RECOVERY_PIN,
                    requireMasterPasswordReset = false,
                    requireNewPinSetup = false,
                )
            } finally {
                vaultKey.zeroize()
            }
            PinUnlockResult.Success
        } finally {
            pin.zeroize()
        }
    }

    /**
     * Completes forced master password reset after a valid Recovery PIN unlock.
     * Only re-wraps the active vault key — vault entries are NOT re-encrypted.
     */
    suspend fun completeForcedMasterPasswordReset(
        newMasterPassword: CharArray,
        kdfParams: KdfParams = KdfParams(),
        nowEpochMs: Long = System.currentTimeMillis(),
    ) = withContext(cryptoDispatcher) {
        try {
            val meta = metaDao.getMeta() ?: throw VaultCryptoException.VaultLockedException()
            val wrappedMaster = sessionManager.withVaultKey { vaultKey ->
                vaultKeyManager.wrapWithMasterPassword(
                    vaultKey = vaultKey,
                    masterPassword = newMasterPassword,
                    kdfParams = kdfParams,
                )
            }
            metaDao.upsertMeta(
                meta.copy(
                    masterSalt = wrappedMaster.salt,
                    masterKdfMemoryKb = wrappedMaster.kdfParams.memoryKb,
                    masterKdfIterations = wrappedMaster.kdfParams.iterations,
                    masterKdfParallelism = wrappedMaster.kdfParams.parallelism,
                    masterKdfVersion = wrappedMaster.kdfParams.version,
                    masterWrappedKeyIv = wrappedMaster.wrappedKey.iv,
                    masterWrappedKeyCiphertext = wrappedMaster.wrappedKey.ciphertext,
                    updatedAt = nowEpochMs,
                ),
            )
            sessionManager.markMasterPasswordResetComplete()
        } finally {
            newMasterPassword.zeroize()
        }
    }

    /**
     * Changes the master password from Settings:
     * Verifies [currentMasterPassword] against the stored master wrap, then re-wraps the
     * existing vault key with [newMasterPassword] (entries remain untouched).
     */
    suspend fun changeMasterPassword(
        currentMasterPassword: CharArray,
        newMasterPassword: CharArray,
        kdfParams: KdfParams = KdfParams(),
        nowEpochMs: Long = System.currentTimeMillis(),
    ): Result<Unit> = withContext(cryptoDispatcher) {
        try {
            val meta = metaDao.getMeta()
                ?: return@withContext Result.failure(VaultCryptoException.VaultLockedException())
            val verifiedKey = try {
                vaultKeyManager.unwrapWithMasterPassword(
                    wrapped = meta.toWrappedMasterKey(),
                    masterPassword = currentMasterPassword,
                )
            } catch (e: VaultCryptoException.AuthenticationFailedException) {
                return@withContext Result.failure(e)
            }
            try {
                val rewrapped = vaultKeyManager.wrapWithMasterPassword(
                    vaultKey = verifiedKey,
                    masterPassword = newMasterPassword,
                    kdfParams = kdfParams,
                )
                metaDao.upsertMeta(
                    meta.copy(
                        masterSalt = rewrapped.salt,
                        masterKdfMemoryKb = rewrapped.kdfParams.memoryKb,
                        masterKdfIterations = rewrapped.kdfParams.iterations,
                        masterKdfParallelism = rewrapped.kdfParams.parallelism,
                        masterKdfVersion = rewrapped.kdfParams.version,
                        masterWrappedKeyIv = rewrapped.wrappedKey.iv,
                        masterWrappedKeyCiphertext = rewrapped.wrappedKey.ciphertext,
                        updatedAt = nowEpochMs,
                    ),
                )
                Result.success(Unit)
            } finally {
                verifiedKey.zeroize()
            }
        } finally {
            currentMasterPassword.zeroize()
            newMasterPassword.zeroize()
        }
    }

    /**
     * Changes (or re-provisions after erasure) the 6-digit Recovery PIN from Settings.
     *
     * Crash-safe rotation order:
     * 1. Create and double-wrap with a new Keystore alias.
     * 2. Persist the new WrappedPinKey to Room FIRST.
     * 3. ONLY AFTER the database commit succeeds, delete the old Keystore recovery key.
     */
    suspend fun changeRecoveryPin(
        currentMasterPassword: CharArray,
        newPin: CharArray,
        kdfParams: KdfParams = KdfParams(),
        nowEpochMs: Long = System.currentTimeMillis(),
    ): Result<Unit> = withContext(cryptoDispatcher) {
        try {
            val meta = metaDao.getMeta()
                ?: return@withContext Result.failure(VaultCryptoException.VaultLockedException())
            val oldKeystoreAlias = meta.pinKeystoreAlias
            val verifiedKey = try {
                vaultKeyManager.unwrapWithMasterPassword(
                    wrapped = meta.toWrappedMasterKey(),
                    masterPassword = currentMasterPassword,
                )
            } catch (e: VaultCryptoException.AuthenticationFailedException) {
                return@withContext Result.failure(e)
            }
            try {
                // Step 1: Wrap under a fresh Keystore key without touching the old key yet.
                val wrappedPin = vaultKeyManager.wrapWithRecoveryPin(
                    vaultKey = verifiedKey,
                    pin = newPin,
                    kdfParams = kdfParams,
                )
                try {
                    // Step 2: Persist the new WrappedPinKey to Room FIRST.
                    metaDao.upsertMeta(
                        meta.copy(
                            pinSalt = wrappedPin.salt,
                            pinKdfMemoryKb = wrappedPin.kdfParams.memoryKb,
                            pinKdfIterations = wrappedPin.kdfParams.iterations,
                            pinKdfParallelism = wrappedPin.kdfParams.parallelism,
                            pinKdfVersion = wrappedPin.kdfParams.version,
                            pinOuterIv = wrappedPin.outerWrappedKey.iv,
                            pinOuterCiphertext = wrappedPin.outerWrappedKey.ciphertext,
                            pinKeystoreAlias = wrappedPin.keystoreAlias,
                            updatedAt = nowEpochMs,
                        ),
                    )
                    securityPreferences.markPinRecoveryRestored()
                } catch (dbError: Exception) {
                    // DB write failed: remove the unused new Keystore key and preserve the old one.
                    vaultKeyManager.permanentlyEraseRecoveryKey(wrappedPin.keystoreAlias)
                    throw dbError
                }

                // Step 3: DB commit succeeded — now safely delete the previous Keystore key.
                if (!oldKeystoreAlias.isNullOrBlank() && oldKeystoreAlias != wrappedPin.keystoreAlias) {
                    vaultKeyManager.permanentlyEraseRecoveryKey(oldKeystoreAlias)
                }
                Result.success(Unit)
            } finally {
                verifiedKey.zeroize()
            }
        } finally {
            currentMasterPassword.zeroize()
            newPin.zeroize()
        }
    }

    /**
     * Resets the master password while the vault is already unlocked (via PIN, fingerprint,
     * or master password) without requiring the old master password.
     * Only re-wraps the active vault key — stored vault entries are NOT re-encrypted.
     */
    suspend fun resetMasterPassword(
        newMasterPassword: CharArray,
        kdfParams: KdfParams = KdfParams(),
        nowEpochMs: Long = System.currentTimeMillis(),
    ): Result<Unit> = withContext(cryptoDispatcher) {
        try {
            val meta = metaDao.getMeta()
                ?: return@withContext Result.failure(VaultCryptoException.VaultLockedException())
            val wrappedMaster = try {
                sessionManager.withVaultKey { vaultKey ->
                    vaultKeyManager.wrapWithMasterPassword(
                        vaultKey = vaultKey,
                        masterPassword = newMasterPassword,
                        kdfParams = kdfParams,
                    )
                }
            } catch (e: Exception) {
                return@withContext Result.failure(e)
            }
            metaDao.upsertMeta(
                meta.copy(
                    masterSalt = wrappedMaster.salt,
                    masterKdfMemoryKb = wrappedMaster.kdfParams.memoryKb,
                    masterKdfIterations = wrappedMaster.kdfParams.iterations,
                    masterKdfParallelism = wrappedMaster.kdfParams.parallelism,
                    masterKdfVersion = wrappedMaster.kdfParams.version,
                    masterWrappedKeyIv = wrappedMaster.wrappedKey.iv,
                    masterWrappedKeyCiphertext = wrappedMaster.wrappedKey.ciphertext,
                    updatedAt = nowEpochMs,
                ),
            )
            Result.success(Unit)
        } finally {
            newMasterPassword.zeroize()
        }
    }

    /**
     * Sets or rotates the 6-digit PIN while the vault is already unlocked (used both for
     * mandatory new-PIN setup after master unlock when PIN was erased and for Settings -> Change PIN).
     *
     * Crash-safe rotation order:
     * 1. Create and double-wrap with a fresh Keystore alias using the active in-memory vault key.
     * 2. Persist the new WrappedPinKey to Room FIRST.
     * 3. ONLY AFTER the database commit succeeds, delete the old Keystore key.
     */
    suspend fun setPinWhileUnlocked(
        newPin: CharArray,
        kdfParams: KdfParams = KdfParams(),
        nowEpochMs: Long = System.currentTimeMillis(),
    ): Result<Unit> = withContext(cryptoDispatcher) {
        try {
            val meta = metaDao.getMeta()
                ?: return@withContext Result.failure(VaultCryptoException.VaultLockedException())
            val oldKeystoreAlias = meta.pinKeystoreAlias
            val wrappedPin = try {
                sessionManager.withVaultKey { vaultKey ->
                    vaultKeyManager.wrapWithRecoveryPin(
                        vaultKey = vaultKey,
                        pin = newPin,
                        kdfParams = kdfParams,
                    )
                }
            } catch (e: Exception) {
                return@withContext Result.failure(e)
            }
            try {
                // Step 1: Persist the new WrappedPinKey to Room FIRST.
                metaDao.upsertMeta(
                    meta.copy(
                        pinSalt = wrappedPin.salt,
                        pinKdfMemoryKb = wrappedPin.kdfParams.memoryKb,
                        pinKdfIterations = wrappedPin.kdfParams.iterations,
                        pinKdfParallelism = wrappedPin.kdfParams.parallelism,
                        pinKdfVersion = wrappedPin.kdfParams.version,
                        pinOuterIv = wrappedPin.outerWrappedKey.iv,
                        pinOuterCiphertext = wrappedPin.outerWrappedKey.ciphertext,
                        pinKeystoreAlias = wrappedPin.keystoreAlias,
                        updatedAt = nowEpochMs,
                    ),
                )
                securityPreferences.markPinRecoveryRestored()
                sessionManager.markNewPinSetupComplete()
            } catch (dbError: Exception) {
                // DB write failed: remove the unused new Keystore key and preserve the old one.
                vaultKeyManager.permanentlyEraseRecoveryKey(wrappedPin.keystoreAlias)
                throw dbError
            }

            // Step 2: DB commit succeeded — now safely delete the previous Keystore key.
            if (!oldKeystoreAlias.isNullOrBlank() && oldKeystoreAlias != wrappedPin.keystoreAlias) {
                vaultKeyManager.permanentlyEraseRecoveryKey(oldKeystoreAlias)
            }
            Result.success(Unit)
        } finally {
            newPin.zeroize()
        }
    }

    // -------------------------------------------------------------------------
    // Phase 2: Biometric Unlock (BIOMETRIC_STRONG + CryptoObject)
    // -------------------------------------------------------------------------

    /**
     * Step 1 of enabling biometric unlock from Settings:
     * Allowed when the current session was unlocked with the PIN or master password.
     * Creates a new Keystore key (`setUserAuthenticationRequired(true)`,
     * `setInvalidatedByBiometricEnrollment(true)`) and returns an ENCRYPT [Cipher] for `CryptoObject`.
     */
    suspend fun prepareBiometricEnrollment(): Result<Cipher> = withContext(cryptoDispatcher) {
        val method = sessionManager.unlockMethod.value
        val allowedMethod = method == UnlockMethod.MASTER_PASSWORD || method == UnlockMethod.RECOVERY_PIN
        if (!sessionManager.isUnlocked.value || !allowedMethod) {
            return@withContext Result.failure(
                IllegalStateException("Unlock with your PIN or master password to enable biometric unlock"),
            )
        }
        try {
            val cipher = vaultKeyManager.prepareBiometricEnrollmentCipher(
                alias = AndroidKeyStoreProvider.BIOMETRIC_KEY_ALIAS,
            )
            Result.success(cipher)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Step 2 of enabling biometric unlock:
     * Uses the `BiometricPrompt`-authenticated ENCRYPT [Cipher] to wrap a third copy of the
     * active vault key and persists it in [VaultMetaEntity]'s reserved biometric slot.
     */
    suspend fun completeBiometricEnrollment(
        authenticatedCipher: Cipher,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): Result<Unit> = withContext(cryptoDispatcher) {
        val method = sessionManager.unlockMethod.value
        val allowedMethod = method == UnlockMethod.MASTER_PASSWORD || method == UnlockMethod.RECOVERY_PIN
        if (!sessionManager.isUnlocked.value || !allowedMethod) {
            vaultKeyManager.deleteBiometricKey(AndroidKeyStoreProvider.BIOMETRIC_KEY_ALIAS)
            return@withContext Result.failure(
                IllegalStateException("Unlock with your PIN or master password to enable biometric unlock"),
            )
        }
        try {
            val meta = metaDao.getMeta()
                ?: return@withContext Result.failure(VaultCryptoException.VaultLockedException())
            val wrappedBiometric = sessionManager.withVaultKey { vaultKey ->
                vaultKeyManager.wrapWithAuthenticatedBiometricCipher(
                    authenticatedCipher = authenticatedCipher,
                    vaultKey = vaultKey,
                    alias = AndroidKeyStoreProvider.BIOMETRIC_KEY_ALIAS,
                )
            }
            metaDao.upsertMeta(
                meta.copy(
                    biometricKeystoreAlias = wrappedBiometric.keystoreAlias,
                    biometricWrappedKeyIv = wrappedBiometric.wrappedKey.iv,
                    biometricWrappedKeyCiphertext = wrappedBiometric.wrappedKey.ciphertext,
                    updatedAt = nowEpochMs,
                ),
            )
            Result.success(Unit)
        } catch (e: Exception) {
            vaultKeyManager.deleteBiometricKey(AndroidKeyStoreProvider.BIOMETRIC_KEY_ALIAS)
            Result.failure(e)
        }
    }

    /**
     * Cleans up a newly created Keystore biometric key if the user cancels enrollment before saving.
     */
    suspend fun cancelPendingBiometricEnrollment() = withContext(cryptoDispatcher) {
        val meta = metaDao.getMeta()
        if (meta == null || !meta.hasBiometricUnlock) {
            vaultKeyManager.deleteBiometricKey(AndroidKeyStoreProvider.BIOMETRIC_KEY_ALIAS)
        }
    }

    /**
     * Disables biometric unlock by clearing the wrapped biometric slot in [VaultMetaEntity]
     * and deleting the Android Keystore biometric key.
     */
    suspend fun disableBiometricUnlock(
        nowEpochMs: Long = System.currentTimeMillis(),
    ) = withContext(cryptoDispatcher) {
        val meta = metaDao.getMeta()
        val aliasToDelete = meta?.biometricKeystoreAlias ?: AndroidKeyStoreProvider.BIOMETRIC_KEY_ALIAS
        if (meta != null && meta.hasBiometricUnlock) {
            metaDao.upsertMeta(
                meta.copy(
                    biometricKeystoreAlias = null,
                    biometricWrappedKeyIv = null,
                    biometricWrappedKeyCiphertext = null,
                    updatedAt = nowEpochMs,
                ),
            )
        }
        vaultKeyManager.deleteBiometricKey(aliasToDelete)
        securityPreferences.setAllowBiometricForLockedEntries(false)
    }

    /**
     * Step 1 of biometric unlock on the Unlock screen:
     * Initializes the Keystore DECRYPT [Cipher] for `BiometricPrompt.CryptoObject`.
     * If the key was permanently invalidated (new fingerprint enrolled) or unavailable,
     * immediately deletes the biometric wrapped copy and Keystore key so the user falls back
     * to the master password.
     */
    suspend fun prepareBiometricUnlock(
        nowEpochMs: Long = System.currentTimeMillis(),
    ): BiometricUnlockPrepareResult = withContext(cryptoDispatcher) {
        val meta = metaDao.getMeta()
        val wrapped = meta?.toWrappedBiometricKey()
            ?: return@withContext BiometricUnlockPrepareResult.NotEnabled

        try {
            val cipher = vaultKeyManager.prepareBiometricUnlockCipher(wrapped)
            BiometricUnlockPrepareResult.Ready(cipher)
        } catch (_: VaultCryptoException.BiometricKeyInvalidatedException) {
            disableBiometricUnlock(nowEpochMs)
            BiometricUnlockPrepareResult.KeyInvalidated
        } catch (_: Exception) {
            disableBiometricUnlock(nowEpochMs)
            BiometricUnlockPrepareResult.Failed
        }
    }

    /**
     * Step 2 of biometric unlock:
     * Unwraps the biometric copy of the vault key using the `BiometricPrompt`-authenticated [Cipher].
     * On any crypto/invalidation error, deletes the biometric wrapped copy and Keystore key.
     */
    suspend fun completeBiometricUnlock(
        authenticatedCipher: Cipher,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): BiometricUnlockResult = withContext(cryptoDispatcher) {
        val meta = metaDao.getMeta()
        val wrapped = meta?.toWrappedBiometricKey()
            ?: return@withContext BiometricUnlockResult.Failed

        val vaultKey = try {
            vaultKeyManager.unwrapWithAuthenticatedBiometricCipher(
                authenticatedCipher = authenticatedCipher,
                wrapped = wrapped,
            )
        } catch (_: VaultCryptoException.BiometricKeyInvalidatedException) {
            disableBiometricUnlock(nowEpochMs)
            return@withContext BiometricUnlockResult.KeyInvalidated
        } catch (_: Exception) {
            disableBiometricUnlock(nowEpochMs)
            return@withContext BiometricUnlockResult.Failed
        }

        try {
            val snapshot = securityPreferences.getSnapshot()
            val requiresNewPin = !meta.hasRecoveryPin || snapshot.pinRecoveryErased
            securityPreferences.onSuccessfulUnlock(nowEpochMs)
            sessionManager.unlock(
                vaultKey = vaultKey,
                unlockMethod = UnlockMethod.BIOMETRIC,
                requireMasterPasswordReset = false,
                requireNewPinSetup = requiresNewPin,
            )
        } finally {
            vaultKey.zeroize()
        }
        BiometricUnlockResult.Success
    }

    // -------------------------------------------------------------------------
    // Locked Entries authentication & preferences
    // -------------------------------------------------------------------------

    /**
     * Verifies the 6-digit recovery PIN to open Settings -> Locked.
     * Shares the exact same recovery key, attempt counter, 30-second cooldown, and 5th-attempt
     * permanent erasure rules as [unlockWithRecoveryPin], EXCEPT a valid PIN here does NOT
     * force a master password reset.
     */
    suspend fun verifyRecoveryPinForLockedEntries(
        pin: CharArray,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): LockedGatePinResult = withContext(cryptoDispatcher) {
        try {
            val meta = metaDao.getMeta() ?: return@withContext LockedGatePinResult.RecoveryUnavailable
            val snapshot = securityPreferences.getSnapshot()

            if (!meta.hasRecoveryPin || snapshot.pinRecoveryErased) {
                return@withContext LockedGatePinResult.RecoveryUnavailable
            }

            val remainingWait = lockoutPolicyEngine.remainingLockoutSeconds(
                lockoutUntilEpochMs = snapshot.pinLockoutUntilEpochMs,
                nowEpochMs = nowEpochMs,
            )
            if (remainingWait > 0L) {
                return@withContext LockedGatePinResult.LockedOut(remainingSeconds = remainingWait)
            }

            val wrappedPin = meta.toWrappedPinKey()
                ?: return@withContext LockedGatePinResult.RecoveryUnavailable

            val vaultKey = try {
                vaultKeyManager.unwrapWithRecoveryPin(wrapped = wrappedPin, pin = pin)
            } catch (_: VaultCryptoException) {
                val outcome = lockoutPolicyEngine.recordPinFailure(
                    currentFailedAttempts = snapshot.pinFailedAttempts,
                    nowEpochMs = nowEpochMs,
                )
                if (outcome.shouldEraseRecoveryKey) {
                    vaultKeyManager.permanentlyEraseRecoveryKey(meta.pinKeystoreAlias)
                    metaDao.upsertMeta(
                        meta.copy(
                            pinSalt = null,
                            pinKdfMemoryKb = null,
                            pinKdfIterations = null,
                            pinKdfParallelism = null,
                            pinKdfVersion = null,
                            pinOuterIv = null,
                            pinOuterCiphertext = null,
                            pinKeystoreAlias = null,
                            updatedAt = nowEpochMs,
                        ),
                    )
                    securityPreferences.markPinRecoveryErased()
                    return@withContext LockedGatePinResult.RecoveryPermanentlyErased
                } else {
                    securityPreferences.recordPinFailure(
                        newFailedAttempts = outcome.newFailedAttempts,
                        lockoutUntilEpochMs = outcome.lockoutUntilEpochMs,
                    )
                    return@withContext LockedGatePinResult.WrongPin(
                        remainingAttempts = outcome.remainingAttempts,
                        lockoutUntilEpochMs = outcome.lockoutUntilEpochMs,
                        waitDurationSeconds = outcome.waitDurationSeconds,
                    )
                }
            }

            try {
                securityPreferences.onSuccessfulUnlock(nowEpochMs)
            } finally {
                vaultKey.zeroize()
            }
            LockedGatePinResult.Success
        } finally {
            pin.zeroize()
        }
    }

    /**
     * Fallback gate for Settings -> Locked when the recovery PIN has been erased or is unavailable.
     */
    suspend fun verifyMasterPasswordForLockedEntries(
        masterPassword: CharArray,
    ): Boolean = withContext(cryptoDispatcher) {
        try {
            val meta = metaDao.getMeta() ?: return@withContext false
            val vaultKey = try {
                vaultKeyManager.unwrapWithMasterPassword(
                    wrapped = meta.toWrappedMasterKey(),
                    masterPassword = masterPassword,
                )
            } catch (_: VaultCryptoException.AuthenticationFailedException) {
                return@withContext false
            }
            vaultKey.zeroize()
            true
        } finally {
            masterPassword.zeroize()
        }
    }

    suspend fun prepareBiometricForLockedEntries(
        nowEpochMs: Long = System.currentTimeMillis(),
    ): BiometricUnlockPrepareResult = prepareBiometricUnlock(nowEpochMs)

    suspend fun completeBiometricForLockedEntries(
        authenticatedCipher: Cipher,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): BiometricUnlockResult = withContext(cryptoDispatcher) {
        val meta = metaDao.getMeta()
        val wrapped = meta?.toWrappedBiometricKey()
            ?: return@withContext BiometricUnlockResult.Failed

        val vaultKey = try {
            vaultKeyManager.unwrapWithAuthenticatedBiometricCipher(
                authenticatedCipher = authenticatedCipher,
                wrapped = wrapped,
            )
        } catch (_: VaultCryptoException.BiometricKeyInvalidatedException) {
            disableBiometricUnlock(nowEpochMs)
            return@withContext BiometricUnlockResult.KeyInvalidated
        } catch (_: Exception) {
            disableBiometricUnlock(nowEpochMs)
            return@withContext BiometricUnlockResult.Failed
        }
        vaultKey.zeroize()
        BiometricUnlockResult.Success
    }

    suspend fun setAllowBiometricForLockedEntries(allowed: Boolean) {
        withContext(ioDispatcher) {
            securityPreferences.setAllowBiometricForLockedEntries(allowed)
        }
    }

    /**
     * Encrypts EVERY field individually with a fresh random 12-byte IV and field-bound AAD
     * (`"$entryId:$fieldName"`) before saving to Room.
     */
    suspend fun saveEntry(
        existingId: String?,
        title: String,
        username: String,
        password: String,
        url: String,
        notes: String,
        favourite: Boolean,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): VaultEntry = withContext(cryptoDispatcher) {
        val id = existingId ?: UUID.randomUUID().toString()
        val existingEntity = existingId?.let { entryDao.getEntryById(it) }
        val existingCreatedAt = existingEntity?.createdAt ?: nowEpochMs
        val existingIsLocked = existingEntity?.isLocked ?: false
        val entity = sessionManager.withVaultKey { vaultKey ->
            VaultEntryEntity(
                id = id,
                encryptedTitle = aesGcmCipher.encryptField(vaultKey, title.trim(), fieldAad(id, FIELD_TITLE)),
                encryptedUsername = aesGcmCipher.encryptField(vaultKey, username.trim(), fieldAad(id, FIELD_USERNAME)),
                encryptedPassword = aesGcmCipher.encryptField(vaultKey, password, fieldAad(id, FIELD_PASSWORD)),
                encryptedUrl = aesGcmCipher.encryptField(vaultKey, url.trim(), fieldAad(id, FIELD_URL)),
                encryptedNotes = aesGcmCipher.encryptField(vaultKey, notes.trim(), fieldAad(id, FIELD_NOTES)),
                favourite = favourite,
                isLocked = existingIsLocked,
                createdAt = existingCreatedAt,
                updatedAt = nowEpochMs,
            )
        }
        entryDao.upsertEntry(entity)
        VaultEntry(
            id = id,
            title = title.trim(),
            username = username.trim(),
            password = password,
            url = url.trim(),
            notes = notes.trim(),
            favourite = favourite,
            isLocked = existingIsLocked,
            createdAt = existingCreatedAt,
            updatedAt = nowEpochMs,
        )
    }

    suspend fun toggleFavourite(id: String, favourite: Boolean, nowEpochMs: Long = System.currentTimeMillis()) {
        withContext(ioDispatcher) {
            entryDao.updateFavourite(id = id, favourite = favourite, updatedAt = nowEpochMs)
        }
    }

    suspend fun setEntryLocked(id: String, isLocked: Boolean, nowEpochMs: Long = System.currentTimeMillis()) {
        withContext(ioDispatcher) {
            entryDao.updateLocked(id = id, isLocked = isLocked, updatedAt = nowEpochMs)
        }
    }

    suspend fun deleteEntry(id: String) {
        withContext(ioDispatcher) {
            entryDao.deleteEntryById(id)
        }
    }

    suspend fun setAutoLockTimeoutSeconds(seconds: Int) {
        withContext(ioDispatcher) {
            securityPreferences.setAutoLockTimeoutSeconds(seconds)
        }
    }

    fun lockVault() {
        sessionManager.lock()
    }

    private fun decryptEntity(vaultKey: ByteArray, entity: VaultEntryEntity): VaultEntry {
        val id = entity.id
        return VaultEntry(
            id = id,
            title = aesGcmCipher.decryptField(vaultKey, entity.encryptedTitle, fieldAad(id, FIELD_TITLE)),
            username = aesGcmCipher.decryptField(vaultKey, entity.encryptedUsername, fieldAad(id, FIELD_USERNAME)),
            password = aesGcmCipher.decryptField(vaultKey, entity.encryptedPassword, fieldAad(id, FIELD_PASSWORD)),
            url = aesGcmCipher.decryptField(vaultKey, entity.encryptedUrl, fieldAad(id, FIELD_URL)),
            notes = aesGcmCipher.decryptField(vaultKey, entity.encryptedNotes, fieldAad(id, FIELD_NOTES)),
            favourite = entity.favourite,
            isLocked = entity.isLocked,
            createdAt = entity.createdAt,
            updatedAt = entity.updatedAt,
        )
    }

    private fun VaultMetaEntity.toWrappedMasterKey(): WrappedMasterKey {
        return WrappedMasterKey(
            salt = masterSalt,
            kdfParams = KdfParams(
                memoryKb = masterKdfMemoryKb,
                iterations = masterKdfIterations,
                parallelism = masterKdfParallelism,
                version = masterKdfVersion,
            ),
            wrappedKey = EncryptedBlob(
                iv = masterWrappedKeyIv,
                ciphertext = masterWrappedKeyCiphertext,
            ),
        )
    }

    private fun VaultMetaEntity.toWrappedPinKey(): WrappedPinKey? {
        val salt = pinSalt ?: return null
        val mem = pinKdfMemoryKb ?: return null
        val iter = pinKdfIterations ?: return null
        val par = pinKdfParallelism ?: return null
        val ver = pinKdfVersion ?: return null
        val iv = pinOuterIv ?: return null
        val ct = pinOuterCiphertext ?: return null
        val alias = pinKeystoreAlias ?: return null
        return WrappedPinKey(
            salt = salt,
            kdfParams = KdfParams(
                memoryKb = mem,
                iterations = iter,
                parallelism = par,
                version = ver,
            ),
            outerWrappedKey = EncryptedBlob(iv = iv, ciphertext = ct),
            keystoreAlias = alias,
        )
    }

    private fun VaultMetaEntity.toWrappedBiometricKey(): WrappedBiometricKey? {
        val alias = biometricKeystoreAlias?.takeIf { it.isNotBlank() } ?: return null
        val iv = biometricWrappedKeyIv ?: return null
        val ct = biometricWrappedKeyCiphertext ?: return null
        return WrappedBiometricKey(
            keystoreAlias = alias,
            wrappedKey = EncryptedBlob(iv = iv, ciphertext = ct),
        )
    }

    companion object {
        const val FIELD_TITLE = "title"
        const val FIELD_USERNAME = "username"
        const val FIELD_PASSWORD = "password"
        const val FIELD_URL = "url"
        const val FIELD_NOTES = "notes"

        fun fieldAad(entryId: String, fieldName: String): String = "$entryId:$fieldName"
    }
}
