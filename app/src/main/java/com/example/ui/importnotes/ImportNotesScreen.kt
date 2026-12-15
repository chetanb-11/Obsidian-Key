package com.example.ui.importnotes

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.components.VaultCornerRadius
import com.example.ui.components.VaultPrimaryButton
import com.example.ui.components.VaultSecondaryButton
import com.example.ui.components.VaultTextField
import com.example.ui.motion.HapticsHelper
import com.example.ui.motion.Motion
import com.example.ui.motion.rememberReducedMotion
import com.example.ui.theme.VaultTheme
import kotlinx.coroutines.flow.SharedFlow

@Composable
fun ImportNotesScreen(
    uiState: ImportNotesUiState,
    events: SharedFlow<ImportNotesEvent>,
    onBack: () -> Unit,
    onNoteTitleChange: (String) -> Unit,
    onRawTextChange: (String) -> Unit,
    onClearPaste: () -> Unit,
    onParse: () -> Unit,
    onReturnToPaste: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onToggleDraftSelected: (String) -> Unit,
    onDraftTitleChange: (String, String) -> Unit,
    onDraftUsernameChange: (String, String) -> Unit,
    onSwapDraftIdentifiers: (String) -> Unit,
    onDraftPasswordChange: (String, String) -> Unit,
    onDraftUrlChange: (String, String) -> Unit,
    onDraftNotesChange: (String, String) -> Unit,
    onToggleDraftPasswordVisible: (String) -> Unit,
    onToggleDraftDetailsExpanded: (String) -> Unit,
    onSaveAll: () -> Unit,
    onSavedComplete: (Int) -> Unit,
) {
    val colors = VaultTheme.colors
    val view = LocalView.current

    LaunchedEffect(events) {
        events.collect { event ->
            when (event) {
                is ImportNotesEvent.Saved -> {
                    HapticsHelper.confirm(view)
                    onSavedComplete(event.count)
                }
            }
        }
    }

    BackHandler(enabled = !uiState.isSaving) {
        onBack()
    }

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            if (uiState.stage == ImportStage.PREVIEW && uiState.drafts.isNotEmpty()) {
                Surface(
                    color = colors.surfaceRaised,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .imePadding(),
                    ) {
                        HorizontalDivider(color = colors.border, thickness = 1.dp)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 640.dp)
                                .align(Alignment.CenterHorizontally)
                                .padding(horizontal = 20.dp, vertical = 14.dp),
                        ) {
                            if (uiState.errorMessage != null) {
                                Text(
                                    text = uiState.errorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.danger,
                                    modifier = Modifier.padding(bottom = 8.dp),
                                )
                            }
                            VaultPrimaryButton(
                                text = if (uiState.isSaving) {
                                    stringResource(R.string.import_saving_button)
                                } else {
                                    stringResource(R.string.import_save_all_button, uiState.selectedCount)
                                },
                                enabled = uiState.selectedCount > 0 && !uiState.isSaving,
                                loading = uiState.isSaving,
                                onClick = onSaveAll,
                                testTagName = "import_save_all_button",
                            )
                        }
                    }
                }
            }
        },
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
                // Top bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = { if (!uiState.isSaving) onBack() },
                        enabled = !uiState.isSaving,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("import_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            tint = colors.textSecondary,
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.import_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (uiState.stage == ImportStage.PREVIEW) {
                        TextButton(
                            onClick = onReturnToPaste,
                            enabled = !uiState.isSaving,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("import_edit_text_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.import_edit_text_button),
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.accent,
                            )
                        }
                    }
                }

                when (uiState.stage) {
                    ImportStage.PASTE -> {
                        PasteNotesStep(
                            noteTitle = uiState.noteTitleInput,
                            rawText = uiState.rawTextInput,
                            onNoteTitleChange = onNoteTitleChange,
                            onRawTextChange = onRawTextChange,
                            onClear = onClearPaste,
                            onParse = onParse,
                        )
                    }

                    ImportStage.PREVIEW -> {
                        PreviewNotesStep(
                            uiState = uiState,
                            onReturnToPaste = onReturnToPaste,
                            onToggleSelectAll = onToggleSelectAll,
                            onToggleDraftSelected = onToggleDraftSelected,
                            onDraftTitleChange = onDraftTitleChange,
                            onDraftUsernameChange = onDraftUsernameChange,
                            onSwapDraftIdentifiers = onSwapDraftIdentifiers,
                            onDraftPasswordChange = onDraftPasswordChange,
                            onDraftUrlChange = onDraftUrlChange,
                            onDraftNotesChange = onDraftNotesChange,
                            onToggleDraftPasswordVisible = onToggleDraftPasswordVisible,
                            onToggleDraftDetailsExpanded = onToggleDraftDetailsExpanded,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PasteNotesStep(
    noteTitle: String,
    rawText: String,
    onNoteTitleChange: (String) -> Unit,
    onRawTextChange: (String) -> Unit,
    onClear: () -> Unit,
    onParse: () -> Unit,
) {
    val colors = VaultTheme.colors

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(R.string.import_paste_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )

        VaultTextField(
            value = noteTitle,
            onValueChange = onNoteTitleChange,
            label = stringResource(R.string.import_note_title_label),
            placeholder = stringResource(R.string.import_note_title_hint),
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                imeAction = ImeAction.Next,
                autoCorrectEnabled = false,
            ),
            testTagName = "import_note_title_input",
        )

        VaultTextField(
            value = rawText,
            onValueChange = onRawTextChange,
            label = stringResource(R.string.import_raw_text_label),
            placeholder = stringResource(R.string.import_raw_text_hint),
            isMonospace = true,
            singleLine = false,
            minLines = 9,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Text,
                autoCorrectEnabled = false,
            ),
            testTagName = "import_raw_text_input",
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, bottom = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            VaultSecondaryButton(
                text = stringResource(R.string.import_clear_button),
                enabled = rawText.isNotEmpty() || noteTitle.isNotEmpty(),
                onClick = onClear,
                modifier = Modifier.weight(0.4f),
                testTagName = "import_clear_button",
            )
            VaultPrimaryButton(
                text = stringResource(R.string.import_parse_button),
                enabled = rawText.isNotBlank() || noteTitle.isNotBlank(),
                onClick = onParse,
                modifier = Modifier.weight(0.6f),
                testTagName = "import_parse_button",
            )
        }
    }
}

