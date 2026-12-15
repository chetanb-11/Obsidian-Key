package com.example.ui.locked

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.crypto.LockoutPolicyEngine
import com.example.core.crypto.PasswordSecurityHelper
import com.example.core.security.SecureClipboardManager
import com.example.data.preferences.SecurityPrefsState
import com.example.data.repository.BiometricUnlockPrepareResult
import com.example.data.repository.BiometricUnlockResult
import com.example.data.repository.LockedGatePinResult
import com.example.data.repository.VaultRepository
import com.example.domain.model.EntryPasswordHealth
import com.example.domain.model.VaultEntry
import com.example.ui.vault.VaultListItem
import com.example.ui.vault.VaultUiMessage
import com.example.ui.vault.groupEntriesByNormalizedTitle
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.crypto.Cipher
import javax.inject.Inject

data class LockedEntriesUiState(
    val isHiddenAreaUnlocked: Boolean = false,
    val hasRecoveryPin: Boolean = true,
    val pinRecoveryErased: Boolean = false,
    val pinAttemptsRemaining: Int = LockoutPolicyEngine.MAX_PIN_ATTEMPTS,
    val pinLockoutRemainingSeconds: Long = 0L,
    val isBiometricEnabled: Boolean = false,
    val allowBiometricForLockedEntries: Boolean = false,
    val isBusy: Boolean = false,
    val pinError: String? = null,
    val masterError: String? = null,
    val pinErrorNonce: Int = 0,
    val masterErrorNonce: Int = 0,
    val biometricNotice: String? = null,
    val searchQuery: String = "",
    val allLockedCount: Int = 0,
    val favourites: List<VaultEntry> = emptyList(),
    val groupedAllItems: List<VaultListItem> = emptyList(),
    val expandedGroupKeys: Set<String> = emptySet(),
    val entriesById: Map<String, VaultEntry> = emptyMap(),
    val healthByEntryId: Map<String, EntryPasswordHealth> = emptyMap(),
) {
    val canUseBiometricForLocked: Boolean
        get() = isBiometricEnabled && allowBiometricForLockedEntries

    val useMasterPasswordFallback: Boolean
        get() = pinRecoveryErased || !hasRecoveryPin
}

sealed class LockedEntriesEvent {
    data class LaunchBiometricPrompt(val cipher: Cipher) : LockedEntriesEvent()
}

private data class GateAuxState(
    val isBusy: Boolean = false,
    val pinError: String? = null,
    val masterError: String? = null,
    val pinErrorNonce: Int = 0,
    val masterErrorNonce: Int = 0,
    val biometricNotice: String? = null,
    val nowMs: Long = System.currentTimeMillis(),
)

private data class LockedListInput(
    val isHiddenUnlocked: Boolean,
    val entries: List<VaultEntry>,
    val query: String,
    val expandedKeys: Set<String>,
)

