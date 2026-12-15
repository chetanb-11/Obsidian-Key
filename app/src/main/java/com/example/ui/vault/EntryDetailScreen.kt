package com.example.ui.vault

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.EntryPasswordHealth
import com.example.domain.model.VaultEntry
import com.example.ui.components.VaultCornerRadius
import com.example.ui.components.formatChangedDate
import com.example.ui.theme.VaultMonoPasswordStyle
import com.example.ui.theme.VaultTheme
import kotlinx.coroutines.delay

@Composable
fun EntryDetailScreen(
    entry: VaultEntry?,
    health: EntryPasswordHealth,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onEdit: (VaultEntry) -> Unit,
    onToggleFavourite: (VaultEntry) -> Unit,
    onDelete: (String) -> Unit,
    onCopyUsername: (String) -> Unit,
    onCopyPassword: (String) -> Unit,
    onCopyUrl: (String) -> Unit,
) {
    val colors = VaultTheme.colors
    var showDeleteConfirm by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(entry == null) {
        if (entry == null) {
            showDeleteConfirm = false
            onBack()
        }
    }

    if (entry == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background),
        )
        return
    }

    var passwordRevealed by rememberSaveable(entry.id) { mutableStateOf(false) }
    var remaskSecondsLeft by rememberSaveable(entry.id) { mutableIntStateOf(0) }

    // Automatically re-mask revealed password after 10 seconds.
    LaunchedEffect(passwordRevealed) {
        if (passwordRevealed) {
            for (sec in 10 downTo 1) {
                remaskSecondsLeft = sec
                delay(1_000L)
            }
            passwordRevealed = false
            remaskSecondsLeft = 0
        } else {
            remaskSecondsLeft = 0
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = colors.surfaceRaised,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            shape = RoundedCornerShape(VaultCornerRadius),
            title = {
                Text(
                    text = stringResource(R.string.detail_delete_dialog_title),
                    style = MaterialTheme.typography.titleLarge,
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.detail_delete_dialog_body, entry.title),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete(entry.id)
                    },
                    modifier = Modifier.testTag("detail_confirm_delete_button"),
                ) {
                    Text(
                        text = stringResource(R.string.action_delete),
                        color = colors.danger,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDeleteConfirm = false },
                    modifier = Modifier.testTag("detail_cancel_delete_button"),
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
                // Top Action Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("detail_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            tint = colors.textSecondary,
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { onToggleFavourite(entry) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("detail_favourite_button"),
                        ) {
                            Icon(
                                imageVector = if (entry.favourite) {
                                    Icons.Filled.Star
                                } else {
                                    Icons.Outlined.StarOutline
                                },
                                contentDescription = stringResource(R.string.action_toggle_favourite),
                                tint = if (entry.favourite) colors.accent else colors.textSecondary,
                            )
                        }
                        IconButton(
                            onClick = { onEdit(entry) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("detail_edit_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Edit,
                                contentDescription = stringResource(R.string.action_edit),
                                tint = colors.textSecondary,
                            )
                        }
                        IconButton(
                            onClick = { showDeleteConfirm = true },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("detail_delete_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = stringResource(R.string.action_delete),
                                tint = colors.danger,
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // Entry header with letter tile
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val initial = entry.title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(52.dp)
                                .clip(RoundedCornerShape(VaultCornerRadius))
                                .background(colors.surfaceRaised),
                        ) {
                            Text(
                                text = initial,
                                style = MaterialTheme.typography.headlineMedium,
                                color = colors.accent,
                            )
                        }
                        Spacer(modifier = Modifier.width(16.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.title,
                                style = MaterialTheme.typography.headlineMedium,
                                color = colors.textPrimary,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = stringResource(
                                    R.string.detail_last_changed,
                                    formatChangedDate(entry.updatedAt),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                    }

                    // Amber warning card if weak or reused password (Detail & Edit only)
                    if (health.hasWarning) {
                        Surface(
                            shape = RoundedCornerShape(VaultCornerRadius),
                            color = colors.surface,
                            border = BorderStroke(1.dp, colors.warning.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("detail_password_warning_banner"),
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.WarningAmber,
                                    contentDescription = null,
                                    tint = colors.warning,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                val warningRes = when {
                                    health.isWeak && health.isReused ->
                                        R.string.warning_weak_and_reused_password
                                    health.isReused -> R.string.warning_reused_password
                                    else -> R.string.warning_weak_password
                                }
                                Text(
                                    text = stringResource(warningRes),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.warning,
                                )
                            }
                        }
                    }

                    // Username Card
                    DetailFieldCard(
                        label = stringResource(R.string.field_username_label),
                        value = entry.username.ifBlank { stringResource(R.string.detail_no_username) },
                        isMutedValue = entry.username.isBlank(),
                        trailing = if (entry.username.isNotBlank()) {
                            {
                                IconButton(
                                    onClick = { onCopyUsername(entry.username) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("detail_copy_username_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.ContentCopy,
                                        contentDescription = stringResource(R.string.action_copy_username),
                                        tint = colors.textSecondary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        } else {
                            null
                        },
                    )

                    // Password Card (masked by default, 10s auto re-mask on reveal)
                    Surface(
                        shape = RoundedCornerShape(VaultCornerRadius),
                        color = colors.surface,
                        border = BorderStroke(1.dp, colors.border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 6.dp, top = 14.dp, bottom = 14.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.field_password_label),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.textSecondary,
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = if (passwordRevealed) {
                                            entry.password
                                        } else {
                                            "•".repeat(entry.password.length.coerceIn(10, 20))
                                        },
                                        style = VaultMonoPasswordStyle,
                                        color = colors.textPrimary,
                                        modifier = Modifier.testTag("detail_password_value"),
                                    )
                                }

                                IconButton(
                                    onClick = { passwordRevealed = !passwordRevealed },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("detail_reveal_password_button"),
                                ) {
                                    Icon(
                                        imageVector = if (passwordRevealed) {
                                            Icons.Outlined.VisibilityOff
                                        } else {
                                            Icons.Outlined.Visibility
                                        },
                                        contentDescription = stringResource(
                                            if (passwordRevealed) {
                                                R.string.action_hide_password
                                            } else {
                                                R.string.action_show_password
                                            },
                                        ),
                                        tint = if (passwordRevealed) colors.accent else colors.textSecondary,
                                    )
                                }

                                IconButton(
                                    onClick = { onCopyPassword(entry.password) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("detail_copy_password_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.ContentCopy,
                                        contentDescription = stringResource(R.string.action_copy_password),
                                        tint = colors.accent,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }

                            if (passwordRevealed && remaskSecondsLeft > 0) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = stringResource(R.string.detail_remask_hint, remaskSecondsLeft),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textMuted,
                                )
                            }
                        }
                    }

                    // Optional URL Card
                    if (entry.url.isNotBlank()) {
                        DetailFieldCard(
                            label = stringResource(R.string.field_url_label),
                            value = entry.url,
                            trailing = {
                                IconButton(
                                    onClick = { onCopyUrl(entry.url) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("detail_copy_url_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.ContentCopy,
                                        contentDescription = stringResource(R.string.action_copy_url),
                                        tint = colors.textSecondary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            },
                        )
                    }

                    // Optional Notes Card
                    if (entry.notes.isNotBlank()) {
                        DetailFieldCard(
                            label = stringResource(R.string.field_notes_label),
                            value = entry.notes,
                            trailing = null,
                        )
                    }

                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun DetailFieldCard(
    label: String,
    value: String,
    isMutedValue: Boolean = false,
    trailing: (@Composable () -> Unit)?,
) {
    val colors = VaultTheme.colors
    Surface(
        shape = RoundedCornerShape(VaultCornerRadius),
        color = colors.surface,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 16.dp,
                    end = if (trailing != null) 6.dp else 16.dp,
                    top = 14.dp,
                    bottom = 14.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (isMutedValue) colors.textMuted else colors.textPrimary,
                )
            }
            if (trailing != null) {
                trailing()
            }
        }
    }
}
