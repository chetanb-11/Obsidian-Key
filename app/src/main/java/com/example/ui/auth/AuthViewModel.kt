package com.example.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.crypto.LockoutPolicyEngine
import com.example.core.crypto.PasswordSecurityHelper
import com.example.core.crypto.PasswordStrength
import com.example.data.preferences.SecurityPrefsState
import com.example.data.repository.BiometricUnlockPrepareResult
import com.example.data.repository.BiometricUnlockResult
import com.example.data.repository.MasterUnlockResult
import com.example.data.repository.PinUnlockResult
import com.example.data.repository.VaultRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.crypto.Cipher
import javax.inject.Inject

enum class BiometricNotice {
    KEY_INVALIDATED,
    FAILED,
}

data class AuthUiState(
    val isMetaLoaded: Boolean = false,
    val isVaultInitialized: Boolean = false,
    val isUnlocked: Boolean = false,
    val mustResetMasterPassword: Boolean = false,
    val mustSetNewPin: Boolean = false,
    val hasRecoveryPin: Boolean = true,
    val isBiometricUnlockEnabled: Boolean = false,
    val pinRecoveryErased: Boolean = false,
    val masterFailedAttempts: Int = 0,
    val pinAttemptsRemaining: Int = LockoutPolicyEngine.MAX_PIN_ATTEMPTS,
    val pinLockoutRemainingSeconds: Long = 0L,
    val lastUnlockedAtEpochMs: Long? = null,
    val isBusy: Boolean = false,
    val masterError: String? = null,
    val pinError: String? = null,
    val masterErrorNonce: Int = 0,
    val pinErrorNonce: Int = 0,
    val biometricNotice: BiometricNotice? = null,
    val startupError: String? = null,
)

sealed class AuthEvent {
    data class LaunchBiometricUnlock(val cipher: Cipher) : AuthEvent()
}

