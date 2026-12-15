package com.example.domain.model

/**
 * Decrypted in-memory representation of a vault credential.
 * Exists only while [com.example.core.crypto.VaultSessionManager] is unlocked.
 */
data class VaultEntry(
    val id: String,
    val title: String,
    val username: String,
    val password: String,
    val url: String,
    val notes: String,
    val favourite: Boolean,
    val isLocked: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

/**
 * Health indicators displayed exclusively on Entry Detail and Add/Edit screens.
 */
data class EntryPasswordHealth(
    val isWeak: Boolean = false,
    val isReused: Boolean = false,
) {
    val hasWarning: Boolean get() = isWeak || isReused
}
