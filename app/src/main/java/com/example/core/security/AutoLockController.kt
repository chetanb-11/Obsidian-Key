package com.example.core.security

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.example.core.crypto.VaultSessionManager
import com.example.core.importnotes.VolatileShareBuffer
import com.example.data.preferences.SecurityPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Enforces automatic vault locking:
 * 1. Immediately locks and zeroes the vault key when the app goes to background.
 * 2. Immediately locks and zeroes the vault key when the device screen turns off.
 * 3. Locks automatically after the configured idle timeout (30 s / 1 min / 5 min).
 */
@Singleton
class AutoLockController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessionManager: VaultSessionManager,
    private val securityPreferences: SecurityPreferences,
    private val volatileShareBuffer: VolatileShareBuffer,
    private val appScope: CoroutineScope,
) {
    @Volatile
    private var lastInteractionElapsedMs: Long = SystemClock.elapsedRealtime()

    private var idleMonitorJob: Job? = null
    private val screenOffRegistered = AtomicBoolean(false)

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                volatileShareBuffer.clear()
                onAppBackgrounded()
            }
        }
    }

    fun startMonitoring() {
        registerScreenOffReceiverIfNeeded()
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

    private fun registerScreenOffReceiverIfNeeded() {
        if (!screenOffRegistered.compareAndSet(false, true)) return
        ContextCompat.registerReceiver(
            context,
            screenOffReceiver,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    fun recordUserInteraction() {
        lastInteractionElapsedMs = SystemClock.elapsedRealtime()
    }

    fun onAppBackgrounded() {
        sessionManager.lock()
    }
}
