package com.muse.mochibar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import ui.feice.mochi.theme.MochiColorScheme
import ui.feice.mochi.theme.MochiGlass
import ui.feice.mochi.theme.MochiGlassStyle
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.theme.mochiGlassMaterials

/**
 * Back to mochi-compose, original parameters (user v5.2:
 * mochi 按原本的来，不用特地半透明). Dark grayscale scheme
 * (same family as the photos app / cataimd), Thick liquid
 * glass with the original 0.32 black tint.
 */
private val darkScheme = MochiColorScheme(
    isDark = true,
    primary = Color(0xFFF0F0F0),
    onPrimary = Color(0xFF111111),
    primaryContainer = Color(0xFF3A3A3A),
    onPrimaryContainer = Color(0xFFF0F0F0),
    inversePrimary = Color(0xFF111111),
    secondary = Color(0xFFC6C6C6),
    onSecondary = Color(0xFF111111),
    secondaryContainer = Color(0xFF3A3A3A),
    onSecondaryContainer = Color(0xFFC6C6C6),
    tertiary = Color(0xFFC6C6C6),
    onTertiary = Color(0xFF111111),
    tertiaryContainer = Color(0xFF3A3A3A),
    onTertiaryContainer = Color(0xFFC6C6C6),
    background = Color(0xFF111111),
    onBackground = Color(0xFFE6E6E6),
    surface = Color(0xFF111111),
    onSurface = Color(0xFFE6E6E6),
    surfaceVariant = Color(0xFF2E2E2E),
    onSurfaceVariant = Color(0xFFA8A8A8),
    surfaceTint = Color(0xFFF0F0F0),
    inverseSurface = Color(0xFFE6E6E6),
    inverseOnSurface = Color(0xFF2E2E2E),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
    outline = Color(0xFF8E8E8E),
    outlineVariant = Color(0xFF3A3A3A),
    scrim = Color(0xFF000000),
    shadow = Color(0xFF000000),
    surfaceBright = Color(0xFF3A3A3A),
    surfaceDim = Color(0xFF111111),
    surfaceContainerLowest = Color(0xFF0A0A0A),
    surfaceContainerLow = Color(0xFF1A1A1A),
    surfaceContainer = Color(0xFF1E1E1E),
    surfaceContainerHigh = Color(0xFF282828),
    surfaceContainerHighest = Color(0xFF323232),
)

@Composable
fun MochiBarTheme(content: @Composable () -> Unit) {
    val materials = remember {
        mochiGlassMaterials(
            glass = MochiGlass(
                style = MochiGlassStyle.Thick,
                tint = Color.Black.copy(alpha = 0.32f),
            ),
        )
    }
    MochiTheme(
        colors = darkScheme,
        materials = materials,
        systemBarAppearance = false,
        content = content,
    )
}
