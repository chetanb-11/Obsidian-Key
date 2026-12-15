package com.example.ui.locked

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.example.R
import com.example.core.security.BiometricPromptHelper
import com.example.core.security.BiometricPromptOutcome
import com.example.core.security.StrongBiometricAvailability
import com.example.domain.model.VaultEntry
import com.example.ui.components.PinSixBoxRow
import com.example.ui.components.VaultCornerRadius
import com.example.ui.components.VaultNumericKeypad
import com.example.ui.components.VaultPrimaryButton
import com.example.ui.components.VaultTextField
import com.example.ui.motion.HapticsHelper
import com.example.ui.motion.Motion
import com.example.ui.motion.horizontalShake
import com.example.ui.motion.rememberReducedMotion
import com.example.ui.motion.rememberTransientErrorHighlight
import com.example.ui.theme.VaultTheme
import com.example.ui.vault.EntryLockConfirmDialog
import com.example.ui.vault.EntryLongPressActionSheet
import com.example.ui.vault.VaultEmptyState
import com.example.ui.vault.VaultEntryRow
import com.example.ui.vault.VaultListItem
import com.example.ui.vault.VaultSectionHeader
import com.example.ui.vault.VaultTitleGroupCard
import kotlinx.coroutines.flow.SharedFlow
import javax.crypto.Cipher

