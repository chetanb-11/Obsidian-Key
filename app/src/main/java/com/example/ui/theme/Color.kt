package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Vault dark-only semantic palette.
 * No dynamic Material You colors, no gradients, no emoji.
 */
@Immutable
data class VaultColorPalette(
    val background: Color = Color(0xFF0E1013),
    val surface: Color = Color(0xFF16191D),
    val surfaceRaised: Color = Color(0xFF1E2227),
    val border: Color = Color(0xFF2A2F35),
    val textPrimary: Color = Color(0xFFE6E8EB),
    val textSecondary: Color = Color(0xFF9AA1A9),
    val textMuted: Color = Color(0xFF6B727A),
    val accent: Color = Color(0xFF4A9C97),
    val onAccent: Color = Color(0xFF0E1013),
    val warning: Color = Color(0xFFC9A24A),
    val danger: Color = Color(0xFFC4544F),
)

val VaultDarkPalette = VaultColorPalette()

val LocalVaultColors = staticCompositionLocalOf { VaultDarkPalette }
