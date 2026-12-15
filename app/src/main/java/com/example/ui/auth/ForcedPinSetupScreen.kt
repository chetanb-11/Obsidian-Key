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
import androidx.compose.material.icons.outlined.Pin
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.components.PinSixBoxRow
import com.example.ui.components.VaultCornerRadius
import com.example.ui.components.VaultNumericKeypad
import com.example.ui.motion.HapticsHelper
import com.example.ui.motion.horizontalShake
import com.example.ui.motion.rememberReducedMotion
import com.example.ui.motion.rememberTransientErrorHighlight
import com.example.ui.theme.VaultTheme

private enum class ForcedPinStep {
    ENTER_NEW,
    CONFIRM_NEW,
}

/**
 * Mandatory post-unlock screen shown after unlocking with the master password when no PIN exists
 * (for example, after 5 wrong PINs erased the previous PIN). Requires setting and confirming a
 * new 6-digit PIN before showing the vault. Pressing Back from Step 1 locks Obsidian Key.
 */
@Composable
fun ForcedPinSetupScreen(
    isBusy: Boolean,
    serverError: String?,
    onClearError: () -> Unit,
    onSaveNewPin: (String) -> Unit,
    onCancelAndLock: () -> Unit,
) {
    val colors = VaultTheme.colors
    val view = LocalView.current
    val reducedMotion = rememberReducedMotion()

    var step by rememberSaveable { mutableStateOf(ForcedPinStep.ENTER_NEW) }
    var firstPin by rememberSaveable { mutableStateOf("") }
    var confirmPin by rememberSaveable { mutableStateOf("") }
    var validationError by rememberSaveable { mutableStateOf<String?>(null) }
    var shakeTrigger by remember { mutableIntStateOf(0) }

    val mismatchText = stringResource(R.string.setup_pin_mismatch_error)
    val isConfirm = step == ForcedPinStep.CONFIRM_NEW
    val activePin = if (isConfirm) confirmPin else firstPin
    val displayError = validationError ?: serverError

    val errorHighlightActive = rememberTransientErrorHighlight(
        errorTrigger = shakeTrigger,
        isErrorPresent = displayError != null,
    )

    BackHandler(enabled = !isBusy) {
        if (isConfirm) {
            confirmPin = ""
            validationError = null
            step = ForcedPinStep.ENTER_NEW
        } else {
            onCancelAndLock()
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
                    .padding(horizontal = 24.dp, vertical = 20.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    if (isConfirm) {
                        IconButton(
                            onClick = {
                                if (!isBusy) {
                                    confirmPin = ""
                                    validationError = null
                                    step = ForcedPinStep.ENTER_NEW
                                }
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("forced_pin_back_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = stringResource(R.string.action_back),
                                tint = colors.textSecondary,
                            )
                        }
                    } else {
                        Surface(
                            shape = RoundedCornerShape(VaultCornerRadius),
                            color = colors.surfaceRaised,
                            border = BorderStroke(1.dp, colors.border),
                            modifier = Modifier.size(48.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Outlined.Pin,
                                    contentDescription = null,
                                    tint = colors.accent,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                Text(
                    text = stringResource(
                        if (isConfirm) R.string.forced_pin_confirm_title else R.string.forced_pin_title,
                    ),
                    style = MaterialTheme.typography.headlineLarge,
                    color = colors.textPrimary,
                    modifier = Modifier.testTag("forced_pin_title"),
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = stringResource(
                        if (isConfirm) R.string.forced_pin_confirm_subtitle else R.string.forced_pin_subtitle,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )

                Spacer(modifier = Modifier.height(28.dp))

                PinSixBoxRow(
                    pinLength = activePin.length,
                    isError = errorHighlightActive,
                    enabled = !isBusy,
                    modifier = Modifier.horizontalShake(
                        triggerKey = shakeTrigger,
                        reducedMotion = reducedMotion,
                    ),
                )

                Spacer(modifier = Modifier.height(14.dp))

                if (displayError != null) {
                    Text(
                        text = displayError,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.danger,
                        modifier = Modifier.testTag("forced_pin_error"),
                    )
                } else if (isBusy) {
                    Text(
                        text = stringResource(R.string.setup_creating_vault),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.accent,
                    )
                } else {
                    Spacer(modifier = Modifier.height(17.dp))
                }

                Spacer(modifier = Modifier.height(24.dp))

                VaultNumericKeypad(
                    enabled = !isBusy,
                    onDigit = { digit ->
                        validationError = null
                        if (serverError != null) onClearError()
                        if (!isConfirm) {
                            if (firstPin.length < 6) {
                                val next = firstPin + digit
                                firstPin = next
                                if (next.length == 6) {
                                    confirmPin = ""
                                    step = ForcedPinStep.CONFIRM_NEW
                                }
                            }
                        } else {
                            if (confirmPin.length < 6) {
                                val next = confirmPin + digit
                                confirmPin = next
                                if (next.length == 6) {
                                    if (next == firstPin) {
                                        onSaveNewPin(next)
                                    } else {
                                        validationError = mismatchText
                                        shakeTrigger += 1
                                        HapticsHelper.reject(view)
                                        confirmPin = ""
                                        firstPin = ""
                                        step = ForcedPinStep.ENTER_NEW
                                    }
                                }
                            }
                        }
                    },
                    onBackspace = {
                        validationError = null
                        if (!isConfirm && firstPin.isNotEmpty()) {
                            firstPin = firstPin.dropLast(1)
                        } else if (isConfirm && confirmPin.isNotEmpty()) {
                            confirmPin = confirmPin.dropLast(1)
                        }
                    },
                    onClear = {
                        validationError = null
                        if (!isConfirm) firstPin = "" else confirmPin = ""
                    },
                )

                Spacer(modifier = Modifier.height(14.dp))

                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    TextButton(
                        onClick = onCancelAndLock,
                        enabled = !isBusy,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("forced_pin_lock_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.action_lock),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                        )
                    }
                }
            }
        }
    }
}
