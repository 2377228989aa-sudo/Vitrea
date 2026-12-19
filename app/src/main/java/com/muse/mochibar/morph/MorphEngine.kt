package com.muse.mochibar.morph

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.sin

/**
 * MorphTransitionEngine: fusion rendering for the dynamic bar.
 * The capsule is one continuous path; v5.9 makes the intake
 * deformation a gentle water wave along the bottom edge (user:
 * 把灵动岛的吸入形变变成水波形，大小就是粒子特效的汇入的
 * 大小，幅度不用太大，有一点点就好) — the wave spans exactly
 * the particle entry band, amplitude small, phase travelling,
 * in the island's own colour. The v5.4 separate black blob
 * stays deleted; swallowed particles also accumulate into a
 * light ring around the button contour.
 */
object MorphEngine {

    /**
     * Water-wave offset of the intake edge at band position
     * [u] (-1 left .. 1 right across the particle entry band).
     * Cosine envelope pins both ends to the plain bottom edge
     * (zero offset, zero slope — the wave melts into the
     * capsule, no kink); inside, a small travelling sine rides
     * on a slight mean swell so crests dip a hint below the
     * edge and troughs barely rise above it. Shared by barPath
     * and ParticleEngine landing Y so particles land ON the
     * wave surface, not on a fixed line.
     */
    fun waveOffset(u: Float, amp: Float, phase: Float): Float {
        if (amp <= 0.01f) return 0f
        val uu = u.coerceIn(-1f, 1f)
        val env = 0.5f + 0.5f * kotlin.math.cos(
            (Math.PI * uu).toFloat())
        return amp * env * (0.30f + 0.70f * sin(
            uu * com.muse.mochibar.animation.Params.WAVE_CYCLES *
                Math.PI.toFloat() - phase))
    }

    /**
     * Capsule path whose bottom edge ripples as a water wave
     * across the intake band. waveAmp 0 = plain capsule.
     * [mouthW] is the intake band base width; the wave span is
     * mouthW * 0.92 — exactly the band particles land in
     * (mouthHalfW = mouthW * 0.46). [sag] bows the whole bottom
     * edge downward a hint; wave ends rejoin it smoothly.
     */
    fun barPath(cx: Float, top: Float, w: Float, h: Float, mouthW: Float,
                waveAmp: Float, sag: Float = 0f,
                cornerR: Float = h / 2f, wavePhase: Float = 0f,
                cornerTL: Float = cornerR, cornerTR: Float = cornerR,
                cornerBR: Float = cornerR,
                cornerBL: Float = cornerR): Path {
        // v4.2: corner radius is a morph parameter — capsule
        // (h/2) for the island, ~26 for the detail panel so it
        // expands into a rounded RECTANGLE, never an oval.
        // v6.7: per-corner radii so the history expansion lands
        // exactly on the device screen corners.
        val cap = minOf(w, h) / 2f
        val rTL = cornerTL.coerceIn(0f, cap)
        val rTR = cornerTR.coerceIn(0f, cap)
        val rBR = cornerBR.coerceIn(0f, cap)
        val rBL = cornerBL.coerceIn(0f, cap)
        val r = rBR
        val left = cx - w / 2f; val right = cx + w / 2f; val bottom = top + h
        val mw = mouthW * 0.46f
        return Path().apply {
            moveTo(left + rTL, top)
            lineTo(right - rTR, top)
            quadraticBezierTo(right, top, right, top + rTR)
            quadraticBezierTo(right, bottom + sag * 0.35f, right - rBR, bottom + sag * 0.55f)
            quadraticBezierTo(cx + (mw + r) * 0.62f, bottom + sag, cx + mw, bottom + sag)
            if (waveAmp > 0.05f) {
                // v5.9 water wave: sample the travelling sine
                // right -> left across the entry band, quadratic
                // through midpoints so the ripple is silky.
                // Amplitude is deliberately tiny (一点点就好).
                val n = 44
                var prevX = cx + mw
                var prevY = bottom + sag + waveOffset(1f, waveAmp, wavePhase)
                for (i in 1..n) {
                    val u = 1f - 2f * i / n
                    val x = cx + u * mw
                    val y = bottom + sag + waveOffset(u, waveAmp, wavePhase)
                    if (i == n) {
                        quadraticBezierTo(prevX, prevY, x, y)
                    } else {
                        quadraticBezierTo(prevX, prevY,
                            (prevX + x) / 2f, (prevY + y) / 2f)
                    }
                    prevX = x; prevY = y
                }
            } else {
                quadraticBezierTo(cx, bottom + sag * 1.15f, cx - mw, bottom + sag)
            }
            quadraticBezierTo(cx - (mw + rBL) * 0.62f, bottom + sag, left + rBL, bottom + sag * 0.55f)
            quadraticBezierTo(left, bottom + sag * 0.35f, left, bottom - rBL)
            quadraticBezierTo(left, top, left + rTL, top)
            close()
        }
    }

