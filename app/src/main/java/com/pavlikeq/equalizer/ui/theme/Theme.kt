package com.pavlikeq.equalizer.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = NeonCyan,
    onPrimary = Color(0xFF00363D),
    primaryContainer = Color(0xFF004F58),
    onPrimaryContainer = Color(0xFF9CF0FF),
    secondary = NeonPurple,
    onSecondary = Color(0xFF380066),
    secondaryContainer = Color(0xFF560099),
    onSecondaryContainer = Color(0xFFEADBFF),
    tertiary = NeonTeal,
    onTertiary = Color(0xFF00382E),
    tertiaryContainer = Color(0xFF005143),
    onTertiaryContainer = Color(0xFF70F8DC),
    background = AudiophileBackground,
    onBackground = TextPrimary,
    surface = AudiophileSurface,
    onSurface = TextPrimary,
    surfaceVariant = AudiophileSurfaceVariant,
    onSurfaceVariant = TextSecondary,
    outline = AudiophileCardBorder,
    error = Color(0xFFFF5252),
    onError = Color(0xFF690005)
)

@Composable
fun PavlikEqTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = DarkColorScheme,
        content = content
    )
}
