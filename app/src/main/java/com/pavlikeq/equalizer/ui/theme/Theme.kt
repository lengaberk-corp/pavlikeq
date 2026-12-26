package com.pavlikeq.equalizer.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Ink = Color(0xFF171816)
val Panel = Color(0xFF232421)
val Track = Color(0xFF363733)
val Muted = Color(0xFFB4B5AB)
val Cream = Color(0xFFF5F2E9)
val Paper = Color(0xFFE7E6D7)
val Signal = Color(0xFFFF864B)
val Rust = Color(0xFFBB4513)
val Graphite = Color(0xFF50534A)

private val scheme = darkColorScheme(
    primary = Signal, onPrimary = Ink, primaryContainer = Signal, onPrimaryContainer = Ink,
    secondary = Cream, onSecondary = Ink, secondaryContainer = Track, onSecondaryContainer = Cream,
    background = Ink, onBackground = Cream, surface = Panel, onSurface = Cream,
    surfaceVariant = Track, onSurfaceVariant = Muted, outline = Muted, outlineVariant = Track,
    surfaceTint = Color.Transparent
)

@Composable
fun PavlikEqTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
