package com.example.core.crypto

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Holds the active 256-bit vault key strictly in RAM while unlocked and guarantees
 * zeroization of every key byte on lock, backgrounding, or idle timeout.
 *
 * Also tracks [unlockMethod] so sensitive settings actions (such as enabling biometric unlock)
 * are allowed only when the current session was unlocked with the master password.
 */
@Singleton
class VaultSessionManager @Inject constructor() {

    private val lockObj = Any()
    private var activeVaultKey: ByteArray? = null

    private val _isUnlocked = MutableStateFlow(false)
    val isUnlocked: StateFlow<Boolean> = _isUnlocked.asStateFlow()

    private val _mustResetMasterPassword = MutableStateFlow(false)
    val mustResetMasterPassword: StateFlow<Boolean> = _mustResetMasterPassword.asStateFlow()

    private val _mustSetNewPin = MutableStateFlow(false)
    val mustSetNewPin: StateFlow<Boolean> = _mustSetNewPin.asStateFlow()

    private val _unlockMethod = MutableStateFlow(UnlockMethod.NONE)
    val unlockMethod: StateFlow<UnlockMethod> = _unlockMethod.asStateFlow()

    /**
     * Stores a defensive copy of [vaultKey] in memory and zeroizes any previously held key.
     * The caller should still zeroize its own [vaultKey] reference after calling [unlock].
     */
    fun unlock(
        vaultKey: ByteArray,
        unlockMethod: UnlockMethod = UnlockMethod.MASTER_PASSWORD,
        requireMasterPasswordReset: Boolean = false,
        requireNewPinSetup: Boolean = false,
    ) {
        require(vaultKey.size == KdfParams.VAULT_KEY_SIZE_BYTES) {
            "Vault key must be ${KdfParams.VAULT_KEY_SIZE_BYTES} bytes"
        }
        synchronized(lockObj) {
            activeVaultKey?.zeroize()
            activeVaultKey = vaultKey.copyOf()
            _unlockMethod.value = unlockMethod
            _mustResetMasterPassword.value = requireMasterPasswordReset
            _mustSetNewPin.value = requireNewPinSetup
            _isUnlocked.value = true
        }
    }

    /**
     * Clears the forced master-password reset flag once the user sets a new master password
     * and upgrades the session unlock method to [UnlockMethod.MASTER_PASSWORD].
     */
    fun markMasterPasswordResetComplete() {
        synchronized(lockObj) {
            if (activeVaultKey != null) {
                _mustResetMasterPassword.value = false
                _unlockMethod.value = UnlockMethod.MASTER_PASSWORD
            }
        }
    }

    /**
     * Clears the mandatory new-PIN flag once the user sets a new 6-digit PIN.
     */
    fun markNewPinSetupComplete() {
        synchronized(lockObj) {
            if (activeVaultKey != null) {
                _mustSetNewPin.value = false
            }
        }
    }

    /**
     * Executes [block] with a temporary copy of the active 256-bit vault key and zeroes
     * that copy immediately after [block] returns or throws.
     */
    fun <T> withVaultKey(block: (ByteArray) -> T): T {
        val keyCopy = synchronized(lockObj) {
            val current = activeVaultKey ?: throw VaultCryptoException.VaultLockedException()
            current.copyOf()
        }
        return try {
            block(keyCopy)
        } finally {
            keyCopy.zeroize()
        }
    }

    /**
     * Immediately zeroes the in-memory vault key and transitions the session to locked.
     */
    fun lock() {
        synchronized(lockObj) {
            activeVaultKey?.zeroize()
            activeVaultKey = null
            _mustResetMasterPassword.value = false
            _mustSetNewPin.value = false
            _unlockMethod.value = UnlockMethod.NONE
            _isUnlocked.value = false
        }
    }
}
