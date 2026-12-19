package com.muse.mochibar.render

import android.graphics.Color as AColor
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import com.muse.mochibar.card.PhotoCard
import kotlin.math.abs
import kotlin.math.sin

/**
 * Home pixel-surge background.
 *
 * v4.5 (user: 在 app 首页加入渐变流动像素背景图，用居中图片取色，
 * 下深上浅，在首页滑动图片时，背景流动变色): palette extracted
 * once per card from its pre-sampled pixel grid, cached by the
 * caller; the two palettes are the centred card and its swipe
 * neighbour and [frac] is the fractional home-page position, so
 * colours flow continuously while swiping instead of hard-cutting.
 *
 * v4.6 (user: 像素涌动…背景试着弄成这样，流速慢一点，渐变和
 * 过渡还是要有): the surface becomes a regular grid of small
 * mosaic tiles warped by a slow diagonal wave — tiles at the
 * crest grow, brighten and overlap, tiles far from the crest
 * shrink to sparse dots dissolving into the deep base, thin
 * dark seams between tiles, a hint of iridescent sheen on the
 * crest slope. Imitating the reference's spirit, not its assets:
 * the crest surges across and back on a slow ~5.6s breath
 * (reference ~2.5s, user asked slower) with gentler brightness
 * swing. Colours still come from the centred photo (crest core
 * = primary lifted, outskirts = secondary/deep), the 下深上浅
 * vertical gradient stays, and swipe colour transition stays.
 *
 * Rendering is direct rects on the native canvas with one reused
 * Paint/RectF — ~2k small rects, zero per-frame allocation.
 * Overall darkened so title / glass button stay readable.
 *
 * v4.8 (user: 把首页背景改成 ascll 风格，加上风吹动的效果，
 * 依旧是居中图片取色): the mosaic tiles become an ASCII
 * character field, shaped after the user's ASCII grass-wave
 * reference (spirit, not assets): full-frame texture, no
 * horizon, 4-5 alternating light/dark diagonal bands rising
 * left-bottom to right-top like wind-combed hair. The bands
 * stay anchored — flow comes from bright patches inside the
 * texture slowly swelling/shrinking and local patches turning
 * like a fish-school vortex (direction field), brightness
 * breathing at a calm pace. Glyph density follows brightness
 * ( . · : ; + * x % # @ ): bright crests dense near-solid,
 * dark troughs sparse dots over the deep base, wide soft
 * transitions, colour synced to brightness. The reference's
 * greens map onto the centred photo's palette (highlight =
 * primary lifted, trough = deep shade); 下深上浅 and swipe
 * colour transition unchanged. One reused monospace Paint +
 * pre-built glyph strings: zero per-frame allocation.
 *
 * v4.9 (user: 首页壁纸像素颗粒风格就行，不固定风格): the
 * ASCII field retires; the wallpaper is fine pixel grain —
 * a dense grid of tiny square grains whose size/brightness
 * follow a slow flowing field, colours still sampled from
 * the centred photo (multi-hue palette, 下深上浅, swipe
 * colour transition). Deliberately not a fixed motif: just
 * delicate flowing pixel grain.
 */
class HomeBackground {

    // v4.7: richer palette (user: 首页背景取色再丰富一点) — five
    // hues per photo so the surge has multi-colour layers instead
    // of one dark monochrome wash (v4.6 recording: near-black).
    data class Palette(val primary: Int, val secondary: Int,
                       val accent: Int, val tertiary: Int,
                       val complement: Int)

