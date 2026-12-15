package com.example.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.crypto.PasswordSecurityHelper
import com.example.core.crypto.PasswordStrength
import com.example.core.crypto.UnlockMethod
import com.example.data.preferences.SecurityPrefsState
import com.example.data.repository.VaultRepository
import dagger.hilt.android.lifecycle.HiltViewModel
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

data class SettingsUiState(
    val autoLockTimeoutSeconds: Int = SecurityPrefsState.DEFAULT_AUTO_LOCK_SECONDS,
    val pinRecoveryErased: Boolean = false,
    val isBiometricEnabled: Boolean = false,
    val canEnableBiometric: Boolean = false,
    val isBusy: Boolean = false,
    val error: String? = null,
)

sealed class SettingsEvent {
    data object MasterPasswordUpdated : SettingsEvent()
    data object RecoveryPinUpdated : SettingsEvent()
    data class LaunchBiometricEnrollment(val cipher: Cipher) : SettingsEvent()
    data object BiometricEnabled : SettingsEvent()
    data object BiometricDisabled : SettingsEvent()
    data object BiometricEnableFailed : SettingsEvent()
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repository: VaultRepository,
    private val passwordSecurityHelper: PasswordSecurityHelper,
) : ViewModel() {

    private val _isBusy = MutableStateFlow(false)
    private val _error = MutableStateFlow<String?>(null)
    private val _events = MutableSharedFlow<SettingsEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<SettingsEvent> = _events.asSharedFlow()

    val uiState: StateFlow<SettingsUiState> = combine(
        repository.securityPrefs,
        repository.vaultMeta,
        repository.unlockMethod,
        _isBusy,
        _error,
    ) { prefs, meta, unlockMethod, busy, error ->
        SettingsUiState(
            autoLockTimeoutSeconds = prefs.autoLockTimeoutSeconds,
            pinRecoveryErased = prefs.pinRecoveryErased || (meta != null && !meta.hasRecoveryPin),
            isBiometricEnabled = meta?.hasBiometricUnlock == true,
            canEnableBiometric = unlockMethod == UnlockMethod.MASTER_PASSWORD,
            isBusy = busy,
            error = error,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState(),
    )

    fun evaluateStrength(password: String): PasswordStrength =
        passwordSecurityHelper.evaluateStrength(password)

    fun clearError() {
        _error.value = null
    }

    fun setAutoLockTimeoutSeconds(seconds: Int) {
        viewModelScope.launch {
            repository.setAutoLockTimeoutSeconds(seconds)
        }
    }

    fun requestEnableBiometric() {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val result = repository.prepareBiometricEnrollment()
                val cipher = result.getOrNull()
                if (cipher != null) {
                    _events.emit(SettingsEvent.LaunchBiometricEnrollment(cipher))
                } else {
                    _events.emit(SettingsEvent.BiometricEnableFailed)
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun completeBiometricEnrollment(authenticatedCipher: Cipher) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val result = repository.completeBiometricEnrollment(authenticatedCipher)
                if (result.isSuccess) {
                    _events.emit(SettingsEvent.BiometricEnabled)
                } else {
                    _events.emit(SettingsEvent.BiometricEnableFailed)
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun cancelBiometricEnrollment() {
        viewModelScope.launch {
            repository.cancelPendingBiometricEnrollment()
        }
    }

    fun disableBiometricUnlock() {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                repository.disableBiometricUnlock()
                _events.emit(SettingsEvent.BiometricDisabled)
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun changeMasterPassword(
        currentPassword: String,
        newPassword: String,
        onSuccess: () -> Unit,
    ) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            _error.value = null
            try {
                val result = repository.changeMasterPassword(
                    currentMasterPassword = currentPassword.toCharArray(),
                    newMasterPassword = newPassword.toCharArray(),
                )
                if (result.isSuccess) {
                    _events.emit(SettingsEvent.MasterPasswordUpdated)
                    onSuccess()
                } else {
                    _error.value = "Current master password is incorrect"
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun changeRecoveryPin(
        currentMasterPassword: String,
        newPin: String,
        onSuccess: () -> Unit,
    ) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            _error.value = null
            try {
                val result = repository.changeRecoveryPin(
                    currentMasterPassword = currentMasterPassword.toCharArray(),
                    newPin = newPin.toCharArray(),
                )
                if (result.isSuccess) {
                    _events.emit(SettingsEvent.RecoveryPinUpdated)
                    onSuccess()
                } else {
                    _error.value = "Current master password is incorrect"
                }
            } finally {
                _isBusy.value = false
            }
        }
    }
}
