package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.unit.dp

private val VaultMaterialDarkColorScheme = darkColorScheme(
    primary = VaultDarkPalette.accent,
    onPrimary = VaultDarkPalette.onAccent,
    primaryContainer = VaultDarkPalette.surfaceRaised,
    onPrimaryContainer = VaultDarkPalette.accent,
    secondary = VaultDarkPalette.accent,
    onSecondary = VaultDarkPalette.onAccent,
    secondaryContainer = VaultDarkPalette.surfaceRaised,
    onSecondaryContainer = VaultDarkPalette.textPrimary,
    tertiary = VaultDarkPalette.warning,
    onTertiary = VaultDarkPalette.onAccent,
    background = VaultDarkPalette.background,
    onBackground = VaultDarkPalette.textPrimary,
    surface = VaultDarkPalette.surface,
    onSurface = VaultDarkPalette.textPrimary,
    surfaceVariant = VaultDarkPalette.surfaceRaised,
    onSurfaceVariant = VaultDarkPalette.textSecondary,
    surfaceContainerLowest = VaultDarkPalette.background,
    surfaceContainerLow = VaultDarkPalette.surface,
    surfaceContainer = VaultDarkPalette.surface,
    surfaceContainerHigh = VaultDarkPalette.surfaceRaised,
    surfaceContainerHighest = VaultDarkPalette.surfaceRaised,
    outline = VaultDarkPalette.border,
    outlineVariant = VaultDarkPalette.border,
    error = VaultDarkPalette.danger,
    onError = VaultDarkPalette.textPrimary,
    errorContainer = VaultDarkPalette.surfaceRaised,
    onErrorContainer = VaultDarkPalette.danger,
)

val VaultShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp),
)

object VaultTheme {
    val colors: VaultColorPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalVaultColors.current
}

/**
 * Strictly dark-only Material 3 theme for Vault. Dynamic color is intentionally disabled.
 */
@Composable
fun VaultTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalVaultColors provides VaultDarkPalette) {
        MaterialTheme(
            colorScheme = VaultMaterialDarkColorScheme,
            typography = VaultTypography,
            shapes = VaultShapes,
            content = content,
        )
    }
}
