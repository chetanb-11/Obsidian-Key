package com.example.core.crypto

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure deterministic policy engine enforcing Obsidian Key's authentication attempt rules:
 *
 * 1. Everyday PIN:
 *    - Maximum 5 attempts total.
 *    - Wait 30 seconds after EVERY wrong PIN (attempts 1, 2, 3, and 4).
 *    - On the 5th wrong PIN, permanently erase the Android Keystore PIN key and
 *      the PIN-wrapped vault key so the user unlocks with the master password and sets a new PIN.
 * 2. Master password (backup):
 *    - Never redirects back to the PIN screen after failed attempts.
 * 3. Successful unlock (PIN or master password):
 *    - Resets both attempt counters and clears any active cooldown.
 */
@Singleton
class LockoutPolicyEngine @Inject constructor() {

    data class MasterFailureOutcome(
        val newFailedAttempts: Int,
        val shouldRedirectToRecoveryPin: Boolean,
    )

    data class PinFailureOutcome(
        val newFailedAttempts: Int,
        val remainingAttempts: Int,
        val lockoutUntilEpochMs: Long,
        val waitDurationSeconds: Long,
        val shouldEraseRecoveryKey: Boolean,
    )

    fun recordMasterFailure(
        currentFailedAttempts: Int,
        isRecoveryPinAvailable: Boolean,
    ): MasterFailureOutcome {
        val nextAttempts = currentFailedAttempts + 1
        return MasterFailureOutcome(
            newFailedAttempts = nextAttempts,
            shouldRedirectToRecoveryPin = false,
        )
    }

    fun recordPinFailure(
        currentFailedAttempts: Int,
        nowEpochMs: Long,
    ): PinFailureOutcome {
        val nextAttempts = (currentFailedAttempts + 1).coerceAtMost(MAX_PIN_ATTEMPTS)
        if (nextAttempts >= MAX_PIN_ATTEMPTS) {
            return PinFailureOutcome(
                newFailedAttempts = MAX_PIN_ATTEMPTS,
                remainingAttempts = 0,
                lockoutUntilEpochMs = 0L,
                waitDurationSeconds = 0L,
                shouldEraseRecoveryKey = true,
            )
        }
        // Revised rule: wait 30 seconds after EVERY wrong PIN (attempts 1 through 4).
        return PinFailureOutcome(
            newFailedAttempts = nextAttempts,
            remainingAttempts = MAX_PIN_ATTEMPTS - nextAttempts,
            lockoutUntilEpochMs = nowEpochMs + PIN_COOLDOWN_MS,
            waitDurationSeconds = PIN_COOLDOWN_SECONDS,
            shouldEraseRecoveryKey = false,
        )
    }

    fun remainingPinAttempts(failedAttempts: Int): Int {
        return (MAX_PIN_ATTEMPTS - failedAttempts).coerceIn(0, MAX_PIN_ATTEMPTS)
    }

    fun remainingLockoutSeconds(lockoutUntilEpochMs: Long, nowEpochMs: Long): Long {
        val diffMs = lockoutUntilEpochMs - nowEpochMs
        if (diffMs <= 0L) return 0L
        return (diffMs + 999L) / 1000L
    }

    fun isPinLockedOut(lockoutUntilEpochMs: Long, nowEpochMs: Long): Boolean {
        return remainingLockoutSeconds(lockoutUntilEpochMs, nowEpochMs) > 0L
    }

    companion object {
        const val MAX_MASTER_ATTEMPTS_BEFORE_PIN = 3
        const val MAX_PIN_ATTEMPTS = 5
        const val PIN_COOLDOWN_SECONDS = 30L
        const val PIN_COOLDOWN_MS = PIN_COOLDOWN_SECONDS * 1000L
    }
}