@HiltViewModel
class LockedEntriesViewModel @Inject constructor(
    private val repository: VaultRepository,
    private val lockoutPolicyEngine: LockoutPolicyEngine,
    private val passwordSecurityHelper: PasswordSecurityHelper,
    private val clipboardManager: SecureClipboardManager,
) : ViewModel() {

    private val _isHiddenAreaUnlocked = MutableStateFlow(false)
    private val _searchQuery = MutableStateFlow("")
    private val _expandedGroupKeys = MutableStateFlow<Set<String>>(emptySet())
    private val _isBusy = MutableStateFlow(false)
    private val _pinError = MutableStateFlow<String?>(null)
    private val _masterError = MutableStateFlow<String?>(null)
    private val _pinErrorNonce = MutableStateFlow(0)
    private val _masterErrorNonce = MutableStateFlow(0)
    private val _biometricNotice = MutableStateFlow<String?>(null)
    private val _nowMs = MutableStateFlow(System.currentTimeMillis())

    private val _uiState = MutableStateFlow(LockedEntriesUiState())
    val uiState: StateFlow<LockedEntriesUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<LockedEntriesEvent>(extraBufferCapacity = 2)
    val events: SharedFlow<LockedEntriesEvent> = _events.asSharedFlow()

    private val _messages = MutableSharedFlow<VaultUiMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<VaultUiMessage> = _messages.asSharedFlow()

    init {
        // Re-lock hidden area immediately whenever the vault locks (manual, background, idle, screen-off).
        viewModelScope.launch {
            repository.isUnlocked.collect { unlocked ->
                if (!unlocked) {
                    lockHiddenArea()
                }
            }
        }

        // Live countdown ticker for the shared 30-second Recovery PIN lockout.
        viewModelScope.launch {
            while (isActive) {
                _nowMs.value = System.currentTimeMillis()
                delay(500L)
            }
        }

        val gateAuxFlow = combine(
            _isBusy,
            combine(_pinError, _pinErrorNonce) { err, nonce -> err to nonce },
            combine(_masterError, _masterErrorNonce) { err, nonce -> err to nonce },
            _biometricNotice,
            _nowMs,
        ) { busy, pinPair, masterPair, bioNotice, nowMs ->
            GateAuxState(
                isBusy = busy,
                pinError = pinPair.first,
                masterError = masterPair.first,
                pinErrorNonce = pinPair.second,
                masterErrorNonce = masterPair.second,
                biometricNotice = bioNotice,
                nowMs = nowMs,
            )
        }

        val listInputFlow = combine(
            _isHiddenAreaUnlocked,
            repository.observeDecryptedEntries(),
            _searchQuery,
            _expandedGroupKeys,
        ) { hiddenUnlocked, allEntries, query, expandedKeys ->
            LockedListInput(
                isHiddenUnlocked = hiddenUnlocked,
                entries = if (hiddenUnlocked) allEntries.filter { it.isLocked } else emptyList(),
                query = if (hiddenUnlocked) query else "",
                expandedKeys = if (hiddenUnlocked) expandedKeys else emptySet(),
            )
        }

        viewModelScope.launch {
            combine(
                repository.isUnlocked,
                repository.vaultMeta,
                repository.securityPrefs,
                gateAuxFlow,
                listInputFlow,
            ) { vaultUnlocked, meta, prefs, aux, listInput ->
                val pinLockoutRemaining = lockoutPolicyEngine.remainingLockoutSeconds(
                    lockoutUntilEpochMs = prefs.pinLockoutUntilEpochMs,
                    nowEpochMs = aux.nowMs,
                )
                val pinAttemptsRemaining = (LockoutPolicyEngine.MAX_PIN_ATTEMPTS - prefs.pinFailedAttempts)
                    .coerceIn(0, LockoutPolicyEngine.MAX_PIN_ATTEMPTS)

                val effectiveHiddenUnlocked = vaultUnlocked && listInput.isHiddenUnlocked
                val lockedEntries = if (effectiveHiddenUnlocked) listInput.entries else emptyList()

                buildUiState(
                    isHiddenAreaUnlocked = effectiveHiddenUnlocked,
                    hasRecoveryPin = meta?.hasRecoveryPin == true,
                    prefs = prefs,
                    pinAttemptsRemaining = pinAttemptsRemaining,
                    pinLockoutRemainingSeconds = pinLockoutRemaining,
                    isBiometricEnabled = meta?.hasBiometricUnlock == true,
                    aux = aux,
                    lockedEntries = lockedEntries,
                    query = listInput.query,
                    expandedKeys = listInput.expandedKeys,
                )
            }.collect { state ->
                _uiState.value = state
            }
        }
    }

    private fun buildUiState(
        isHiddenAreaUnlocked: Boolean,
        hasRecoveryPin: Boolean,
        prefs: SecurityPrefsState,
        pinAttemptsRemaining: Int,
        pinLockoutRemainingSeconds: Long,
        isBiometricEnabled: Boolean,
        aux: GateAuxState,
        lockedEntries: List<VaultEntry>,
        query: String,
        expandedKeys: Set<String>,
    ): LockedEntriesUiState {
        if (!isHiddenAreaUnlocked) {
            return LockedEntriesUiState(
                isHiddenAreaUnlocked = false,
                hasRecoveryPin = hasRecoveryPin,
                pinRecoveryErased = prefs.pinRecoveryErased,
                pinAttemptsRemaining = pinAttemptsRemaining,
                pinLockoutRemainingSeconds = pinLockoutRemainingSeconds,
                isBiometricEnabled = isBiometricEnabled,
                allowBiometricForLockedEntries = prefs.allowBiometricForLockedEntries,
                isBusy = aux.isBusy,
                pinError = aux.pinError,
                masterError = aux.masterError,
                pinErrorNonce = aux.pinErrorNonce,
                masterErrorNonce = aux.masterErrorNonce,
                biometricNotice = aux.biometricNotice,
            )
        }

        val passwordCounts = lockedEntries.groupingBy { it.password }.eachCount()
        val healthMap = lockedEntries.associate { entry ->
            entry.id to EntryPasswordHealth(
                isWeak = passwordSecurityHelper.isWeakEntryPassword(entry.password),
                isReused = entry.password.isNotEmpty() && (passwordCounts[entry.password] ?: 0) > 1,
            )
        }

        val trimmed = query.trim()
        val filtered = if (trimmed.isEmpty()) {
            lockedEntries
        } else {
            lockedEntries.filter { entry ->
                entry.title.contains(trimmed, ignoreCase = true) ||
                    entry.username.contains(trimmed, ignoreCase = true) ||
                    entry.url.contains(trimmed, ignoreCase = true)
            }
        }

        val alphabetical = filtered.sortedWith(
            compareBy<VaultEntry> { it.title.trim().lowercase() }
                .thenBy { it.username.trim().lowercase() },
        )
        val favourites = alphabetical.filter { it.favourite }
        val groupedAllItems = groupEntriesByNormalizedTitle(alphabetical)
        val effectiveExpandedKeys = if (trimmed.isNotEmpty()) {
            groupedAllItems
                .filterIsInstance<VaultListItem.Group>()
                .mapTo(mutableSetOf()) { it.normalizedKey }
        } else {
            expandedKeys
        }

        return LockedEntriesUiState(
            isHiddenAreaUnlocked = true,
            hasRecoveryPin = hasRecoveryPin,
            pinRecoveryErased = prefs.pinRecoveryErased,
            pinAttemptsRemaining = pinAttemptsRemaining,
            pinLockoutRemainingSeconds = pinLockoutRemainingSeconds,
            isBiometricEnabled = isBiometricEnabled,
            allowBiometricForLockedEntries = prefs.allowBiometricForLockedEntries,
            isBusy = aux.isBusy,
            pinError = aux.pinError,
            masterError = aux.masterError,
            pinErrorNonce = aux.pinErrorNonce,
            masterErrorNonce = aux.masterErrorNonce,
            biometricNotice = aux.biometricNotice,
            searchQuery = query,
            allLockedCount = lockedEntries.size,
            favourites = favourites,
            groupedAllItems = groupedAllItems,
            expandedGroupKeys = effectiveExpandedKeys,
            entriesById = lockedEntries.associateBy { it.id },
            healthByEntryId = healthMap,
        )
    }

    fun lockHiddenArea() {
        _isHiddenAreaUnlocked.value = false
        _searchQuery.value = ""
        _expandedGroupKeys.value = emptySet()
        _pinError.value = null
        _masterError.value = null
        _biometricNotice.value = null
        _isBusy.value = false
    }

    fun clearErrors() {
        _pinError.value = null
        _masterError.value = null
        _biometricNotice.value = null
    }

    fun submitRecoveryPin(pin: String) {
        if (_isBusy.value || pin.length != 6) return
        viewModelScope.launch {
            _isBusy.value = true
            _pinError.value = null
            _biometricNotice.value = null
            try {
                when (val result = repository.verifyRecoveryPinForLockedEntries(pin.toCharArray())) {
                    LockedGatePinResult.Success -> {
                        _isHiddenAreaUnlocked.value = true
                    }
                    is LockedGatePinResult.LockedOut -> {
                        _pinError.value = "Too many wrong attempts. Wait ${result.remainingSeconds}s before trying again."
                    }
                    is LockedGatePinResult.WrongPin -> {
                        _pinError.value = "Incorrect PIN. Wait ${result.waitDurationSeconds}s before trying again."
                        _pinErrorNonce.value += 1
                    }
                    LockedGatePinResult.RecoveryPermanentlyErased -> {
                        _pinError.value = null
                        _pinErrorNonce.value += 1
                    }
                    LockedGatePinResult.RecoveryUnavailable -> {
                        _pinError.value = null
                    }
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun submitMasterPassword(masterPassword: String) {
        if (_isBusy.value || masterPassword.isEmpty()) return
        viewModelScope.launch {
            _isBusy.value = true
            _masterError.value = null
            _biometricNotice.value = null
            try {
                val ok = repository.verifyMasterPasswordForLockedEntries(masterPassword.toCharArray())
                if (ok) {
                    _isHiddenAreaUnlocked.value = true
                } else {
                    _masterError.value = "Incorrect master password"
                    _masterErrorNonce.value += 1
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun requestBiometricUnlock() {
        if (_isBusy.value || !uiState.value.canUseBiometricForLocked) return
        viewModelScope.launch {
            _isBusy.value = true
            _biometricNotice.value = null
            try {
                when (val prepared = repository.prepareBiometricForLockedEntries()) {
                    is BiometricUnlockPrepareResult.Ready -> {
                        _events.emit(LockedEntriesEvent.LaunchBiometricPrompt(prepared.cipher))
                    }
                    BiometricUnlockPrepareResult.KeyInvalidated -> {
                        _biometricNotice.value =
                            "Biometric unlock was disabled because device biometrics changed."
                    }
                    BiometricUnlockPrepareResult.Failed -> {
                        _biometricNotice.value =
                            "Biometric unlock failed and was disabled."
                    }
                    BiometricUnlockPrepareResult.NotEnabled -> Unit
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun onBiometricAuthenticated(cipher: Cipher) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            _biometricNotice.value = null
            try {
                when (repository.completeBiometricForLockedEntries(cipher)) {
                    BiometricUnlockResult.Success -> {
                        _isHiddenAreaUnlocked.value = true
                    }
                    BiometricUnlockResult.KeyInvalidated -> {
                        _biometricNotice.value =
                            "Biometric unlock was disabled because device biometrics changed."
                    }
                    BiometricUnlockResult.Failed -> {
                        _biometricNotice.value =
                            "Biometric unlock failed and was disabled."
                    }
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun onBiometricPromptFailed() {
        _biometricNotice.value = "Biometric verification did not succeed."
    }

    fun setAllowBiometricForLocked(allowed: Boolean) {
        viewModelScope.launch {
            val effective = allowed && uiState.value.isBiometricEnabled
            repository.setAllowBiometricForLockedEntries(effective)
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun clearSearch() {
        _searchQuery.value = ""
    }

    fun toggleGroupExpanded(normalizedKey: String) {
        val current = _expandedGroupKeys.value
        _expandedGroupKeys.value = if (normalizedKey in current) {
            current - normalizedKey
        } else {
            current + normalizedKey
        }
    }

    fun copyPassword(password: String) {
        clipboardManager.copySensitivePassword(password)
        _messages.tryEmit(VaultUiMessage.PasswordCopiedClearsIn30s)
    }

    fun unlockEntry(entryId: String, onUnlocked: () -> Unit = {}) {
        viewModelScope.launch {
            repository.setEntryLocked(id = entryId, isLocked = false)
            _messages.emit(VaultUiMessage.EntryUnlocked)
            onUnlocked()
        }
    }
}
