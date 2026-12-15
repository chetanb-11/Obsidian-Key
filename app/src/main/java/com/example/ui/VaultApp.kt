package com.example.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.delay
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.R
import com.example.core.importnotes.VolatileShareBuffer
import com.example.core.security.BiometricPromptHelper
import com.example.core.security.BiometricPromptOutcome
import com.example.domain.model.EntryPasswordHealth
import com.example.domain.model.VaultEntry
import com.example.ui.auth.AuthEvent
import com.example.ui.auth.AuthViewModel
import com.example.ui.auth.ForcedMasterResetScreen
import com.example.ui.auth.RecoveryPinScreen
import com.example.ui.auth.SetupScreen
import com.example.ui.auth.UnlockScreen
import com.example.ui.importnotes.ImportNotesScreen
import com.example.ui.importnotes.ImportNotesViewModel
import com.example.ui.settings.SettingsScreen
import com.example.ui.settings.SettingsViewModel
import com.example.ui.theme.VaultTheme
import com.example.ui.vault.AddEditEntrySheet
import com.example.ui.vault.EntryDetailScreen
import com.example.ui.vault.VaultListScreen
import com.example.ui.vault.VaultUiMessage
import com.example.ui.vault.VaultViewModel
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope

private const val ROUTE_VAULT_LIST = "vault_list"
private const val ROUTE_ENTRY_DETAIL = "entry_detail/{entryId}"
private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_IMPORT_NOTES = "import_notes"

private enum class RootAuthStage {
    LOADING,
    SETUP,
    LOCKED,
    FORCED_MASTER_RESET,
    UNLOCKED,
}

