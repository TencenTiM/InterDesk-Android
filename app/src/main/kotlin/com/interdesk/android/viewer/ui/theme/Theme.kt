package com.interdesk.android.viewer.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.interdesk.android.viewer.transport.AppAppearanceMode

@Immutable
data class InterDeskPalette(
    val isDark: Boolean,
    val bg: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val accent: Color,
    val textPrimary: Color,
    val textSecondary: Color
)

private val DarkPalette = InterDeskPalette(
    isDark = true,
    bg = Color(0xFF0B0E14),
    surface = Color(0xFF161B22),
    surfaceElevated = Color(0xFF222730),
    accent = Color(0xFF0A84FF),
    textPrimary = Color(0xFFF0F6FC),
    textSecondary = Color(0xFF8E96A4)
)

private val LightPalette = InterDeskPalette(
    isDark = false,
    bg = Color(0xFFF2F2F7),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFE5E5EA),
    accent = Color(0xFF007AFF),
    textPrimary = Color(0xFF111827),
    textSecondary = Color(0xFF6B7280)
)

val LocalInterDeskColors = staticCompositionLocalOf { DarkPalette }

val InterDeskBg: Color
    @Composable @ReadOnlyComposable get() = LocalInterDeskColors.current.bg

val InterDeskSurface: Color
    @Composable @ReadOnlyComposable get() = LocalInterDeskColors.current.surface

val InterDeskSurfaceElevated: Color
    @Composable @ReadOnlyComposable get() = LocalInterDeskColors.current.surfaceElevated

val InterDeskAccent: Color
    @Composable @ReadOnlyComposable get() = LocalInterDeskColors.current.accent

val InterDeskTextPrimary: Color
    @Composable @ReadOnlyComposable get() = LocalInterDeskColors.current.textPrimary

val InterDeskTextSecondary: Color
    @Composable @ReadOnlyComposable get() = LocalInterDeskColors.current.textSecondary

val InterDeskGreen = Color(0xFF22C55E)
val InterDeskOrange = Color(0xFFF59E0B)
val InterDeskRed = Color(0xFFEF4444)

private val InterDeskDarkScheme = darkColorScheme(
    primary = DarkPalette.accent,
    onPrimary = Color.White,
    background = DarkPalette.bg,
    onBackground = DarkPalette.textPrimary,
    surface = DarkPalette.surface,
    onSurface = DarkPalette.textPrimary,
    surfaceVariant = DarkPalette.surfaceElevated,
    onSurfaceVariant = DarkPalette.textSecondary,
    error = InterDeskRed
)

private val InterDeskLightScheme = lightColorScheme(
    primary = LightPalette.accent,
    onPrimary = Color.White,
    background = LightPalette.bg,
    onBackground = LightPalette.textPrimary,
    surface = LightPalette.surface,
    onSurface = LightPalette.textPrimary,
    surfaceVariant = LightPalette.surfaceElevated,
    onSurfaceVariant = LightPalette.textSecondary,
    error = InterDeskRed
)

@Composable
fun InterDeskTheme(
    appearanceMode: AppAppearanceMode = AppAppearanceMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val isDark = when (appearanceMode) {
        AppAppearanceMode.SYSTEM -> isSystemInDarkTheme()
        AppAppearanceMode.LIGHT -> false
        AppAppearanceMode.DARK -> true
    }
    val palette = if (isDark) DarkPalette else LightPalette
    val colorScheme = if (isDark) InterDeskDarkScheme else InterDeskLightScheme

    CompositionLocalProvider(LocalInterDeskColors provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}
