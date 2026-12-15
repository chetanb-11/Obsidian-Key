package com.example.ui.vault

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.crypto.PasswordSecurityHelper
import com.example.core.security.SecureClipboardManager
import com.example.data.repository.VaultRepository
import com.example.domain.model.EntryPasswordHealth
import com.example.domain.model.VaultEntry
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject

data class VaultListUiState(
    val searchQuery: String = "",
    val allEntriesCount: Int = 0,
    val favourites: List<VaultEntry> = emptyList(),
    val allItemsAlphabetical: List<VaultEntry> = emptyList(),
    val groupedAllItems: List<VaultListItem> = emptyList(),
    val expandedGroupKeys: Set<String> = emptySet(),
    val entriesById: Map<String, VaultEntry> = emptyMap(),
    val healthByEntryId: Map<String, EntryPasswordHealth> = emptyMap(),
)

sealed class VaultUiMessage {
    data object PasswordCopiedClearsIn30s : VaultUiMessage()
    data object UsernameCopied : VaultUiMessage()
    data object UrlCopied : VaultUiMessage()
    data object EntrySaved : VaultUiMessage()
    data object EntryDeleted : VaultUiMessage()
    data object EntryLocked : VaultUiMessage()
    data object EntryUnlocked : VaultUiMessage()
}

@HiltViewModel
class VaultViewModel @Inject constructor(
    private val repository: VaultRepository,
    private val passwordSecurityHelper: PasswordSecurityHelper,
    private val clipboardManager: SecureClipboardManager,
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    private val _expandedGroupKeys = MutableStateFlow<Set<String>>(emptySet())
    private val _uiState = MutableStateFlow(VaultListUiState())
    val uiState: StateFlow<VaultListUiState> = _uiState.asStateFlow()

    private val _messages = MutableSharedFlow<VaultUiMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<VaultUiMessage> = _messages.asSharedFlow()

    init {
        // Security invariant: eagerly observe lock state so manual, background, screen-off, or idle lock
        // IMMEDIATELY purges all decrypted entries, search text, and expanded group keys from ViewModel.
        viewModelScope.launch {
            repository.isUnlocked.collect { unlocked ->
                if (!unlocked) {
                    clearDecryptedUiState()
                }
            }
        }

        viewModelScope.launch {
            combine(
                repository.isUnlocked,
                repository.observeDecryptedEntries(),
                _searchQuery,
                _expandedGroupKeys,
            ) { unlocked, entries, query, expandedKeys ->
                if (!unlocked) {
                    VaultListUiState()
                } else {
                    buildUiState(
                        entries = entries.filter { !it.isLocked },
                        query = query,
                        expandedKeys = expandedKeys,
                    )
                }
            }.collect { state ->
                _uiState.value = state
            }
        }
    }

    private fun buildUiState(
        entries: List<VaultEntry>,
        query: String,
        expandedKeys: Set<String>,
    ): VaultListUiState {
        // Compute password reuse counts purely in memory over visible (unlocked) entries only.
        val passwordCounts = entries.groupingBy { it.password }.eachCount()
        val healthMap = entries.associate { entry ->
            entry.id to EntryPasswordHealth(
                isWeak = passwordSecurityHelper.isWeakEntryPassword(entry.password),
                isReused = entry.password.isNotEmpty() && (passwordCounts[entry.password] ?: 0) > 1,
            )
        }

        val trimmed = query.trim()
        val filtered = if (trimmed.isEmpty()) {
            entries
        } else {
            entries.filter { entry ->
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

        return VaultListUiState(
            searchQuery = query,
            allEntriesCount = entries.size,
            favourites = favourites,
            allItemsAlphabetical = alphabetical,
            groupedAllItems = groupedAllItems,
            expandedGroupKeys = effectiveExpandedKeys,
            entriesById = entries.associateBy { it.id },
            healthByEntryId = healthMap,
        )
    }

    private fun clearDecryptedUiState() {
        _searchQuery.value = ""
        _expandedGroupKeys.value = emptySet()
        _uiState.value = VaultListUiState()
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

    fun generateStrongPassword(): String = passwordSecurityHelper.generatePassword()

    fun readClipboardUrl(): String? = clipboardManager.readClipboardUrlIfPresent()

    fun evaluateDraftPasswordHealth(password: String, editingEntryId: String?): EntryPasswordHealth {
        if (password.isEmpty()) return EntryPasswordHealth()
        val isWeak = passwordSecurityHelper.isWeakEntryPassword(password)
        val isReused = uiState.value.entriesById.values.any { other ->
            other.id != editingEntryId && other.password == password
        }
        return EntryPasswordHealth(isWeak = isWeak, isReused = isReused)
    }

    fun copyPassword(password: String) {
        clipboardManager.copySensitivePassword(password)
        _messages.tryEmit(VaultUiMessage.PasswordCopiedClearsIn30s)
    }

    fun copyUsername(username: String) {
        clipboardManager.copyNonSensitive("Username", username)
        _messages.tryEmit(VaultUiMessage.UsernameCopied)
    }

    fun copyUrl(url: String) {
        clipboardManager.copyNonSensitive("URL", url)
        _messages.tryEmit(VaultUiMessage.UrlCopied)
    }

    fun saveEntry(
        existingId: String?,
        title: String,
        username: String,
        password: String,
        url: String,
        notes: String,
        favourite: Boolean,
        onSaved: () -> Unit,
    ) {
        viewModelScope.launch {
            repository.saveEntry(
                existingId = existingId,
                title = title,
                username = username,
                password = password,
                url = url,
                notes = notes,
                favourite = favourite,
            )
            _messages.emit(VaultUiMessage.EntrySaved)
            onSaved()
        }
    }

    fun toggleFavourite(entry: VaultEntry) {
        viewModelScope.launch {
            repository.toggleFavourite(entry.id, !entry.favourite)
        }
    }

    fun lockEntry(entryId: String) {
        viewModelScope.launch {
            repository.setEntryLocked(id = entryId, isLocked = true)
            _messages.emit(VaultUiMessage.EntryLocked)
        }
    }

    fun deleteEntry(entryId: String, onDeleted: () -> Unit) {
        viewModelScope.launch {
            repository.deleteEntry(entryId)
            _messages.emit(VaultUiMessage.EntryDeleted)
            onDeleted()
        }
    }

    fun lockVault() {
        clearDecryptedUiState()
        repository.lockVault()
    }
}
