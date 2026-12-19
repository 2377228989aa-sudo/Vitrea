package com.muse.mochibar.render

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.nativeCanvas
import com.muse.mochibar.animation.Params
import com.muse.mochibar.card.PhotoCard
import kotlin.math.abs
import kotlin.math.sin

/** Card placement in the stack; [delay] staggers dissolve per card.
 *  v4.0: [scale]/[alpha]/[dim] are interpolated from the fractional
 *  page position during a home swipe, so cards grow, brighten and
 *  settle continuously instead of popping between stack slots. */
data class CardPlacement(
    val card: PhotoCard, val dx: Float, val dy: Float, val rot: Float,
    val front: Boolean, val delay: Float = 0f,
    val scale: Float = 1f, val alpha: Float = 1f, val dim: Float = 0f
)

/**
 * RenderEngine + LightSourceRenderer + PhotoStackRenderer +
 * MorphTransitionEngine (card<->particle frontier).
 *
 * v1 drew the light cone as one hard-edged grey triangle and the mouth
 * glow as hard circles (LED look, confirmed in the device recording).
 * v2 builds the beam from many feathered radial-gradient slices with
 * noise-modulated brightness — no visible geometric outline — and the
 * light source grows in three stages: gather point -> widening line ->
 * formed beam, visually continuous with the bar capsule.
 */
object RenderEngine {
    const val CARD_W = Params.CARD_W
    const val CARD_H = Params.CARD_H

    /**
     * Jagged dissolve frontier (0 top .. 1 bottom), center slightly faster.
     * Remapped so every column reaches >=1.05 before p=1: v1 left white
     * fragment strips along the bottom edge after the cards were gone.
     */
    fun frontier(u: Float, p: Float, seed: Float): Float {
        if (p <= 0f) return -0.05f
        val arc = 1f + 0.10f * (1f - abs(2f * u - 1f))
        val noise = 0.011f * sin(u * 61f + seed) + 0.007f * sin(u * 137f + seed * 2.7f) +
            0.004f * sin(u * 233f + seed * 5.1f)
        val shaped = p * arc + noise * p * (1f - p) * 2.2f
        // end-game sweep: guarantees a clean disappearance, no residue
        val sweep = if (p > 0.90f) (p - 0.90f) / 0.10f * 0.22f else 0f
        return shaped + sweep
    }

    /** Per-card dissolve with stagger; all cards still finish together. */
    fun cardDissolve(global: Float, delay: Float): Float =
        ((global - delay) / (1f - delay)).coerceIn(0f, 1f)

    // ---- v3.4 subtle absorption deformation (shared by card strips,
    // hot edge and particle spawn so everything stays registered).
    // v = 0 at card top, 1 at bottom. Pull/narrow/converge are strongest
    // at the top (nearest the island) and zero at the bottom (inertia).
    fun deformPull(v: Float, deform: Float, scale: Float): Float {
        val f = (1f - v.coerceIn(0f, 1f))
        return Params.DEFORM_PULL * scale * deform * f * f
    }
    fun deformWidthFactor(v: Float, deform: Float): Float =
        1f - Params.DEFORM_NARROW * deform * (1f - v.coerceIn(0f, 1f))
    fun deformShift(dx: Float, v: Float, deform: Float, scale: Float): Float =
        -dx * scale * Params.DEFORM_CONVERGE * deform * (1f - v.coerceIn(0f, 1f))