@HiltViewModel
class AuthViewModel @Inject constructor(
    private val repository: VaultRepository,
    private val lockoutPolicyEngine: LockoutPolicyEngine,
    private val passwordSecurityHelper: PasswordSecurityHelper,
) : ViewModel() {

    private val _isBusy = MutableStateFlow(false)
    private val _masterError = MutableStateFlow<String?>(null)
    private val _pinError = MutableStateFlow<String?>(null)
    private val _masterErrorNonce = MutableStateFlow(0)
    private val _pinErrorNonce = MutableStateFlow(0)
    private val _biometricNotice = MutableStateFlow<BiometricNotice?>(null)
    private val _nowEpochMs = MutableStateFlow(System.currentTimeMillis())

    private val _events = MutableSharedFlow<AuthEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<AuthEvent> = _events.asSharedFlow()

    val uiState: StateFlow<AuthUiState> = combine(
        repository.vaultMeta,
        repository.securityPrefs,
        combine(
            repository.isUnlocked,
            repository.mustResetMasterPassword,
            repository.mustSetNewPin,
        ) { unlocked, mustReset, mustSetPin -> Triple(unlocked, mustReset, mustSetPin) },
        combine(
            _isBusy,
            combine(_masterError, _masterErrorNonce) { err, nonce -> err to nonce },
            combine(_pinError, _pinErrorNonce) { err, nonce -> err to nonce },
            _biometricNotice,
            combine(_nowEpochMs, repository.startupError) { now, err -> now to err },
        ) { busy, mPair, pPair, bioNotice, nowAndErr ->
            LocalAuthOverlay(
                isBusy = busy,
                masterError = mPair.first,
                pinError = pPair.first,
                masterErrorNonce = mPair.second,
                pinErrorNonce = pPair.second,
                biometricNotice = bioNotice,
                nowEpochMs = nowAndErr.first,
                startupError = nowAndErr.second,
            )
        },
    ) { meta, prefs, sessionFlags, local ->
        val (unlocked, mustReset, mustSetPin) = sessionFlags
        val pinErased = prefs.pinRecoveryErased || (meta != null && !meta.hasRecoveryPin)
        val remainingLockout = lockoutPolicyEngine.remainingLockoutSeconds(
            lockoutUntilEpochMs = prefs.pinLockoutUntilEpochMs,
            nowEpochMs = local.nowEpochMs,
        )
        AuthUiState(
            isMetaLoaded = true,
            isVaultInitialized = meta != null,
            isUnlocked = unlocked,
            mustResetMasterPassword = mustReset,
            mustSetNewPin = mustSetPin,
            hasRecoveryPin = meta?.hasRecoveryPin == true && !prefs.pinRecoveryErased,
            isBiometricUnlockEnabled = meta?.hasBiometricUnlock == true,
            pinRecoveryErased = pinErased,
            masterFailedAttempts = prefs.masterFailedAttempts,
            pinAttemptsRemaining = if (pinErased) {
                0
            } else {
                lockoutPolicyEngine.remainingPinAttempts(prefs.pinFailedAttempts)
            },
            pinLockoutRemainingSeconds = remainingLockout,
            lastUnlockedAtEpochMs = prefs.lastUnlockedAtEpochMs,
            isBusy = local.isBusy,
            masterError = local.masterError,
            pinError = local.pinError,
            masterErrorNonce = local.masterErrorNonce,
            pinErrorNonce = local.pinErrorNonce,
            biometricNotice = local.biometricNotice,
            startupError = local.startupError,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AuthUiState(),
    )

    init {
        viewModelScope.launch {
            repository.securityPrefs.collect { prefs ->
                startCountdownTickerIfNeeded(prefs)
            }
        }
    }

    private var tickerActive = false

    private fun startCountdownTickerIfNeeded(prefs: SecurityPrefsState) {
        val now = System.currentTimeMillis()
        _nowEpochMs.value = now
        if (!lockoutPolicyEngine.isPinLockedOut(prefs.pinLockoutUntilEpochMs, now) || tickerActive) {
            return
        }
        tickerActive = true
        viewModelScope.launch {
            try {
                while (true) {
                    val current = System.currentTimeMillis()
                    _nowEpochMs.value = current
                    if (!lockoutPolicyEngine.isPinLockedOut(prefs.pinLockoutUntilEpochMs, current)) {
                        break
                    }
                    delay(500L)
                }
            } finally {
                tickerActive = false
            }
        }
    }

    fun evaluateStrength(password: String): PasswordStrength =
        passwordSecurityHelper.evaluateStrength(password)

    fun clearMasterError() {
        _masterError.value = null
    }

    fun clearPinError() {
        _pinError.value = null
    }

    fun completeFirstTimeSetup(masterPassword: String, recoveryPin: String) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            _masterError.value = null
            _pinError.value = null
            try {
                repository.initializeVault(
                    masterPassword = masterPassword.toCharArray(),
                    recoveryPin = recoveryPin.toCharArray(),
                )
            } catch (_: Exception) {
                _pinError.value = "Could not initialize Obsidian Key security. Please try again."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun submitMasterPassword(password: String) {
        if (_isBusy.value || password.isEmpty()) return
        viewModelScope.launch {
            _isBusy.value = true
            _masterError.value = null
            try {
                when (repository.unlockWithMasterPassword(password.toCharArray())) {
                    is MasterUnlockResult.Success -> {
                        _masterError.value = null
                        _biometricNotice.value = null
                    }
                    is MasterUnlockResult.WrongPassword -> {
                        _masterError.value = "Incorrect master password"
                        _masterErrorNonce.value += 1
                    }
                    is MasterUnlockResult.VaultNotInitialized -> {
                        _masterError.value = "Obsidian Key is not set up yet"
                    }
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun requestBiometricUnlock() {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            _masterError.value = null
            _biometricNotice.value = null
            try {
                when (val prepared = repository.prepareBiometricUnlock()) {
                    is BiometricUnlockPrepareResult.Ready -> {
                        _events.emit(AuthEvent.LaunchBiometricUnlock(prepared.cipher))
                    }
                    BiometricUnlockPrepareResult.KeyInvalidated -> {
                        _biometricNotice.value = BiometricNotice.KEY_INVALIDATED
                    }
                    BiometricUnlockPrepareResult.Failed -> {
                        _biometricNotice.value = BiometricNotice.FAILED
                    }
                    BiometricUnlockPrepareResult.NotEnabled -> Unit
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun onBiometricAuthenticated(authenticatedCipher: Cipher) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                when (repository.completeBiometricUnlock(authenticatedCipher)) {
                    BiometricUnlockResult.Success -> {
                        _masterError.value = null
                        _biometricNotice.value = null
                    }
                    BiometricUnlockResult.KeyInvalidated -> {
                        _biometricNotice.value = BiometricNotice.KEY_INVALIDATED
                    }
                    BiometricUnlockResult.Failed -> {
                        _biometricNotice.value = BiometricNotice.FAILED
                    }
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun onBiometricPromptFailed() {
        viewModelScope.launch {
            repository.disableBiometricUnlock()
            _biometricNotice.value = BiometricNotice.FAILED
        }
    }

    fun submitRecoveryPin(pin: String) {
        if (_isBusy.value || pin.length != PasswordSecurityHelper.RECOVERY_PIN_LENGTH) return
        viewModelScope.launch {
            _isBusy.value = true
            _pinError.value = null
            try {
                val now = System.currentTimeMillis()
                _nowEpochMs.value = now
                when (val result = repository.unlockWithRecoveryPin(pin.toCharArray(), now)) {
                    is PinUnlockResult.Success -> {
                        _pinError.value = null
                        _biometricNotice.value = null
                    }
                    is PinUnlockResult.LockedOut -> {
                        _pinError.value = "Wait ${result.remainingSeconds}s before trying again."
                    }
                    is PinUnlockResult.WrongPin -> {
                        _nowEpochMs.value = System.currentTimeMillis()
                        _pinError.value = "Incorrect PIN. Wait ${result.waitDurationSeconds}s before trying again."
                        _pinErrorNonce.value += 1
                    }
                    is PinUnlockResult.RecoveryPermanentlyErased -> {
                        _pinError.value = null
                        _pinErrorNonce.value += 1
                    }
                    is PinUnlockResult.RecoveryUnavailable -> {
                        _pinError.value = "PIN is unavailable."
                    }
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun completeForcedPinSetup(newPin: String) {
        if (_isBusy.value || newPin.length != PasswordSecurityHelper.RECOVERY_PIN_LENGTH) return
        viewModelScope.launch {
            _isBusy.value = true
            _pinError.value = null
            try {
                val result = repository.setPinWhileUnlocked(newPin.toCharArray())
                if (result.isFailure) {
                    _pinError.value = "Failed to save PIN. Please try again."
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun cancelForcedPinSetup() {
        repository.lockVault()
    }

    fun completeForcedMasterReset(newMasterPassword: String) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            _masterError.value = null
            try {
                repository.completeForcedMasterPasswordReset(newMasterPassword.toCharArray())
            } catch (_: Exception) {
                _masterError.value = "Failed to update master password. Please try again."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun cancelForcedMasterReset() {
        repository.lockVault()
    }

    private data class LocalAuthOverlay(
        val isBusy: Boolean,
        val masterError: String?,
        val pinError: String?,
        val masterErrorNonce: Int,
        val pinErrorNonce: Int,
        val biometricNotice: BiometricNotice?,
        val nowEpochMs: Long,
        val startupError: String?,
    )
}
