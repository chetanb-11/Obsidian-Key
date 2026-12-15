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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.crypto.PasswordSecurityHelper
import com.example.core.crypto.PasswordStrength
import com.example.ui.components.PasswordStrengthHint
import com.example.ui.components.PinSixBoxRow
import com.example.ui.components.VaultCornerRadius
import com.example.ui.components.VaultNumericKeypad
import com.example.ui.components.VaultPrimaryButton
import com.example.ui.components.VaultTextField
import com.example.ui.theme.VaultTheme

private enum class SetupStep {
    MASTER_PASSWORD,
    CREATE_PIN,
    CONFIRM_PIN,
}

@Composable
fun SetupScreen(
    isBusy: Boolean,
    errorText: String?,
    evaluateStrength: (String) -> PasswordStrength,
    onCompleteSetup: (masterPassword: String, recoveryPin: String) -> Unit,
) {
    val colors = VaultTheme.colors

    var step by rememberSaveable { mutableStateOf(SetupStep.MASTER_PASSWORD) }
    var masterPassword by rememberSaveable { mutableStateOf("") }
    var confirmPassword by rememberSaveable { mutableStateOf("") }
    var showMaster by rememberSaveable { mutableStateOf(false) }
    var showConfirm by rememberSaveable { mutableStateOf(false) }
    var masterValidationError by rememberSaveable { mutableStateOf<String?>(null) }

    var firstPin by rememberSaveable { mutableStateOf("") }
    var confirmPin by rememberSaveable { mutableStateOf("") }
    var pinValidationError by rememberSaveable { mutableStateOf<String?>(null) }

    BackHandler(enabled = step != SetupStep.MASTER_PASSWORD && !isBusy) {
        when (step) {
            SetupStep.CONFIRM_PIN -> {
                confirmPin = ""
                pinValidationError = null
                step = SetupStep.CREATE_PIN
            }
            SetupStep.CREATE_PIN -> {
                firstPin = ""
                pinValidationError = null
                step = SetupStep.MASTER_PASSWORD
            }
            SetupStep.MASTER_PASSWORD -> Unit
        }
    }

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 520.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 20.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    if (step != SetupStep.MASTER_PASSWORD) {
                        IconButton(
                            onClick = {
                                if (!isBusy) {
                                    when (step) {
                                        SetupStep.CONFIRM_PIN -> {
                                            confirmPin = ""
                                            pinValidationError = null
                                            step = SetupStep.CREATE_PIN
                                        }
                                        SetupStep.CREATE_PIN -> {
                                            firstPin = ""
                                            pinValidationError = null
                                            step = SetupStep.MASTER_PASSWORD
                                        }
                                        SetupStep.MASTER_PASSWORD -> Unit
                                    }
                                }
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("setup_back_button"),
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
                            modifier = Modifier.size(44.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Outlined.Lock,
                                    contentDescription = null,
                                    tint = colors.accent,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

                    Text(
                        text = stringResource(
                            if (step == SetupStep.MASTER_PASSWORD) {
                                R.string.setup_step_indicator_master
                            } else {
                                R.string.setup_step_indicator_pin
                            },
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )
                }

                Spacer(modifier = Modifier.height(24.dp))

                when (step) {
                    SetupStep.MASTER_PASSWORD -> {
                        val minLenError = stringResource(R.string.setup_master_min_length_error)
                        val mismatchError = stringResource(R.string.setup_master_mismatch_error)

                        fun tryAdvanceToPin() {
                            when {
                                masterPassword.length < PasswordSecurityHelper.MIN_MASTER_PASSWORD_LENGTH -> {
                                    masterValidationError = minLenError
                                }
                                masterPassword != confirmPassword -> {
                                    masterValidationError = mismatchError
                                }
                                else -> {
                                    masterValidationError = null
                                    firstPin = ""
                                    confirmPin = ""
                                    pinValidationError = null
                                    step = SetupStep.CREATE_PIN
                                }
                            }
                        }

                        Text(
                            text = stringResource(R.string.setup_master_title),
                            style = MaterialTheme.typography.headlineLarge,
                            color = colors.textPrimary,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.setup_master_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                        )

                        Spacer(modifier = Modifier.height(28.dp))

                        VaultTextField(
                            value = masterPassword,
                            onValueChange = {
                                masterPassword = it
                                masterValidationError = null
                            },
                            label = stringResource(R.string.setup_master_field_label),
                            placeholder = stringResource(R.string.setup_master_field_hint),
                            isMonospace = true,
                            isPassword = true,
                            passwordVisible = showMaster,
                            onTogglePasswordVisibility = { showMaster = !showMaster },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Next,
                                autoCorrectEnabled = false,
                            ),
                            testTagName = "setup_master_password_input",
                        )

                        if (masterPassword.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            PasswordStrengthHint(strength = evaluateStrength(masterPassword))
                        }

                        Spacer(modifier = Modifier.height(18.dp))

                        VaultTextField(
                            value = confirmPassword,
                            onValueChange = {
                                confirmPassword = it
                                masterValidationError = null
                            },
                            label = stringResource(R.string.setup_master_confirm_label),
                            placeholder = stringResource(R.string.setup_master_confirm_hint),
                            isMonospace = true,
                            isPassword = true,
                            passwordVisible = showConfirm,
                            onTogglePasswordVisibility = { showConfirm = !showConfirm },
                            isError = masterValidationError != null,
                            supportingText = masterValidationError,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done,
                                autoCorrectEnabled = false,
                            ),
                            keyboardActions = KeyboardActions(onDone = { tryAdvanceToPin() }),
                            testTagName = "setup_master_confirm_input",
                        )

                        Spacer(modifier = Modifier.height(28.dp))

                        VaultPrimaryButton(
                            text = stringResource(R.string.action_continue),
                            enabled = masterPassword.length >= PasswordSecurityHelper.MIN_MASTER_PASSWORD_LENGTH &&
                                confirmPassword.isNotEmpty(),
                            onClick = { tryAdvanceToPin() },
                            testTagName = "setup_continue_button",
                        )
                    }

                    SetupStep.CREATE_PIN, SetupStep.CONFIRM_PIN -> {
                        val isConfirm = step == SetupStep.CONFIRM_PIN
                        val activePin = if (isConfirm) confirmPin else firstPin
                        val mismatchText = stringResource(R.string.setup_pin_mismatch_error)

                        Text(
                            text = stringResource(
                                if (isConfirm) R.string.setup_pin_confirm_title else R.string.setup_pin_title,
                            ),
                            style = MaterialTheme.typography.headlineLarge,
                            color = colors.textPrimary,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(
                                if (isConfirm) R.string.setup_pin_confirm_subtitle else R.string.setup_pin_subtitle,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                        )

                        Spacer(modifier = Modifier.height(28.dp))

                        PinSixBoxRow(
                            pinLength = activePin.length,
                            isError = pinValidationError != null || errorText != null,
                            enabled = !isBusy,
                        )

                        Spacer(modifier = Modifier.height(14.dp))

                        val displayError = pinValidationError ?: errorText
                        if (displayError != null) {
                            Text(
                                text = displayError,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.danger,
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
                                pinValidationError = null
                                if (!isConfirm) {
                                    if (firstPin.length < 6) {
                                        val updated = firstPin + digit
                                        firstPin = updated
                                        if (updated.length == 6) {
                                            confirmPin = ""
                                            step = SetupStep.CONFIRM_PIN
                                        }
                                    }
                                } else {
                                    if (confirmPin.length < 6) {
                                        val updated = confirmPin + digit
                                        confirmPin = updated
                                        if (updated.length == 6) {
                                            if (updated == firstPin) {
                                                onCompleteSetup(masterPassword, updated)
                                            } else {
                                                pinValidationError = mismatchText
                                                confirmPin = ""
                                                firstPin = ""
                                                step = SetupStep.CREATE_PIN
                                            }
                                        }
                                    }
                                }
                            },
                            onBackspace = {
                                pinValidationError = null
                                if (!isConfirm && firstPin.isNotEmpty()) {
                                    firstPin = firstPin.dropLast(1)
                                } else if (isConfirm && confirmPin.isNotEmpty()) {
                                    confirmPin = confirmPin.dropLast(1)
                                }
                            },
                            onClear = {
                                pinValidationError = null
                                if (!isConfirm) firstPin = "" else confirmPin = ""
                            },
                        )
                    }
                }
            }
        }
    }
}
