package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

private val Context.securityDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "vault_security_preferences",
)

data class SecurityPrefsState(
    val masterFailedAttempts: Int = 0,
    val pinFailedAttempts: Int = 0,
    val pinLockoutUntilEpochMs: Long = 0L,
    val pinRecoveryErased: Boolean = false,
    val lastUnlockedAtEpochMs: Long? = null,
    val autoLockTimeoutSeconds: Int = DEFAULT_AUTO_LOCK_SECONDS,
    val allowBiometricForLockedEntries: Boolean = false,
) {
    companion object {
        const val AUTO_LOCK_30S = 30
        const val AUTO_LOCK_1M = 60
        const val AUTO_LOCK_5M = 300
        const val DEFAULT_AUTO_LOCK_SECONDS = AUTO_LOCK_1M
    }
}

interface SecurityPreferences {
    val state: Flow<SecurityPrefsState>
    suspend fun getSnapshot(): SecurityPrefsState
    suspend fun recordMasterFailure(newFailedAttempts: Int)
    suspend fun recordPinFailure(newFailedAttempts: Int, lockoutUntilEpochMs: Long)
    suspend fun markPinRecoveryErased()
    suspend fun markPinRecoveryRestored()
    suspend fun onSuccessfulUnlock(unlockedAtEpochMs: Long)
    suspend fun setAutoLockTimeoutSeconds(seconds: Int)
    suspend fun setAllowBiometricForLockedEntries(allowed: Boolean)
}

