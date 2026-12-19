package com.muse.mochibar.particle

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.muse.mochibar.animation.Params
import com.muse.mochibar.morph.MorphEngine
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Layered particle system (ParticleEngine), pre-allocated pool, zero
 * per-frame allocation. Four classes per spec:
 *  A CORE    few, bright, short glowing trail, fastest swallow
 *  B DUST    many light-dust motes inside the beam, random size/alpha
 *  C AMBIENT faint motes outside the beam, slow drift, spatial depth
 *  D ENERGY  card pixels: spawn on the dissolve frontier with the photo's
 *            own color, gather into the funnel, link card -> bar
 *
 * v1 washed everything white (whiten 0.85 + additive over a bright cone).
 * v2 boosts saturation at spawn, draws bodies mostly SrcOver, and only
 * whitens near the mouth (Params.WHITEN_*), like the original where pink /
 * green / brown particle fields stay readable until the last stretch.
 *
 * Every particle has its own life, sway phase, depth (size/alpha/speed),
 * acceleration curve and alpha-decay exponent — no rain-like regularity.
 */
class ParticleEngine(capacity: Int = Params.PARTICLE_CAP) {
    companion object {
        const val CORE: Byte = 0
        const val DUST: Byte = 1
        const val AMBIENT: Byte = 2
        const val ENERGY: Byte = 3
        // v5.8 ring palette: 12 hue bins + 1 neutral bin
        const val RING_BINS = 13
    }

    private val cap = capacity
    private val sx = FloatArray(cap); private val sy = FloatArray(cap)
    private val cx = FloatArray(cap); private val cy = FloatArray(cap)
    private val px = FloatArray(cap); private val py = FloatArray(cap) // prev pos (trails)
    private val age = FloatArray(cap); private val life = FloatArray(cap)
    private val psize = FloatArray(cap); private val col = IntArray(cap)
    private val jitter = FloatArray(cap)
    // v5.6 distributed intake (user: 岛下缘吸入粒子的时候别
    // 汇聚成一个点): each particle owns an entry slot across
    // the mouth width (-1..1, centre-biased) and lands THERE
    // on the island's lower edge — a band-shaped intake as
    // wide as the deformation swell, never a single point.
    private val entry = FloatArray(cap)
    private val swayAmp = FloatArray(cap); private val swayFreq = FloatArray(cap)
    private val swayPhase = FloatArray(cap)
    private val depth = FloatArray(cap)       // 0 far .. 1 near
    private val alphaPow = FloatArray(cap)    // per-particle decay curve
    private val accelPow = FloatArray(cap)    // per-particle ease-in exponent
    private val driftX = FloatArray(cap); private val driftY = FloatArray(cap)
    private val type = ByteArray(cap)
    private val active = BooleanArray(cap)
    private var cursor = 0
    private val rnd = Random(42)
    private var ambientAcc = 0f

    // v5.6 intake ring charge (user: 开始吸入粒子后灵动岛
    // 光圈应该是越来越浓): every swallowed particle deposits
    // colour + weight here and, while absorbing, NOTHING decays
    // — the ring monotonically thickens/brightens the longer
    // absorption runs, peaking at the completion flash. Only
    // after Saved (MainActivity passes ringFade=true) does the
    // charge decay away. Denominator sized so the level keeps
    // visibly growing across the whole dissolve instead of
    // saturating in the first second.
    private var ringEnergy = 0f
    private var ringR = 0f; private var ringG = 0f; private var ringB = 0f
    private var ringW = 0f
    // v6.2: with 3+ photos more (budget-normalised) deposits
    // land over the run; scale the charge denominator so the
    // ring keeps visibly thickening across the whole dissolve
    // instead of saturating in the first second. 1-2 photos: 1.
    private var ringDenomScale = 1f
    // v6.2: additive halo cadence; sparser in multi mode so
    // overlapping halos don't wash the layered streams white
    private var haloMod = 4