    /**
     * Dark translucent glass fill: vertical gradient (lighter top edge,
     * deep center), so the capsule reads as liquid glass over the beam
     * instead of a flat black rectangle.
     */
    fun glassBrush(top: Float, h: Float, light: Float,
                   detailF: Float = 0f, intake: Float = 0f): Brush {
        // v4.2: detail panel glass is markedly more transparent.
        // v5.4 (user, vs reference still): while absorbing, the
        // deformation must be the SAME black as the island body
        // and read as one fused mass — no translucent grey swell
        // and no white glow ball under the mouth. So intake
        // drives the fill to near-opaque island black and kills
        // the white bottom stop; idle/detail keep v5.3 glass.
        val d = detailF.coerceIn(0f, 1f)
        val k = intake.coerceIn(0f, 1f) * (1f - d)
        fun a(base: Float, panel: Float): Float {
            val glass = base + (panel - base) * d
            return glass + (0.98f - glass) * k
        }
        fun mix(c: Color, black: Color): Color = Color(
            c.red + (black.red - c.red) * k,
            c.green + (black.green - c.green) * k,
            c.blue + (black.blue - c.blue) * k)
        return Brush.verticalGradient(
            listOf(
                mix(Color(0xFF2A2A30), Color(0xFF0A0A0C))
                    .copy(alpha = a(0.46f, 0.38f)),
                mix(Color(0xFF0B0B0E), Color(0xFF050506))
                    .copy(alpha = a(0.54f, 0.46f)),
                Color(0xFF050506).copy(alpha = a(0.60f, 0.52f)),
                Color.White.copy(alpha = (0.05f + 0.10f * light +
                    0.06f * d) * (1f - 0.85f * k))
            ),
            startY = top, endY = top + h
        )
    }

    // Reused for the intake ring: no per-frame allocation beyond
    // the dash effect (its phase animates every frame).
    private val ringPaint = android.graphics.Paint(
        android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeCap = android.graphics.Paint.Cap.ROUND
    }
    private val ringPath = android.graphics.Path()
    private val ringRect = android.graphics.RectF()