    companion object {
        /** No selection yet: deep neutral slate/teal. */
        val NEUTRAL = Palette(
            0xFF3E7C8C.toInt(), 0xFF2A4A6B.toInt(), 0xFF9FD4E8.toInt(),
            0xFF6B5B9E.toInt(), 0xFFC98A5A.toInt())

        /**
         * Extract a card's palette from its 72x96 sample grid.
         * Primary/secondary are the strongest saturation-weighted
         * hue bins (secondary must sit at a different hue);
         * accent is the brightest vivid sample cluster. Falls
         * back to the plain average for near-grey photos.
         */
        fun paletteOf(card: PhotoCard): Palette {
            val bins = 12
            val weight = FloatArray(bins)
            val sumR = FloatArray(bins); val sumG = FloatArray(bins)
            val sumB = FloatArray(bins)
            var avgR = 0f; var avgG = 0f; var avgB = 0f
            var accR = 0f; var accG = 0f; var accB = 0f; var accW = 0f
            val hsv = FloatArray(3)
            val s = card.samples
            var i = 0
            while (i < s.size) {
                val c = s[i]
                val r = AColor.red(c); val g = AColor.green(c)
                val b = AColor.blue(c)
                avgR += r; avgG += g; avgB += b
                AColor.colorToHSV(c, hsv)
                val sat = hsv[1]; val value = hsv[2]
                // vivid mid-bright pixels speak for the photo;
                // near-black / blown-white pixels stay quiet
                val w = sat * sat * (0.25f + 0.75f * value)
                if (w > 0.01f) {
                    val bin = ((hsv[0] / 360f) * bins).toInt()
                        .coerceIn(0, bins - 1)
                    weight[bin] += w
                    sumR[bin] += r * w; sumG[bin] += g * w
                    sumB[bin] += b * w
                    val aw = sat * sat * value * value
                    accR += r * aw; accG += g * aw; accB += b * aw
                    accW += aw
                }
                i += 2 // half the grid is plenty for a palette
            }
            val n = (s.size / 2).coerceAtLeast(1)
            val avg = AColor.rgb(
                (avgR / n).toInt().coerceIn(0, 255),
                (avgG / n).toInt().coerceIn(0, 255),
                (avgB / n).toInt().coerceIn(0, 255))
            fun binColor(bin: Int): Int {
                val w = weight[bin]
                if (w <= 0f) return avg
                return AColor.rgb(
                    (sumR[bin] / w).toInt().coerceIn(0, 255),
                    (sumG[bin] / w).toInt().coerceIn(0, 255),
                    (sumB[bin] / w).toInt().coerceIn(0, 255))
            }
            // rank hue bins, keep up to four mutually distinct
            // hues (distance >= 2 bins) for a rich multi-hue palette
            val ranked = (0 until bins)
                .filter { weight[it] > 0f }
                .sortedByDescending { weight[it] }
            val picked = ArrayList<Int>()
            for (bin in ranked) {
                if (picked.all {
                        minOf(abs(it - bin), bins - abs(it - bin)) >= 2
                    }) picked += bin
                if (picked.size >= 4) break
            }
            if (picked.isEmpty() || weight[picked[0]] < 1f) {
                // near-grey photo: average + lifted echoes + a
                // gentle complement so the surge still has layers
                val base = vivid(avg, 1.5f, 0.42f)
                return Palette(base, shade(base, 0.62f),
                    vivid(avg, 1.7f, 0.62f), rotateHue(base, 40f),
                    complementOf(base))
            }
            fun pick(i: Int, fallback: Int): Int =
                if (i < picked.size &&
                    weight[picked[i]] > weight[picked[0]] * 0.10f)
                    vivid(binColor(picked[i]), 1.35f, 0.46f)
                else fallback
            val primary = vivid(binColor(picked[0]), 1.35f, 0.48f)
            val secondary = pick(1, shade(primary, 0.66f))
            val tertiary = pick(2, rotateHue(primary, 42f))
            val fourth = pick(3, rotateHue(secondary, -42f))
            val accent = if (accW > 0f) vivid(AColor.rgb(
                (accR / accW).toInt().coerceIn(0, 255),
                (accG / accW).toInt().coerceIn(0, 255),
                (accB / accW).toInt().coerceIn(0, 255)), 1.30f, 0.66f)
            else vivid(primary, 1.2f, 0.68f)
            // complement: real fourth hue when the photo has one,
            // else the primary's opposite hue, softened
            val complement = if (picked.size >= 4) fourth
                else complementOf(primary)
            return Palette(primary, secondary, accent, tertiary,
                complement)
        }

        /** Boost saturation and lift value into a visible band so
         *  skin-tone / muted photos still surge in colour. */
        fun vivid(c: Int, satK: Float, minV: Float): Int {
            val hsv = FloatArray(3)
            AColor.colorToHSV(c, hsv)
            hsv[1] = (hsv[1] * satK).coerceIn(0.18f, 0.92f)
            hsv[2] = hsv[2].coerceIn(minV, 0.92f)
            return AColor.HSVToColor(hsv)
        }

        fun rotateHue(c: Int, deg: Float): Int {
            val hsv = FloatArray(3)
            AColor.colorToHSV(c, hsv)
            hsv[0] = (hsv[0] + deg + 360f) % 360f
            hsv[1] = (hsv[1] * 1.15f).coerceIn(0.20f, 0.90f)
            hsv[2] = hsv[2].coerceIn(0.40f, 0.88f)
            return AColor.HSVToColor(hsv)
        }

        fun complementOf(c: Int): Int = rotateHue(c, 180f)

        /** Multiply RGB by [k] (clamped), alpha forced opaque. */
        fun shade(c: Int, k: Float): Int = AColor.rgb(
            (AColor.red(c) * k).toInt().coerceIn(0, 255),
            (AColor.green(c) * k).toInt().coerceIn(0, 255),
            (AColor.blue(c) * k).toInt().coerceIn(0, 255))

        fun mix(a: Int, b: Int, f: Float): Int {
            val t = f.coerceIn(0f, 1f)
            return AColor.rgb(
                (AColor.red(a) + (AColor.red(b) - AColor.red(a)) * t)
                    .toInt().coerceIn(0, 255),
                (AColor.green(a) + (AColor.green(b) - AColor.green(a)) * t)
                    .toInt().coerceIn(0, 255),
                (AColor.blue(a) + (AColor.blue(b) - AColor.blue(a)) * t)
                    .toInt().coerceIn(0, 255))
        }
    }

