package com.pavlikeq.equalizer.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import java.util.Locale

/**
 * User-selectable app UI language persisted across restarts.
 *
 * Default when unset: Russian if the system locale is Russian, otherwise English.
 */
enum class AppLanguage(val tag: String) {
    ENGLISH("en"),
    RUSSIAN("ru");

    fun toLocale(): Locale = Locale(tag)

    companion object {
        fun fromTagOrNull(raw: String?): AppLanguage? {
            if (raw.isNullOrBlank()) return null
            return entries.firstOrNull {
                it.name.equals(raw, ignoreCase = true) ||
                    it.tag.equals(raw, ignoreCase = true)
            }
        }

        fun resolveSystemDefault(systemLocale: Locale = Locale.getDefault()): AppLanguage =
            if (systemLocale.language.equals("ru", ignoreCase = true)) RUSSIAN else ENGLISH

        fun resolve(stored: String?, systemLocale: Locale = Locale.getDefault()): AppLanguage =
            fromTagOrNull(stored) ?: resolveSystemDefault(systemLocale)
    }
}

/**
 * User-selectable theme preference persisted across restarts and backups.
 */
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK;

    companion object {
        fun fromNameOrDefault(raw: String?, default: ThemeMode = SYSTEM): ThemeMode {
            if (raw.isNullOrBlank()) return default
            return entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: default
        }
    }
}

// Preserved legacy dark tokens (default dark brand palette).
val Ink = Color(0xFF171816)
val Panel = Color(0xFF232421)
val Track = Color(0xFF363733)
val Muted = Color(0xFFB4B5AB)
val Cream = Color(0xFFF5F2E9)
val Paper = Color(0xFFE7E6D7)
val Signal = Color(0xFFFF8A50)
val Rust = Color(0xFFBB4513)
val Graphite = Color(0xFF50534A)

/**
 * Complete semantic design tokens supporting Dark and Light themes with high contrast.
 */
@Immutable
data class PavlikEqColors(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val track: Color,
    val border: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textDisabled: Color,
    val accent: Color,
    val accentStrong: Color,
    val accentContent: Color,
    val warning: Color,
    val error: Color,
    val success: Color,
    val chartPaper: Color,
    val chartGrid: Color,
    val chartZero: Color,
    val chartCombined: Color,
    val chartCombinedFill: Color,
    val chartAnalytical: Color,
    val chartProjected: Color,
    val chartAutoEq: Color,
    val chartHeadroom: Color,
    val chartSelection: Color,
    val chartLabel: Color,
    val vizAmber: Color
)

val DarkPavlikColors = PavlikEqColors(
    isDark = true,
    background = Ink,
    surface = Panel,
    surfaceElevated = Color(0xFF2C2E2A),
    track = Track,
    border = Color(0xFF43453E),
    textPrimary = Cream,
    textSecondary = Muted,
    textDisabled = Color(0xFF7D7E76),
    accent = Signal,
    accentStrong = Rust,
    accentContent = Ink,
    warning = Color(0xFFF4B860),
    error = Color(0xFFFF7A59),
    success = Color(0xFF8CD17D),
    chartPaper = Paper,
    chartGrid = Color(0x3650534A),
    chartZero = Color(0x9950534A),
    chartCombined = Rust,
    chartCombinedFill = Rust.copy(alpha = 0.11f),
    chartAnalytical = Color(0xFF1F5E5B),
    chartProjected = Color(0xFF7C3AED),
    chartAutoEq = Graphite,
    chartHeadroom = Color(0xFF9A3412),
    chartSelection = Rust.copy(alpha = 0.55f),
    chartLabel = Color(0xFF42453D),
    vizAmber = Color(0xFFFFCD91)
)

val LightPavlikColors = PavlikEqColors(
    isDark = false,
    background = Color(0xFFF6F5F1),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFF0EFEA),
    track = Color(0xFFE3E2DB),
    border = Color(0xFFCFCEC5),
    textPrimary = Color(0xFF2B2D29),
    textSecondary = Color(0xFF6B6D65),
    textDisabled = Color(0xFF9E9F97),
    accent = Signal,
    accentStrong = Color(0xFFEC7A43),
    accentContent = Ink,
    warning = Color(0xFFB7791F),
    error = Color(0xFFC53B31),
    success = Color(0xFF3E8E41),
    chartPaper = Color(0xFFFAF9F4),
    chartGrid = Color(0x284B4E45),
    chartZero = Color(0x704B4E45),
    chartCombined = Color(0xFFEC7A43),
    chartCombinedFill = Signal.copy(alpha = 0.16f),
    chartAnalytical = Color(0xFF1F7A75),
    chartProjected = Color(0xFF7C3AED),
    chartAutoEq = Color(0xFF6E7168),
    chartHeadroom = Color(0xFFB7791F),
    chartSelection = Signal.copy(alpha = 0.55f),
    chartLabel = Color(0xFF4A4D45),
    vizAmber = Color(0xFFFFC19E)
)

