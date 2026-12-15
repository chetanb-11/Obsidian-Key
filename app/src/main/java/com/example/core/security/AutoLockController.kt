package com.example.core.security

import android.os.SystemClock
import com.example.core.crypto.VaultSessionManager
import com.example.data.preferences.SecurityPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Enforces automatic vault locking:
 * 1. Immediately locks and zeroes the vault key when the app goes to background.
 * 2. Locks automatically after the configured idle timeout (30 s / 1 min / 5 min).
 */
@Singleton
class AutoLockController @Inject constructor(
    private val sessionManager: VaultSessionManager,
    private val securityPreferences: SecurityPreferences,
    private val appScope: CoroutineScope,
) {
    @Volatile
    private var lastInteractionElapsedMs: Long = SystemClock.elapsedRealtime()

    private var idleMonitorJob: Job? = null

    fun startMonitoring() {
        if (idleMonitorJob?.isActive == true) return
        // Run strictly on Dispatchers.IO so DataStore is never touched on the main thread during onCreate.
        idleMonitorJob = appScope.launch(Dispatchers.IO) {
            combine(
                sessionManager.isUnlocked,
                securityPreferences.state,
            ) { unlocked, prefs ->
                unlocked to prefs.autoLockTimeoutSeconds
            }.collectLatest { (unlocked, timeoutSeconds) ->
                if (!unlocked) return@collectLatest
                recordUserInteraction()
                val timeoutMs = timeoutSeconds.coerceAtLeast(10) * 1000L
                while (sessionManager.isUnlocked.value) {
                    val idleMs = SystemClock.elapsedRealtime() - lastInteractionElapsedMs
                    val remainingMs = timeoutMs - idleMs
                    if (remainingMs <= 0L) {
                        sessionManager.lock()
                        break
                    }
                    delay(remainingMs.coerceAtMost(1_000L))
                }
            }
        }
    }

    fun recordUserInteraction() {
        lastInteractionElapsedMs = SystemClock.elapsedRealtime()
    }

    fun onAppBackgrounded() {
        sessionManager.lock()
    }
}
