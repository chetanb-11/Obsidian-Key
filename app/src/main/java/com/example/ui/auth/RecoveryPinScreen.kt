package com.example.ui.auth

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.components.PinSixBoxRow
import com.example.ui.components.VaultCornerRadius
import com.example.ui.components.VaultNumericKeypad
import com.example.ui.components.formatLastUnlockedLabel
import com.example.ui.motion.HapticsHelper
import com.example.ui.motion.horizontalShake
import com.example.ui.motion.rememberReducedMotion
import com.example.ui.motion.rememberTransientErrorHighlight
import com.example.ui.theme.VaultTheme

/**
 * Primary Unlock Screen for Obsidian Key (6-digit everyday PIN).
 * Keeps internal composable/file name for stability while presenting the everyday PIN unlock UX:
 * gem mark, "Obsidian Key is locked", 6 PIN boxes, keypad, optional fingerprint button,
 * and "Use master password" fallback link.
 */
@Composable
fun RecoveryPinScreen(
    uiState: AuthUiState,
    hasPendingSharedNote: Boolean = false,
    unlockGlowActive: Boolean = false,
    triggerRejectHaptic: Boolean = true,
    onDismissPendingShare: () -> Unit = {},
    onSubmitPin: (String) -> Unit,
    onRequestBiometricUnlock: () -> Unit = {},
    onClearError: () -> Unit,
    onBackToMasterPassword: () -> Unit,
) {
    val colors = VaultTheme.colors
    val view = LocalView.current
    val reducedMotion = rememberReducedMotion()
    var pin by rememberSaveable { mutableStateOf("") }

    var lastHandledPinNonce by remember { mutableIntStateOf(uiState.pinErrorNonce) }
    var shakeTrigger by remember { mutableIntStateOf(0) }
    LaunchedEffect(uiState.pinErrorNonce) {
        if (uiState.pinErrorNonce > lastHandledPinNonce) {
            lastHandledPinNonce = uiState.pinErrorNonce
            shakeTrigger += 1
            if (triggerRejectHaptic) {
                HapticsHelper.reject(view)
            }
        }
    }
    val pinErrorHighlightActive = rememberTransientErrorHighlight(
        errorTrigger = shakeTrigger,
        isErrorPresent = uiState.pinError != null || uiState.pinLockoutRemainingSeconds > 0L,
    )

    // Clear entered digits automatically after a failed attempt or when entering cooldown.
    LaunchedEffect(uiState.pinAttemptsRemaining, uiState.pinLockoutRemainingSeconds) {
        if (uiState.pinLockoutRemainingSeconds > 0L || uiState.pinError != null) {
            pin = ""
        }
    }

    val lastUnlockedText = formatLastUnlockedLabel(
        epochMs = uiState.lastUnlockedAtEpochMs,
        neverUnlockedFallback = stringResource(R.string.unlock_never_unlocked),
    )

    val isLockedOut = uiState.pinLockoutRemainingSeconds > 0L
    val isLastAttempt = uiState.pinAttemptsRemaining == 1
    val keypadEnabled = !uiState.isBusy && !isLockedOut

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 500.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(modifier = Modifier.height(6.dp))

                ObsidianKeyMarkWithGlow(
                    unlockGlowActive = unlockGlowActive,
                    reducedMotion = reducedMotion,
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = stringResource(R.string.unlock_title),
                    style = MaterialTheme.typography.headlineLarge,
                    color = colors.textPrimary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("pin_unlock_title"),
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = lastUnlockedText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("unlock_last_unlocked_text"),
                )

                if (hasPendingSharedNote) {
                    Spacer(modifier = Modifier.height(14.dp))
                    PendingSharedNoteBanner(onDismiss = onDismissPendingShare)
                }

                if (uiState.biometricNotice != null) {
                    Spacer(modifier = Modifier.height(14.dp))
                    val noticeRes = when (uiState.biometricNotice) {
                        BiometricNotice.KEY_INVALIDATED -> R.string.unlock_biometric_invalidated_notice
                        BiometricNotice.FAILED -> R.string.unlock_biometric_failed_notice
                    }
                    Surface(
                        shape = RoundedCornerShape(VaultCornerRadius),
                        color = colors.surface,
                        border = BorderStroke(1.dp, colors.danger.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("unlock_biometric_notice"),
                    ) {
                        Text(
                            text = stringResource(noticeRes),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.danger,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                PinSixBoxRow(
                    pinLength = pin.length,
                    isError = pinErrorHighlightActive,
                    enabled = keypadEnabled,
                    modifier = Modifier.horizontalShake(
                        triggerKey = shakeTrigger,
                        reducedMotion = reducedMotion,
                    ),
                )

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val attemptsText = if (isLastAttempt) {
                        stringResource(R.string.recovery_attempts_left_one)
                    } else {
                        stringResource(R.string.recovery_attempts_left_plural, uiState.pinAttemptsRemaining)
                    }
                    Text(
                        text = attemptsText,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isLastAttempt) colors.danger else colors.textSecondary,
                        modifier = Modifier.testTag("recovery_attempts_left_text"),
                    )

                    if (uiState.isBusy) {
                        Text(
                            text = stringResource(R.string.recovery_verifying),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.accent,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (isLockedOut) {
                    Surface(
                        shape = RoundedCornerShape(VaultCornerRadius),
                        color = colors.surface,
                        border = BorderStroke(1.dp, colors.danger.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("recovery_wait_banner"),
                    ) {
                        Text(
                            text = stringResource(
                                R.string.recovery_wait_banner,
                                uiState.pinLockoutRemainingSeconds,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.danger,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                } else if (uiState.pinError != null) {
                    Text(
                        text = uiState.pinError,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.danger,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }

                // Clear muted amber (#C9A24A) warning note about 5 wrong PINs.
                Text(
                    text = stringResource(R.string.recovery_warning_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.warning,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pin_warning_note"),
                )

                Spacer(modifier = Modifier.height(18.dp))

                VaultNumericKeypad(
                    enabled = keypadEnabled,
                    onDigit = { digit ->
                        if (uiState.pinError != null) onClearError()
                        if (pin.length < 6) {
                            val next = pin + digit
                            pin = next
                            if (next.length == 6) {
                                onSubmitPin(next)
                            }
                        }
                    },
                    onBackspace = {
                        if (pin.isNotEmpty()) pin = pin.dropLast(1)
                    },
                    onClear = {
                        pin = ""
                    },
                )

                // Fingerprint unlock remains available even during a PIN 30 s cooldown.
                if (uiState.isBiometricUnlockEnabled) {
                    Spacer(modifier = Modifier.height(14.dp))
                    BiometricUnlockButton(
                        enabled = !uiState.isBusy,
                        onClick = onRequestBiometricUnlock,
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                // "Use master password" fallback link stays available even during a PIN 30 s cooldown.
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    TextButton(
                        onClick = onBackToMasterPassword,
                        enabled = !uiState.isBusy,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("recovery_use_master_link"),
                    ) {
                        Text(
                            text = stringResource(R.string.recovery_use_master_button),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                        )
                    }
                }
            }
        }
    }
}