    // v6.3 adaptive budget (user: 粒子效果确实会拖累动画的
    // 播放，一定要让声音和动画播放完全): frame-time EMA drives
    // a quality scale — spawn probability, motes, trails and
    // halos shed first so the animation clock and the (real-
    // time) sound track never fall behind a particle backlog.
    // Recovers slowly when frames are healthy again.
    var quality: Float = 1f
        private set
    private var frameEma: Float = 1f / 60f
    fun onFrameDt(rawDt: Float) {
        if (!rawDt.isFinite() || rawDt <= 0f) return
        val d = rawDt.coerceAtMost(0.25f)
        frameEma += (d - frameEma) * 0.08f
        quality = when {
            frameEma > 0.021f ->
                (0.021f / frameEma).coerceIn(0.32f, 1f)
            frameEma < 0.0175f ->
                (quality + 0.008f).coerceAtMost(1f)
            else -> quality
        }
    }

    /** Idempotent per-frame config from the selection size. */
    fun configureMulti(n: Int) {
        ringDenomScale = when {
            n >= 7 -> 1.45f
            n >= 5 -> 1.32f
            n >= 3 -> 1.18f
            else -> 1f
        }
        haloMod = if (n >= 3) 6 else 4
    }

    val ringLevel: Float
        get() = 1f - kotlin.math.exp(-ringEnergy / (9500f * ringDenomScale))
    val ringColor: Color
        get() = if (ringW > 0.001f) Color(
            (ringR / ringW).coerceIn(0f, 1f),
            (ringG / ringW).coerceIn(0f, 1f),
            (ringB / ringW).coerceIn(0f, 1f))
        else Color(0xFFFFE9C9)

    // v5.8 photo-colour interweave (user: 把灵动岛的光圈变得
    // 更亮，变成图片中的颜色的交织): swallowed particles no
    // longer average into ONE muddy ring colour. Each deposit
    // lands in a hue bin (12 chromatic bins + 1 neutral), so the
    // ring can weave the photo's actual palette — reds, golds,
    // skin, dress white — as distinct flowing strands in
    // proportion to how much of each colour was swallowed.
    // Vivid pixels weigh more than greys so accents survive.
    private val binR = FloatArray(RING_BINS)
    private val binG = FloatArray(RING_BINS)
    private val binB = FloatArray(RING_BINS)
    private val binW = FloatArray(RING_BINS)
    // reused palette buffer: per bin r,g,b,share (hue order,
    // neutral last); zero allocation per frame
    private val paletteBuf = FloatArray(RING_BINS * 4)

    /** Fill and return the reused palette buffer (r,g,b,share
     *  per hue bin). Share sums to ~1 when any deposit exists. */
    fun ringPalette(): FloatArray {
        var total = 0f
        for (i in 0 until RING_BINS) total += binW[i]
        for (i in 0 until RING_BINS) {
            val o = i * 4
            if (binW[i] > 0.001f && total > 0.001f) {
                paletteBuf[o] = (binR[i] / binW[i]).coerceIn(0f, 1f)
                paletteBuf[o + 1] = (binG[i] / binW[i]).coerceIn(0f, 1f)
                paletteBuf[o + 2] = (binB[i] / binW[i]).coerceIn(0f, 1f)
                paletteBuf[o + 3] = binW[i] / total
            } else {
                paletteBuf[o] = 0f; paletteBuf[o + 1] = 0f
                paletteBuf[o + 2] = 0f; paletteBuf[o + 3] = 0f
            }
        }
        return paletteBuf
    }

    fun clear() {
        active.fill(false); cursor = 0; ambientAcc = 0f
        ringEnergy = 0f; ringR = 0f; ringG = 0f; ringB = 0f; ringW = 0f
        ringDenomScale = 1f; haloMod = 4
        binR.fill(0f); binG.fill(0f); binB.fill(0f); binW.fill(0f)
    }

    /** Fade all live particles out quickly (interrupt path, no residue). */
    fun fadeAll() {
        for (i in 0 until cap) if (active[i]) {
            val remain = life[i] - age[i]
            if (remain > 0.35f) life[i] = age[i] + 0.35f
        }
    }

