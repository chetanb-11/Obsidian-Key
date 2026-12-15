package com.example.ui.settings

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Pin
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.example.BuildConfig
import com.example.R
import com.example.core.crypto.PasswordSecurityHelper
import com.example.core.crypto.PasswordStrength
import com.example.core.security.BiometricPromptHelper
import com.example.core.security.BiometricPromptOutcome
import com.example.core.security.StrongBiometricAvailability
import com.example.data.preferences.SecurityPrefsState
import com.example.ui.components.PasswordStrengthHint
import com.example.ui.components.PinSixBoxRow
import com.example.ui.components.VaultCornerRadius
import com.example.ui.components.VaultNumericKeypad
import com.example.ui.components.VaultPrimaryButton
import com.example.ui.components.VaultTextField
import com.example.ui.theme.VaultTheme
import kotlinx.coroutines.flow.SharedFlow
import javax.crypto.Cipher

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    events: SharedFlow<SettingsEvent>,
    evaluateStrength: (String) -> PasswordStrength,
    onBack: () -> Unit,
    onSelectAutoLockTimeout: (Int) -> Unit,
    onRequestEnableBiometric: () -> Unit,
    onCompleteBiometricEnrollment: (Cipher) -> Unit,
    onCancelBiometricEnrollment: () -> Unit,
    onDisableBiometric: () -> Unit,
    onChangeMasterPassword: (current: String, newPassword: String, onSuccess: () -> Unit) -> Unit,
    onChangeRecoveryPin: (currentMaster: String, newPin: String, onSuccess: () -> Unit) -> Unit,
    onOpenLockedEntries: () -> Unit,
    onOpenImportNotes: () -> Unit,
    onClearError: () -> Unit,
) {
    val colors = VaultTheme.colors
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val snackbarHostState = remember { SnackbarHostState() }

    val biometricAvailability = remember(context) {
        BiometricPromptHelper.checkStrongBiometricAvailability(context)
    }

    var showChangeMasterSheet by rememberSaveable { mutableStateOf(false) }
    var showChangePinSheet by rememberSaveable { mutableStateOf(false) }

    val masterUpdatedMsg = stringResource(R.string.settings_master_updated)
    val pinUpdatedMsg = stringResource(R.string.settings_pin_updated)
    val biometricEnabledMsg = stringResource(R.string.settings_biometric_enabled_toast)
    val biometricDisabledMsg = stringResource(R.string.settings_biometric_disabled_toast)
    val biometricEnableFailedMsg = stringResource(R.string.settings_biometric_enable_failed)
    val promptEnableTitle = stringResource(R.string.biometric_prompt_enable_title)
    val promptEnableSubtitle = stringResource(R.string.biometric_prompt_enable_subtitle)
    val promptCancelLabel = stringResource(R.string.action_cancel)

    LaunchedEffect(events, activity) {
        events.collect { event ->
            when (event) {
                SettingsEvent.MasterPasswordUpdated -> snackbarHostState.showSnackbar(masterUpdatedMsg)
                SettingsEvent.RecoveryPinUpdated -> snackbarHostState.showSnackbar(pinUpdatedMsg)
                SettingsEvent.BiometricEnabled -> snackbarHostState.showSnackbar(biometricEnabledMsg)
                SettingsEvent.BiometricDisabled -> snackbarHostState.showSnackbar(biometricDisabledMsg)
                SettingsEvent.BiometricEnableFailed -> snackbarHostState.showSnackbar(biometricEnableFailedMsg)
                is SettingsEvent.LaunchBiometricEnrollment -> {
                    if (activity == null) {
                        onCancelBiometricEnrollment()
                        snackbarHostState.showSnackbar(biometricEnableFailedMsg)
                    } else {
                        BiometricPromptHelper.authenticateWithCrypto(
                            activity = activity,
                            title = promptEnableTitle,
                            subtitle = promptEnableSubtitle,
                            negativeButtonText = promptCancelLabel,
                            cipher = event.cipher,
                            onResult = { outcome ->
                                when (outcome) {
                                    is BiometricPromptOutcome.Authenticated ->
                                        onCompleteBiometricEnrollment(outcome.cipher)
                                    BiometricPromptOutcome.UserCancelled,
                                    is BiometricPromptOutcome.Failed,
                                    -> onCancelBiometricEnrollment()
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (showChangeMasterSheet) {
        ChangeMasterPasswordSheet(
            isBusy = uiState.isBusy,
            serverError = uiState.error,
            evaluateStrength = evaluateStrength,
            onClearError = onClearError,
            onDismiss = {
                onClearError()
                showChangeMasterSheet = false
            },
            onSubmit = { current, newPassword ->
                onChangeMasterPassword(current, newPassword) {
                    showChangeMasterSheet = false
                }
            },
        )
    }

    if (showChangePinSheet) {
        ChangeRecoveryPinSheet(
            isBusy = uiState.isBusy,
            serverError = uiState.error,
            onClearError = onClearError,
            onDismiss = {
                onClearError()
                showChangePinSheet = false
            },
            onSubmit = { currentMaster, newPin ->
                onChangeRecoveryPin(currentMaster, newPin) {
                    showChangePinSheet = false
                }
            },
        )
    }

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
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
                    .widthIn(max = 640.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("settings_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            tint = colors.textSecondary,
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary,
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.settings_section_security).uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )

                    SettingsActionRow(
                        icon = Icons.Outlined.Key,
                        title = stringResource(R.string.settings_change_master),
                        subtitle = stringResource(R.string.settings_change_master_sub),
                        onClick = {
                            onClearError()
                            showChangeMasterSheet = true
                        },
                        testTagName = "settings_change_master_row",
                    )

                    SettingsActionRow(
                        icon = Icons.Outlined.Pin,
                        title = stringResource(
                            if (uiState.pinRecoveryErased) {
                                R.string.settings_setup_new_pin
                            } else {
                                R.string.settings_change_pin
                            },
                        ),
                        subtitle = stringResource(
                            if (uiState.pinRecoveryErased) {
                                R.string.settings_change_pin_erased_sub
                            } else {
                                R.string.settings_change_pin_sub
                            },
                        ),
                        onClick = {
                            onClearError()
                            showChangePinSheet = true
                        },
                        testTagName = "settings_change_pin_row",
                    )

                    val canToggleOn = uiState.canEnableBiometric &&
                        biometricAvailability == StrongBiometricAvailability.AVAILABLE
                    val biometricSwitchEnabled = !uiState.isBusy &&
                        (uiState.isBiometricEnabled || canToggleOn)
                    val biometricSubtitle = when {
                        uiState.isBiometricEnabled -> stringResource(R.string.settings_biometric_sub_enabled)
                        biometricAvailability == StrongBiometricAvailability.UNAVAILABLE ->
                            stringResource(R.string.settings_biometric_unavailable)
                        biometricAvailability == StrongBiometricAvailability.NONE_ENROLLED ->
                            stringResource(R.string.settings_biometric_not_enrolled)
                        !uiState.canEnableBiometric ->
                            stringResource(R.string.settings_biometric_requires_master)
                        else -> stringResource(R.string.settings_biometric_sub_disabled)
                    }

                    Surface(
                        shape = RoundedCornerShape(VaultCornerRadius),
                        color = colors.surface,
                        border = BorderStroke(1.dp, colors.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_biometric_row"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Fingerprint,
                                contentDescription = null,
                                tint = if (biometricSwitchEnabled) colors.accent else colors.textMuted,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.settings_biometric_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.textPrimary,
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = biometricSubtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(
                                checked = uiState.isBiometricEnabled,
                                enabled = biometricSwitchEnabled,
                                onCheckedChange = { enable ->
                                    if (enable) {
                                        onRequestEnableBiometric()
                                    } else {
                                        onDisableBiometric()
                                    }
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = colors.onAccent,
                                    checkedTrackColor = colors.accent,
                                    uncheckedThumbColor = colors.textSecondary,
                                    uncheckedTrackColor = colors.surfaceRaised,
                                    uncheckedBorderColor = colors.border,
                                    disabledUncheckedThumbColor = colors.textMuted,
                                    disabledUncheckedTrackColor = colors.surfaceRaised,
                                    disabledUncheckedBorderColor = colors.border,
                                ),
                                modifier = Modifier.testTag("settings_biometric_switch"),
                            )
                        }
                    }

                    SettingsActionRow(
                        icon = Icons.Outlined.Lock,
                        title = stringResource(R.string.settings_locked_title),
                        subtitle = stringResource(R.string.settings_locked_sub),
                        onClick = onOpenLockedEntries,
                        testTagName = "settings_locked_entries_row",
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = stringResource(R.string.settings_section_autolock).uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )

                    Surface(
                        shape = RoundedCornerShape(VaultCornerRadius),
                        color = colors.surface,
                        border = BorderStroke(1.dp, colors.border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            val options = listOf(
                                SecurityPrefsState.AUTO_LOCK_30S to stringResource(R.string.settings_timeout_30s),
                                SecurityPrefsState.AUTO_LOCK_1M to stringResource(R.string.settings_timeout_1m),
                                SecurityPrefsState.AUTO_LOCK_5M to stringResource(R.string.settings_timeout_5m),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                options.forEach { (seconds, label) ->
                                    val selected = uiState.autoLockTimeoutSeconds == seconds
                                    Surface(
                                        shape = RoundedCornerShape(VaultCornerRadius),
                                        color = if (selected) colors.accent else colors.surfaceRaised,
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected) colors.accent else colors.border,
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .clip(RoundedCornerShape(VaultCornerRadius))
                                            .clickable(role = Role.RadioButton) {
                                                onSelectAutoLockTimeout(seconds)
                                            }
                                            .testTag("settings_autolock_${seconds}s"),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = if (selected) colors.onAccent else colors.textPrimary,
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = stringResource(R.string.settings_autolock_sub),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = stringResource(R.string.settings_section_migration).uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )

                    SettingsActionRow(
                        icon = Icons.Outlined.Description,
                        title = stringResource(R.string.settings_import_notes_title),
                        subtitle = stringResource(R.string.settings_import_notes_sub),
                        onClick = onOpenImportNotes,
                        testTagName = "settings_import_notes_row",
                    )

                    Spacer(modifier = Modifier.height(24.dp))

                    Text(
                        text = stringResource(
                            R.string.settings_version_format,
                            BuildConfig.VERSION_NAME,
                            BuildConfig.VERSION_CODE,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 16.dp)
                            .testTag("settings_version_text"),
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    testTagName: String,
) {
    val colors = VaultTheme.colors
    Surface(
        shape = RoundedCornerShape(VaultCornerRadius),
        color = colors.surface,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(VaultCornerRadius))
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(testTagName),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.textMuted,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChangeMasterPasswordSheet(
    isBusy: Boolean,
    serverError: String?,
    evaluateStrength: (String) -> PasswordStrength,
    onClearError: () -> Unit,
    onDismiss: () -> Unit,
    onSubmit: (current: String, newPassword: String) -> Unit,
) {
    val colors = VaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var current by rememberSaveable { mutableStateOf("") }
    var newPassword by rememberSaveable { mutableStateOf("") }
    var confirm by rememberSaveable { mutableStateOf("") }
    var showCurrent by rememberSaveable { mutableStateOf(false) }
    var showNew by rememberSaveable { mutableStateOf(false) }
    var showConfirm by rememberSaveable { mutableStateOf(false) }
    var localError by rememberSaveable { mutableStateOf<String?>(null) }

    val minLenError = stringResource(R.string.setup_master_min_length_error)
    val mismatchError = stringResource(R.string.setup_master_mismatch_error)

    ModalBottomSheet(
        onDismissRequest = { if (!isBusy) onDismiss() },
        sheetState = sheetState,
        containerColor = colors.surface,
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.border) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_change_master),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.textPrimary,
            )
            Spacer(modifier = Modifier.height(18.dp))

            VaultTextField(
                value = current,
                onValueChange = {
                    current = it
                    onClearError()
                    localError = null
                },
                label = stringResource(R.string.settings_current_master_label),
                isMonospace = true,
                isPassword = true,
                passwordVisible = showCurrent,
                onTogglePasswordVisibility = { showCurrent = !showCurrent },
                enabled = !isBusy,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Next,
                    autoCorrectEnabled = false,
                ),
                testTagName = "settings_current_master_input",
            )

            Spacer(modifier = Modifier.height(16.dp))

            VaultTextField(
                value = newPassword,
                onValueChange = {
                    newPassword = it
                    localError = null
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
                testTagName = "settings_new_master_input",
            )

            if (newPassword.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                PasswordStrengthHint(strength = evaluateStrength(newPassword))
            }

            Spacer(modifier = Modifier.height(16.dp))

            VaultTextField(
                value = confirm,
                onValueChange = {
                    confirm = it
                    localError = null
                },
                label = stringResource(R.string.settings_confirm_new_master_label),
                isMonospace = true,
                isPassword = true,
                passwordVisible = showConfirm,
                onTogglePasswordVisibility = { showConfirm = !showConfirm },
                isError = localError != null || serverError != null,
                supportingText = localError ?: serverError,
                enabled = !isBusy,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                    autoCorrectEnabled = false,
                ),
                testTagName = "settings_confirm_new_master_input",
            )

            Spacer(modifier = Modifier.height(22.dp))

            VaultPrimaryButton(
                text = stringResource(R.string.action_save),
                enabled = current.isNotEmpty() &&
                    newPassword.length >= PasswordSecurityHelper.MIN_MASTER_PASSWORD_LENGTH &&
                    confirm.isNotEmpty(),
                loading = isBusy,
                onClick = {
                    when {
                        newPassword.length < PasswordSecurityHelper.MIN_MASTER_PASSWORD_LENGTH -> {
                            localError = minLenError
                        }
                        newPassword != confirm -> {
                            localError = mismatchError
                        }
                        else -> {
                            localError = null
                            onSubmit(current, newPassword)
                        }
                    }
                },
                testTagName = "settings_save_master_button",
            )
        }
    }
}

private enum class ChangePinStep {
    VERIFY_MASTER,
    ENTER_NEW_PIN,
    CONFIRM_NEW_PIN,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChangeRecoveryPinSheet(
    isBusy: Boolean,
    serverError: String?,
    onClearError: () -> Unit,
    onDismiss: () -> Unit,
    onSubmit: (currentMaster: String, newPin: String) -> Unit,
) {
    val colors = VaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var step by rememberSaveable { mutableStateOf(ChangePinStep.VERIFY_MASTER) }
    var currentMaster by rememberSaveable { mutableStateOf("") }
    var showCurrent by rememberSaveable { mutableStateOf(false) }
    var newPin by rememberSaveable { mutableStateOf("") }
    var confirmPin by rememberSaveable { mutableStateOf("") }
    var localError by rememberSaveable { mutableStateOf<String?>(null) }

    val mismatchError = stringResource(R.string.setup_pin_mismatch_error)

    // If the server rejected the master password, jump back to Step 1 so the user can fix it.
    LaunchedEffect(serverError) {
        if (serverError != null) {
            step = ChangePinStep.VERIFY_MASTER
            newPin = ""
            confirmPin = ""
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!isBusy) onDismiss() },
        sheetState = sheetState,
        containerColor = colors.surface,
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.border) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
        ) {
            when (step) {
                ChangePinStep.VERIFY_MASTER -> {
                    Text(
                        text = stringResource(R.string.settings_change_pin),
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Enter your current master password to create a new hardware-backed recovery PIN.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                    Spacer(modifier = Modifier.height(18.dp))

                    VaultTextField(
                        value = currentMaster,
                        onValueChange = {
                            currentMaster = it
                            onClearError()
                            localError = null
                        },
                        label = stringResource(R.string.settings_current_master_label),
                        isMonospace = true,
                        isPassword = true,
                        passwordVisible = showCurrent,
                        onTogglePasswordVisibility = { showCurrent = !showCurrent },
                        isError = serverError != null,
                        supportingText = serverError,
                        enabled = !isBusy,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                            autoCorrectEnabled = false,
                        ),
                        testTagName = "settings_pin_current_master_input",
                    )

                    Spacer(modifier = Modifier.height(22.dp))

                    VaultPrimaryButton(
                        text = stringResource(R.string.action_continue),
                        enabled = currentMaster.isNotEmpty(),
                        loading = isBusy,
                        onClick = {
                            newPin = ""
                            confirmPin = ""
                            localError = null
                            step = ChangePinStep.ENTER_NEW_PIN
                        },
                        testTagName = "settings_pin_continue_button",
                    )
                }

                ChangePinStep.ENTER_NEW_PIN, ChangePinStep.CONFIRM_NEW_PIN -> {
                    val isConfirm = step == ChangePinStep.CONFIRM_NEW_PIN
                    val active = if (isConfirm) confirmPin else newPin

                    Text(
                        text = stringResource(
                            if (isConfirm) R.string.setup_pin_confirm_title else R.string.setup_pin_title,
                        ),
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary,
                    )
                    Spacer(modifier = Modifier.height(18.dp))

                    PinSixBoxRow(
                        pinLength = active.length,
                        isError = localError != null,
                        enabled = !isBusy,
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    if (localError != null) {
                        Text(
                            text = localError!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.danger,
                        )
                    } else if (isBusy) {
                        Text(
                            text = stringResource(R.string.setup_creating_vault),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.accent,
                        )
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    VaultNumericKeypad(
                        enabled = !isBusy,
                        onDigit = { digit ->
                            localError = null
                            if (!isConfirm) {
                                if (newPin.length < 6) {
                                    val next = newPin + digit
                                    newPin = next
                                    if (next.length == 6) {
                                        confirmPin = ""
                                        step = ChangePinStep.CONFIRM_NEW_PIN
                                    }
                                }
                            } else {
                                if (confirmPin.length < 6) {
                                    val next = confirmPin + digit
                                    confirmPin = next
                                    if (next.length == 6) {
                                        if (next == newPin) {
                                            onSubmit(currentMaster, next)
                                        } else {
                                            localError = mismatchError
                                            newPin = ""
                                            confirmPin = ""
                                            step = ChangePinStep.ENTER_NEW_PIN
                                        }
                                    }
                                }
                            }
                        },
                        onBackspace = {
                            if (!isConfirm && newPin.isNotEmpty()) {
                                newPin = newPin.dropLast(1)
                            } else if (isConfirm && confirmPin.isNotEmpty()) {
                                confirmPin = confirmPin.dropLast(1)
                            }
                        },
                        onClear = {
                            if (!isConfirm) newPin = "" else confirmPin = ""
                        },
                    )
                }
            }
        }
    }
}
