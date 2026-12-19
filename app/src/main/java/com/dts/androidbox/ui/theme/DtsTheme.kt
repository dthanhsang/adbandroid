package com.dts.androidbox.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Bảng màu Liquid Glass đồng bộ 100% với FBTheme bên bản DTS iOS.
 */
@Immutable
data class DtsPalette(
    val isDark: Boolean,
    val bgTop: Color,
    val bgBottom: Color,
    val card: Color,
    val cardElevated: Color,
    val inputBg: Color,
    val border: Color,
    val accent: Color,
    val accentDark: Color,
    val accentSoft: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val success: Color,
    val successSoft: Color,
    val warning: Color,
    val danger: Color,
    val dangerSoft: Color,
    val dockBg: Color,
    val terminalBg: Color,
    val terminalGreen: Color,
    val terminalBlue: Color,
    val terminalRed: Color,
    val terminalText: Color
)

private val LightPalette = DtsPalette(
    isDark = false,
    bgTop = Color(0xFFE9F2FC),          // iOS FBTheme.canvas light
    bgBottom = Color(0xFFD8E8FC),       // iOS FBTheme.canvasAccent light
    card = Color(0xD1FFFFFF),           // white 0.82
    cardElevated = Color(0xF2FFFFFF),
    inputBg = Color(0xD9EAF1FB),
    border = Color(0xE0FFFFFF),         // white 0.88
    accent = Color(0xFF1877F2),         // iOS FBTheme.blue
    accentDark = Color(0xFF0D5FD1),     // gradient end for active dock pill
    accentSoft = Color(0xFFE7F3FF),     // iOS FBTheme.blueSoft light
    textPrimary = Color(0xFF1C1E21),    // iOS FBTheme.textPrimary light
    textSecondary = Color(0xFF65676B),  // iOS FBTheme.textSecondary light
    success = Color(0xFF31A24C),        // iOS FBTheme.green
    successSoft = Color(0xFFE6F5E9),    // iOS FBTheme.greenSoft light
    warning = Color(0xFFFF9500),        // iOS FBTheme.amber
    danger = Color(0xFFFA383E),         // iOS FBTheme.red
    dangerSoft = Color(0xFFFFEAEB),     // iOS FBTheme.redSoft light
    dockBg = Color(0xE6F7FAFF),
    terminalBg = Color(0xFF18191A),
    terminalGreen = Color(0xFF54E58B),
    terminalBlue = Color(0xFF6EB7FF),
    terminalRed = Color(0xFFFF7377),
    terminalText = Color(0xFFE8EAEE)
)

private val DarkPalette = DtsPalette(
    isDark = true,
    bgTop = Color(0xFF090E19),          // iOS FBTheme.canvas dark
    bgBottom = Color(0xFF111E35),       // iOS FBTheme.canvasAccent dark
    card = Color(0xC7172032),           // (0.09, 0.125, 0.196, 0.78)
    cardElevated = Color(0xE61B263B),
    inputBg = Color(0xB8253149),
    border = Color(0x3880AEF2),         // (0.50, 0.68, 0.95, 0.22)
    accent = Color(0xFF1877F2),         // iOS FBTheme.blue
    accentDark = Color(0xFF0D5FD1),
    accentSoft = Color(0xFF1A3357),     // iOS FBTheme.blueSoft dark
    textPrimary = Color(0xFFE4E6EB),    // iOS FBTheme.textPrimary dark
    textSecondary = Color(0xFFB0B3B8),  // iOS FBTheme.textSecondary dark
    success = Color(0xFF31A24C),        // iOS FBTheme.green
    successSoft = Color(0xFF183E22),    // iOS FBTheme.greenSoft dark
    warning = Color(0xFFFF9500),        // iOS FBTheme.amber
    danger = Color(0xFFFA383E),         // iOS FBTheme.red
    dangerSoft = Color(0xFF4F1E20),     // iOS FBTheme.redSoft dark
    dockBg = Color(0xE60D1424),
    terminalBg = Color(0xFF18191A),
    terminalGreen = Color(0xFF54E58B),
    terminalBlue = Color(0xFF6EB7FF),
    terminalRed = Color(0xFFFF7377),
    terminalText = Color(0xFFE8EAEE)
)

val LocalDtsPalette = staticCompositionLocalOf { LightPalette }

@Composable
fun DtsTheme(darkMode: Boolean, content: @Composable () -> Unit) {
    val palette = if (darkMode) DarkPalette else LightPalette
    val colorScheme = if (darkMode) {
        darkColorScheme(
            primary = palette.accent,
            background = palette.bgTop,
            surface = palette.card,
            onPrimary = Color.White,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            error = palette.danger
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            background = palette.bgTop,
            surface = palette.card,
            onPrimary = Color.White,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            error = palette.danger
        )
    }

    CompositionLocalProvider(LocalDtsPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}
