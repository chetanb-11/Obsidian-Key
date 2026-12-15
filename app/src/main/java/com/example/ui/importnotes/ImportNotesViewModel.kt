package com.example.ui.importnotes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.importnotes.NoteAccountParser
import com.example.core.importnotes.SharedNotePayload
import com.example.core.importnotes.VolatileShareBuffer
import com.example.data.repository.VaultRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

enum class ImportStage {
    PASTE,
    PREVIEW,
}

data class ImportDraftEntry(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val username: String,
    val alternateIdentifier: String = "",
    val alternateIsEmail: Boolean = true,
    val password: String,
    val url: String,
    val notes: String,
    val selected: Boolean,
    val isDuplicate: Boolean,
    val passwordVisible: Boolean = false,
    val detailsExpanded: Boolean = false,
    val userToggledSelection: Boolean = false,
)

data class ImportNotesUiState(
    val stage: ImportStage = ImportStage.PASTE,
    val cameFromShare: Boolean = false,
    val noteTitleInput: String = "",
    val rawTextInput: String = "",
    val drafts: List<ImportDraftEntry> = emptyList(),
    val isSaving: Boolean = false,
    val errorMessage: String? = null,
) {
    val selectedCount: Int get() = drafts.count { it.selected }
    val duplicateCount: Int get() = drafts.count { it.isDuplicate }
    val allSelected: Boolean get() = drafts.isNotEmpty() && drafts.all { it.selected }
}

sealed class ImportNotesEvent {
    data class Saved(val count: Int) : ImportNotesEvent()
}

/**
 * Manages the in-memory "Import from notes" workflow.
 *
 * Security invariants:
 * - Only operates while [VaultRepository.isUnlocked] is true.
 * - Never logs or persists raw note text or parsed drafts.
 * - Automatically wipes all raw text and parsed drafts on save, cancel, ViewModel clear, or vault lock.
 */
