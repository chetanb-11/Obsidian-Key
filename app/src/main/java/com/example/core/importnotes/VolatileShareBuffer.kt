package com.example.core.importnotes

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Volatile in-memory payload received from an Android ACTION_SEND (text/plain) share.
 * Never logged, never written to disk/DataStore/Room, and never routed through the clipboard.
 */
data class SharedNotePayload(
    val subject: String?,
    val body: String,
)

@Singleton
class VolatileShareBuffer @Inject constructor() {
    private val _pendingNote = MutableStateFlow<SharedNotePayload?>(null)
    val pendingNote: StateFlow<SharedNotePayload?> = _pendingNote.asStateFlow()

    fun stage(subject: String?, body: String) {
        if (body.isBlank() && subject.isNullOrBlank()) return
        _pendingNote.value = SharedNotePayload(
            subject = subject?.trim()?.takeIf { it.isNotEmpty() },
            body = body,
        )
    }

    fun consume(): SharedNotePayload? {
        val current = _pendingNote.value
        _pendingNote.value = null
        return current
    }

    fun clear() {
        _pendingNote.value = null
    }
}
