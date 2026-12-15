package com.example.ui.vault

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.EntryPasswordHealth
import com.example.domain.model.VaultEntry
import com.example.ui.components.VaultCornerRadius
import com.example.ui.components.VaultPrimaryButton
import com.example.ui.components.VaultTextField
import com.example.ui.motion.HapticsHelper
import com.example.ui.motion.Motion
import com.example.ui.motion.rememberReducedMotion
import com.example.ui.theme.VaultTheme
import kotlinx.coroutines.delay

/**
 * Add / Edit Password modal bottom sheet:
 * - Only 3 fields visible by default: Site or app, Username, Password.
 * - Pre-fills Password on creation with a random 20-char safe password + inline regenerate button.
 * - Offers one-tap paste chip when the clipboard contains an http(s) URL.
 * - Collapsed "More" section reveals URL and Notes.
 * - Inline amber warning when password is weak or reused.
 * - Big 52dp teal Save button triggers light haptic feedback on success.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddEditEntrySheet(
    editingEntry: VaultEntry?,
    initialGeneratedPassword: String,
    clipboardUrl: String?,
    evaluateHealth: (password: String, editingId: String?) -> EntryPasswordHealth,
    onGeneratePassword: () -> String,
    onDismiss: () -> Unit,
    onSave: (
        existingId: String?,
        title: String,
        username: String,
        password: String,
        url: String,
        notes: String,
        favourite: Boolean,
        onPersisted: () -> Unit,
    ) -> Unit,
) {
    val colors = VaultTheme.colors
    val view = LocalView.current
    val reducedMotion = rememberReducedMotion()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var title by rememberSaveable(editingEntry?.id) { mutableStateOf(editingEntry?.title ?: "") }
    var username by rememberSaveable(editingEntry?.id) { mutableStateOf(editingEntry?.username ?: "") }
    var password by rememberSaveable(editingEntry?.id) {
        mutableStateOf(editingEntry?.password ?: initialGeneratedPassword)
    }
    var url by rememberSaveable(editingEntry?.id) { mutableStateOf(editingEntry?.url ?: "") }
    var notes by rememberSaveable(editingEntry?.id) { mutableStateOf(editingEntry?.notes ?: "") }
    var passwordVisible by rememberSaveable(editingEntry?.id) { mutableStateOf(editingEntry == null) }
    var moreExpanded by rememberSaveable(editingEntry?.id) {
        mutableStateOf(
            editingEntry != null && (editingEntry.url.isNotBlank() || editingEntry.notes.isNotBlank()),
        )
    }
    var titleError by rememberSaveable { mutableStateOf<String?>(null) }
    var saveSucceeded by remember { mutableStateOf(false) }

    LaunchedEffect(saveSucceeded) {
        if (saveSucceeded) {
            if (!reducedMotion) {
                delay(Motion.SaveCheckHoldMs)
            }
            onDismiss()
        }
    }

    val passwordHealth = remember(password, editingEntry?.id) {
        evaluateHealth(password, editingEntry?.id)
    }

    val showClipboardUrlOffer = !clipboardUrl.isNullOrBlank() && url.isBlank()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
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
                text = stringResource(
                    if (editingEntry == null) R.string.sheet_add_title else R.string.sheet_edit_title,
                ),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.textPrimary,
            )

            Spacer(modifier = Modifier.height(20.dp))

            // 1. Site or app
            VaultTextField(
                value = title,
                onValueChange = {
                    title = it
                    titleError = null
                },
                label = stringResource(R.string.field_site_label),
                placeholder = stringResource(R.string.field_site_hint),
                isError = titleError != null,
                supportingText = titleError,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                testTagName = "sheet_site_input",
            )

            Spacer(modifier = Modifier.height(16.dp))

            // 2. Username
            VaultTextField(
                value = username,
                onValueChange = { username = it },
                label = stringResource(R.string.field_username_label),
                placeholder = stringResource(R.string.field_username_hint),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Next,
                    autoCorrectEnabled = false,
                ),
                testTagName = "sheet_username_input",
            )

            Spacer(modifier = Modifier.height(16.dp))

            // 3. Password (monospace, show/hide, regenerate)
            VaultTextField(
                value = password,
                onValueChange = { password = it },
                label = stringResource(R.string.field_password_label),
                isMonospace = true,
                isPassword = true,
                passwordVisible = passwordVisible,
                onTogglePasswordVisibility = { passwordVisible = !passwordVisible },
                trailingExtra = {
                    IconButton(
                        onClick = { password = onGeneratePassword() },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("sheet_regenerate_password_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.action_regenerate_password),
                            tint = colors.accent,
                        )
                    }
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                    autoCorrectEnabled = false,
                ),
                testTagName = "sheet_password_input",
            )

            // Amber weak/reused warning (confirmed: shown on Detail & Add/Edit only)
            if (passwordHealth.hasWarning) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sheet_password_warning"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.WarningAmber,
                        contentDescription = null,
                        tint = colors.warning,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    val warningRes = when {
                        passwordHealth.isWeak && passwordHealth.isReused ->
                            R.string.warning_weak_and_reused_password
                        passwordHealth.isReused -> R.string.warning_reused_password
                        else -> R.string.warning_weak_password
                    }
                    Text(
                        text = stringResource(warningRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.warning,
                    )
                }
            }

            // Clipboard URL paste offer chip
            if (showClipboardUrlOffer && clipboardUrl != null) {
                Spacer(modifier = Modifier.height(14.dp))
                Surface(
                    shape = RoundedCornerShape(VaultCornerRadius),
                    color = colors.surfaceRaised,
                    border = BorderStroke(1.dp, colors.accent.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(VaultCornerRadius))
                        .clickable(role = Role.Button) {
                            url = clipboardUrl
                            moreExpanded = true
                        }
                        .testTag("sheet_paste_url_chip"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentPaste,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.sheet_paste_clipboard_url),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.accent,
                            )
                            Text(
                                text = clipboardUrl,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Collapsed "More" section toggle
            Surface(
                shape = RoundedCornerShape(VaultCornerRadius),
                color = colors.background,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(VaultCornerRadius))
                    .clickable(role = Role.Button) { moreExpanded = !moreExpanded }
                    .testTag("sheet_more_toggle"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(
                            if (moreExpanded) R.string.sheet_more_collapse else R.string.sheet_more_expand,
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textSecondary,
                    )
                    Icon(
                        imageVector = if (moreExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        tint = colors.textSecondary,
                    )
                }
            }

            AnimatedVisibility(
                visible = moreExpanded,
                enter = expandVertically(
                    animationSpec = Motion.tweenSpec(Motion.StandardMs, reducedMotion),
                ) + fadeIn(
                    animationSpec = Motion.tweenSpec(Motion.FastMs, reducedMotion, Motion.StandardEasing),
                ),
                exit = shrinkVertically(
                    animationSpec = Motion.tweenSpec(Motion.StandardMs, reducedMotion),
                ) + fadeOut(
                    animationSpec = Motion.tweenSpec(Motion.FastMs, reducedMotion, Motion.StandardEasing),
                ),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Spacer(modifier = Modifier.height(16.dp))
                    VaultTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = stringResource(R.string.field_url_label),
                        placeholder = stringResource(R.string.field_url_hint),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Next,
                            autoCorrectEnabled = false,
                        ),
                        testTagName = "sheet_url_input",
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    VaultTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = stringResource(R.string.field_notes_label),
                        placeholder = stringResource(R.string.field_notes_hint),
                        singleLine = false,
                        minLines = 3,
                        testTagName = "sheet_notes_input",
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            VaultPrimaryButton(
                text = stringResource(R.string.action_save),
                enabled = title.trim().isNotEmpty() && password.isNotEmpty(),
                showSuccessCheck = saveSucceeded,
                onClick = {
                    if (title.trim().isEmpty()) {
                        titleError = "Enter a site or app name"
                        return@VaultPrimaryButton
                    }
                    onSave(
                        editingEntry?.id,
                        title,
                        username,
                        password,
                        url,
                        notes,
                        editingEntry?.favourite ?: false,
                    ) {
                        HapticsHelper.confirm(view)
                        saveSucceeded = true
                    }
                },
                testTagName = "sheet_save_button",
            )
        }
    }
}