@Composable
private fun PreviewNotesStep(
    uiState: ImportNotesUiState,
    onReturnToPaste: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onToggleDraftSelected: (String) -> Unit,
    onDraftTitleChange: (String, String) -> Unit,
    onDraftUsernameChange: (String, String) -> Unit,
    onSwapDraftIdentifiers: (String) -> Unit,
    onDraftPasswordChange: (String, String) -> Unit,
    onDraftUrlChange: (String, String) -> Unit,
    onDraftNotesChange: (String, String) -> Unit,
    onToggleDraftPasswordVisible: (String) -> Unit,
    onToggleDraftDetailsExpanded: (String) -> Unit,
) {
    val colors = VaultTheme.colors

    if (uiState.drafts.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(VaultCornerRadius),
                color = colors.surface,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Description,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier.size(32.dp),
                    )
                    Text(
                        text = stringResource(R.string.import_empty_parse_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = stringResource(R.string.import_empty_parse_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    VaultSecondaryButton(
                        text = stringResource(R.string.import_edit_text_button),
                        onClick = onReturnToPaste,
                        testTagName = "import_empty_edit_button",
                    )
                }
            }
        }
        return
    }

    // Summary header bar
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (uiState.drafts.size == 1) {
                    stringResource(R.string.import_summary_found_one)
                } else {
                    stringResource(R.string.import_summary_found_plural, uiState.drafts.size)
                },
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                modifier = Modifier.testTag("import_summary_count"),
            )
            if (uiState.duplicateCount > 0) {
                Text(
                    text = if (uiState.duplicateCount == 1) {
                        stringResource(R.string.import_summary_duplicates_one)
                    } else {
                        stringResource(R.string.import_summary_duplicates_plural, uiState.duplicateCount)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.warning,
                    modifier = Modifier.testTag("import_summary_duplicates"),
                )
            }
        }
        TextButton(
            onClick = onToggleSelectAll,
            enabled = !uiState.isSaving,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("import_toggle_select_all"),
        ) {
            Text(
                text = stringResource(
                    if (uiState.allSelected) R.string.import_deselect_all else R.string.import_select_all,
                ),
                style = MaterialTheme.typography.labelLarge,
                color = colors.accent,
            )
        }
    }

    val reducedMotion = rememberReducedMotion()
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
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        itemsIndexed(
            items = uiState.drafts,
            key = { _, draft -> draft.id },
        ) { index, draft ->
            ImportDraftCard(
                index = index,
                draft = draft,
                enabled = !uiState.isSaving,
                onToggleSelected = { onToggleDraftSelected(draft.id) },
                onTitleChange = { onDraftTitleChange(draft.id, it) },
                onUsernameChange = { onDraftUsernameChange(draft.id, it) },
                onSwapIdentifiers = { onSwapDraftIdentifiers(draft.id) },
                onPasswordChange = { onDraftPasswordChange(draft.id, it) },
                onUrlChange = { onDraftUrlChange(draft.id, it) },
                onNotesChange = { onDraftNotesChange(draft.id, it) },
                onTogglePasswordVisible = { onToggleDraftPasswordVisible(draft.id) },
                onToggleDetailsExpanded = { onToggleDraftDetailsExpanded(draft.id) },
                modifier = Modifier.animateItem(
                    fadeInSpec = itemFadeInSpec,
                    placementSpec = itemPlacementSpec,
                    fadeOutSpec = itemFadeOutSpec,
                ),
            )
        }
    }
}

