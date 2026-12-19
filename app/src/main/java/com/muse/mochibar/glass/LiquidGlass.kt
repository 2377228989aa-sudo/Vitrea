package com.muse.mochibar.glass

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy

/**
 * v6.5 liquid glass from a mature GitHub library, applied
 * locally (history full-screen surface + share panel) so the
 * v6.4 baseline — island morph, water-wave intake, interwoven
 * ring, favourites, sound — is untouched.
 *
 * Library choice (evaluated 2026-12-19):
 * - chrisbanes Haze 2.2 (haze-glass: Regular/Clear glass,
 *   container fusion) is the most mature, but its artifacts
 *   are built with Kotlin 2.4.21; this project is Kotlin
 *   2.3.21 / AGP 9.0.1 / Gradle 9.3. Upgrading Kotlin alone
 *   fails (plugin needs newer Gradle APIs), and Gradle 9.5/9.6
 *   breaks AGP 9.0.1 (getIsolatedProjects) — a full toolchain
 *   overhaul, too risky to force for one material.
 * - skydoves Cloudy: no resolvable Maven coordinates found.
 * - Kyant0 Backdrop 1.0.6 (io.github.kyant0:backdrop): built
 *   with Kotlin 2.3.10, already proven compatible in v4.9,
 *   real backdrop sampling with vibrancy + blur + lens
 *   refraction. v6.5 local surfaces; v6.6 user asked to bring it
 *   back for ALL interactive elements (see LiquidGlassButton).
 *
 * Self-sampling guard: the [LayerBackdrop] source is ONLY the
 * main Canvas (home/poster content). Glass surfaces live in
 * sibling overlays above it and are never part of the source,
 * so a surface can never sample itself (the empty-GPU-layer
 * black-glass / native-abort lesson). Below API 33 the lens
 * shader path is unavailable, so we fall back to the mochi
 * glass panel material instead of risking a broken layer.
 */
@Composable
fun rememberContentBackdrop(): LayerBackdrop = rememberLayerBackdrop()

/** Real-sampling liquid-glass panel (Kyant Backdrop). */
@Composable
fun LiquidGlassPanel(
    backdrop: Backdrop?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 28.dp,
    tintAlpha: Float = 0.34f,
    // v6.7 lite: while a big surface is travelling (history
    // expansion) drop vibrancy+lens and shrink the blur — the
    // full-screen backdrop pass is the frame cost; full glass
    // returns the moment it settles.
    lite: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    if (backdrop == null || Build.VERSION.SDK_INT < 33) {
        MochiGlassPanel(modifier = modifier,
            cornerRadius = cornerRadius, content = content)
        return
    }
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier
            .clip(shape)
            .drawBackdrop(
                backdrop = backdrop,
                shape = { shape },
                effects = {
                    if (lite) {
                        blur(7.dp.toPx())
                    } else {
                        vibrancy()
                        blur(14.dp.toPx())
                        lens(22.dp.toPx(), 30.dp.toPx())
                    }
                },
                onDrawSurface = {
                    drawRect(Color.Black.copy(alpha = tintAlpha))
                },
            ),
        content = content,
    )
}

/**
 * v6.6 global liquid-glass button (user: 之前的版本中使用过一次
 * 液态玻璃，再拿来使用一下，全局交互元素都使用): every
 * interactive element — island button, 历史/分享， shelf 关闭/画廊，
 * save icon + save options + cancel, share options, history
 * 关闭 capsule, bottom action — uses the Kyant0 Backdrop real
 * refraction material from v4.9/v6.5. The island body itself
 * (Canvas morph, water-wave intake, interwoven ring) is drawn
 * underneath unchanged; this supplies only the glass surface +
 * press feedback on top of it.
 *
 * Self-sampling guard unchanged: [backdrop] is only the main
 * content Canvas; buttons are sibling overlays above it and
 * never part of the source. API < 33 falls back to the mochi
 * glass button so the control always works.
 */
@Composable
fun LiquidGlassButton(
    backdrop: Backdrop?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 999.dp,
    pressScale: Float = 0.97f,
    contentPadding: PaddingValues =
        PaddingValues(0.dp),
    enabled: Boolean = true,
    tintAlpha: Float = 0.30f,
    lite: Boolean = false,
    // v6.7 explicit shape (per-corner radii for the island
    // landing on the device screen corners)
    shape: Shape? = null,
    content: @Composable RowScope.() -> Unit,
) {
    if (backdrop == null || Build.VERSION.SDK_INT < 33) {
        MochiGlassButton(
            onClick = onClick, modifier = modifier,
            cornerRadius = cornerRadius, pressScale = pressScale,
            contentPadding = contentPadding, enabled = enabled,
            content = content)
        return
    }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val shape = shape ?: RoundedCornerShape(cornerRadius)
    // wrap-content buttons (save icon, capsules) carry real
    // padding; sized buttons (island, rows, bottom) fill theirs
    val wrap = contentPadding !=
        PaddingValues(0.dp)
    Box(
        modifier
            .graphicsLayer {
                val sc = if (pressed && enabled) pressScale else 1f
                scaleX = sc; scaleY = sc
            }
            .clip(shape)
            .drawBackdrop(
                backdrop = backdrop,
                shape = { shape },
                effects = {
                    if (lite) {
                        blur(6.dp.toPx())
                    } else {
                        vibrancy()
                        blur(10.dp.toPx())
                        lens(16.dp.toPx(), 22.dp.toPx())
                    }
                },
                onDrawSurface = {
                    drawRect(Color.Black.copy(alpha = tintAlpha))
                },
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = if (wrap)
                Modifier.padding(contentPadding)
            else Modifier.fillMaxSize().padding(contentPadding),
            horizontalArrangement =
                Arrangement.Center,
            verticalAlignment =
                Alignment.CenterVertically,
            content = content,
        )
    }
}
