package com.example.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.crypto.PasswordStrength
import com.example.ui.motion.HapticsHelper
import com.example.ui.motion.Motion
import com.example.ui.motion.rememberReducedMotion
import com.example.ui.theme.VaultMonoPasswordStyle
import com.example.ui.theme.VaultMonoPinStyle
import com.example.ui.theme.VaultTheme
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

val VaultCornerRadius = 12.dp
val VaultButtonHeight = 52.dp

@Composable
fun VaultPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    showSuccessCheck: Boolean = false,
    testTagName: String? = null,
) {
    val colors = VaultTheme.colors
    val reducedMotion = rememberReducedMotion()
    Button(
        onClick = onClick,
        enabled = enabled && !loading && !showSuccessCheck,
        shape = RoundedCornerShape(VaultCornerRadius),
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.accent,
            contentColor = colors.onAccent,
            disabledContainerColor = if (showSuccessCheck) colors.accent else colors.surfaceRaised,
            disabledContentColor = if (showSuccessCheck) colors.onAccent else colors.textMuted,
        ),
        modifier = modifier
            .fillMaxWidth()
            .height(VaultButtonHeight)
            .let { if (testTagName != null) it.testTag(testTagName) else it },
    ) {
        Crossfade(
            targetState = showSuccessCheck,
            animationSpec = Motion.tweenSpec(Motion.FastMs, reducedMotion, Motion.StandardEasing),
            label = "primary_button_check_crossfade",
        ) { saved ->
            if (saved) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = text,
                    tint = colors.onAccent,
                    modifier = Modifier.size(22.dp),
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (loading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = colors.onAccent,
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                    }
                    Text(
                        text = text,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
fun VaultSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    testTagName: String? = null,
) {
    val colors = VaultTheme.colors
    Surface(
        shape = RoundedCornerShape(VaultCornerRadius),
        color = colors.surfaceRaised,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier
            .fillMaxWidth()
            .height(VaultButtonHeight)
            .clip(RoundedCornerShape(VaultCornerRadius))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .let { if (testTagName != null) it.testTag(testTagName) else it },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                color = if (enabled) colors.textPrimary else colors.textMuted,
            )
        }
    }
}

