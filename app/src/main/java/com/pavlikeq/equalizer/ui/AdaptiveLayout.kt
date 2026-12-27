package com.pavlikeq.equalizer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Lightweight adaptive window size classification (zero external WindowSizeClass dependency).
 */
enum class WindowWidthClass {
    COMPACT,   // < 600.dp (phones portrait)
    MEDIUM,    // 600..839.dp (large phones landscape, foldables, small tablets)
    EXPANDED   // >= 840.dp (tablets, desktops)
}

data class AdaptiveLayoutSpec(
    val widthClass: WindowWidthClass,
    val isLandscape: Boolean,
    val isShortHeight: Boolean
) {
    /** Use two-pane layouts on wide screens or landscape phones. */
    val useTwoPane: Boolean
        get() = widthClass != WindowWidthClass.COMPACT || (isLandscape && widthClass == WindowWidthClass.COMPACT)

    /** Use left NavigationRail instead of bottom tab bar on medium/expanded screens. */
    val useNavigationRail: Boolean
        get() = widthClass == WindowWidthClass.EXPANDED || (widthClass == WindowWidthClass.MEDIUM && isLandscape)
}

object AdaptiveLayout {
    fun classify(maxWidth: Dp, maxHeight: Dp): AdaptiveLayoutSpec {
        val widthClass = when {
            maxWidth >= 840.dp -> WindowWidthClass.EXPANDED
            maxWidth >= 600.dp -> WindowWidthClass.MEDIUM
            else -> WindowWidthClass.COMPACT
        }
        val isLandscape = maxWidth > maxHeight
        val isShortHeight = maxHeight < 520.dp
        return AdaptiveLayoutSpec(
            widthClass = widthClass,
            isLandscape = isLandscape,
            isShortHeight = isShortHeight
        )
    }
}