@Composable
fun LockedEntriesScreen(
    uiState: LockedEntriesUiState,
    events: SharedFlow<LockedEntriesEvent>,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onSubmitRecoveryPin: (String) -> Unit,
    onSubmitMasterPassword: (String) -> Unit,
    onRequestBiometricUnlock: () -> Unit,
    onBiometricAuthenticated: (Cipher) -> Unit,
    onBiometricPromptFailed: () -> Unit,
    onClearErrors: () -> Unit,
    onSetAllowBiometricForLocked: (Boolean) -> Unit,
    onSearchChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    onToggleGroupExpanded: (String) -> Unit,
    onEntryClick: (String) -> Unit,
    onCopyPassword: (String) -> Unit,
    onUnlockEntry: (String) -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val biometricAvailability = remember(context) {
        BiometricPromptHelper.checkStrongBiometricAvailability(context)
    }

    val promptTitle = stringResource(R.string.locked_biometric_prompt_title)
    val promptSubtitle = stringResource(R.string.locked_biometric_prompt_subtitle)
    val promptNegative = if (uiState.useMasterPasswordFallback) {
        stringResource(R.string.biometric_prompt_negative_master)
    } else {
        stringResource(R.string.locked_biometric_negative_pin)
    }

    BackHandler(enabled = !uiState.isBusy) {
        onBack()
    }

    LaunchedEffect(events, activity, promptNegative) {
        events.collect { event ->
            when (event) {
                is LockedEntriesEvent.LaunchBiometricPrompt -> {
                    if (activity == null) {
                        onBiometricPromptFailed()
                    } else {
                        BiometricPromptHelper.authenticateWithCrypto(
                            activity = activity,
                            title = promptTitle,
                            subtitle = promptSubtitle,
                            negativeButtonText = promptNegative,
                            cipher = event.cipher,
                            onResult = { outcome ->
                                when (outcome) {
                                    is BiometricPromptOutcome.Authenticated ->
                                        onBiometricAuthenticated(outcome.cipher)
                                    BiometricPromptOutcome.UserCancelled -> Unit
                                    is BiometricPromptOutcome.Failed ->
                                        onBiometricPromptFailed()
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    val view = LocalView.current
    val density = LocalDensity.current
    val reducedMotion = rememberReducedMotion()
    var wasHiddenUnlocked by remember { mutableStateOf(uiState.isHiddenAreaUnlocked) }
    LaunchedEffect(uiState.isHiddenAreaUnlocked) {
        if (uiState.isHiddenAreaUnlocked && !wasHiddenUnlocked) {
            HapticsHelper.confirm(view)
        }
        wasHiddenUnlocked = uiState.isHiddenAreaUnlocked
    }

    AnimatedContent(
        targetState = uiState.isHiddenAreaUnlocked,
        transitionSpec = {
            if (targetState) {
                val slideOffsetPx = with(density) { Motion.UnlockSlideOffsetDp.roundToPx() }
                (fadeIn(Motion.tweenSpec(Motion.UnlockEnterMs, reducedMotion)) +
                    slideInVertically(
                        animationSpec = Motion.tweenSpec(Motion.UnlockEnterMs, reducedMotion),
                        initialOffsetY = { slideOffsetPx },
                    )).togetherWith(
                    fadeOut(Motion.tweenSpec(Motion.FastMs, reducedMotion, Motion.StandardEasing)),
                )
            } else {
                fadeIn(Motion.tweenSpec(Motion.LockFadeMs, reducedMotion, Motion.StandardEasing))
                    .togetherWith(
                        fadeOut(Motion.tweenSpec(Motion.LockFadeMs, reducedMotion, Motion.StandardEasing)),
                    )
            }
        },
        label = "locked_area_transition",
    ) { unlocked ->
        if (!unlocked) {
            LockedEntriesGateContent(
                uiState = uiState,
                biometricAvailable = biometricAvailability == StrongBiometricAvailability.AVAILABLE,
                onBack = onBack,
                onSubmitRecoveryPin = onSubmitRecoveryPin,
                onSubmitMasterPassword = onSubmitMasterPassword,
                onRequestBiometricUnlock = onRequestBiometricUnlock,
                onClearErrors = onClearErrors,
            )
        } else {
            LockedEntriesListContent(
                uiState = uiState,
                snackbarHostState = snackbarHostState,
                onBack = onBack,
                onSetAllowBiometricForLocked = onSetAllowBiometricForLocked,
                onSearchChange = onSearchChange,
                onClearSearch = onClearSearch,
                onToggleGroupExpanded = onToggleGroupExpanded,
                onEntryClick = onEntryClick,
                onCopyPassword = onCopyPassword,
                onUnlockEntry = onUnlockEntry,
            )
        }
    }
}

@Composable
private fun LockedEntriesGateContent(
    uiState: LockedEntriesUiState,
    biometricAvailable: Boolean,
    onBack: () -> Unit,
    onSubmitRecoveryPin: (String) -> Unit,
    onSubmitMasterPassword: (String) -> Unit,
    onRequestBiometricUnlock: () -> Unit,
    onClearErrors: () -> Unit,
) {
    val colors = VaultTheme.colors
    val view = LocalView.current
    val reducedMotion = rememberReducedMotion()
    var pin by rememberSaveable { mutableStateOf("") }
    var masterPassword by rememberSaveable { mutableStateOf("") }
    var showMasterPassword by rememberSaveable { mutableStateOf(false) }

    var lastHandledPinNonce by remember { mutableIntStateOf(uiState.pinErrorNonce) }
    var pinShakeTrigger by remember { mutableIntStateOf(0) }
    LaunchedEffect(uiState.pinErrorNonce) {
        if (uiState.pinErrorNonce > lastHandledPinNonce) {
            lastHandledPinNonce = uiState.pinErrorNonce
            pinShakeTrigger += 1
            HapticsHelper.reject(view)
        }
    }
    val pinErrorHighlightActive = rememberTransientErrorHighlight(
        errorTrigger = pinShakeTrigger,
        isErrorPresent = uiState.pinError != null || uiState.pinLockoutRemainingSeconds > 0L,
    )

    var lastHandledMasterNonce by remember { mutableIntStateOf(uiState.masterErrorNonce) }
    var masterShakeTrigger by remember { mutableIntStateOf(0) }
    LaunchedEffect(uiState.masterErrorNonce) {
        if (uiState.masterErrorNonce > lastHandledMasterNonce) {
            lastHandledMasterNonce = uiState.masterErrorNonce
            masterShakeTrigger += 1
            HapticsHelper.reject(view)
        }
    }
    val masterErrorHighlightActive = rememberTransientErrorHighlight(
        errorTrigger = masterShakeTrigger,
        isErrorPresent = uiState.masterError != null,
    )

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
                .padding(innerPadding)
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 500.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = onBack,
                        enabled = !uiState.isBusy,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("locked_gate_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            tint = colors.textSecondary,
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.locked_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary,
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                if (uiState.useMasterPasswordFallback) {
                    // Fallback to master password when recovery PIN is erased or unavailable
                    Text(
                        text = stringResource(R.string.locked_gate_master_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        modifier = Modifier.testTag("locked_gate_master_subtitle"),
                    )

                    Spacer(modifier = Modifier.height(22.dp))

                    VaultTextField(
                        value = masterPassword,
                        onValueChange = {
                            masterPassword = it
                            if (uiState.masterError != null) onClearErrors()
                        },
                        label = stringResource(R.string.setup_master_field_label),
                        isMonospace = true,
                        isPassword = true,
                        passwordVisible = showMasterPassword,
                        onTogglePasswordVisibility = { showMasterPassword = !showMasterPassword },
                        isError = masterErrorHighlightActive,
                        supportingText = uiState.masterError,
                        enabled = !uiState.isBusy,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                            autoCorrectEnabled = false,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (masterPassword.isNotEmpty() && !uiState.isBusy) {
                                    onSubmitMasterPassword(masterPassword)
                                }
                            },
                        ),
                        modifier = Modifier.horizontalShake(
                            triggerKey = masterShakeTrigger,
                            reducedMotion = reducedMotion,
                        ),
                        testTagName = "locked_gate_master_input",
                    )

                    Spacer(modifier = Modifier.height(18.dp))

                    VaultPrimaryButton(
                        text = stringResource(R.string.unlock_button),
                        enabled = masterPassword.isNotEmpty(),
                        loading = uiState.isBusy,
                        onClick = { onSubmitMasterPassword(masterPassword) },
                        testTagName = "locked_gate_master_submit",
                    )
                } else {
                    val isLockedOut = uiState.pinLockoutRemainingSeconds > 0L
                    val isLastAttempt = uiState.pinAttemptsRemaining == 1
                    val keypadEnabled = !uiState.isBusy && !isLockedOut

                    Text(
                        text = stringResource(R.string.locked_gate_pin_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )

                    Spacer(modifier = Modifier.height(22.dp))

                    PinSixBoxRow(
                        pinLength = pin.length,
                        isError = pinErrorHighlightActive,
                        enabled = keypadEnabled,
                        modifier = Modifier.horizontalShake(
                            triggerKey = pinShakeTrigger,
                            reducedMotion = reducedMotion,
                        ),
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    val attemptsText = if (isLastAttempt) {
                        stringResource(R.string.locked_gate_attempts_left_one)
                    } else {
                        stringResource(
                            R.string.locked_gate_attempts_left_plural,
                            uiState.pinAttemptsRemaining,
                        )
                    }
                    Text(
                        text = attemptsText,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isLastAttempt) colors.danger else colors.textSecondary,
                        modifier = Modifier.testTag("locked_gate_attempts_left_text"),
                    )

                    if (uiState.isBusy) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.recovery_verifying),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.accent,
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    if (isLockedOut) {
                        Surface(
                            shape = RoundedCornerShape(VaultCornerRadius),
                            color = colors.surface,
                            border = BorderStroke(1.dp, colors.danger.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("locked_gate_wait_banner"),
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
                        Spacer(modifier = Modifier.height(12.dp))
                    } else if (uiState.pinError != null) {
                        Text(
                            text = uiState.pinError,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.danger,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                    }

                    VaultNumericKeypad(
                        enabled = keypadEnabled,
                        onDigit = { digit ->
                            if (uiState.pinError != null) onClearErrors()
                            if (pin.length < 6) {
                                val next = pin + digit
                                pin = next
                                if (next.length == 6) {
                                    onSubmitRecoveryPin(next)
                                }
                            }
                        },
                        onBackspace = {
                            if (pin.isNotEmpty()) pin = pin.dropLast(1)
                        },
                        onClear = { pin = "" },
                    )
                }

                if (uiState.biometricNotice != null) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = uiState.biometricNotice,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.warning,
                    )
                }

                if (uiState.canUseBiometricForLocked && biometricAvailable) {
                    Spacer(modifier = Modifier.height(20.dp))
                    OutlinedButton(
                        onClick = onRequestBiometricUnlock,
                        enabled = !uiState.isBusy,
                        shape = RoundedCornerShape(VaultCornerRadius),
                        border = BorderStroke(1.dp, colors.border),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = colors.surface,
                            contentColor = colors.textPrimary,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("locked_gate_biometric_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Fingerprint,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.locked_gate_use_fingerprint),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun LockedEntriesListContent(
    uiState: LockedEntriesUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onSetAllowBiometricForLocked: (Boolean) -> Unit,
    onSearchChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    onToggleGroupExpanded: (String) -> Unit,
    onEntryClick: (String) -> Unit,
    onCopyPassword: (String) -> Unit,
    onUnlockEntry: (String) -> Unit,
) {
    val colors = VaultTheme.colors
    val reducedMotion = rememberReducedMotion()
    var showLockSettingsSheet by rememberSaveable { mutableStateOf(false) }
    var actionSheetEntry by remember { mutableStateOf<VaultEntry?>(null) }
    var confirmUnlockEntry by remember { mutableStateOf<VaultEntry?>(null) }

    if (showLockSettingsSheet) {
        LockSettingsBottomSheet(
            isBiometricEnabled = uiState.isBiometricEnabled,
            allowBiometricForLockedEntries = uiState.allowBiometricForLockedEntries,
            onToggleAllowBiometric = onSetAllowBiometricForLocked,
            onDismiss = { showLockSettingsSheet = false },
        )
    }

    actionSheetEntry?.let { entry ->
        EntryLongPressActionSheet(
            entry = entry,
            actionLabel = stringResource(R.string.action_unlock_entry),
            actionIcon = Icons.Outlined.LockOpen,
            actionTestTag = "locked_action_unlock_entry",
            onActionClick = {
                actionSheetEntry = null
                confirmUnlockEntry = entry
            },
            onDismiss = { actionSheetEntry = null },
        )
    }

    confirmUnlockEntry?.let { entry ->
        EntryLockConfirmDialog(
            title = stringResource(R.string.unlock_entry_dialog_title),
            body = stringResource(R.string.unlock_entry_dialog_body, entry.title),
            confirmLabel = stringResource(R.string.action_unlock_entry),
            confirmTestTag = "locked_confirm_unlock_entry_button",
            cancelTestTag = "locked_cancel_unlock_entry_button",
            onConfirm = {
                val targetId = entry.id
                confirmUnlockEntry = null
                onUnlockEntry(targetId)
            },
            onDismiss = { confirmUnlockEntry = null },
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
                    .widthIn(max = 640.dp),
            ) {
                // Top Header Bar (no + FAB; includes Lock settings button)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("locked_list_back_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = stringResource(R.string.action_back),
                                tint = colors.textSecondary,
                            )
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.locked_title),
                            style = MaterialTheme.typography.headlineMedium,
                            color = colors.textPrimary,
                        )
                    }

                    IconButton(
                        onClick = { showLockSettingsSheet = true },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("locked_settings_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = stringResource(R.string.locked_settings_title),
                            tint = colors.textSecondary,
                        )
                    }
                }

                // Search Bar
                OutlinedTextField(
                    value = uiState.searchQuery,
                    onValueChange = onSearchChange,
                    singleLine = true,
                    shape = RoundedCornerShape(VaultCornerRadius),
                    placeholder = {
                        Text(
                            text = stringResource(R.string.locked_search_placeholder),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textMuted,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            tint = colors.textSecondary,
                        )
                    },
                    trailingIcon = if (uiState.searchQuery.isNotEmpty()) {
                        {
                            IconButton(
                                onClick = onClearSearch,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("locked_search_clear"),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Clear search",
                                    tint = colors.textSecondary,
                                )
                            }
                        }
                    } else {
                        null
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = colors.surface,
                        unfocusedContainerColor = colors.surface,
                        focusedBorderColor = colors.accent,
                        unfocusedBorderColor = colors.border,
                        cursorColor = colors.accent,
                        focusedTextColor = colors.textPrimary,
                        unfocusedTextColor = colors.textPrimary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp)
                        .testTag("locked_search_input"),
                )

                // List or Empty State
                if (uiState.allLockedCount == 0) {
                    VaultEmptyState(
                        title = stringResource(R.string.locked_empty_title),
                        subtitle = stringResource(R.string.locked_empty_subtitle),
                    )
                } else if (uiState.groupedAllItems.isEmpty()) {
                    VaultEmptyState(
                        title = stringResource(R.string.vault_search_empty_title),
                        subtitle = stringResource(R.string.vault_search_empty_subtitle),
                    )
                } else {
                    val itemFadeInSpec = if (reducedMotion) {
                        null
                    } else {
                        Motion.tweenSpec<Float>(Motion.StandardMs, false, Motion.StandardEasing)
                    }
                    val itemPlacementSpec = if (reducedMotion) {
                        null
                    } else {
                        Motion.tweenSpec<IntOffset>(Motion.StandardMs, false)
                    }
                    val itemFadeOutSpec = if (reducedMotion) {
                        null
                    } else {
                        Motion.tweenSpec<Float>(Motion.FastMs, false, Motion.StandardEasing)
                    }

                    LazyColumn(
                        contentPadding = PaddingValues(
                            start = 20.dp,
                            end = 20.dp,
                            top = 12.dp,
                            bottom = 32.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("locked_entries_list"),
                    ) {
                        if (uiState.favourites.isNotEmpty()) {
                            item(key = "locked_section_favourites") {
                                VaultSectionHeader(
                                    text = stringResource(R.string.vault_section_favourites),
                                    modifier = Modifier
                                        .animateItem(
                                            fadeInSpec = itemFadeInSpec,
                                            placementSpec = itemPlacementSpec,
                                            fadeOutSpec = itemFadeOutSpec,
                                        )
                                        .padding(top = 4.dp, bottom = 4.dp),
                                )
                            }
                            items(
                                items = uiState.favourites,
                                key = { "locked_fav_${it.id}" },
                            ) { entry ->
                                VaultEntryRow(
                                    entry = entry,
                                    onClick = { onEntryClick(entry.id) },
                                    onLongClick = { actionSheetEntry = entry },
                                    onCopyPassword = { onCopyPassword(entry.password) },
                                    modifier = Modifier.animateItem(
                                        fadeInSpec = itemFadeInSpec,
                                        placementSpec = itemPlacementSpec,
                                        fadeOutSpec = itemFadeOutSpec,
                                    ),
                                    testTagPrefix = "locked_entry",
                                )
                            }
                            item(key = "locked_section_spacer") {
                                Spacer(
                                    modifier = Modifier
                                        .animateItem(
                                            fadeInSpec = itemFadeInSpec,
                                            placementSpec = itemPlacementSpec,
                                            fadeOutSpec = itemFadeOutSpec,
                                        )
                                        .height(12.dp),
                                )
                            }
                        }

                        item(key = "locked_section_all") {
                            VaultSectionHeader(
                                text = stringResource(R.string.vault_section_all),
                                modifier = Modifier
                                    .animateItem(
                                        fadeInSpec = itemFadeInSpec,
                                        placementSpec = itemPlacementSpec,
                                        fadeOutSpec = itemFadeOutSpec,
                                    )
                                    .padding(top = 4.dp, bottom = 4.dp),
                            )
                        }
                        items(
                            items = uiState.groupedAllItems,
                            key = { "locked_all_${it.stableKey}" },
                        ) { item ->
                            val itemModifier = Modifier.animateItem(
                                fadeInSpec = itemFadeInSpec,
                                placementSpec = itemPlacementSpec,
                                fadeOutSpec = itemFadeOutSpec,
                            )
                            when (item) {
                                is VaultListItem.Single -> {
                                    VaultEntryRow(
                                        entry = item.entry,
                                        onClick = { onEntryClick(item.entry.id) },
                                        onLongClick = { actionSheetEntry = item.entry },
                                        onCopyPassword = { onCopyPassword(item.entry.password) },
                                        modifier = itemModifier,
                                        testTagPrefix = "locked_entry",
                                    )
                                }
                                is VaultListItem.Group -> {
                                    VaultTitleGroupCard(
                                        group = item,
                                        expanded = item.normalizedKey in uiState.expandedGroupKeys,
                                        onToggleExpand = { onToggleGroupExpanded(item.normalizedKey) },
                                        onEntryClick = onEntryClick,
                                        onEntryLongClick = { entry -> actionSheetEntry = entry },
                                        onCopyPassword = onCopyPassword,
                                        modifier = itemModifier,
                                        testTagPrefix = "locked",
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LockSettingsBottomSheet(
    isBiometricEnabled: Boolean,
    allowBiometricForLockedEntries: Boolean,
    onToggleAllowBiometric: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = VaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val subtitle = when {
        !isBiometricEnabled -> stringResource(R.string.locked_settings_biometric_requires_main)
        allowBiometricForLockedEntries -> stringResource(R.string.locked_settings_biometric_sub_enabled)
        else -> stringResource(R.string.locked_settings_biometric_sub_disabled)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.border) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
        ) {
            Text(
                text = stringResource(R.string.locked_settings_title),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.textPrimary,
            )

            Spacer(modifier = Modifier.height(16.dp))

            Surface(
                shape = RoundedCornerShape(VaultCornerRadius),
                color = colors.surfaceRaised,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("locked_settings_biometric_row"),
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
                        tint = if (isBiometricEnabled) colors.accent else colors.textMuted,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.locked_settings_biometric_title),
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
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = isBiometricEnabled && allowBiometricForLockedEntries,
                        enabled = isBiometricEnabled,
                        onCheckedChange = onToggleAllowBiometric,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = colors.onAccent,
                            checkedTrackColor = colors.accent,
                            uncheckedThumbColor = colors.textSecondary,
                            uncheckedTrackColor = colors.surface,
                            uncheckedBorderColor = colors.border,
                            disabledUncheckedThumbColor = colors.textMuted,
                            disabledUncheckedTrackColor = colors.surface,
                            disabledUncheckedBorderColor = colors.border,
                        ),
                        modifier = Modifier.testTag("locked_settings_biometric_switch"),
                    )
                }
            }
        }
    }
}