@Composable
fun VaultTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    isMonospace: Boolean = false,
    isPassword: Boolean = false,
    passwordVisible: Boolean = false,
    onTogglePasswordVisibility: (() -> Unit)? = null,
    trailingExtra: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    supportingText: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    enabled: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    testTagName: String? = null,
) {
    val colors = VaultTheme.colors
    val reducedMotion = rememberReducedMotion()

    // Smooth danger-red highlight & fade-back for field border and text.
    val animatedFocusedBorder by animateColorAsState(
        targetValue = if (isError) colors.danger else colors.accent,
        animationSpec = Motion.tweenSpec(Motion.ErrorFadeBackMs, reducedMotion, Motion.StandardEasing),
        label = "field_focused_border",
    )
    val animatedUnfocusedBorder by animateColorAsState(
        targetValue = if (isError) colors.danger else colors.border,
        animationSpec = Motion.tweenSpec(Motion.ErrorFadeBackMs, reducedMotion, Motion.StandardEasing),
        label = "field_unfocused_border",
    )
    val animatedTextColor by animateColorAsState(
        targetValue = if (isError) colors.danger else colors.textPrimary,
        animationSpec = Motion.tweenSpec(Motion.ErrorFadeBackMs, reducedMotion, Motion.StandardEasing),
        label = "field_text_color",
    )

    // Subtle opacity crossfade when toggling password mask/unmask without losing cursor/focus.
    val passwordMaskAlpha = remember { Animatable(1f) }
    var initializedVisibility by remember { mutableStateOf(false) }
    LaunchedEffect(passwordVisible) {
        if (!initializedVisibility) {
            initializedVisibility = true
            return@LaunchedEffect
        }
        if (isPassword && !reducedMotion) {
            passwordMaskAlpha.snapTo(0.25f)
            passwordMaskAlpha.animateTo(
                targetValue = 1f,
                animationSpec = Motion.tweenSpec(Motion.FastMs, reducedMotion, Motion.StandardEasing),
            )
        }
    }

    val effectiveTextColor = if (isPassword) {
        animatedTextColor.copy(alpha = animatedTextColor.alpha * passwordMaskAlpha.value)
    } else {
        animatedTextColor
    }
    val textStyle = if (isMonospace || isPassword) {
        VaultMonoPasswordStyle.copy(color = effectiveTextColor)
    } else {
        MaterialTheme.typography.bodyLarge.copy(color = effectiveTextColor)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = singleLine,
            minLines = minLines,
            textStyle = textStyle,
            isError = isError,
            shape = RoundedCornerShape(VaultCornerRadius),
            placeholder = placeholder?.let {
                {
                    Text(
                        text = it,
                        style = if (isMonospace) {
                            VaultMonoPasswordStyle.copy(color = colors.textMuted)
                        } else {
                            MaterialTheme.typography.bodyLarge.copy(color = colors.textMuted)
                        },
                    )
                }
            },
            visualTransformation = if (isPassword && !passwordVisible) {
                PasswordVisualTransformation()
            } else {
                VisualTransformation.None
            },
            trailingIcon = if (isPassword && onTogglePasswordVisibility != null || trailingExtra != null) {
                {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (trailingExtra != null) {
                            trailingExtra()
                        }
                        if (isPassword && onTogglePasswordVisibility != null) {
                            IconButton(
                                onClick = onTogglePasswordVisibility,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("${testTagName ?: "field"}_visibility_toggle"),
                            ) {
                                Crossfade(
                                    targetState = passwordVisible,
                                    animationSpec = Motion.tweenSpec(
                                        Motion.FastMs,
                                        reducedMotion,
                                        Motion.StandardEasing,
                                    ),
                                    label = "field_password_visibility_icon",
                                ) { visible ->
                                    Icon(
                                        imageVector = if (visible) {
                                            Icons.Outlined.VisibilityOff
                                        } else {
                                            Icons.Outlined.Visibility
                                        },
                                        contentDescription = stringResource(
                                            if (visible) {
                                                R.string.action_hide_password
                                            } else {
                                                R.string.action_show_password
                                            },
                                        ),
                                        tint = colors.textSecondary,
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                null
            },
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = colors.surface,
                unfocusedContainerColor = colors.surface,
                disabledContainerColor = colors.surface,
                errorContainerColor = colors.surface,
                focusedBorderColor = animatedFocusedBorder,
                unfocusedBorderColor = animatedUnfocusedBorder,
                disabledBorderColor = colors.border,
                errorBorderColor = animatedFocusedBorder,
                cursorColor = colors.accent,
                focusedTextColor = effectiveTextColor,
                unfocusedTextColor = effectiveTextColor,
                errorTextColor = effectiveTextColor,
                disabledTextColor = colors.textMuted,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .let { if (testTagName != null) it.testTag(testTagName) else it },
        )
        if (!supportingText.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = supportingText,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) colors.danger else colors.textSecondary,
            )
        }
    }
}

@Composable
fun PasswordStrengthHint(
    strength: PasswordStrength,
    modifier: Modifier = Modifier,
) {
    val colors = VaultTheme.colors
    val (labelRes, tint, filledSegments) = when (strength) {
        PasswordStrength.WEAK -> Triple(R.string.strength_weak, colors.warning, 1)
        PasswordStrength.FAIR -> Triple(R.string.strength_fair, colors.warning, 2)
        PasswordStrength.STRONG -> Triple(R.string.strength_strong, colors.accent, 3)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            repeat(3) { idx ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (idx < filledSegments) tint else colors.border),
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.bodySmall,
            color = tint,
        )
    }
}

@Composable
fun PinSixBoxRow(
    pinLength: Int,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = VaultTheme.colors
    val reducedMotion = rememberReducedMotion()
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
    ) {
        repeat(6) { index ->
            val isFilled = index < pinLength
            val isCurrent = index == pinLength && enabled
            val targetBorderColor = when {
                isError -> colors.danger
                isCurrent -> colors.accent
                else -> colors.border
            }
            val borderColor by animateColorAsState(
                targetValue = targetBorderColor,
                animationSpec = Motion.tweenSpec(Motion.ErrorFadeBackMs, reducedMotion, Motion.StandardEasing),
                label = "pin_box_border_$index",
            )
            val dotColor by animateColorAsState(
                targetValue = if (isError) colors.danger else colors.textPrimary,
                animationSpec = Motion.tweenSpec(Motion.ErrorFadeBackMs, reducedMotion, Motion.StandardEasing),
                label = "pin_box_dot_color_$index",
            )
            val dotScale by animateFloatAsState(
                targetValue = if (isFilled) 1f else 0.6f,
                animationSpec = Motion.tweenSpec(Motion.PinDotMs, reducedMotion, Motion.EmphasizedEasing),
                label = "pin_box_dot_scale_$index",
            )
            val dotAlpha by animateFloatAsState(
                targetValue = if (isFilled) 1f else 0f,
                animationSpec = Motion.tweenSpec(Motion.PinDotMs, reducedMotion, Motion.StandardEasing),
                label = "pin_box_dot_alpha_$index",
            )
            val bgColor = if (isFilled) colors.surfaceRaised else colors.surface
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .height(58.dp)
                    .clip(RoundedCornerShape(VaultCornerRadius))
                    .background(bgColor)
                    .border(
                        width = if (isCurrent || isError) 1.5.dp else 1.dp,
                        color = borderColor,
                        shape = RoundedCornerShape(VaultCornerRadius),
                    )
                    .testTag("pin_box_$index"),
            ) {
                Text(
                    text = if (isFilled) "•" else "",
                    style = VaultMonoPinStyle,
                    color = dotColor,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.graphicsLayer {
                        scaleX = dotScale
                        scaleY = dotScale
                        alpha = dotAlpha
                    },
                )
            }
        }
    }
}

