package com.example.ui.vault

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.VaultEntry
import com.example.ui.components.VaultCornerRadius
import com.example.ui.motion.CopyIconButton
import com.example.ui.motion.HapticsHelper
import com.example.ui.motion.Motion
import com.example.ui.motion.rememberReducedMotion
import com.example.ui.theme.VaultTheme

sealed class VaultListItem {
    abstract val stableKey: String

    data class Single(val entry: VaultEntry) : VaultListItem() {
        override val stableKey: String = "single_${entry.id}"
    }

    data class Group(
        val normalizedKey: String,
        val displayTitle: String,
        val entries: List<VaultEntry>,
    ) : VaultListItem() {
        override val stableKey: String = "group_$normalizedKey"
    }
}

/**
 * Pure in-memory grouping of decrypted entries sharing the same trimmed, case-insensitive title.
 * Titles with 2+ entries become a collapsible [VaultListItem.Group]; titles with 1 entry remain
 * a normal [VaultListItem.Single]. Preserves alphabetical order by normalized title.
 */
fun groupEntriesByNormalizedTitle(entries: List<VaultEntry>): List<VaultListItem> {
    if (entries.isEmpty()) return emptyList()
    return entries
        .groupBy { it.title.trim().lowercase() }
        .entries
        .sortedBy { it.key }
        .map { (normalizedKey, groupEntries) ->
            if (groupEntries.size == 1) {
                VaultListItem.Single(groupEntries.first())
            } else {
                val sortedAccounts = groupEntries.sortedWith(
                    compareBy<VaultEntry> { it.username.trim().lowercase() }
                        .thenBy { it.createdAt }
                        .thenBy { it.id },
                )
                val displayTitle = sortedAccounts.first().title.trim().ifEmpty {
                    sortedAccounts.first().title
                }
                VaultListItem.Group(
                    normalizedKey = normalizedKey,
                    displayTitle = displayTitle,
                    entries = sortedAccounts,
                )
            }
        }
}

@Composable
fun VaultSectionHeader(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = VaultTheme.colors.textSecondary,
        modifier = modifier,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VaultEntryRow(
    entry: VaultEntry,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCopyPassword: () -> Unit,
    modifier: Modifier = Modifier,
    testTagPrefix: String = "vault_entry",
) {
    val colors = VaultTheme.colors
    val view = LocalView.current
    val initial = entry.title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"

    Surface(
        shape = RoundedCornerShape(VaultCornerRadius),
        color = colors.surface,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(VaultCornerRadius))
            .combinedClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClick = {
                    HapticsHelper.longPress(view)
                    onLongClick()
                },
            )
            .testTag("${testTagPrefix}_row_${entry.id}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.surfaceRaised),
            ) {
                Text(
                    text = initial,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (entry.favourite) colors.accent else colors.textPrimary,
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (entry.username.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = entry.username,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            CopyIconButton(
                contentDescription = stringResource(R.string.action_copy_password),
                onCopy = onCopyPassword,
                idleTint = colors.textSecondary,
                testTagName = "${testTagPrefix}_copy_${entry.id}",
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VaultTitleGroupCard(
    group: VaultListItem.Group,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onEntryClick: (String) -> Unit,
    onEntryLongClick: (VaultEntry) -> Unit,
    onCopyPassword: (String) -> Unit,
    modifier: Modifier = Modifier,
    testTagPrefix: String = "vault",
) {
    val colors = VaultTheme.colors
    val view = LocalView.current
    val reducedMotion = rememberReducedMotion()
    val initial = group.displayTitle.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    val hasAnyFavourite = group.entries.any { it.favourite }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = Motion.tweenSpec(Motion.StandardMs, reducedMotion),
        label = "group_chevron_rotation",
    )

    Surface(
        shape = RoundedCornerShape(VaultCornerRadius),
        color = colors.surface,
        border = BorderStroke(1.dp, if (expanded) colors.accent.copy(alpha = 0.45f) else colors.border),
        modifier = modifier
            .fillMaxWidth()
            .testTag("${testTagPrefix}_group_card_${group.normalizedKey}"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Group header: tap only to expand/collapse (no long-press on whole groups).
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(VaultCornerRadius))
                    .clickable(role = Role.Button, onClick = onToggleExpand)
                    .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp)
                    .testTag("${testTagPrefix}_group_header_${group.normalizedKey}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.surfaceRaised),
                ) {
                    Text(
                        text = initial,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (hasAnyFavourite) colors.accent else colors.textPrimary,
                    )
                }

                Spacer(modifier = Modifier.width(14.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = group.displayTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.vault_group_accounts_count, group.entries.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier
                            .size(22.dp)
                            .rotate(chevronRotation),
                    )
                }
            }

            AnimatedVisibility(
                visible = expanded,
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
                    group.entries.forEach { entry ->
                        HorizontalDivider(
                            color = colors.border,
                            thickness = 1.dp,
                            modifier = Modifier.padding(horizontal = 14.dp),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    role = Role.Button,
                                    onClick = { onEntryClick(entry.id) },
                                    onLongClick = {
                                        HapticsHelper.longPress(view)
                                        onEntryLongClick(entry)
                                    },
                                )
                                .padding(start = 20.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)
                                .testTag("${testTagPrefix}_group_entry_${entry.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = entry.username.ifBlank { stringResource(R.string.detail_no_username) },
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (entry.username.isBlank()) colors.textMuted else colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            CopyIconButton(
                                contentDescription = stringResource(R.string.action_copy_password),
                                onCopy = { onCopyPassword(entry.password) },
                                idleTint = colors.textSecondary,
                                testTagName = "${testTagPrefix}_group_copy_${entry.id}",
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun VaultEmptyState(
    title: String,
    subtitle: String,
) {
    val colors = VaultTheme.colors
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 36.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(bottom = 48.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(VaultCornerRadius),
                color = colors.surfaceRaised,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier.size(56.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntryLongPressActionSheet(
    entry: VaultEntry,
    actionLabel: String,
    actionIcon: ImageVector,
    actionTestTag: String,
    onActionClick: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = VaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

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
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = entry.title,
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry.username.isNotBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = entry.username,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Surface(
                shape = RoundedCornerShape(VaultCornerRadius),
                color = colors.surfaceRaised,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(VaultCornerRadius))
                    .clickable(role = Role.Button, onClick = onActionClick)
                    .testTag(actionTestTag),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = actionIcon,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Text(
                        text = actionLabel,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                }
            }
        }
    }
}

@Composable
fun EntryLockConfirmDialog(
    title: String,
    body: String,
    confirmLabel: String,
    confirmTestTag: String,
    cancelTestTag: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = VaultTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceRaised,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        shape = RoundedCornerShape(VaultCornerRadius),
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.testTag(confirmTestTag),
            ) {
                Text(
                    text = confirmLabel,
                    color = colors.accent,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag(cancelTestTag),
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        },
    )
}
