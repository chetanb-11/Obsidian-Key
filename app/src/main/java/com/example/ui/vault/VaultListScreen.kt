package com.example.ui.vault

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.VaultEntry
import com.example.ui.components.VaultCornerRadius
import com.example.ui.motion.Motion
import com.example.ui.motion.rememberReducedMotion
import com.example.ui.theme.VaultTheme

@Composable
fun VaultListScreen(
    uiState: VaultListUiState,
    snackbarHostState: SnackbarHostState,
    onSearchChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    onToggleGroupExpanded: (String) -> Unit,
    onEntryClick: (String) -> Unit,
    onCopyPassword: (String) -> Unit,
    onLockEntry: (String) -> Unit,
    onAddClick: () -> Unit,
    onOpenSettings: () -> Unit,
    onLockClick: () -> Unit,
) {
    val colors = VaultTheme.colors
    val reducedMotion = rememberReducedMotion()
    var actionSheetEntry by remember { mutableStateOf<VaultEntry?>(null) }
    var confirmLockEntry by remember { mutableStateOf<VaultEntry?>(null) }

    actionSheetEntry?.let { entry ->
        EntryLongPressActionSheet(
            entry = entry,
            actionLabel = stringResource(R.string.action_lock_entry),
            actionIcon = Icons.Outlined.Lock,
            actionTestTag = "vault_action_lock_entry",
            onActionClick = {
                actionSheetEntry = null
                confirmLockEntry = entry
            },
            onDismiss = { actionSheetEntry = null },
        )
    }

    confirmLockEntry?.let { entry ->
        EntryLockConfirmDialog(
            title = stringResource(R.string.lock_entry_dialog_title),
            body = stringResource(R.string.lock_entry_dialog_body, entry.title),
            confirmLabel = stringResource(R.string.action_lock_entry),
            confirmTestTag = "vault_confirm_lock_entry_button",
            cancelTestTag = "vault_cancel_lock_entry_button",
            onConfirm = {
                val targetId = entry.id
                confirmLockEntry = null
                onLockEntry(targetId)
            },
            onDismiss = { confirmLockEntry = null },
        )
    }

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onAddClick,
                containerColor = colors.accent,
                contentColor = colors.onAccent,
                shape = RoundedCornerShape(16.dp),
                elevation = FloatingActionButtonDefaults.elevation(
                    defaultElevation = 2.dp,
                    pressedElevation = 4.dp,
                ),
                modifier = Modifier.testTag("vault_add_fab"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = stringResource(R.string.action_add_password),
                )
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
                // Top Header Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineLarge,
                        color = colors.textPrimary,
                    )

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onOpenSettings,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("vault_settings_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Settings,
                                contentDescription = stringResource(R.string.action_settings),
                                tint = colors.textSecondary,
                            )
                        }
                        IconButton(
                            onClick = onLockClick,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("vault_lock_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Lock,
                                contentDescription = stringResource(R.string.action_lock),
                                tint = colors.textSecondary,
                            )
                        }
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
                            text = stringResource(R.string.vault_search_placeholder),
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
                                    .testTag("vault_search_clear"),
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
                        .testTag("vault_search_input"),
                )

                // List or Empty State
                if (uiState.allEntriesCount == 0) {
                    VaultEmptyState(
                        title = stringResource(R.string.vault_empty_title),
                        subtitle = stringResource(R.string.vault_empty_subtitle),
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
                        Motion.tweenSpec<androidx.compose.ui.unit.IntOffset>(Motion.StandardMs, false)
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
                            bottom = 96.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("vault_entries_list"),
                    ) {
                        if (uiState.favourites.isNotEmpty()) {
                            item(key = "section_favourites") {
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
                                key = { "fav_${it.id}" },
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
                                )
                            }
                            item(key = "section_spacer") {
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

                        item(key = "section_all") {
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
                            key = { "all_${it.stableKey}" },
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