@Composable
fun VaultNumericKeypad(
    onDigit: (Char) -> Unit,
    onBackspace: () -> Unit,
    onClear: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = VaultTheme.colors
    val view = LocalView.current
    val rows = listOf(
        listOf("1", "2", "3"),
        listOf("4", "5", "6"),
        listOf("7", "8", "9"),
    )

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        rows.forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                row.forEach { digit ->
                    KeypadButton(
                        label = digit,
                        enabled = enabled,
                        onClick = {
                            HapticsHelper.keypadDigit(view)
                            onDigit(digit[0])
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("keypad_digit_$digit"),
                    )
                }
            }
        }

        // Bottom row: Clear | 0 | Backspace
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(VaultCornerRadius),
                color = colors.surface,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier
                    .weight(1f)
                    .height(58.dp)
                    .clip(RoundedCornerShape(VaultCornerRadius))
                    .clickable(
                        enabled = enabled,
                        role = Role.Button,
                        onClick = {
                            HapticsHelper.keypadBackspace(view)
                            onClear()
                        },
                    )
                    .testTag("keypad_clear"),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "Clear",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (enabled) colors.textSecondary else colors.textMuted,
                    )
                }
            }

            KeypadButton(
                label = "0",
                enabled = enabled,
                onClick = {
                    HapticsHelper.keypadDigit(view)
                    onDigit('0')
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag("keypad_digit_0"),
            )

            Surface(
                shape = RoundedCornerShape(VaultCornerRadius),
                color = colors.surface,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier
                    .weight(1f)
                    .height(58.dp)
                    .clip(RoundedCornerShape(VaultCornerRadius))
                    .clickable(
                        enabled = enabled,
                        role = Role.Button,
                        onClick = {
                            HapticsHelper.keypadBackspace(view)
                            onBackspace()
                        },
                    )
                    .semantics { contentDescription = "Backspace" }
                    .testTag("keypad_backspace"),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Backspace,
                        contentDescription = "Backspace",
                        tint = if (enabled) colors.textSecondary else colors.textMuted,
                    )
                }
            }
        }
    }
}

@Composable
private fun KeypadButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VaultTheme.colors
    Surface(
        shape = RoundedCornerShape(VaultCornerRadius),
        color = colors.surfaceRaised,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier
            .height(58.dp)
            .clip(RoundedCornerShape(VaultCornerRadius))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = VaultMonoPinStyle,
                color = if (enabled) colors.textPrimary else colors.textMuted,
            )
        }
    }
}

/**
 * Formats last unlock time as "Last unlocked today, 09:42", "Last unlocked yesterday, 18:15",
 * or "Last unlocked Dec 14, 09:42".
 */
fun formatLastUnlockedLabel(epochMs: Long?, neverUnlockedFallback: String): String {
    if (epochMs == null || epochMs <= 0L) return neverUnlockedFallback
    val nowCal = Calendar.getInstance()
    val targetCal = Calendar.getInstance().apply { timeInMillis = epochMs }
    val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    val timeStr = timeFormat.format(Date(epochMs))

    val isSameYear = nowCal.get(Calendar.YEAR) == targetCal.get(Calendar.YEAR)
    val dayDiff = nowCal.get(Calendar.DAY_OF_YEAR) - targetCal.get(Calendar.DAY_OF_YEAR)

    return when {
        isSameYear && dayDiff == 0 -> "Last unlocked today, $timeStr"
        isSameYear && dayDiff == 1 -> "Last unlocked yesterday, $timeStr"
        else -> {
            val dateStr = SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(epochMs))
            "Last unlocked $dateStr, $timeStr"
        }
    }
}

fun formatChangedDate(epochMs: Long): String {
    val dateFormat = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
    return dateFormat.format(Date(epochMs))
}
