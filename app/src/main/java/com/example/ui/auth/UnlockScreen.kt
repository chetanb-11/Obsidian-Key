package com.example.ui.auth

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.components.VaultButtonHeight
import com.example.ui.components.VaultCornerRadius
import com.example.ui.components.VaultPrimaryButton
import com.example.ui.components.VaultTextField
import com.example.ui.components.formatLastUnlockedLabel
import com.example.ui.motion.HapticsHelper
import com.example.ui.motion.Motion
import com.example.ui.motion.horizontalShake
import com.example.ui.motion.rememberReducedMotion
import com.example.ui.motion.rememberTransientErrorHighlight
import com.example.ui.theme.VaultTheme

@Composable
fun UnlockScreen(
    uiState: AuthUiState,
    hasPendingSharedNote: Boolean = false,
    unlockGlowActive: Boolean = false,
    onDismissPendingShare: () -> Unit = {},
    onUnlock: (String) -> Unit,
    onRequestBiometricUnlock: () -> Unit,
    onClearError: () -> Unit,
    onOpenRecoveryPin: () -> Unit,
) {
    val colors = VaultTheme.colors
    val view = LocalView.current
    val reducedMotion = rememberReducedMotion()
    var password by rememberSaveable { mutableStateOf("") }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }

    // Track last handled error nonce so returning to UnlockScreen never replays a stale reject.
    var lastHandledErrorNonce by remember { mutableIntStateOf(uiState.masterErrorNonce) }
    var shakeTrigger by remember { mutableIntStateOf(0) }
    LaunchedEffect(uiState.masterErrorNonce) {
        if (uiState.masterErrorNonce > lastHandledErrorNonce) {
            lastHandledErrorNonce = uiState.masterErrorNonce
            shakeTrigger += 1
            HapticsHelper.reject(view)
        }
    }
    val errorHighlightActive = rememberTransientErrorHighlight(
        errorTrigger = shakeTrigger,
        isErrorPresent = uiState.masterError != null,
    )

    val keyholeGlowAlpha by animateFloatAsState(
        targetValue = if (unlockGlowActive && !reducedMotion) 1f else 0f,
        animationSpec = Motion.tweenSpec(Motion.UnlockGlowMs, reducedMotion, Motion.EmphasizedEasing),
        label = "unlock_keyhole_glow",
    )

    val lastUnlockedText = formatLastUnlockedLabel(
        epochMs = uiState.lastUnlockedAtEpochMs,
        neverUnlockedFallback = stringResource(R.string.unlock_never_unlocked),
    )

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(88.dp),
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_obsidian_key_mark),
                        contentDescription = stringResource(R.string.app_name),
                        modifier = Modifier
                            .size(72.dp)
                            .testTag("unlock_obsidian_key_mark"),
                    )
                    if (keyholeGlowAlpha > 0.01f) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            // Centered on the keyhole of the 64x64 gem vector (x=32, y≈32.5).
                            val keyholeCenter = Offset(size.width * 0.5f, size.height * 0.51f)
                            val radius = size.minDimension * 0.42f
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        colors.accent.copy(alpha = 0.72f * keyholeGlowAlpha),
                                        colors.accent.copy(alpha = 0.24f * keyholeGlowAlpha),
                                        Color.Transparent,
                                    ),
                                    center = keyholeCenter,
                                    radius = radius,
                                ),
                                center = keyholeCenter,
                                radius = radius,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = stringResource(R.string.unlock_title),
                    style = MaterialTheme.typography.headlineLarge,
                    color = colors.textPrimary,
                    textAlign = TextAlign.Center,
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = lastUnlockedText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("unlock_last_unlocked_text"),
                )

                Spacer(modifier = Modifier.height(28.dp))

                if (hasPendingSharedNote) {
                    Surface(
                        shape = RoundedCornerShape(VaultCornerRadius),
                        color = colors.surface,
                        border = BorderStroke(1.dp, colors.accent.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("unlock_shared_note_banner"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Description,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.unlock_shared_note_pending),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = onDismissPendingShare,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("unlock_dismiss_shared_note"),
                            ) {
                                Text(
                                    text = stringResource(R.string.action_dismiss),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.accent,
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }

                if (uiState.biometricNotice != null) {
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
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }

                VaultTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        if (uiState.masterError != null) onClearError()
                    },
                    label = stringResource(R.string.setup_master_field_label),
                    placeholder = "Enter master password",
                    isMonospace = true,
                    isPassword = true,
                    passwordVisible = passwordVisible,
                    onTogglePasswordVisibility = { passwordVisible = !passwordVisible },
                    isError = errorHighlightActive,
                    supportingText = uiState.masterError,
                    enabled = !uiState.isBusy,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                        autoCorrectEnabled = false,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (password.isNotEmpty() && !uiState.isBusy) {
                                onUnlock(password)
                            }
                        },
                    ),
                    modifier = Modifier.horizontalShake(
                        triggerKey = shakeTrigger,
                        reducedMotion = reducedMotion,
                    ),
                    testTagName = "unlock_master_password_input",
                )

                Spacer(modifier = Modifier.height(20.dp))

                VaultPrimaryButton(
                    text = stringResource(
                        if (uiState.isBusy) R.string.unlock_unlocking else R.string.unlock_button,
                    ),
                    enabled = password.isNotEmpty(),
                    loading = uiState.isBusy,
                    onClick = { onUnlock(password) },
                    testTagName = "unlock_submit_button",
                )

                // Fingerprint unlock button — shown ONLY when biometric unlock is enabled.
                if (uiState.isBiometricUnlockEnabled) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        shape = RoundedCornerShape(VaultCornerRadius),
                        color = colors.surfaceRaised,
                        border = BorderStroke(1.dp, colors.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(VaultButtonHeight)
                            .clip(RoundedCornerShape(VaultCornerRadius))
                            .clickable(
                                enabled = !uiState.isBusy,
                                role = Role.Button,
                                onClick = onRequestBiometricUnlock,
                            )
                            .testTag("unlock_biometric_button"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Fingerprint,
                                contentDescription = stringResource(R.string.unlock_biometric_button),
                                tint = colors.accent,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.unlock_biometric_button),
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.textPrimary,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                if (uiState.hasRecoveryPin && !uiState.pinRecoveryErased) {
                    TextButton(
                        onClick = onOpenRecoveryPin,
                        enabled = !uiState.isBusy,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("unlock_forgot_pin_link"),
                    ) {
                        Text(
                            text = stringResource(R.string.unlock_forgot_link),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                        )
                    }
                } else if (uiState.pinRecoveryErased) {
                    Surface(
                        shape = RoundedCornerShape(VaultCornerRadius),
                        color = colors.surface,
                        border = BorderStroke(1.dp, colors.danger.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.unlock_recovery_erased_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.danger,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }
            }
        }
    }
}