@Composable
private fun ImportDraftCard(
    index: Int,
    draft: ImportDraftEntry,
    enabled: Boolean,
    onToggleSelected: () -> Unit,
    onTitleChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onSwapIdentifiers: () -> Unit,
    onPasswordChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onNotesChange: (String) -> Unit,
    onTogglePasswordVisible: () -> Unit,
    onToggleDetailsExpanded: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VaultTheme.colors
    val reducedMotion = rememberReducedMotion()
    val cardBorder = if (draft.isDuplicate) {
        colors.warning.copy(alpha = 0.65f)
    } else {
        colors.border
    }

    Surface(
        shape = RoundedCornerShape(VaultCornerRadius),
        color = colors.surface,
        border = BorderStroke(1.dp, cardBorder),
        modifier = modifier
            .fillMaxWidth()
            .testTag("import_draft_card_$index"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Card header: Checkbox + Account index + Duplicate badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = draft.selected,
                    enabled = enabled,
                    onCheckedChange = { onToggleSelected() },
                    colors = CheckboxDefaults.colors(
                        checkedColor = colors.accent,
                        checkmarkColor = colors.onAccent,
                        uncheckedColor = colors.textSecondary,
                        disabledCheckedColor = colors.textMuted,
                        disabledUncheckedColor = colors.textMuted,
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("import_draft_checkbox_$index"),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = draft.title.ifBlank { "Account ${index + 1}" },
                    style = MaterialTheme.typography.titleMedium,
                    color = if (draft.selected) colors.textPrimary else colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (draft.isDuplicate) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.warning.copy(alpha = 0.16f))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .testTag("import_draft_duplicate_badge_$index"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.WarningAmber,
                            contentDescription = stringResource(R.string.import_duplicate_badge),
                            tint = colors.warning,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.import_duplicate_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.warning,
                        )
                    }
                }
            }

            VaultTextField(
                value = draft.title,
                onValueChange = onTitleChange,
                label = stringResource(R.string.field_site_label),
                placeholder = stringResource(R.string.field_site_hint),
                enabled = enabled,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                testTagName = "import_draft_title_$index",
            )

            VaultTextField(
                value = draft.username,
                onValueChange = onUsernameChange,
                label = stringResource(R.string.field_username_label),
                placeholder = stringResource(R.string.field_username_hint),
                enabled = enabled,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Next,
                    autoCorrectEnabled = false,
                ),
                testTagName = "import_draft_username_$index",
            )

            if (draft.alternateIdentifier.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = colors.surfaceRaised,
                    border = BorderStroke(1.dp, colors.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("import_draft_secondary_row_$index"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(
                                if (draft.alternateIsEmail) {
                                    R.string.import_secondary_email_format
                                } else {
                                    R.string.import_secondary_username_format
                                },
                                draft.alternateIdentifier,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = onSwapIdentifiers,
                            enabled = enabled,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("import_draft_swap_$index"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.SwapVert,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.import_swap_button),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.accent,
                            )
                        }
                    }
                }
            }

            VaultTextField(
                value = draft.password,
                onValueChange = onPasswordChange,
                label = stringResource(R.string.field_password_label),
                isMonospace = true,
                isPassword = true,
                passwordVisible = draft.passwordVisible,
                onTogglePasswordVisibility = onTogglePasswordVisible,
                enabled = enabled,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                    autoCorrectEnabled = false,
                ),
                testTagName = "import_draft_password_$index",
            )

            // Expandable Notes & URL disclosure row
            val hasSecondaryContent = draft.notes.isNotBlank() || draft.url.isNotBlank()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(
                        enabled = enabled,
                        role = Role.Button,
                        onClick = onToggleDetailsExpanded,
                    )
                    .minimumInteractiveComponentSize()
                    .padding(horizontal = 4.dp, vertical = 6.dp)
                    .testTag("import_draft_expand_$index"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(
                        if (hasSecondaryContent) {
                            R.string.import_notes_url_has_content
                        } else {
                            R.string.import_notes_url_expand
                        },
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (hasSecondaryContent) colors.accent else colors.textSecondary,
                )
                Icon(
                    imageVector = if (draft.detailsExpanded) {
                        Icons.Outlined.ExpandLess
                    } else {
                        Icons.Outlined.ExpandMore
                    },
                    contentDescription = null,
                    tint = colors.textSecondary,
                )
            }

            AnimatedVisibility(
                visible = draft.detailsExpanded,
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
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    VaultTextField(
                        value = draft.url,
                        onValueChange = onUrlChange,
                        label = stringResource(R.string.field_url_label),
                        placeholder = stringResource(R.string.field_url_hint),
                        enabled = enabled,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Next,
                            autoCorrectEnabled = false,
                        ),
                        testTagName = "import_draft_url_$index",
                    )

                    VaultTextField(
                        value = draft.notes,
                        onValueChange = onNotesChange,
                        label = stringResource(R.string.field_notes_label),
                        placeholder = stringResource(R.string.field_notes_hint),
                        singleLine = false,
                        minLines = 3,
                        enabled = enabled,
                        testTagName = "import_draft_notes_$index",
                    )
                }
            }
        }
    }
}
