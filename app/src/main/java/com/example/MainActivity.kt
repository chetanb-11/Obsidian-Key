package com.example

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import com.example.core.importnotes.VolatileShareBuffer
import com.example.core.security.AutoLockController
import com.example.ui.VaultApp
import com.example.ui.theme.VaultTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Extends [FragmentActivity] (a subclass of `ComponentActivity`) to host AndroidX `BiometricPrompt`.
 */
@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject
    lateinit var autoLockController: AutoLockController

    @Inject
    lateinit var volatileShareBuffer: VolatileShareBuffer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        autoLockController.startMonitoring()
        handleIncomingShareIntent(intent)

        setContent {
            VaultTheme {
                VaultApp(volatileShareBuffer = volatileShareBuffer)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShareIntent(intent)
    }

    private fun handleIncomingShareIntent(incoming: Intent?) {
        if (incoming == null) return
        if (incoming.action != Intent.ACTION_SEND) return
        val mimeType = incoming.type ?: return
        if (!mimeType.startsWith("text/plain", ignoreCase = true)) return

        val sharedText = incoming.getStringExtra(Intent.EXTRA_TEXT)
            ?: incoming.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            ?: ""
        val sharedSubject = incoming.getStringExtra(Intent.EXTRA_SUBJECT)
            ?: incoming.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString()

        // Strip shared extras immediately so configuration changes never re-stage raw text.
        incoming.removeExtra(Intent.EXTRA_TEXT)
        incoming.removeExtra(Intent.EXTRA_SUBJECT)
        incoming.action = Intent.ACTION_MAIN

        if (sharedText.isNotBlank() || !sharedSubject.isNullOrBlank()) {
            volatileShareBuffer.stage(subject = sharedSubject, body = sharedText)
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        autoLockController.recordUserInteraction()
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        autoLockController.recordUserInteraction()
        return super.dispatchKeyEvent(event)
    }

    override fun onStop() {
        super.onStop()
        // Immediately clear vault key, decrypted UI state, and any staged shared note
        // when the app moves to background (preserving state across configuration changes).
        if (!isChangingConfigurations) {
            volatileShareBuffer.clear()
            autoLockController.onAppBackgrounded()
        }
    }
}