private val DarkScheme = darkColorScheme(
    primary = Signal,
    onPrimary = Ink,
    primaryContainer = Signal,
    onPrimaryContainer = Ink,
    secondary = Cream,
    onSecondary = Ink,
    secondaryContainer = Track,
    onSecondaryContainer = Cream,
    background = Ink,
    onBackground = Cream,
    surface = Panel,
    onSurface = Cream,
    surfaceVariant = Track,
    onSurfaceVariant = Muted,
    outline = Muted,
    outlineVariant = Track,
    error = Color(0xFFFF7A59),
    onError = Ink,
    surfaceTint = Color.Transparent
)

private val LightScheme = lightColorScheme(
    primary = Signal,
    onPrimary = Ink,
    primaryContainer = Color(0xFFFFE2D4),
    onPrimaryContainer = Color(0xFF3A1604),
    secondary = Color(0xFF4A4D45),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEFECE4),
    onSecondaryContainer = Color(0xFF2B2D29),
    background = Color(0xFFF6F5F1),
    onBackground = Color(0xFF2B2D29),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF2B2D29),
    surfaceVariant = Color(0xFFECEAE2),
    onSurfaceVariant = Color(0xFF6B6D65),
    outline = Color(0xFF8B8D84),
    outlineVariant = Color(0xFFE3E2DB),
    error = Color(0xFFC53B31),
    onError = Color(0xFFFFFFFF),
    surfaceTint = Color.Transparent
)

val LocalPavlikColors = staticCompositionLocalOf { DarkPavlikColors }

object PavlikTheme {
    val colors: PavlikEqColors
        @Composable
        @ReadOnlyComposable
        get() = LocalPavlikColors.current
}

fun resolveIsDark(mode: ThemeMode, systemIsDark: Boolean): Boolean = when (mode) {
    ThemeMode.SYSTEM -> systemIsDark
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

/**
 * Builds the full semantic palette for [isDark] using the selected [accentHex].
 * For the default Orange preset (`#FF8A50`), preserves the signature Rust/Amber balance.
 * For any other preset or custom color, derives accessible foreground, strong chart/viz
 * stroke, and highlight tint values automatically.
 */
fun buildPavlikColors(
    isDark: Boolean,
    accentHex: String = AccentColors.DEFAULT_HEX
): PavlikEqColors {
    val normalized = AccentColors.normalizeHex(accentHex) ?: AccentColors.DEFAULT_HEX
    val isDefaultOrange = normalized.equals(AccentColors.DEFAULT_HEX, ignoreCase = true)
    val base = if (isDark) DarkPavlikColors else LightPavlikColors
    if (isDefaultOrange) {
        return base
    }
    val rawAccent = AccentColors.colorFromHex(normalized)
    return if (isDark) {
        val strong = AccentColors.deriveStrongAccent(rawAccent, isDark = true)
        val content = AccentColors.pickContentColor(rawAccent, darkCandidate = Ink, lightCandidate = Color.White)
        val highlight = AccentColors.deriveVizHighlight(rawAccent, isDark = true)
        base.copy(
            accent = rawAccent,
            accentStrong = strong,
            accentContent = content,
            chartCombined = strong,
            chartCombinedFill = strong.copy(alpha = 0.12f),
            chartSelection = strong.copy(alpha = 0.55f),
            vizAmber = highlight
        )
    } else {
        // Use the exact selected accent color in Light mode as well (no darkening/inversion).
        val strong = AccentColors.deriveStrongAccent(rawAccent, isDark = false)
        val content = AccentColors.pickContentColor(rawAccent, darkCandidate = Ink, lightCandidate = Color.White)
        val highlight = AccentColors.deriveVizHighlight(rawAccent, isDark = false)
        base.copy(
            accent = rawAccent,
            accentStrong = strong,
            accentContent = content,
            chartCombined = strong,
            chartCombinedFill = rawAccent.copy(alpha = 0.16f),
            chartSelection = rawAccent.copy(alpha = 0.55f),
            vizAmber = highlight
        )
    }
}

fun buildColorScheme(palette: PavlikEqColors): ColorScheme {
    return if (palette.isDark) {
        DarkScheme.copy(
            primary = palette.accent,
            onPrimary = palette.accentContent,
            primaryContainer = palette.accent,
            onPrimaryContainer = palette.accentContent
        )
    } else {
        val container = AccentColors.deriveLightContainer(palette.accent)
        val onContainer = AccentColors.pickContentColor(container, darkCandidate = Color(0xFF1B1C19), lightCandidate = Color.White)
        LightScheme.copy(
            primary = palette.accent,
            onPrimary = palette.accentContent,
            primaryContainer = container,
            onPrimaryContainer = onContainer
        )
    }
}

@Composable
fun PavlikEqTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    accentColorHex: String = AccentColors.DEFAULT_HEX,
    content: @Composable () -> Unit
) {
    val isDark = resolveIsDark(themeMode, isSystemInDarkTheme())
    val palette = remember(isDark, accentColorHex) {
        buildPavlikColors(isDark = isDark, accentHex = accentColorHex)
    }
    val scheme = remember(palette) {
        buildColorScheme(palette)
    }
    CompositionLocalProvider(LocalPavlikColors provides palette) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
