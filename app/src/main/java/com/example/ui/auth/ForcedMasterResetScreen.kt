package com.example.ui.auth

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.example.ui.components.VaultCornerRadius
import com.example.ui.components.VaultPrimaryButton
import com.example.ui.components.VaultTextField
import com.example.ui.theme.VaultTheme

/**
 * Mandatory post-recovery screen shown after unlocking via the 6-digit Recovery PIN.
 * Forces the user to establish a new 12+ character master password (re-wrapping the
 * active vault key without re-encrypting stored entries). Pressing Back locks the vault.
 */
@Composable
fun ForcedMasterResetScreen(
    isBusy: Boolean,
    serverError: String?,
    evaluateStrength: (String) -> PasswordStrength,
    onSaveNewMasterPassword: (String) -> Unit,
    onCancelAndLock: () -> Unit,
) {
    val colors = VaultTheme.colors
    var newPassword by rememberSaveable { mutableStateOf("") }
    var confirmPassword by rememberSaveable { mutableStateOf("") }
    var showNew by rememberSaveable { mutableStateOf(false) }
    var showConfirm by rememberSaveable { mutableStateOf(false) }
    var validationError by rememberSaveable { mutableStateOf<String?>(null) }

    BackHandler(enabled = !isBusy) {
        onCancelAndLock()
    }

    val minLenError = stringResource(R.string.setup_master_min_length_error)
    val mismatchError = stringResource(R.string.setup_master_mismatch_error)

    fun submit() {
        when {
            newPassword.length < PasswordSecurityHelper.MIN_MASTER_PASSWORD_LENGTH -> {
                validationError = minLenError
            }
            newPassword != confirmPassword -> {
                validationError = mismatchError
            }
            else -> {
                validationError = null
                onSaveNewMasterPassword(newPassword)
            }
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
                    .widthIn(max = 500.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 28.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(VaultCornerRadius),
                    color = colors.surfaceRaised,
                    border = BorderStroke(1.dp, colors.border),
                    modifier = Modifier.size(48.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Key,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                Text(
                    text = stringResource(R.string.forced_reset_title),
                    style = MaterialTheme.typography.headlineLarge,
                    color = colors.textPrimary,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.forced_reset_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )

                Spacer(modifier = Modifier.height(28.dp))

                VaultTextField(
                    value = newPassword,
                    onValueChange = {
                        newPassword = it
                        validationError = null
                    },
                    label = stringResource(R.string.settings_new_master_label),
                    placeholder = stringResource(R.string.setup_master_field_hint),
                    isMonospace = true,
                    isPassword = true,
                    passwordVisible = showNew,
                    onTogglePasswordVisibility = { showNew = !showNew },
                    enabled = !isBusy,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Next,
                        autoCorrectEnabled = false,
                    ),
                    testTagName = "forced_reset_new_password_input",
                )

                if (newPassword.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    PasswordStrengthHint(strength = evaluateStrength(newPassword))
                }

                Spacer(modifier = Modifier.height(18.dp))

                VaultTextField(
                    value = confirmPassword,
                    onValueChange = {
                        confirmPassword = it
                        validationError = null
                    },
                    label = stringResource(R.string.settings_confirm_new_master_label),
                    placeholder = stringResource(R.string.setup_master_confirm_hint),
                    isMonospace = true,
                    isPassword = true,
                    passwordVisible = showConfirm,
                    onTogglePasswordVisibility = { showConfirm = !showConfirm },
                    isError = validationError != null || serverError != null,
                    supportingText = validationError ?: serverError,
                    enabled = !isBusy,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                        autoCorrectEnabled = false,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    testTagName = "forced_reset_confirm_password_input",
                )

                Spacer(modifier = Modifier.height(28.dp))

                VaultPrimaryButton(
                    text = stringResource(R.string.forced_reset_button),
                    enabled = newPassword.length >= PasswordSecurityHelper.MIN_MASTER_PASSWORD_LENGTH &&
                        confirmPassword.isNotEmpty(),
                    loading = isBusy,
                    onClick = { submit() },
                    testTagName = "forced_reset_submit_button",
                )

                Spacer(modifier = Modifier.height(12.dp))

                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    TextButton(
                        onClick = onCancelAndLock,
                        enabled = !isBusy,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("forced_reset_lock_button"),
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