    /**
     * Intake light ring (user v5.7: 从形变处逐渐向灵动岛四周
     * 的光圈变亮，形变尖端和粒子柔和融合; v5.8: 把光圈变得
     * 更亮，变成图片中的颜色的交织): brightness is born at the
     * deformation mouth and spreads along the outline as charge
     * accumulates (v5.7, kept), but the colour is no longer one
     * averaged tint — [palette] carries the swallowed photo's
     * hue-binned colours (r,g,b,share per bin, neutral last) and
     * the ring weaves them: arc segments take palette colours in
     * proportion to their share (sqrt-lifted so accents show),
     * flowing along the contour, drawn as two braided strands
     * that cross over/under each other around a hot core.
     * Layers composite ADD over the black island for a markedly
     * brighter glow; alphas are capped and colours are
     * saturation/value-lifted short of white so it never blows
     * out. [level] is cumulative charge; [color] is only the
     * fallback when the palette is still empty.
     */
    fun drawIntakeRing(scope: DrawScope, cx: Float, top: Float,
                       w: Float, h: Float, cornerR: Float,
                       level: Float, color: Color, time: Float,
                       scale: Float, mouthHalfW: Float = 0f,
                       tipY: Float = top + h, intake: Float = 0f,
                       palette: FloatArray? = null) {
        if (level <= 0.012f || w <= 0f || h <= 0f) return
        val breathe = 0.94f + 0.06f * sin(time * 9.5f)
        val lv = (level * breathe).coerceIn(0f, 1f)
        fun argb(r: Float, g: Float, b: Float, a: Float): Int {
            val aa = (a.coerceIn(0f, 1f) * 255).toInt()
            return (aa shl 24) or
                ((r.coerceIn(0f, 1f) * 255).toInt() shl 16) or
                ((g.coerceIn(0f, 1f) * 255).toInt() shl 8) or
                (b.coerceIn(0f, 1f) * 255).toInt()
        }
        // vivid lift: push saturation, raise value toward a
        // bright-but-not-white ceiling so dark photo colours
        // still glow on the black island
        fun lift(r: Float, g: Float, b: Float, out: FloatArray, o: Int) {
            val mx = maxOf(r, g, b); val mn = minOf(r, g, b)
            val gray = (r + g + b) / 3f
            var lr = gray + (r - gray) * 1.30f
            var lg = gray + (g - gray) * 1.30f
            var lb = gray + (b - gray) * 1.30f
            val lmx = maxOf(lr, lg, lb)
            if (lmx > 0.02f) {
                val target = 0.88f + 0.12f * mx
                val f = (target / lmx).coerceIn(0.85f, 1.9f)
                lr *= f; lg *= f; lb *= f
            }
            out[o] = lr.coerceIn(0f, 1f)
            out[o + 1] = lg.coerceIn(0f, 1f)
            out[o + 2] = lb.coerceIn(0f, 1f)
            // keep mn referenced for clarity of the lift model
            if (mn < -1f) out[o] = mn
        }

        // ---- palette stops: hue-ordered bins with real share,
        // arc length proportional to sqrt(share) so minority
        // accent colours still get a visible woven segment
        val maxStops = 13
        val stopRgb = FloatArray(maxStops * 3)
        val stopPos = FloatArray(maxStops) // cumulative 0..1
        var stopCount = 0
        if (palette != null) {
            var wSum = 0f
            val weights = FloatArray(maxStops)
            val bins = IntArray(maxStops)
            var nb = 0
            var i = 0
            while (i + 3 < palette.size && i / 4 < maxStops) {
                val share = palette[i + 3]
                if (share > 0.012f) {
                    val wgt = kotlin.math.sqrt(share)
                    weights[nb] = wgt; bins[nb] = i; nb++
                    wSum += wgt
                }
                i += 4
            }
            if (nb >= 2 && wSum > 0.001f) {
                var acc = 0f
                for (k in 0 until nb) {
                    val o = bins[k]
                    lift(palette[o], palette[o + 1], palette[o + 2],
                        stopRgb, k * 3)
                    acc += weights[k] / wSum
                    stopPos[k] = acc
                }
                stopCount = nb
            }
        }
        if (stopCount < 2) {
            // fallback: single photo colour, gently split warm/cool
            lift(color.red, color.green, color.blue, stopRgb, 0)
            lift(color.red * 0.85f + 0.15f, color.green * 0.9f,
                color.blue * 0.8f + 0.2f, stopRgb, 3)
            stopPos[0] = 0.5f; stopPos[1] = 1f; stopCount = 2
        }
        // cyclic palette sample at phase u (0..1), smootherstep
        // blend across stop boundaries — colours melt into each
        // other along the arc, never hard stripes
        val sample = FloatArray(3)
        fun paletteAt(uIn: Float): FloatArray {
            var u = uIn % 1f; if (u < 0f) u += 1f
            var k = 0
            while (k < stopCount - 1 && u > stopPos[k]) k++
            val prevPos = if (k == 0) 0f else stopPos[k - 1]
            val span = (stopPos[k] - prevPos).coerceAtLeast(0.0001f)
            val f = ((u - prevPos) / span).coerceIn(0f, 1f)
            val next = (k + 1) % stopCount
            // blend toward next colour in the last 45% of segment
            var bf = ((f - 0.55f) / 0.45f).coerceIn(0f, 1f)
            bf = bf * bf * bf * (bf * (bf * 6f - 15f) + 10f)
            for (c in 0..2) {
                val a = stopRgb[k * 3 + c]
                val b = stopRgb[next * 3 + c]
                sample[c] = a + (b - a) * bf
            }
            return sample
        }

        val nc = scope.drawContext.canvas.nativeCanvas

        // ---- tip fusion bloom: three overlapping soft blooms in
        // the dominant palette colours across the mouth band, so
        // the particle stream melts into already-interwoven
        // colour at the deformation tip (v5.7 weld, now multicolour)
        val fuse = intake.coerceIn(0f, 1f)
        if (fuse > 0.02f) {
            // dominant stops by segment length
            val order = (0 until stopCount).sortedByDescending { k ->
                stopPos[k] - if (k == 0) 0f else stopPos[k - 1]
            }
            ringPaint.pathEffect = null
            ringPaint.style = android.graphics.Paint.Style.FILL
            ringPaint.xfermode = android.graphics.PorterDuffXfermode(
                android.graphics.PorterDuff.Mode.ADD)
            val blooms = minOf(3, stopCount)
            for (bi in 0 until blooms) {
                val k = order[bi]
                val r = stopRgb[k * 3]; val g = stopRgb[k * 3 + 1]
                val b = stopRgb[k * 3 + 2]
                val fx = cx + (bi - (blooms - 1) / 2f) *
                    mouthHalfW * 0.85f
                val fw = (mouthHalfW * 1.55f + 30f * scale) *
                    (0.8f + 0.5f * lv)
                val fh = (16f + 15f * lv) * scale
                val fy = tipY - fh * 0.18f
                nc.save()
                nc.translate(fx, fy)
                nc.scale(1f, fh / fw)
                ringPaint.shader = android.graphics.RadialGradient(
                    0f, 0f, fw,
                    intArrayOf(
                        argb(r + (1f - r) * 0.45f, g + (1f - g) * 0.45f,
                            b + (1f - b) * 0.45f,
                            (0.34f + 0.40f * lv) * fuse),
                        argb(r, g, b, (0.18f + 0.24f * lv) * fuse),
                        argb(r, g, b, 0f)),
                    floatArrayOf(0f, 0.45f, 1f),
                    android.graphics.Shader.TileMode.CLAMP)
                nc.drawCircle(0f, 0f, fw, ringPaint)
                nc.restore()
            }
            ringPaint.shader = null
            ringPaint.xfermode = null
            ringPaint.style = android.graphics.Paint.Style.STROKE
        }

        // ---- contour spread (v5.7 geometry kept): arc length s
        // from the mouth (bottom centre, s=0) to top centre
        val pad = 2.4f * scale
        val rw = w + pad * 2f; val rh = h + pad * 2f
        val r = (cornerR + pad).coerceAtMost(rh / 2f)
        val straight = (rw - 2f * r).coerceAtLeast(0f)
        val arc = (Math.PI * r).toFloat()
        val half = straight + arc
        if (half <= 1f) return
        val left = cx - rw / 2f; val right = cx + rw / 2f
        val topY = top - pad; val botY = top + h + pad
        val cy = (topY + botY) / 2f
        fun pointAt(sIn: Float, out: FloatArray) {
            val s = sIn.coerceIn(-half, half)
            val a = kotlin.math.abs(s)
            val dir = if (s < 0f) -1f else 1f
            when {
                a <= straight / 2f -> {
                    out[0] = cx + dir * a; out[1] = botY
                }
                a <= straight / 2f + arc -> {
                    val f = (a - straight / 2f) / arc
                    val ang = (Math.PI / 2.0) - f * Math.PI
                    val ccx = if (dir > 0f) right - r else left + r
                    out[0] = ccx + dir * (r * kotlin.math.cos(ang)).toFloat()
                    out[1] = cy + (r * kotlin.math.sin(ang)).toFloat()
                }
                else -> {
                    val f = a - straight / 2f - arc
                    out[0] = cx + dir * (straight / 2f - f); out[1] = topY
                }
            }
        }
        fun smoother(x: Float): Float {
            val t = x.coerceIn(0f, 1f)
            return t * t * t * (t * (t * 6f - 15f) + 10f)
        }
        val front = half * (0.10f + 0.95f *
            Math.pow(lv.toDouble(), 0.75).toFloat())
        val soft = half * 0.34f
        val n = 160
        val p0 = FloatArray(2); val p1 = FloatArray(2)
        // colour flow: palette travels outward from the mouth on
        // both sides (phase from |s|) and keeps drifting with
        // time, so strands visibly weave around the island;
        // two full palette cycles per half-contour
        val flow = time * 0.055f
        ringPaint.pathEffect = null
        ringPaint.xfermode = android.graphics.PorterDuffXfermode(
            android.graphics.PorterDuff.Mode.ADD)
        // layers: outer halo (wide, dim) -> braided body strands
        // -> hot core. Alphas/widths raised vs v5.7 (更亮) with
        // ADD compositing; caps keep it short of blow-out.
        for (layer in 0..3) {
            val baseW = when (layer) {
                0 -> (7f + 11f * lv) * scale
                3 -> (1.3f + 1.8f * lv) * scale
                else -> (2.6f + 4.2f * lv) * scale
            }
            val baseA = when (layer) {
                0 -> (0.16f + 0.22f * lv) * lv
                3 -> (0.72f + 0.28f * lv) * lv
                else -> (0.50f + 0.42f * lv) * lv
            }
            val whiteMix = when (layer) {
                0 -> 0.05f; 3 -> 0.38f; else -> 0.12f
            }
            // body = two strands half a palette cycle apart
            val phaseOff = if (layer == 2) 0.5f else 0f
            for (i in 0 until n) {
                val s0 = -half + 2f * half * i / n
                val s1 = -half + 2f * half * (i + 1) / n
                val sm = (s0 + s1) / 2f
                val dist = kotlin.math.abs(sm)
                val spread = smoother((front + soft - dist) / (2f * soft))
                if (spread <= 0.004f) continue
                val mouthBias = 0.62f + 0.38f *
                    kotlin.math.exp(-dist / (half * 0.42f))
                val wave = 0.88f + 0.12f *
                    sin(time * 6.5f - dist / (26f * scale))
                var inten = spread * mouthBias * wave
                pointAt(s0, p0); pointAt(s1, p1)
                // braid: body strands offset along the contour
                // normal, crossing over/under with a travelling
                // sine; the strand in front burns brighter
                if (layer == 1 || layer == 2) {
                    val dx = p1[0] - p0[0]; val dy = p1[1] - p0[1]
                    val len = kotlin.math.sqrt(dx * dx + dy * dy)
                        .coerceAtLeast(0.001f)
                    val braid = sin(dist / (30f * scale) - time * 4.2f)
                    val sign = if (layer == 1) 1f else -1f
                    val off = sign * braid *
                        (1.1f + 1.7f * lv) * scale * spread
                    val nx = -dy / len; val ny = dx / len
                    p0[0] += nx * off; p0[1] += ny * off
                    p1[0] += nx * off; p1[1] += ny * off
                    val frontness = 0.72f + 0.28f * sign * braid
                    inten *= frontness
                }
                val u = dist / half * 2f - flow + phaseOff
                val c = paletteAt(u)
                val cr = c[0] + (1f - c[0]) * whiteMix
                val cg = c[1] + (1f - c[1]) * whiteMix
                val cb = c[2] + (1f - c[2]) * whiteMix
                ringPaint.strokeWidth = baseW * (0.45f + 0.55f * inten)
                ringPaint.color = argb(cr, cg, cb, baseA * inten)
                nc.drawLine(p0[0], p0[1], p1[0], p1[1], ringPaint)
            }
        }
        ringPaint.xfermode = null
    }

    /**
     * Fine glass rim: soft outer glow + crisp 1px highlight, brighter
     * along the bottom and near the light source at center.
     */
    fun drawRim(scope: DrawScope, path: Path, alpha: Float, light: Float, scale: Float) {
        with(scope) {
            // v5.4: rim stays a hairline — no glowing outline
            // bulging past the black island silhouette
            drawPath(path, Color.White.copy(alpha = (0.03f + 0.04f * light) * alpha),
                style = Stroke(width = 4f * scale))
            drawPath(path, Color.White.copy(alpha = (0.16f + 0.18f * light) * alpha),
                style = Stroke(width = 1.1f * scale))
        }
    }
}