@HiltViewModel
class ImportNotesViewModel @Inject constructor(
    private val repository: VaultRepository,
    private val parser: NoteAccountParser,
    private val volatileShareBuffer: VolatileShareBuffer,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ImportNotesUiState())
    val uiState: StateFlow<ImportNotesUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<ImportNotesEvent>(extraBufferCapacity = 2)
    val events: SharedFlow<ImportNotesEvent> = _events.asSharedFlow()

    private var existingDuplicateKeys: Set<Pair<String, String>> = emptySet()

    init {
        viewModelScope.launch {
            repository.isUnlocked.collect { unlocked ->
                if (!unlocked) {
                    wipeAllInMemoryState()
                }
            }
        }

        viewModelScope.launch {
            repository.observeDecryptedEntries().collect { entries ->
                val keys = entries
                    .filter { it.title.isNotBlank() || it.username.isNotBlank() }
                    .map { NoteAccountParser.duplicateKey(it.title, it.username) }
                    .toSet()
                existingDuplicateKeys = keys
                refreshDuplicateFlags()
            }
        }

        viewModelScope.launch {
            volatileShareBuffer.pendingNote.collect { pending ->
                if (pending != null && repository.isUnlocked.value) {
                    val consumed = volatileShareBuffer.consume()
                    if (consumed != null) {
                        loadSharedPayload(consumed)
                    }
                }
            }
        }
    }

    fun updateNoteTitleInput(value: String) {
        _uiState.update { it.copy(noteTitleInput = value, errorMessage = null) }
    }

    fun updateRawTextInput(value: String) {
        _uiState.update { it.copy(rawTextInput = value, errorMessage = null) }
    }

    fun clearPasteInputs() {
        _uiState.update {
            it.copy(
                noteTitleInput = "",
                rawTextInput = "",
                drafts = emptyList(),
                errorMessage = null,
            )
        }
    }

    fun parseCurrentInput() {
        if (!repository.isUnlocked.value) return
        val current = _uiState.value
        val subject = current.noteTitleInput.trim().takeIf { it.isNotEmpty() }
        val parsed = parser.parse(rawText = current.rawTextInput, subject = subject)
        val drafts = parsed.map { candidate ->
            val duplicate = isDuplicateCandidate(candidate.title, candidate.username)
            ImportDraftEntry(
                title = candidate.title,
                username = candidate.username,
                alternateIdentifier = candidate.secondaryEmail,
                alternateIsEmail = true,
                password = candidate.password,
                url = candidate.url,
                notes = candidate.notes,
                selected = !duplicate,
                isDuplicate = duplicate,
            )
        }
        _uiState.update {
            it.copy(
                stage = ImportStage.PREVIEW,
                drafts = drafts,
                errorMessage = null,
            )
        }
    }

    fun loadSharedPayload(payload: SharedNotePayload) {
        if (!repository.isUnlocked.value) return
        val parsed = parser.parse(rawText = payload.body, subject = payload.subject)
        val drafts = parsed.map { candidate ->
            val duplicate = isDuplicateCandidate(candidate.title, candidate.username)
            ImportDraftEntry(
                title = candidate.title,
                username = candidate.username,
                alternateIdentifier = candidate.secondaryEmail,
                alternateIsEmail = true,
                password = candidate.password,
                url = candidate.url,
                notes = candidate.notes,
                selected = !duplicate,
                isDuplicate = duplicate,
            )
        }
        _uiState.value = ImportNotesUiState(
            stage = ImportStage.PREVIEW,
            cameFromShare = true,
            noteTitleInput = payload.subject.orEmpty(),
            rawTextInput = payload.body,
            drafts = drafts,
            isSaving = false,
            errorMessage = null,
        )
    }

    fun returnToPasteMode() {
        _uiState.update { it.copy(stage = ImportStage.PASTE, errorMessage = null) }
    }

    fun updateDraftTitle(draftId: String, newTitle: String) {
        updateDraft(draftId) { draft ->
            val duplicate = isDuplicateCandidate(newTitle, draft.username)
            draft.copy(title = newTitle, isDuplicate = duplicate)
        }
    }

    fun updateDraftUsername(draftId: String, newUsername: String) {
        updateDraft(draftId) { draft ->
            val duplicate = isDuplicateCandidate(draft.title, newUsername)
            draft.copy(username = newUsername, isDuplicate = duplicate)
        }
    }

    fun swapDraftIdentifiers(draftId: String) {
        updateDraft(draftId) { draft ->
            val alt = draft.alternateIdentifier.trim()
            if (alt.isEmpty()) return@updateDraft draft

            val previousPrimary = draft.username.trim()
            val oldPrefix = if (draft.alternateIsEmail) "Email" else "Username"
            val newPrefix = if (draft.alternateIsEmail) "Username" else "Email"
            val updatedNotes = replaceIdentifierNoteLine(
                notes = draft.notes,
                oldPrefix = oldPrefix,
                oldValue = alt,
                newPrefix = newPrefix,
                newValue = previousPrimary,
            )
            val duplicate = isDuplicateCandidate(draft.title, alt)
            draft.copy(
                username = alt,
                alternateIdentifier = previousPrimary,
                alternateIsEmail = !draft.alternateIsEmail,
                notes = updatedNotes,
                isDuplicate = duplicate,
            )
        }
    }

    fun updateDraftPassword(draftId: String, newPassword: String) {
        updateDraft(draftId) { it.copy(password = newPassword) }
    }

    fun updateDraftUrl(draftId: String, newUrl: String) {
        updateDraft(draftId) { it.copy(url = newUrl) }
    }

    fun updateDraftNotes(draftId: String, newNotes: String) {
        updateDraft(draftId) { it.copy(notes = newNotes) }
    }

    fun toggleDraftSelected(draftId: String) {
        updateDraft(draftId) {
            it.copy(selected = !it.selected, userToggledSelection = true)
        }
    }

    fun toggleDraftPasswordVisible(draftId: String) {
        updateDraft(draftId) { it.copy(passwordVisible = !it.passwordVisible) }
    }

    fun toggleDraftDetailsExpanded(draftId: String) {
        updateDraft(draftId) { it.copy(detailsExpanded = !it.detailsExpanded) }
    }

    fun toggleSelectAll() {
        _uiState.update { state ->
            val targetSelected = !state.allSelected
            state.copy(
                drafts = state.drafts.map {
                    it.copy(selected = targetSelected, userToggledSelection = true)
                },
            )
        }
    }

    fun saveSelectedEntries() {
        if (!repository.isUnlocked.value) {
            wipeAllInMemoryState()
            return
        }
        val state = _uiState.value
        if (state.isSaving) return
        val toSave = state.drafts.filter { it.selected }
        if (toSave.isEmpty()) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true, errorMessage = null) }
            try {
                var savedCount = 0
                for (draft in toSave) {
                    val resolvedTitle = draft.title.trim()
                        .ifEmpty { draft.username.trim().ifEmpty { "Untitled" } }
                    repository.saveEntry(
                        existingId = null,
                        title = resolvedTitle,
                        username = draft.username.trim(),
                        password = draft.password,
                        url = draft.url.trim(),
                        notes = draft.notes.trim(),
                        favourite = false,
                    )
                    savedCount++
                }
                wipeAllInMemoryState()
                _events.emit(ImportNotesEvent.Saved(savedCount))
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        errorMessage = "Could not save entries. Please try again.",
                    )
                }
            }
        }
    }

    fun clearAndDiscard() {
        wipeAllInMemoryState()
    }

    override fun onCleared() {
        wipeAllInMemoryState()
        super.onCleared()
    }

    private fun wipeAllInMemoryState() {
        existingDuplicateKeys = emptySet()
        volatileShareBuffer.clear()
        _uiState.value = ImportNotesUiState()
    }

    private fun updateDraft(draftId: String, transform: (ImportDraftEntry) -> ImportDraftEntry) {
        _uiState.update { state ->
            state.copy(
                drafts = state.drafts.map { draft ->
                    if (draft.id == draftId) transform(draft) else draft
                },
                errorMessage = null,
            )
        }
    }

    private fun refreshDuplicateFlags() {
        _uiState.update { state ->
            if (state.drafts.isEmpty()) return@update state
            state.copy(
                drafts = state.drafts.map { draft ->
                    val duplicate = isDuplicateCandidate(draft.title, draft.username)
                    val selected = if (!draft.userToggledSelection && duplicate && !draft.isDuplicate) {
                        false
                    } else {
                        draft.selected
                    }
                    draft.copy(isDuplicate = duplicate, selected = selected)
                },
            )
        }
    }

    private fun isDuplicateCandidate(title: String, username: String): Boolean {
        if (title.isBlank() && username.isBlank()) return false
        return NoteAccountParser.duplicateKey(title, username) in existingDuplicateKeys
    }

    private fun replaceIdentifierNoteLine(
        notes: String,
        oldPrefix: String,
        oldValue: String,
        newPrefix: String,
        newValue: String,
    ): String {
        val targetLine = "$oldPrefix: $oldValue"
        val replacementLine = "$newPrefix: $newValue"
        val lines = if (notes.isEmpty()) emptyList() else notes.split("\n")
        val matchIdx = lines.indexOfFirst { it.trim().equals(targetLine, ignoreCase = true) }
        val updated = when {
            matchIdx >= 0 && newValue.isNotBlank() ->
                lines.toMutableList().apply { this[matchIdx] = replacementLine }
            matchIdx >= 0 ->
                lines.toMutableList().apply { removeAt(matchIdx) }
            newValue.isNotBlank() ->
                listOf(replacementLine) + lines
            else -> lines
        }
        return updated.filter { it.isNotBlank() }.joinToString("\n")
    }
}