    // v4.9 pixel-grain grid: fine grains, ~6.5dp cells on the
    // 360 base, drawn as small squares with thin seams
    private val cols = 56
    private val paint = Paint().apply { isAntiAlias = false }
    private val rect = RectF()
    private val strips = 28

    /** Stable per-cell hash 0..1 (scatter / phase variety). */
    private fun hash(x: Int, y: Int): Float {
        var h = x * 374761393 + y * 668265263
        h = (h xor (h shr 13)) * 1274126177
        return ((h xor (h shr 16)) and 0xFFFF) / 65535f
    }

    /**
     * Draw the ASCII wind-field background over the whole scope.
     * [from]/[to] are the centred card's palette and its swipe
     * neighbour's; [frac] 0..1 between them. [flow] is seconds of
     * wind time (caller adds a small page-position nudge so
     * swiping also stirs the breeze), [alpha] fades the whole
     * layer (absorption hands over to black).
     */
    fun draw(scope: DrawScope, from: Palette, to: Palette,
             frac: Float, flow: Float, alpha: Float) {
        if (alpha <= 0.01f) return
        val a = alpha.coerceIn(0f, 1f)
        val primary = mix(from.primary, to.primary, frac)
        val secondary = mix(from.secondary, to.secondary, frac)
        val accent = mix(from.accent, to.accent, frac)
        val tertiary = mix(from.tertiary, to.tertiary, frac)
        val complement = mix(from.complement, to.complement, frac)
        // 下深上浅 base, darker than v4.7: the glyphs carry the
        // colour now, the base is just the deep field behind them
        val top = shade(mix(primary, tertiary, 0.40f), 0.30f)
        val mid = shade(mix(primary, secondary, 0.30f), 0.20f)
        val bottom = shade(mix(secondary, complement, 0.35f), 0.08f)
        fun baseAt(v: Float): Int = if (v < 0.45f)
            mix(top, mid, v / 0.45f)
        else mix(mid, bottom, (v - 0.45f) / 0.55f)
        val nc = scope.drawContext.canvas.nativeCanvas
        val w = scope.size.width; val h = scope.size.height
        paint.alpha = (a * 255f).toInt()
        for (i in 0 until strips) {
            paint.color = baseAt((i + 0.5f) / strips)
            rect.set(0f, h * i / strips, w, h * (i + 1) / strips + 1f)
            nc.drawRect(rect, paint)
        }
        // ---- v4.9 flowing pixel grain ----
        // Fine square grains on a dense grid; a slow diagonal
        // flow field swells/shrinks and brightens them, colour
        // synced to brightness across the sampled palette.
        val t = flow
        val breathe = 0.86f + 0.14f * sin(t * 0.45f)
        val cell = w / cols
        val rows = (h / cell).toInt() + 1
        val core = shade(mix(primary, accent, 0.30f), 1.16f)
        val skirt = shade(secondary, 0.92f)
        val sheen = shade(accent, 1.22f)
        val third = shade(tertiary, 1.02f)
        val comp = shade(complement, 0.94f)
        for (y in 0 until rows) {
            val v = (y + 0.5f) / rows
            val base = baseAt(v)
            val dy = (v - 0.36f) / 0.44f
            val rowGlow = (1f - dy * dy).coerceIn(0f, 1f)
            for (x in 0 until cols) {
                val u = (x + 0.5f) / cols
                val hs = hash(x, y)
                // slow flow: broad diagonal swells drifting and
                // breathing, plus a finer grain shimmer phase
                val warp = 0.14f * sin(u * 4.6f + t * 0.36f) *
                    sin(v * 3.6f - t * 0.27f)
                var bright = 0.5f + 0.5f * sin(
                    (u * 0.58f - v * 0.88f + warp) * 3.4f * 6.2832f +
                        1.1f - t * 0.22f)
                bright += 0.10f * sin(
                    (u * 1.7f + v * 1.2f) * 6.2832f - t * 0.5f +
                        hs * 2.4f)
                bright = (bright * breathe).coerceIn(0f, 1f)
                val dxn = (u - 0.5f) / 0.58f
                val glow = rowGlow *
                    (1f - dxn * dxn).coerceIn(0f, 1f)
                var d = bright * bright * 0.90f + 0.05f +
                    0.16f * glow + 0.05f * (1f - v)
                d = d.coerceIn(0f, 1f)
                // grain size follows brightness: bright grains
                // swell to near-touching, dark ones shrink to
                // specks over the deep base; per-grain jitter
                // keeps it granular, not a smooth gradient
                val sizeK = (0.30f + 0.70f * d) *
                    (0.82f + 0.36f * hs)
                val half = cell * 0.5f * sizeK.coerceAtMost(1.02f)
                val cx = (x + 0.5f) * cell +
                    (hs - 0.5f) * cell * 0.22f
                val cy = (y + 0.5f) * cell +
                    (hash(y, x) - 0.5f) * cell * 0.22f
                var c = if (d < 0.45f)
                    mix(base, skirt, d / 0.45f * 0.94f)
                else mix(skirt, core,
                    ((d - 0.45f) / 0.55f).coerceIn(0f, 1f))
                val band = 0.5f + 0.5f * sin(
                    (u * 2.0f - v * 1.3f) * 3.1416f - t * 0.30f)
                if (d > 0.16f) {
                    c = mix(c, third, band * 0.36f * d)
                    c = mix(c, comp, (1f - band) * 0.28f * d)
                }
                if (bright > 0.74f) c = mix(c, sheen,
                    (bright - 0.74f) * 1.15f)
                if (glow > 0.01f) c = mix(c, sheen, glow * 0.12f)
                val vig = 1f - 0.22f * (2f * u - 1f) * (2f * u - 1f)
                paint.color = shade(c, vig)
                paint.alpha =
                    (a * (0.34f + 0.66f * d) * 255f).toInt()
                        .coerceIn(0, 255)
                rect.set(cx - half, cy - half, cx + half, cy + half)
                nc.drawRect(rect, paint)
            }
        }
        paint.alpha = 255
    }
}
