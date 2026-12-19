package com.dts.androidbox.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class DtsPalette(
    val isDark: Boolean,
    val bgTop: Color,
    val bgBottom: Color,
    val card: Color,
    val cardElevated: Color,
    val border: Color,
    val accent: Color,
    val accentSoft: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val dockBg: Color
)

private val LightPalette = DtsPalette(
    isDark = false,
    bgTop = Color(0xFFEEF4FF),
    bgBottom = Color(0xFFE3ECFA),
    card = Color(0xD9FFFFFF),
    cardElevated = Color(0xF5FFFFFF),
    border = Color(0x331D4ED8),
    accent = Color(0xFF1D4ED8),
    accentSoft = Color(0x1F1D4ED8),
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF475569),
    success = Color(0xFF16A34A),
    warning = Color(0xFFD97706),
    danger = Color(0xFFDC2626),
    dockBg = Color(0xEBFFFFFF)
)

private val DarkPalette = DtsPalette(
    isDark = true,
    bgTop = Color(0xFF0B1120),
    bgBottom = Color(0xFF111827),
    card = Color(0xCC1E293B),
    cardElevated = Color(0xF01E293B),
    border = Color(0x3360A5FA),
    accent = Color(0xFF60A5FA),
    accentSoft = Color(0x2E3B82F6),
    textPrimary = Color(0xFFF1F5F9),
    textSecondary = Color(0xFF94A3B8),
    success = Color(0xFF22C55E),
    warning = Color(0xFFF59E0B),
    danger = Color(0xFFEF4444),
    dockBg = Color(0xEB0F172A)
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
