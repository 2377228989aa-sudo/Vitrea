package com.muse.mochibar.glass

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonDefaults
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.effect.glass.LocalMochiBackdrop
import ui.feice.mochi.effect.glass.MochiGlassSurface
import ui.feice.mochi.theme.MochiGlass
import ui.feice.mochi.theme.MochiGlassStyle

/**
 * mochi-compose as-is (user v5.2: mochi 按原本的来，不用特地
 * 半透明). The v4.8 deliberate-transparency hack (transparent
 * container + self-drawn translucent underlay) is removed;
 * buttons and panels use mochi's original Glass style, default
 * colours and theme material (Thick, 0.32 black tint).
 *
 * The only retained guard is LocalMochiBackdrop = null: an
 * unrecorded layer backdrop sampled by glass is an empty GPU
 * layer (black glass / native abort on the user's Xiaomi 15,
 * photos-app lesson); null is the library's own default and
 * does not change the look.
 */
@Composable
fun MochiGlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 999.dp,
    pressScale: Float = 0.97f,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    CompositionLocalProvider(LocalMochiBackdrop provides null) {
        MochiButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            style = MochiButtonStyle.Glass,
            colors = MochiButtonDefaults.colors(MochiButtonStyle.Glass),
            cornerRadius = cornerRadius,
            contentPadding = contentPadding,
            minHeight = 0.dp,
            behavior = MochiButtonDefaults.behavior(
                pressScale = pressScale,
                follow = if (pressScale >= 1f) 0.dp else 3.dp,
            ),
            content = content,
        )
    }
}

/** mochi glass panel (history/share pages, dialogs), original
 *  material, null backdrop (never self-sampling). */
@Composable
fun MochiGlassPanel(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    CompositionLocalProvider(LocalMochiBackdrop provides null) {
        MochiGlassSurface(
            modifier = modifier,
            material = MochiGlass(
                style = MochiGlassStyle.Thick,
                tint = Color.Black.copy(alpha = 0.32f),
            ),
            backdrop = null,
            cornerRadius = cornerRadius,
            content = content,
        )
    }
}
