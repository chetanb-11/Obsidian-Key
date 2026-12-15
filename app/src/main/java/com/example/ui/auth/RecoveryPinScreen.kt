package com.example.ui.auth

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.GppBad
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.example.ui.components.VaultPrimaryButton
import com.example.ui.motion.HapticsHelper
import com.example.ui.motion.horizontalShake
import com.example.ui.motion.rememberReducedMotion
import com.example.ui.motion.rememberTransientErrorHighlight
import com.example.ui.theme.VaultTheme

@Composable
fun RecoveryPinScreen(
    uiState: AuthUiState,
    onSubmitPin: (String) -> Unit,
    onClearError: () -> Unit,
    onBackToMasterPassword: () -> Unit,
) {
    val colors = VaultTheme.colors
    val view = LocalView.current
    val reducedMotion = rememberReducedMotion()
    var pin by rememberSaveable { mutableStateOf("") }

    // Fire REJECT once per wrong PIN (including the 5th wrong PIN that erases recovery).
    var lastHandledPinNonce by remember { mutableIntStateOf(uiState.pinErrorNonce) }
    var shakeTrigger by remember { mutableIntStateOf(0) }
    LaunchedEffect(uiState.pinErrorNonce) {
        if (uiState.pinErrorNonce > lastHandledPinNonce) {
            lastHandledPinNonce = uiState.pinErrorNonce
            shakeTrigger += 1
            HapticsHelper.reject(view)
        }
    }
    val pinErrorHighlightActive = rememberTransientErrorHighlight(
        errorTrigger = shakeTrigger,
        isErrorPresent = uiState.pinError != null || uiState.pinLockoutRemainingSeconds > 0L,
    )

    BackHandler(enabled = !uiState.isBusy) {
        onBackToMasterPassword()
    }

    // Clear entered digits automatically after a failed attempt or when entering cooldown.
    LaunchedEffect(uiState.pinAttemptsRemaining, uiState.pinLockoutRemainingSeconds) {
        if (uiState.pinLockoutRemainingSeconds > 0L || uiState.pinError != null) {
            pin = ""
        }
    }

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
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = onBackToMasterPassword,
                        enabled = !uiState.isBusy,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("recovery_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            tint = colors.textSecondary,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (uiState.pinRecoveryErased || !uiState.hasRecoveryPin) {
                    // Permanent erasure state after 5 failed attempts
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(VaultCornerRadius),
                            color = colors.surfaceRaised,
                            border = BorderStroke(1.dp, colors.danger.copy(alpha = 0.6f)),
                            modifier = Modifier.size(64.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Outlined.GppBad,
                                    contentDescription = stringResource(R.string.recovery_erased_title),
                                    tint = colors.danger,
                                    modifier = Modifier.size(28.dp),
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(20.dp))

                        Text(
                            text = stringResource(R.string.recovery_erased_title),
                            style = MaterialTheme.typography.headlineMedium,
                            color = colors.danger,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.testTag("recovery_erased_title"),
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        Text(
                            text = stringResource(R.string.recovery_erased_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                            textAlign = TextAlign.Center,
                        )

                        Spacer(modifier = Modifier.height(28.dp))

                        VaultPrimaryButton(
                            text = stringResource(R.string.recovery_use_master_button),
                            onClick = onBackToMasterPassword,
                            testTagName = "recovery_return_master_button",
                        )
                    }
                } else {
                    val isLockedOut = uiState.pinLockoutRemainingSeconds > 0L
                    val isLastAttempt = uiState.pinAttemptsRemaining == 1
                    val keypadEnabled = !uiState.isBusy && !isLockedOut

                    Text(
                        text = stringResource(R.string.recovery_title),
                        style = MaterialTheme.typography.headlineLarge,
                        color = colors.textPrimary,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.recovery_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )

                    Spacer(modifier = Modifier.height(24.dp))

                    PinSixBoxRow(
                        pinLength = pin.length,
                        isError = pinErrorHighlightActive,
                        enabled = keypadEnabled,
                        modifier = Modifier.horizontalShake(
                            triggerKey = shakeTrigger,
                            reducedMotion = reducedMotion,
                        ),
                    )

                    Spacer(modifier = Modifier.height(14.dp))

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

                    Spacer(modifier = Modifier.height(10.dp))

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
                        Spacer(modifier = Modifier.height(10.dp))
                    } else if (uiState.pinError != null) {
                        Text(
                            text = uiState.pinError,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.danger,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    }

                    Text(
                        text = stringResource(R.string.recovery_warning_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                    )

                    Spacer(modifier = Modifier.height(22.dp))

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

                    Spacer(modifier = Modifier.height(14.dp))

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
}