    private fun next(): Int {
        val i = cursor; cursor = (cursor + 1) % cap
        return i
    }

    /** Saturation-boosted copy of a sampled photo pixel (keeps hue readable).
     *  [dim] < 1 pushes back layers down without desaturating them. */
    private fun boost(argb: Int, dim: Float = 1f): Int {
        val r = (argb shr 16) and 0xFF; val g = (argb shr 8) and 0xFF; val b = argb and 0xFF
        val gray = (r * 0.299f + g * 0.587f + b * 0.114f)
        val k = Params.SATURATION_BOOST
        fun ch(v: Int): Int {
            // v5.6: deep and vivid but reined in from v5.5's
            // extra lift (user: 太夸张了，适当收敛)
            val sat = gray + (v - gray) * k
            val deep = (sat * 0.92f + 2f) * dim
            return deep.toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
    }

    /**
     * Card-pixel particle (D energy, some promoted to A core / B dust).
     * v6.2 layer parameters (defaults = exact v6.1 behaviour for
     * 1-2 photos): [laneBias]/[laneSpread] place the entry slot
     * in this card's own lane of the wave band, [depthBase]/
     * [depthSpan] give each card layer its own depth band,
     * [dim]/[sizeScale]/[lifeScale] separate front from back
     * streams, [coreMul]/[dustMul] rebalance particle classes.
     */
    fun spawnCardPixel(x: Float, y: Float, argb: Int, pxSize: Float,
                       laneBias: Float = 0f, laneSpread: Float = 1f,
                       depthBase: Float = 0f, depthSpan: Float = 1f,
                       dim: Float = 1f, sizeScale: Float = 1f,
                       lifeScale: Float = 1f,
                       coreMul: Float = 1f, dustMul: Float = 1f) {
        // adaptive shed: fewer bodies under load, same look
        if (quality < 0.999f && rnd.nextFloat() > quality) return
        val i = next()
        val roll = rnd.nextFloat()
        val coreF = Params.CORE_FRACTION * coreMul
        type[i] = when {
            roll < coreF -> CORE
            roll < coreF + Params.DUST_FRACTION * dustMul -> DUST
            else -> ENERGY
        }
        sx[i] = x; sy[i] = y; cx[i] = x; cy[i] = y; px[i] = x; py[i] = y
        age[i] = 0f
        depth[i] = (depthBase + rnd.nextFloat() * depthSpan).coerceIn(0f, 1f)
        // v5.6: lives/bodies eased back halfway toward v5.4
        life[i] = when (type[i]) {
            CORE -> 0.55f + rnd.nextFloat() * 0.45f
            DUST -> 0.82f + rnd.nextFloat() * 0.78f
            else -> 0.72f + rnd.nextFloat() * 0.62f
        } * lifeScale
        psize[i] = pxSize * sizeScale * when (type[i]) {
            CORE -> 0.90f + rnd.nextFloat() * 0.75f
            DUST -> 0.48f + rnd.nextFloat() * 0.58f
            else -> 0.90f + rnd.nextFloat() * 0.92f
        } * (0.68f + depth[i] * 0.78f)
        col[i] = boost(argb, dim)
        jitter[i] = (rnd.nextFloat() - 0.5f) * 20f * laneSpread
        // triangular distribution: denser mid-lane, still
        // spread across the card's intake lane (v6.2: lanes
        // keep multi-photo streams from merging into one blob;
        // default bias 0 / spread 1 = full band as before)
        entry[i] = (laneBias +
            (rnd.nextFloat() + rnd.nextFloat() - 1f) * laneSpread)
            .coerceIn(-1f, 1f)
        swayAmp[i] = (2f + rnd.nextFloat() * 6.5f) * (0.4f + depth[i]) *
            (0.55f + 0.45f * laneSpread)
        swayFreq[i] = 2.2f + rnd.nextFloat() * 3.6f
        swayPhase[i] = rnd.nextFloat() * 6.283f
        alphaPow[i] = 0.55f + rnd.nextFloat() * 0.9f
        accelPow[i] = 1.9f + rnd.nextFloat() * 1.1f
        driftX[i] = (rnd.nextFloat() - 0.5f) * 26f
        driftY[i] = -8f - rnd.nextFloat() * 26f   // initial lift off the frontier
        active[i] = true
    }

    /**
     * Ambient/dust motes seeded inside and around the beam while it is lit.
     * [strength] 0..1 scales the rate; positions follow the funnel profile.
     */
    fun spawnBeamMotes(dt: Float, strength: Float, mouthX: Float, mouthY: Float,
                       bottomY: Float, bottomHalfW: Float, scale: Float,
                       rateScale: Float = 1f) {
        if (strength <= 0.02f) return
        // v6.2: multi-photo columns are already full of photo
        // colour; fewer warm-white motes diluting them
        ambientAcc += dt * Params.AMBIENT_PER_SEC * strength * rateScale * quality
        while (ambientAcc >= 1f) {
            ambientAcc -= 1f
            val i = next()
            val ambient = rnd.nextFloat() < 0.45f
            type[i] = if (ambient) AMBIENT else DUST
            // v: 0 at mouth .. 1 at cards; bias toward upper beam
            val v = rnd.nextFloat().pow(1.4f)
            val halfW = (14f * scale) + (bottomHalfW - 14f * scale) * v
            val spread = if (ambient) 1.9f else 1.0f
            val x = mouthX + (rnd.nextFloat() * 2f - 1f) * halfW * spread
            val y = mouthY + (bottomY - mouthY) * v
            sx[i] = x; sy[i] = y; cx[i] = x; cy[i] = y; px[i] = x; py[i] = y
            age[i] = 0f
            depth[i] = rnd.nextFloat()
            life[i] = if (ambient) 1.6f + rnd.nextFloat() * 1.8f else 0.9f + rnd.nextFloat() * 1.1f
            psize[i] = (if (ambient) 1.25f else 1.8f) * scale *
                (0.45f + rnd.nextFloat() * 0.9f) * (0.55f + depth[i] * 0.9f)
            // warm-white motes, slight tint variance
            val warm = 198 + rnd.nextInt(34)
            col[i] = (0xFF shl 24) or (warm shl 16) or ((warm - 12).coerceAtLeast(0) shl 8) or
                (warm - 42).coerceAtLeast(0)
            jitter[i] = (rnd.nextFloat() - 0.5f) * 16f
            entry[i] = (rnd.nextFloat() + rnd.nextFloat() - 1f)
            swayAmp[i] = 3f + rnd.nextFloat() * 9f
            swayFreq[i] = 0.8f + rnd.nextFloat() * 1.8f
            swayPhase[i] = rnd.nextFloat() * 6.283f
            alphaPow[i] = 0.8f + rnd.nextFloat() * 1.2f
            accelPow[i] = 1.6f + rnd.nextFloat() * 1.2f
            driftX[i] = (rnd.nextFloat() - 0.5f) * 14f
            driftY[i] = if (ambient) (rnd.nextFloat() - 0.5f) * 10f else -16f - rnd.nextFloat() * 30f
            active[i] = true
        }
    }

    fun update(dt: Float, mouthX: Float, mouthY: Float, time: Float,
               ringFade: Boolean = false, mouthHalfW: Float = 0f,
               waveAmpPx: Float = 0f, wavePhase: Float = 0f) {
        if (dt <= 0f) return
        // v5.6: ring charge only decays once absorption is over
        // (Saved onward); while absorbing it purely accumulates
        if (ringFade) {
            val decay = kotlin.math.exp(-dt / 0.85f)
            ringEnergy *= decay
            ringR *= decay; ringG *= decay; ringB *= decay; ringW *= decay
            for (b in 0 until RING_BINS) {
                binR[b] *= decay; binG[b] *= decay
                binB[b] *= decay; binW[b] *= decay
            }
        }
        for (i in 0 until cap) {
            if (!active[i]) continue
            age[i] += dt
            val f = age[i] / life[i]
            if (f >= 1f) {
                active[i] = false
                // swallowed: the particle converts into ring
                // light on the island button (ambient motes are
                // atmosphere, they never feed the ring)
                if (type[i] != AMBIENT) {
                    val wgt = when (type[i]) {
                        CORE -> 1.6f; DUST -> 0.35f; else -> 1.0f
                    } * (0.5f + depth[i])
                    ringEnergy += wgt / quality.coerceAtLeast(0.4f)
                    val c = col[i]
                    val pr = ((c shr 16) and 0xFF) / 255f
                    val pg = ((c shr 8) and 0xFF) / 255f
                    val pb = (c and 0xFF) / 255f
                    ringR += pr * wgt; ringG += pg * wgt
                    ringB += pb * wgt; ringW += wgt
                    // v5.8: deposit into the hue palette so the
                    // ring weaves the photo's distinct colours
                    // instead of their average. Vivid pixels
                    // weigh up to ~3x a grey of the same flux;
                    // near-black pixels barely count (they would
                    // only dim the ring).
                    val mx = maxOf(pr, pg, pb)
                    val mn = minOf(pr, pg, pb)
                    val chroma = mx - mn
                    val sat = if (mx > 0.001f) chroma / mx else 0f
                    val vivid = (0.30f + 0.95f * sat) *
                        (0.25f + 0.75f * mx.coerceIn(0f, 1f))
                    val bw = wgt * vivid
                    val bin = if (chroma < 0.07f || mx < 0.05f) {
                        RING_BINS - 1 // neutral / near-black
                    } else {
                        val hue = when (mx) {
                            pr -> ((pg - pb) / chroma) % 6f
                            pg -> (pb - pr) / chroma + 2f
                            else -> (pr - pg) / chroma + 4f
                        }
                        val h6 = if (hue < 0f) hue + 6f else hue
                        (h6 * 2f).toInt().coerceIn(0, 11)
                    }
                    binR[bin] += pr * bw; binG[bin] += pg * bw
                    binB[bin] += pb * bw; binW[bin] += bw
                }
                continue
            }
            px[i] = cx[i]; py[i] = cy[i]
            val sway = sin(time * swayFreq[i] + swayPhase[i]) * swayAmp[i] * (1f - f * 0.7f)
            when (type[i]) {
                AMBIENT -> {
                    // slow drift + sway, barely attracted to the bar
                    val pull = f * f * 0.12f
                    cx[i] = sx[i] + driftX[i] * age[i] + sway +
                        (mouthX - sx[i]) * pull
                    cy[i] = sy[i] + driftY[i] * age[i] +
                        cos(time * swayFreq[i] * 0.8f + swayPhase[i]) * swayAmp[i] * 0.6f +
                        (mouthY - sy[i]) * pull
                }
                else -> {
                    // funnel swallow: ease-in accel, x converges later than y
                    // so the column narrows near the mouth like the original.
                    // v5.6: the target is the particle's own entry
                    // slot spread across the mouth width (band
                    // intake matching the wave span), and the landing
                    // Y follows the wave surface (below). No
                    // single convergence point under the island.
                    val e = f.pow(accelPow[i])
                    val ex = f.pow(accelPow[i] * 0.88f)
                    val detach = (1f - f) * (1f - f)
                    val tx = mouthX + entry[i] * mouthHalfW +
                        jitter[i] * (1f - f) * 0.4f
                    // v5.9: landing Y rides the water-wave
                    // surface at the particle's entry slot
                    // (mouthY is the wave mean surface), so the
                    // stream melts into the rippling edge itself
                    val ty = mouthY - waveAmpPx * 0.30f +
                        MorphEngine.waveOffset(entry[i],
                            waveAmpPx, wavePhase)
                    cx[i] = sx[i] + driftX[i] * age[i] * detach +
                        sway * (1f - f * 0.85f) + (tx - sx[i]) * ex
                    cy[i] = sy[i] + driftY[i] * age[i] * detach +
                        (ty - sy[i]) * e
                }
            }
        }
    }

    fun draw(scope: DrawScope) {
        with(scope) {
            for (i in 0 until cap) {
                if (!active[i]) continue
                val f = age[i] / life[i]
                // per-particle alpha: soft in, power-curve decay out
                val aIn = (f / 0.07f).coerceIn(0f, 1f)
                val aOut = (1f - f).pow(alphaPow[i]).coerceIn(0f, 1f)
                val baseA = when (type[i]) {
                    CORE -> 0.95f; DUST -> 0.78f; AMBIENT -> 0.26f; else -> 0.95f
                } * (0.66f + depth[i] * 0.30f)
                val meltA = ((f - 0.80f) / 0.20f).coerceIn(0f, 1f)
                val a = (aIn * aOut * baseA *
                    (1f - 0.38f * meltA * meltA * (3f - 2f * meltA)))
                    .coerceIn(0f, 1f)
                if (a <= 0.01f) continue

                // whiten only in the last stretch near the mouth
                val wRaw = ((f - Params.WHITEN_START) / (1f - Params.WHITEN_START))
                    .coerceIn(0f, 1f)
                val whiten = wRaw * wRaw * (Params.WHITEN_MAX +
                    if (type[i] == CORE) 0.08f else 0f)
                val c = Color(col[i])
                val mixed = Color(
                    c.red + (1f - c.red) * whiten,
                    c.green + (1f - c.green) * whiten,
                    c.blue + (1f - c.blue) * whiten,
                    a
                )
                // v5.7 tip fusion (user: 形变尖端和吸入的粒子
                // 特效柔和的融合在一起): in the last stretch the
                // particle melts — body shrinks and thins while its
                // halo blooms — so the band stream dissolves into
                // the deformation tip's bloom instead of popping
                // out at a hard landing edge
                val meltRaw = ((f - 0.80f) / 0.20f).coerceIn(0f, 1f)
                val melt = meltRaw * meltRaw * (3f - 2f * meltRaw)
                val s = psize[i] * (1f - f * 0.22f) * (1f - 0.48f * melt)
                when (type[i]) {
                    CORE -> {
                        // glowing trail (shed first under load)
                        if (quality > 0.55f) drawLine(mixed.copy(alpha = a * 0.40f),
                            Offset(px[i], py[i]), Offset(cx[i], cy[i]),
                            strokeWidth = s * 1.0f, blendMode = BlendMode.Plus)
                        drawRect(mixed, Offset(cx[i] - s / 2, cy[i] - s / 2),
                            Size(s, s), blendMode = BlendMode.Plus)
                        if (f > 0.6f && quality > 0.45f) drawCircle(
                            mixed.copy(alpha = 0.12f * a), s * 2.2f,
                            Offset(cx[i], cy[i]), blendMode = BlendMode.Plus)
                    }
                    AMBIENT -> if (quality > 0.5f || i % 2 == 0) drawCircle(mixed, s * 0.55f, Offset(cx[i], cy[i]),
                        blendMode = BlendMode.Plus)
                    else -> {
                        // v5.6 trails kept but softened: the
                        // column streaks upward without the
                        // v5.5 fireworks density
                        if (type[i] == ENERGY && i % 2 == 0 &&
                            quality > 0.55f) drawLine(
                            mixed.copy(alpha = a * 0.16f),
                            Offset(px[i], py[i]), Offset(cx[i], cy[i]),
                            strokeWidth = s * 0.65f, blendMode = BlendMode.Plus)
                        // body SrcOver keeps photo color; additive halo
                        drawRect(mixed, Offset(cx[i] - s / 2, cy[i] - s / 2), Size(s, s))
                        if (type[i] == ENERGY && i % haloMod == 0 &&
                            quality > 0.45f) drawCircle(
                            mixed.copy(alpha = a * 0.22f), s * 1.95f,
                            Offset(cx[i], cy[i]), blendMode = BlendMode.Plus)
                    }
                }
            }
        }
    }

    fun activeCount(): Int { var n = 0; for (b in active) if (b) n++; return n }
}