@Composable
fun VaultApp(
    volatileShareBuffer: VolatileShareBuffer,
    authViewModel: AuthViewModel = hiltViewModel(),
) {
    val authState by authViewModel.uiState.collectAsStateWithLifecycle()
    val pendingSharedNote by volatileShareBuffer.pendingNote.collectAsStateWithLifecycle()
    val activity = LocalContext.current as? FragmentActivity
    var showRecoveryPin by rememberSaveable { mutableStateOf(false) }

    val bioPromptTitle = stringResource(R.string.biometric_prompt_unlock_title)
    val bioPromptSubtitle = stringResource(R.string.biometric_prompt_unlock_subtitle)
    val bioPromptNegative = stringResource(R.string.biometric_prompt_negative_master)

    // Handle one-shot auth events: 3-attempt redirect to Recovery PIN and BiometricPrompt launch.
    LaunchedEffect(authViewModel, activity) {
        authViewModel.events.collect { event ->
            when (event) {
                AuthEvent.RedirectToRecoveryPin -> showRecoveryPin = true
                is AuthEvent.LaunchBiometricUnlock -> {
                    if (activity == null) {
                        authViewModel.onBiometricPromptFailed()
                    } else {
                        BiometricPromptHelper.authenticateWithCrypto(
                            activity = activity,
                            title = bioPromptTitle,
                            subtitle = bioPromptSubtitle,
                            negativeButtonText = bioPromptNegative,
                            cipher = event.cipher,
                            onResult = { outcome ->
                                when (outcome) {
                                    is BiometricPromptOutcome.Authenticated ->
                                        authViewModel.onBiometricAuthenticated(outcome.cipher)
                                    BiometricPromptOutcome.UserCancelled -> Unit
                                    is BiometricPromptOutcome.Failed ->
                                        authViewModel.onBiometricPromptFailed()
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    // Reset recovery screen state whenever the vault unlocks.
    LaunchedEffect(authState.isUnlocked) {
        if (authState.isUnlocked) {
            showRecoveryPin = false
        }
    }

    val stage = when {
        authState.startupError != null -> RootAuthStage.LOADING
        !authState.isMetaLoaded -> RootAuthStage.LOADING
        !authState.isVaultInitialized -> RootAuthStage.SETUP
        !authState.isUnlocked -> RootAuthStage.LOCKED
        authState.mustResetMasterPassword -> RootAuthStage.FORCED_MASTER_RESET
        else -> RootAuthStage.UNLOCKED
    }

    // Single subtle unlock animation (< 300ms): 240ms fade + slight settle into unlocked vault.
    AnimatedContent(
        targetState = stage,
        transitionSpec = {
            if (targetState == RootAuthStage.UNLOCKED && initialState != RootAuthStage.UNLOCKED) {
                (fadeIn(animationSpec = tween(240)) +
                    scaleIn(initialScale = 0.985f, animationSpec = tween(240)))
                    .togetherWith(fadeOut(animationSpec = tween(160)))
            } else {
                fadeIn(animationSpec = tween(150)).togetherWith(fadeOut(animationSpec = tween(120)))
            }
        },
        label = "vault_root_transition",
    ) { currentStage ->
        when (currentStage) {
            RootAuthStage.LOADING -> {
                StartupLoadingOrErrorScreen(
                    startupError = authState.startupError,
                )
            }

            RootAuthStage.SETUP -> {
                SetupScreen(
                    isBusy = authState.isBusy,
                    errorText = authState.pinError ?: authState.masterError,
                    evaluateStrength = authViewModel::evaluateStrength,
                    onCompleteSetup = authViewModel::completeFirstTimeSetup,
                )
            }

            RootAuthStage.LOCKED -> {
                if (showRecoveryPin) {
                    RecoveryPinScreen(
                        uiState = authState,
                        onSubmitPin = authViewModel::submitRecoveryPin,
                        onClearError = authViewModel::clearPinError,
                        onBackToMasterPassword = {
                            authViewModel.clearPinError()
                            showRecoveryPin = false
                        },
                    )
                } else {
                    UnlockScreen(
                        uiState = authState,
                        hasPendingSharedNote = pendingSharedNote != null,
                        onDismissPendingShare = volatileShareBuffer::clear,
                        onUnlock = authViewModel::submitMasterPassword,
                        onRequestBiometricUnlock = authViewModel::requestBiometricUnlock,
                        onClearError = authViewModel::clearMasterError,
                        onOpenRecoveryPin = {
                            authViewModel.clearMasterError()
                            showRecoveryPin = true
                        },
                    )
                }
            }

            RootAuthStage.FORCED_MASTER_RESET -> {
                ForcedMasterResetScreen(
                    isBusy = authState.isBusy,
                    serverError = authState.masterError,
                    evaluateStrength = authViewModel::evaluateStrength,
                    onSaveNewMasterPassword = authViewModel::completeForcedMasterReset,
                    onCancelAndLock = authViewModel::cancelForcedMasterReset,
                )
            }

            RootAuthStage.UNLOCKED -> {
                UnlockedVaultHost(volatileShareBuffer = volatileShareBuffer)
            }
        }
    }
}

@Composable
private fun UnlockedVaultHost(
    volatileShareBuffer: VolatileShareBuffer,
    vaultViewModel: VaultViewModel = hiltViewModel(),
) {
    val navController = rememberNavController()
    val vaultState by vaultViewModel.uiState.collectAsStateWithLifecycle()
    val pendingSharedNote by volatileShareBuffer.pendingNote.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    var sheetVisible by remember { mutableStateOf(false) }
    var editingEntry by remember { mutableStateOf<VaultEntry?>(null) }
    var initialGeneratedPassword by remember { mutableStateOf("") }
    var clipboardUrlOffer by remember { mutableStateOf<String?>(null) }

    val copiedClearsMsg = stringResource(R.string.snackbar_copied_clears)
    val usernameCopiedMsg = stringResource(R.string.snackbar_username_copied)
    val urlCopiedMsg = stringResource(R.string.snackbar_url_copied)
    val entryDeletedMsg = stringResource(R.string.snackbar_entry_deleted)
    val importedOneMsg = stringResource(R.string.import_saved_one)
    val context = LocalContext.current

    fun navigateBackToVaultList() {
        navController.popBackStack(ROUTE_VAULT_LIST, inclusive = false)
    }

    // If a note was shared via ACTION_SEND (either while locked or while already unlocked),
    // automatically open the Import preview screen once unlocked.
    LaunchedEffect(pendingSharedNote) {
        if (pendingSharedNote != null) {
            navController.navigate(ROUTE_IMPORT_NOTES) {
                launchSingleTop = true
            }
        }
    }

    LaunchedEffect(vaultViewModel) {
        vaultViewModel.messages.collect { msg ->
            when (msg) {
                VaultUiMessage.PasswordCopiedClearsIn30s -> {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(copiedClearsMsg)
                }
                VaultUiMessage.UsernameCopied -> {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(usernameCopiedMsg)
                }
                VaultUiMessage.UrlCopied -> {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(urlCopiedMsg)
                }
                VaultUiMessage.EntryDeleted -> {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = entryDeletedMsg,
                        duration = SnackbarDuration.Short,
                    )
                }
                VaultUiMessage.EntrySaved -> Unit
            }
        }
    }

    fun openAddSheet() {
        editingEntry = null
        initialGeneratedPassword = vaultViewModel.generateStrongPassword()
        clipboardUrlOffer = vaultViewModel.readClipboardUrl()
        sheetVisible = true
    }

    fun openEditSheet(entry: VaultEntry) {
        editingEntry = entry
        initialGeneratedPassword = entry.password
        clipboardUrlOffer = if (entry.url.isBlank()) vaultViewModel.readClipboardUrl() else null
        sheetVisible = true
    }

    NavHost(
        navController = navController,
        startDestination = ROUTE_VAULT_LIST,
    ) {
        composable(ROUTE_VAULT_LIST) {
            VaultListScreen(
                uiState = vaultState,
                snackbarHostState = snackbarHostState,
                onSearchChange = vaultViewModel::updateSearchQuery,
                onClearSearch = vaultViewModel::clearSearch,
                onEntryClick = { entryId ->
                    navController.navigate("entry_detail/$entryId")
                },
                onCopyPassword = vaultViewModel::copyPassword,
                onAddClick = { openAddSheet() },
                onOpenSettings = { navController.navigate(ROUTE_SETTINGS) },
                onLockClick = vaultViewModel::lockVault,
            )
        }

        composable(
            route = ROUTE_ENTRY_DETAIL,
            arguments = listOf(navArgument("entryId") { type = NavType.StringType }),
        ) { backStackEntry ->
            val entryId = backStackEntry.arguments?.getString("entryId") ?: ""
            val entry = vaultState.entriesById[entryId]
            val health = vaultState.healthByEntryId[entryId] ?: EntryPasswordHealth()
            EntryDetailScreen(
                entry = entry,
                health = health,
                snackbarHostState = snackbarHostState,
                onBack = { navigateBackToVaultList() },
                onEdit = { openEditSheet(it) },
                onToggleFavourite = vaultViewModel::toggleFavourite,
                onDelete = { id ->
                    vaultViewModel.deleteEntry(id) {
                        navigateBackToVaultList()
                    }
                },
                onCopyUsername = vaultViewModel::copyUsername,
                onCopyPassword = vaultViewModel::copyPassword,
                onCopyUrl = vaultViewModel::copyUrl,
            )
        }

        composable(ROUTE_SETTINGS) {
            val settingsViewModel: SettingsViewModel = hiltViewModel()
            val settingsState by settingsViewModel.uiState.collectAsStateWithLifecycle()
            SettingsScreen(
                uiState = settingsState,
                events = settingsViewModel.events,
                evaluateStrength = settingsViewModel::evaluateStrength,
                onBack = { navController.popBackStack() },
                onSelectAutoLockTimeout = settingsViewModel::setAutoLockTimeoutSeconds,
                onRequestEnableBiometric = settingsViewModel::requestEnableBiometric,
                onCompleteBiometricEnrollment = settingsViewModel::completeBiometricEnrollment,
                onCancelBiometricEnrollment = settingsViewModel::cancelBiometricEnrollment,
                onDisableBiometric = settingsViewModel::disableBiometricUnlock,
                onChangeMasterPassword = settingsViewModel::changeMasterPassword,
                onChangeRecoveryPin = settingsViewModel::changeRecoveryPin,
                onOpenImportNotes = { navController.navigate(ROUTE_IMPORT_NOTES) },
                onClearError = settingsViewModel::clearError,
            )
        }

        composable(ROUTE_IMPORT_NOTES) {
            val importViewModel: ImportNotesViewModel = hiltViewModel()
            val importState by importViewModel.uiState.collectAsStateWithLifecycle()
            ImportNotesScreen(
                uiState = importState,
                events = importViewModel.events,
                onBack = {
                    importViewModel.clearAndDiscard()
                    navController.popBackStack()
                },
                onNoteTitleChange = importViewModel::updateNoteTitleInput,
                onRawTextChange = importViewModel::updateRawTextInput,
                onClearPaste = importViewModel::clearPasteInputs,
                onParse = importViewModel::parseCurrentInput,
                onReturnToPaste = importViewModel::returnToPasteMode,
                onToggleSelectAll = importViewModel::toggleSelectAll,
                onToggleDraftSelected = importViewModel::toggleDraftSelected,
                onDraftTitleChange = importViewModel::updateDraftTitle,
                onDraftUsernameChange = importViewModel::updateDraftUsername,
                onDraftPasswordChange = importViewModel::updateDraftPassword,
                onDraftUrlChange = importViewModel::updateDraftUrl,
                onDraftNotesChange = importViewModel::updateDraftNotes,
                onToggleDraftPasswordVisible = importViewModel::toggleDraftPasswordVisible,
                onToggleDraftDetailsExpanded = importViewModel::toggleDraftDetailsExpanded,
                onSaveAll = importViewModel::saveSelectedEntries,
                onSavedComplete = { savedCount ->
                    navController.popBackStack(ROUTE_VAULT_LIST, inclusive = false)
                    val message = if (savedCount == 1) {
                        importedOneMsg
                    } else {
                        context.getString(R.string.import_saved_plural, savedCount)
                    }
                    coroutineScope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar(message)
                    }
                },
            )
        }
    }

    if (sheetVisible) {
        AddEditEntrySheet(
            editingEntry = editingEntry,
            initialGeneratedPassword = initialGeneratedPassword,
            clipboardUrl = clipboardUrlOffer,
            evaluateHealth = vaultViewModel::evaluateDraftPasswordHealth,
            onGeneratePassword = vaultViewModel::generateStrongPassword,
            onDismiss = { sheetVisible = false },
            onSave = { id, title, username, password, url, notes, favourite ->
                vaultViewModel.saveEntry(
                    existingId = id,
                    title = title,
                    username = username,
                    password = password,
                    url = url,
                    notes = notes,
                    favourite = favourite,
                    onSaved = { sheetVisible = false },
                )
            },
        )
    }
}

@Composable
private fun StartupLoadingOrErrorScreen(
    startupError: String?,
) {
    val colors = VaultTheme.colors
    var timedOut by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        delay(5_000L)
        timedOut = true
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (timedOut || startupError != null) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.surface,
                border = BorderStroke(1.dp, colors.danger.copy(alpha = 0.6f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("startup_error_card"),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Unable to initialize Vault",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.danger,
                    )
                    Text(
                        text = startupError
                            ?: "Initialization timed out after 5 seconds while loading local vault storage.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        modifier = Modifier.testTag("startup_error_message"),
                    )
                }
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator(
                    color = colors.accent,
                    strokeWidth = 2.5.dp,
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "Loading Vault...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }
        }
    }
}