@Singleton
class DataStoreSecurityPreferences @Inject constructor(
    @ApplicationContext private val context: Context,
) : SecurityPreferences {

    // Lazy so Hilt injection on the main thread during Activity.onCreate never touches DataStore I/O.
    private val dataStore: DataStore<Preferences> by lazy { context.securityDataStore }

    override val state: Flow<SecurityPrefsState> = flow {
        emitAll(
            dataStore.data
                .catch { emit(emptyPreferences()) }
                .map { prefs ->
                    SecurityPrefsState(
                        masterFailedAttempts = prefs[KEY_MASTER_FAILED_ATTEMPTS] ?: 0,
                        pinFailedAttempts = prefs[KEY_PIN_FAILED_ATTEMPTS] ?: 0,
                        pinLockoutUntilEpochMs = prefs[KEY_PIN_LOCKOUT_UNTIL_MS] ?: 0L,
                        pinRecoveryErased = prefs[KEY_PIN_RECOVERY_ERASED] ?: false,
                        lastUnlockedAtEpochMs = prefs[KEY_LAST_UNLOCKED_AT_MS],
                        autoLockTimeoutSeconds = prefs[KEY_AUTO_LOCK_TIMEOUT_SECONDS]
                            ?: SecurityPrefsState.DEFAULT_AUTO_LOCK_SECONDS,
                        allowBiometricForLockedEntries = prefs[KEY_ALLOW_BIOMETRIC_FOR_LOCKED] ?: false,
                    )
                },
        )
    }
        .flowOn(Dispatchers.IO)
        .onStart { emit(SecurityPrefsState()) }
        .catch { emit(SecurityPrefsState()) }

    override suspend fun getSnapshot(): SecurityPrefsState = withContext(Dispatchers.IO) {
        try {
            dataStore.data
                .catch { emit(emptyPreferences()) }
                .map { prefs ->
                    SecurityPrefsState(
                        masterFailedAttempts = prefs[KEY_MASTER_FAILED_ATTEMPTS] ?: 0,
                        pinFailedAttempts = prefs[KEY_PIN_FAILED_ATTEMPTS] ?: 0,
                        pinLockoutUntilEpochMs = prefs[KEY_PIN_LOCKOUT_UNTIL_MS] ?: 0L,
                        pinRecoveryErased = prefs[KEY_PIN_RECOVERY_ERASED] ?: false,
                        lastUnlockedAtEpochMs = prefs[KEY_LAST_UNLOCKED_AT_MS],
                        autoLockTimeoutSeconds = prefs[KEY_AUTO_LOCK_TIMEOUT_SECONDS]
                            ?: SecurityPrefsState.DEFAULT_AUTO_LOCK_SECONDS,
                        allowBiometricForLockedEntries = prefs[KEY_ALLOW_BIOMETRIC_FOR_LOCKED] ?: false,
                    )
                }
                .first()
        } catch (_: Exception) {
            SecurityPrefsState()
        }
    }

    override suspend fun recordMasterFailure(newFailedAttempts: Int) {
        withContext(Dispatchers.IO) {
            dataStore.edit { prefs ->
                prefs[KEY_MASTER_FAILED_ATTEMPTS] = newFailedAttempts
            }
        }
    }

    override suspend fun recordPinFailure(newFailedAttempts: Int, lockoutUntilEpochMs: Long) {
        withContext(Dispatchers.IO) {
            dataStore.edit { prefs ->
                prefs[KEY_PIN_FAILED_ATTEMPTS] = newFailedAttempts
                prefs[KEY_PIN_LOCKOUT_UNTIL_MS] = lockoutUntilEpochMs
            }
        }
    }

    override suspend fun markPinRecoveryErased() {
        withContext(Dispatchers.IO) {
            dataStore.edit { prefs ->
                prefs[KEY_PIN_FAILED_ATTEMPTS] = 5
                prefs[KEY_PIN_LOCKOUT_UNTIL_MS] = 0L
                prefs[KEY_PIN_RECOVERY_ERASED] = true
            }
        }
    }

    override suspend fun markPinRecoveryRestored() {
        withContext(Dispatchers.IO) {
            dataStore.edit { prefs ->
                prefs[KEY_PIN_FAILED_ATTEMPTS] = 0
                prefs[KEY_PIN_LOCKOUT_UNTIL_MS] = 0L
                prefs[KEY_PIN_RECOVERY_ERASED] = false
            }
        }
    }

    override suspend fun onSuccessfulUnlock(unlockedAtEpochMs: Long) {
        withContext(Dispatchers.IO) {
            dataStore.edit { prefs ->
                prefs[KEY_MASTER_FAILED_ATTEMPTS] = 0
                prefs[KEY_PIN_FAILED_ATTEMPTS] = 0
                prefs[KEY_PIN_LOCKOUT_UNTIL_MS] = 0L
                prefs[KEY_LAST_UNLOCKED_AT_MS] = unlockedAtEpochMs
            }
        }
    }

    override suspend fun setAutoLockTimeoutSeconds(seconds: Int) {
        withContext(Dispatchers.IO) {
            dataStore.edit { prefs ->
                prefs[KEY_AUTO_LOCK_TIMEOUT_SECONDS] = seconds
            }
        }
    }

    override suspend fun setAllowBiometricForLockedEntries(allowed: Boolean) {
        withContext(Dispatchers.IO) {
            dataStore.edit { prefs ->
                prefs[KEY_ALLOW_BIOMETRIC_FOR_LOCKED] = allowed
            }
        }
    }

    private companion object {
        val KEY_MASTER_FAILED_ATTEMPTS = intPreferencesKey("master_failed_attempts")
        val KEY_PIN_FAILED_ATTEMPTS = intPreferencesKey("pin_failed_attempts")
        val KEY_PIN_LOCKOUT_UNTIL_MS = longPreferencesKey("pin_lockout_until_ms")
        val KEY_PIN_RECOVERY_ERASED = booleanPreferencesKey("pin_recovery_erased")
        val KEY_LAST_UNLOCKED_AT_MS = longPreferencesKey("last_unlocked_at_ms")
        val KEY_AUTO_LOCK_TIMEOUT_SECONDS = intPreferencesKey("auto_lock_timeout_seconds")
        val KEY_ALLOW_BIOMETRIC_FOR_LOCKED = booleanPreferencesKey("allow_biometric_for_locked_entries")
    }
}