    // Reused strip-draw objects: zero per-frame allocation.
    // UI-thread only (drawCard is never used by the export path).
    private val stripSrc = android.graphics.Rect()
    private val stripDst = android.graphics.RectF()
    private val stripPaint = android.graphics.Paint(
        android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
    private val cardClipPath = Path()
    private val cardEdgePath = Path()

    fun drawCard(
        scope: DrawScope, pl: CardPlacement, cx: Float, topY: Float,
        scale: Float, dissolve: Float, alpha: Float,
        lift: Float, tilt: Float, shrink: Float, lightWash: Float, time: Float,
        deform: Float = 0f,
        // v5.3 gravity parallax, normalised -1..1, home phase only
        gravX: Float = 0f, gravY: Float = 0f
    ) {
        val alpha = alpha * pl.alpha
        val shrink = shrink * pl.scale
        if (alpha <= 0.01f || dissolve >= 0.995f) return
        val w = CARD_W * scale; val h = CARD_H * scale
        // depth parallax: front card travels most, side cards
        // trail less, so the stack gains real depth when tilted
        val depth = 0.35f + 0.65f * pl.scale.coerceIn(0f, 1f)
        val parX = gravX * 6f * scale * depth
        val parY = gravY * 4.5f * scale * depth
        val x = cx + pl.dx * scale - w / 2f + parX
        // gentle idle float, each card on its own phase (never fully still)
        val floatY = sin(time * 0.9f + pl.dx * 0.11f) * 1.6f * scale
        val y = topY + pl.dy * scale - lift + floatY + parY
        val centerX = cx + pl.dx * scale + parX
        val centerY = y + h / 2f
        // slight 3D lean: a few degrees of extra roll plus the
        // per-strip perspective below; restrained, never dizzy
        val gravRot = gravX * 3.0f * depth
        with(scope) {
            // v3.6 layered soft shadow: wide ambient + tight contact
            if (dissolve < 0.6f) {
                rotate(pl.rot + tilt + gravRot, Offset(centerX, centerY)) {
                    val sa = alpha * (1f - dissolve)
                    // shadow drifts opposite the tilt (light fixed
                    // in the room, card moving under it)
                    val shX = -gravX * 9.5f * scale * depth
                    val shY = -gravY * 5.5f * scale * depth
                    drawRoundRect(
                        Color.Black.copy(alpha = 0.20f * sa),
                        Offset(x - 9f * scale + shX, y + 16f * scale + shY),
                        Size(w + 18f * scale, h + 14f * scale),
                        CornerRadius(20f * scale, 20f * scale))
                    drawRoundRect(
                        Color.Black.copy(alpha = 0.34f * sa),
                        Offset(x - 3f * scale + shX * 0.6f,
                            y + 8f * scale + shY * 0.6f),
                        Size(w + 6f * scale, h + 6f * scale),
                        CornerRadius(16f * scale, 16f * scale))
                }
            }
            rotate(pl.rot + tilt + gravRot, Offset(centerX, centerY)) {
                // v6.1 centre-pivot sway: foreshorten around the
                // card centre so edges swing toward/away while
                // the centre stays anchored
                scale(shrink * (1f - abs(gravX) * 0.040f * depth),
                    shrink * (1f - abs(gravY) * 0.050f * depth),
                    Offset(centerX, centerY)) {
                    val eff = deform * (0.35f + 0.65f * dissolve)
                    val clip = cardClipPath
                    clip.reset()
                    val steps = 36
                    clip.moveTo(x - 8f * scale, y + h + 8f * scale)
                    for (i in 0..steps) {
                        val u = i / steps.toFloat()
                        val fv = frontier(u, dissolve, pl.dx)
                        // clip frontier follows the deformation pull, else
                        // the stretched top strips would be clipped away
                        val fy = y + fv * h - deformPull(fv, eff, scale)
                        clip.lineTo(x - 6f * scale + u * (w + 12f * scale), fy)
                    }
                    clip.lineTo(x + w + 8f * scale, y + h + 8f * scale)
                    clip.close()
                    clipPath(clip) {
                        // v3.4 subtle deformation: strip-draw the baked
                        // bordered bitmap. Each strip's top edge is pulled
                        // toward the island (more at the top, zero at the
                        // bottom), width narrows toward the top and the
                        // stack converges slightly — visible but restrained,
                        // dissolve frontier unchanged.
                        val b = Params.CARD_BORDER * scale
                        val bw = w + 2f * b; val bh = h + 2f * b
                        val bmp = pl.card.bordered
                        stripPaint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
                        val strips = Params.DEFORM_STRIPS
                        for (i in 0 until strips) {
                            val v0 = i / strips.toFloat()
                            val v1 = (i + 1) / strips.toFloat()
                            val vm = (v0 + v1) * 0.5f
                            // v5.3 gravity pseudo-3D: pitch tapers
                            // strip width top<->bottom (near edge
                            // wider), roll shears strips sideways;
                            // together they read as the card plane
                            // turning in space, not sliding flat
                            val dstW = bw * deformWidthFactor(vm, eff) *
                                (1f + gravY * 0.085f * depth * (vm - 0.5f) * 2f) *
                                (1f - abs(gravX) * 0.040f * depth)
                            val dstCx = centerX + deformShift(pl.dx, vm, eff, scale) +
                                gravX * (vm - 0.5f) * 20f * scale * depth
                            stripSrc.set(0, (v0 * bmp.height).toInt(),
                                bmp.width, (v1 * bmp.height).toInt() + 1)
                            stripDst.set(
                                dstCx - dstW / 2f,
                                y - b + v0 * bh - deformPull(v0, eff, scale),
                                dstCx + dstW / 2f,
                                y - b + v1 * bh - deformPull(v1, eff, scale) + 0.5f)
                            drawContext.canvas.nativeCanvas
                                .drawBitmap(bmp, stripSrc, stripDst, stripPaint)
                        }
                        // beam light wash: lit region brightens toward the top
                        if (lightWash > 0.01f) {
                            drawRect(
                                Brush.verticalGradient(
                                    listOf(
                                        Color.White.copy(alpha = 0.11f * lightWash * alpha),
                                        Color.White.copy(alpha = 0f)
                                    ),
                                    startY = y, endY = y + h * 0.75f
                                ),
                                Offset(x, y), Size(w, h), blendMode = BlendMode.Plus
                            )
                        }
                        // v5.3 gravity sheen: a soft specular band
                        // travels across the photo as the phone
                        // tilts (glass over print), peak near the
                        // tilt direction, gone when level
                        val sheenA = (abs(gravX) * 0.7f +
                            abs(gravY) * 0.45f).coerceIn(0f, 1f)
                        if (sheenA > 0.02f) {
                            val sx = centerX + gravX * w * 0.38f
                            val sy = centerY - gravY * h * 0.30f
                            drawRect(
                                Brush.radialGradient(
                                    listOf(
                                        Color.White.copy(
                                            alpha = 0.16f * sheenA * alpha),
                                        Color.White.copy(alpha = 0f)),
                                    center = Offset(sx, sy),
                                    radius = w * 0.85f),
                                Offset(x - 8f * scale, y - 8f * scale),
                                Size(w + 16f * scale, h + 16f * scale),
                                blendMode = BlendMode.Plus)
                        }
                        // inner edge shading for photo-paper depth
                        drawRoundRect(
                            Color.Black.copy(alpha = 0.10f * alpha),
                            Offset(x, y), Size(w, h),
                            CornerRadius(8f * scale, 8f * scale),
                            style = Stroke(1.2f * scale)
                        )
                        // v4.0 stack depth: cards behind the front sit
                        // darker; dim interpolates with page position
                        if (pl.dim > 0.01f) {
                            drawRect(
                                Color.Black.copy(
                                    alpha = pl.dim * alpha),
                                Offset(x - 8f * scale, y - 8f * scale),
                                Size(w + 16f * scale, h + 16f * scale))
                        }
                    }
                    // glowing hot edge along the frontier (fades out at the end
                    // so no white strip is left behind)
                    if (dissolve in 0.004f..0.985f) {
                        val edgeA = alpha * when {
                            dissolve < 0.05f -> dissolve / 0.05f
                            dissolve > 0.90f -> (0.985f - dissolve) / 0.085f
                            else -> 1f
                        }
                        val edge = cardEdgePath
                        edge.reset()
                        for (i in 0..steps) {
                            val u = i / steps.toFloat()
                            val fv = frontier(u, dissolve, pl.dx)
                            // hot edge rides the deformed surface
                            val fy = y + fv * h - deformPull(fv, eff, scale)
                            val ex = centerX + deformShift(pl.dx, fv, eff, scale) +
                                (u - 0.5f) * w * deformWidthFactor(fv, eff)
                            if (i == 0) edge.moveTo(ex, fy) else edge.lineTo(ex, fy)
                        }
                        // v5.4 bloom-softened frontier: wide faint
                        // warm halo + narrow core, so the photo
                        // melts into particles with no hard white
                        // sawtooth line (user: 分界不要那么明显)
                        drawPath(edge, Color(0xFFFFD9A8).copy(alpha = 0.13f * edgeA),
                            style = Stroke(11f * scale), blendMode = BlendMode.Plus)
                        drawPath(edge, Color(0xFFFFE9C9).copy(alpha = 0.20f * edgeA),
                            style = Stroke(4.5f * scale), blendMode = BlendMode.Plus)
                        drawPath(edge, Color.White.copy(alpha = 0.42f * edgeA),
                            style = Stroke(1.3f * scale), blendMode = BlendMode.Plus)
                    }
                }
            }
        }
    }



    /**
     * v3.7 blank home card: dark translucent smoked glass (user
     * asked for a dark transparent style), centred light plus; tap
     * opens the photo picker. [dragOff] is the home swipe offset in
     * 360-base units: the blank card follows the finger and springs
     * home exactly like a photo card (v3.6 ignored it, so the card
     * looked immovable before any photo was added).
     */
    fun drawBlankCard(
        scope: DrawScope, cxIn: Float, topY: Float, scale: Float,
        time: Float, picking: Boolean, dragOff: Float = 0f,
        gravX: Float = 0f, gravY: Float = 0f
    ) {
        val w = CARD_W * scale; val h = CARD_H * scale
        val b = Params.CARD_BORDER * scale
        val floatY = sin(time * 0.9f) * 1.6f * scale
        // v5.3 same gravity parallax as photo cards
        val cx = cxIn + dragOff * scale + gravX * 6f * scale
        val x = cx - w / 2f
        val y = topY + floatY + abs(dragOff) * 0.045f * scale +
            gravY * 4.5f * scale
        val nc = scope.drawContext.canvas.nativeCanvas
        with(scope) {
            // ghost side cards hint the stack that will form; they
            // trail the drag like photo side cards do
            for ((dx, rot) in listOf(-30f to -7f, 30f to 7f)) {
                val gx = cxIn + (dx + dragOff * 0.38f) * scale
                rotate(rot + dragOff * 0.012f, Offset(gx, y + h / 2f)) {
                    drawRoundRect(
                        Color(0xFF2A2A30).copy(alpha = 0.55f),
                        Offset(gx - w / 2f, y + 6f * scale),
                        Size(w, h),
                        CornerRadius(Params.CARD_RADIUS * scale,
                            Params.CARD_RADIUS * scale))
                    drawRoundRect(
                        Color.White.copy(alpha = 0.10f),
                        Offset(gx - w / 2f, y + 6f * scale),
                        Size(w, h),
                        CornerRadius(Params.CARD_RADIUS * scale,
                            Params.CARD_RADIUS * scale),
                        style = Stroke(1f * scale))
                }
            }
            rotate(dragOff * 0.028f + gravX * 3.0f,
                Offset(cx, y + h / 2f)) {
              scale(1f - abs(gravX) * 0.040f,
                  1f - abs(gravY) * 0.050f, Offset(cx, y + h / 2f)) {
                // layered soft shadow
                drawRoundRect(Color.Black.copy(alpha = 0.30f),
                    Offset(x - 9f * scale, y + 16f * scale),
                    Size(w + 18f * scale, h + 14f * scale),
                    CornerRadius(20f * scale, 20f * scale))
                drawRoundRect(Color.Black.copy(alpha = 0.42f),
                    Offset(x - 3f * scale, y + 8f * scale),
                    Size(w + 6f * scale, h + 6f * scale),
                    CornerRadius(16f * scale, 16f * scale))
                // smoked-glass frame rim
                drawRoundRect(
                    Brush.verticalGradient(
                        listOf(Color(0xFF3C3C44).copy(alpha = 0.90f),
                            Color(0xFF16161A).copy(alpha = 0.85f)),
                        startY = y - b, endY = y + h + b),
                    Offset(x - b, y - b), Size(w + 2 * b, h + 2 * b),
                    CornerRadius((Params.CARD_RADIUS + 2f) * scale,
                        (Params.CARD_RADIUS + 2f) * scale))
                // dark translucent face with a glass sheen
                drawRoundRect(
                    Brush.verticalGradient(
                        listOf(Color(0xFF26262C).copy(alpha = 0.85f),
                            Color(0xFF121216).copy(alpha = 0.78f)),
                        startY = y, endY = y + h),
                    Offset(x, y), Size(w, h),
                    CornerRadius(Params.CARD_RADIUS * scale,
                        Params.CARD_RADIUS * scale))
                drawRoundRect(Color.White.copy(alpha = 0.09f),
                    Offset(x, y), Size(w, h * 0.42f),
                    CornerRadius(Params.CARD_RADIUS * scale,
                        Params.CARD_RADIUS * scale))
                // gravity sheen travelling over the smoked glass
                val sheenA = (abs(gravX) * 0.7f + abs(gravY) * 0.45f)
                    .coerceIn(0f, 1f)
                if (sheenA > 0.02f) {
                    drawRoundRect(
                        Brush.radialGradient(
                            listOf(
                                Color.White.copy(alpha = 0.14f * sheenA),
                                Color.White.copy(alpha = 0f)),
                            center = Offset(cx + gravX * w * 0.38f,
                                y + h / 2f - gravY * h * 0.30f),
                            radius = w * 0.85f),
                        Offset(x, y), Size(w, h),
                        CornerRadius(Params.CARD_RADIUS * scale,
                            Params.CARD_RADIUS * scale),
                        blendMode = BlendMode.Plus)
                }
                // hairline highlight on the rim
                drawRoundRect(Color.White.copy(alpha = 0.32f),
                    Offset(x - b, y - b), Size(w + 2 * b, h + 2 * b),
                    CornerRadius((Params.CARD_RADIUS + 2f) * scale,
                        (Params.CARD_RADIUS + 2f) * scale),
                    style = Stroke(1f * scale))
                // dashed inner guide + light plus
                val dash = Stroke(1.4f * scale,
                    pathEffect = androidx.compose.ui.graphics.PathEffect
                        .dashPathEffect(floatArrayOf(7f * scale, 6f * scale)))
                drawRoundRect(Color.White.copy(alpha = 0.28f),
                    Offset(x + 14f * scale, y + 14f * scale),
                    Size(w - 28f * scale, h - 28f * scale),
                    CornerRadius(10f * scale, 10f * scale), style = dash)
                val pcx = cx; val pcy = y + h / 2f - 12f * scale
                val arm = 21f * scale
                val plusColor = Color.White.copy(alpha = 0.92f)
                drawLine(plusColor, Offset(pcx - arm, pcy),
                    Offset(pcx + arm, pcy), strokeWidth = 3.4f * scale,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
                drawLine(plusColor, Offset(pcx, pcy - arm),
                    Offset(pcx, pcy + arm), strokeWidth = 3.4f * scale,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
                captionPaint.textSize = 12.5f * scale
                captionPaint.color = 0xFFC9C9D1.toInt()
                captionPaint.alpha = 255
                captionPaint.textAlign = android.graphics.Paint.Align.CENTER
                nc.drawText(
                    if (picking) "正在载入…" else "点击添加照片",
                    pcx, pcy + 44f * scale, captionPaint)
                captionPaint.textAlign = android.graphics.Paint.Align.LEFT
              }
            }
        }
    }

    // ---- v3.5 pixel-mosaic poster ----
    // Static reference translated to motion: top half clear photo
    // full-bleed, bottom half warm paper with <=200 square mineral
    // tiles (dense core, dissolving edge, thin gaps, soft shadow,
    // matte texture jitter), no text on the poster (v4.1). Tiles
    // assemble core->edge: fade + scale 0.7->1 + short converge
    // offset, no rotation, no glow.
    private val tilePaint = android.graphics.Paint(
        android.graphics.Paint.ANTI_ALIAS_FLAG or
            android.graphics.Paint.FILTER_BITMAP_FLAG)
    private val tileSrc = android.graphics.Rect()
    private val tileDst = android.graphics.RectF()
    // saturation + brightness lift for tile faces (vivid, not neon)
    private val tileBoostFilter = android.graphics.ColorMatrixColorFilter(
        android.graphics.ColorMatrix().apply {
            setSaturation(1.30f)
            val m = floatArrayOf(
                1.08f, 0f, 0f, 0f, 10f,
                0f, 1.08f, 0f, 0f, 10f,
                0f, 0f, 1.08f, 0f, 10f,
                0f, 0f, 0f, 1f, 0f)
            postConcat(android.graphics.ColorMatrix(m))
        })
    private val captionPaint = android.graphics.Paint(
        android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        typeface = android.graphics.Typeface.MONOSPACE
        letterSpacing = 0.08f
    }

    private fun posterEase(f: Float): Float {
        val c = f.coerceIn(0f, 1f)
        val inv = 1f - c
        return 1f - inv * inv * inv
    }

    // v6.1 sampled-colour transition field (user: 原画和像素画
    // 还是能看到分界线，可以从原画取色渐变到像素画的背景).
    // Even with the v6.0 long alpha dissolve, dark photo content
    // (black hair) thinning out over warm-white paper still reads
    // as a boundary: the eye tracks the luminance cliff where the
    // photo ends. Fix per the user's suggestion: the transition
    // band itself carries colour sampled from the original photo.
    // A small strip bitmap is baked per card: each column samples
    // the photo's bottom region (weighted toward the seam edge,
    // horizontally blurred so no column streaks), softened toward
    // the paper, then graded vertically down into the exact paper
    // colour. Drawn under the dissolving photo, the band's top
    // edge hides beneath the still-opaque photo and its bottom
    // edge is literally paper-coloured, so neither edge can print
    // as a line; hue stays continuous from photo to paper.
    private val transitionStripCache =
        java.util.Collections.synchronizedMap(
            java.util.WeakHashMap<PhotoCard, android.graphics.Bitmap>())

    private fun transitionStrip(card: PhotoCard): android.graphics.Bitmap {
        transitionStripCache[card]?.let { if (!it.isRecycled) return it }
        val bmp = card.poster
        val cols = 96
        val rows = 160
        // per-column sampled colour from the photo's bottom band
        val sr = FloatArray(cols); val sg = FloatArray(cols)
        val sb = FloatArray(cols)
        val sampleRows = 28
        for (c in 0 until cols) {
            val x = ((c + 0.5f) / cols * bmp.width).toInt()
                .coerceIn(0, bmp.width - 1)
            var r = 0f; var g = 0f; var b = 0f; var wSum = 0f
            for (i in 0 until sampleRows) {
                val f = i / (sampleRows - 1f) // 0 upper .. 1 seam edge
                val y = ((0.68f + 0.315f * f) * bmp.height).toInt()
                    .coerceIn(0, bmp.height - 1)
                val px = bmp.getPixel(x, y)
                val wgt = 0.30f + f * f // weight toward the seam
                r += android.graphics.Color.red(px) * wgt
                g += android.graphics.Color.green(px) * wgt
                b += android.graphics.Color.blue(px) * wgt
                wSum += wgt
            }
            sr[c] = r / wSum; sg[c] = g / wSum; sb[c] = b / wSum
        }
        // horizontal blur (two triangular passes) — no column streaks
        repeat(2) {
            val tr = sr.copyOf(); val tg = sg.copyOf(); val tb = sb.copyOf()
            val rad = 5
            for (c in 0 until cols) {
                var r = 0f; var g = 0f; var b = 0f; var wSum = 0f
                for (d in -rad..rad) {
                    val cc = (c + d).coerceIn(0, cols - 1)
                    val wgt = (rad + 1 - abs(d)).toFloat()
                    r += tr[cc] * wgt; g += tg[cc] * wgt; b += tb[cc] * wgt
                    wSum += wgt
                }
                sr[c] = r / wSum; sg[c] = g / wSum; sb[c] = b / wSum
            }
        }
        val paper = Params.POSTER_PAPER
        val pr = android.graphics.Color.red(paper).toFloat()
        val pg = android.graphics.Color.green(paper).toFloat()
        val pb = android.graphics.Color.blue(paper).toFloat()
        // soften each sampled colour toward paper (darker columns
        // soften more, so black hair becomes a warm wash, not a
        // dark slab) while keeping the photo's hue
        for (c in 0 until cols) {
            val lum = (0.299f * sr[c] + 0.587f * sg[c] +
                0.114f * sb[c]) / 255f
            val soft = 0.10f + 0.20f * (1f - lum)
            sr[c] += (pr - sr[c]) * soft
            sg[c] += (pg - sg[c]) * soft
            sb[c] += (pb - sb[c]) * soft
        }
        val pixels = IntArray(cols * rows)
        for (y in 0 until rows) {
            val t = y / (rows - 1f) // 0 photo side .. 1 paper side
            // hold the sampled hue through the seam (t=0.5), then
            // melt into exact paper; smootherstep, zero slope at
            // both ends so no band edge can form
            val f = ((t - 0.06f) / 0.94f).coerceIn(0f, 1f)
            val m = f * f * f * (f * (f * 6f - 15f) + 10f)
            for (c in 0 until cols) {
                val r = (sr[c] + (pr - sr[c]) * m).toInt().coerceIn(0, 255)
                val g = (sg[c] + (pg - sg[c]) * m).toInt().coerceIn(0, 255)
                val b = (sb[c] + (pb - sb[c]) * m).toInt().coerceIn(0, 255)
                pixels[y * cols + c] =
                    (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        val strip = android.graphics.Bitmap.createBitmap(
            pixels, cols, rows, android.graphics.Bitmap.Config.ARGB_8888)
        transitionStripCache[card] = strip
        return strip
    }

    /**
     * Full-screen poster. [tileProgress] 0..1 assembly; [alpha]
     * whole-poster fade (reset). Drawn under the island button, so
     * the island stays sharp and aligned above the photo.
     */
    fun drawPoster(
        scope: DrawScope, card: PhotoCard, pageIndex: Int,
        tileProgress: Float, alpha: Float, scale: Float,
        gravX: Float = 0f, gravY: Float = 0f, layer: Int = 0
    ) {
        // layer: 0 full poster, 1 background only (paper +
        // original + dissolve), 2 pixel tiles only on
        // transparency. v6.0 gravity acts on layer 2 alone;
        // the original and the transition never move, and
        // export always renders layer 0 with zero gravity.
        if (alpha <= 0.01f) return
        // v3.9: local paint/rect state per call. PosterSaver renders
        // on an IO thread while the UI thread draws the same poster;
        // the old shared tilePaint/tileDst singleton let the two
        // draws overwrite each other's rect/alpha mid-frame, which
        // baked a solid shadow-colour rectangle (and photo-colour
        // blocks) into saved images. Never share mutable draw state.
        val tilePaint = android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG or
                android.graphics.Paint.FILTER_BITMAP_FLAG)
        val tileSrc = android.graphics.Rect()
        val tileDst = android.graphics.RectF()
        val captionPaint = android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            letterSpacing = 0.08f
        }
        val w = scope.size.width; val h = scope.size.height
        val half = h / 2f
        val nc = scope.drawContext.canvas.nativeCanvas
        val bmp = card.poster
        with(scope) {
          if (layer != 2) {
            // warm paper base (bottom half shows through tile gaps)
            drawRect(Color(Params.POSTER_PAPER).copy(alpha = alpha),
                Offset(0f, 0f), Size(w, h))
            // subtle paper warmth vignette on the lower half
            GlowSprite.draw(this, w * 0.72f, half + half * 0.42f,
                w * 0.55f, half * 0.5f, 0.06f * alpha, plus = false)
            // top half: clear photo, full-bleed, no border/radius.
            // v3.6 soft transition: the photo eases in with a slight
            // settle scale and bleeds a fading gradient band below
            // the seam into the paper, instead of a hard cut.
            val settle = 1.025f - 0.025f * posterEase(tileProgress)
            tilePaint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
            tilePaint.colorFilter = null
            tileSrc.set(0, 0, bmp.width, bmp.height)
            // v6.0 dissolve rebuilt (user screenshot: 像素画和
            // 原画过渡有问题 — a horizontal line ran across the
            // poster below the seam and ghostly vertical streaks
            // hung on the paper). Root causes in v5.5: (1) the
            // bottom 12% strip stretched downward is a column-
            // constant smear — the vertical streaks; (2) the
            // saveLayer bottom bound sat exactly at fadeEnd and
            // the DST_IN mask rect stopped there too, so the
            // layer/mask edge printed as one full-width line
            // where the smear ended. Now: no smear, no bleed
            // content below the seam at all. The photo dissolves
            // on a long smootherstep alpha mask that is already
            // ~zero at the seam, the layer spans the full height
            // and the mask rect runs to the bottom (CLAMP holds
            // alpha at zero), so no layer or mask edge exists
            // anywhere on screen. Dithered, 25 stops, zero slope
            // at both ends — no banding line either. The mosaic
            // subject floats up out of clean paper below.
            // Screen and export share this path.
            // v6.1 (user: 原画和像素画还是能看到分界线，可以从
            // 原画取色渐变到像素画的背景): alpha-dissolving dark
            // photo content over white paper still left a visible
            // boundary. The band now carries a sampled-colour
            // field (transitionStrip): per-column colour from the
            // photo's bottom region grading down into exact paper
            // over the same long span, drawn under the dissolving
            // photo. Hue is continuous photo -> wash -> paper, so
            // there is no luminance cliff left to read as a line.
            // The field lives in the background layer (layer != 2):
            // pixel-layer gravity never moves it or the original.
            val fadeTop = half - 190f * scale
            val fadeEnd = half + 2f * scale
            val bandBottom = half + 190f * scale
            val stripPaint = android.graphics.Paint(
                android.graphics.Paint.FILTER_BITMAP_FLAG or
                    android.graphics.Paint.DITHER_FLAG).apply {
                isDither = true
                this.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
            }
            nc.drawBitmap(transitionStrip(card), null,
                android.graphics.RectF(0f, fadeTop, w, bandBottom),
                stripPaint)
            val photoL = -w * (settle - 1f) / 2f
            val photoR = w + w * (settle - 1f) / 2f
            nc.saveLayer(0f, 0f, w, h, null)
            tileSrc.set(0, 0, bmp.width, bmp.height)
            tileDst.set(photoL, -half * (settle - 1f), photoR, half)
            nc.drawBitmap(bmp, tileSrc, tileDst, tilePaint)
            val maskStops = 25
            val maskColors = IntArray(maskStops) { i ->
                val f = i / (maskStops - 1f)
                val sm = f * f * f * (f * (f * 6f - 15f) + 10f)
                val a = ((1f - sm) * 255f).toInt().coerceIn(0, 255)
                (a shl 24) or 0x00FFFFFF
            }
            val maskPos = FloatArray(maskStops) { it / (maskStops - 1f) }
            val maskPaint = android.graphics.Paint(
                android.graphics.Paint.DITHER_FLAG).apply {
                isDither = true
                shader = android.graphics.LinearGradient(
                    0f, fadeTop, 0f, fadeEnd,
                    maskColors, maskPos,
                    android.graphics.Shader.TileMode.CLAMP)
                xfermode = android.graphics.PorterDuffXfermode(
                    android.graphics.PorterDuff.Mode.DST_IN)
            }
            nc.drawRect(0f, fadeTop, w, h, maskPaint)
            nc.restore()
          }
            tilePaint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)

            // mosaic subject: portrait box matching the photo crop,
            // centred with warm-paper negative space around it
            val subjW = Params.POSTER_SUBJECT_W * scale
            val subjH = Params.POSTER_SUBJECT_H * scale
            val subjX = (w - subjW) / 2f + 8f * scale
            val subjY = half + (half - subjH) * 0.40f
            // v6.0: the assembly ghost (original photo inside the
            // subject box + radial paper vignette rect) is gone —
            // its rectangular vignette bounds were another
            // residual-edge risk on the paper. Tiles condense
            // out of the dissolved photo above on their own
            // alpha curve; no ghost layer, no rectangle.
          if (layer != 1) {
            // v6.0 pixel-layer gravity: whole mosaic parallaxes
            // and tilts a touch around its own centre; original
            // photo and dissolve above stay perfectly still
            val gravOn = gravX != 0f || gravY != 0f
            if (gravOn) {
                nc.save()
                nc.translate(subjX + subjW / 2f, subjY + subjH / 2f)
                nc.rotate(gravX * 1.7f)
                // v6.1 centre-pivot sway: skew + foreshorten
                // around the subject centre, edges swing in
                // every direction while the centre stays put
                nc.skew(gravX * 0.055f, gravY * 0.045f)
                nc.scale(1f - abs(gravX) * 0.050f,
                    1f - abs(gravY) * 0.060f + gravY * 0.013f)
                nc.translate(-(subjX + subjW / 2f) + gravX * 6f * scale,
                    -(subjY + subjH / 2f) + gravY * 5f * scale)
            }
            val pitchX = subjW / Params.POSTER_COLS
            val pitchY = subjH / Params.POSTER_ROWS
            val tile = Params.POSTER_TILE * scale
            val cxS = subjX + subjW / 2f; val cyS = subjY + subjH / 2f
            for (t in card.posterTiles) {
                val start = (t.radius * Params.POSTER_ORDER_SPREAD +
                    (t.seedJ - 0.5f) * 0.10f).coerceIn(0f, 0.92f)
                val f = ((tileProgress - start) / Params.POSTER_TILE_DUR)
                    .coerceIn(0f, 1f)
                if (f <= 0f) continue
                val e = posterEase(f)
                val homeX = subjX + (t.col + 0.5f) * pitchX
                val homeY = subjY + (t.row + 0.5f) * pitchY
                // converge from slightly outward-scattered positions
                val out = (1f - e) * Params.POSTER_SCATTER * scale
                val dirX = (homeX - cxS) / (subjW / 2f)
                val dirY = (homeY - cyS) / (subjH / 2f)
                val px = homeX + dirX * out + t.seedX * out * 0.45f
                // tiles drift down out of the original photo above
                // and settle into the paper (soft handover)
                // longer, slower descent out of the original so
                // tiles condense from the photo rather than pop
                val py = homeY + dirY * out + t.seedY * out * 0.45f -
                    (1f - e) * 58f * scale
                val grow = Params.POSTER_START_SCALE +
                    (1f - Params.POSTER_START_SCALE) * e
                val tw = tile * grow
                // alpha on the same soft curve: no tile ever
                // switches on at a visible threshold
                val a = alpha * e * e * (3f - 2f * e)
                // soft shadow (offset, paper shows as the gap)
                tilePaint.color = 0xFF8A7A66.toInt()
                tilePaint.alpha = (a * 0.20f * 255f).toInt().coerceIn(0, 255)
                tileDst.set(px - tw / 2f + 1.1f * scale,
                    py - tw / 2f + 1.6f * scale,
                    px + tw / 2f + 1.1f * scale,
                    py + tw / 2f + 1.6f * scale)
                nc.drawRect(tileDst, tilePaint)
                // mineral tile with slightly irregular edges; face is
                // the photo's real local crop (texture survives),
                // tinted by the boosted colour for the stone feel
                val inL = t.seedJ * 0.4f * scale
                val inT = (1f - t.seedJ) * 0.4f * scale
                tileDst.set(px - tw / 2f + inL, py - tw / 2f + inT,
                    px + tw / 2f - inT, py + tw / 2f - inL)
                tilePaint.colorFilter = tileBoostFilter
                tilePaint.alpha = (a * 255f).toInt().coerceIn(0, 255)
                tileSrc.set(
                    (t.srcL * bmp.width).toInt(), (t.srcT * bmp.height).toInt(),
                    (t.srcR * bmp.width).toInt().coerceAtLeast(
                        (t.srcL * bmp.width).toInt() + 1),
                    (t.srcB * bmp.height).toInt().coerceAtLeast(
                        (t.srcT * bmp.height).toInt() + 1))
                nc.drawBitmap(bmp, tileSrc, tileDst, tilePaint)
                tilePaint.colorFilter = null
                tilePaint.color = t.color
                tilePaint.alpha = (a * 0.22f * 255f).toInt().coerceIn(0, 255)
                nc.drawRect(tileDst, tilePaint)
                // matte top light / bottom shade (shell-stone feel)
                tilePaint.color = 0xFFFFFFFF.toInt()
                tilePaint.alpha = (a * 0.13f * 255f).toInt().coerceIn(0, 255)
                tileDst.set(px - tw / 2f + inL, py - tw / 2f + inT,
                    px + tw / 2f - inT, py - tw / 2f + tw * 0.34f)
                nc.drawRect(tileDst, tilePaint)
                tilePaint.color = 0xFF4A3B2A.toInt()
                tilePaint.alpha = (a * 0.10f * 255f).toInt().coerceIn(0, 255)
                tileDst.set(px - tw / 2f + inL, py + tw / 2f - tw * 0.26f,
                    px + tw / 2f - inT, py + tw / 2f - inL)
                nc.drawRect(tileDst, tilePaint)
            }
            if (gravOn) nc.restore()
          }
        }
    }


    /**
     * v3.9 pixel-art-only page (save + clean background): the whole
     * canvas is warm paper — no original photo, no seam bleed, no
     * ghost — mosaic subject centred, no text anywhere (v4.1
     * user: 字全删了, screen and export alike). Previously the pixel save was
     * cropped from the lower half of the whole page, inheriting the
     * photo bleed band and seam at its top edge.
     */
    fun drawPixelPoster(
        scope: DrawScope, card: PhotoCard, pageIndex: Int, scale: Float
    ) {
        val w = scope.size.width; val h = scope.size.height
        val nc = scope.drawContext.canvas.nativeCanvas
        val tilePaint = android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG or
                android.graphics.Paint.FILTER_BITMAP_FLAG)
        val tileSrc = android.graphics.Rect()
        val tileDst = android.graphics.RectF()
        with(scope) {
            drawRect(Color(Params.POSTER_PAPER), Offset(0f, 0f), Size(w, h))
            // gentle radial warmth behind the subject, paper only
            GlowSprite.draw(this, w * 0.5f, h * 0.52f,
                w * 0.62f, h * 0.42f, 0.08f, plus = false)
            val bmp = card.poster
            val subjW = Params.POSTER_SUBJECT_W * scale
            val subjH = Params.POSTER_SUBJECT_H * scale
            val subjX = (w - subjW) / 2f
            val subjY = (h - subjH) / 2f + 16f * scale
            val pitchX = subjW / Params.POSTER_COLS
            val pitchY = subjH / Params.POSTER_ROWS
            val tile = Params.POSTER_TILE * scale
            for (t in card.posterTiles) {
                val px = subjX + (t.col + 0.5f) * pitchX
                val py = subjY + (t.row + 0.5f) * pitchY
                val inL = t.seedJ * 0.4f * scale
                val inT = (1f - t.seedJ) * 0.4f * scale
                tilePaint.color = 0xFF8A7A66.toInt()
                tilePaint.colorFilter = null
                tilePaint.alpha = 51
                tileDst.set(px - tile / 2f + 1.1f * scale,
                    py - tile / 2f + 1.6f * scale,
                    px + tile / 2f + 1.1f * scale,
                    py + tile / 2f + 1.6f * scale)
                nc.drawRect(tileDst, tilePaint)
                tileDst.set(px - tile / 2f + inL, py - tile / 2f + inT,
                    px + tile / 2f - inT, py + tile / 2f - inL)
                tilePaint.colorFilter = tileBoostFilter
                tilePaint.alpha = 255
                tileSrc.set(
                    (t.srcL * bmp.width).toInt(), (t.srcT * bmp.height).toInt(),
                    (t.srcR * bmp.width).toInt().coerceAtLeast(
                        (t.srcL * bmp.width).toInt() + 1),
                    (t.srcB * bmp.height).toInt().coerceAtLeast(
                        (t.srcT * bmp.height).toInt() + 1))
                nc.drawBitmap(bmp, tileSrc, tileDst, tilePaint)
                tilePaint.colorFilter = null
                tilePaint.color = t.color
                tilePaint.alpha = 56
                nc.drawRect(tileDst, tilePaint)
                tilePaint.color = 0xFFFFFFFF.toInt()
                tilePaint.alpha = 33
                tileDst.set(px - tile / 2f + inL, py - tile / 2f + inT,
                    px + tile / 2f - inT, py - tile / 2f + tile * 0.34f)
                nc.drawRect(tileDst, tilePaint)
                tilePaint.color = 0xFF4A3B2A.toInt()
                tilePaint.alpha = 26
                tileDst.set(px - tile / 2f + inL,
                    py + tile / 2f - tile * 0.26f,
                    px + tile / 2f - inT, py + tile / 2f - inL)
                nc.drawRect(tileDst, tilePaint)
            }
        }
    }

    // ---- v4.0 poster page bitmap cache ----
    // A settled poster page is 760 tile bitmap draws + gradients;
    // redrawing it every frame (and two of them while paging) is
    // what made poster switching jump and hitch. Settled pages are
    // rendered once to a bitmap and cached (current + neighbours
    // pre-rendered off the UI thread); paging then draws bitmaps
    // only. Export never touches this cache (PosterSaver renders
    // fresh through drawPoster/drawPixelPoster, v3.9 isolation).
    private val posterCacheLock = Any()
    private val posterCache =
        LinkedHashMap<String, android.graphics.Bitmap>(8, 0.75f, true)
    private val posterPagePaint = android.graphics.Paint(
        android.graphics.Paint.FILTER_BITMAP_FLAG)
    private val posterPageDst = android.graphics.RectF()

    private fun posterCacheKey(card: PhotoCard, pageIndex: Int,
                               w: Int, h: Int, layer: Int = 0): String =
        "${System.identityHashCode(card)}:$pageIndex:${w}x$h:L$layer"

    /** Render (or fetch) the settled page bitmap. Safe to call from
     *  a background thread for neighbour pre-rendering: drawPoster
     *  uses per-call paint state and GlowSprite is lock-guarded. */
    fun posterPageBitmap(card: PhotoCard, pageIndex: Int,
                         w: Int, h: Int, layer: Int = 0
    ): android.graphics.Bitmap? {
        if (w < 2 || h < 2) return null
        val key = posterCacheKey(card, pageIndex, w, h, layer)
        synchronized(posterCacheLock) {
            posterCache[key]?.let { if (!it.isRecycled) return it }
        }
        val bmp = try {
            val b = android.graphics.Bitmap.createBitmap(
                w, h, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = androidx.compose.ui.graphics.Canvas(
                b.asImageBitmap())
            CanvasDrawScope().draw(
                androidx.compose.ui.unit.Density(1f),
                androidx.compose.ui.unit.LayoutDirection.Ltr,
                canvas, Size(w.toFloat(), h.toFloat())) {
                drawPoster(this, card, pageIndex, 1f, 1f, w / 360f, layer = layer)
            }
            b
        } catch (t: Throwable) {
            null // caller falls back to live poster draw
        } ?: return null
        synchronized(posterCacheLock) {
            posterCache[key] = bmp
            while (posterCache.size > 8) {
                val eldest = posterCache.entries.firstOrNull() ?: break
                posterCache.remove(eldest.key) // drop, never recycle in use
            }
        }
        return bmp
    }

    // ---- v4.3 pixel-art bitmap (island card + history) ----
    // Square clean pixel poster (drawPixelPoster: paper + mosaic,
    // no original photo, no text), rendered once per card and
    // cached; the island card cover-crops it, history stores it.
    private val pixelCache =
        LinkedHashMap<String, android.graphics.Bitmap>(8, 0.75f, true)

    fun pixelCardBitmap(card: PhotoCard, pageIndex: Int,
                        size: Int = 720): android.graphics.Bitmap? {
        if (size < 2) return null
        val key = "px:${System.identityHashCode(card)}:$pageIndex:$size"
        synchronized(posterCacheLock) {
            pixelCache[key]?.let { if (!it.isRecycled) return it }
        }
        val bmp = try {
            val b = android.graphics.Bitmap.createBitmap(
                size, size, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = androidx.compose.ui.graphics.Canvas(
                b.asImageBitmap())
            CanvasDrawScope().draw(
                androidx.compose.ui.unit.Density(1f),
                androidx.compose.ui.unit.LayoutDirection.Ltr,
                canvas, Size(size.toFloat(), size.toFloat())) {
                drawPixelPoster(this, card, pageIndex, size / 360f)
            }
            b
        } catch (t: Throwable) {
            null
        } ?: return null
        synchronized(posterCacheLock) {
            pixelCache[key] = bmp
            while (pixelCache.size > 6) {
                val eldest = pixelCache.entries.firstOrNull() ?: break
                pixelCache.remove(eldest.key) // drop, never recycle in use
            }
        }
        return bmp
    }

    /** Draw a settled poster page from cache (rendering once on
     *  first use). UI thread only. */
    fun drawPosterPage(scope: DrawScope, card: PhotoCard,
                       pageIndex: Int, scale: Float, alpha: Float,
                       gravX: Float = 0f, gravY: Float = 0f) {
        if (alpha <= 0.01f) return
        val w = scope.size.width.toInt().coerceAtLeast(2)
        val h = scope.size.height.toInt().coerceAtLeast(2)
        val nc = scope.drawContext.canvas.nativeCanvas
        posterPagePaint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
        posterPageDst.set(0f, 0f, scope.size.width, scope.size.height)
        if (kotlin.math.abs(gravX) < 0.004f &&
            kotlin.math.abs(gravY) < 0.004f) {
            val bmp = posterPageBitmap(card, pageIndex, w, h)
            if (bmp == null) {
                drawPoster(scope, card, pageIndex, 1f, alpha, scale)
                return
            }
            nc.drawBitmap(bmp, null, posterPageDst, posterPagePaint)
            return
        }
        // v6.0 split layers: static background (original +
        // dissolve) drawn plain; pixel layer alone parallaxes
        // and tilts around the subject centre
        val bg = posterPageBitmap(card, pageIndex, w, h, layer = 1)
        val px = posterPageBitmap(card, pageIndex, w, h, layer = 2)
        if (bg == null || px == null) {
            drawPoster(scope, card, pageIndex, 1f, alpha, scale,
                gravX, gravY)
            return
        }
        nc.drawBitmap(bg, null, posterPageDst, posterPagePaint)
        val half = scope.size.height / 2f
        val subjW = Params.POSTER_SUBJECT_W * scale
        val subjH = Params.POSTER_SUBJECT_H * scale
        val cx = scope.size.width / 2f + 8f * scale
        val cy = half + (half - subjH) * 0.40f + subjH / 2f
        nc.save()
        nc.translate(cx, cy)
        nc.rotate(gravX * 1.7f)
        nc.skew(gravX * 0.055f, gravY * 0.045f)
        nc.scale(1f - abs(gravX) * 0.050f,
            1f - abs(gravY) * 0.060f + gravY * 0.013f)
        nc.translate(-cx + gravX * 6f * scale,
            -cy + gravY * 5f * scale)
        nc.drawBitmap(px, null, posterPageDst, posterPagePaint)
        nc.restore()
    }


    // ---- v4.1 pixel pillars (poster ambient micro-motion) ----
    // User: 像素画中的像素随机变成像素柱子凸出来，几个柱子一起
    // 升起又降下去，要丝滑. Small clusters (3-9 neighbouring
    // tiles) rise together as little columns and sink back, slots
    // staggered so 3-6 clusters are alive at once at random spots,
    // never the whole mosaic, never a lone tile. Drawn as a layer
    // over the cached poster bitmap (760 tiles never recomputed);
    // export renders through drawPoster/drawPixelPoster only, so
    // saved images stay flat and clean.
    private class Pillar {
        var tile: com.muse.mochibar.card.PosterTile? = null
        var homeX = 0f; var homeY = 0f; var height = 0f
    }
    private val pillarPool = Array(64) { Pillar() }
    private val pillarPaint = android.graphics.Paint(
        android.graphics.Paint.ANTI_ALIAS_FLAG or
            android.graphics.Paint.FILTER_BITMAP_FLAG)
    private val pillarSrc = android.graphics.Rect()
    private val pillarDst = android.graphics.RectF()
    private val pillarPath = android.graphics.Path()
    // v4.4: small per-card grid cache — the island gallery draws
    // pillars on the focused card and its neighbours in one frame,
    // so a single-slot cache would rebuild a 760-entry map per
    // card per frame.
    private val pillarGrids =
        LinkedHashMap<Int, Map<Int, com.muse.mochibar.card.PosterTile>>(
            6, 0.75f, true)

    private fun pillarGridFor(card: PhotoCard):
        Map<Int, com.muse.mochibar.card.PosterTile> {
        val key = System.identityHashCode(card)
        pillarGrids[key]?.let { return it }
        val grid = card.posterTiles.associateBy {
            it.row * Params.POSTER_COLS + it.col
        }
        pillarGrids[key] = grid
        while (pillarGrids.size > 6) {
            val eldest = pillarGrids.entries.firstOrNull() ?: break
            pillarGrids.remove(eldest.key)
        }
        return grid
    }

    private fun pillarHash(a: Int, b: Int, c: Int): Float {
        var h = (a + 1) * 2654435761L + (b + 7) * 40503L +
            (c + 13) * 65599L
        h = h xor (h ushr 13); h *= 1274126177L; h = h xor (h ushr 16)
        return ((h and 0xFFFFFFL).toFloat() / 0x1000000L)
    }

    /** Smooth rise-hold-fall envelope, phase 0..1. */
    private fun pillarEnvelope(p: Float): Float {
        fun smooth(x: Float): Float {
            val c = x.coerceIn(0f, 1f)
            return c * c * c * (c * (c * 6f - 15f) + 10f) // smootherstep
        }
        return when {
            p < 0.38f -> smooth(p / 0.38f)
            p < 0.58f -> 1f
            p < 0.94f -> 1f - smooth((p - 0.58f) / 0.36f)
            else -> 0f
        }
    }

    fun drawPillars(scope: DrawScope, card: PhotoCard, pageIndex: Int,
                    scale: Float, time: Float, alpha: Float,
                    gravX: Float = 0f, gravY: Float = 0f) {
        val w = scope.size.width; val h = scope.size.height
        val half = h / 2f
        val subjW = Params.POSTER_SUBJECT_W * scale
        val subjH = Params.POSTER_SUBJECT_H * scale
        // v6.0 pillars ride the pixel layer's gravity offset and
        // lean with the tilt, so columns feel the same gravity
        drawPillarsInRect(scope, card, pageIndex,
            (w - subjW) / 2f + 8f * scale + gravX * 6f * scale,
            half + (half - subjH) * 0.40f + gravY * 5f * scale,
            subjW, subjH,
            Params.POSTER_TILE * scale, scale, time, alpha,
            leanX = gravX)
    }

    /**
     * v4.4: same pillar clusters, mapped into an arbitrary subject
     * rectangle (px) — the island gallery's pixel cards carry the
     * identical ambient animation as the poster page (user: 把像素
     * 画改成和主页一样的像素柱动画). [tilePx] is the tile edge in
     * the target rect; [scale] only sizes shadow offsets.
     */
    fun drawPillarsInRect(scope: DrawScope, card: PhotoCard,
                          pageIndex: Int, subjX: Float, subjY: Float,
                          subjW: Float, subjH: Float, tilePx: Float,
                          scale: Float, time: Float, alpha: Float,
                          leanX: Float = 0f) {
        if (alpha <= 0.01f || card.posterTiles.isEmpty()) return
        val pillarGrid = pillarGridFor(card)
        val pitchX = subjW / Params.POSTER_COLS
        val pitchY = subjH / Params.POSTER_ROWS
        val tile = tilePx
        val period = Params.PILLAR_PERIOD
        var count = 0
        for (slot in 0 until Params.PILLAR_CLUSTERS) {
            val local = time + slot * (period / Params.PILLAR_CLUSTERS)
            val cycle = kotlin.math.floor(local / period).toInt()
            val phase = (local / period) - cycle
            if (phase > 0.96f) continue
            // deterministic random centre tile per slot+cycle,
            // biased to the readable core (radius < 0.8)
            var center = card.posterTiles[
                (pillarHash(pageIndex, slot, cycle) *
                    card.posterTiles.size).toInt()
                    .coerceIn(0, card.posterTiles.lastIndex)]
            var tries = 0
            while (center.radius > 0.80f && tries < 6) {
                tries++
                center = card.posterTiles[
                    (pillarHash(pageIndex + tries * 31, slot, cycle) *
                        card.posterTiles.size).toInt()
                        .coerceIn(0, card.posterTiles.lastIndex)]
            }
            val maxH = tile * (1.5f +
                pillarHash(slot, cycle, pageIndex) * 1.3f)
            for (dr in -1..1) for (dc in -1..1) {
                val t = pillarGrid[(center.row + dr) *
                    Params.POSTER_COLS + (center.col + dc)] ?: continue
                if (dc != 0 || dr != 0) {
                    // keep a random 3-9 subset of the 3x3 block
                    if (pillarHash(t.col, t.row, cycle * 7 + slot) >
                        0.78f) continue
                }
                val dist = kotlin.math.hypot(dc.toFloat(), dr.toFloat())
                // inner tiles lead, edge tiles follow: the cluster
                // swells as one body instead of popping in unison
                val p = phase - dist * 0.035f
                if (p <= 0f) continue
                val env = pillarEnvelope(p)
                if (env <= 0.003f) continue
                val vary = 0.78f + 0.40f *
                    pillarHash(t.row, t.col, slot + cycle)
                val height = maxH * env * vary *
                    (1f - dist * 0.16f)
                if (height < 0.4f || count >= pillarPool.size) continue
                val pl = pillarPool[count++]
                pl.tile = t
                pl.homeX = subjX + (t.col + 0.5f) * pitchX
                pl.homeY = subjY + (t.row + 0.5f) * pitchY
                pl.height = height
            }
        }
        if (count == 0) return
        // painter's order: back rows first
        val order = (0 until count).sortedBy { pillarPool[it].homeY }
        val nc = scope.drawContext.canvas.nativeCanvas
        val bmp = card.poster
        for (oi in order) {
            val pl = pillarPool[oi]
            val t = pl.tile ?: continue
            val tw = tile
            val x0 = pl.homeX - tw / 2f; val x1 = pl.homeX + tw / 2f
            val y0 = pl.homeY - tw / 2f; val y1 = pl.homeY + tw / 2f
            // top face rises and shifts slightly toward the light
            val dx = pl.height * (-0.16f + leanX * 0.30f); val dy = -pl.height
            val tx0 = x0 + dx; val tx1 = x1 + dx
            val ty0 = y0 + dy; val ty1 = y1 + dy
            val a = alpha
            // soft shadow cast on the paper, grows with height
            pillarPaint.colorFilter = null
            pillarPaint.color = 0xFF8A7A66.toInt()
            pillarPaint.alpha = (a * 0.20f * 255f).toInt()
                .coerceIn(0, 255)
            val sh = pl.height * 0.22f
            pillarDst.set(x0 + sh, y0 + sh * 0.8f,
                x1 + sh + 2f * scale, y1 + sh * 0.8f + 2f * scale)
            nc.drawRoundRect(pillarDst, 2f * scale, 2f * scale,
                pillarPaint)
            // front face (medium shade) + right face (darkest):
            // light comes from the upper left
            fun shade(color: Int, f: Float): Int {
                val r = (android.graphics.Color.red(color) * f).toInt()
                val g = (android.graphics.Color.green(color) * f).toInt()
                val b = (android.graphics.Color.blue(color) * f).toInt()
                return android.graphics.Color.rgb(r, g, b)
            }
            pillarPaint.alpha = (a * 255f).toInt().coerceIn(0, 255)
            pillarPath.reset()
            pillarPath.moveTo(x0, y1); pillarPath.lineTo(x1, y1)
            pillarPath.lineTo(tx1, ty1); pillarPath.lineTo(tx0, ty1)
            pillarPath.close()
            pillarPaint.color = shade(t.color, 0.72f)
            nc.drawPath(pillarPath, pillarPaint)
            pillarPath.reset()
            pillarPath.moveTo(x1, y0); pillarPath.lineTo(x1, y1)
            pillarPath.lineTo(tx1, ty1); pillarPath.lineTo(tx1, ty0)
            pillarPath.close()
            pillarPaint.color = shade(t.color, 0.52f)
            nc.drawPath(pillarPath, pillarPaint)
            // top face: the tile's real texture, lifted
            pillarSrc.set(
                (t.srcL * bmp.width).toInt(), (t.srcT * bmp.height).toInt(),
                (t.srcR * bmp.width).toInt().coerceAtLeast(
                    (t.srcL * bmp.width).toInt() + 1),
                (t.srcB * bmp.height).toInt().coerceAtLeast(
                    (t.srcT * bmp.height).toInt() + 1))
            pillarDst.set(tx0, ty0, tx1, ty1)
            pillarPaint.colorFilter = tileBoostFilter
            nc.drawBitmap(bmp, pillarSrc, pillarDst, pillarPaint)
            pillarPaint.colorFilter = null
            pillarPaint.color = t.color
            pillarPaint.alpha = (a * 0.22f * 255f).toInt()
                .coerceIn(0, 255)
            nc.drawRect(pillarDst, pillarPaint)
            // top light edge
            pillarPaint.color = 0xFFFFFFFF.toInt()
            pillarPaint.alpha = (a * 0.16f * 255f).toInt()
                .coerceIn(0, 255)
            pillarDst.set(tx0, ty0, tx1, ty0 + tw * 0.30f)
            nc.drawRect(pillarDst, pillarPaint)
        }
    }

    // ---- v4.1 real water ripple transition (Saved -> poster) ----
    // User: 改成"真实"的水波纹效果，反射、波动都需要. This is a
    // physical water surface, not coloured rings: an analytic wave
    // height field h(x,y,t) — a droplet falls at the top mochi
    // button, concentric ripple trains expand with amplitude decay
    // (distance + age), a shorter slower train adds dispersion, an
    // offset echo source adds interference, and mirror sources
    // across the bottom/left/right edges add weak reflected
    // ripples after the front touches the borders.
    //
    // Rendering (API 33+, Xiaomi 15): AGSL RuntimeShader evaluates
    // the height field per pixel, derives the surface normal from
    // the analytic gradient, refracts the poster bitmap by the
    // surface slope (content bends at crests/troughs) and adds
    // specular reflection + fresnel sky sheen from a fixed light,
    // so highlights travel and sparkle on the moving wavefronts.
    // Only a whisper of iridescence survives on the strongest
    // highlights — no colour bands. The poster is revealed inside
    // the expanding front; as the settle envelope decays the water
    // calms and the poster ends perfectly sharp.
    //
    // Safety: the shader samples only the pre-rendered poster
    // bitmap (never a backdrop, never itself). Creation or draw
    // failure permanently falls back to a CPU mesh whose vertices
    // are displaced by the same analytic slope + crest highlights.
    // The island/mochi button draws above this, sharp, floating
    // on the water.
    private val wavePath = Path()

    // Poster pre-rendered at reduced res (cached per card +
    // assembly bucket); the water shader/mesh samples this bitmap.
    private var waveBmp: android.graphics.Bitmap? = null
    private var waveBmpKey: Any? = null
    private var waveBmpBucket = -1
    private var waveBmpW = 0
    private var waveBmpH = 0
    private val meshPaint = android.graphics.Paint(
        android.graphics.Paint.ANTI_ALIAS_FLAG or
            android.graphics.Paint.FILTER_BITMAP_FLAG)
    private val MESH_W = Params.WAVE_MESH_W
    private val MESH_H = Params.WAVE_MESH_H
    private val meshVerts = FloatArray((MESH_W + 1) * (MESH_H + 1) * 2)

    // AGSL water shader state (API 33+). Created once, uniforms
    // updated per frame, zero allocation in the frame loop.
    private var waterShader: android.graphics.RuntimeShader? = null
    private var waterShaderFailed = false
    private var waterContent: android.graphics.BitmapShader? = null
    private var waterContentBmp: android.graphics.Bitmap? = null
    private var waterContentBucket = -1
    private val waterPaint = android.graphics.Paint()
    private val waterMatrix = android.graphics.Matrix()

    private fun waterAgsl(): String = """
        uniform shader content;
        uniform float2 iResolution;
        uniform float2 iOrigin;
        uniform float iTime;
        uniform float iScale;
        uniform float iSettle;

        // One ripple train: returns (height, dHeight/dr).
        // Amplitude decays with age behind the front (older water
        // is calmer) and the leading edge feathers over ~1 wave.
        float2 train(float r, float t, float speed, float wl, float amp) {
            float k = 6.2831853 / wl;
            float behind = speed * t - r;
            float lead = smoothstep(-wl * 0.7, wl * 1.1, behind);
            float trail = exp(-max(behind, 0.0) / (wl * 6.0));
            float env = amp * lead * (0.22 + 0.78 * trail);
            float phase = k * (r - speed * t);
            return float2(env * sin(phase), env * k * cos(phase));
        }

        half4 main(float2 fragCoord) {
            float s = iScale;
            float t = iTime;
            float speed = ${Params.WATER_SPEED} * s;
            float wl = ${Params.WATER_WAVELENGTH} * s;
            float2 d = fragCoord - iOrigin;
            float r = max(length(d), 0.001);
            float2 dir = d / r;
            float radial = 1.0 / (1.0 + r / (430.0 * s));
            float baseAmp = iSettle * radial;

            // main train + shorter, slower dispersive train
            float2 h1 = train(r, t, speed, wl, baseAmp);
            float2 h2 = train(r, t, speed * 0.80, wl * 0.52,
                baseAmp * 0.42);
            float h = h1.x + h2.x;
            float2 grad = dir * (h1.y + h2.y);

            // interference: offset echo source (droplet crown)
            float2 dB = fragCoord - (iOrigin + float2(42.0, -4.0) * s);
            float rB = max(length(dB), 0.001);
            float2 hB = train(rB, t - 0.05, speed * 0.92, wl * 0.78,
                baseAmp * 0.30);
            h += hB.x;
            grad += (dB / rB) * hB.y;

            // edge reflections: mirror sources across the borders;
            // their fronts only arrive after the real front has
            // touched each edge, like ripples bouncing off walls
            float2 dR = fragCoord -
                float2(iOrigin.x, 2.0 * iResolution.y - iOrigin.y);
            float rR = max(length(dR), 0.001);
            float2 hR = train(rR, t, speed, wl, baseAmp * 0.34);
            h += hR.x;
            grad += (dR / rR) * hR.y;
            float2 dL = fragCoord - float2(-iOrigin.x, iOrigin.y);
            float rL = max(length(dL), 0.001);
            float2 hL = train(rL, t, speed, wl * 0.9, baseAmp * 0.20);
            h += hL.x;
            grad += (dL / rL) * hL.y;
            float2 dRt = fragCoord -
                float2(2.0 * iResolution.x - iOrigin.x, iOrigin.y);
            float rRt = max(length(dRt), 0.001);
            float2 hRt = train(rRt, t, speed, wl * 0.9,
                baseAmp * 0.20);
            h += hRt.x;
            grad += (dRt / rRt) * hRt.y;

            // surface normal from the analytic height gradient
            float3 n = normalize(float3(
                -grad * ${Params.WATER_NORMAL} * s, 1.0));

            // refraction: sample the poster displaced by the
            // surface slope — content bends at crests and troughs
            float2 uv = fragCoord +
                grad * ${Params.WATER_REFRACT} * s * s;
            half4 col = content.eval(uv);

            // v4.2: the generated poster is under the water from
            // the first frame (user: 水波纹效果下面应该就是生成的
            // 海报图了) — no black surround, no front mask. Ahead
            // of the ripple front the height gradient is ~0, so
            // the poster there is simply sharp and still; behind
            // the front it bends and sparkles under the ripples.
            float3 rgb = float3(col.rgb);

            // crest focusing brightens, troughs shade
            rgb *= 1.0 + h * 0.16;

            // specular reflection + fresnel sky sheen; flat water
            // (slopeMask ~ 0) adds nothing, highlights ride slopes
            float3 L = normalize(float3(-0.42, -0.58, 0.70));
            float3 V = float3(0.0, 0.0, 1.0);
            float3 Hv = normalize(L + V);
            float spec = pow(max(dot(n, Hv), 0.0), 110.0);
            float fres = pow(1.0 - max(dot(n, V), 0.0), 3.0);
            float3 refl = reflect(-V, n);
            float3 sky = mix(float3(0.10, 0.17, 0.24),
                float3(0.78, 0.87, 0.96),
                clamp(refl.y * 0.5 + 0.5, 0.0, 1.0));
            float slopeMask = clamp(length(grad) * s * 7.0, 0.0, 1.0);
            rgb += sky * (fres * 0.50 + spec * 0.85) * slopeMask;
            // whisper of iridescence on the strongest highlights
            rgb += spec * slopeMask * float3(0.06, 0.02, 0.10);

            // droplet impact glint at the origin, first moments
            float impact = exp(-t * 5.5) * exp(-r / (34.0 * s));
            rgb += float3(0.75, 0.88, 1.0) * impact * 0.55;

            return half4(rgb, 1.0);
        }
    """.trimIndent()

    fun drawWaveReveal(
        scope: DrawScope, cx: Float, cy: Float, progress: Float,
        scale: Float, time: Float, posterKey: Any? = null,
        tileBucket: Int = 0,
        drawPoster: (DrawScope, Float) -> Unit
    ) {
        if (progress <= 0.001f) return
        val t = progress * Params.WAVE_DUR
        // settle envelope: quick attack as the droplet lands,
        // long decay to perfectly calm water by the poster phase
        val attack = smooth01(progress / 0.05f)
        val decay = 1f - smooth01((progress - 0.66f) / 0.34f)
        val settle = attack * decay
        with(scope) {
            // v4.2: no black base — the poster bitmap itself is
            // the full-frame base under the water.
            val bmp = posterBitmap(scope, posterKey, tileBucket, scale,
                drawPoster)
            if (bmp == null) {
                drawPoster(scope, scale)
                return@with
            }
            val shaderOk = android.os.Build.VERSION.SDK_INT >= 33 &&
                !waterShaderFailed &&
                drawWaterShader(scope, bmp, cx, cy, t, settle, scale,
                    tileBucket)
            if (!shaderOk) {
                drawWaterMesh(scope, bmp, cx, cy, t, settle, scale)
            }
        }
    }

    private fun smooth01(x: Float): Float {
        val c = x.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    /** AGSL path. Returns false (and latches the fallback) on any
     *  creation/draw failure — the caller then mesh-draws instead,
     *  so the poster always appears. */
    private fun drawWaterShader(
        scope: DrawScope, bmp: android.graphics.Bitmap,
        cx: Float, cy: Float, t: Float, settle: Float,
        scale: Float, tileBucket: Int
    ): Boolean {
        return try {
            var shader = waterShader
            if (shader == null) {
                shader = android.graphics.RuntimeShader(waterAgsl())
                waterShader = shader
            }
            // content shader wraps the poster bitmap; recreate when
            // the bitmap object or its assembly bucket changes so
            // freshly assembled tiles are what the water refracts
            if (waterContent == null || waterContentBmp !== bmp ||
                waterContentBucket != tileBucket) {
                val cs = android.graphics.BitmapShader(bmp,
                    android.graphics.Shader.TileMode.CLAMP,
                    android.graphics.Shader.TileMode.CLAMP)
                waterMatrix.reset()
                // v4.2: BitmapShader's local matrix is applied
                // inversely to sampling coordinates — scaling by
                // WAVE_BMP_FRAC shrank the poster into the
                // top-left ~0.2 of the screen (v4.1 recording:
                // tiny poster in the corner over black/cream).
                // The inverse scale maps the reduced bitmap
                // across the full frame.
                waterMatrix.setScale(1f / Params.WAVE_BMP_FRAC,
                    1f / Params.WAVE_BMP_FRAC)
                cs.setLocalMatrix(waterMatrix)
                waterContent = cs
                waterContentBmp = bmp
                waterContentBucket = tileBucket
            }
            shader.setInputShader("content", waterContent!!)
            shader.setFloatUniform("iResolution",
                scope.size.width, scope.size.height)
            shader.setFloatUniform("iOrigin", cx, cy)
            shader.setFloatUniform("iTime", t)
            shader.setFloatUniform("iScale", scale)
            shader.setFloatUniform("iSettle", settle)
            waterPaint.shader = shader
            scope.drawContext.canvas.nativeCanvas.drawRect(
                0f, 0f, scope.size.width, scope.size.height, waterPaint)
            waterPaint.shader = null
            true
        } catch (th: Throwable) {
            waterShaderFailed = true
            waterPaint.shader = null
            false
        }
    }

    /** CPU fallback (API < 33 or shader failure): mesh vertices
     *  displaced by the same analytic water slope, crest highlight
     *  strokes for reflection. Coarse but still water, never rings
     *  of colour. */
    private fun drawWaterMesh(
        scope: DrawScope, bmp: android.graphics.Bitmap,
        cx: Float, cy: Float, t: Float, settle: Float, scale: Float
    ) {
        val w = scope.size.width; val h = scope.size.height
        val front = Params.WATER_SPEED * scale * t
        var i = 0
        for (row in 0..MESH_H) {
            val gy = row / MESH_H.toFloat() * h
            for (col in 0..MESH_W) {
                val gx = col / MESH_W.toFloat() * w
                val dx = gx - cx; val dy = gy - cy
                val r = kotlin.math.hypot(dx, dy).coerceAtLeast(1f)
                val slope = waterSlope(r / scale, t) * settle
                val disp = slope * Params.WATER_REFRACT * scale
                meshVerts[i] = gx + dx / r * disp
                meshVerts[i + 1] = gy + dy / r * disp
                i += 2
            }
        }
        val nc = scope.drawContext.canvas.nativeCanvas
        // v4.2: full-frame mesh — poster under the whole water
        // surface, no oval clip over black (same as AGSL path).
        meshPaint.alpha = 255
        nc.drawBitmapMesh(bmp, MESH_W, MESH_H, meshVerts, 0,
            null, 0, meshPaint)
        // crest highlights: bright arcs where the surface tilts
        // toward the light, fading with age and settle
        val wl = Params.WATER_WAVELENGTH * scale
        for (n in 0 until 5) {
            val crestR = front - wl * (0.75f + n)
            if (crestR <= 6f) break
            val a = 0.16f * settle *
                kotlin.math.exp(-n * 0.55f)
            if (a <= 0.01f) continue
            scope.drawCircle(
                Color.White.copy(alpha = a),
                radius = crestR, center = Offset(cx, cy),
                style = Stroke(wl * 0.16f))
        }
    }

    /** Analytic dHeight/dr (per dp) of main + dispersive trains,
     *  mirroring the AGSL model for the CPU fallback. */
    private fun waterSlope(rDp: Float, t: Float): Float {
        fun train(r: Float, speed: Float, wl: Float, amp: Float): Float {
            val k = 6.2831853f / wl
            val behind = speed * t - r
            val lead = smooth01((behind + wl * 0.7f) / (wl * 1.8f))
            val trail = kotlin.math.exp(
                -maxOf(behind, 0f) / (wl * 6f))
            val env = amp * lead * (0.22f + 0.78f * trail)
            return env * k * kotlin.math.cos(k * (r - speed * t))
        }
        val radial = 1f / (1f + rDp / 430f)
        return radial * (
            train(rDp, Params.WATER_SPEED, Params.WATER_WAVELENGTH, 1f) +
            train(rDp, Params.WATER_SPEED * 0.80f,
                Params.WATER_WAVELENGTH * 0.52f, 0.42f))
    }

    /** Reduced-res poster bitmap, cached per card + assembly bucket.
     *  0.45 scale and only WAVE_BUCKETS re-renders per wave —
     *  bucket changes re-render 760 tiles on the UI thread and were
     *  a visible hitch source mid-wave (v4.0). */
    private fun posterBitmap(
        scope: DrawScope, key: Any?, bucket: Int, scale: Float,
        drawPoster: (DrawScope, Float) -> Unit
    ): android.graphics.Bitmap? {
        val bw = (scope.size.width * Params.WAVE_BMP_FRAC)
            .toInt().coerceAtLeast(2)
        val bh = (scope.size.height * Params.WAVE_BMP_FRAC)
            .toInt().coerceAtLeast(2)
        val cached = waveBmp
        if (cached != null && key === waveBmpKey &&
            bucket == waveBmpBucket && bw == waveBmpW && bh == waveBmpH &&
            !cached.isRecycled) return cached
        return try {
            val bmp = if (cached != null && bw == waveBmpW &&
                bh == waveBmpH && !cached.isRecycled) cached
                else android.graphics.Bitmap.createBitmap(
                    bw, bh, android.graphics.Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Params.POSTER_PAPER)
            val canvas = androidx.compose.ui.graphics.Canvas(
                bmp.asImageBitmap())
            CanvasDrawScope().draw(scope, scope.layoutDirection, canvas,
                Size(bw.toFloat(), bh.toFloat())) {
                drawPoster(this, scale * Params.WAVE_BMP_FRAC)
            }
            waveBmp = bmp; waveBmpKey = key; waveBmpBucket = bucket
            waveBmpW = bw; waveBmpH = bh
            bmp
        } catch (t: Throwable) {
            null // caller falls back to direct poster draw
        }
    }

    /** v4.2: pre-render the full poster bitmap during the Saved
     *  hold so the water's first frame already has the generated
     *  poster underneath — no assembly/fade-in under the ripples
     *  and no 760-tile hitch on the droplet frame. */
    fun prewarmWavePoster(
        scope: DrawScope, key: Any?, scale: Float,
        drawPoster: (DrawScope, Float) -> Unit
    ) {
        posterBitmap(scope, key, 0, scale, drawPoster)
    }

    /**
     * Feathered light beam: stacked radial-gradient slices, width follows
     * the funnel profile, brightness noise-modulated along its length.
     * [form] 0..1 grows the beam downward from the bar (stage 2->3);
     * [strength] is overall intensity. No hard edges anywhere.
     */
    fun drawBeam(
        scope: DrawScope, cx: Float, mouthY: Float, bottomY: Float,
        bottomHalfW: Float, form: Float, strength: Float, time: Float, scale: Float
    ) {
        if (strength <= 0.01f || form <= 0.01f) return
        // v3: cached glow texture layers instead of 44 per-frame gradient
        // shaders (crash audit: native abort risk + 120Hz cost).
        val reachY = mouthY + (bottomY - mouthY) * form
        val midY = (mouthY + reachY) / 2f
        val halfH = ((reachY - mouthY) / 2f).coerceAtLeast(10f)
        val flicker = 0.92f + 0.08f * sin(time * 6.3f) * sin(time * 2.1f)
        // wide volumetric cone (soft, no geometric edge)
        // v5.4: cone is only a faint haze now — in the reference
        // the coloured particle funnel itself is the column and
        // the black island swallows it; a bright white cone read
        // as a detached spotlight (user screenshot 1)
        GlowSprite.draw(scope, cx, midY, bottomHalfW * 0.92f, halfH * 1.12f,
            0.10f * strength * flicker)
        GlowSprite.draw(scope, cx, mouthY + halfH * 0.72f,
            bottomHalfW * 0.48f, halfH * 0.92f, 0.12f * strength * flicker)
        GlowSprite.draw(scope, cx, mouthY + halfH * 0.38f,
            24f * scale, halfH * 0.55f, 0.14f * strength)
    }

    /**
     * Light source at the bar mouth, three stages driven by [gather] and
     * [beamForm]: tiny bright point -> soft halo -> fused with beam.
     * Layered radial gradients only; never a hard LED disc.
     */
    fun drawLightSource(
        scope: DrawScope, cx: Float, cy: Float,
        gather: Float, beamForm: Float, strength: Float, time: Float, scale: Float
    ) {
        if (gather <= 0.01f) return
        val breathe = 1f + 0.05f * sin(time * 7f)
        // v5.4: source glow cut to a faint warm pool inside the
        // black mouth — the v5.3 white ball under the island is
        // gone (user: 合为一体，边缘不要有凸出来的特效)
        GlowSprite.draw(scope, cx, cy, (26f + 58f * beamForm) * scale * breathe,
            (20f + 44f * beamForm) * scale * breathe, 0.15f * strength * gather)
        GlowSprite.draw(scope, cx, cy, (10f + 16f * beamForm) * scale * breathe,
            (8f + 13f * beamForm) * scale * breathe, 0.20f * strength * gather)
        GlowSprite.draw(scope, cx, cy, 4f * scale, 4f * scale,
            0.30f * gather * strength.coerceIn(0f, 1f))
    }

    /** Completion flash: radial-gradient burst, soft decay, no hard disc. */
    fun drawFlash(scope: DrawScope, cx: Float, cy: Float, alpha: Float) {
        if (alpha <= 0.01f) return
        // Cached texture, SrcOver for the huge layer: no giant Plus
        // gradient shader at the completion instant (v3 crash fix).
        // v3.2: halved area, SrcOver only — completion instant is the
        // suspected native-abort point, keep its GPU load minimal.
        val r = scope.size.maxDimension * 0.28f
        GlowSprite.draw(scope, cx, cy, r, r, 0.55f * alpha, plus = false)
        val r2 = scope.size.maxDimension * 0.12f
        GlowSprite.draw(scope, cx, cy, r2, r2, 0.60f * alpha, plus = false)
    }
}
